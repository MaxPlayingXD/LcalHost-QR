package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray

/**
 * Menú hamburguesa reutilizable. El botón vive en la esquina superior derecha
 * de cada pantalla y el panel entra deslizándose desde la derecha, con acceso
 * a todas las secciones de la app. Sin dependencias nuevas: todo se construye
 * con vistas del sistema.
 */
object LhrDrawer {

    enum class Section(val titleKey: String, val subKey: String) {
        PROJECTS("drawer.projects", "drawer.projects.sub"),
        CONSOLES("drawer.consoles", "drawer.consoles.sub"),
        DATABASE("drawer.database", "drawer.database.sub"),
        FILES("drawer.files", "drawer.files.sub"),
        EDITOR("drawer.editor", "drawer.editor.sub"),
        STORAGE("drawer.storage", "drawer.storage.sub"),
        DEVELOPER("drawer.developer", "drawer.developer.sub"),
        SETTINGS("drawer.settings", "drawer.settings.sub")
    }

    /**
     * Instala la estructura completa en la actividad: barra superior + contenido
     * + panel lateral oculto. El contenido mantiene el resto de la pantalla.
     */
    fun install(activity: Activity, title: String, active: Section, content: View) {
        val metrics = activity.resources.displayMetrics
        val width = minOf(LhrTheme.dp(activity, 320), (metrics.widthPixels * 0.84f).toInt())

        val scrim = View(activity).apply {
            background = ColorDrawable(LhrTheme.SCRIM)
            visibility = View.GONE
        }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(LhrTheme.DRAWER_BG)
                setStroke(LhrTheme.dp(activity, 1), LhrTheme.BORDER)
            }
        }
        buildPanelContent(activity, active, panel) { closePanel(scrim, panel) }

        fun openPanel() {
            scrim.visibility = View.VISIBLE
            scrim.alpha = 0f
            scrim.animate().alpha(1f).setDuration(180).start()
            panel.translationX = width.toFloat()
            panel.animate().translationX(0f).setDuration(200).start()
        }
        scrim.setOnClickListener { closePanel(scrim, panel) }

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LhrTheme.BACKGROUND)
        }
        column.addView(LhrTheme.topBar(activity, title) { openPanel() })
        column.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        val root = FrameLayout(activity).apply { setBackgroundColor(LhrTheme.BACKGROUND) }
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        root.addView(panel, FrameLayout.LayoutParams(width, -1, Gravity.END))
        panel.translationX = width.toFloat()
        activity.setContentView(root)
    }

    private fun closePanel(scrim: View, panel: View) {
        val width = (panel.layoutParams?.width ?: 0).takeIf { it > 0 } ?: panel.width
        panel.animate().translationX(width.toFloat()).setDuration(180).start()
        scrim.animate().alpha(0f).setDuration(180)
            .withEndAction { scrim.visibility = View.GONE }.start()
    }

    private fun buildPanelContent(activity: Activity, active: Section, panel: LinearLayout, onClose: () -> Unit) {
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(LhrTheme.dp(activity, 18), LhrTheme.dp(activity, 16), LhrTheme.dp(activity, 18), LhrTheme.dp(activity, 10))
        }
        header.addView(TextView(activity).apply {
            text = I18n.t("app.name")
            textSize = 19f
            setTextColor(LhrTheme.TEXT)
            setTypeface(null, Typeface.BOLD)
        })
        header.addView(TextView(activity).apply {
            text = "v2.3.0 · " + I18n.t("app.tagline")
            textSize = 11.5f
            setTextColor(LhrTheme.ACCENT)
            setTypeface(null, Typeface.BOLD)
        })
        panel.addView(header)

        val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        Section.values().forEach { section ->
            list.addView(itemRow(activity, section, section == active) {
                onClose()
                navigate(activity, section)
            })
        }
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        panel.addView(TextView(activity).apply {
            text = I18n.t("app.privacy")
            textSize = 11f
            setTextColor(LhrTheme.MUTED)
            setPadding(LhrTheme.dp(activity, 18), LhrTheme.dp(activity, 12), LhrTheme.dp(activity, 18), LhrTheme.dp(activity, 14))
        })
    }

    private fun itemRow(activity: Activity, section: Section, isActive: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            if (isActive) background = GradientDrawable().apply { setColor(LhrTheme.DRAWER_ACTIVE) }
        }
        val bar = View(activity).apply {
            setBackgroundColor(if (isActive) LhrTheme.ACCENT else Color.TRANSPARENT)
        }
        row.addView(bar, LinearLayout.LayoutParams(LhrTheme.dp(activity, 4), LinearLayout.LayoutParams.MATCH_PARENT))
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(LhrTheme.dp(activity, 14), LhrTheme.dp(activity, 13), LhrTheme.dp(activity, 10), LhrTheme.dp(activity, 13))
        }
        column.addView(TextView(activity).apply {
            text = I18n.t(section.titleKey)
            textSize = 15f
            setTextColor(if (isActive) LhrTheme.ACCENT else LhrTheme.TEXT)
            setTypeface(null, if (isActive) Typeface.BOLD else Typeface.NORMAL)
        })
        column.addView(TextView(activity).apply {
            text = I18n.t(section.subKey)
            textSize = 11f
            setTextColor(LhrTheme.MUTED)
        })
        row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** Navega a una sección reutilizando instancias existentes (sin apilar pantallas). */
    fun navigate(activity: Activity, section: Section) {
        val target: Class<out Activity> = when (section) {
            Section.PROJECTS -> MainActivity::class.java
            Section.CONSOLES -> ConsolesActivity::class.java
            Section.DATABASE -> DatabaseActivity::class.java
            Section.FILES -> FileExplorerActivity::class.java
            Section.EDITOR -> CodeEditorActivity::class.java
            Section.STORAGE -> StorageActivity::class.java
            Section.DEVELOPER -> DeveloperCenterActivity::class.java
            Section.SETTINGS -> SettingsActivity::class.java
        }
        if (activity::class.java == target) return
        val intent = Intent(activity, target)
            .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (target == DatabaseActivity::class.java) applyProjectExtras(activity, intent)
        activity.startActivity(intent)
    }

    /** Proyecto seleccionado actualmente en la pantalla Proyectos (prefs compartidas). */
    fun selectedProject(activity: Activity): org.json.JSONObject? {
        return try {
            val prefs = activity.getSharedPreferences(MainActivity.PREFERENCES_NAME, Activity.MODE_PRIVATE)
            val raw = prefs.getString("projects_v2", null) ?: return null
            val selected = prefs.getString("selected_project", null) ?: return null
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                if (item.optString("id") == selected) return item
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun applyProjectExtras(activity: Activity, intent: Intent) {
        val project = selectedProject(activity) ?: return
        intent.putExtra(DatabaseActivity.EXTRA_PROJECT_ID, project.optString("id", "default"))
        intent.putExtra(DatabaseActivity.EXTRA_PROJECT_NAME, project.optString("name", "Proyecto"))
        intent.putExtra(DatabaseActivity.EXTRA_PORT, project.optInt("port", 8080))
    }
}
