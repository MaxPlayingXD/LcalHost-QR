package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Editor de código integrado: abre archivos del dispositivo con números de
 * línea y resaltado de sintaxis. Sin ruta de entrada muestra opciones para
 * abrir un archivo existente (explorador) o crear uno nuevo.
 */
class CodeEditorActivity : Activity() {
    companion object {
        const val EXTRA_PATH = "editor_path"
        const val RESULT_PATH = "editor_result_path"
        private const val PICK_FILE = 91
        private const val MAX_FILE_BYTES = 1024 * 1024
    }

    private lateinit var editor: CodeEditorView
    private lateinit var nameText: TextView
    private lateinit var statusText: TextView
    private lateinit var welcomeBox: LinearLayout
    private var currentPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                LhrTheme.dp(this@CodeEditorActivity, 16), LhrTheme.dp(this@CodeEditorActivity, 12),
                LhrTheme.dp(this@CodeEditorActivity, 16), LhrTheme.dp(this@CodeEditorActivity, 20)
            )
        }

        nameText = LhrTheme.value(this, "Editor de código", 15.5f)
        content.addView(nameText)
        statusText = LhrTheme.label(this, "Los cambios se guardan solo cuando pulsas Guardar.")
        content.addView(statusText)

        editor = CodeEditorView(this)
        editor.onContentChanged = { statusText.text = "Cambios sin guardar" }
        content.addView(editor, LinearLayout.LayoutParams(-1, LhrTheme.dp(this@CodeEditorActivity, 360)))

        content.addView(LhrTheme.row(this,
            actionButton("GUARDAR", LhrTheme.ButtonStyle.PRIMARY) { save() },
            actionButton("Abrir archivo") { openPicker() },
            actionButton("Nuevo archivo") { createNewFile() }))

        welcomeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, LhrTheme.dp(this@CodeEditorActivity, 6), 0, 0)
        }
        content.addView(welcomeBox)

        LhrDrawer.install(this, "Editor de código", LhrDrawer.Section.EDITOR, content)

        val path = intent.getStringExtra(EXTRA_PATH)
        if (path != null) openPath(File(path)) else showWelcome()
    }

    private fun actionButton(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) =
        Button(this).apply {
            text = value
            LhrTheme.styleButton(this@CodeEditorActivity, this, style)
            setOnClickListener { action() }
        }

    private fun showWelcome() {
        welcomeBox.removeAllViews()
        welcomeBox.addView(LhrTheme.sectionLabel(this, "CÓMO EMPEZAR"))
        welcomeBox.addView(LhrTheme.label(this,
            "Puedes abrir cualquier archivo del dispositivo (proyectos de workspaces, HTML, CSS, JS, TS, JSON, SQL, Python) y editarlo aquí mismo. También puedes crear un archivo nuevo y luego servirlo con tu proyecto."))
        welcomeBox.addView(LhrTheme.label(this,
            "Sugerencia: los archivos de cada proyecto viven en Archivos / workspaces / <proyecto>."))
    }

    private fun hideWelcome() {
        welcomeBox.removeAllViews()
    }

    private fun openPicker() {
        startActivityForResult(
            Intent(this, FileExplorerActivity::class.java)
                .putExtra(FileExplorerActivity.EXTRA_PICK, true), PICK_FILE)
    }

    private fun createNewFile() {
        val input = android.widget.EditText(this).apply {
            hint = "nombre.js, index.html, notas.md…"
            isSingleLine = true
            LhrTheme.styleEdit(this@CodeEditorActivity, this)
        }
        LhrTheme.dialog(this).setTitle("Archivo nuevo")
            .setMessage("Se creará en la carpeta editor del dispositivo.")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text.toString().trim().replace(Regex("[/\\\\]"), "-").ifBlank { "nuevo.txt" }
                val dir = File(filesDir, "editor").apply { mkdirs() }
                var target = File(dir, name)
                var suffix = 1
                while (target.exists()) {
                    val base = name.substringBeforeLast('.')
                    val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
                    target = File(dir, "$base-$suffix$ext")
                    suffix++
                }
                runCatching { target.writeText("") }
                    .onSuccess { openPath(target); toast("Archivo creado") }
                    .onFailure { toast("No se pudo crear: " + it.message) }
            }.show()
    }

    private fun openPath(file: File) {
        if (!file.isFile) {
            toast("El archivo ya no existe"); return
        }
        if (file.length() > MAX_FILE_BYTES) {
            toast("El archivo supera 1 MB; ábrelo en otro editor"); return
        }
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        if (text == null) {
            toast("No se pudo leer el archivo (¿binario?)"); return
        }
        hideWelcome()
        currentPath = file.absolutePath
        editor.setLanguage(CodeEditorView.fromExtension(file.name))
        editor.setSource(text)
        editor.markSaved()
        nameText.text = file.relativeTo(filesDir).path
        statusText.text = "Lenguaje: " + editor.languageName() + " · " + LhrTheme.formatBytes(file.length())
    }

    private fun save() {
        val path = currentPath ?: run {
            toast("Abre o crea un archivo primero"); return
        }
        runCatching { File(path).writeText(editor.source(), Charsets.UTF_8) }
            .onSuccess {
                editor.markSaved()
                statusText.text = "Guardado · " + editor.languageName()
                toast("Archivo guardado")
            }
            .onFailure { toast("No se pudo guardar: " + it.message) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (editor.hasUnsavedChanges()) {
            LhrTheme.dialog(this).setTitle("Cambios sin guardar")
                .setMessage("¿Quieres salir sin guardar este archivo?")
                .setNegativeButton("Seguir editando", null)
                .setPositiveButton("Salir sin guardar") { _, _ -> super.onBackPressed() }
                .show()
        } else super.onBackPressed()
    }

    @Deprecated("Deprecated in Android API, retained for broad compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILE && resultCode == RESULT_OK) {
            val path = data?.getStringExtra(FileExplorerActivity.RESULT_PATH) ?: return
            openPath(File(path))
        }
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
}
