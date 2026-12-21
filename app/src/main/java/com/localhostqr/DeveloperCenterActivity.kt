package com.localhostqr

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import android.os.StatFs
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import java.io.File
import java.text.DateFormat
import java.util.Date

class DeveloperCenterActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var mainScroll: ScrollView
    private val sectionViews = linkedMapOf<String, View>()
    private val screenBackground = LhrTheme.BACKGROUND
    private val foreground = LhrTheme.TEXT
    private val muted = LhrTheme.MUTED
    private val cardColor = LhrTheme.SURFACE
    private lateinit var updateStatus: TextView
    private var checkingUpdates = false
    private var runningRuntimeTest = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(screenBackground)
        }
        mainScroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(30))
        }
        mainScroll.addView(content)
        root.addView(mainScroll, LinearLayout.LayoutParams(-1, -1))
        setContentView(root)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) {
            render()
            checkForRuntimeUpdates(force = false)
        }
    }

    private fun render() {
        content.removeAllViews()
        sectionViews.clear()
        val navigationButton = actionButton("☰  Menú de navegación") { }
        navigationButton.setOnClickListener { showNavigationMenu(navigationButton) }
        content.addView(navigationButton)
        content.addView(text("LocalHost QR", 27f, true, foreground))
        content.addView(text("V2.02 · Centro de desarrolladores", 14f, true, LhrTheme.ACCENT))
        content.addView(text("Tu entorno de desarrollo local, organizado en un solo panel.", 14f, false, muted))
        content.addView(actionButton("Actualizar información") { render() })
        content.addView(actionButton("Abrir terminal interactiva") {
            val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            startActivity(Intent(this, TerminalActivity::class.java).putExtra(
                ProjectRuntimeActivity.EXTRA_PROJECT_ID,
                prefs.getString("selected_project", "default") ?: "default"
            ))
        })
        content.addView(actionButton("Administrar proyectos · runtimes y consola") {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        })
        content.addView(actionButton("Volver al hosting") {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        })

        addSection("Estado del sistema")
        addSystemCard()

        addSection("Administrador de procesos")
        addProcessCard()

        addSection("Runtimes instalados")
        RuntimeCatalog.scan(this).forEach { addRuntimeCard(it) }
        content.addView(actionButton("Ejecutar autoprueba Node · npm · Python · pip") {
            val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            val projectId = prefs.getString("selected_project", "default") ?: "default"
            if (runningRuntimeTest) return@actionButton
            runningRuntimeTest = true
            RuntimeDiagnostics.run(this, projectId) { result ->
                runningRuntimeTest = false
                AlertDialog.Builder(this)
                    .setTitle(if (result.ok) "Motores verificados" else "Se encontraron problemas")
                    .setMessage(result.report)
                    .setPositiveButton("Aceptar", null)
                    .show()
            }
        })
        content.addView(text(
            "Motores incluidos en la APK ARM64: Node.js 26.13.0 + npm/Corepack y CPython 3.14.10 + biblioteca estándar/pip. Ejecuta servidores desde el administrador de proyectos, consulta la consola y comparte la URL/QR local. No se requiere Termux. Algunos paquetes nativos de Node/Python requieren binarios Android compatibles y no pueden compilarse en el teléfono.",
            12f, false, muted
        ))

        addSection("Proyectos")
        addProjects()

        addSection("Actualizaciones")
        updateStatus = text(
            "Los pequeños cambios de los motores se pueden descargar por separado. El código de la app requiere una APK.",
            13f, false, muted
        )
        content.addView(updateStatus)
        content.addView(actionButton("Buscar actualizaciones de motores") {
            checkForRuntimeUpdates(force = true)
        })
    }

    private fun showNavigationMenu(anchor: Button) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add("Inicio · Hosting").setOnMenuItemClickListener {
            startActivity(Intent(this, MainActivity::class.java)); finish(); true
        }
        menu.menu.add("Terminal interactiva").setOnMenuItemClickListener {
            val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            startActivity(Intent(this, TerminalActivity::class.java).putExtra(
                ProjectRuntimeActivity.EXTRA_PROJECT_ID,
                prefs.getString("selected_project", "default") ?: "default"
            )); true
        }
        menu.menu.add("Proyectos y archivos").setOnMenuItemClickListener {
            startActivity(Intent(this, MainActivity::class.java)); finish(); true
        }
        menu.menu.add("Recursos del sistema").setOnMenuItemClickListener {
            scrollToSection("Estado del sistema"); true
        }
        menu.menu.add("Procesos activos").setOnMenuItemClickListener {
            scrollToSection("Administrador de procesos"); true
        }
        menu.menu.add("Motores Node y Python").setOnMenuItemClickListener {
            scrollToSection("Runtimes instalados"); true
        }
        menu.menu.add("Proyectos").setOnMenuItemClickListener {
            scrollToSection("Proyectos"); true
        }
        menu.menu.add("Actualizaciones").setOnMenuItemClickListener {
            scrollToSection("Actualizaciones"); true
        }
        menu.menu.add("SQL Studio").setOnMenuItemClickListener {
            val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            val raw = prefs.getString("projects_v2", "[]") ?: "[]"
            val projects = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
            val selected = prefs.getString("selected_project", "") ?: ""
            var name = "Proyecto"
            var port = 8080
            for (i in 0 until projects.length()) {
                val item = projects.optJSONObject(i) ?: continue
                if (item.optString("id") == selected) {
                    name = item.optString("name", name)
                    port = item.optInt("port", port)
                    break
                }
            }
            startActivity(Intent(this, DatabaseActivity::class.java).apply {
                putExtra(DatabaseActivity.EXTRA_PROJECT_ID, selected.ifBlank { "default" })
                putExtra(DatabaseActivity.EXTRA_PROJECT_NAME, name)
                putExtra(DatabaseActivity.EXTRA_PORT, port)
                putExtra(DatabaseActivity.EXTRA_API_BASE, "")
            }); true
        }
        menu.show()
    }

    private fun checkForRuntimeUpdates(force: Boolean) {
        if (checkingUpdates || !::updateStatus.isInitialized) return
        checkingUpdates = true
        updateStatus.text = "Comprobando actualizaciones…"
        RuntimeUpdateManager.checkAndInstall(this, force) { message ->
            checkingUpdates = false
            updateStatus.text = message
        }
    }

    private fun addSystemCard() {
        val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val stat = StatFs(filesDir.absolutePath)
        val totalStorage = stat.totalBytes
        val availableStorage = stat.availableBytes
        val processMemoryKb = runCatching {
            manager.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss ?: 0
        }.getOrDefault(0)
        val cpuLoad = runCatching {
            File("/proc/loadavg").readText(Charsets.UTF_8).trim().split(Regex("\\s+")).take(3).joinToString(" / ")
        }.getOrDefault("No disponible")
        val body = "RAM disponible: ${formatBytes(memory.availMem)} de ${formatBytes(memory.totalMem)}" +
            "\nMemoria usada por LocalHost QR: ${formatBytes(processMemoryKb * 1024L)}" +
            "\nCarga CPU (1/5/15 min): $cpuLoad" +
            "\nAlmacenamiento disponible: ${formatBytes(availableStorage)} de ${formatBytes(totalStorage)}" +
            "\nArquitectura: ${android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "desconocida"}" +
            "\nAndroid: ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"
        addCard("Recursos del dispositivo", body)
    }

    private fun addProcessCard() {
        val state = ProcessStateStore.snapshot(this)
        val projects = readProjects()
        val projectName = projects.optJSONObjectById(state.projectId)?.optString("name")
            ?.takeIf { it.isNotBlank() } ?: state.projectId.ifBlank { "Ninguno" }
        val staleProcess = state.status == "RUNNING" && state.pid > 0 && !ProcessStateStore.isProcessAlive(this)
        val statusLabel = when {
            staleProcess -> "Interrumpido: el proceso anterior ya no está activo"
            state.status == "RUNNING" -> "En ejecución"
            state.status == "STARTING" -> "Iniciando"
            state.status == "FAILED" -> "Error"
            else -> "Detenido"
        }
        val started = if (state.startedAt > 0L) DateFormat.getDateTimeInstance().format(Date(state.startedAt)) else "—"
        val serviceName = when (state.runtimeId) {
            "node" -> "Node.js 26.13.0"
            "python" -> "CPython 3.14.10"
            else -> "Servidor HTTP integrado"
        }
        val body = "Servicio: $serviceName" +
            "\nProyecto: $projectName" +
            "\nEstado: $statusLabel" +
            "\nPuerto: ${if (state.port > 0) state.port else "—"}" +
            "\nPID de la aplicación: ${if (state.pid > 0) state.pid else "—"}" +
            "\nIniciado: $started" +
            (if (state.lastError.isNotBlank()) "\nÚltimo error: ${state.lastError}" else "")
        addCard("Proceso actual", body)

        if ((state.status == "RUNNING" && !staleProcess) || state.status == "STARTING") {
            content.addView(actionButton("Detener proyecto") {
                if (state.runtimeId == "static") {
                    startService(Intent(this, WebServerService::class.java).setAction(WebServerService.ACTION_STOP))
                } else {
                    startService(Intent(this, ProjectRuntimeService::class.java).setAction(ProjectRuntimeService.ACTION_STOP))
                }
                content.postDelayed({ render() }, 500)
            })
        }
    }

    private fun addRuntimeCard(runtime: RuntimeDescriptor) {
        val status = when (runtime.availability) {
            RuntimeAvailability.READY -> "Disponible"
            RuntimeAvailability.NOT_INSTALLED -> "No instalado"
            RuntimeAvailability.PLANNED -> "Planificado"
        }
        val detail = runtime.description +
            (runtime.executablePath?.let { "\nRuta administrada: $it" } ?: "")
        addCard(runtime.name + " · " + status, detail)
    }

    private fun addProjects() {
        val projects = readProjects()
        if (projects.length() == 0) {
            addCard("Sin proyectos", "Crea tu primer proyecto desde la pantalla principal.")
            return
        }
        for (i in 0 until projects.length()) {
            val item = projects.optJSONObject(i) ?: continue
            val name = item.optString("name", "Proyecto ${i + 1}")
            val port = item.optInt("port", 8080)
            val folder = item.optString("folder", "")
            addCard(name, "Puerto configurado: $port\nCarpeta: ${if (folder.isBlank()) "Sin seleccionar" else "Configurada"}")
        }
    }

    private fun readProjects(): JSONArray {
        val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
        return try {
            JSONArray(prefs.getString("projects_v2", "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun JSONArray.optJSONObjectById(id: String): org.json.JSONObject? {
        if (id.isBlank()) return null
        for (i in 0 until length()) {
            val item = optJSONObject(i) ?: continue
            if (item.optString("id") == id) return item
        }
        return null
    }

    private fun addSection(label: String) {
        val section = text(label, 18f, true, foreground).apply {
            setPadding(0, dp(18), 0, dp(7))
        }
        sectionViews[label] = section
        content.addView(section)
    }

    private fun scrollToSection(label: String) {
        val section = sectionViews[label] ?: return
        mainScroll.post { mainScroll.smoothScrollTo(0, section.top) }
    }

    private fun addCard(title: String, body: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = LhrTheme.panel(this@DeveloperCenterActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        card.addView(text(title, 15f, true, foreground))
        card.addView(text(body, 13f, false, muted))
        val params = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        }
        content.addView(card, params)
    }

    private fun actionButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            LhrTheme.styleButton(this@DeveloperCenterActivity, this,
                primary = label.contains("actualizaciones", true) || label.startsWith("Administrar"))
            setOnClickListener { action() }
        }

    private fun text(value: String, size: Float, bold: Boolean, color: Int): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
        }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
