package com.localhostqr

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Editor de .env estilo panel de secretos: una fila por variable con la clave,
 * el valor enmascarado (****) y un botón para mostrar u ocultar el valor.
 */
class EnvEditorActivity : Activity() {
    companion object {
        const val EXTRA_PROJECT_ID = "env_project_id"
        const val EXTRA_PROJECT_NAME = "env_project_name"
    }

    private data class Row(var key: String, var value: String, var revealed: Boolean)

    private val rows = mutableListOf<Row>()
    private lateinit var rowsBox: LinearLayout
    private lateinit var statusText: TextView
    private var projectId = ""
    private var projectName = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        ThemeManager.apply(this)
        I18n.init(this)
        projectId = intent.getStringExtra(EXTRA_PROJECT_ID) ?: "default"
        projectName = intent.getStringExtra(EXTRA_PROJECT_NAME) ?: "Proyecto"

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        statusText = LhrTheme.label(this, I18n.t("env.hint"))
        content.addView(statusText)
        load()

        rowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(rowsBox)

        val actions = LhrTheme.row(this,
            button(I18n.t("env.addVar")) { addRow(); render() },
            button(I18n.t("env.saveEnv"), LhrTheme.ButtonStyle.PRIMARY) { save() })
        content.addView(actions)

        val scroll = ScrollView(this)
        scroll.addView(content)
        LhrDrawer.install(this, I18n.t("env.title") + " · " + projectName, LhrDrawer.Section.PROJECTS, scroll)
        render()
    }

    private fun envFile(): File? {
        val workspace = ProjectLauncher.workspaceDirectory(this, projectId)
        if (!workspace.isDirectory || workspace.listFiles()?.isNotEmpty() != true) return null
        return File(workspace, ".env")
    }

    private fun load() {
        rows.clear()
        val file = envFile()
        if (file == null) {
            statusText.text = I18n.t("env.noWorkspace")
            return
        }
        if (!file.isFile) {
            statusText.text = I18n.t("env.hint")
            return
        }
        file.readLines(Charsets.UTF_8).forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val index = line.indexOf('=')
            if (index <= 0) return@forEach
            val key = line.substring(0, index).trim()
            var value = line.substring(index + 1).trim()
            if (value.length >= 2 && ((value.first() == '"' && value.last() == '"') || (value.first() == '\'' && value.last() == '\''))) {
                value = value.substring(1, value.length - 1)
            }
            if (key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) rows.add(Row(key, value, false))
        }
    }

    private fun addRow(key: String = "", value: String = "") {
        rows.add(Row(key, value, false))
    }

    private fun render() {
        rowsBox.removeAllViews()
        if (rows.isEmpty()) {
            rowsBox.addView(LhrTheme.label(this, I18n.t("common.empty")))
        }
        rows.forEachIndexed { index, row ->
            rowsBox.addView(rowView(index, row))
        }
    }

    private fun rowView(index: Int, row: Row): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = LhrTheme.panel(this@EnvEditorActivity, raised = true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val keyInput = EditText(this).apply {
            hint = I18n.t("env.keyHint")
            setText(row.key)
            isSingleLine = true
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            LhrTheme.styleEdit(this@EnvEditorActivity, this)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    rows.getOrNull(index)?.key = s.toString().trim()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        head.addView(keyInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val eye = Button(this).apply {
            text = if (row.revealed) I18n.t("env.hide") else I18n.t("env.reveal")
            textSize = 11.5f
            LhrTheme.styleButton(this@EnvEditorActivity, this, LhrTheme.ButtonStyle.SECONDARY)
            minHeight = dp(40)
            setOnClickListener {
                row.revealed = !row.revealed
                render()
            }
        }
        head.addView(eye, LinearLayout.LayoutParams(dp(88), LinearLayout.LayoutParams.WRAP_CONTENT))
        val remove = Button(this).apply {
            text = "✕"
            textSize = 12f
            LhrTheme.styleButton(this@EnvEditorActivity, this, LhrTheme.ButtonStyle.DANGER)
            minHeight = dp(40)
            setOnClickListener {
                rows.removeAt(index)
                render()
            }
        }
        head.addView(remove, LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT))
        container.addView(head)
        val valueInput = EditText(this).apply {
            hint = I18n.t("env.valueHint")
            if (row.revealed) setText(row.value) else setText("****")
            isSingleLine = true
            LhrTheme.styleEdit(this@EnvEditorActivity, this)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (rows.getOrNull(index)?.revealed == true) {
                        rows.getOrNull(index)?.value = s.toString()
                    }
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        container.addView(valueInput)
        return container
    }

    private fun save() {
        val file = envFile() ?: run {
            Toast.makeText(this, I18n.t("env.noWorkspace"), Toast.LENGTH_SHORT).show()
            return
        }
        val valid = rows.filter { it.key.isNotBlank() && it.key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) }
        try {
            val body = buildString {
                append("# LocalHost QR · .env de $projectName\n")
                valid.forEach { append(it.key).append("=").append(it.value.replace("\n", " ")).append('\n') }
            }
            file.writeText(body, Charsets.UTF_8)
            Toast.makeText(this, I18n.tf("env.saved", valid.size), Toast.LENGTH_SHORT).show()
            finish()
        } catch (error: Exception) {
            Toast.makeText(this, I18n.tf("env.saveFail", error.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun button(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) =
        Button(this).apply {
            text = value
            LhrTheme.styleButton(this@EnvEditorActivity, this, style)
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
