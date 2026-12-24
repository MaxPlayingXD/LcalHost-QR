package com.localhostqr

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Explorador de archivos locales de la app: navega por los proyectos en
 * workspaces, abre archivos en el editor, crea carpetas y archivos, renombra
 * y elimina. En modo PICK devuelve la ruta del archivo elegido.
 */
class FileExplorerActivity : Activity() {
    companion object {
        const val EXTRA_PICK = "explorer_pick"
        const val RESULT_PATH = "explorer_result_path"
        private const val MAX_LIST = 500
    }

    private class Entry(val file: File, val isDirectory: Boolean, val size: Long, val modified: Long)

    private lateinit var listView: ListView
    private lateinit var breadcrumb: TextView
    private lateinit var emptyText: TextView
    private lateinit var adapter: FilesAdapter
    private var currentDir: File? = null
    private val entries = mutableListOf<Entry>()
    private val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
    private val pickMode: Boolean get() = intent.getBooleanExtra(EXTRA_PICK, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                LhrTheme.dp(this@FileExplorerActivity, 16), LhrTheme.dp(this@FileExplorerActivity, 10),
                LhrTheme.dp(this@FileExplorerActivity, 16), LhrTheme.dp(this@FileExplorerActivity, 12)
            )
        }

        breadcrumb = LhrTheme.mono(this, "Archivos", 11.5f, LhrTheme.ACCENT)
        content.addView(breadcrumb)

        val actions = LhrTheme.row(this,
            actionButton("↑ Subir") { goUp() },
            actionButton("＋ Archivo") { createEntry(false) },
            actionButton("＋ Carpeta") { createEntry(true) })
        content.addView(actions)

        emptyText = LhrTheme.label(this, "Esta carpeta está vacía.")
        emptyText.visibility = View.GONE
        content.addView(emptyText)

        adapter = FilesAdapter()
        listView = ListView(this).apply {
            divider = android.graphics.drawable.ColorDrawable(LhrTheme.BORDER)
            dividerHeight = LhrTheme.dp(this@FileExplorerActivity, 1)
            setBackgroundColor(LhrTheme.SURFACE)
        }
        listView.adapter = adapter
        content.addView(listView, LinearLayout.LayoutParams(-1, 0, 1f))

        LhrDrawer.install(this, "Archivos", LhrDrawer.Section.FILES, content)
        navigateTo(filesDir)
    }

    private fun actionButton(value: String, action: () -> Unit) = android.widget.Button(this).apply {
        text = value
        textSize = 12.5f
        LhrTheme.styleButton(this@FileExplorerActivity, this, LhrTheme.ButtonStyle.SECONDARY)
        minHeight = LhrTheme.dp(this@FileExplorerActivity, 40)
        setOnClickListener { action() }
    }

    private fun navigateTo(dir: File) {
        currentDir = dir
        entries.clear()
        val children = dir.listFiles()?.take(MAX_LIST).orEmpty()
        children.forEach { child ->
            if (child.isDirectory) entries.add(Entry(child, true, 0, child.lastModified()))
        }
        children.forEach { child ->
            if (child.isFile) entries.add(Entry(child, false, child.length(), child.lastModified()))
        }
        entries.sortWith(compareBy({ !it.isDirectory }, { it.file.name.lowercase() }))
        val relative = dir.relativeTo(filesDir).path
        breadcrumb.text = if (relative == "." || relative.isBlank()) "Archivos · raíz" else "Archivos / $relative"
        emptyText.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun goUp() {
        val dir = currentDir ?: return
        val parent = dir.parentFile ?: return
        if (parent.absolutePath.length < filesDir.absolutePath.length) {
            toast("Estás en la carpeta raíz de la app"); return
        }
        navigateTo(parent)
    }

    private fun createEntry(asFolder: Boolean) {
        val dir = currentDir ?: return
        val input = EditText(this).apply {
            hint = if (asFolder) "nombre-de-carpeta" else "nombre.txt"
            isSingleLine = true
            LhrTheme.styleEdit(this@FileExplorerActivity, this)
        }
        LhrTheme.dialog(this)
            .setTitle(if (asFolder) "Carpeta nueva" else "Archivo nuevo")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text.toString().trim().replace(Regex("[/\\\\]"), "-")
                if (name.isBlank()) {
                    toast("Escribe un nombre"); return@setPositiveButton
                }
                val target = File(dir, name)
                if (target.exists()) {
                    toast("Ya existe algo con ese nombre"); return@setPositiveButton
                }
                val created = if (asFolder) target.mkdirs() else runCatching { target.createNewFile() }.getOrDefault(false)
                if (created) {
                    navigateTo(dir)
                    toast(if (asFolder) "Carpeta creada" else "Archivo creado")
                } else toast("No se pudo crear")
            }.show()
    }

    private fun openEntry(entry: Entry) {
        if (entry.isDirectory) {
            navigateTo(entry.file)
            return
        }
        if (pickMode) {
            val result = Intent().putExtra(RESULT_PATH, entry.file.absolutePath)
            setResult(RESULT_OK, result)
            finish()
            return
        }
        val options = arrayOf("Abrir en el editor", "Detalles", "Eliminar")
        LhrTheme.dialog(this)
            .setTitle(entry.file.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startActivity(
                        Intent(this, CodeEditorActivity::class.java)
                            .putExtra(CodeEditorActivity.EXTRA_PATH, entry.file.absolutePath))
                    1 -> showDetails(entry)
                    2 -> confirmDelete(entry)
                }
            }.setNegativeButton("Cerrar", null).show()
    }

    private fun showDetails(entry: Entry) {
        val detail = buildString {
            append("Ruta: ").append(entry.file.relativeTo(filesDir).path)
            if (!entry.isDirectory) {
                append("\nTamaño: ").append(LhrTheme.formatBytes(entry.size))
            }
            append("\nModificado: ").append(dateFormat.format(Date(entry.modified)))
        }
        LhrTheme.dialog(this).setTitle(entry.file.name)
            .setMessage(detail).setPositiveButton("Cerrar", null).show()
    }

    private fun confirmDelete(entry: Entry) {
        LhrTheme.dialog(this)
            .setTitle("Eliminar " + entry.file.name + "?")
            .setMessage(if (entry.isDirectory)
                "Se eliminará la carpeta y todo su contenido." else "Esta acción no se puede deshacer.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                val ok = if (entry.isDirectory) deleteRecursively(entry.file) else entry.file.delete()
                if (ok) {
                    currentDir?.let { navigateTo(it) }
                    toast("Eliminado")
                } else toast("No se pudo eliminar")
            }.show()
    }

    private fun deleteRecursively(dir: File): Boolean {
        val children = dir.listFiles().orEmpty()
        for (child in children) {
            if (child.isDirectory) deleteRecursively(child) else child.delete()
        }
        return dir.delete()
    }

    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()

    private inner class FilesAdapter : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): Entry = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val entry = entries[position]
            val row = convertView as? LinearLayout ?: LinearLayout(this@FileExplorerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    LhrTheme.dp(this@FileExplorerActivity, 12), LhrTheme.dp(this@FileExplorerActivity, 10),
                    LhrTheme.dp(this@FileExplorerActivity, 12), LhrTheme.dp(this@FileExplorerActivity, 10)
                )
                setBackgroundColor(LhrTheme.SURFACE)
            }
            val icon = row.getChildAt(0) as? TextView ?: TextView(this@FileExplorerActivity).apply {
                textSize = 15f
                typeface = Typeface.MONOSPACE
                setPadding(0, 0, LhrTheme.dp(this@FileExplorerActivity, 12), 0)
            }
            icon.text = if (entry.isDirectory) "▸" else "·"
            icon.setTextColor(if (entry.isDirectory) LhrTheme.ACCENT else LhrTheme.MUTED)
            if (icon.parent == null) row.addView(icon)

            val column = row.getChildAt(1) as? LinearLayout ?: LinearLayout(this@FileExplorerActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            if (column.parent == null) row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val name = column.getChildAt(0) as? TextView ?: TextView(this@FileExplorerActivity).apply {
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
            }
            name.text = entry.file.name
            name.setTextColor(if (entry.isDirectory) LhrTheme.TEXT else LhrTheme.TEXT)

            val meta = column.getChildAt(1) as? TextView ?: TextView(this@FileExplorerActivity).apply {
                textSize = 11f
            }
            meta.text = if (entry.isDirectory)
                (entry.file.listFiles()?.size ?: 0).toString() + " elementos · " + dateFormat.format(Date(entry.modified))
            else LhrTheme.formatBytes(entry.size) + " · " + dateFormat.format(Date(entry.modified))
            meta.setTextColor(LhrTheme.MUTED)

            row.setOnClickListener { openEntry(entry) }
            row.setOnLongClickListener {
                showDetails(entry)
                true
            }
            return row
        }
    }
}
