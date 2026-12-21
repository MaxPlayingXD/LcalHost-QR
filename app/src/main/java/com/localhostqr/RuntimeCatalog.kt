package com.localhostqr

import android.content.Context
import java.io.File

enum class RuntimeAvailability {
    READY,
    NOT_INSTALLED,
    PLANNED
}

data class RuntimeDescriptor(
    val id: String,
    val name: String,
    val description: String,
    val availability: RuntimeAvailability,
    val executablePath: String? = null
)

/**
 * Runtime inventory owned by the Android app.
 *
 * Future runtime installers must place binaries inside app-private storage
 * (filesDir/runtimes/...) and validate ABI/permissions before changing status.
 */
object RuntimeCatalog {
    fun scan(context: Context): List<RuntimeDescriptor> {
        val root = File(context.filesDir, "runtimes")
        val node = File(root, "node/bin/node")
        val python = File(root, "python/bin/python3")

        return listOf(
            RuntimeDescriptor(
                id = "static",
                name = "Static Web Server",
                description = "Servidor HTTP integrado para HTML, CSS, JavaScript y archivos.",
                availability = RuntimeAvailability.READY
            ),
            RuntimeDescriptor(
                id = "node",
                name = "Node.js",
                description = "Motor ARM64 administrado por LocalHost QR para APIs y servidores JavaScript.",
                availability = if (node.isFile && node.canExecute()) RuntimeAvailability.READY
                    else RuntimeAvailability.NOT_INSTALLED,
                executablePath = node.absolutePath
            ),
            RuntimeDescriptor(
                id = "python",
                name = "Python",
                description = "Motor CPython para scripts, Flask y FastAPI.",
                availability = if (python.isFile && python.canExecute()) RuntimeAvailability.READY
                    else RuntimeAvailability.NOT_INSTALLED,
                executablePath = python.absolutePath
            ),
            RuntimeDescriptor(
                id = "typescript",
                name = "TypeScript",
                description = "Toolchain que se habilitará sobre Node.js mediante paquetes locales.",
                availability = RuntimeAvailability.PLANNED
            )
        )
    }
}

data class ProcessSnapshot(
    val projectId: String,
    val runtimeId: String,
    val status: String,
    val port: Int,
    val pid: Int,
    val startedAt: Long,
    val updatedAt: Long,
    val lastError: String
)

/**
 * Lightweight lifecycle registry for processes managed by the app.
 * This alpha tracks the existing embedded HTTP service; it is not yet a
 * general-purpose native process supervisor for Node.js/Python.
 */
object ProcessStateStore {
    private const val PREFS = "localhostqr_runtime"
    private const val KEY_PROJECT = "process_project_id"
    private const val KEY_RUNTIME = "process_runtime_id"
    private const val KEY_STATUS = "process_status"
    private const val KEY_PORT = "process_port"
    private const val KEY_PID = "process_pid"
    private const val KEY_STARTED = "process_started_at"
    private const val KEY_UPDATED = "process_updated_at"
    private const val KEY_ERROR = "process_last_error"

    fun markStarting(context: Context, projectId: String, port: Int) {
        write(context, projectId, "static", "STARTING", port, 0, 0L, "")
    }

    fun markRunning(context: Context, projectId: String, port: Int, pid: Int) {
        val now = System.currentTimeMillis()
        write(context, projectId, "static", "RUNNING", port, pid, now, "")
    }

    fun markStopped(context: Context, projectId: String) {
        val current = snapshot(context)
        write(
            context,
            projectId.ifBlank { current.projectId },
            current.runtimeId.ifBlank { "static" },
            "STOPPED",
            current.port,
            0,
            current.startedAt,
            ""
        )
    }

    fun markFailed(context: Context, projectId: String, port: Int, message: String) {
        write(context, projectId, "static", "FAILED", port, 0, 0L, message.take(500))
    }

    fun snapshot(context: Context): ProcessSnapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return ProcessSnapshot(
            projectId = prefs.getString(KEY_PROJECT, "") ?: "",
            runtimeId = prefs.getString(KEY_RUNTIME, "static") ?: "static",
            status = prefs.getString(KEY_STATUS, "STOPPED") ?: "STOPPED",
            port = prefs.getInt(KEY_PORT, 0),
            pid = prefs.getInt(KEY_PID, 0),
            startedAt = prefs.getLong(KEY_STARTED, 0L),
            updatedAt = prefs.getLong(KEY_UPDATED, 0L),
            lastError = prefs.getString(KEY_ERROR, "") ?: ""
        )
    }

    private fun write(
        context: Context,
        projectId: String,
        runtimeId: String,
        status: String,
        port: Int,
        pid: Int,
        startedAt: Long,
        error: String
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROJECT, projectId)
            .putString(KEY_RUNTIME, runtimeId)
            .putString(KEY_STATUS, status)
            .putInt(KEY_PORT, port)
            .putInt(KEY_PID, pid)
            .putLong(KEY_STARTED, startedAt)
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .putString(KEY_ERROR, error)
            .apply()
    }
}
