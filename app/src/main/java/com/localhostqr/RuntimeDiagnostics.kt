package com.localhostqr

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

data class RuntimeCheckResult(val ok: Boolean, val report: String)

object RuntimeDiagnostics {
    fun run(context: Context, projectId: String, callback: (RuntimeCheckResult) -> Unit) {
        val app = context.applicationContext
        Thread({
            val lines = mutableListOf<String>()
            var success = true
            val workspace = File(File(app.filesDir, "workspaces"),
                projectId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "default" })
                .apply { mkdirs() }

            fun check(label: String, command: List<String>, runtimeId: String) {
                try {
                    val process = ProcessBuilder(command)
                        .directory(workspace)
                        .redirectErrorStream(true)
                        .apply {
                            environment().putAll(
                                EmbeddedRuntime.processEnvironment(app, runtimeId, workspace, 0)
                            )
                        }
                        .start()
                    val finished = process.waitFor(20, TimeUnit.SECONDS)
                    if (!finished) {
                        process.destroyForcibly()
                        success = false
                        lines += "FALLO · $label: tiempo de espera agotado."
                    } else {
                        val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
                        if (process.exitValue() == 0) {
                            lines += "OK · $label: ${output.ifBlank { "sin salida" }}"
                        } else {
                            success = false
                            lines += "FALLO · $label (código ${process.exitValue()}): $output"
                        }
                    }
                } catch (error: Exception) {
                    success = false
                    lines += "FALLO · $label: ${error.message ?: error.javaClass.simpleName}"
                }
            }

            try {
                EmbeddedRuntime.prepare(app, "node")
                val node = EmbeddedRuntime.nodeBinary(app).absolutePath
                val npm = EmbeddedRuntime.nodeNpm(app).absolutePath
                check("Node.js", listOf(node, "--version"), "node")
                check("Node platform / architecture", listOf(node, "-p", "process.platform + '/' + process.arch"), "node")
                check("npm", listOf(node, npm, "--version"), "node")
            } catch (error: Exception) {
                success = false
                lines += "FALLO · Preparación Node/npm: ${error.message}"
            }

            try {
                EmbeddedRuntime.prepare(app, "python")
                val python = EmbeddedRuntime.pythonBinary(app).absolutePath
                check("Python", listOf(python, "--version"), "python")
                check("pip", listOf(python, "-m", "pip", "--version"), "python")
            } catch (error: Exception) {
                success = false
                lines += "FALLO · Preparación Python/pip: ${error.message}"
            }

            val report = lines.joinToString("\n")
            RuntimeLogStore.append(app, projectId, "=== AUTOPRUEBA DE MOTORES ===")
            lines.forEach { RuntimeLogStore.append(app, projectId, it) }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                callback(RuntimeCheckResult(success, report))
            }
        }, "localhostqr-runtime-diagnostics").start()
    }
}
