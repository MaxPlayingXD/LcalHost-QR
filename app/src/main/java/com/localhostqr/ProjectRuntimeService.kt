package com.localhostqr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.TimeUnit

class ProjectRuntimeService : Service() {
    companion object {
        const val ACTION_INSTALL = "com.localhostqr.runtime.INSTALL"
        const val ACTION_START = "com.localhostqr.runtime.START"
        const val ACTION_STOP = "com.localhostqr.runtime.STOP"
        const val EXTRA_PROJECT_ID = "runtime_project_id"
        const val EXTRA_RUNTIME_ID = "runtime_id"
        const val EXTRA_PROJECT_DIR = "runtime_project_dir"
        const val EXTRA_FRAMEWORK = "runtime_framework"
        const val EXTRA_ENTRY = "runtime_entry"
        const val EXTRA_ARGS = "runtime_args"
        const val EXTRA_PORT = "runtime_port"
        private const val CHANNEL = "localhost_qr_runtime"
        private const val NOTIFICATION_ID = 79
    }

    @Volatile private var activeProcess: Process? = null
    @Volatile private var activePid: Int = 0
    @Volatile private var stopRequested = false
    @Volatile private var activeProjectId = ""
    @Volatile private var activeRunId = 0L

    private fun isCancelled(runId: Long): Boolean = stopRequested || runId != activeRunId

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "LocalHost QR · Proyectos", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val commandIntent = intent ?: return START_NOT_STICKY
        when (commandIntent.action) {
            ACTION_STOP -> {
                stopRequested = true
                activeRunId += 1L
                stopActiveProcess()
                if (activeProjectId.isNotBlank()) {
                    ProcessStateStore.markStopped(this, activeProjectId)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            ACTION_INSTALL, ACTION_START -> {
                val projectId = commandIntent.getStringExtra(EXTRA_PROJECT_ID).orEmpty()
                val runtimeId = commandIntent.getStringExtra(EXTRA_RUNTIME_ID).orEmpty()
                val projectPath = commandIntent.getStringExtra(EXTRA_PROJECT_DIR).orEmpty()
                val framework = commandIntent.getStringExtra(EXTRA_FRAMEWORK).orEmpty()
                val entry = commandIntent.getStringExtra(EXTRA_ENTRY).orEmpty()
                val args = commandIntent.getStringArrayListExtra(EXTRA_ARGS).orEmpty()
                val port = commandIntent.getIntExtra(EXTRA_PORT, 8080).coerceIn(1024, 65535)

                stopRequested = true
                stopActiveProcess()
                val runId = ++activeRunId
                stopRequested = false
                activeProjectId = projectId
                startForeground(NOTIFICATION_ID, notification("Preparando $framework · puerto $port"))
                Thread({
                    try {
                        val projectDir = validateProjectDirectory(projectPath)
                        require(projectId.isNotBlank()) { "Falta el identificador del proyecto." }
                        require(runtimeId == "node" || runtimeId == "python") { "Runtime no compatible: $runtimeId" }
                        EmbeddedRuntime.prepare(this, runtimeId)
                        RuntimeLogStore.append(this, projectId, "LocalHost QR · $framework")
                        RuntimeLogStore.append(this, projectId, "Proyecto: ${projectDir.absolutePath}")
                        val installingOnly = commandIntent.action == ACTION_INSTALL

                        ProcessStateStore.markInstalling(this, projectId, runtimeId, port)
                        val installExit = installDependencies(projectDir, projectId, runtimeId, framework, runId, force = installingOnly)
                        if (isCancelled(runId)) {
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "Operación cancelada.")
                            return@Thread
                        }
                        if (installExit != 0) {
                            ProcessStateStore.markFailed(this, projectId, runtimeId, port,
                                "La instalación de dependencias terminó con código $installExit.")
                            return@Thread
                        }
                        if (installingOnly) {
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "Dependencias instaladas.")
                            RuntimeLogStore.append(this, projectId, "Dependencias instaladas correctamente.")
                            return@Thread
                        }

                        prepareFrameworkCompatibility(projectDir, runtimeId, framework, projectId)
                        ProcessStateStore.markStarting(this, projectId, runtimeId, port)
                        val command = buildStartCommand(projectDir, runtimeId, framework, entry, args, port)
                        RuntimeLogStore.append(this, projectId, "Ejecutando: " + command.joinToString(" "))
                        val builder = ProcessBuilder(command)
                            .directory(projectDir)
                            .redirectErrorStream(true)
                        builder.environment().putAll(
                            EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, port)
                        )
                        val child = builder.start()
                        activeProcess = child
                        if (isCancelled(runId)) {
                            runCatching { child.destroyForcibly() }
                            return@Thread
                        }
                        activePid = findRuntimePid(projectDir, runtimeId)
                        ProcessStateStore.markRunning(this, projectId, runtimeId, port, activePid)
                        getSystemService(NotificationManager::class.java)?.notify(
                            NOTIFICATION_ID, notification("Proyecto activo · puerto $port")
                        )
                        child.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            lines.forEach { line -> RuntimeLogStore.append(this, projectId, line) }
                        }
                        val exitCode = child.waitFor()
                        activeProcess = null
                        activePid = 0
                        if (isCancelled(runId)) {
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "Servidor detenido.")
                        } else if (exitCode == 0) {
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "El proceso terminó.")
                            RuntimeLogStore.append(this, projectId, "El proceso terminó con código 0.")
                        } else {
                            ProcessStateStore.markFailed(this, projectId, runtimeId, port,
                                "El proceso terminó con código $exitCode. Revisa la consola.")
                            RuntimeLogStore.append(this, projectId, "ERROR: proceso terminado con código $exitCode.")
                        }
                    } catch (error: Exception) {
                        val message = error.message ?: error.javaClass.simpleName
                        if (isCancelled(runId)) {
                            RuntimeLogStore.append(this, projectId, "Operación detenida por el usuario.")
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "Operación cancelada.")
                        } else {
                            RuntimeLogStore.append(this, projectId, "ERROR: $message")
                            ProcessStateStore.markFailed(this, projectId, runtimeId, port, message)
                        }
                    } finally {
                        if (runId == activeRunId) {
                            activeProcess = null
                            activePid = 0
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf(startId)
                        }
                    }
                }, "localhostqr-runtime").start()
            }
        }
        return START_NOT_STICKY
    }

    private fun findRuntimePid(projectDir: File, runtimeId: String): Int {
        val executableName = if (runtimeId == "node") "libnode_cli.so" else "libpython_cli.so"
        val expectedWorkingDirectory = projectDir.canonicalPath
        repeat(20) {
            val procEntries = File("/proc").listFiles().orEmpty()
            for (entry in procEntries) {
                if (!entry.isDirectory || !entry.name.matches(Regex("[0-9]+"))) continue
                val commandLine = runCatching {
                    File(entry, "cmdline").readBytes().toString(Charsets.UTF_8).replace('\u0000', ' ')
                }.getOrDefault("")
                if (!commandLine.contains(executableName)) continue
                val workingDirectory = runCatching { File(entry, "cwd").canonicalPath }.getOrNull()
                if (workingDirectory == expectedWorkingDirectory) {
                    return entry.name.toIntOrNull() ?: 0
                }
            }
            try { Thread.sleep(50) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return 0
            }
        }
        RuntimeLogStore.append(this, activeProjectId, "Aviso: no se pudo consultar el PID del runtime; el control por servicio sigue activo.")
        return 0
    }

    private fun installDependencies(projectDir: File, projectId: String, runtimeId: String, framework: String, runId: Long, force: Boolean): Int {
        return when (runtimeId) {
            "node" -> {
                if (!File(projectDir, "package.json").isFile) {
                    RuntimeLogStore.append(this, projectId, "No hay package.json. Se omite npm install.")
                    0
                } else if (!force && File(projectDir, "node_modules").isDirectory) {
                    RuntimeLogStore.append(this, projectId, "node_modules ya existe. Se omite npm install.")
                    0
                } else {
                    val node = EmbeddedRuntime.nodeBinary(this).absolutePath
                    val npm = EmbeddedRuntime.nodeNpm(this).absolutePath
                    val corepack = EmbeddedRuntime.nodeCorepack(this).absolutePath
                    when {
                        File(projectDir, "pnpm-lock.yaml").isFile ->
                            runLoggedCommand(listOf(node, corepack, "pnpm", "install"),
                                projectDir, projectId, runtimeId, "corepack pnpm install", runId)
                        File(projectDir, "yarn.lock").isFile ->
                            runLoggedCommand(listOf(node, corepack, "yarn", "install"),
                                projectDir, projectId, runtimeId, "corepack yarn install", runId)
                        else ->
                            runLoggedCommand(
                                listOf(node, npm, "install", "--no-audit", "--no-fund", "--fetch-retries=2", "--fetch-timeout=120000", "--include=optional", "--maxsockets=4"),
                                projectDir, projectId, runtimeId, "npm install", runId
                            )
                    }
                }
            }
            "python" -> {
                val requirements = File(projectDir, "requirements.txt")
                val pyproject = File(projectDir, "pyproject.toml")
                if (!requirements.isFile && !pyproject.isFile) {
                    RuntimeLogStore.append(this, projectId, "No hay requirements.txt ni pyproject.toml. Se omite pip install.")
                    0
                } else if (!force && File(projectDir, ".python-packages").listFiles()?.isNotEmpty() == true) {
                    RuntimeLogStore.append(this, projectId, "Las dependencias Python ya están instaladas. Se omite pip install.")
                    0
                } else {
                    val python = EmbeddedRuntime.pythonBinary(this).absolutePath
                    val env = EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, 0)
                    // pip and ensurepip are already bundled in the embedded CPython runtime.
                    // Only accept wheels: Android cannot compile arbitrary Linux C/Rust extensions.
                    val packages = File(projectDir, ".python-packages").apply { mkdirs() }
                    val args = buildList {
                        addAll(listOf(python, "-m", "pip", "install", "--disable-pip-version-check",
                            "--no-input", "--only-binary=:all:", "--target", packages.absolutePath))
                        if (requirements.isFile) addAll(listOf("-r", requirements.absolutePath))
                        else add(projectDir.absolutePath)
                        if (framework.equals("FastAPI", true)) add("uvicorn")
                    }
                    runLoggedCommand(args, projectDir, projectId, runtimeId, "pip install (solo wheels compatibles)", runId, env)
                }
            }
            else -> 1
        }
    }

    private fun prepareFrameworkCompatibility(
        projectDir: File,
        runtimeId: String,
        framework: String,
        projectId: String
    ) {
        if (runtimeId != "node" || framework != "Next.js") return
        val babelRc = File(projectDir, ".babelrc")
        val babelConfig = File(projectDir, "babel.config.js")
        val babelJsonConfig = File(projectDir, "babel.config.json")
        if (!babelRc.exists() && !babelConfig.exists() && !babelJsonConfig.exists()) {
            babelRc.writeText(
                """{"presets":["next/babel"]}""",
                Charsets.UTF_8
            )
            RuntimeLogStore.append(this, projectId,
                "Next.js: se añadió .babelrc con next/babel para evitar depender del binario SWC nativo de Linux.")
        }

        val nextManifest = File(projectDir, "node_modules/next/package.json")
        val major = runCatching {
            val version = org.json.JSONObject(nextManifest.readText(Charsets.UTF_8)).optString("version")
            version.substringBefore('.').toInt()
        }.getOrDefault(0)
        if (major >= 16) {
            RuntimeLogStore.append(this, projectId,
                "Next.js $major: se forzará Webpack porque Turbopack no dispone de bindings nativos Android.")
        }
    }

    private fun buildStartCommand(
        projectDir: File,
        runtimeId: String,
        framework: String,
        entry: String,
        args: List<String>,
        port: Int
    ): List<String> {
        require(entry.isNotBlank()) { "No se encontró un punto de entrada para ejecutar el proyecto." }
        if (runtimeId == "node" && args.size >= 2 && args[0] == "__npm_script__") {
            return listOf(
                EmbeddedRuntime.nodeBinary(this).absolutePath,
                EmbeddedRuntime.nodeNpm(this).absolutePath,
                "run",
                args[1]
            )
        }
        val entryFile = File(projectDir, entry).canonicalFile
        require(entryFile.path.startsWith(projectDir.canonicalPath + File.separator) && entryFile.isFile) {
            "El punto de entrada del proyecto no existe o está fuera de la carpeta importada: $entry"
        }
        return when (runtimeId) {
            "node" -> buildList {
                add(EmbeddedRuntime.nodeBinary(this@ProjectRuntimeService).absolutePath)
                if (entryFile.extension.equals("ts", true)) add("--experimental-strip-types")
                add(entryFile.absolutePath)
                if (framework == "Next.js") {
                    val nextManifest = File(projectDir, "node_modules/next/package.json")
                    val major = runCatching {
                        org.json.JSONObject(nextManifest.readText(Charsets.UTF_8))
                            .optString("version").substringBefore('.').toInt()
                    }.getOrDefault(0)
                    if (major >= 16) add("--webpack")
                }
                args.forEach { add(it.replace("{PORT}", port.toString())) }
            }
            "python" -> {
                if (framework.equals("Django", true)) {
                    listOf(EmbeddedRuntime.pythonBinary(this).absolutePath, entryFile.absolutePath) +
                        args.map { it.replace("{PORT}", port.toString()) }
                } else if (framework.equals("Flask", true) || framework.equals("FastAPI", true)) {
                    val runner = File(projectDir, ".localhostqr_runner.py")
                    runner.writeText(
                        "import importlib.util, sys, os\n" +
                        "p=sys.argv[1]\n" +
                        "spec=importlib.util.spec_from_file_location('lhr_project', p)\n" +
                        "m=importlib.util.module_from_spec(spec)\n" +
                        "sys.modules['lhr_project']=m\n" +
                        "spec.loader.exec_module(m)\n" +
                        "app=getattr(m,'app',None) or getattr(m,'application',None)\n" +
                        "if app is None: raise RuntimeError('No se encontró app ni application en el módulo')\n" +
                        "port=int(os.environ.get('PORT','8080'))\n" +
                        "if hasattr(app,'run'): app.run(host='0.0.0.0',port=port)\n" +
                        "else:\n import uvicorn\n uvicorn.run(app,host='0.0.0.0',port=port)\n",
                        Charsets.UTF_8
                    )
                    listOf(EmbeddedRuntime.pythonBinary(this).absolutePath, runner.absolutePath, entryFile.absolutePath)
                } else {
                    listOf(EmbeddedRuntime.pythonBinary(this).absolutePath, entryFile.absolutePath)
                }
            }
            else -> error("Runtime no compatible.")
        }
    }

    private fun runLoggedCommand(
        command: List<String>,
        projectDir: File,
        projectId: String,
        runtimeId: String,
        label: String,
        runId: Long,
        extraEnv: Map<String, String> = EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, 0)
    ): Int {
        if (isCancelled(runId)) return 130
        RuntimeLogStore.append(this, projectId, "$ $label")
        val builder = ProcessBuilder(command).directory(projectDir).redirectErrorStream(true)
        builder.environment().putAll(extraEnv)
        val child = builder.start()
        activeProcess = child
        var interruptedByStop = false
        try {
            child.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    RuntimeLogStore.append(this, projectId, line)
                }
            }
        } catch (error: java.io.IOException) {
            if (!isCancelled(runId)) throw error
            interruptedByStop = true
        } finally {
            if (activeProcess === child) activeProcess = null
        }
        val exit = runCatching { child.waitFor() }.getOrDefault(130)
        if (isCancelled(runId) || interruptedByStop) {
            RuntimeLogStore.append(this, projectId, "$label cancelado.")
            return 130
        }
        RuntimeLogStore.append(this, projectId, "$label terminó con código $exit.")
        if (exit != 0 && runtimeId == "node" &&
            (File(projectDir, "node_modules/esbuild/install.js").isFile ||
             File(projectDir, "node_modules/@esbuild").isDirectory)
        ) {
            RuntimeLogStore.append(this, projectId,
                "Aviso: este proyecto utiliza esbuild. Comprueba que exista un binario esbuild compatible con Android ARM64; los binarios Linux/Windows/macOS no funcionan en Android.")
        }
        if (exit != 0 && runtimeId == "python") {
            RuntimeLogStore.append(this, projectId,
                "Aviso: pip solo instala wheels compatibles. Si una dependencia exige compilar extensiones nativas de Linux, necesitará una versión compatible con Android.")
        }
        return exit
    }

    private fun validateProjectDirectory(rawPath: String): File {
        require(rawPath.isNotBlank()) { "Importa el proyecto antes de ejecutarlo." }
        val base = File(filesDir, "workspaces").canonicalFile
        val directory = File(rawPath).canonicalFile
        require(directory.isDirectory && directory.path.startsWith(base.path + File.separator)) {
            "La carpeta de trabajo no es válida. Vuelve a importar el proyecto."
        }
        return directory
    }

    private fun stopActiveProcess() {
        val current = activeProcess
        if (current != null) {
            runCatching { current.destroy() }
            try {
                if (!current.waitFor(2, TimeUnit.SECONDS)) current.destroyForcibly()
            } catch (_: Exception) {
                runCatching { current.destroyForcibly() }
            }
        }
        if (activePid > 0) {
            runCatching { android.os.Process.killProcess(activePid) }
        }
        activePid = 0
        activeProcess = null
    }

    private fun notification(message: String): Notification {
        val stopIntent = PendingIntent.getService(
            this, 80, Intent(this, ProjectRuntimeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 81, Intent(this, ProjectRuntimeActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("LocalHost QR · Runtime")
            .setContentText(message)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Detener proyecto", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopRequested = true
        activeRunId += 1L
        stopActiveProcess()
        super.onDestroy()
    }
}
