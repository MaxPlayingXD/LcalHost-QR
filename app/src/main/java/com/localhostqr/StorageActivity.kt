package com.localhostqr

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import java.io.File

/**
 * Espacio ocupado y consumo: tamaño de cada carpeta y proyecto, estado del
 * proceso del runtime en vivo y limpieza de registros de consola.
 */
class StorageActivity : Activity() {
    private lateinit var summaryText: TextView
    private lateinit var storageBox: LinearLayout
    private lateinit var liveBox: LinearLayout
    private lateinit var projectsBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                LhrTheme.dp(this@StorageActivity, 16), LhrTheme.dp(this@StorageActivity, 12),
                LhrTheme.dp(this@StorageActivity, 16), LhrTheme.dp(this@StorageActivity, 24)
            )
        }

        val summaryCard = LhrTheme.card(this, "RESUMEN")
        summaryText = LhrTheme.label(this, "Calculando…")
        summaryCard.addView(summaryText)
        summaryCard.addView(refreshButton())
        content.addView(summaryCard, cardMargins())

        val storageCard = LhrTheme.card(this, "ESPACIO POR CARPETA")
        storageBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        storageCard.addView(storageBox)
        content.addView(storageCard, cardMargins())

        val projectsCard = LhrTheme.card(this, "PROYECTOS EN WORKSPACES")
        projectsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        projectsCard.addView(projectsBox)
        content.addView(projectsCard, cardMargins())

        val liveCard = LhrTheme.card(this, "CONSUMO EN VIVO")
        liveBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        liveCard.addView(liveBox)
        content.addView(liveCard, cardMargins())

        val note = LhrTheme.card(this)
        note.addView(LhrTheme.label(this,
            "node_modules suele ser lo más pesado (dependencias de npm). Si un proyecto no lo necesitas ya, elimina esa carpeta desde Archivos y vuelve a instalar."))
        content.addView(note, cardMargins())

        LhrDrawer.install(this, "Espacio y consumo", LhrDrawer.Section.STORAGE, content)
        refresh()
    }

    private fun cardMargins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, LhrTheme.dp(this@StorageActivity, 10), 0, 0)
    }

    private fun refreshButton() = android.widget.Button(this).apply {
        text = "Recalcular"
        LhrTheme.styleButton(this@StorageActivity, this, LhrTheme.ButtonStyle.SECONDARY)
        setOnClickListener { refresh() }
    }

    private fun refresh() {
        summaryText.text = "Calculando…"
        Thread {
            val total = dirSize(filesDir)
            val children = filesDir.listFiles().orEmpty()
                .map { it.name to dirSize(it) }
                .sortedByDescending { it.second }
            val projectNames = loadProjectNames()
            val workspaces = File(filesDir, "workspaces").listFiles().orEmpty()
                .map { dir ->
                    val uuid = dir.name
                    val display = projectNames[uuid] ?: "Proyecto sin nombre"
                    Triple(display, dirSize(dir), dir)
                }
                .sortedByDescending { it.second }
            val snapshot = ProcessStateStore.snapshot(this)
            val alive = ProcessStateStore.isProcessAlive(this)
            val runtimeLogs = dirSize(File(filesDir, "logs"))

            runOnUiThread {
                renderSummary(total)
                renderStorage(children, total)
                renderProjects(workspaces, total)
                renderLive(snapshot, alive, runtimeLogs)
            }
        }.start()
    }

    private fun renderSummary(total: Long) {
        summaryText.text = "La app ocupa actualmente " + LhrTheme.formatBytes(total) +
            " en el almacenamiento del teléfono (proyectos, dependencias npm, bases de datos y registros)."
    }

    private fun renderStorage(children: List<Pair<String, Long>>, total: Long) {
        storageBox.removeAllViews()
        if (children.isEmpty()) {
            storageBox.addView(LhrTheme.label(this, "Todavía no hay datos."))
            return
        }
        for ((name, size) in children) {
            storageBox.addView(storageRow(prettyFolder(name), size, total))
        }
    }

    private fun prettyFolder(name: String): String = when (name) {
        "workspaces" -> "Proyectos (workspaces)"
        "databases" -> "Bases de datos"
        "logs" -> "Registros de consola"
        "editor" -> "Archivos del editor"
        "embedded_runtime" -> "Motores (Node/Python)"
        "runtime_assets" -> "Motores (recursos)"
        else -> name
    }

    private fun renderProjects(workspaces: List<Triple<String, Long, File>>, total: Long) {
        projectsBox.removeAllViews()
        if (workspaces.isEmpty()) {
            projectsBox.addView(LhrTheme.label(this, "Sin proyectos instalados todavía."))
            return
        }
        for ((name, size, dir) in workspaces) {
            projectsBox.addView(storageRow(name, size, total))
            val modules = File(dir, "node_modules")
            if (modules.isDirectory) {
                projectsBox.addView(LhrTheme.mono(
                    this,
                    "   └ node_modules · " + LhrTheme.formatBytes(dirSize(modules)),
                    11f,
                    LhrTheme.MUTED
                ))
            }
        }
    }

    private fun storageRow(name: String, size: Long, total: Long): View {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        line.addView(TextView(this).apply {
            text = name
            textSize = 13.5f
            setTextColor(LhrTheme.TEXT)
            setPadding(0, LhrTheme.dp(this@StorageActivity, 8), 0, LhrTheme.dp(this@StorageActivity, 2))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(TextView(this).apply {
            text = LhrTheme.formatBytes(size)
            textSize = 12.5f
            setTextColor(if (size > 0) LhrTheme.ACCENT else LhrTheme.MUTED)
            typeface = Typeface.MONOSPACE
            setPadding(0, LhrTheme.dp(this@StorageActivity, 8), 0, LhrTheme.dp(this@StorageActivity, 2))
        })
        column.addView(line)
        column.addView(usageBar(if (total > 0) size.toDouble() / total else 0.0))
        return column
    }

    private fun usageBar(fraction: Double): View {
        val rounded = GradientDrawable().apply {
            setColor(LhrTheme.SURFACE_RAISED)
            cornerRadius = LhrTheme.dp(this@StorageActivity, 4).toFloat()
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded
        }
        val fill = GradientDrawable().apply {
            setColor(if (fraction > 0.85) LhrTheme.WARNING else LhrTheme.ACCENT)
            cornerRadius = LhrTheme.dp(this@StorageActivity, 4).toFloat()
        }
        val fillView = View(this).apply { background = fill }
        val clamped = fraction.coerceIn(0.0, 1.0)
        container.addView(fillView, LinearLayout.LayoutParams(0, LhrTheme.dp(this, 6), clamped.coerceAtLeast(0.015).toFloat()))
        container.addView(View(this), LinearLayout.LayoutParams(0, LhrTheme.dp(this, 6), (1.0 - clamped).toFloat()))
        return container
    }

    private fun renderLive(snapshot: ProcessSnapshot, alive: Boolean, logsBytes: Long) {
        liveBox.removeAllViews()
        val status = if (snapshot.projectId.isBlank()) "Sin ejecuciones todavía"
            else snapshot.status + if (alive) " · proceso vivo" else " · detenido"
        liveBox.addView(LhrTheme.statusPill(this, status, LhrTheme.statusColor(snapshot.status)))
        if (snapshot.projectId.isNotBlank()) {
            val names = loadProjectNames()
            val name = names[snapshot.projectId] ?: "Proyecto"
            val uptime = if (snapshot.startedAt > 0)
                ((System.currentTimeMillis() - snapshot.startedAt) / 60000L).coerceAtLeast(0) else 0
            val detail = StringBuilder()
            detail.append("Proyecto: ").append(name)
            detail.append("\nPuerto: ").append(if (snapshot.port > 0) snapshot.port.toString() else "-")
            detail.append("\nPID: ").append(if (snapshot.pid > 0) snapshot.pid.toString() else "-")
            detail.append("\nTiempo activo: ").append(uptime).append(" min")
            if (snapshot.lastError.isNotBlank()) detail.append("\nÚltimo aviso: ").append(snapshot.lastError.take(140))
            liveBox.addView(LhrTheme.mono(this, detail.toString(), 11.5f, LhrTheme.TEXT))
        }
        liveBox.addView(LhrTheme.mono(
            this,
            "Registros de consola acumulados: " + LhrTheme.formatBytes(logsBytes),
            11.5f,
            LhrTheme.MUTED
        ))
        val clean = android.widget.Button(this).apply {
            text = "Limpiar registros de consola"
            LhrTheme.styleButton(this@StorageActivity, this, LhrTheme.ButtonStyle.DANGER)
            setOnClickListener {
                LhrTheme.dialog(this@StorageActivity)
                    .setTitle("Limpiar registros")
                    .setMessage("Se borra la salida guardada de las consolas. El historial actual de las consolas abiertas no se pierde.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Limpiar") { _, _ ->
                        val workspaces = File(filesDir, "workspaces").listFiles().orEmpty()
                        RuntimeLogStore.clear(this@StorageActivity, "default")
                        workspaces.forEach { RuntimeLogStore.clear(this@StorageActivity, it.name) }
                        File(filesDir, "logs").listFiles()?.forEach { it.delete() }
                        toast("Registros limpiados")
                        refresh()
                    }.show()
            }
        }
        liveBox.addView(clean, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = LhrTheme.dp(this@StorageActivity, 8)
        })
    }

    private fun loadProjectNames(): Map<String, String> {
        return try {
            val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            val raw = prefs.getString("projects_v2", null) ?: return emptyMap()
            val array = JSONArray(raw)
            val map = mutableMapOf<String, String>()
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                map[item.optString("id")] = item.optString("name", "Proyecto")
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun dirSize(dir: File): Long {
        var total = 0L
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(dir to 0)
        while (stack.isNotEmpty()) {
            val (file, depth) = stack.removeLast()
            if (depth > 14) continue
            val children = runCatching { file.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (child.isDirectory) stack.addLast(child to depth + 1)
                else if (child.isFile) total += child.length()
            }
        }
        return total
    }

    private fun toast(value: String) =
        android.widget.Toast.makeText(this, value, android.widget.Toast.LENGTH_SHORT).show()
}
