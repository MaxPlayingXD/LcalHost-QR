package com.localhostqr

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject

data class ProjectAnalysis(
    val runtimeId: String,
    val framework: String,
    val entryPoint: String,
    val launchArguments: List<String> = emptyList(),
    val summary: String,
    val supported: Boolean = true,
    val warning: String = "",
    val requiresNpm: Boolean = false
)

object ProjectDetector {
    private const val MAX_FILES = 2500
    private const val MAX_DEPTH = 6
    private const val MAX_MANIFEST_BYTES = 512 * 1024
    private val ignoredDirectories = setOf(
        "node_modules", ".git", ".next", "dist", "build", ".venv",
        "venv", "__pycache__", ".gradle", ".idea"
    )

    fun detect(context: Context, treeUri: Uri): ProjectAnalysis {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return unknown("No se pudo abrir la carpeta del proyecto.")
        val files = linkedMapOf<String, DocumentFile>()
        scan(root, "", 0, files)
        val names = files.keys.map { it.lowercase() }.toSet()

        val packageFile = files.entries.firstOrNull { it.key == "package.json" }?.value
        if (packageFile != null) {
            val packageJson = readText(context, packageFile, MAX_MANIFEST_BYTES)
                ?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (packageJson != null) {
                val dependencies = JSONObject().apply {
                    listOf("dependencies", "devDependencies", "peerDependencies").forEach { key ->
                        val source = packageJson.optJSONObject(key) ?: return@forEach
                        source.keys().forEach { name -> put(name, source.opt(name)) }
                    }
                }
                val next = dependencies.has("next") || names.any { it.startsWith("next.config.") }
                val vite = dependencies.has("vite") || names.any { it.startsWith("vite.config.") }
                val react = dependencies.has("react") || dependencies.has("react-dom")
                val vue = dependencies.has("vue")
                val svelte = dependencies.has("svelte")
                val nodeModulesPresent = root.findFile("node_modules")?.isDirectory == true

                if (next) return ProjectAnalysis(
                    "node", "Next.js", "node_modules/next/dist/bin/next",
                    listOf("dev", "--hostname", "0.0.0.0", "--port", "{PORT}"),
                    "Aplicación Next.js detectada. Se ejecutará en modo desarrollo con servidor Node.js.",
                    requiresNpm = !nodeModulesPresent
                )
                if (vite && react) return ProjectAnalysis(
                    "node", "React + Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Frontend React/Vite detectado. Se utilizará el servidor de desarrollo de Vite.",
                    requiresNpm = !nodeModulesPresent
                )
                if (vite && vue) return ProjectAnalysis(
                    "node", "Vue + Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Frontend Vue/Vite detectado.",
                    requiresNpm = !nodeModulesPresent
                )
                if (vite && svelte) return ProjectAnalysis(
                    "node", "Svelte + Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Frontend Svelte/Vite detectado.",
                    requiresNpm = !nodeModulesPresent
                )
                if (vite) return ProjectAnalysis(
                    "node", "Vite", "node_modules/vite/bin/vite.js",
                    listOf("--host", "0.0.0.0", "--port", "{PORT}"),
                    "Proyecto Vite detectado.",
                    requiresNpm = !nodeModulesPresent
                )

                val scripts = packageJson.optJSONObject("scripts")
                val packageScript = when {
                    scripts?.has("dev") == true -> "dev"
                    scripts?.has("start") == true -> "start"
                    else -> null
                }
                if (packageScript != null) return ProjectAnalysis(
                    "node", "Node.js · npm run $packageScript", "package.json",
                    listOf("__npm_script__", packageScript),
                    "Se ejecutará el script '$packageScript' declarado en package.json."
                )

                val main = packageJson.optString("main").takeIf { it.isNotBlank() }
                    ?: listOf("server.js", "index.js", "app.js", "main.js")
                        .firstOrNull { candidate -> names.contains(candidate) }
                if (main != null) return ProjectAnalysis(
                    "node",
                    if (dependencies.has("express")) "Node.js + Express" else "Node.js",
                    main,
                    summary = "Aplicación Node.js detectada. Se ejecutará el punto de entrada del proyecto.",
                    requiresNpm = !nodeModulesPresent
                )

                return ProjectAnalysis(
                    "node", if (react) "React" else "Node.js", "",
                    summary = "Se encontró package.json, pero no se pudo determinar un punto de entrada automático.",
                    supported = false,
                    warning = "Configura un punto de entrada JavaScript en el proyecto.",
                    requiresNpm = !nodeModulesPresent
                )
            }
        }

        val pythonFiles = files.keys.filter { it.lowercase().endsWith(".py") }
        val hasDjangoManager = names.contains("manage.py")
        val requirements = files.entries.firstOrNull {
            it.key.equals("requirements.txt", true) || it.key.equals("pyproject.toml", true)
        }?.value?.let { readText(context, it, MAX_MANIFEST_BYTES) }.orEmpty().lowercase()

        if (pythonFiles.isNotEmpty() || requirements.contains("flask") || requirements.contains("fastapi") ||
            requirements.contains("django") || hasDjangoManager) {
            val entry = listOf("app.py", "main.py", "server.py", "run.py")
                .firstOrNull { candidate -> names.contains(candidate) }
                ?: pythonFiles.firstOrNull()
                ?: ""
            return when {
                requirements.contains("django") || hasDjangoManager -> ProjectAnalysis(
                    "python", "Django", "manage.py",
                    listOf("runserver", "0.0.0.0:{PORT}"),
                    "Proyecto Django detectado. Se iniciará el servidor de desarrollo accesible por la red."
                )
                requirements.contains("fastapi") -> ProjectAnalysis(
                    "python", "FastAPI", entry,
                    summary = "FastAPI detectado. Se iniciará mediante Uvicorn usando la aplicación app o application del módulo.",
                    supported = entry.isNotBlank(),
                    warning = if (entry.isBlank()) "No se encontró un módulo Python de entrada." else "Uvicorn debe estar declarado en requirements.txt o pyproject.toml."
                )
                requirements.contains("flask") -> ProjectAnalysis(
                    "python", "Flask", entry,
                    summary = "Aplicación Flask detectada. Se iniciará con el servidor WSGI de desarrollo de Flask."
                )
                else -> ProjectAnalysis(
                    "python", "Python", entry,
                    summary = "Proyecto Python detectado. Se ejecutará como script; para hosting HTTP debe exponer una aplicación Flask.",
                    supported = entry.isNotBlank(),
                    warning = if (entry.isBlank()) "No se encontró un archivo .py de entrada." else ""
                )
            }
        }

        if (names.contains("index.html") || names.contains("index.htm")) {
            val entry = if (names.contains("index.html")) "index.html" else "index.htm"
            return ProjectAnalysis(
                "static", "HTML / CSS / JavaScript", entry,
                summary = "Sitio estático detectado. Se alojará con el servidor HTTP integrado."
            )
        }
        return unknown("No se pudo identificar el framework. Se admite hosting estático si agregas un index.html.")
    }

    private fun scan(directory: DocumentFile, prefix: String, depth: Int, output: MutableMap<String, DocumentFile>) {
        if (depth > MAX_DEPTH || output.size >= MAX_FILES) return
        val children = runCatching { directory.listFiles() }.getOrDefault(emptyArray())
        for (child in children) {
            if (output.size >= MAX_FILES) return
            val name = child.name ?: continue
            if (name == "." || name == "..") continue
            if (child.isDirectory) {
                if (name.lowercase() in ignoredDirectories) continue
                scan(child, if (prefix.isEmpty()) name else "$prefix/$name", depth + 1, output)
            } else if (child.isFile) {
                output[if (prefix.isEmpty()) name else "$prefix/$name"] = child
            }
        }
    }

    private fun readText(context: Context, file: DocumentFile, maxBytes: Int): String? {
        if (file.length() > maxBytes) return null
        return runCatching {
            context.contentResolver.openInputStream(file.uri)?.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(chunk)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) return null
                    buffer.write(chunk, 0, count)
                }
                buffer.toString(Charsets.UTF_8.name())
            }
        }.getOrNull()
    }

    private fun unknown(message: String) = ProjectAnalysis(
        "static", "Desconocido", "", summary = message,
        supported = false, warning = message
    )
}
