package com.localhostqr

import android.content.Context
import java.io.File

/**
 * Formateo con Prettier usando el Node.js incluido en la app. La primera vez
 * instala el paquete en almacenamiento privado (npm install --ignore-scripts,
 * sin dependencias nativas) y después formatea por stdin/stdout.
 */
object PrettierFormatter {
    private const val VERSION = "3.3.3"

    fun parserFor(fileName: String): String? = when (fileName.substringAfterLast('.', "").lowercase()) {
        "js", "jsx", "mjs", "cjs" -> "babel"
        "ts", "mts", "cts" -> "typescript"
        "tsx" -> "typescript"
        "html", "htm" -> "html"
        "vue" -> "vue"
        "css" -> "css"
        "scss" -> "scss"
        "less" -> "less"
        "json", "jsonc" -> "json"
        "md", "markdown" -> "markdown"
        "yaml", "yml" -> "yaml"
        else -> null
    }

    fun toolsRoot(context: Context): File = File(context.filesDir, "tools/prettier")

    fun isInstalled(context: Context): Boolean =
        File(toolsRoot(context), "node_modules/prettier/bin/prettier.cjs").isFile

    /** Instala el motor Prettier (idempotente). Devuelve true si queda listo. */
    fun ensureInstalled(context: Context, log: (String) -> Unit = {}): Boolean {
        if (isInstalled(context)) return true
        val tools = toolsRoot(context).apply { mkdirs() }
        EmbeddedRuntime.prepare(context, "node")
        val command = listOf(
            EmbeddedRuntime.nodeBinary(context).absolutePath,
            EmbeddedRuntime.nodeNpm(context).absolutePath,
            "install", "prettier@$VERSION", "--no-audit", "--no-fund", "--ignore-scripts"
        )
        log("\$ npm install prettier@$VERSION")
        val env = EmbeddedRuntime.processEnvironment(context, "node", tools, 0)
        val builder = ProcessBuilder(command).directory(tools).redirectErrorStream(true)
        builder.environment().putAll(env)
        val process = builder.start()
        process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { log(it.take(300)) }
        }
        val exit = process.waitFor()
        val ok = exit == 0 && isInstalled(context)
        log(if (ok) "Prettier listo." else "npm install terminó con código $exit")
        return ok
    }

    /**
     * Formatea el contenido indicado. Devuelve el texto formateado o lanza
     * IllegalStateException con el mensaje de error de Prettier.
     */
    fun format(context: Context, fileName: String, source: String, log: (String) -> Unit = {}): String {
        val parser = parserFor(fileName)
            ?: throw IllegalStateException("parser no disponible para $fileName")
        if (!ensureInstalled(context, log)) {
            throw IllegalStateException("No se pudo instalar el motor Prettier.")
        }
        val tools = toolsRoot(context)
        val command = listOf(
            EmbeddedRuntime.nodeBinary(context).absolutePath,
            File(tools, "node_modules/prettier/bin/prettier.cjs").absolutePath,
            "--parser", parser,
            "--stdin-filepath", fileName
        )
        val env = EmbeddedRuntime.processEnvironment(context, "node", tools, 0)
        val builder = ProcessBuilder(command)
            .directory(tools)
            .redirectErrorStream(false)
        builder.environment().putAll(env)
        val process = builder.start()
        try {
            process.outputStream.use { it.write(source.toByteArray(Charsets.UTF_8)) }
        } catch (_: Exception) {
            // El proceso puede cerrar stdin antes; el error aparecerá en stderr.
        }
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val stderr = process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            throw IllegalStateException(stderr.lineSequence().firstOrNull { it.isNotBlank() } ?: "código $exit")
        }
        return stdout
    }
}
