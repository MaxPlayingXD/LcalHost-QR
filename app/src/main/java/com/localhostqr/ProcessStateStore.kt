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

/**
 * Estado de procesos POR PROYECTO (varios proyectos pueden estar activos a la
 * vez). El archivo JSON guarda un mapa id -> snapshot; los métodos de un solo
 * proyecto quedan como compatibilidad con el comportamiento anterior.
 */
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

    fun markStopped(context: Context, projectId: String) =
        markStopped(context, projectId, "", 0, "")

    fun markStopped(context: Context, projectId: String, runtimeId: String, port: Int, message: String = "") {
        val current = snapshotOf(context, projectId)
        write(context, projectId,
            runtimeId.ifBlank { current.runtimeId.ifBlank { "static" } },
            "STOPPED", if (port > 0) port else current.port, 0, current.startedAt, message)
    }

    fun markFailed(context: Context, projectId: String, port: Int, message: String) =
        markFailed(context, projectId, "static", port, message)

    fun markFailed(context: Context, projectId: String, runtimeId: String, port: Int, message: String) =
        write(context, projectId, runtimeId, "FAILED", port, 0, 0L, message.take(1000))

    fun removeProject(context: Context, projectId: String) {
        val all = snapshotAll(context).toMutableMap()
        all.remove(projectId) ?: return
        persist(context, all)
    }

    /** Snapshot de un proyecto concreto; vacío si nunca se ejecutó. */
    fun snapshotOf(context: Context, projectId: String): ProcessSnapshot =
        snapshotAll(context)[projectId] ?: emptySnapshot("")

    private fun emptySnapshot(projectId: String) = ProcessSnapshot(
        projectId = projectId, runtimeId = "static", status = "STOPPED",
        port = 0, pid = 0, startedAt = 0, updatedAt = 0, lastError = ""
    )

    /** Mapa completo id -> snapshot. */
    fun snapshotAll(context: Context): Map<String, ProcessSnapshot> {
        val json = runCatching {
            atomicFile(context).openRead().bufferedReader().use { JSONObject(it.readText()) }
        }.getOrNull() ?: JSONObject()
        val result = mutableMapOf<String, ProcessSnapshot>()
        val projects = json.optJSONObject("projects") ?: JSONObject()
        val keys = projects.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val item = projects.optJSONObject(id) ?: continue
            result[id] = ProcessSnapshot(
                projectId = id,
                runtimeId = item.optString("runtimeId", "static"),
                status = item.optString("status", "STOPPED"),
                port = item.optInt("port", 0),
                pid = item.optInt("pid", 0),
                startedAt = item.optLong("startedAt", 0L),
                updatedAt = item.optLong("updatedAt", 0L),
                lastError = item.optString("lastError", "")
            )
        }
        // Compatibilidad con instalaciones de la v2.0/2.1/2.2 (archivo plano)
        if (result.isEmpty() && json.has("projectId")) {
            val id = json.optString("projectId", "")
            if (id.isNotBlank()) result[id] = ProcessSnapshot(
                projectId = id,
                runtimeId = json.optString("runtimeId", "static"),
                status = json.optString("status", "STOPPED"),
                port = json.optInt("port", 0),
                pid = json.optInt("pid", 0),
                startedAt = json.optLong("startedAt", 0L),
                updatedAt = json.optLong("updatedAt", 0L),
                lastError = json.optString("lastError", "")
            )
        }
        return result
    }

    /**
     * Compatibilidad: snapshot "actual" (el proyecto que se lanzó más recientemente).
     */
    fun snapshot(context: Context): ProcessSnapshot {
        val all = snapshotAll(context)
        return all.entries.maxByOrNull { it.value.updatedAt }?.value ?: emptySnapshot("")
    }

    fun isProcessAlive(context: Context): Boolean {
        val state = snapshot(context)
        return isPidAlive(state.pid)
    }

    fun isProjectAlive(context: Context, projectId: String): Boolean =
        isPidAlive(snapshotOf(context, projectId).pid)

    fun isPidAlive(pid: Int): Boolean {
        if (pid <= 0) return false
        val commandLine = File("/proc/$pid/cmdline")
        if (!commandLine.exists()) return false
        val name = runCatching { commandLine.readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
        return name.isNotBlank()
    }

    private fun persist(context: Context, all: Map<String, ProcessSnapshot>) {
        val json = JSONObject()
        val projects = JSONObject()
        for ((id, snapshot) in all) {
            projects.put(id, JSONObject().apply {
                put("runtimeId", snapshot.runtimeId)
                put("status", snapshot.status)
                put("port", snapshot.port)
                put("pid", snapshot.pid)
                put("startedAt", snapshot.startedAt)
                put("updatedAt", snapshot.updatedAt)
                put("lastError", snapshot.lastError)
            })
        }
        json.put("projects", projects)
        json.put("updatedAt", System.currentTimeMillis())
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

    private fun write(
        context: Context, projectId: String, runtimeId: String, status: String,
        port: Int, pid: Int, startedAt: Long, error: String
    ) {
        if (projectId.isBlank()) return
        val all = snapshotAll(context).toMutableMap()
        val previous = all[projectId]
        all[projectId] = ProcessSnapshot(
            projectId = projectId,
            runtimeId = runtimeId.ifBlank { previous?.runtimeId ?: "static" },
            status = status,
            port = port,
            pid = pid,
            startedAt = startedAt,
            updatedAt = System.currentTimeMillis(),
            lastError = error
        )
        persist(context, all)
    }
}
