package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray

/**
 * Consolas: lista todos los proyectos con el estado de su proceso y abre la
 * consola en vivo de cada uno (instalación, npm scripts, servidor).
 */
class ConsolesActivity : Activity() {
    private lateinit var listBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                LhrTheme.dp(this@ConsolesActivity, 16), LhrTheme.dp(this@ConsolesActivity, 12),
                LhrTheme.dp(this@ConsolesActivity, 16), LhrTheme.dp(this@ConsolesActivity, 24)
            )
        }

        val hint = LhrTheme.card(this)
        hint.addView(LhrTheme.label(this,
            "Cada proyecto tiene su propia consola con la salida de npm install, npm run y el servidor. El proceso activo aparece aquí con su estado en tiempo real."))
        content.addView(hint, cardMargins())

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listBox, cardMargins())

        LhrDrawer.install(this, "Consolas", LhrDrawer.Section.CONSOLES, content)
    }

    private fun cardMargins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, LhrTheme.dp(this@ConsolesActivity, 10), 0, 0)
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun rebuild() {
        listBox.removeAllViews()
        val projects = loadProjects()
        if (projects.isEmpty()) {
            listBox.addView(LhrTheme.label(this, "Sin proyectos todavía. Crea uno en la sección Proyectos."))
            return
        }
        val snapshot = ProcessStateStore.snapshot(this)
        val alive = ProcessStateStore.isProcessAlive(this)
        for (project in projects) {
            listBox.addView(projectCard(project, snapshot, alive))
        }
    }

    private fun projectCard(project: ProjectInfo, snapshot: ProcessSnapshot, alive: Boolean): View {
        val isActive = alive && snapshot.projectId == project.id && snapshot.projectId.isNotBlank()
        val card = LhrTheme.card(this)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(this).apply {
            text = project.name
            textSize = 16f
            setTextColor(LhrTheme.TEXT)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(LhrTheme.statusPill(this,
            if (isActive) snapshot.status else "DETENIDO",
            if (isActive) LhrTheme.statusColor(snapshot.status) else LhrTheme.MUTED))
        card.addView(head)

        card.addView(LhrTheme.mono(this,
            "Puerto ${project.port} · carpeta " + if (project.folder.isBlank()) "sin importar" else project.folder.takeLast(40),
            11.5f, LhrTheme.MUTED))

        if (isActive) {
            card.addView(LhrTheme.mono(this,
                "PID ${if (snapshot.pid > 0) snapshot.pid.toString() else "-"} · ${snapshot.status.lowercase()} en el puerto ${snapshot.port}",
                11.5f, LhrTheme.ACCENT))
        }

        val open = Button(this).apply {
            text = "ABRIR CONSOLA"
            LhrTheme.styleButton(this@ConsolesActivity, this, LhrTheme.ButtonStyle.PRIMARY)
            setOnClickListener {
                startActivity(Intent(this@ConsolesActivity, ProjectRuntimeActivity::class.java).apply {
                    putExtra(ProjectRuntimeActivity.EXTRA_PROJECT_ID, project.id)
                    putExtra(ProjectRuntimeActivity.EXTRA_PROJECT_NAME, project.name)
                    putExtra(ProjectRuntimeActivity.EXTRA_TREE_URI, project.folder)
                    putExtra(ProjectRuntimeActivity.EXTRA_PORT, project.port)
                })
            }
        }
        card.addView(open, LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = LhrTheme.dp(this@ConsolesActivity, 6)
        })
        return card
    }

    private fun loadProjects(): List<ProjectInfo> {
        return try {
            val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
            val raw = prefs.getString("projects_v2", null) ?: return emptyList()
            val array = JSONArray(raw)
            val list = mutableListOf<ProjectInfo>()
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                list.add(ProjectInfo(
                    id = item.optString("id"),
                    name = item.optString("name", "Proyecto " + (i + 1)),
                    folder = item.optString("folder", ""),
                    port = item.optInt("port", 8080)
                ))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private data class ProjectInfo(val id: String, val name: String, val folder: String, val port: Int)

    private fun toast(value: String) =
        android.widget.Toast.makeText(this, value, android.widget.Toast.LENGTH_SHORT).show()
}
