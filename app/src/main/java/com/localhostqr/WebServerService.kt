package com.localhostqr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo
import org.json.JSONObject

class WebServerService : Service() {
    companion object {
        const val ACTION_START = "com.localhostqr.START"
        const val ACTION_STOP = "com.localhostqr.STOP"
        const val EXTRA_TREE_URI = "tree_uri"
        const val EXTRA_PORT = "port"
        const val EXTRA_HOSTNAME = "hostname"
        const val EXTRA_WS_ENABLED = "ws_enabled"
        const val EXTRA_WS_PATH = "ws_path"
        const val EXTRA_PROJECT_ID = "project_id"
        private const val CHANNEL = "localhost_qr_server"
        private const val MAX_API_BODY_BYTES = 8 * 1024 * 1024
        private const val MAX_HTTP_HEADERS_BYTES = 32 * 1024
        private const val MAX_HTTP_HEADER_COUNT = 64
        private const val HTTP_READ_TIMEOUT_MS = 15_000
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_WS_MESSAGE = 65536
    }

    private data class WsClient(val socket: Socket, val output: OutputStream)
    private val active = AtomicBoolean(false)
    private val clients = ThreadPoolExecutor(
        4, 24, 30L, TimeUnit.SECONDS, ArrayBlockingQueue(48),
        ThreadPoolExecutor.AbortPolicy()
    )
    private val wsClients = Collections.synchronizedSet(mutableSetOf<WsClient>())
    private val httpClients = Collections.synchronizedSet(mutableSetOf<Socket>())
    @Volatile private var server: ServerSocket? = null
    @Volatile private var rootUri: Uri? = null
    @Volatile private var port: Int = 8080
    @Volatile private var hostname: String = ""
    @Volatile private var websocketEnabled: Boolean = true
    @Volatile private var websocketPath: String = "/ws"
    @Volatile private var projectId: String = "default"
    @Volatile private var projectDatabase: ProjectDatabase? = null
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
                val nextProjectId = intent.getStringExtra(EXTRA_PROJECT_ID) ?: "default"
                if (projectId != nextProjectId) {
                    stopSocketOnly()
                    synchronized(this) {
                        projectDatabase?.close()
                        projectDatabase = null
                        projectId = nextProjectId
                    }
                } else {
                    projectId = nextProjectId
                }
                ProcessStateStore.markStarting(this, projectId, port)
                startForeground(77, notification("Servidor local activo en el puerto $port"))
                startServer()
            }
        }
        return START_STICKY
    }

    private fun notification(message: String): Notification {
        val stopIntent = PendingIntent.getService(
            this, 78, Intent(this, WebServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 79, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("LocalHost QR")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Detener servidor", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    @Synchronized private fun startServer() {
        if (active.get()) stopSocketOnly()
        val tree = rootUri ?: run {
            ProcessStateStore.markFailed(this, projectId, port, "No se seleccionó una carpeta para alojar.")
            return
        }
        active.set(true)
        Thread {
            try {
                val socket = ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"))
                server = socket
                ProcessStateStore.markRunning(this, projectId, port, android.os.Process.myPid())
                if (hostname.isNotBlank()) publishMdns()
                while (active.get()) {
                    val client = socket.accept()
                    httpClients.add(client)
                    try {
                        clients.execute { handle(client, tree) }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        try {
                            respond(client.getOutputStream(), 503, "Service Unavailable",
                                "Servidor ocupado. Inténtalo de nuevo.".toByteArray(Charsets.UTF_8), "text/plain; charset=utf-8")
                        } catch (_: Exception) {}
                        httpClients.remove(client)
                        try { client.close() } catch (_: Exception) {}
                    }
                }
            } catch (error: Exception) {
                if (active.get()) {
                    active.set(false)
                    ProcessStateStore.markFailed(
                        this,
                        projectId,
                        port,
                        error.message ?: "No se pudo iniciar el servidor."
                    )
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
            socket.soTimeout = HTTP_READ_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val request = readLine(input) ?: return
            val parts = request.split(" ")
            if (parts.size != 3 || !(parts[2] == "HTTP/1.1" || parts[2] == "HTTP/1.0") ||
                !parts[0].matches(Regex("[A-Z]{1,16}"))) {
                respond(socket.getOutputStream(), 400, "Bad Request", byteArrayOf(), "text/plain")
                return
            }
            val method = parts[0]
            val target = parts[1]
            if (!target.startsWith("/") || target.length > 8192) {
                respond(socket.getOutputStream(), 400, "Bad Request", byteArrayOf(), "text/plain")
                return
            }
            val headers = linkedMapOf<String, String>()
            var headerBytes = 0
            var headerCount = 0
            while (true) {
                val line = readLine(input) ?: throw java.io.EOFException("Cabeceras HTTP incompletas.")
                headerBytes += line.length + 2
                if (headerBytes > MAX_HTTP_HEADERS_BYTES ||
                    (line.isNotEmpty() && headerCount >= MAX_HTTP_HEADER_COUNT)) {
                    respond(socket.getOutputStream(), 431, "Request Header Fields Too Large", byteArrayOf(), "text/plain")
                    return
                }
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) {
                    respond(socket.getOutputStream(), 400, "Bad Request", byteArrayOf(), "text/plain")
                    return
                }
                val key = line.substring(0, colon).trim().lowercase()
                if (headers.containsKey(key)) {
                    respond(socket.getOutputStream(), 400, "Bad Request", byteArrayOf(), "text/plain")
                    return
                }
                headers[key] = line.substring(colon + 1).trim()
                headerCount++
            }
            if (headers.containsKey("transfer-encoding")) {
                respond(socket.getOutputStream(), 501, "Not Implemented",
                    "Transfer-Encoding no está soportado; usa Content-Length.".toByteArray(Charsets.UTF_8),
                    "text/plain; charset=utf-8")
                return
            }

            if (websocketEnabled && target.substringBefore("?") == websocketPath &&
                headers["upgrade"]?.equals("websocket", true) == true) {
                handleWebSocket(socket, input, headers, target)
                return
            }

            val decodedPath = URLDecoder.decode(target.substringBefore("?"), "UTF-8")
            if (method == "OPTIONS" && decodedPath.startsWith("/__api/v1")) {
                writeApiResponse(socket, 204, "No Content", byteArrayOf(), "application/json")
                return
            }
            val rawContentLength = headers["content-length"]
            val contentLength = rawContentLength?.toIntOrNull()
            if (rawContentLength != null && (contentLength == null || contentLength < 0)) {
                respond(socket.getOutputStream(), 400, "Bad Request", byteArrayOf(), "text/plain")
                return
            }
            if (headers.containsKey("content-length") && contentLength == null) {
                respond(socket.getOutputStream(), 400, "Bad Request", byteArrayOf(), "text/plain")
                return
            }
            val bodyLength = contentLength ?: 0
            if (bodyLength > MAX_API_BODY_BYTES) {
                writeApiResponse(socket, 413, "Payload Too Large",
                    JSONObject().put("ok", false).put("error", "El cuerpo supera el límite de 8 MB.").toString().toByteArray(Charsets.UTF_8),
                    "application/json")
                return
            }
            val requestBody = if (method == "POST" || method == "PUT" || method == "PATCH" || method == "DELETE")
                readRequestBody(input, bodyLength) else byteArrayOf()

            if (decodedPath.startsWith("/__api/v1")) {
                handleApiRequest(socket, method, decodedPath, headers, requestBody)
                return
            }

            if (method != "GET" && method != "HEAD") {
                respond(socket.getOutputStream(), 405, "Method Not Allowed", "Only GET and HEAD are supported".toByteArray(), "text/plain")
                return
            }
            val path = decodedPath.removePrefix("/")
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
            httpClients.remove(socket)
            try { if (!wsClients.any { it.socket === socket }) socket.close() } catch (_: Exception) {}
        }
    }

    @Synchronized private fun databaseForCurrentProject(): ProjectDatabase {
        val existing = projectDatabase
        if (existing != null) return existing
        return ProjectDatabase(this, projectId).also { projectDatabase = it }
    }

    private fun handleApiRequest(
        socket: Socket,
        method: String,
        path: String,
        headers: Map<String, String>,
        body: ByteArray
    ) {
        val db = databaseForCurrentProject()
        db.recordApiRequest()
        val route = path.removeSuffix("/")
        val token = headers["authorization"]?.let {
            if (it.startsWith("Bearer ", true)) it.substringAfter(" ").trim() else it.trim()
        } ?: ""
        val json = try {
            if (body.isEmpty()) JSONObject() else JSONObject(String(body, Charsets.UTF_8))
        } catch (_: Exception) {
            writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", "JSON no válido."))
            return
        }

        if (route == "/__api/v1/health" && method == "GET") {
            writeApiJson(socket, 200, JSONObject().put("ok", true)
                .put("service", "LocalHost QR API").put("version", 1).put("database", "SQLite"))
            return
        }

        if (route == "/__api/v1/auth/register" && method == "POST") {
            try {
                val result = db.registerUser(json.optString("username"), json.optString("password"))
                writeApiJson(socket, 201, result)
            } catch (error: Exception) {
                writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", error.message ?: "No se pudo registrar el usuario."))
            }
            return
        }
        if (route == "/__api/v1/auth/login" && method == "POST") {
            val result = db.loginUser(json.optString("username"), json.optString("password"))
            if (result == null) writeApiJson(socket, 401, JSONObject().put("ok", false).put("error", "Usuario o contraseña incorrectos."))
            else writeApiJson(socket, 200, result)
            return
        }
        if (route == "/__api/v1/auth/me" && method == "GET") {
            val user = db.sessionUser(token)
            if (user == null) writeApiJson(socket, 401, JSONObject().put("ok", false).put("error", "Sesión inválida o expirada."))
            else writeApiJson(socket, 200, JSONObject().put("ok", true).put("user", user))
            return
        }

        val permission = db.permissionForToken(token) ?: if (db.sessionUser(token) != null) ProjectDatabase.ApiPermission(true, true, false) else null
        if (permission == null) {
            writeApiJson(socket, 401, JSONObject().put("ok", false).put("error", "Falta un token API válido en Authorization: Bearer <token>."))
            return
        }

        when {
            route == "/__api/v1/tables" && method == "GET" && permission.canRead ->
                writeApiJson(socket, 200, JSONObject().put("ok", true).put("tables", db.listTables()))

            route == "/__api/v1/stats" && method == "GET" && permission.canRead -> {
                val stats = db.stats().put("websocketConnections", wsClients.size)
                writeApiJson(socket, 200, JSONObject().put("ok", true).put("stats", stats))
            }

            route == "/__api/v1/query" && method == "POST" -> {
                if (!permission.isAdmin) {
                    writeApiJson(socket, 403, JSONObject().put("ok", false).put("error", "El editor SQL remoto requiere el token administrador."))
                } else {
                    try {
                        val result = db.runSql(json.optString("sql"))
                        writeApiJson(socket, 200, result)
                    } catch (error: Exception) {
                        writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", error.message ?: "Error SQL."))
                    }
                }
            }

            route == "/__api/v1/storage" && method == "GET" && permission.canRead ->
                writeApiJson(socket, 200, JSONObject().put("ok", true).put("files", db.storedFiles()))

            route == "/__api/v1/storage" && method == "POST" && permission.canWrite -> {
                try {
                    val name = json.optString("name")
                    val mime = json.optString("mimeType", "application/octet-stream")
                    val encoded = json.optString("base64")
                    if (encoded.isBlank()) throw IllegalArgumentException("Falta el contenido base64.")
                    val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                    val saved = db.storeFile(name, mime, bytes)
                    writeApiJson(socket, 201, JSONObject().put("ok", true).put("file", saved))
                } catch (error: Exception) {
                    writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", error.message ?: "No se pudo guardar el archivo."))
                }
            }

            route.startsWith("/__api/v1/storage/") && method == "GET" && permission.canRead -> {
                val name = route.removePrefix("/__api/v1/storage/")
                val file = db.storedFile(name)
                if (file == null) writeApiJson(socket, 404, JSONObject().put("ok", false).put("error", "Archivo no encontrado."))
                else writeApiResponse(socket, 200, "OK", file.readBytes(), db.storedMimeType(name))
            }

            route.startsWith("/__api/v1/storage/") && method == "DELETE" && permission.canWrite -> {
                val name = route.removePrefix("/__api/v1/storage/")
                val deleted = db.deleteStoredFile(name)
                writeApiJson(socket, if (deleted) 200 else 404, JSONObject().put("ok", deleted))
            }

            route.startsWith("/__api/v1/data/") && method == "GET" && permission.canRead -> {
                val table = route.removePrefix("/__api/v1/data/")
                try {
                    writeApiJson(socket, 200, db.tableRows(table))
                } catch (error: Exception) {
                    writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", error.message ?: "No se pudo consultar la tabla."))
                }
            }

            route.startsWith("/__api/v1/data/") && method == "POST" && permission.canWrite -> {
                val table = route.removePrefix("/__api/v1/data/")
                try {
                    val id = db.insertRecord(table, json)
                    writeApiJson(socket, 201, JSONObject().put("ok", true).put("insertedId", id))
                } catch (error: Exception) {
                    writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", error.message ?: "No se pudo insertar el registro."))
                }
            }

            route.startsWith("/__api/v1/data/") && (method == "PATCH" || method == "DELETE") && permission.canWrite -> {
                val parts = route.removePrefix("/__api/v1/data/").split("/")
                if (parts.size != 2 || parts[1].toLongOrNull() == null) {
                    writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", "Usa /data/{tabla}/{id} para actualizar o eliminar."))
                } else {
                    try {
                        val table = parts[0]
                        val id = parts[1].toLong()
                        if (method == "PATCH") {
                            val changed = db.updateRecord(table, id, json)
                            writeApiJson(socket, 200, JSONObject().put("ok", true).put("updatedRows", changed))
                        } else {
                            val deleted = db.deleteRecord(table, id)
                            writeApiJson(socket, 200, JSONObject().put("ok", true).put("deletedRows", deleted))
                        }
                    } catch (error: Exception) {
                        writeApiJson(socket, 400, JSONObject().put("ok", false).put("error", error.message ?: "No se pudo modificar el registro."))
                    }
                }
            }

            else -> {
                val required = when {
                    route.startsWith("/__api/v1/data/") || route == "/__api/v1/tables" ||
                        route == "/__api/v1/storage" -> "lectura o escritura"
                    else -> "permisos adecuados"
                }
                writeApiJson(socket, 403, JSONObject().put("ok", false)
                    .put("error", "Ruta no disponible, método incorrecto o token sin " + required + "."))
            }
        }
    }

    private fun readRequestBody(input: BufferedInputStream, length: Int): ByteArray {
        if (length <= 0) return byteArrayOf()
        val body = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(body, offset, length - offset)
            if (count < 0) throw java.io.EOFException("Request body incompleto.")
            offset += count
        }
        return body
    }

    private fun writeApiJson(socket: Socket, status: Int, body: JSONObject) {
        val reason = when (status) {
            200 -> "OK"; 201 -> "Created"; 204 -> "No Content"; 400 -> "Bad Request"
            401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
            413 -> "Payload Too Large"; else -> "Internal Server Error"
        }
        writeApiResponse(socket, status, reason, body.toString().toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
    }

    private fun writeApiResponse(socket: Socket, status: Int, reason: String, body: ByteArray, mime: String) {
        val output = socket.getOutputStream()
        val header = "HTTP/1.1 " + status + " " + reason + "\r\n" +
            "Content-Type: " + mime + "\r\n" +
            "Content-Length: " + body.size + "\r\n" +
            "Connection: close\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, PATCH, DELETE, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Authorization, Content-Type\r\n" +
            "Cache-Control: no-store\r\n\r\n"
        output.write(header.toByteArray(Charsets.US_ASCII))
        if (status != 204) output.write(body)
        output.flush()
    }

    private fun handleWebSocket(socket: Socket, input: BufferedInputStream, headers: Map<String, String>, target: String) {
        val query = target.substringAfter("?", "")
        val params = query.split("&").mapNotNull {
            val pair = it.split("=", limit = 2)
            if (pair.size == 2) URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair[1], "UTF-8") else null
        }.toMap()
        val sessionToken = params["token"] ?: ""
        val db = databaseForCurrentProject()
        if (db.sessionUser(sessionToken) == null) {
            socket.close()
            return
        }
        val key = headers["sec-websocket-key"] ?: run { socket.close(); return }
        if (key.length > 128 || headers["sec-websocket-version"] != "13") {
            socket.close()
            return
        }
        socket.soTimeout = 0
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.US_ASCII))
        )
        val output = socket.getOutputStream()
        output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.US_ASCII))
        output.flush()
        val client = WsClient(socket, output)
        wsClients.add(client)
        updateRuntimeConnections()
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
                if ((first and 0x70) != 0 || !masked || length > MAX_WS_MESSAGE) {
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
            updateRuntimeConnections()
            try { socket.close() } catch (_: Exception) {}
            broadcast("{\"type\":\"presence\",\"count\":${wsClients.size}}", null)
        }
    }

    private fun updateRuntimeConnections() {
        getSharedPreferences("localhostqr_runtime", MODE_PRIVATE).edit()
            .putString("project_id", projectId)
            .putInt("ws_connections", wsClients.size)
            .apply()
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
            if (b != 13) {
                if (out.length >= 8192) throw IllegalArgumentException("Línea HTTP demasiado larga.")
                out.append(b.toChar())
            }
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
        updateRuntimeConnections()
        snapshot.forEach { try { it.socket.close() } catch (_: Exception) {} }
        val openSockets = synchronized(httpClients) { httpClients.toList() }
        httpClients.clear()
        openSockets.forEach { try { it.close() } catch (_: Exception) {} }
        stopMdns()
    }

    private fun stopServer() {
        stopSocketOnly()
        ProcessStateStore.markStopped(this, projectId)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopSocketOnly()
        projectDatabase?.close()
        projectDatabase = null
        try { networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } } catch (_: Exception) {}
        clients.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
