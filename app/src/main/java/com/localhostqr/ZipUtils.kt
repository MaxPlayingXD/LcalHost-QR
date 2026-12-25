package com.localhostqr

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Utilidades ZIP con protección contra path traversal (zip-slip) y límites
 * de tamaño. Se usa para importar/exportar proyectos y para clonar desde Git.
 */
object ZipUtils {
    private const val MAX_FILES = 8000
    private const val MAX_TOTAL_BYTES = 512L * 1024L * 1024L
    private val ignored = setOf("node_modules", ".git", "__pycache__", ".python-packages")

    /** Devuelve una ruta segura dentro de root, o null si el nombre es peligroso. */
    fun sanitizeEntry(root: File, rawName: String): File? {
        val name = rawName.replace('\\', '/')
        if (name.isBlank() || name.startsWith("/") || name.contains("..")) return null
        var target = File(root, name)
        try { target = target.canonicalFile } catch (_: Exception) { return null }
        if (!target.path.startsWith(root.canonicalPath + File.separator)) return null
        return target
    }

    /**
     * Extrae un ZIP en targetDir. Si todas las entradas comparten una única
     * carpeta raíz (típico de GitHub), se elimina esa raíz. Devuelve el número
     * de archivos escritos.
     */
    fun extract(input: InputStream, targetDir: File, stripSingleRoot: Boolean = true): Int {
        targetDir.mkdirs()
        val names = mutableListOf<String>()
        var files = 0
        var bytes = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val raw = entry.name ?: continue
                names.add(raw)
                if (raw.isBlank()) continue
                var relative = if (stripSingleRoot) raw.substringAfter('/', "").ifBlank { null } else raw
                if (relative == null || relative.isBlank()) continue
                val segments = relative.split('/')
                if (segments.firstOrNull() in ignored) continue
                if (entry.isDirectory) continue
                val target = sanitizeEntry(targetDir, relative) ?: continue
                if (target.isDirectory) continue
                target.parentFile?.mkdirs()
                // use{} garantiza flush+close del buffered stream (sin esto el
                // archivo queda truncado a cero bytes)
                bytes += target.outputStream().buffered().use { output -> zip.copyTo(output) }
                files++
                zip.closeEntry()
                if (files > MAX_FILES || bytes > MAX_TOTAL_BYTES) {
                    throw IllegalArgumentException("El ZIP supera los límites de importación ($files archivos, $bytes bytes).")
                }
            }
        }
        return files
    }

    /** Empaqueta una carpeta en un OutputStream. Devuelve el número de archivos. */
    fun compress(source: File, output: OutputStream): Int {
        var count = 0
        ZipOutputStream(output.buffered()).use { zip ->
            source.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { file ->
                val relative = file.relativeTo(source).invariantSeparatorsPath
                if (relative.split('/').firstOrNull() in ignored) return@forEach
                zip.putNextEntry(ZipEntry(relative))
                file.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    /** Cuenta de entrada lista para pruebas unitarias: ¿el nombre es seguro? */
    fun isSafeEntryName(rawName: String): Boolean = sanitizeEntry(File("/tmp/lhr-zip-root-test"), rawName) != null
}
