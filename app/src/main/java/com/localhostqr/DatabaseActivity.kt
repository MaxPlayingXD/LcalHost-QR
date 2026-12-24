package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * SQL Studio estilo Supabase: editor oscuro con resaltado, plantillas listas
 * para pegar, resultados en tabla y el panel completo del proyecto (tokens,
 * usuarios, archivos) organizado en tarjetas.
 */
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
    private lateinit var sqlEditor: CodeEditorView
    private lateinit var statusText: TextView
    private lateinit var resultsContainer: LinearLayout
    private lateinit var tabStrip: LinearLayout
    private lateinit var tablesText: TextView
    private lateinit var storageText: TextView
    private var adminToken = ""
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

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                LhrTheme.dp(this@DatabaseActivity, 16), LhrTheme.dp(this@DatabaseActivity, 12),
                LhrTheme.dp(this@DatabaseActivity, 16), LhrTheme.dp(this@DatabaseActivity, 28)
            )
        }

        // ── SQL EDITOR ────────────────────────────────────────
        val editorCard = LhrTheme.card(this, "SQL EDITOR · PEGA Y EJECUTA")
        editorCard.addView(LhrTheme.label(this,
            "Pega un script SQL completo o escribe una consulta. LocalHost QR separa las instrucciones y las ejecuta en una transacción, como el SQL editor de Supabase."))
        sqlEditor = CodeEditorView(this)
        sqlEditor.setLanguage(CodeEditorView.Language.SQL)
        sqlEditor.setSource(queryTabs[0].second)
        editorCard.addView(sqlEditor, LinearLayout.LayoutParams(-1, LhrTheme.dp(this, 280)))

        editorCard.addView(LhrTheme.sectionLabel(this, "PLANTILLAS"))
        val pills = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val pillRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (template in templates()) pillRow.addView(templatePill(template))
        pills.addView(pillRow)
        editorCard.addView(pills)

        editorCard.addView(LhrTheme.row(this,
            editorButton("EJECUTAR", LhrTheme.ButtonStyle.PRIMARY) { executeSql() },
            editorButton("Limpiar") { sqlEditor.setSource(""); statusText.text = "Editor listo." },
            editorButton("+ Pestaña") { addQueryTab() }))
        editorCard.addView(editorButton("Guardar en esta pestaña") { saveActiveQuery(); toast("Consulta guardada en la pestaña") })

        editorCard.addView(LhrTheme.sectionLabel(this, "PESTASÑAS DE CONSULTAS"))
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tabScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        tabScroll.addView(tabStrip)
        editorCard.addView(tabScroll)
        content.addView(editorCard, cardMargins())

        // ── RESULTADOS ────────────────────────────────────────
        val resultsCard = LhrTheme.card(this, "RESULTADOS")
        statusText = LhrTheme.label(this, "Ejecuta una consulta para ver resultados.")
        resultsCard.addView(statusText)
        resultsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsCard.addView(resultsContainer)
        content.addView(resultsCard, cardMargins())

        // ── EXPLORADOR ────────────────────────────────────────
        val explorerCard = LhrTheme.card(this, "EXPLORADOR DE TABLAS")
        tablesText = LhrTheme.label(this, "Cargando tablas…")
        explorerCard.addView(tablesText)
        explorerCard.addView(LhrTheme.row(this,
            editorButton("Ver registros") { chooseTableToExplore() },
            editorButton("Esquema e índices") { chooseTableSchema() }))
        explorerCard.addView(editorButton("Actualizar tablas") { refreshTables() })
        content.addView(explorerCard, cardMargins())

        // ── API HTTP Y SEGURIDAD ──────────────────────────────
        val apiCard = LhrTheme.card(this, "API HTTP Y SEGURIDAD")
        apiCard.addView(LhrTheme.label(this,
            if (apiBase.isBlank()) "Inicia el servidor para obtener la dirección de la API." else "API: " + apiBase + "/__api/v1"))
        apiCard.addView(LhrTheme.row(this,
            editorButton("Copiar URL de API") {
                if (apiBase.isBlank()) toast("Inicia el servidor y vuelve a abrir este panel.")
                else copy(apiBase + "/__api/v1", "URL de la API copiada")
            },
            editorButton("Copiar token admin") { copy(adminToken, "Token administrador copiado") }))
        apiCard.addView(editorButton("Crear token con permisos limitados") { createScopedToken() })
        apiCard.addView(editorButton("Ver y revocar tokens") { showTokens() })
        content.addView(apiCard, cardMargins())

        // ── USUARIOS ──────────────────────────────────────────
        val usersCard = LhrTheme.card(this, "USUARIOS Y SESIONES")
        usersCard.addView(LhrTheme.label(this,
            "Las webs pueden registrar usuarios e iniciar sesión mediante la API. Las contraseñas se guardan con PBKDF2 y las sesiones expiran en 7 días."))
        usersCard.addView(editorButton("Ver usuarios registrados") { showUsers() })
        content.addView(usersCard, cardMargins())

        // ── ALMACENAMIENTO ────────────────────────────────────
        val storageCard = LhrTheme.card(this, "ALMACENAMIENTO DEL PROYECTO")
        storageText = LhrTheme.label(this, "Cargando archivos…")
        storageCard.addView(storageText)
        storageCard.addView(LhrTheme.row(this,
            editorButton("Subir archivo") { chooseStorageFile() },
            editorButton("Administrar archivos") { showStorageFiles() }))
        storageCard.addView(LhrTheme.label(this, "Archivos privados por proyecto · máximo 5 MB por archivo."))
        content.addView(storageCard, cardMargins())

        content.addView(LhrTheme.label(this,
            "Cada proyecto mantiene su propia base SQLite y sus propios tokens. El servidor debe permanecer activo para que otros dispositivos accedan a la API. HTTP local no cifra el tráfico: usa redes de confianza."))

        scroll.addView(content)
        LhrDrawer.install(this, "Base de datos", LhrDrawer.Section.DATABASE, scroll)
        renderQueryTabs()
    }

    private fun templates(): List<String> = listOf(
        "SELECT * FROM tabla LIMIT 20;",
        "INSERT INTO tabla (nombre, valor) VALUES ('ejemplo', 1);",
        "CREATE TABLE tabla (\n  id INTEGER PRIMARY KEY AUTOINCREMENT,\n  nombre TEXT NOT NULL,\n  creado_en TEXT DEFAULT CURRENT_TIMESTAMP\n);",
        "UPDATE tabla SET nombre = 'nuevo' WHERE id = 1;",
        "DELETE FROM tabla WHERE id = 1;",
        "PRAGMA table_info(tabla);"
    )

    private fun templatePill(template: String): Button = Button(this).apply {
        text = template.substringBefore('\n').take(26)
        textSize = 11.5f
        LhrTheme.styleButton(this@DatabaseActivity, this, LhrTheme.ButtonStyle.SECONDARY)
        setPadding(LhrTheme.dp(this@DatabaseActivity, 12), LhrTheme.dp(this@DatabaseActivity, 7), LhrTheme.dp(this@DatabaseActivity, 12), LhrTheme.dp(this@DatabaseActivity, 7))
        minHeight = LhrTheme.dp(this@DatabaseActivity, 36)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = LhrTheme.dp(this@DatabaseActivity, 8)
        }
        setOnClickListener { sqlEditor.insertAtCursor(template); toast("Plantilla pegada en el cursor") }
    }

    private fun cardMargins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, LhrTheme.dp(this@DatabaseActivity, 10), 0, 0)
    }

    private fun editorButton(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) =
        Button(this).apply {
            text = value
            LhrTheme.styleButton(this@DatabaseActivity, this, style)
            setOnClickListener { action() }
        }

    private fun addQueryTab() {
        saveActiveQuery()
        val next = queryTabs.size + 1
        queryTabs.add("Consulta " + next to "")
        activeTab = queryTabs.lastIndex
        sqlEditor.setSource("")
        renderQueryTabs()
    }

    private fun saveActiveQuery() {
        if (queryTabs.isEmpty() || activeTab !in queryTabs.indices) return
        queryTabs[activeTab] = queryTabs[activeTab].first to sqlEditor.source()
    }

    private fun renderQueryTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        queryTabs.forEachIndexed { index, tab ->
            val labelText = if (index == activeTab) "● " + tab.first else tab.first
            val tabButton = Button(this).apply {
                text = labelText
                textSize = 11.5f
                LhrTheme.styleButton(this@DatabaseActivity, this,
                    if (index == activeTab) LhrTheme.ButtonStyle.PRIMARY else LhrTheme.ButtonStyle.SECONDARY)
                setPadding(LhrTheme.dp(this@DatabaseActivity, 12), LhrTheme.dp(this@DatabaseActivity, 7), LhrTheme.dp(this@DatabaseActivity, 12), LhrTheme.dp(this@DatabaseActivity, 7))
                minHeight = LhrTheme.dp(this@DatabaseActivity, 36)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = LhrTheme.dp(this@DatabaseActivity, 8)
                }
                setOnClickListener {
                    saveActiveQuery()
                    activeTab = index
                    sqlEditor.setSource(queryTabs[index].second)
                    renderQueryTabs()
                }
            }
            tabStrip.addView(tabButton)
        }
    }

    // ── Ejecución y resultados ─────────────────────────────────

    private fun executeSql() {
        val sql = sqlEditor.source()
        if (sql.isBlank()) {
            toast("Escribe o pega una consulta SQL"); return
        }
        try {
            val result = database.runSql(sql)
            saveActiveQuery()
            showResult(result)
            refreshDashboard()
        } catch (error: Exception) {
            statusText.text = "La consulta falló. Revisa el mensaje de error abajo."
            statusText.setTextColor(LhrTheme.DANGER)
            renderError(error.message ?: "No se pudo ejecutar la consulta.")
            toast("La consulta SQL falló")
        }
    }

    private fun showResult(result: JSONObject) {
        statusText.setTextColor(LhrTheme.TEXT)
        statusText.text = formatSqlResult(result)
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
                typeface = if (header) Typeface.DEFAULT_BOLD else Typeface.MONOSPACE
                setTextColor(if (header) LhrTheme.ACCENT else LhrTheme.TEXT)
                background = GradientDrawable().apply {
                    setColor(if (header) LhrTheme.SURFACE_RAISED else LhrTheme.SURFACE)
                    setStroke(LhrTheme.dp(this@DatabaseActivity, 1), LhrTheme.BORDER)
                }
                setPadding(12, 10, 12, 10)
                gravity = Gravity.CENTER_VERTICAL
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
                    LhrTheme.dialog(this)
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
        resultsContainer.addView(LhrTheme.label(this,
            rows.length().toString() + " filas · toca una celda para ver o copiar su valor."))
    }

    private fun renderError(message: String) {
        resultsContainer.removeAllViews()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(LhrTheme.SURFACE)
                cornerRadius = LhrTheme.dp(this@DatabaseActivity, 12).toFloat()
                setStroke(LhrTheme.dp(this@DatabaseActivity, 1), LhrTheme.DANGER)
            }
            setPadding(LhrTheme.dp(this@DatabaseActivity, 14), LhrTheme.dp(this@DatabaseActivity, 12), LhrTheme.dp(this@DatabaseActivity, 14), LhrTheme.dp(this@DatabaseActivity, 12))
        }
        box.addView(TextView(this).apply {
            text = "ERROR SQL"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(LhrTheme.DANGER)
        })
        box.addView(TextView(this).apply {
            text = message
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(LhrTheme.TEXT)
            setPadding(0, LhrTheme.dp(this@DatabaseActivity, 6), 0, 0)
        })
        resultsContainer.addView(box)
    }

    private fun formatSqlResult(result: JSONObject): String {
        if (!result.optBoolean("isQuery")) {
            return "Script ejecutado correctamente · instrucciones: " + result.optInt("statementsExecuted", 1) +
                " · filas afectadas: " + result.optInt("affectedRows") + " · " + result.optLong("durationMs") + " ms"
        }
        val columns = result.optJSONArray("columns") ?: JSONArray()
        val rows = result.optJSONArray("rows") ?: JSONArray()
        if (columns.length() == 0) return "Script ejecutado: " + result.optInt("statementsExecuted", 1) + " instrucciones. No hay columnas para mostrar."
        var text = rows.length().toString() + " filas · " + result.optLong("durationMs") + " ms"
        if (result.optBoolean("truncated")) text += " · resultado limitado a 1 000 filas"
        return text
    }

    // ── Dashboard, explorador y utilidades (conservados) ───────

    private fun refreshDashboard() {
        try {
            database.stats()
            refreshTables()
            refreshStorage()
        } catch (error: Exception) {
            tablesText.text = "No se pudieron leer las estadísticas: " + error.message
        }
    }

    private fun chooseTableSchema() {
        val tables = database.listTables()
        if (tables.length() == 0) {
            toast("Todavía no hay tablas de usuario.")
            return
        }
        val names = Array(tables.length()) { tables.getString(it) }
        LhrTheme.dialog(this).setTitle("Estructura de tabla")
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

    private fun refreshTables() {
        try {
            val tables = database.listTables()
            tablesText.text = if (tables.length() == 0) "Sin tablas creadas todavía. Pega un CREATE TABLE arriba."
            else (0 until tables.length()).joinToString("\n") { "• " + tables.getString(it) }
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
        LhrTheme.dialog(this)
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
        LhrTheme.dialog(this)
            .setTitle("Permisos del nuevo token")
            .setItems(options) { _, selected ->
                try {
                    val token = database.createApiToken(
                        if (selected == 0) "Token de lectura" else "Token de lectura y escritura",
                        true,
                        selected == 1
                    )
                    val value = token.getString("token")
                    LhrTheme.dialog(this)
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
        LhrTheme.dialog(this)
            .setTitle("Tokens del proyecto")
            .setItems(labels.toTypedArray()) { _, selected ->
                val item = tokens.getJSONObject(selected)
                if (item.optBoolean("isAdmin")) {
                    showMessage("Token administrador", "El token principal no se puede revocar desde aquí.")
                } else {
                    LhrTheme.dialog(this)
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
        try {
            val files = database.storedFiles()
            storageText.text = if (files.length() == 0) "Todavía no hay archivos." else
                (0 until files.length()).joinToString("\n") {
                    val file = files.getJSONObject(it)
                    file.optString("name") + " · " + LhrTheme.formatBytes(file.optLong("size"))
                }
        } catch (error: Exception) {
            storageText.text = error.message ?: "No se pudieron listar los archivos."
        }
    }

    private fun showStorageFiles() {
        val files = database.storedFiles()
        if (files.length() == 0) {
            toast("No hay archivos guardados.")
            return
        }
        val names = Array(files.length()) { files.getJSONObject(it).optString("name") }
        LhrTheme.dialog(this)
            .setTitle("Archivos del proyecto")
            .setItems(names) { _, selected ->
                LhrTheme.dialog(this)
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
            typeface = Typeface.MONOSPACE
            setTextColor(LhrTheme.TEXT)
            setTextIsSelectable(true)
            setPadding(18, 14, 18, 14)
        }
        val dialogScroll = ScrollView(this).apply { addView(text) }
        LhrTheme.dialog(this).setTitle(title).setView(dialogScroll)
            .setPositiveButton("Cerrar", null).show()
    }

    private fun showMessage(title: String, message: String) {
        LhrTheme.dialog(this).setTitle(title).setMessage(message)
            .setPositiveButton("Aceptar", null).show()
    }

    private fun copy(value: String, confirmation: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("LocalHost QR", value))
        toast(confirmation)
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
