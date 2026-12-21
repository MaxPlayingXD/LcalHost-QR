package com.localhostqr

import android.content.Context
import java.io.File

object RuntimeLogStore {
    private const val MAX_BYTES = 512 * 1024

    private fun file(context: Context, projectId: String): File {
        val dir = File(context.filesDir, "runtime-logs").apply { mkdirs() }
        val safe = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)
        return File(dir, "$safe.log")
    }

    @Synchronized
    fun append(context: Context, projectId: String, line: String) {
        val target = file(context, projectId)
        target.appendText(line.take(8_000) + "\n", Charsets.UTF_8)
        if (target.length() > MAX_BYTES) {
            val tail = target.readLines(Charsets.UTF_8).takeLast(1200)
            target.writeText(tail.joinToString("\n") + "\n", Charsets.UTF_8)
        }
    }

    @Synchronized
    fun read(context: Context, projectId: String, maxLines: Int = 120): String {
        val target = file(context, projectId)
        if (!target.isFile) return "Todavía no hay registros."
        return runCatching {
            target.readLines(Charsets.UTF_8).takeLast(maxLines).joinToString("\n")
        }.getOrDefault("No se pudieron leer los registros.")
    }

    @Synchronized
    fun clear(context: Context, projectId: String) {
        file(context, projectId).writeText("", Charsets.UTF_8)
    }
}
