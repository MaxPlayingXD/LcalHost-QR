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
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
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
        private const val CHANNEL = "localhost_qr_server"
    }

    private val active = AtomicBoolean(false)
    private val clients = Executors.newCachedThreadPool()
    @Volatile private var server: ServerSocket? = null
    @Volatile private var rootUri: Uri? = null
    @Volatile private var port: Int = 8080
    @Volatile private var hostname: String = ""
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
                if (active.get() && hostname.isNotBlank()) {
                    Thread { publishMdns() }.start()
                }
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
                active.set(false)
                stopMdns()
                stopSelf()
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
                setReferenceCounted(false)
                acquire()
            }
            val dns = JmDNS.create(address, hostname)
            val service = ServiceInfo.create("_http._tcp.local.", "LocalHost QR", port, "path=/")
            dns.registerService(service)
            mdns = dns
        } catch (_: Exception) {
            stopMdns()
        }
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
                        val priority = if (name.contains("wlan") || name.contains("ap") || name.contains("wifi")) 0 else 1
                        candidates.add(priority to address)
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
        socket.use { client ->
            try {
                client.soTimeout = 10000
                val input = BufferedInputStream(client.getInputStream())
                val request = readLine(input) ?: return
                val parts = request.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                if (method != "GET" && method != "HEAD") {
                    respond(client.getOutputStream(), 405, "Method Not Allowed", "Only GET and HEAD are supported".toByteArray(), "text/plain")
                    return
                }
                val path = URLDecoder.decode(parts[1].substringBefore("?"), "UTF-8").removePrefix("/")
                if (path.split("/").any { it == ".." }) {
                    respond(client.getOutputStream(), 403, "Forbidden", byteArrayOf(), "text/plain"); return
                }
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                }
                val root = DocumentFile.fromTreeUri(this, treeUri)
                if (root == null) {
                    respond(client.getOutputStream(), 500, "Storage Unavailable", byteArrayOf(), "text/plain")
                    return
                }
                var file: DocumentFile = root
                if (path.isNotEmpty()) {
                    for (segment in path.split("/").filter { it.isNotEmpty() }) {
                        val child = file.findFile(segment)
                        if (child == null) {
                            respond(client.getOutputStream(), 404, "Not Found", "File not found".toByteArray(), "text/plain")
                            return
                        }
                        file = child
                    }
                }
                if (file.isDirectory) {
                    val index = file.findFile("index.html") ?: file.findFile("index.htm")
                    if (index == null) {
                        respond(client.getOutputStream(), 403, "Forbidden", "No index.html in this folder".toByteArray(), "text/plain")
                        return
                    }
                    file = index
                }
                if (!file.isFile) {
                    respond(client.getOutputStream(), 404, "Not Found", byteArrayOf(), "text/plain"); return
                }
                val mime = contentResolver.getType(file.uri) ?: mimeFor(file.name ?: "")
                val bytes = contentResolver.openInputStream(file.uri)?.use { it.readBytes() } ?: byteArrayOf()
                val out = client.getOutputStream()
                val header = "HTTP/1.1 200 OK\r\nContent-Type: $mime; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\nAccess-Control-Allow-Origin: *\r\n\r\n"
                out.write(header.toByteArray(Charsets.US_ASCII))
                if (method != "HEAD") out.write(bytes)
                out.flush()
            } catch (_: Exception) {
                try { respond(client.getOutputStream(), 500, "Internal Server Error", byteArrayOf(), "text/plain") } catch (_: Exception) {}
            }
        }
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
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs" -> "application/javascript"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "ico" -> "image/x-icon"
        "txt" -> "text/plain"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "mp4" -> "video/mp4"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }

    private fun respond(out: OutputStream, code: Int, reason: String, body: ByteArray, mime: String) {
        val header = "HTTP/1.1 $code $reason\r\nContent-Type: $mime\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII)); out.write(body); out.flush()
    }

    @Synchronized private fun stopSocketOnly() {
        active.set(false)
        try { server?.close() } catch (_: Exception) {}
        server = null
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
