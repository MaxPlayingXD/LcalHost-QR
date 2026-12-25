package com.localhostqr

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Editor de tablas estilo Supabase: cuadrícula editable sobre una tabla
 * SQLite. Edita celdas (respeta el tipo de la columna), añade y elimina
 * registros usando la columna id, y filtra con WHERE.
 */
class TableEditorActivity : Activity() {
    companion object {
        const val EXTRA_PROJECT_ID = "table_project_id"
        const val EXTRA_TABLE = "table_table"
        private const val PAGE = 200
    }

    private lateinit var database: ProjectDatabase
    private lateinit var gridHost: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var filterInput: EditText
    private var projectId = ""
    private var table = ""
    private var columns: JSONArray = JSONArray()
    private var rows: JSONArray = JSONArray()
    private var offset = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        ThemeManager.apply(this)
        I18n.init(this)
        projectId = intent.getStringExtra(EXTRA_PROJECT_ID) ?: "default"
        table = intent.getStringExtra(EXTRA_TABLE) ?: ""
        database = ProjectDatabase(this, projectId)
        buildUi()
        reload()
    }

    private fun buildUi() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        statusText = LhrTheme.label(this, "")
        content.addView(statusText)

        val filterCard = LhrTheme.card(this, I18n.t("db.explorer"))
        filterInput = EditText(this).apply {
            hint = I18n.t("te.filterHint")
            isSingleLine = true
            LhrTheme.styleEdit(this@TableEditorActivity, this)
        }
        filterCard.addView(filterInput)
        filterCard.addView(LhrTheme.row(this,
            editorButton(I18n.t("te.apply")) { reload() },
            editorButton(I18n.t("te.addRow"), LhrTheme.ButtonStyle.PRIMARY) { addRowDialog() },
            editorButton(I18n.t("te.reload")) { reload() }))
        content.addView(filterCard, margins())

        gridHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(gridHost, margins())
        val scroll = ScrollView(this)
        scroll.addView(content)
        LhrDrawer.install(this, I18n.t("te.title") + " · " + table, LhrDrawer.Section.DATABASE, scroll)
    }

    private fun margins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, dp(10), 0, 0)
    }

    private fun editorButton(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) =
        Button(this).apply {
            text = value
            LhrTheme.styleButton(this@TableEditorActivity, this, style)
            setOnClickListener { action() }
        }

    private fun reload() {
        try {
            val schema = database.runSql("PRAGMA table_info(\"${table.replace("\"", "\"\"")}\")")
            columns = schema.optJSONArray("rows") ?: JSONArray()
            rows = JSONArray()
            val filter = filterInput.text.toString().trim()
            val where = if (filter.isNotBlank()) {
                // Sin punto y coma ni comentarios: el resto lo valida SQLite.
                if (filter.contains(";") || filter.contains("--")) throw IllegalArgumentException("Filtro no permitido")
                " WHERE $filter"
            } else ""
            val result = database.runSql("SELECT * FROM \"$table\"$where LIMIT $PAGE OFFSET $offset")
            rows = result.optJSONArray("rows") ?: JSONArray()
            gridHost.removeAllViews()
            statusText.text = I18n.tf("te.rows", rows.length(), columns.length())
            renderGrid()
        } catch (error: Exception) {
            statusText.text = error.message ?: "SQL error"
            Toast.makeText(this, error.message ?: "SQL error", Toast.LENGTH_LONG).show()
        }
    }

    private fun hasIdColumn(): Boolean {
        for (i in 0 until columns.length()) {
            val item = columns.optJSONObject(i) ?: continue
            if (item.optString("name") == "id") return true
        }
        return false
    }

    private fun cellView(value: String, header: Boolean, onClick: (() -> Unit)? = null): TextView {
        return TextView(this).apply {
            text = value
            textSize = 12f
            maxWidth = dp(220)
            typeface = if (header) Typeface.DEFAULT_BOLD else Typeface.MONOSPACE
            setTextColor(if (header) LhrTheme.ACCENT else LhrTheme.TEXT)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (header) LhrTheme.SURFACE_RAISED else LhrTheme.SURFACE)
                setStroke(dp(1), LhrTheme.BORDER)
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            gravity = Gravity.CENTER_VERTICAL
            if (onClick != null) setOnClickListener { onClick() }
        }
    }

    private fun renderGrid() {
        val table = android.widget.TableLayout(this).apply { isStretchAllColumns = false }
        val headerRow = android.widget.TableRow(this)
        headerRow.addView(cellView("id", true))
        for (c in 0 until columns.length()) {
            val col = columns.optJSONObject(c) ?: continue
            val name = col.optString("name")
            if (name == "id") continue
            val type = col.optString("type", "").uppercase()
            val pk = col.optInt("pk", 0) > 0
            headerRow.addView(cellView(if (pk) "$name (PK)" else name, true))
        }
        table.addView(headerRow)
        for (r in 0 until rows.length()) {
            val values = rows.optJSONArray(r) ?: continue
            val rowView = android.widget.TableRow(this)
            val id = values.opt(0)
            val idText = if (id == null || id == JSONObject.NULL) "-" else id.toString()
            rowView.addView(cellView(idText, false, if (hasIdColumn()) { { editCell("id", "INTEGER", idText, idText) } } else null))
            for (c in 0 until columns.length()) {
                val col = columns.optJSONObject(c) ?: continue
                val name = col.optString("name")
                if (name == "id") continue
                val raw = values.opt(c)
                val text = if (raw == null || raw == JSONObject.NULL) I18n.t("te.nullValue") else raw.toString()
                rowView.addView(cellView(text.take(120), false, onClick = if (hasIdColumn()) {
                    { editCell(name, col.optString("type"), idText, text) }
                } else null))
            }
            table.addView(rowView)
        }
        val horizontal = HorizontalScrollView(this)
        horizontal.addView(table)
        gridHost.addView(horizontal)
        if (!hasIdColumn()) gridHost.addView(LhrTheme.label(this, I18n.t("te.noIdColumn")))
    }

    private fun editCell(column: String, type: String, id: String, currentValue: String) {
        val idValue = id.toLongOrNull()
        if (idValue == null) {
            Toast.makeText(this, I18n.t("te.noIdColumn"), Toast.LENGTH_SHORT).show()
            return
        }
        if (column == "id") {
            LhrTheme.dialog(this)
                .setTitle(I18n.tf("te.deleteConfirm", idValue, table))
                .setMessage(I18n.t("common.confirmDelete"))
                .setNegativeButton(I18n.t("common.cancel"), null)
                .setPositiveButton(I18n.t("common.delete")) { _, _ ->
                    try {
                        database.runSql("DELETE FROM \"$table\" WHERE id=$idValue")
                        Toast.makeText(this, I18n.t("te.rowDeleted"), Toast.LENGTH_SHORT).show()
                        reload()
                    } catch (error: Exception) {
                        Toast.makeText(this, error.message ?: "SQL error", Toast.LENGTH_LONG).show()
                    }
                }.show()
            return
        }
        val input = EditText(this).apply {
            setText(if (currentValue == I18n.t("te.nullValue")) "" else currentValue)
            LhrTheme.styleEdit(this@TableEditorActivity, this)
        }
        LhrTheme.dialog(this)
            .setTitle(I18n.t("te.editCell") + " · $column ($type)")
            .setView(input)
            .setNegativeButton(I18n.t("common.cancel"), null)
            .setPositiveButton(I18n.t("te.saveBtn")) { _, _ ->
                try {
                    val text = input.text.toString()
                    val quoted = when {
                        type.contains("INT", true) || type.contains("REAL", true) ||
                            type.contains("NUM", true) || type.contains("FLOA", true) ||
                            type.contains("DOUB", true) -> text.toLongOrNull()?.toString()
                            ?: text.toDoubleOrNull()?.toString() ?: text
                        else -> "'" + text.replace("'", "''") + "'"
                    }
                    database.runSql("UPDATE \"$table\" SET \"$column\"=$quoted WHERE id=$idValue")
                    Toast.makeText(this, I18n.t("te.cellSaved"), Toast.LENGTH_SHORT).show()
                    reload()
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "SQL error", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton(I18n.t("te.nullValue")) { _, _ ->
                try {
                    database.runSql("UPDATE \"$table\" SET \"$column\"=NULL WHERE id=$idValue")
                    Toast.makeText(this, I18n.t("te.cellSaved"), Toast.LENGTH_SHORT).show()
                    reload()
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "SQL error", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun addRowDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val inputs = mutableListOf<Pair<String, EditText>>()
        for (c in 0 until columns.length()) {
            val col = columns.optJSONObject(c) ?: continue
            val name = col.optString("name")
            val type = col.optString("type", "TEXT")
            if (name == "id" || type.uppercase().contains("AUTOINCREMENT")) continue
            val input = EditText(this).apply {
                hint = "$name ($type)"
                isSingleLine = true
                LhrTheme.styleEdit(this@TableEditorActivity, this)
            }
            box.addView(input)
            inputs.add(name to input)
        }
        LhrTheme.dialog(this)
            .setTitle(I18n.tf("te.addColumn", table))
            .setView(box)
            .setNegativeButton(I18n.t("common.cancel"), null)
            .setPositiveButton(I18n.t("te.saveBtn")) { _, _ ->
                try {
                    val filled = inputs.filter { it.second.text.toString().isNotBlank() }
                    require(filled.isNotEmpty()) { "Nada que insertar" }
                    val columnsSql = filled.joinToString(", ") { "\"${it.first}\"" }
                    val valuesSql = filled.joinToString(", ") { pair ->
                        val type = columnType(pair.first)
                        if (type.uppercase().contains("INT") || type.uppercase().contains("REAL")) {
                            pair.second.text.toString().toLongOrNull()?.toString()
                                ?: pair.second.text.toString().toDoubleOrNull()?.toString()
                                ?: "'" + pair.second.text.toString().replace("'", "''") + "'"
                        } else "'" + pair.second.text.toString().replace("'", "''") + "'"
                    }
                    database.runSql("INSERT INTO \"$table\" ($columnsSql) VALUES ($valuesSql)")
                    Toast.makeText(this, I18n.t("te.rowSaved"), Toast.LENGTH_SHORT).show()
                    reload()
                } catch (error: Exception) {
                    Toast.makeText(this, error.message ?: "SQL error", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun columnType(column: String): String {
        for (i in 0 until columns.length()) {
            val item = columns.optJSONObject(i) ?: continue
            if (item.optString("name") == column) return item.optString("type", "TEXT")
        }
        return "TEXT"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
