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
    @Volatile private var scriptEnvironment: Map<String, String> = emptyMap()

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

                stopRequested = false
                stopActiveProcess()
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
                        val installExit = installDependencies(projectDir, projectId, runtimeId, framework, force = installingOnly)
                        if (stopRequested) {
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "Operación cancelada.")
                            return@Thread
                        }
                        if (installExit != 0) {
                            RuntimeLogStore.append(this, projectId,
                                "AYUDA: revisa el final del registro de npm. Si el fallo es un postinstall nativo " +
                                    "(esbuild, rollup, node-gyp), ese paquete necesita binarios que este Android puede " +
                                    "bloquear; prueba con --ignore-scripts o usa un proyecto sin dependencias nativas.")
                            ProcessStateStore.markFailed(this, projectId, runtimeId, port,
                                "La instalación de dependencias terminó con código $installExit. Revisa la consola.")
                            return@Thread
                        }
                        if (installingOnly) {
                            ProcessStateStore.markStopped(this, projectId, runtimeId, port, "Dependencias instaladas.")
                            RuntimeLogStore.append(this, projectId, "Dependencias instaladas correctamente.")
                            return@Thread
                        }

                        prepareFrameworkCompatibility(projectDir, runtimeId, framework, projectId)
                        ProcessStateStore.markStarting(this, projectId, runtimeId, port)
                        scriptEnvironment = emptyMap()
                        val command = buildStartCommand(projectDir, projectId, runtimeId, framework, entry, args, port)
                        RuntimeLogStore.append(this, projectId, "Ejecutando: " + command.joinToString(" "))
                        val builder = ProcessBuilder(command)
                            .directory(projectDir)
                            .redirectErrorStream(true)
                        builder.environment().putAll(
                            EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, port)
                        )
                        builder.environment().putAll(scriptEnvironment)
                        val child = builder.start()
                        activeProcess = child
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
                        if (stopRequested) {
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
                        RuntimeLogStore.append(this, projectId, "ERROR: $message")
                        ProcessStateStore.markFailed(this, projectId, runtimeId, port, message)
                    } finally {
                        activeProcess = null
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf(startId)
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

    private fun installDependencies(projectDir: File, projectId: String, runtimeId: String, framework: String, force: Boolean): Int {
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
                    // Los postinstall de paquetes nativos (esbuild, rollup, node-gyp)
                    // pueden fallar en Android porque validan sus binarios ejecutándolos
                    // y el sistema bloquea exec desde los datos de la app. Se intenta la
                    // instalación normal y, si un postinstall la tira, se repite con
                    // --ignore-scripts; después NpmBinShebangPatcher y EsbuildAndroidRepair
                    // dejan el árbol listo para ejecutarse sin shell.
                    val installEnv = EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, 0)
                        .toMutableMap()
                    installEnv["ESBUILD_BINARY_PATH"] =
                        EsbuildAndroidRepair.expectedBinaryPath(projectDir).absolutePath
                    when {
                        File(projectDir, "pnpm-lock.yaml").isFile ->
                            runLoggedCommand(listOf(node, corepack, "pnpm", "install"),
                                projectDir, projectId, runtimeId, "corepack pnpm install", installEnv)
                        File(projectDir, "yarn.lock").isFile ->
                            runLoggedCommand(listOf(node, corepack, "yarn", "install"),
                                projectDir, projectId, runtimeId, "corepack yarn install", installEnv)
                        else -> {
                            var exit = runLoggedCommand(
                                listOf(node, npm, "install", "--no-audit", "--no-fund"),
                                projectDir, projectId, runtimeId, "npm install", installEnv
                            )
                            if (exit != 0) {
                                RuntimeLogStore.append(this, projectId,
                                    "Reintento con --ignore-scripts: los scripts postinstall nativos no son fiables en Android.")
                                exit = runLoggedCommand(
                                    listOf(node, npm, "install", "--no-audit", "--no-fund", "--ignore-scripts"),
                                    projectDir, projectId, runtimeId, "npm install --ignore-scripts", installEnv
                                )
                            }
                            exit
                        }
                    }.also { exit ->
                        if (exit == 0) postInstallRepair(projectDir, projectId, runtimeId)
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
                    val ensure = runLoggedCommand(
                        listOf(python, "-m", "ensurepip", "--upgrade"),
                        projectDir, projectId, runtimeId, "ensurepip", env
                    )
                    if (ensure != 0) ensure else {
                        val packages = File(projectDir, ".python-packages").apply { mkdirs() }
                        val args = buildList {
                            addAll(listOf(python, "-m", "pip", "install", "--disable-pip-version-check",
                                "--no-input", "--target", packages.absolutePath))
                            if (requirements.isFile) addAll(listOf("-r", requirements.absolutePath))
                            else add(projectDir.absolutePath)
                            if (framework.equals("FastAPI", true)) add("uvicorn")
                        }
                        runLoggedCommand(args, projectDir, projectId, runtimeId, "pip install", env)
                    }
                }
            }
            else -> 1
        }
    }

    /** Parchea shebangs y deja esbuild listo para Android tras una instalación correcta. */
    private fun postInstallRepair(projectDir: File, projectId: String, runtimeId: String) {
        if (runtimeId != "node") return
        val nodeFile = EmbeddedRuntime.nodeBinary(this)
        val patched = NpmBinShebangPatcher.patch(
            projectDir,
            nodeFile,
            EmbeddedRuntime.pythonBinary(this)
        ) { line -> RuntimeLogStore.append(this, projectId, line) }
        if (patched == 0) {
            RuntimeLogStore.append(this, projectId,
                "Shebangs de node_modules verificados (ninguno necesitó cambios).")
        }
        EsbuildAndroidRepair.repair(
            projectDir,
            nodeFile,
            EmbeddedRuntime.nodeNpm(this),
            runCommand = { command, extraEnv, label ->
                runLoggedCommand(command, projectDir, projectId, runtimeId, label,
                    if (extraEnv.isEmpty()) {
                        EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, 0)
                    } else {
                        EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, 0) + extraEnv
                    })
            },
            log = { line -> RuntimeLogStore.append(this, projectId, line) }
        )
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
        projectId: String,
        runtimeId: String,
        framework: String,
        entry: String,
        args: List<String>,
        port: Int
    ): List<String> {
        require(entry.isNotBlank()) { "No se encontró un punto de entrada para ejecutar el proyecto." }
        if (runtimeId == "node" && args.size >= 2 && args[0] == "__npm_script__") {
            val scriptName = args[1]
            val resolved = NpmScriptResolver.resolve(
                projectDir,
                scriptName,
                EmbeddedRuntime.nodeBinary(this),
                port
            ) { line -> RuntimeLogStore.append(this, projectId, line) }
            if (resolved != null) {
                RuntimeLogStore.append(this, projectId,
                    "Script \"$scriptName\" resuelto sin shell (compatible con la política W^X de Android): " +
                        resolved.command.joinToString(" "))
                resolved.extraEnv.forEach { (key, value) ->
                    RuntimeLogStore.append(this, projectId, "  entorno del script: $key=$value")
                }
                scriptEnvironment = resolved.extraEnv
                return resolved.command
            }
            return listOf(
                EmbeddedRuntime.nodeBinary(this).absolutePath,
                EmbeddedRuntime.nodeNpm(this).absolutePath,
                "run",
                scriptName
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
        extraEnv: Map<String, String> = EmbeddedRuntime.processEnvironment(this, runtimeId, projectDir, 0)
    ): Int {
        if (stopRequested) return 130
        RuntimeLogStore.append(this, projectId, "$ $label")
        val builder = ProcessBuilder(command).directory(projectDir).redirectErrorStream(true)
        builder.environment().putAll(extraEnv)
        val child = builder.start()
        activeProcess = child
        child.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { RuntimeLogStore.append(this, projectId, it) }
        }
        val exit = child.waitFor()
        activeProcess = null
        RuntimeLogStore.append(this, projectId, "$label terminó con código $exit.")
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
        stopActiveProcess()
        super.onDestroy()
    }
}
