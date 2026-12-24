package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

class MainActivity : Activity() {
    companion object { const val PREFERENCES_NAME = "localhostqr_main" }
    private data class Project(val id: String = UUID.randomUUID().toString(), var name: String,
        var folder: String = "", var port: Int = 8080, var hostname: String = "localhostqr",
        var mdns: Boolean = true, var websocket: Boolean = true, var wsPath: String = "/ws")
    private val pickFolder = 41
    private val projects = mutableListOf<Project>()
    private lateinit var projectSpinner: Spinner
    private lateinit var folderText: TextView
    private lateinit var statusText: TextView
    private lateinit var addressesText: TextView
    private lateinit var urlText: TextView
    private lateinit var qrImage: ImageView
    private lateinit var customUrl: EditText
    private lateinit var portInput: EditText
    private lateinit var hostnameInput: EditText
    private lateinit var hostnameEnabled: CheckBox
    private lateinit var websocketEnabled: CheckBox
    private lateinit var websocketPathInput: EditText
    private var selectedId = ""
    private var folderUri: Uri? = null
    private var loadingProject = false
    private var running = false
    private var localUrl = ""
    private var preferredIp = ""
    private val current: Project? get() = projects.firstOrNull { it.id == selectedId }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        migrateLegacyPreferences()
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        loadProjects()
        buildUi()
        refreshProjectList()
        detectAddresses()
        RuntimeUpdateManager.checkAndInstall(this, force = false) { message ->
            if (message.startsWith("Motores actualizados")) toast(message)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::projectSpinner.isInitialized) {
            projects.clear()
            loadProjects()
            refreshProjectList()
        }
    }

    /**
     * Move projects/configuration from Activity.getPreferences() to the shared
     * app preference file used by Developer Center. Existing installations keep
     * their projects and settings during the v2 upgrade.
     */
    private fun migrateLegacyPreferences() {
        val target = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        if (target.contains("projects_v2")) return
        val legacy = getPreferences(0)
        val values = legacy.all
        if (values.isEmpty()) return
        val editor = target.edit()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        editor.apply()
    }

    private fun loadProjects() {
        val prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val raw = prefs.getString("projects_v2", null)
        if (!raw.isNullOrBlank()) try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                projects.add(Project(o.optString("id", UUID.randomUUID().toString()),
                    o.optString("name", "Proyecto " + (i + 1)), o.optString("folder", ""),
                    o.optInt("port", 8080).coerceIn(1024, 65535), o.optString("hostname", "localhostqr"),
                    o.optBoolean("mdns", true), o.optBoolean("websocket", true),
                    normalizeWsPath(o.optString("wsPath", "/ws"))))
            }
        } catch (_: Exception) { projects.clear() }
        if (projects.isEmpty()) projects.add(Project(name = "Mi primer proyecto",
            folder = prefs.getString("folder", "") ?: "",
            hostname = prefs.getString("hostname", "localhostqr") ?: "localhostqr",
            mdns = prefs.getBoolean("hostname_enabled", true)))
        selectedId = prefs.getString("selected_project", projects.first().id) ?: projects.first().id
        if (current == null) selectedId = projects.first().id
        persistProjects()
    }

    private fun persistProjects() {
        val array = JSONArray()
        projects.forEach { p -> array.put(JSONObject().apply {
            put("id", p.id); put("name", p.name); put("folder", p.folder); put("port", p.port)
            put("hostname", p.hostname); put("mdns", p.mdns); put("websocket", p.websocket); put("wsPath", p.wsPath)
        }) }
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit().putString("projects_v2", array.toString())
            .putString("selected_project", selectedId).apply()
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(LhrTheme.dp(this@MainActivity, 16), LhrTheme.dp(this@MainActivity, 14), LhrTheme.dp(this@MainActivity, 16), LhrTheme.dp(this@MainActivity, 28))
        }

        // ── Encabezado ────────────────────────────────────
        val header = LhrTheme.card(this)
        header.addView(LhrTheme.label(this,
            "V2.2 · mini-VPS local organizado por proyectos: webs estáticas, Node.js, Python, base de datos SQL y editor de código, con QR de acceso."))
        header.addView(LhrTheme.label(this,
            "Usa el menú (arriba a la derecha) para saltar a Consolas, Archivos, Base de datos, Editor, Espacio y Developer Center."))
        header.addView(button("Abrir Developer Center") { startActivity(Intent(this, DeveloperCenterActivity::class.java)) })
        content.addView(header, cardMargins())

        // ── Proyecto activo ───────────────────────────────
        val projectCard = LhrTheme.card(this, "PROYECTO ACTIVO")
        projectSpinner = Spinner(this)
        projectSpinner.background = LhrTheme.field(this)
        projectSpinner.setPopupBackgroundDrawable(LhrTheme.panel(this, raised = true))
        projectSpinner.setPadding(LhrTheme.dp(this, 8), LhrTheme.dp(this, 6), LhrTheme.dp(this, 8), LhrTheme.dp(this, 6))
        projectCard.addView(projectSpinner)
        projectCard.addView(LhrTheme.row(this,
            smallButton("＋ Nuevo") { createProject() },
            smallButton("Renombrar") { renameProject() },
            smallButton("Eliminar") { deleteProject() }))
        projectCard.addView(LhrTheme.sectionLabel(this, "ARCHIVOS DEL PROYECTO"))
        folderText = LhrTheme.label(this, "Ninguna carpeta seleccionada")
        projectCard.addView(folderText)
        projectCard.addView(button("Seleccionar carpeta de este proyecto") { chooseFolder() })
        projectCard.addView(button("IMPORTAR · EJECUTAR · CONSOLA", LhrTheme.ButtonStyle.PRIMARY) { openRuntimeManager() })
        projectCard.addView(button("ABRIR ARCHIVOS DEL PROYECTO") {
            startActivity(Intent(this, FileExplorerActivity::class.java))
        })
        content.addView(projectCard, cardMargins())

        // ── Servidor ──────────────────────────────────
        val serverCard = LhrTheme.card(this, "SERVIDOR")
        serverCard.addView(LhrTheme.label(this, "Puerto (1024–65535)"))
        portInput = edit("8080", "8080", true); serverCard.addView(portInput)
        hostnameEnabled = LhrTheme.check(this, "Activar dirección .local (mDNS)")
        serverCard.addView(hostnameEnabled)
        hostnameInput = edit("localhostqr", "Nombre local, por ejemplo: miweb")
        serverCard.addView(hostnameInput)
        serverCard.addView(LhrTheme.label(this, "Si mDNS no funciona en un dispositivo, usa la IP y el mismo puerto."))
        websocketEnabled = LhrTheme.check(this, "WebSocket en tiempo real")
        serverCard.addView(websocketEnabled)
        websocketPathInput = edit("/ws", "Ruta del endpoint, por ejemplo /ws")
        serverCard.addView(websocketPathInput)
        serverCard.addView(LhrTheme.label(this,
            "WebSocket permite chats, paneles en vivo y juegos multijugador sin servicios externos. Endpoint: ws://IP:PUERTO/ruta?token=SESIÓN."))
        serverCard.addView(LhrTheme.row(this,
            smallButton("Base de datos SQL") { openDatabaseManager() },
            smallButton("Editor de código") { startActivity(Intent(this, CodeEditorActivity::class.java)) }))
        serverCard.addView(button("GUARDAR CONFIGURACIÓN") { saveCurrentSettings(); toast("Configuración guardada") })
        serverCard.addView(button("INICIAR SERVIDOR", LhrTheme.ButtonStyle.PRIMARY) { startServer() })
        serverCard.addView(button("DETENER SERVIDOR", LhrTheme.ButtonStyle.DANGER) { stopServer() })
        statusText = LhrTheme.label(this, "Servidor detenido")
        statusText.setTextColor(LhrTheme.MUTED)
        statusText.background = LhrTheme.pill(this, LhrTheme.MUTED)
        statusText.setPadding(LhrTheme.dp(this, 12), LhrTheme.dp(this, 8), LhrTheme.dp(this, 12), LhrTheme.dp(this, 8))
        serverCard.addView(statusText)
        content.addView(serverCard, cardMargins())

        // ── Conexión y QR ───────────────────────────────
        val connectionCard = LhrTheme.card(this, "CONEXIÓN Y CÓDIGO QR")
        connectionCard.addView(LhrTheme.label(this, "Direcciones IP detectadas"))
        addressesText = LhrTheme.label(this, "Buscando direcciones…")
        connectionCard.addView(addressesText)
        connectionCard.addView(button("Actualizar direcciones") { detectAddresses() })
        connectionCard.addView(LhrTheme.sectionLabel(this, "DIRECCIÓN DE ESTE PROYECTO"))
        urlText = LhrTheme.value(this, "Selecciona una carpeta e inicia el servidor.")
        connectionCard.addView(urlText)
        connectionCard.addView(LhrTheme.row(this,
            smallButton("Copiar dirección") {
                if (localUrl.isNotBlank()) {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("URL local", localUrl)); toast("Dirección copiada")
                } else toast("Inicia el servidor primero")
            },
            smallButton("Vista previa") { openPreview() }))
        connectionCard.addView(LhrTheme.sectionLabel(this, "QR PERSONALIZADO"))
        customUrl = edit("", "https://ejemplo.com o http://192.168.1.20")
        connectionCard.addView(customUrl)
        connectionCard.addView(button("Generar QR de la dirección escrita") {
            val value = customUrl.text.toString().trim()
            if (value.startsWith("http://") || value.startsWith("https://")) generateQr(value)
            else toast("Escribe una dirección http:// o https:// válida")
        })
        connectionCard.addView(button("Generar QR de mi web local") {
            if (localUrl.isBlank()) toast("Primero inicia el servidor") else generateQr(localUrl)
        })
        qrImage = ImageView(this).apply {
            adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(LhrTheme.dp(this@MainActivity, 10), LhrTheme.dp(this@MainActivity, 10), LhrTheme.dp(this@MainActivity, 10), LhrTheme.dp(this@MainActivity, 10))
        }
        connectionCard.addView(qrImage, LinearLayout.LayoutParams(-1, LhrTheme.dp(this, 480)))
        connectionCard.addView(LhrTheme.label(this,
            "Todos los dispositivos deben estar en la misma Wi-Fi o hotspot. Cada proyecto conserva su carpeta y configuración aunque cierres la app."))
        content.addView(connectionCard, cardMargins())

        projectSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) {}
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                if (loadingProject || position !in projects.indices) return
                saveCurrentSettings(); selectedId = projects[position].id; persistProjects(); showProject()
            }
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!loadingProject) { saveCurrentSettings(); refreshLocalUrl() }
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        portInput.addTextChangedListener(watcher); hostnameInput.addTextChangedListener(watcher); websocketPathInput.addTextChangedListener(watcher)
        hostnameEnabled.setOnCheckedChangeListener { _, _ -> if (!loadingProject) { saveCurrentSettings(); refreshLocalUrl() } }
        websocketEnabled.setOnCheckedChangeListener { _, _ -> if (!loadingProject) saveCurrentSettings() }
        scroll.addView(content)
        LhrDrawer.install(this, "Proyectos", LhrDrawer.Section.PROJECTS, scroll)
    }

    private fun cardMargins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, LhrTheme.dp(this@MainActivity, 10), 0, 0)
    }

    private fun smallButton(value: String, action: () -> Unit) = Button(this).apply {
        text = value; textSize = 12.5f
        LhrTheme.styleButton(this@MainActivity, this, LhrTheme.ButtonStyle.SECONDARY)
        setPadding(LhrTheme.dp(this@MainActivity, 8), LhrTheme.dp(this@MainActivity, 9), LhrTheme.dp(this@MainActivity, 8), LhrTheme.dp(this@MainActivity, 9))
        minHeight = LhrTheme.dp(this@MainActivity, 40)
        setOnClickListener { action() }
    }
    private fun edit(value: String, hintValue: String, numeric: Boolean = false) = EditText(this).apply {
        setText(value); hint = hintValue; isSingleLine = true
        inputType = if (numeric) 2 else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        LhrTheme.styleEdit(this@MainActivity, this)
    }
    private fun button(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) = Button(this).apply {
        text = value
        LhrTheme.styleButton(this@MainActivity, this, style)
        setOnClickListener { action() }
    }

    private fun refreshProjectList() {
        loadingProject = true
        val adapter = object : android.widget.ArrayAdapter<String>(
            this, android.R.layout.simple_spinner_item, projects.map { it.name }
        ) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View =
              styledSpinnerItem(position, convertView, parent, selected = true)
            override fun getDropDownView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View =
              styledSpinnerItem(position, convertView, parent, selected = false)
        }
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        projectSpinner.adapter = adapter
        projectSpinner.setSelection(projects.indexOfFirst { it.id == selectedId }.coerceAtLeast(0), false)
        loadingProject = false; showProject()
    }

    private fun styledSpinnerItem(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup, selected: Boolean): android.view.View {
        val view = convertView as? TextView ?: TextView(this).apply {
            setPadding(LhrTheme.dp(this@MainActivity, 12), LhrTheme.dp(this@MainActivity, 10), LhrTheme.dp(this@MainActivity, 12), LhrTheme.dp(this@MainActivity, 10))
        }
        view.text = projects.getOrNull(position)?.name.orEmpty()
        view.setTextColor(LhrTheme.TEXT)
        view.textSize = 14.5f
        view.background = if (selected) null else LhrTheme.field(this)
        return view
    }
    private fun showProject() {
        val p = current ?: return
        loadingProject = true
        portInput.setText(p.port.toString()); hostnameInput.setText(p.hostname)
        hostnameEnabled.isChecked = p.mdns; websocketEnabled.isChecked = p.websocket
        websocketPathInput.setText(p.wsPath); folderUri = p.folder.takeIf { it.isNotBlank() }?.let(Uri::parse)
        updateFolderLabel(); loadingProject = false; refreshLocalUrl()
    }
    private fun saveCurrentSettings() {
        val p = current ?: return
        p.port = (portInput.text.toString().toIntOrNull() ?: p.port).coerceIn(1024, 65535)
        p.hostname = cleanHostname(hostnameInput.text.toString()); p.mdns = hostnameEnabled.isChecked
        p.websocket = websocketEnabled.isChecked; p.wsPath = normalizeWsPath(websocketPathInput.text.toString())
        p.folder = folderUri?.toString() ?: p.folder; persistProjects()
    }
    private fun createProject() {
        val input = EditText(this).apply { hint = "Nombre del proyecto"; setText("Nuevo proyecto") }
        LhrTheme.dialog(this).setTitle("Crear proyecto").setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "Proyecto " + (projects.size + 1) }
                val p = Project(name = name, port = nextAvailablePort())
                projects.add(p); selectedId = p.id; persistProjects(); refreshProjectList(); toast("Proyecto creado")
            }.setNegativeButton("Cancelar", null).show()
    }
    private fun renameProject() {
        val p = current ?: return
        val input = EditText(this).apply { setText(p.name); selectAll() }
        LhrTheme.dialog(this).setTitle("Renombrar proyecto").setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                p.name = input.text.toString().trim().ifBlank { p.name }; persistProjects(); refreshProjectList()
            }.setNegativeButton("Cancelar", null).show()
    }
    private fun deleteProject() {
        if (projects.size <= 1) { toast("Debes conservar al menos un proyecto"); return }
        val p = current ?: return
        LhrTheme.dialog(this).setTitle("Eliminar " + p.name + "?")
            .setMessage("Se eliminará su configuración. Los archivos de la carpeta no se borrarán.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Eliminar") { _, _ ->
                projects.remove(p); selectedId = projects.first().id; persistProjects(); refreshProjectList(); toast("Proyecto eliminado")
            }.show()
    }
    private fun nextAvailablePort(): Int {
        val used = projects.map { it.port }.toSet()
        return (8081..65535).firstOrNull { it !in used } ?: 8080
    }
    private fun openRuntimeManager() {
        saveCurrentSettings()
        val project = current ?: return
        startActivity(Intent(this, ProjectRuntimeActivity::class.java).apply {
            putExtra(ProjectRuntimeActivity.EXTRA_PROJECT_ID, project.id)
            putExtra(ProjectRuntimeActivity.EXTRA_PROJECT_NAME, project.name)
            putExtra(ProjectRuntimeActivity.EXTRA_TREE_URI, project.folder)
            putExtra(ProjectRuntimeActivity.EXTRA_PORT, project.port)
        })
    }

    private fun openDatabaseManager() {
        saveCurrentSettings()
        val project = current ?: return
        val host = if (preferredIp.isNotBlank()) "http://" + preferredIp + ":" + project.port
            else localUrl.trimEnd('/')
        startActivity(Intent(this, DatabaseActivity::class.java).apply {
            putExtra(DatabaseActivity.EXTRA_PROJECT_ID, project.id)
            putExtra(DatabaseActivity.EXTRA_PROJECT_NAME, project.name)
            putExtra(DatabaseActivity.EXTRA_API_BASE, host)
            putExtra(DatabaseActivity.EXTRA_PORT, project.port)
        })
    }

    private fun chooseFolder() { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), pickFolder) }

    @Deprecated("Deprecated in Android API, retained for broad compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickFolder && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags); folderUri = uri
            current?.folder = uri.toString(); persistProjects(); updateFolderLabel(); toast("Carpeta guardada en este proyecto")
        }
    }
    private fun updateFolderLabel() {
        val name = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name }
        folderText.text = if (name == null) "Ninguna carpeta seleccionada" else "Carpeta de " + (current?.name ?: "proyecto") + ": " + name
    }
    private fun startServer() {
        saveCurrentSettings()
        startService(Intent(this, ProjectRuntimeService::class.java).setAction(ProjectRuntimeService.ACTION_STOP))
        val p = current ?: return
        val uri = p.folder.takeIf { it.isNotBlank() }?.let(Uri::parse)
        if (uri == null) { toast("Selecciona la carpeta de este proyecto"); return }
        if (p.mdns && p.hostname.isBlank()) { toast("Escribe un nombre local válido"); return }
        val intent = Intent(this, WebServerService::class.java).apply {
            action = WebServerService.ACTION_START
            putExtra(WebServerService.EXTRA_TREE_URI, uri.toString()); putExtra(WebServerService.EXTRA_PORT, p.port)
            putExtra(WebServerService.EXTRA_HOSTNAME, if (p.mdns) p.hostname else "")
            putExtra(WebServerService.EXTRA_WS_ENABLED, p.websocket); putExtra(WebServerService.EXTRA_WS_PATH, p.wsPath)
            putExtra(WebServerService.EXTRA_PROJECT_ID, p.id)
        }
        ContextCompat.startForegroundService(this, intent); running = true
        statusText.text = "Proyecto " + p.name + " activo · puerto " + p.port + " · WebSocket " + if (p.websocket) p.wsPath else "desactivado"
        detectAddresses(p.port)
    }
    private fun stopServer() {
        startService(Intent(this, ProjectRuntimeService::class.java).setAction(ProjectRuntimeService.ACTION_STOP))
        startService(Intent(this, WebServerService::class.java).setAction(WebServerService.ACTION_STOP))
        running = false; statusText.text = "Servidor detenido"
    }
    private fun cleanHostname(value: String): String =
        value.trim().lowercase().removeSuffix(".local").replace(Regex("[^a-z0-9-]"), "-").trim('-').take(40)
    private fun normalizeWsPath(value: String): String {
        val clean = value.trim().replace(Regex("[^a-zA-Z0-9/_-]"), "")
        return ("/" + clean.trim('/')).take(80).ifBlank { "/ws" }
    }
    private fun detectAddresses(port: Int = current?.port ?: 8080) {
        val all = mutableListOf<Pair<String, String>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement(); if (!ni.isUp || ni.isLoopback) continue
                val addresses = ni.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address is Inet4Address && !address.isLoopbackAddress) {
                        val hostAddress = address.hostAddress ?: continue
                        all.add(ni.displayName to hostAddress)
                    }
                }
            }
        } catch (_: Exception) {}
        addressesText.text = if (all.isEmpty()) "No se detectaron IPv4. Activa Wi-Fi/hotspot y vuelve a intentar."
            else all.joinToString("\n") { (iface, ip) -> "$iface  •  $ip" }
        preferredIp = all.firstOrNull { it.second.startsWith("192.168.") || it.second.startsWith("10.") || it.second.startsWith("172.") }?.second
            ?: all.firstOrNull()?.second ?: ""
        refreshLocalUrl(port)
    }
    private fun refreshLocalUrl(port: Int = current?.port ?: 8080) {
        val p = current
        localUrl = when {
            p?.mdns == true && p.hostname.isNotBlank() -> "http://${p.hostname}.local:$port/"
            preferredIp.isNotBlank() -> "http://$preferredIp:$port/"
            else -> ""
        }
        urlText.text = if (localUrl.isBlank()) "No se pudo determinar una dirección local." else localUrl
    }
    private fun generateQr(value: String) {
        try {
            val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 640, 640)
            val bitmap = android.graphics.Bitmap.createBitmap(640, 640, android.graphics.Bitmap.Config.RGB_565)
            for (x in 0 until 640) for (y in 0 until 640)
                bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            qrImage.setImageBitmap(bitmap); toast("QR generado")
        } catch (e: Exception) { toast("No se pudo generar el QR: " + e.message) }
    }
    private fun openPreview() {
        val port = current?.port ?: 8080
        if (!running || localUrl.isBlank()) { toast("Inicia primero el servidor"); return }
        val web = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            webViewClient = WebViewClient(); loadUrl("http://127.0.0.1:$port/")
        }
        LhrTheme.dialog(this).setTitle("Vista previa · " + (current?.name ?: "proyecto"))
            .setView(web).setPositiveButton("Cerrar", null).show()
    }
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
}
