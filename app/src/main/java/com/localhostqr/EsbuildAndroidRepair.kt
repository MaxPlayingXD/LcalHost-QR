package com.localhostqr

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit

/**
 * Reparación de esbuild para proyectos Node montados en la mini-VPS.
 *
 * Por qué fallaba `npm install` (código 1 en node_modules/esbuild):
 *
 *  1. El paquete `esbuild` instala un postinstall (`node install.js`) que
 *     localiza el binario de la plataforma (`@esbuild/android-arm64` en
 *     Android ARM64) y lo valida EJECUTÁNDOLO con `--version`.
 *  2. Android moderno (targetSdk ≥ 29) bloquea `execve` de binarios dentro
 *     de los directorios de datos de la app (política W^X); el propio
 *     build.gradle de esta APK lo documenta. La validación muere con
 *     EACCES, el postinstall sale con código 1 y npm reporta
 *     "La instalación de dependencias terminó con código 1".
 *
 * Qué hace esta reparación tras la instalación:
 *
 *  - Garantiza que exista `node_modules/@esbuild/android-arm64` (binario
 *    compilado para bionic; se instala con `npm install --no-save` si falta).
 *  - Marca el binario como ejecutable.
 *  - Configura la constante ESBUILD_BINARY_PATH en cada copia de
 *    `lib/main.js` (mismo mecanismo que usa el propio install.js de esbuild),
 *    para que la API JS de esbuild lance ese binario en runtime.
 *  - Comprueba si el dispositivo permite ejecutar el binario y lo deja
 *    anotado en la consola del proyecto.
 */
object EsbuildAndroidRepair {

    fun expectedBinaryPath(projectDir: File): File =
        File(File(projectDir, "node_modules/@esbuild/android-arm64"), "bin/esbuild")

    fun repair(
        projectDir: File,
        nodeBinary: File,
        npmCli: File,
        runCommand: (List<String>, Map<String, String>, String) -> Int,
        log: (String) -> Unit
    ) {
        val copies = findEsbuildCopies(projectDir)
        if (copies.isEmpty()) return

        val binary = expectedBinaryPath(projectDir)

        for (copy in copies) {
            val version = packageVersion(copy) ?: continue
            if (!binary.isFile) {
                log("esbuild $version: falta @esbuild/android-arm64; instalando el binario de Android…")
                val code = runCommand(
                    listOf(
                        nodeBinary.absolutePath, npmCli.absolutePath,
                        "install", "--no-save", "--force", "--ignore-scripts",
                        "@esbuild/android-arm64@$version"
                    ),
                    emptyMap(),
                    "npm install @esbuild/android-arm64@$version"
                )
                if (!binary.isFile) {
                    log("No se pudo instalar @esbuild/android-arm64 (código $code). esbuild quedará sin binario nativo.")
                    continue
                }
            }
            markExecutable(binary)
            patchMainJs(copy, binary, log)
        }

        if (binary.isFile) probeBinary(binary, log)
    }

    /** Copias de esbuild presentes en el árbol del proyecto (raíz y anidadas). */
    private fun findEsbuildCopies(projectDir: File): List<File> {
        val nodeModules = File(projectDir, "node_modules")
        if (!nodeModules.isDirectory) return emptyList()
        val found = mutableListOf<File>()
        walkForEsbuild(nodeModules, 0, found)
        return found
    }

    private fun walkForEsbuild(directory: File, depth: Int, found: MutableList<File>) {
        if (depth > 5) return
        for (child in directory.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            when {
                child.name == "esbuild" && File(child, "package.json").isFile ->
                    if (found.none { it.path == child.path }) found.add(child)
                child.name == "node_modules" -> walkForEsbuild(child, depth, found)
                child.name != ".bin" && depth < 5 -> walkForEsbuild(child, depth + 1, found)
            }
        }
    }

    private fun packageVersion(packageDir: File): String? = runCatching {
        org.json.JSONObject(File(packageDir, "package.json").readText(Charsets.UTF_8))
            .optString("version").takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun markExecutable(binary: File): Boolean = try {
        Files.setPosixFilePermissions(binary.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
        true
    } catch (_: Exception) {
        runCatching { binary.setExecutable(true, false) }.getOrDefault(false)
    }

    /**
     * Precede `lib/main.js` con la constante ESBUILD_BINARY_PATH (idéntico al
     * mecanismo interno de esbuild). Idempotente: la línea inyectada empieza
     * por `var ESBUILD_BINARY_PATH = "` con comilla, mientras que la línea
     * original usa `process.env` sin comilla.
     */
    private fun patchMainJs(copyDir: File, binary: File, log: (String) -> Unit) {
        val main = File(copyDir, "lib/main.js")
        if (!main.isFile) return
        val content = runCatching { main.readText(Charsets.UTF_8) }.getOrNull() ?: return
        if (content.contains("var ESBUILD_BINARY_PATH = \"")) return
        val prefix = "var ESBUILD_BINARY_PATH = " + org.json.JSONObject.quote(binary.absolutePath) + ";\n"
        runCatching { main.writeText(prefix + content, Charsets.UTF_8) }
            .onSuccess { log("esbuild: lib/main.js configurado con el binario de Android (ESBUILD_BINARY_PATH).") }
            .onFailure { log("esbuild: no se pudo parchear lib/main.js (${it.message}).") }
    }

    /** Comprueba si este dispositivo permite ejecutar el binario nativo. */
    private fun probeBinary(binary: File, log: (String) -> Unit) {
        try {
            val process = ProcessBuilder(binary.absolutePath, "--version")
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().readText().trim()
            val finished = process.waitFor(8, TimeUnit.SECONDS)
            if (finished && process.exitValue() == 0) {
                log("esbuild: binario nativo de Android operativo (versión ${output.ifBlank { "desconocida" }}).")
            } else {
                log("esbuild: el binario nativo existe pero no arrancó correctamente en este dispositivo.")
            }
        } catch (_: java.io.IOException) {
            log(
                "esbuild: este Android bloquea la ejecución de binarios dentro de node_modules (política W^X). " +
                    "La instalación y los scripts npm siguen funcionando; los bundlers que invocan el binario " +
                    "de esbuild (por ejemplo el pre-bundling de Vite) pueden necesitar esbuild-wasm en este dispositivo."
            )
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
