package com.localhostqr

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lógica compartida para lanzar y detener proyectos (estático o runtime) desde
 * cualquier punto de la app: MainActivity, panel de puertos, autoarranque y
 * widget. Varios proyectos pueden correr a la vez en puertos distintos.
 */
object ProjectLauncher {
    const val AUTOSTART_PREFS = "localhostqr_autostart"
    const val AUTOSTART_KEY = "launch_info"

    data class ProjectConfig(
        val id: String,
        val name: String,
        val folder: String,
        val port: Int,
        val hostname: String,
        val mdns: Boolean,
        val websocket: Boolean,
        val wsPath: String,
        val eruda: Boolean,
        val autostart: Boolean
    )

    fun loadAll(context: Context): List<ProjectConfig> = try {
        val prefs = context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("projects_v2", null) ?: return emptyList()
        val array = JSONArray(raw)
        val list = mutableListOf<ProjectConfig>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            list.add(ProjectConfig(
                id = item.optString("id"),
                name = item.optString("name", "Proyecto " + (i + 1)),
                folder = item.optString("folder", ""),
                port = item.optInt("port", 8080).coerceIn(1024, 65535),
                hostname = item.optString("hostname", ""),
                mdns = item.optBoolean("mdns", false),
                websocket = item.optBoolean("websocket", false),
                wsPath = item.optString("wsPath", "/ws"),
                eruda = item.optBoolean("eruda", false),
                autostart = item.optBoolean("autostart", false)
            ))
        }
        list
    } catch (_: Exception) {
        emptyList()
    }

    fun byId(context: Context, projectId: String): ProjectConfig? =
        loadAll(context).firstOrNull { it.id == projectId }

    /** Actualiza campos de un proyecto manteniendo el resto del JSON intacto. */
    fun updateProject(context: Context, projectId: String, transform: (JSONObject) -> Unit): Boolean {
        val prefs = context.getSharedPreferences(MainActivity.PREFERENCES_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("projects_v2", null) ?: return false
        return try {
            val array = JSONArray(raw)
            var changed = false
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optString("id") == projectId) {
                    transform(item)
                    changed = true
                }
            }
            if (changed) prefs.edit().putString("projects_v2", array.toString()).apply()
            changed
        } catch (_: Exception) {
            false
        }
    }

    /** Workspace real del proyecto (idéntica regla que ProjectRuntimeActivity). */
    fun workspaceDirectory(context: Context, projectId: String): File {
        val safeId = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "project" }
        return File(File(context.filesDir, "workspaces"), safeId)
    }

    /**
     * Prepara el directorio de ejecución: importa desde SAF si hay carpeta
     * seleccionada, o reutiliza el workspace creado por plantilla/Git/ZIP.
     * Llamar SIEMPRE en un hilo de fondo.
     */
    fun prepareRuntimeDirectory(context: Context, config: ProjectConfig): File {
        if (config.folder.isNotBlank()) {
            val uri = Uri.parse(config.folder)
            return ProjectWorkspace.syncFromTree(context, config.id, uri).directory
        }
        val workspace = workspaceDirectory(context, config.id)
        require(workspace.isDirectory && workspace.listFiles()?.isNotEmpty() == true) {
            "El proyecto no tiene archivos todavía: importa una carpeta, una plantilla o un ZIP."
        }
        return workspace
    }

    /** Análisis sobre un directorio local (para proyectos sin carpeta SAF). */
    fun detectFromDirectory(directory: File): ProjectAnalysis {
        val names = directory.walkTopDown()
            .take(2500)
            .filter { it.isFile }
            .map { it.relativeTo(directory).invariantSeparatorsPath.lowercase() }
            .toMutableSet()
        directory.walkTopDown().maxDepth(6)
            .filter { it.isDirectory && it != directory }
            .forEach { names.add(it.relativeTo(directory).invariantSeparatorsPath.lowercase()) }
        return analyzeByNames(names, directory) { path -> File(directory, path).isFile }
    }

    /**
     * Análisis puro por nombres de ruta; compartido por la versión SAF y la
     * local para que ambos detectores coincidan.
     */
    fun analyzeByNames(
        names: Set<String>,
        directory: File,
        fileExists: (String) -> Boolean
    ): ProjectAnalysis {
        val nodeModulesPresent = directory.resolve("node_modules").isDirectory
        if (names.contains("package.json") && fileExists("package.json")) {
            val manifest = runCatching { JSONObject(directory.resolve("package.json").readText()) }.getOrNull()
            if (manifest != null) {
                val dependencies = JSONObject()
                for (key in listOf("dependencies", "devDependencies", "peerDependencies")) {
                    val source = manifest.optJSONObject(key) ?: continue
                    val keys = source.keys()
                    while (keys.hasNext()) {
                        val depKey = keys.next()
                        dependencies.put(depKey, source.opt(depKey))
                    }
                }
                val has = { dep: String -> dependencies.has(dep) }
                val next = has("next") || names.any { it.startsWith("next.config.") }
                val vite = has("vite") || names.any { it.startsWith("vite.config.") }
                val react = has("react") || has("react-dom")
                val vue = has("vue")
                val svelte = has("svelte")
                if (next) return ProjectAnalysis("node", "Next.js", "node_modules/next/dist/bin/next",
                    listOf("dev", "--hostname", "0.0.0.0", "--port", "{PORT}"),
                    "Aplicación Next.js detectada.", requiresNpm = !nodeModulesPresent)
                if (vite && react) return ProjectAnalysis("node", "React + Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Frontend React/Vite detectado.", requiresNpm = !nodeModulesPresent)
                if (vite && vue) return ProjectAnalysis("node", "Vue + Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Frontend Vue/Vite detectado.", requiresNpm = !nodeModulesPresent)
                if (vite && svelte) return ProjectAnalysis("node", "Svelte + Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Frontend Svelte/Vite detectado.", requiresNpm = !nodeModulesPresent)
                if (vite) return ProjectAnalysis("node", "Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Proyecto Vite detectado.", requiresNpm = !nodeModulesPresent)
                val scripts = manifest.optJSONObject("scripts")
                val script = when {
                    scripts?.has("dev") == true -> "dev"
                    scripts?.has("start") == true -> "start"
                    else -> null
                }
                if (script != null) return ProjectAnalysis("node", "Node.js · npm run $script", "package.json",
                    listOf("__npm_script__", script),
                    "Se ejecutará el script '$script' declarado en package.json.")
                val main = manifest.optString("main").takeIf { it.isNotBlank() }
                    ?: listOf("server.js", "index.js", "app.js", "main.js").firstOrNull { names.contains(it) }
                if (main != null) return ProjectAnalysis("node",
                    if (has("express")) "Node.js + Express" else "Node.js", main,
                    summary = "Aplicación Node.js detectada.", requiresNpm = !nodeModulesPresent)
                return ProjectAnalysis("node", if (react) "React" else "Node.js", "",
                    summary = "package.json sin punto de entrada automático.",
                    supported = false, warning = "Configura un punto de entrada JavaScript.",
                    requiresNpm = !nodeModulesPresent)
            }
        }
        val pythonFiles = names.filter { it.endsWith(".py") }
        val hasDjangoManager = names.contains("manage.py")
        val requirements = if (names.contains("requirements.txt") && fileExists("requirements.txt"))
            runCatching { directory.resolve("requirements.txt").readText().lowercase() }.getOrDefault("") else ""
        if (pythonFiles.isNotEmpty() || requirements.contains("flask") || requirements.contains("fastapi") || hasDjangoManager) {
            val entry = listOf("app.py", "main.py", "server.py", "run.py").firstOrNull { names.contains(it) }
                ?: pythonFiles.firstOrNull() ?: ""
            return when {
                hasDjangoManager -> ProjectAnalysis("python", "Django", "manage.py",
                    listOf("runserver", "0.0.0.0:{PORT}"), "Proyecto Django detectado.")
                requirements.contains("fastapi") -> ProjectAnalysis("python", "FastAPI", entry,
                    summary = "FastAPI detectado.", supported = false,
                    warning = "FastAPI necesita pydantic-core (nativo): usa Flask o dependencias puras.")
                requirements.contains("flask") -> ProjectAnalysis("python", "Flask", entry,
                    summary = "Aplicación Flask detectada.")
                else -> ProjectAnalysis("python", "Python", entry,
                    summary = "Proyecto Python detectado.",
                    supported = entry.isNotBlank(),
                    warning = if (entry.isBlank()) "No se encontró un archivo .py de entrada." else "")
            }
        }
        if (names.contains("index.html") || names.contains("index.htm")) {
            return ProjectAnalysis("static", "HTML / CSS / JavaScript",
                if (names.contains("index.html")) "index.html" else "index.htm",
                summary = "Sitio estático detectado.")
        }
        return ProjectAnalysis("static", "Desconocido", "",
            summary = "No se pudo identificar el framework.",
            supported = false, warning = "Agrega un index.html o un package.json con scripts.")
    }

    /** Inicia el servidor estático de este proyecto (los demás siguen). */
    fun launchStatic(context: Context, config: ProjectConfig) {
        if (config.folder.isBlank()) return
        ProjectRuntimeService.stopProject(context, config.id)
        val intent = Intent(context, WebServerService::class.java).apply {
            action = WebServerService.ACTION_START
            putExtra(WebServerService.EXTRA_TREE_URI, config.folder)
            putExtra(WebServerService.EXTRA_PORT, config.port)
            putExtra(WebServerService.EXTRA_HOSTNAME, if (config.mdns) config.hostname else "")
            putExtra(WebServerService.EXTRA_WS_ENABLED, config.websocket)
            putExtra(WebServerService.EXTRA_WS_PATH, config.wsPath)
            putExtra(WebServerService.EXTRA_PROJECT_ID, config.id)
            putExtra(WebServerService.EXTRA_ERUDA, config.eruda)
        }
        ContextCompat.startForegroundService(context, intent)
        recordLaunch(context, config, mode = "static", analysis = null)
    }

    /** Inicia el runtime (Node/Python) de este proyecto; debe llamarse con el workspace ya preparado. */
    fun launchRuntimePrepared(context: Context, config: ProjectConfig, action: String, analysis: ProjectAnalysis, directory: File) {
        WebServerService.stopProject(context, config.id)
        val service = Intent(context, ProjectRuntimeService::class.java).apply {
            this.action = action
            putExtra(ProjectRuntimeService.EXTRA_PROJECT_ID, config.id)
            putExtra(ProjectRuntimeService.EXTRA_RUNTIME_ID, analysis.runtimeId)
            putExtra(ProjectRuntimeService.EXTRA_PROJECT_DIR, directory.absolutePath)
            putExtra(ProjectRuntimeService.EXTRA_FRAMEWORK, analysis.framework)
            putExtra(ProjectRuntimeService.EXTRA_ENTRY, analysis.entryPoint)
            putStringArrayListExtra(ProjectRuntimeService.EXTRA_ARGS, ArrayList(analysis.launchArguments))
            putExtra(ProjectRuntimeService.EXTRA_PORT, config.port)
        }
        ContextCompat.startForegroundService(context, service)
        recordLaunch(context, config, mode = "runtime", analysis = analysis)
    }

    /** Detiene todos los procesos de un proyecto sin tocar los demás. */
    fun stopProject(context: Context, projectId: String) {
        ProjectRuntimeService.stopProject(context, projectId)
        WebServerService.stopProject(context, projectId)
    }

    fun stopEverything(context: Context) {
        context.startService(Intent(context, ProjectRuntimeService::class.java).setAction(ProjectRuntimeService.ACTION_STOP))
        context.startService(Intent(context, WebServerService::class.java).setAction(WebServerService.ACTION_STOP))
        context.startService(Intent(context, TunnelService::class.java).setAction(TunnelService.ACTION_STOP))
    }

    /** Guarda cómo se lanzó cada proyecto para el autoarranque y el widget. */
    fun recordLaunch(context: Context, config: ProjectConfig, mode: String, analysis: ProjectAnalysis?) {
        try {
            val prefs = context.getSharedPreferences(AUTOSTART_PREFS, Context.MODE_PRIVATE)
            val raw = prefs.getString(AUTOSTART_KEY, "{}") ?: "{}"
            val root = JSONObject(raw)
            val info = JSONObject()
                .put("mode", mode)
                .put("port", config.port)
                .put("treeUri", config.folder)
                .put("hostname", config.hostname)
                .put("mdns", config.mdns)
                .put("websocket", config.websocket)
                .put("wsPath", config.wsPath)
                .put("eruda", config.eruda)
            if (mode == "runtime" && analysis != null) {
                info.put("runtimeId", analysis.runtimeId)
                    .put("framework", analysis.framework)
                    .put("entry", analysis.entryPoint)
                    .put("args", JSONArray(analysis.launchArguments))
                    .put("dir", workspaceDirectory(context, config.id).absolutePath)
            }
            root.put(config.id, info)
            prefs.edit().putString(AUTOSTART_KEY, root.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun launchInfo(context: Context): Map<String, JSONObject> = try {
        val raw = context.getSharedPreferences(AUTOSTART_PREFS, Context.MODE_PRIVATE)
            .getString(AUTOSTART_KEY, "{}") ?: "{}"
        val root = JSONObject(raw)
        val result = mutableMapOf<String, JSONObject>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val item = root.optJSONObject(id)
            if (item != null) result[id] = item
        }
        result
    } catch (_: Exception) {
        emptyMap()
    }

    /** Autoarranque tras reiniciar el teléfono (llamado por BootReceiver). */
    fun autoStartOnBoot(context: Context): List<String> {
        val started = mutableListOf<String>()
        for (config in loadAll(context)) {
            if (!config.autostart) continue
            val info = launchInfo(context)[config.id] ?: continue
            try {
                when (info.optString("mode", "static")) {
                    "static" -> launchStatic(context, config)
                    "runtime" -> {
                        val dir = File(info.optString("dir", ""))
                        if (dir.isDirectory) {
                            val argsArray = info.optJSONArray("args")
                            val args = (0 until (argsArray?.length() ?: 0))
                                .mapNotNull { argsArray?.optString(it)?.takeIf(String::isNotBlank) }
                            val analysis = ProjectAnalysis(
                                runtimeId = info.optString("runtimeId", "node"),
                                framework = info.optString("framework", "Node.js"),
                                entryPoint = info.optString("entry", ""),
                                launchArguments = args,
                                summary = "Autoarranque"
                            )
                            if (analysis.entryPoint.isNotBlank()) {
                                launchRuntimePrepared(context, config, ProjectRuntimeService.ACTION_START, analysis, dir)
                            } else continue
                        } else continue
                    }
                }
                started.add(config.id)
            } catch (_: Exception) {
                // Un proyecto que falla al arrancar no debe impedir los demás.
            }
        }
        return started
    }

    /** Carpeta SAF seleccionada (nombre visible) o null. */
    fun folderDisplayName(context: Context, config: ProjectConfig): String? =
        if (config.folder.isBlank()) null
        else DocumentFile.fromTreeUri(context, Uri.parse(config.folder))?.name
}
