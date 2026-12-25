package com.localhostqr

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Widget de inicio rápido: un botón para INICIAR/DETENER el último proyecto
 * usado (o el primero con autoarranque). La vista es RemoteViews (única
 * excepción XML permitida del proyecto, exigida por el sistema de widgets).
 */
class QuickStartWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, buildViews(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_START_LAST -> {
                val config = pickProject(context)
                if (config != null) {
                    Thread {
                        try {
                            if (config.folder.isNotBlank()) {
                                ProjectLauncher.launchStatic(context, config)
                            } else {
                                val directory = ProjectLauncher.workspaceDirectory(context, config.id)
                                val analysis = ProjectLauncher.detectFromDirectory(directory)
                                if (analysis.supported && analysis.runtimeId != "static") {
                                    ProjectLauncher.launchRuntimePrepared(
                                        context, config, ProjectRuntimeService.ACTION_START, analysis, directory)
                                }
                            }
                        } catch (_: Exception) {}
                    }.start()
                }
            }
            ACTION_STOP_LAST -> {
                val config = pickProject(context)
                if (config != null) ProjectLauncher.stopProject(context, config.id)
            }
        }
        AppWidgetManager.getInstance(context).updateAppWidget(
            ComponentName(context, QuickStartWidgetProvider::class.java), buildViews(context)
        )
    }

    private fun pickProject(context: Context): ProjectLauncher.ProjectConfig? {
        val prefs = context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val selected = prefs.getString("selected_project", null)
        val all = ProjectLauncher.loadAll(context)
        return all.firstOrNull { it.id == selected }
            ?: all.firstOrNull { it.autostart }
            ?: all.firstOrNull()
    }

    private fun buildViews(context: Context): RemoteViews {
        val config = pickProject(context)
        val running = config != null &&
            ProcessStateStore.snapshotOf(context, config.id).status == "RUNNING"
        val views = RemoteViews(context.packageName, R.layout.widget_quick_start)
        views.setTextViewText(R.id.widget_title,
            config?.name?.take(26) ?: I18n.t("widget.label"))
        views.setTextViewText(R.id.widget_status,
            if (running) I18n.t("ports.listening") else I18n.t("ports.free"))
        if (running) {
            views.setTextViewText(R.id.widget_button, I18n.t("widget.stop"))
            views.setOnClickPendingIntent(R.id.widget_button, pending(context, ACTION_STOP_LAST, 1))
        } else {
            views.setTextViewText(R.id.widget_button, I18n.t("widget.start"))
            views.setOnClickPendingIntent(R.id.widget_button, pending(context, ACTION_START_LAST, 2))
        }
        return views
    }

    private fun pending(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, QuickStartWidgetProvider::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        const val ACTION_START_LAST = "com.localhostqr.widget.START_LAST"
        const val ACTION_STOP_LAST = "com.localhostqr.widget.STOP_LAST"
    }
}
