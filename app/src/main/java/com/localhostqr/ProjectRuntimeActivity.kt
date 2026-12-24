package com.localhostqr

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import org.json.JSONArray

class ProjectRuntimeActivity : Activity() {
    companion object {
        const val EXTRA_PROJECT_ID = "project_id"
        const val EXTRA_PROJECT_NAME = "project_name"
        const val EXTRA_TREE_URI = "tree_uri"
        const val EXTRA_PORT = "port"
        private const val PICK_FOLDER = 2401
    }

    private val handler = Handler(Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 1200)
        }
    }

    private var projectId = ""
    private var projectName = "Proyecto"
    private var port = 8080
    private var treeUri: Uri? = null
    private var analysis: ProjectAnalysis? = null
    private var workspace: File? = null
    private var lastQrAddress = ""
    private var operationInProgress = false

    private lateinit var folderLabel: TextView
    private lateinit var analysisLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var urlLabel: TextView
    private lateinit var consoleLabel: TextView
    private lateinit var qrImage: ImageView
    private lateinit var runtimeLabel: TextView
    private lateinit var importButton: Button
    private lateinit var installButton: Button
    private lateinit var startButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectId = intent.getStringExtra(EXTRA_PROJECT_ID).orEmpty()
        projectName = intent.getStringExtra(EXTRA_PROJECT_NAME) ?: "Proyecto"
        port = intent.getIntExtra(EXTRA_PORT, 8080).coerceIn(1024, 65535)
        treeUri = intent.getStringExtra(EXTRA_TREE_URI)?.let(Uri::parse)
        buildUi()
        refreshFolderLabel()
        analyse()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshTask)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshTask)
        super.onPause()
    }

    private fun buildUi() {
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LhrTheme.BACKGROUND)
        }
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(28))
        }

        // ── Encabezado y estado ──────────────────────────────
        val header = LhrTheme.card(this)
        header.addView(LhrTheme.heading(this, projectName, 24f))
        header.addView(LhrTheme.label(this, "V2.1 · Runtime local · mini-VPS"))
        statusLabel = LhrTheme.value(this, "Estado: comprobando…", 14f)
        statusLabel.setPadding(dp(12), dp(8), dp(12), dp(8))
        statusLabel.background = LhrTheme.pill(this, LhrTheme.MUTED)
        header.addView(statusLabel)
        content.addView(header, cardMargins())

        // ── Carpeta del proyecto ─────────────────────────────
        val folderCard = LhrTheme.card(this, "CARPETA DEL PROYECTO")
        folderLabel = LhrTheme.label(this, "Ninguna carpeta seleccionada")
        folderCard.addView(folderLabel)
        folderCard.addView(button("Seleccionar carpeta") { chooseFolder() })
        importButton = button("Importar / actualizar proyecto", LhrTheme.ButtonStyle.PRIMARY) { importWorkspace() }
        folderCard.addView(importButton)
        content.addView(folderCard, cardMargins())

        // ── Detección automática ─────────────────────────────
        val analysisCard = LhrTheme.card(this, "ANÁLISIS DEL PROYECTO")
        analysisLabel = LhrTheme.label(this, "Selecciona una carpeta para analizar el proyecto.")
        analysisCard.addView(analysisLabel)
        analysisCard.addView(button("Volver a analizar") { analyse() })
        runtimeLabel = LhrTheme.label(this, "Comprobando runtimes incluidos…")
        analysisCard.addView(runtimeLabel)
        content.addView(analysisCard, cardMargins())

        // ── Ejecución ────────────────────────────────────────
        val runtimeCard = LhrTheme.card(this, "EJECUCIÓN")
        runtimeCard.addView(LhrTheme.label(this, "Puerto: $port · el servidor se enlaza a 0.0.0.0 para que otros dispositivos de la red puedan conectarse."))
        installButton = button("Instalar / actualizar dependencias") { launchRuntime(ProjectRuntimeService.ACTION_INSTALL) }
        runtimeCard.addView(installButton)
        startButton = button("INICIAR PROYECTO", LhrTheme.ButtonStyle.PRIMARY) { launchRuntime(ProjectRuntimeService.ACTION_START) }
        runtimeCard.addView(startButton)
        runtimeCard.addView(button("DETENER PROYECTO", LhrTheme.ButtonStyle.DANGER) { stopProject() })
        content.addView(runtimeCard, cardMargins())

        // ── Dirección y acceso ───────────────────────────────
        val accessCard = LhrTheme.card(this, "DIRECCIÓN Y ACCESO")
        urlLabel = LhrTheme.value(this, "La dirección aparecerá cuando el dispositivo tenga una IP de red.")
        accessCard.addView(urlLabel)
        accessCard.addView(button("Actualizar dirección y QR") { refreshUrlAndQr() })
        qrImage = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        accessCard.addView(qrImage, LinearLayout.LayoutParams(-1, dp(300)))
        accessCard.addView(button("Abrir proyecto en vista previa") { openPreview() })
        content.addView(accessCard, cardMargins())

        // ── Consola ──────────────────────────────────────────
        val consoleCard = LhrTheme.card(this, "CONSOLA DEL PROYECTO")
        consoleCard.addView(button("Actualizar consola") { refreshConsole() })
        consoleLabel = LhrTheme.label(this, "Los mensajes del proceso aparecerán aquí.").apply {
            textSize = 11.5f
            setTextColor(LhrTheme.TEXT)
            setTextIsSelectable(true)
            background = LhrTheme.panel(this@ProjectRuntimeActivity, raised = true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            typeface = android.graphics.Typeface.MONOSPACE
        }
        consoleCard.addView(consoleLabel)
        content.addView(consoleCard, cardMargins())

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun cardMargins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, dp(10), 0, 0)
    }

    private fun analyse() {
        val uri = treeUri
        if (uri == null) {
            analysis = null
            analysisLabel.text = "Selecciona la carpeta del proyecto."
            updateRuntimeControls()
            return
        }
        try {
            analysis = ProjectDetector.detect(this, uri)
            val result = analysis!!
            analysisLabel.text = buildString {
                append("Tipo: ${result.framework}\n")
                append(result.summary)
                if (result.warning.isNotBlank()) append("\nAviso: ${result.warning}")
                if (result.entryPoint.isNotBlank()) append("\nEntrada: ${result.entryPoint}")
                if (result.requiresNpm) append("\nNecesita instalar dependencias.")
            }
        } catch (error: Exception) {
            analysis = null
            analysisLabel.text = "No se pudo analizar: ${error.message}"
        }
        updateRuntimeControls()
    }

    private fun updateRuntimeControls() {
        val result = analysis
        val runtime = result?.runtimeId ?: ""
        val available = RuntimeCatalog.scan(this).firstOrNull { it.id == runtime }?.availability == RuntimeAvailability.READY
        val usable = result != null && result.supported && (runtime == "static" || available)
        startButton.isEnabled = usable
        installButton.isEnabled = usable && runtime != "static"
        runtimeLabel.text = RuntimeCatalog.scan(this).joinToString("\n") { item ->
            val status = if (item.availability == RuntimeAvailability.READY) "incluido y disponible"
                else "no disponible en esta APK"
            "${item.name}: $status" + (item.version?.let { " · $it" } ?: "")
        }
    }

    private fun chooseFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER)
    }

    @Deprecated("Deprecated API retained for compatibility with the current app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FOLDER && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags)
            treeUri = uri
            persistProjectFolder(uri)
            refreshFolderLabel()
            analyse()
        }
    }

    private fun persistProjectFolder(uri: Uri) {
        val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
        val projects = runCatching { JSONArray(prefs.getString("projects_v2", "[]") ?: "[]") }
            .getOrDefault(JSONArray())
        for (i in 0 until projects.length()) {
            val item = projects.optJSONObject(i) ?: continue
            if (item.optString("id") == projectId) {
                item.put("folder", uri.toString())
                prefs.edit().putString("projects_v2", projects.toString()).apply()
                return
            }
        }
    }

    private fun refreshFolderLabel() {
        val name = treeUri?.let { DocumentFile.fromTreeUri(this, it)?.name }
        folderLabel.text = if (name == null) "Ninguna carpeta seleccionada"
            else "Carpeta: $name\nLos archivos se copian al almacenamiento privado antes de ejecutarse."
    }

    private fun importWorkspace(): File? {
        val uri = treeUri ?: run {
            Toast.makeText(this, "Selecciona una carpeta primero.", Toast.LENGTH_SHORT).show()
            return null
        }
        if (operationInProgress) return null
        operationInProgress = true
        importButton.isEnabled = false
        importButton.text = "Importando proyecto…"
        Thread {
            try {
                val copied = ProjectWorkspace.syncFromTree(this, projectId, uri)
                workspace = copied.directory
                runOnUiThread {
                    operationInProgress = false
                    importButton.text = "Importar / actualizar proyecto"
                    importButton.isEnabled = true
                    updateRuntimeControls()
                    Toast.makeText(this, "Importados ${copied.filesCopied} archivos · ${copied.bytesCopied / 1024} KB", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    operationInProgress = false
                    importButton.text = "Importar / actualizar proyecto"
                    importButton.isEnabled = true
                    updateRuntimeControls()
                    Toast.makeText(this, "Error al importar: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
        return null
    }

    private fun workspaceDirectory(): File {
        val safeId = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "project" }
        return File(File(filesDir, "workspaces"), safeId)
    }

    private fun launchRuntime(action: String) {
        if (operationInProgress) {
            Toast.makeText(this, "Ya hay una operación en curso.", Toast.LENGTH_SHORT).show()
            return
        }
        val result = analysis ?: run {
            Toast.makeText(this, "Analiza primero una carpeta.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!result.supported) {
            Toast.makeText(this, result.warning.ifBlank { "Este tipo de proyecto todavía no es compatible." }, Toast.LENGTH_LONG).show()
            return
        }
        if (result.runtimeId == "static") {
            val uri = treeUri ?: return
            val server = Intent(this, WebServerService::class.java).apply {
                this.action = WebServerService.ACTION_START
                putExtra(WebServerService.EXTRA_TREE_URI, uri.toString())
                putExtra(WebServerService.EXTRA_PORT, port)
                putExtra(WebServerService.EXTRA_HOSTNAME, "")
                putExtra(WebServerService.EXTRA_WS_ENABLED, false)
                putExtra(WebServerService.EXTRA_WS_PATH, "/ws")
                putExtra(WebServerService.EXTRA_PROJECT_ID, projectId)
            }
            startService(Intent(this, ProjectRuntimeService::class.java).setAction(ProjectRuntimeService.ACTION_STOP))
            ContextCompat.startForegroundService(this, server)
            Toast.makeText(this, "Servidor estático iniciado en el puerto $port", Toast.LENGTH_SHORT).show()
            refreshUrlAndQr()
            return
        }
        if (RuntimeCatalog.scan(this).firstOrNull { it.id == result.runtimeId }?.availability != RuntimeAvailability.READY) {
            Toast.makeText(this, "El motor ${result.runtimeId} no está incluido en esta APK.", Toast.LENGTH_LONG).show()
            return
        }

        operationInProgress = true
        installButton.isEnabled = false
        startButton.isEnabled = false
        importButton.isEnabled = false
        importButton.text = "Preparando espacio de trabajo…"
        Thread {
            try {
                val uri = treeUri ?: throw IllegalStateException("Selecciona una carpeta.")
                val imported = ProjectWorkspace.syncFromTree(this, projectId, uri)
                runOnUiThread {
                    workspace = imported.directory
                    operationInProgress = false
                    importButton.isEnabled = true
                    importButton.text = "Importar / actualizar proyecto"
                    updateRuntimeControls()
                    launchNativeRuntime(action, result, imported.directory)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    operationInProgress = false
                    importButton.isEnabled = true
                    importButton.text = "Importar / actualizar proyecto"
                    updateRuntimeControls()
                    Toast.makeText(this, "No se pudo importar el proyecto: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun launchNativeRuntime(action: String, result: ProjectAnalysis, directory: File) {
        val service = Intent(this, ProjectRuntimeService::class.java).apply {
            this.action = action
            putExtra(ProjectRuntimeService.EXTRA_PROJECT_ID, projectId)
            putExtra(ProjectRuntimeService.EXTRA_RUNTIME_ID, result.runtimeId)
            putExtra(ProjectRuntimeService.EXTRA_PROJECT_DIR, directory.absolutePath)
            putExtra(ProjectRuntimeService.EXTRA_FRAMEWORK, result.framework)
            putExtra(ProjectRuntimeService.EXTRA_ENTRY, result.entryPoint)
            putStringArrayListExtra(ProjectRuntimeService.EXTRA_ARGS, ArrayList(result.launchArguments))
            putExtra(ProjectRuntimeService.EXTRA_PORT, port)
        }
        startService(Intent(this, WebServerService::class.java).setAction(WebServerService.ACTION_STOP))
        ContextCompat.startForegroundService(this, service)
        refreshConsole()
        refreshStatus()
    }

    private fun stopProject() {
        startService(Intent(this, ProjectRuntimeService::class.java).setAction(ProjectRuntimeService.ACTION_STOP))
        startService(Intent(this, WebServerService::class.java).setAction(WebServerService.ACTION_STOP))
        Toast.makeText(this, "Orden de detención enviada.", Toast.LENGTH_SHORT).show()
        refreshStatus()
    }

    private fun refreshStatus() {
        val state = ProcessStateStore.snapshot(this)
        if (state.projectId != projectId) {
            statusLabel.text = "Estado: Este proyecto no tiene un proceso registrado."
            statusLabel.setTextColor(LhrTheme.MUTED)
            statusLabel.background = LhrTheme.pill(this, LhrTheme.MUTED)
            refreshUrlAndQr()
            return
        }
        val text = when (state.status) {
            "RUNNING" -> "En ejecución · ${state.runtimeId} · PID ${state.pid} · puerto ${state.port}"
            "STARTING" -> "Iniciando ${state.runtimeId}…"
            "INSTALLING" -> "Instalando dependencias…"
            "FAILED" -> "Error: ${state.lastError}"
            "STOPPED" -> if (state.lastError.isNotBlank()) "Detenido · ${state.lastError}" else "Detenido"
            else -> state.status
        }
        val color = LhrTheme.statusColor(state.status)
        statusLabel.text = "Estado: $text"
        statusLabel.setTextColor(color)
        statusLabel.background = LhrTheme.pill(this, color)
        if (state.projectId == projectId) refreshConsole()
        refreshUrlAndQr()
    }

    private fun refreshConsole() {
        if (::consoleLabel.isInitialized) consoleLabel.text = RuntimeLogStore.read(this, projectId, 100)
    }

    private fun refreshUrlAndQr() {
        if (!::urlLabel.isInitialized) return
        val ip = localIp()
        val address = if (ip.isNotBlank()) "http://$ip:$port/" else "No se detectó una IP local."
        urlLabel.text = address
        if (address == lastQrAddress) return
        lastQrAddress = address
        if (ip.isNotBlank()) {
            runCatching {
                val matrix = QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, 500, 500)
                val bitmap = android.graphics.Bitmap.createBitmap(500, 500, android.graphics.Bitmap.Config.RGB_565)
                for (x in 0 until 500) for (y in 0 until 500) {
                    bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
                }
                qrImage.setImageBitmap(bitmap)
            }
        } else qrImage.setImageDrawable(null)
    }

    private fun localIp(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            val all = mutableListOf<String>()
            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()
                if (!network.isUp || network.isLoopback) continue
                val addresses = network.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && address.isSiteLocalAddress && !address.isLoopbackAddress) {
                        address.hostAddress?.let { all.add(it) }
                    }
                }
            }
            all.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
                ?: all.firstOrNull().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun openPreview() {
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl("http://127.0.0.1:$port/")
        }
        LhrTheme.dialog(this).setTitle("Vista previa · $projectName")
            .setView(web).setPositiveButton("Cerrar", null).show()
    }

    private fun section(value: String) = LhrTheme.sectionLabel(this, value.uppercase())

    private fun text(value: String, size: Float, bold: Boolean) = if (bold) {
        LhrTheme.value(this, value, size)
    } else {
        LhrTheme.label(this, value).apply { textSize = size }
    }

    private fun button(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) = Button(this).apply {
        text = value
        LhrTheme.styleButton(this@ProjectRuntimeActivity, this, style)
        setOnClickListener { action() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
