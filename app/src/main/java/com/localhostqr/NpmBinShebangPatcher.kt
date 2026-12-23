package com.localhostqr

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Android no incluye `/usr/bin/env` (ni `/bin/bash`): no es un Linux rootfs
 * estándar. Cuando la app ejecuta `npm run <script>`, npm resuelve los
 * comandos en `node_modules/.bin`, archivos JS cuya primera línea casi
 * siempre es `#!/usr/bin/env node`. El kernel no encuentra el intérprete
 * declarado, `execve` devuelve ENOENT y el script muere con "not found" o
 * "No such file or directory", aunque el binario exista y `node` esté en el
 * PATH. Es la misma razón por la que Termux necesita termux-exec.
 *
 * Este parche reescribe la primera línea de los binarios afectados para
 * apuntar directamente al intérprete nativo incluido en la APK
 * (libnode_cli.so / libpython_cli.so), sin depender de `/usr/bin/env`.
 * Se ejecuta tras cada instalación de dependencias y antes de arrancar el
 * proyecto; es idempotente: los archivos ya parcheados no se vuelven a tocar.
 */
object NpmBinShebangPatcher {

    private const val ENV_PREFIX = "#!/usr/bin/env "
    private const val BASH_PREFIX = "#!/bin/bash"
    private const val USR_BASH_PREFIX = "#!/usr/bin/bash"
    // Linux solo carga shebangs de hasta BINPRM_BUF_SIZE (256) bytes; se deja margen.
    private const val MAX_SHEBANG_BYTES = 248
    private const val MAX_WALK_DEPTH = 6

    /** Nombres `env` que mapean al intérprete nativo empaquetado en la APK. */
    private val interpreterAliases = mapOf(
        "node" to "node",
        "nodejs" to "node",
        "python" to "python",
        "python3" to "python"
    )

    /**
     * Recorre los directorios `.bin` de node_modules (incluidos los anidados
     * dentro de paquetes con scope) y reescribe los shebangs incompatibles.
     * Devuelve el número de archivos modificados.
     */
    fun patch(projectDir: File, nodeBinary: File, pythonBinary: File, log: (String) -> Unit): Int {
        val nodeModules = File(projectDir, "node_modules")
        if (!nodeModules.isDirectory) return 0
        if (!nodeBinary.isFile) return 0
        val visited = mutableSetOf<File>()
        var patched = 0
        val binDirectories = collectBinDirectories(nodeModules, 0)
        for (binDirectory in binDirectories) {
            for (entry in binDirectory.listFiles().orEmpty()) {
                val target = resolveTarget(entry, nodeModules) ?: continue
                if (!visited.add(target)) continue
                if (patchFile(target, nodeBinary, pythonBinary)) patched += 1
            }
        }
        if (patched > 0) {
            log("Shebangs ajustados para Android en $patched binario(s) npm (/usr/bin/env → intérprete nativo).")
        }
        return patched
    }

    private fun collectBinDirectories(directory: File, depth: Int): List<File> {
        if (depth > MAX_WALK_DEPTH) return emptyList()
        val found = mutableListOf<File>()
        val children = directory.listFiles().orEmpty()
        for (child in children) {
            if (!child.isDirectory) continue
            if (child.name == ".bin") found.add(child)
            else found.addAll(collectBinDirectories(child, depth + 1))
        }
        return found
    }

    /**
     * Resuelve el archivo real al que apunta una entrada de `.bin` (npm crea
     * enlaces simbólicos) y comprueba que quede dentro de node_modules.
     */
    private fun resolveTarget(entry: File, nodeModules: File): File? {
        if (entry.isDirectory) return null
        val target = runCatching { entry.canonicalFile }.getOrNull() ?: return null
        val base = nodeModules.canonicalFile.path + File.separator
        if (!target.isFile || !target.path.startsWith(base)) return null
        return target
    }

    /** Devuelve true si el archivo fue reescrito. */
    private fun patchFile(target: File, nodeBinary: File, pythonBinary: File): Boolean {
        val bytes = runCatching { target.readBytes() }.getOrNull() ?: return false
        if (bytes.size < 2 || bytes[0] != '#'.code.toByte() || bytes[1] != '!'.code.toByte()) return false
        val newlineIndex = bytes.indexOf('\n'.code.toByte())
        val firstLine = (if (newlineIndex >= 0) bytes.copyOfRange(0, newlineIndex) else bytes)
            .toString(Charsets.UTF_8)
            .trimEnd('\r')
        val replacement = replacementFor(firstLine, nodeBinary, pythonBinary) ?: return false
        if (replacement.toByteArray(Charsets.UTF_8).size + 1 > MAX_SHEBANG_BYTES) return false
        val rest = if (newlineIndex >= 0) bytes.copyOfRange(newlineIndex, bytes.size) else ByteArray(0)
        val newBytes = (replacement + "\n").toByteArray(Charsets.UTF_8) + rest
        if (newBytes.contentEquals(bytes)) return false
        return runCatching { writePreservingPermissions(target, newBytes) }.getOrDefault(false)
    }

    /** Mapea el shebang original a uno válido en Android, o null si no aplica. */
    private fun replacementFor(firstLine: String, nodeBinary: File, pythonBinary: File): String? {
        if (firstLine == BASH_PREFIX || firstLine == USR_BASH_PREFIX) return "#!/system/bin/sh"
        if (!firstLine.startsWith(ENV_PREFIX)) return null
        val tokens = firstLine.substring(ENV_PREFIX.length).trim().split(' ').filter { it.isNotEmpty() }
        val interpreter = tokens.firstOrNull() ?: return null
        val flags = tokens.drop(1)
        if (interpreter == "sh" || interpreter == "bash" || interpreter == "ash" || interpreter == "dash") {
            if (flags.isEmpty()) return "#!/system/bin/sh"
            return null
        }
        val binary = when (interpreterAliases[interpreter]) {
            "node" -> nodeBinary
            "python" -> pythonBinary
            else -> return null
        }
        val path = binary.absolutePath
        if (flags.isEmpty()) return "#!$path"
        // Linux solo admite un argumento tras el intérprete en el shebang.
        if (flags.size == 1 && path.length + 1 + flags[0].length + 1 <= MAX_SHEBANG_BYTES) {
            return "#!$path ${flags[0]}"
        }
        return null
    }

    /**
     * Escribe el archivo reemplazándolo de forma atómica y conservando sus
     * permisos (npm marca los bins como ejecutables). Si el sistema de
     * archivos no soporta atributos POSIX, escribe en el mismo archivo.
     */
    private fun writePreservingPermissions(target: File, newBytes: ByteArray): Boolean {
        return try {
            val permissions = Files.getPosixFilePermissions(target.toPath())
            val temp = Files.createTempFile(target.parentFile.toPath(), ".lhr-shebang-", ".tmp")
            Files.write(temp, newBytes)
            Files.setPosixFilePermissions(temp, permissions)
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (error: Exception) {
            // Reemplazo directo en el mismo inode: conserva permisos y basta
            // para archivos de unos pocos KB.
            runCatching { target.writeBytes(newBytes) }.isSuccess
        }
    }

    private fun ByteArray.indexOf(element: Byte): Int {
        for (index in indices) if (this[index] == element) return index
        return -1
    }
}
