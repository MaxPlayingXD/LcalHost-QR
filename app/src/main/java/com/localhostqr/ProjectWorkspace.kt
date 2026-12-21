package com.localhostqr

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileOutputStream

data class WorkspaceResult(val directory: File, val filesCopied: Int, val bytesCopied: Long)

object ProjectWorkspace {
    private const val MAX_FILES = 5000
    private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L
    private const val MAX_SINGLE_FILE_BYTES = 64L * 1024L * 1024L
    private val ignored = setOf(
        "node_modules", ".git", ".next", "dist", "build", ".venv",
        "venv", "__pycache__", ".gradle", ".idea"
    )

    fun syncFromTree(context: Context, projectId: String, treeUri: Uri): WorkspaceResult {
        val source = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalArgumentException("No se pudo abrir la carpeta seleccionada.")
        val base = File(context.filesDir, "workspaces").canonicalFile
        val destination = File(base, safeSegment(projectId)).canonicalFile
        if (!destination.path.startsWith(base.path + File.separator)) throw SecurityException("Ruta no válida.")
        if (!base.exists() && !base.mkdirs()) throw IllegalStateException("No se pudo crear el directorio de proyectos.")

        // Import into a clean staging directory first. A failed import never destroys
        // the last known-good workspace, and deleted source files do not linger.
        val staging = File(base, ".${destination.name}.importing")
        val backup = File(base, ".${destination.name}.previous")
        staging.deleteRecursively()
        backup.deleteRecursively()
        if (!staging.mkdirs()) throw IllegalStateException("No se pudo preparar la importación.")
        val totals = longArrayOf(0L, 0L)
        try {
            copyDirectory(context, source, staging, 0, totals)
            if (destination.exists() && !destination.renameTo(backup)) {
                throw IllegalStateException("No se pudo respaldar el espacio de trabajo anterior.")
            }
            if (!staging.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                throw IllegalStateException("No se pudo activar el nuevo espacio de trabajo.")
            }
            backup.deleteRecursively()
        } catch (error: Exception) {
            staging.deleteRecursively()
            if (!destination.exists() && backup.exists()) backup.renameTo(destination)
            throw error
        }
        return WorkspaceResult(destination, totals[0].toInt(), totals[1])
    }

    private fun copyDirectory(context: Context, source: DocumentFile, destination: File, depth: Int, totals: LongArray) {
        if (depth > 12) throw IllegalArgumentException("La carpeta tiene demasiados niveles.")
        for (child in source.listFiles()) {
            if (totals[0] >= MAX_FILES || totals[1] >= MAX_TOTAL_BYTES) {
                throw IllegalArgumentException("El proyecto supera 5 000 archivos o 256 MB.")
            }
            val name = child.name ?: continue
            if (name == "." || name == ".." || name.contains('/') || name.indexOf(92.toChar()) >= 0) continue
            if (child.isDirectory) {
                if (name.lowercase() in ignored) continue
                val target = File(destination, name).canonicalFile
                ensureInside(destination, target)
                if (!target.exists() && !target.mkdirs()) throw IllegalStateException("No se pudo crear $name.")
                copyDirectory(context, child, target, depth + 1, totals)
            } else if (child.isFile) {
                val size = child.length()
                if (size > MAX_SINGLE_FILE_BYTES || totals[1] + size > MAX_TOTAL_BYTES) {
                    throw IllegalArgumentException("Un archivo supera el límite de importación.")
                }
                val target = File(destination, name).canonicalFile
                ensureInside(destination, target)
                context.contentResolver.openInputStream(child.uri)?.use { input ->
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totals[1] += read
                            if (totals[1] > MAX_TOTAL_BYTES) throw IllegalArgumentException("El proyecto supera 256 MB.")
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: throw IllegalStateException("No se pudo leer $name.")
                totals[0]++
            }
        }
    }

    private fun ensureInside(root: File, target: File) {
        if (!target.path.startsWith(root.canonicalPath + File.separator)) throw SecurityException("Ruta fuera del espacio de trabajo.")
    }

    private fun safeSegment(value: String): String =
        value.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80).ifBlank { "project" }
}
