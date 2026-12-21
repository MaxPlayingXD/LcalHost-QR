package com.localhostqr

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class DatabaseActivity : Activity() {
    companion object {
        const val EXTRA_PROJECT_ID = "database_project_id"
        const val EXTRA_PROJECT_NAME = "database_project_name"
        const val EXTRA_API_BASE = "database_api_base"
        const val EXTRA_PORT = "database_port"
        private const val PICK_FILE = 72
        private const val MAX_FILE_SIZE = 5 * 1024 * 1024
    }

    private lateinit var database: ProjectDatabase
    private lateinit var projectId: String
    private lateinit var projectName: String
    private lateinit var apiBase: String
    private lateinit var statsText: TextView
    private lateinit var tablesText: TextView
    private lateinit var tokensText: TextView
    private lateinit var storageText: TextView
    private lateinit var sqlEditor: EditText
    private lateinit var sqlResults: TextView
    private var adminToken = ""
    private lateinit var tabStrip: LinearLayout
    private lateinit var resultsContainer: LinearLayout
    private val queryTabs = mutableListOf<Pair<String, String>>()
    private var activeTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectId = intent.getStringExtra(EXTRA_PROJECT_ID) ?: "default"
        projectName = intent.getStringExtra(EXTRA_PROJECT_NAME) ?: "Proyecto"
        apiBase = (intent.getStringExtra(EXTRA_API_BASE) ?: "").trimEnd('/')
        database = ProjectDatabase(this, projectId)
        adminToken = database.adminToken()
        buildUi()
        refreshDashboard()
    }

    private fun buildUi() {
        queryTabs.clear()
        queryTabs.add("Consulta 1" to "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '_lh_%' ORDER BY name;")
        activeTab = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LhrTheme.BACKGROUND)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 12)
            background = LhrTheme.panel(this@DatabaseActivity, raised = true)
        }
        val navigationButton = button("☰  Menú de navegación") { showNavigationMenu() }
        header.addView(navigationButton)
        header.addView(title("LocalHost SQL Studio", 25f).apply {
            setTextColor(LhrTheme.TEXT)
        })
        header.addView(label(projectName + " · SQLite local").apply {
            setTextColor(LhrTheme.MUTED)
        })
        header.addView(button("← Volver al servidor") { finish() })
        root.addView(header)

        val dashboard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            setBackgroundColor(LhrTheme.SURFACE)
        }
        statsText = label("Calculando estadísticas…").apply {
            setTextColor(LhrTheme.TEXT)
        }
        dashboard.addView(statsText)
        dashboard.addView(button("Actualizar estadísticas") { refreshDashboard() })
        root.addView(dashboard)

        val workspaceScroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 24)
            setBackgroundColor(LhrTheme.BACKGROUND)
        }

        content.addView(title("CONSULTAS SQL", 15f))
        content.addView(label("Pega un script SQL completo: LocalHost QR separa las instrucciones y las ejecuta juntas en una transacción. También puedes ejecutar una sola consulta."))
        val tabScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabScroll.addView(tabStrip)
        content.addView(tabScroll)
        content.addView(button("+ Nueva consulta") { addQueryTab() })

        sqlEditor = EditText(this).apply {
            setText(queryTabs[0].second)
            hint = "SELECT * FROM clientes;"
            minLines = 8
            maxLines = 18
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(LhrTheme.TEXT)
            setHintTextColor(LhrTheme.MUTED)
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 13f
            setPadding(14, 14, 14, 14)
            setBackgroundColor(android.graphics.Color.rgb(15, 23, 42))
        }
        content.addView(sqlEditor, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        actions.addView(button("▶ Ejecutar script") { executeSql() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(button("Limpiar") { sqlEditor.setText("") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(actions)
        content.addView(button("Crear tabla guiada") { prepareCreateTable() })
        content.addView(button("Guardar consulta actual") {
            saveActiveQuery()
            toast("Consulta guardada en esta pestaña")
        })

        content.addView(divider())
        content.addView(title("RESULTADOS", 18f))
        sqlResults = label("Ejecuta una consulta para ver sus resultados.")
        sqlResults.setTextIsSelectable(true)
        content.addView(sqlResults)
        resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6, 0, 6)
        }
        content.addView(resultsContainer)

        content.addView(divider())
        content.addView(title("EXPLORADOR DE BASE DE DATOS", 18f))
        content.addView(label("Explora tablas, estructura, columnas, índices y registros sin tener que escribir cada consulta."))
        tablesText = label("Cargando tablas…")
        content.addView(tablesText)
        content.addView(button("Actualizar explorador") { refreshTables() })
        content.addView(button("Explorar tablas y estructura") { chooseTableToExplore() })
        content.addView(button("Ver esquema e índices") { chooseTableSchema() })

        content.addView(divider())
        content.addView(title("API HTTP Y SEGURIDAD", 18f))
        content.addView(label(if (apiBase.isBlank()) "Inicia el servidor para obtener la dirección de la API." else "API: " + apiBase + "/__api/v1"))
        content.addView(button("Copiar URL de la API") {
            if (apiBase.isBlank()) toast("Inicia el servidor y vuelve a abrir este panel.")
            else copy(apiBase + "/__api/v1", "URL de la API copiada")
        })
        content.addView(button("Copiar token administrador") { copy(adminToken, "Token administrador copiado") })
        content.addView(button("Crear token con permisos limitados") { createScopedToken() })
        content.addView(button("Ver y revocar tokens") { showTokens() })

        content.addView(divider())
        content.addView(title("USUARIOS Y SESIONES", 18f))
        content.addView(label("Las webs pueden registrar usuarios e iniciar sesión mediante la API. Las contraseñas se almacenan con PBKDF2 y las sesiones expiran después de 7 días."))
        content.addView(button("Ver usuarios registrados") { showUsers() })

        content.addView(divider())
        content.addView(title("ALMACENAMIENTO", 18f))
        storageText = label("Cargando archivos…")
        content.addView(storageText)
        content.addView(button("Subir archivo a este proyecto") { chooseStorageFile() })
        content.addView(button("Ver y administrar archivos") { showStorageFiles() })
        content.addView(label("Archivos privados por proyecto · máximo 5 MB por archivo."))

        content.addView(divider())
        content.addView(label("Cada proyecto mantiene su propia base SQLite y sus propios tokens. El servidor debe permanecer activo para que otros dispositivos accedan a la API. HTTP local no cifra el tráfico: utiliza redes de confianza."))

        workspaceScroll.addView(content)
        root.addView(workspaceScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        renderQueryTabs()
    }

    private fun addQueryTab() {
        saveActiveQuery()
        val next = queryTabs.size + 1
        queryTabs.add("Consulta " + next to "")
        activeTab = queryTabs.lastIndex
        sqlEditor.setText("")
        renderQueryTabs()
    }

    private fun saveActiveQuery() {
        if (queryTabs.isEmpty() || activeTab !in queryTabs.indices) return
        queryTabs[activeTab] = queryTabs[activeTab].first to sqlEditor.text.toString()
    }

    private fun renderQueryTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        queryTabs.forEachIndexed { index, tab ->
            val labelText = if (index == activeTab) "● " + tab.first else tab.first
            tabStrip.addView(button(labelText) {
                saveActiveQuery()
                activeTab = index
                sqlEditor.setText(queryTabs[index].second)
                renderQueryTabs()
            })
        }
    }

    private fun chooseTableSchema() {
        val tables = database.listTables()
        if (tables.length() == 0) {
            toast("Todavía no hay tablas de usuario.")
            return
        }
        val names = Array(tables.length()) { tables.getString(it) }
        AlertDialog.Builder(this).setTitle("Estructura de tabla")
            .setItems(names) { _, which -> inspectTableSchema(names[which]) }
            .setNegativeButton("Cerrar", null).show()
    }

    private fun inspectTableSchema(table: String) {
        try {
            val safe = table.replace("\"", "\"\"")
            val columns = database.runSql("PRAGMA table_info(\"" + safe + "\")")
            val indexes = database.runSql("PRAGMA index_list(\"" + safe + "\")")
            val schema = JSONObject()
                .put("table", table)
                .put("columns", columns.optJSONArray("rows") ?: JSONArray())
                .put("indexes", indexes.optJSONArray("rows") ?: JSONArray())
            showJsonDialog("Esquema: " + table, schema)
        } catch (error: Exception) {
            showMessage("Esquema", error.message ?: "No se pudo leer la estructura.")
        }
    }

    private fun renderResultGrid(result: JSONObject) {
        resultsContainer.removeAllViews()
        if (!result.optBoolean("isQuery")) return
        val columns = result.optJSONArray("columns") ?: JSONArray()
        val rows = result.optJSONArray("rows") ?: JSONArray()
        if (columns.length() == 0) return

        val table = android.widget.TableLayout(this).apply {
            isStretchAllColumns = false
            setPadding(4, 4, 4, 4)
        }
        fun cell(value: String, header: Boolean, onClick: (() -> Unit)? = null): TextView {
            return TextView(this).apply {
                text = value
                textSize = 12f
                typeface = if (header) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.MONOSPACE
                setTextColor(if (header) LhrTheme.BACKGROUND else LhrTheme.TEXT)
                setBackgroundColor(if (header) LhrTheme.ACCENT else LhrTheme.SURFACE)
                setPadding(12, 10, 12, 10)
                setOnClickListener { onClick?.invoke() }
            }
        }
        val headerRow = android.widget.TableRow(this)
        for (c in 0 until columns.length()) headerRow.addView(cell(columns.optString(c), true))
        table.addView(headerRow)
        for (r in 0 until rows.length()) {
            val values = rows.optJSONArray(r) ?: JSONArray()
            val rowView = android.widget.TableRow(this)
            for (c in 0 until columns.length()) {
                val raw = values.opt(c)
                val value = if (raw == null || raw == JSONObject.NULL) "NULL" else raw.toString()
                rowView.addView(cell(value.take(120), false) {
                    AlertDialog.Builder(this)
                        .setTitle(columns.optString(c))
                        .setMessage(value)
                        .setPositiveButton("Copiar") { _, _ -> copy(value, "Valor copiado") }
                        .setNegativeButton("Cerrar", null).show()
                })
            }
            table.addView(rowView)
        }
        val horizontal = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            addView(table)
        }
        resultsContainer.addView(horizontal)
        resultsContainer.addView(label(rows.length().toString() + " filas · toca una celda para ver o copiar su valor."))
    }

    private fun showNavigationMenu() {
        val anchor = findViewById<LinearLayout>(android.R.id.content).getChildAt(0) as? LinearLayout
        val button = anchor?.getChildAt(0) as? Button ?: return
        val menu = android.widget.PopupMenu(this, button)
        menu.menu.add("Inicio · Hosting").setOnMenuItemClickListener {
            startActivity(Intent(this, MainActivity::class.java)); finish(); true
        }
        menu.menu.add("Centro de desarrolladores").setOnMenuItemClickListener {
            startActivity(Intent(this, DeveloperCenterActivity::class.java)); finish(); true
        }
        menu.menu.add("Terminal interactiva").setOnMenuItemClickListener {
            startActivity(Intent(this, TerminalActivity::class.java).putExtra(
                ProjectRuntimeActivity.EXTRA_PROJECT_ID, projectId
            )); true
        }
        menu.menu.add("Volver al administrador de proyectos").setOnMenuItemClickListener {
            startActivity(Intent(this, MainActivity::class.java)); finish(); true
        }
        menu.show()
    }

    private fun refreshDashboard() {
        try {
            val stats = database.stats()
            val runtime = getSharedPreferences("localhostqr_runtime", MODE_PRIVATE)
            val activeConnections = if (runtime.getString("project_id", "") == projectId)
                runtime.getInt("ws_connections", 0) else 0
            statsText.text =
                "Conexiones WebSocket activas: " + activeConnections +
                "\nTablas: " + stats.optLong("tables") +
                "\nUsuarios: " + stats.optLong("users") +
                "\nConsultas SQL: " + stats.optLong("queries") +
                "\nPeticiones API: " + stats.optLong("apiRequests") +
                "\nArchivos: " + stats.optLong("storageFiles") +
                "\nAlmacenamiento: " + formatBytes(stats.optLong("storageBytes")) +
                "\nBase de datos: " + formatBytes(stats.optLong("databaseBytes")) +
                "\nTokens: " + stats.optLong("apiTokens")
            refreshTables()
            refreshStorage()
        } catch (error: Exception) {
            statsText.text = "No se pudieron leer las estadísticas: " + error.message
        }
    }

    private fun executeSql() {
        val sql = sqlEditor.text.toString()
        try {
            val result = database.runSql(sql)
            saveActiveQuery()
            sqlResults.text = formatSqlResult(result)
            renderResultGrid(result)
            refreshDashboard()
        } catch (error: Exception) {
            sqlResults.text = "ERROR SQL\n" + (error.message ?: "No se pudo ejecutar la consulta.")
            toast("La consulta SQL falló.")
        }
    }

    private fun formatSqlResult(result: JSONObject): String {
        if (!result.optBoolean("isQuery")) {
            return "Script ejecutado correctamente.\nInstrucciones: " + result.optInt("statementsExecuted", 1) +
                "\nFilas afectadas: " + result.optInt("affectedRows") + "\nTiempo: " + result.optLong("durationMs") + " ms"
        }
        val columns = result.optJSONArray("columns") ?: JSONArray()
        val rows = result.optJSONArray("rows") ?: JSONArray()
        if (columns.length() == 0) return "Script ejecutado: " + result.optInt("statementsExecuted", 1) + " instrucciones. No hay columnas para mostrar."
        val header = (0 until columns.length()).joinToString("  |  ") {
            columns.optString(it).take(28)
        }
        val separator = "─".repeat(header.length.coerceAtMost(160))
        val output = StringBuilder()
        output.append(header).append("\n").append(separator).append("\n")
        for (rowIndex in 0 until rows.length()) {
            val row = rows.optJSONArray(rowIndex) ?: JSONArray()
            val cells = (0 until columns.length()).joinToString("  |  ") { columnIndex ->
                val value = row.opt(columnIndex)
                val text = if (value == null || value == JSONObject.NULL) "NULL" else value.toString()
                text.replace("\n", " ").take(28)
            }
            output.append(cells).append("\n")
        }
        output.append("\n").append(rows.length()).append(" filas · ")
            .append(result.optLong("durationMs")).append(" ms")
        if (result.optBoolean("truncated")) output.append(" · resultado limitado a 1 000 filas")
        return output.toString()
    }

    private fun prepareCreateTable() {
        val nameInput = EditText(this).apply {
            hint = "ej. productos"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this)
            .setTitle("Crear tabla")
            .setMessage("Nombre sencillo para la nueva tabla.")
            .setView(nameInput)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (!name.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,62}")) || name.startsWith("_lh_")) {
                    toast("Nombre de tabla no válido.")
                } else {
                    sqlEditor.setText("CREATE TABLE IF NOT EXISTS \"" + name + "\" (\\n  id INTEGER PRIMARY KEY AUTOINCREMENT,\\n  nombre TEXT NOT NULL,\\n  creado_en TEXT DEFAULT CURRENT_TIMESTAMP\\n);")
                    toast("Revisa el SQL y pulsa Ejecutar SQL.")
                }
            }.show()
    }

    private fun refreshTables() {
        try {
            val tables = database.listTables()
            tablesText.text = if (tables.length() == 0) "Sin tablas creadas todavía." else
                (0 until tables.length()).joinToString("\n") { "• " + tables.getString(it) }
        } catch (error: Exception) {
            tablesText.text = error.message ?: "No se pudieron cargar las tablas."
        }
    }

    private fun chooseTableToExplore() {
        val tables = database.listTables()
        if (tables.length() == 0) {
            toast("Primero crea una tabla con SQL.")
            return
        }
        val names = Array(tables.length()) { tables.getString(it) }
        AlertDialog.Builder(this)
            .setTitle("Selecciona una tabla")
            .setItems(names) { _, which ->
                try {
                    showJsonDialog("Tabla: " + names[which], database.tableRows(names[which]))
                } catch (error: Exception) {
                    showMessage("Error", error.message ?: "No se pudo abrir la tabla.")
                }
            }.setNegativeButton("Cerrar", null).show()
    }

    private fun showUsers() {
        val sql = "SELECT id, username, created_at, active FROM _lh_users ORDER BY id DESC LIMIT 200"
        try {
            showJsonDialog("Usuarios registrados", database.runSql(sql))
        } catch (error: Exception) {
            showMessage("Usuarios", error.message ?: "No se pudo cargar la lista.")
        }
    }

    private fun createScopedToken() {
        val options = arrayOf("Solo lectura", "Lectura y escritura")
        AlertDialog.Builder(this)
            .setTitle("Permisos del nuevo token")
            .setItems(options) { _, selected ->
                try {
                    val token = database.createApiToken(
                        if (selected == 0) "Token de lectura" else "Token de lectura y escritura",
                        true,
                        selected == 1
                    )
                    val value = token.getString("token")
                    AlertDialog.Builder(this)
                        .setTitle("Token creado")
                        .setMessage("Guárdalo ahora. Por seguridad no volverá a mostrarse completo desde la lista.\n\n" + value)
                        .setPositiveButton("Copiar") { _, _ -> copy(value, "Token copiado") }
                        .setNegativeButton("Cerrar", null)
                        .show()
                    refreshDashboard()
                } catch (error: Exception) {
                    showMessage("Token", error.message ?: "No se pudo crear el token.")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showTokens() {
        val tokens = database.listApiTokens()
        val labels = ArrayList<String>()
        val ids = ArrayList<Long>()
        for (i in 0 until tokens.length()) {
            val item = tokens.getJSONObject(i)
            val admin = item.optBoolean("isAdmin")
            labels.add(item.optString("name") + " · " +
                (if (item.optBoolean("canRead")) "leer " else "") +
                (if (item.optBoolean("canWrite")) "escribir " else "") +
                (if (admin) "· administrador" else ""))
            if (!admin) ids.add(item.optLong("id"))
        }
        AlertDialog.Builder(this)
            .setTitle("Tokens del proyecto")
            .setItems(labels.toTypedArray()) { _, selected ->
                val item = tokens.getJSONObject(selected)
                if (item.optBoolean("isAdmin")) {
                    showMessage("Token administrador", "El token principal no se puede revocar desde aquí.")
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Revocar token")
                        .setMessage("Las aplicaciones que usen este token perderán acceso.")
                        .setNegativeButton("Cancelar", null)
                        .setPositiveButton("Revocar") { _, _ ->
                            database.revokeApiToken(item.optLong("id"))
                            refreshDashboard()
                            toast("Token revocado")
                        }.show()
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun chooseStorageFile() {
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(picker, PICK_FILE)
    }

    @Deprecated("Deprecated Android result API retained for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_FILE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            val name = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
            } ?: "archivo"
            val mime = contentResolver.getType(uri) ?: "application/octet-stream"
            val buffer = ByteArrayOutputStream()
            contentResolver.openInputStream(uri)?.use { input ->
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    total += read
                    if (total > MAX_FILE_SIZE) throw IllegalArgumentException("El archivo supera el límite de 5 MB.")
                    buffer.write(chunk, 0, read)
                }
            } ?: throw IllegalStateException("No se pudo abrir el archivo.")
            val saved = database.storeFile(name, mime, buffer.toByteArray())
            toast("Archivo guardado: " + saved.optString("name"))
            refreshDashboard()
        } catch (error: Exception) {
            showMessage("Almacenamiento", error.message ?: "No se pudo guardar el archivo.")
        }
    }

    private fun refreshStorage() {
        val files = database.storedFiles()
        storageText.text = if (files.length() == 0) "Todavía no hay archivos." else
            (0 until files.length()).joinToString("\n") {
                val file = files.getJSONObject(it)
                file.optString("name") + " · " + formatBytes(file.optLong("size"))
            }
    }

    private fun showStorageFiles() {
        val files = database.storedFiles()
        if (files.length() == 0) {
            toast("No hay archivos guardados.")
            return
        }
        val names = Array(files.length()) { files.getJSONObject(it).optString("name") }
        AlertDialog.Builder(this)
            .setTitle("Archivos del proyecto")
            .setItems(names) { _, selected ->
                AlertDialog.Builder(this)
                    .setTitle(names[selected])
                    .setMessage("¿Quieres eliminar este archivo del almacenamiento del proyecto?")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Eliminar") { _, _ ->
                        database.deleteStoredFile(names[selected])
                        refreshDashboard()
                        toast("Archivo eliminado")
                    }.show()
            }.setNegativeButton("Cerrar", null).show()
    }

    private fun showJsonDialog(title: String, json: JSONObject) {
        val text = TextView(this).apply {
            this.text = json.toString(2)
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(18, 14, 18, 14)
        }
        val scroll = ScrollView(this).apply { addView(text) }
        AlertDialog.Builder(this).setTitle(title).setView(scroll)
            .setPositiveButton("Cerrar", null).show()
    }

    private fun showMessage(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("Aceptar", null).show()
    }

    private fun copy(value: String, confirmation: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("LocalHost QR", value))
        toast(confirmation)
    }

    private fun title(value: String, size: Float) = TextView(this).apply {
        text = value; textSize = size
        setTextColor(LhrTheme.TEXT)
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, 18, 0, 6)
    }

    private fun label(value: String) = TextView(this).apply {
        text = value; textSize = 14f
        setTextColor(LhrTheme.MUTED)
        setPadding(0, 8, 0, 7)
    }

    private fun divider() = TextView(this).apply {
        text = "────────────────────────────────"
        setTextColor(LhrTheme.BORDER)
        setPadding(0, 12, 0, 4)
    }

    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        LhrTheme.styleButton(this@DatabaseActivity, this,
            primary = value.contains("Ejecutar", true) || value.contains("Crear", true))
        setOnClickListener { action() }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1024 -> bytes.toString() + " B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}