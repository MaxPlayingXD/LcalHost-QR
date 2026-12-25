package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Panel de puertos: cada proyecto con su puerto, estado del proceso y si el
 * puerto está escuchando. Permite iniciar o detener cada proyecto por
 * separado, y varios pueden convivir a la vez.
 */
class PortsActivity : Activity() {
    private lateinit var listBox: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            rebuild()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND
        ThemeManager.apply(this)
        I18n.init(this)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        val hint = LhrTheme.card(this)
        hint.addView(LhrTheme.label(this, I18n.t("ports.hint")))
        hint.addView(LhrTheme.label(this, I18n.t("ports.multiNote")))
        content.addView(hint, margins())
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listBox, margins())
        LhrDrawer.install(this, I18n.t("ports.title"), LhrDrawer.Section.STORAGE, content)
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun margins(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, dp(10), 0, 0)
    }

    private fun rebuild() {
        listBox.removeAllViews()
        val projects = ProjectLauncher.loadAll(this)
        if (projects.isEmpty()) {
            listBox.addView(LhrTheme.label(this, I18n.t("ports.none")))
            return
        }
        val states = ProcessStateStore.snapshotAll(this)
        for (project in projects) {
            listBox.addView(card(project, states[project.id]))
        }
    }

    private fun card(project: ProjectLauncher.ProjectConfig, state: ProcessSnapshot?): View {
        val card = LhrTheme.card(this)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(TextView(this).apply {
            text = project.name
            textSize = 16f
            setTextColor(LhrTheme.TEXT)
            typeface = Typeface.DEFAULT_BOLD
        })
        column.addView(LhrTheme.mono(this, "0.0.0.0:${project.port}", 12.5f, LhrTheme.ACCENT))
        head.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val running = state?.status == "RUNNING"
        val listening = isPortOpen(project.port)
        head.addView(LhrTheme.statusPill(this,
            when {
                running -> state?.status ?: "RUNNING"
                listening -> I18n.t("ports.listening")
                else -> I18n.t("ports.free")
            },
            when {
                running -> LhrTheme.ACCENT
                listening -> LhrTheme.WARNING
                else -> LhrTheme.MUTED
            }))
        card.addView(head)
        if (state != null && state.lastError.isNotBlank() && state.status == "FAILED") {
            card.addView(LhrTheme.mono(this, state.lastError.take(160), 11f, LhrTheme.DANGER))
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (!running && !listening) {
            actions.addView(actionButton(I18n.t("common.start"), LhrTheme.ButtonStyle.PRIMARY) { startProject(project) })
        } else {
            actions.addView(actionButton(I18n.t("common.stop"), LhrTheme.ButtonStyle.DANGER) {
                ProjectLauncher.stopProject(this, project.id)
                Toast.makeText(this, I18n.t("runtime.stopSent"), Toast.LENGTH_SHORT).show()
            })
        }
        actions.addView(actionButton(I18n.t("ports.preview")) { openPreview(project.port) })
        actions.addView(actionButton(I18n.t("ports.copyUrl")) {
            copy("http://127.0.0.1:${project.port}/")
            Toast.makeText(this, I18n.t("ports.urlCopied"), Toast.LENGTH_SHORT).show()
        })
        card.addView(actions)
        return card
    }

    private fun startProject(project: ProjectLauncher.ProjectConfig) {
        Thread {
            try {
                if (project.folder.isNotBlank()) {
                    // Proyecto con carpeta SAF: iniciar estático como acción rápida.
                    runOnUiThread { ProjectLauncher.launchStatic(this, project) }
                } else {
                    val directory = ProjectLauncher.workspaceDirectory(this, project.id)
                    val analysis = ProjectLauncher.detectFromDirectory(directory)
                    if (analysis.runtimeId == "static") {
                        runOnUiThread {
                            Toast.makeText(this, I18n.t("projects.pickFolderFirst"), Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        runOnUiThread {
                            ProjectLauncher.launchRuntimePrepared(this, project,
                                ProjectRuntimeService.ACTION_START, analysis, directory)
                        }
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    Toast.makeText(this, (error.message ?: "").take(140), Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun isPortOpen(port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 400)
            true
        }
    } catch (_: Exception) {
        false
    }

    private fun openPreview(port: Int) {
        startActivity(Intent(this, PreviewActivity::class.java)
            .putExtra(PreviewActivity.EXTRA_URL, "http://127.0.0.1:$port/")
            .putExtra(PreviewActivity.EXTRA_TITLE, I18n.t("pv.title")))
    }

    private fun copy(value: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("LocalHost QR", value))
    }

    private fun actionButton(value: String, style: LhrTheme.ButtonStyle = LhrTheme.ButtonStyle.SECONDARY, action: () -> Unit) =
        Button(this).apply {
            text = value
            textSize = 12.5f
            LhrTheme.styleButton(this@PortsActivity, this, style)
            minHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
            setOnClickListener { action() }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
