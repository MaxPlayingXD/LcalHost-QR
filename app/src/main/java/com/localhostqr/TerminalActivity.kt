package com.localhostqr

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight command terminal for the selected app workspace.
 * Commands run in an Android shell with the embedded Node/Python tool paths.
 */
class TerminalActivity : Activity() {
    private lateinit var output: TextView
    private lateinit var commandInput: EditText
    private lateinit var pathLabel: TextView
    private lateinit var scroll: ScrollView
    private lateinit var workspace: File
    private var workingDirectory: File? = null
    @Volatile private var activeProcess: Process? = null
    @Volatile private var terminalReady = false
    private val commandRunning = AtomicBoolean(false)
    private var runtimeEnvironment: Map<String, String> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = LhrTheme.BACKGROUND
        window.navigationBarColor = LhrTheme.BACKGROUND

        val prefs = getSharedPreferences(MainActivity.PREFERENCES_NAME, MODE_PRIVATE)
        val projectId = intent.getStringExtra(ProjectRuntimeActivity.EXTRA_PROJECT_ID)
            ?: prefs.getString("selected_project", "default") ?: "default"
        val safeId = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "project" }
        workspace = File(File(filesDir, "workspaces"), safeId).canonicalFile
        workspace.mkdirs()
        workingDirectory = workspace

        buildUi(projectId)
        append("LocalHost QR Terminal · Android ARM64")
        append("Directorio: ${workspace.absolutePath}")
        append("Escribe comandos como ls, pwd, node -v, npm -v, python --version o pip --version.")
        append("La instalación de motores se prepara en segundo plano…")

        Thread({
            val messages = mutableListOf<String>()
            try { EmbeddedRuntime.prepare(this, "node") }
            catch (e: Exception) { messages += "Node/npm no disponible: ${e.message}" }
            try { EmbeddedRuntime.prepare(this, "python") }
            catch (e: Exception) { messages += "Python/pip no disponible: ${e.message}" }
            val nativeDir = applicationInfo.nativeLibraryDir
            val home = File(filesDir, "embedded/home")
            val temp = File(cacheDir, "runtime-tmp").apply { mkdirs() }
            val env = linkedMapOf(
                "HOME" to home.absolutePath,
                "TMPDIR" to temp.absolutePath,
                "PATH" to "${File(home, "bin").absolutePath}:$nativeDir:/system/bin:/system/xbin",
                "LD_LIBRARY_PATH" to nativeDir,
                "TERM" to "dumb",
                "PS1" to "localhostqr$ "
            )
            val nodeEnv = runCatching { EmbeddedRuntime.processEnvironment(this, "node", workspace, 0) }.getOrDefault(emptyMap())
            val pythonEnv = runCatching { EmbeddedRuntime.processEnvironment(this, "python", workspace, 0) }.getOrDefault(emptyMap())
            env.putAll(nodeEnv)
            env.putAll(pythonEnv)
            env["PATH"] = "${File(home, "bin").absolutePath}:$nativeDir:/system/bin:/system/xbin"
            runtimeEnvironment = env
            runOnUiThread {
                terminalReady = true
                commandInput.isEnabled = true
                commandInput.hint = "Escribe un comando…"
                append("Terminal listo.")
                messages.forEach { append(it) }
                pathLabel.text = workingDirectory?.absolutePath ?: workspace.absolutePath
            }
        }, "localhostqr-terminal-setup").start()
    }

    private fun buildUi(projectId: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(LhrTheme.BACKGROUND)
            setPadding(dp(12), dp(10), dp(12), dp(12))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val menu = Button(this).apply {
            text = "☰"
            LhrTheme.styleButton(this@TerminalActivity, this)
            setOnClickListener { showNavigation(this) }
        }
        toolbar.addView(menu, LinearLayout.LayoutParams(dp(52), dp(46)))
        val heading = TextView(this).apply {
            text = "Terminal"
            textSize = 21f
            setTextColor(LhrTheme.TEXT)
            setPadding(dp(12), 0, 0, 0)
        }
        toolbar.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val stop = Button(this).apply {
            text = "Detener"
            LhrTheme.styleButton(this@TerminalActivity, this)
            setOnClickListener { stopCommand() }
        }
        toolbar.addView(stop)
        root.addView(toolbar)

        pathLabel = TextView(this).apply {
            setTextColor(LhrTheme.MUTED)
            textSize = 11f
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        root.addView(pathLabel)

        scroll = ScrollView(this).apply {
            background = LhrTheme.panel(this@TerminalActivity, raised = true)
            isFillViewport = true
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        output = TextView(this).apply {
            setTextColor(LhrTheme.TEXT)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scroll.addView(output)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val commandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        commandInput = EditText(this).apply {
            isEnabled = false
            hint = "Preparando Node.js y Python…"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(LhrTheme.TEXT)
            setHintTextColor(LhrTheme.MUTED)
            background = LhrTheme.field(this@TerminalActivity)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnEditorActionListener { _, _, _ -> executeCommand(); true }
        }
        commandRow.addView(commandInput, LinearLayout.LayoutParams(0, dp(50), 1f))
        val run = Button(this).apply {
            text = "Ejecutar"
            LhrTheme.styleButton(this@TerminalActivity, this, primary = true)
            setOnClickListener { executeCommand() }
        }
        commandRow.addView(run, LinearLayout.LayoutParams(-2, dp(50)).apply { leftMargin = dp(8) })
        root.addView(commandRow)
        setContentView(root)
    }

    private fun showNavigation(anchor: Button) {
        val menu = android.widget.PopupMenu(this, anchor)
        menu.menu.add("Inicio").setOnMenuItemClickListener {
            startActivity(Intent(this, MainActivity::class.java)); finish(); true
        }
        menu.menu.add("Centro de desarrolladores").setOnMenuItemClickListener {
            startActivity(Intent(this, DeveloperCenterActivity::class.java)); finish(); true
        }
        menu.menu.add("Administrador de proyectos").setOnMenuItemClickListener {
            startActivity(Intent(this, MainActivity::class.java)); finish(); true
        }
        menu.menu.add("Recursos del sistema").setOnMenuItemClickListener {
            startActivity(Intent(this, DeveloperCenterActivity::class.java)); finish(); true
        }
        menu.show()
    }

    private fun executeCommand() {
        val command = commandInput.text.toString().trim()
        if (command.isBlank()) return
        if (!terminalReady) {
            toast("Espera a que termine la preparación de Node.js y Python.")
            return
        }
        if (!commandRunning.compareAndSet(false, true)) {
            toast("Ya hay un comando en ejecución.")
            return
        }
        commandInput.setText("")
        append("$ $command")

        if (command == "clear" || command == "cls") {
            output.text = ""
            commandRunning.set(false)
            return
        }
        if (command == "pwd") {
            append(workingDirectory?.absolutePath ?: workspace.absolutePath)
            commandRunning.set(false)
            return
        }
        if (command == "cd" || command.startsWith("cd ")) {
            val target = command.removePrefix("cd").trim().trim('"', '\'')
            val next = if (target.isBlank()) workspace else File(workingDirectory ?: workspace, target)
            val canonical = next.canonicalFile
            if (canonical.isDirectory && (canonical.path == filesDir.canonicalPath ||
                    canonical.path.startsWith(filesDir.canonicalPath + File.separator))) {
                workingDirectory = canonical
                pathLabel.text = canonical.absolutePath
            } else append("cd: no existe el directorio o está fuera del almacenamiento de la aplicación.")
            commandRunning.set(false)
            return
        }

        Thread({
            try {
                val builder = ProcessBuilder("/system/bin/sh", "-c", command)
                    .directory(workingDirectory ?: workspace)
                    .redirectErrorStream(true)
                builder.environment().putAll(runtimeEnvironment)
                val child = builder.start()
                activeProcess = child
                child.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        runOnUiThread { append(line) }
                    }
                }
                val code = child.waitFor()
                runOnUiThread { append("Proceso terminado · código $code") }
            } catch (e: IOException) {
                runOnUiThread { append("Error de consola: ${e.message ?: "I/O interrumpido"}") }
            } catch (e: Exception) {
                runOnUiThread { append("Error: ${e.message ?: e.javaClass.simpleName}") }
            } finally {
                activeProcess = null
                commandRunning.set(false)
            }
        }, "localhostqr-terminal-command").start()
    }

    private fun stopCommand() {
        val process = activeProcess
        if (process == null) {
            toast("No hay ningún comando ejecutándose.")
            return
        }
        runCatching { process.destroy() }
        Thread({
            try {
                if (!process.waitFor(1200, java.util.concurrent.TimeUnit.MILLISECONDS)) process.destroyForcibly()
            } catch (_: Exception) {
                runCatching { process.destroyForcibly() }
            }
        }).start()
        append("^C · orden de detención enviada")
    }

    private fun append(line: String) {
        if (!::output.isInitialized) return
        val existing = output.text.toString()
        val updated = (existing + line + "\n").takeLast(36_000)
        output.text = updated
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        activeProcess?.let { runCatching { it.destroyForcibly() } }
        activeProcess = null
        super.onDestroy()
    }
}
