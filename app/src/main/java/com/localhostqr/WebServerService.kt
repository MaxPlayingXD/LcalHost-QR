package com.localhostqr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

class WebServerService : Service() {
    companion object {
        const val ACTION_START = "com.localhostqr.START"
        const val ACTION_STOP = "com.localhostqr.STOP"
        const val EXTRA_TREE_URI = "tree_uri"
        const val EXTRA_PORT = "port"
        const val EXTRA_HOSTNAME = "hostname"
        const val EXTRA_WS_ENABLED = "ws_enabled"
        const val EXTRA_WS_PATH = "ws_path"
        private const val CHANNEL = "localhost_qr_server"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_WS_MESSAGE = 65536
    }

    private data class WsClient(val socket: Socket, val output: OutputStream)
    private val active = AtomicBoolean(false)
    private val clients = Executors.newCachedThreadPool()
    private val wsClients = Collections.synchronizedSet(mutableSetOf<WsClient>())
    @Volatile private var server: ServerSocket? = null
    @Volatile private var rootUri: Uri? = null
    @Volatile private var port: Int = 8080
    @Volatile private var hostname: String = ""
    @Volatile private var websocketEnabled: Boolean = true
    @Volatile private var websocketPath: String = "/ws"
    @Volatile private var mdns: JmDNS? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "LocalHost QR", NotificationManager.IMPORTANCE_LOW))
        }
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (active.get() && hostname.isNotBlank()) Thread { publishMdns() }.start()
            }
        }
        networkCallback = callback
        try { connectivity.registerDefaultNetworkCallback(callback) } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopServer()
            ACTION_START -> {
                rootUri = intent.getStringExtra(EXTRA_TREE_URI)?.let(Uri::parse)
                port = intent.getIntExtra(EXTRA_PORT, 8080)
                hostname = intent.getStringExtra(EXTRA_HOSTNAME)?.trim()?.lowercase()?.removeSuffix(".local") ?: ""
                websocketEnabled = intent.getBooleanExtra(EXTRA_WS_ENABLED, true)
                websocketPath = normalizeWebSocketPath(intent.getStringExtra(EXTRA_WS_PATH) ?: "/ws")
                startForeground(77, notification("Servidor local activo en el puerto $port"))
                startServer()
            }
        }
        return START_STICKY
    }

    private fun notification(message: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("LocalHost QR")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()

    @Synchronized private fun startServer() {
        if (active.get()) stopSocketOnly()
        val tree = rootUri ?: return
        active.set(true)
        Thread {
            try {
                val socket = ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"))
                server = socket
                if (hostname.isNotBlank()) publishMdns()
                while (active.get()) {
                    val client = socket.accept()
                    clients.execute { handle(client, tree) }
                }
            } catch (_: Exception) {
                if (active.get()) {
                    active.set(false)
                    stopMdns()
                    stopSelf()
                }
            }
        }.start()
    }

    @Synchronized private fun publishMdns() {
        if (!active.get() || hostname.isBlank()) return
        stopMdns()
        try {
            val address = findLocalAddress() ?: return
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("LocalHostQR-mDNS").apply {
                setReferenceCounted(false); acquire()
            }
            val dns = JmDNS.create(address, hostname)
            dns.registerService(ServiceInfo.create("_http._tcp.local.", "LocalHost QR", port, "path=/"))
            mdns = dns
        } catch (_: Exception) { stopMdns() }
    }

    private fun findLocalAddress(): InetAddress? {
        val candidates = mutableListOf<Pair<Int, InetAddress>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val addresses = ni.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && address.isSiteLocalAddress && !address.isLoopbackAddress) {
                        val name = ni.name.lowercase()
                        candidates.add((if (name.contains("wlan") || name.contains("ap") || name.contains("wifi")) 0 else 1) to address)
                    }
                }
            }
        } catch (_: Exception) {}
        return candidates.sortedBy { it.first }.firstOrNull()?.second
    }

    @Synchronized private fun stopMdns() {
        try { mdns?.unregisterAllServices(); mdns?.close() } catch (_: Exception) {}
        mdns = null
        try { multicastLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        multicastLock = null
    }

    private fun handle(socket: Socket, treeUri: Uri) {
        try {
            socket.soTimeout = 0
            val input = BufferedInputStream(socket.getInputStream())
            val request = readLine(input) ?: return
            val parts = request.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val target = parts[1]
            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }

            if (websocketEnabled && target.substringBefore("?") == websocketPath &&
                headers["upgrade"]?.equals("websocket", true) == true) {
                handleWebSocket(socket, input, headers)
                return
            }

            if (method != "GET" && method != "HEAD") {
                respond(socket.getOutputStream(), 405, "Method Not Allowed", "Only GET and HEAD are supported".toByteArray(), "text/plain")
                return
            }
            val path = URLDecoder.decode(target.substringBefore("?"), "UTF-8").removePrefix("/")
            if (path.split("/").any { it == ".." }) {
                respond(socket.getOutputStream(), 403, "Forbidden", byteArrayOf(), "text/plain"); return
            }
            val root = DocumentFile.fromTreeUri(this, treeUri)
            if (root == null) {
                respond(socket.getOutputStream(), 500, "Storage Unavailable", byteArrayOf(), "text/plain"); return
            }
            var file: DocumentFile = root
            if (path.isNotEmpty()) {
                for (segment in path.split("/").filter { it.isNotEmpty() }) {
                    val child = file.findFile(segment)
                    if (child == null) {
                        respond(socket.getOutputStream(), 404, "Not Found", "File not found".toByteArray(), "text/plain"); return
                    }
                    file = child
                }
            }
            if (file.isDirectory) {
                val index = file.findFile("index.html") ?: file.findFile("index.htm")
                if (index == null) {
                    respond(socket.getOutputStream(), 403, "Forbidden", "No index.html in this folder".toByteArray(), "text/plain"); return
                }
                file = index
            }
            if (!file.isFile) {
                respond(socket.getOutputStream(), 404, "Not Found", byteArrayOf(), "text/plain"); return
            }
            val mime = contentResolver.getType(file.uri) ?: mimeFor(file.name ?: "")
            val bytes = contentResolver.openInputStream(file.uri)?.use { it.readBytes() } ?: byteArrayOf()
            val out = socket.getOutputStream()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\nAccess-Control-Allow-Origin: *\r\n\r\n".toByteArray(Charsets.US_ASCII))
            if (method != "HEAD") out.write(bytes)
            out.flush()
        } catch (_: Exception) {
            try { socket.close() } catch (_: Exception) {}
        } finally {
            try { if (!wsClients.any { it.socket === socket }) socket.close() } catch (_: Exception) {}
        }
    }

    private fun handleWebSocket(socket: Socket, input: BufferedInputStream, headers: Map<String, String>) {
        val key = headers["sec-websocket-key"] ?: run { socket.close(); return }
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.US_ASCII))
        )
        val output = socket.getOutputStream()
        output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.US_ASCII))
        output.flush()
        val client = WsClient(socket, output)
        wsClients.add(client)
        broadcast("{\"type\":\"presence\",\"count\":${wsClients.size}}", client)
        try {
            while (active.get() && !socket.isClosed) {
                val first = input.read()
                if (first < 0) break
                val second = input.read()
                if (second < 0) break
                val opcode = first and 0x0F
                val masked = (second and 0x80) != 0
                var length = (second and 0x7F).toLong()
                if (length == 126L) {
                    val a = input.read(); val b = input.read()
                    if (a < 0 || b < 0) break
                    length = ((a shl 8) or b).toLong()
                } else if (length == 127L) {
                    length = 0
                    repeat(8) {
                        val b = input.read()
                        if (b < 0) throw java.io.EOFException()
                        length = (length shl 8) or b.toLong()
                    }
                }
                if (length > MAX_WS_MESSAGE) {
                    writeWsFrame(output, 8, byteArrayOf(3, 0xF1.toByte()))
                    break
                }
                val mask = if (masked) ByteArray(4).also { if (input.read(it) != 4) throw java.io.EOFException() } else null
                val payload = ByteArray(length.toInt())
                var offset = 0
                while (offset < payload.size) {
                    val n = input.read(payload, offset, payload.size - offset)
                    if (n < 0) throw java.io.EOFException()
                    offset += n
                }
                if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                when (opcode) {
                    1 -> broadcast(String(payload, Charsets.UTF_8), null)
                    8 -> { writeWsFrame(output, 8, payload); break }
                    9 -> writeWsFrame(output, 10, payload)
                    10 -> { }
                }
            }
        } catch (_: Exception) {
        } finally {
            wsClients.remove(client)
            try { socket.close() } catch (_: Exception) {}
            broadcast("{\"type\":\"presence\",\"count\":${wsClients.size}}", null)
        }
    }

    private fun broadcast(message: String, except: WsClient?) {
        val payload = message.toByteArray(Charsets.UTF_8)
        val snapshot = synchronized(wsClients) { wsClients.toList() }
        for (client in snapshot) {
            if (client === except) continue
            try { synchronized(client.output) { writeWsFrame(client.output, 1, payload) } }
            catch (_: Exception) {
                wsClients.remove(client)
                try { client.socket.close() } catch (_: Exception) {}
            }
        }
    }

    private fun writeWsFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        synchronized(output) {
            output.write(0x80 or opcode)
            when {
                payload.size < 126 -> output.write(payload.size)
                payload.size <= 65535 -> {
                    output.write(126); output.write((payload.size shr 8) and 0xFF); output.write(payload.size and 0xFF)
                }
                else -> {
                    output.write(127)
                    for (shift in 56 downTo 0 step 8) output.write((payload.size.toLong() shr shift).toInt() and 0xFF)
                }
            }
            output.write(payload)
            output.flush()
        }
    }

    private fun normalizeWebSocketPath(value: String): String {
        val clean = value.trim().replace(Regex("[^a-zA-Z0-9/_-]"), "")
        return ("/" + clean.trim('/')).take(80).ifBlank { "/ws" }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.isEmpty()) null else out.toString()
            if (b == 10) break
            if (b != 13 && out.length < 8192) out.append(b.toChar())
        }
        return out.toString()
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"; "css" -> "text/css"; "js", "mjs" -> "application/javascript"
        "json" -> "application/json"; "svg" -> "image/svg+xml"; "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; "gif" -> "image/gif"
        "ico" -> "image/x-icon"; "txt" -> "text/plain"; "woff" -> "font/woff"; "woff2" -> "font/woff2"
        "mp4" -> "video/mp4"; "pdf" -> "application/pdf"; else -> "application/octet-stream"
    }

    private fun respond(out: OutputStream, code: Int, reason: String, body: ByteArray, mime: String) {
        val header = "HTTP/1.1 $code $reason\r\nContent-Type: $mime\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII)); out.write(body); out.flush()
    }

    @Synchronized private fun stopSocketOnly() {
        active.set(false)
        try { server?.close() } catch (_: Exception) {}
        server = null
        val snapshot = synchronized(wsClients) { wsClients.toList() }
        wsClients.clear()
        snapshot.forEach { try { it.socket.close() } catch (_: Exception) {} }
        stopMdns()
    }

    private fun stopServer() {
        stopSocketOnly()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopSocketOnly()
        try { networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } } catch (_: Exception) {}
        clients.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
