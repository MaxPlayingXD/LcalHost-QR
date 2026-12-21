package com.localhostqr

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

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

object ProcessStateStore {
    private fun atomicFile(context: Context): AtomicFile {
        val directory = File(context.filesDir, "runtime")
        if (!directory.exists()) directory.mkdirs()
        return AtomicFile(File(directory, "process-state.json"))
    }

    fun markStarting(context: Context, projectId: String, port: Int) =
        write(context, projectId, "static", "STARTING", port, 0, 0L, "")

    fun markStarting(context: Context, projectId: String, runtimeId: String, port: Int) =
        write(context, projectId, runtimeId, "STARTING", port, 0, 0L, "")

    fun markInstalling(context: Context, projectId: String, runtimeId: String, port: Int) =
        write(context, projectId, runtimeId, "INSTALLING", port, 0, 0L, "")

    fun markRunning(context: Context, projectId: String, port: Int, pid: Int) =
        write(context, projectId, "static", "RUNNING", port, pid, System.currentTimeMillis(), "")

    fun markRunning(context: Context, projectId: String, runtimeId: String, port: Int, pid: Int) =
        write(context, projectId, runtimeId, "RUNNING", port, pid, System.currentTimeMillis(), "")

    fun markStopped(context: Context, projectId: String) {
        val current = snapshot(context)
        write(context, projectId.ifBlank { current.projectId }, current.runtimeId.ifBlank { "static" },
            "STOPPED", current.port, 0, current.startedAt, "")
    }

    fun markStopped(context: Context, projectId: String, runtimeId: String, port: Int, message: String = "") {
        val current = snapshot(context)
        write(context, projectId, runtimeId, "STOPPED", port, 0, current.startedAt, message)
    }

    fun markFailed(context: Context, projectId: String, port: Int, message: String) =
        write(context, projectId, "static", "FAILED", port, 0, 0L, message.take(1000))

    fun markFailed(context: Context, projectId: String, runtimeId: String, port: Int, message: String) =
        write(context, projectId, runtimeId, "FAILED", port, 0, 0L, message.take(1000))

    fun snapshot(context: Context): ProcessSnapshot {
        val json = runCatching {
            atomicFile(context).openRead().bufferedReader().use { JSONObject(it.readText()) }
        }.getOrNull() ?: JSONObject()
        return ProcessSnapshot(
            projectId = json.optString("projectId", ""),
            runtimeId = json.optString("runtimeId", "static"),
            status = json.optString("status", "STOPPED"),
            port = json.optInt("port", 0),
            pid = json.optInt("pid", 0),
            startedAt = json.optLong("startedAt", 0L),
            updatedAt = json.optLong("updatedAt", 0L),
            lastError = json.optString("lastError", "")
        )
    }

    fun isProcessAlive(context: Context): Boolean {
        val state = snapshot(context)
        if (state.pid <= 0) return false
        val commandLine = File("/proc/${state.pid}/cmdline")
        if (!commandLine.exists()) return false
        val name = runCatching { commandLine.readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
        return name.isNotBlank()
    }

    private fun write(
        context: Context, projectId: String, runtimeId: String, status: String,
        port: Int, pid: Int, startedAt: Long, error: String
    ) {
        val json = JSONObject().apply {
            put("projectId", projectId)
            put("runtimeId", runtimeId)
            put("status", status)
            put("port", port)
            put("pid", pid)
            put("startedAt", startedAt)
            put("updatedAt", System.currentTimeMillis())
            put("lastError", error)
        }
        val file = atomicFile(context)
        var stream: FileOutputStream? = null
        try {
            stream = file.startWrite()
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (_: Exception) {
            if (stream != null) file.failWrite(stream)
        }
    }
}
