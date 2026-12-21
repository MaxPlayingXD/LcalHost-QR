package com.localhostqr

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Incremental updater for Node runtime tools. Downloads only a small,
 * SHA-256-verified delta asset from the latest GitHub Release, not the APK.
 */
object RuntimeUpdateManager {
    private const val RELEASE_API =
        "https://api.github.com/repos/MaxPlayingXD/LcalHost-QR/releases/latest"
    private const val BUNDLED_VERSION = "2.0.1-npm.1"
    private const val PREFS = "localhostqr_updates"

    fun checkAndInstall(context: Context, force: Boolean, callback: (String) -> Unit) {
        val appContext = context.applicationContext
        Thread {
            val message = try {
                checkAndInstallBlocking(appContext, force)
            } catch (error: Exception) {
                "No se pudo actualizar el motor: ${error.message ?: error.javaClass.simpleName}"
            }
            Handler(Looper.getMainLooper()).post { callback(message) }
        }.start()
    }

    private fun checkAndInstallBlocking(context: Context, force: Boolean): String {
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastCheck = prefs.getLong("last_check", 0L)
        if (!force && now - lastCheck < 6 * 60 * 60 * 1000L) {
            return "Comprobación reciente. Los motores se revisan automáticamente cada 6 horas."
        }
        prefs.edit().putLong("last_check", now).apply()

        val state = ProcessStateStore.snapshot(context)
        if (state.runtimeId == "node" &&
            state.status in setOf("RUNNING", "STARTING", "INSTALLING")
        ) {
            return "Detén el proyecto Node.js antes de actualizar sus herramientas."
        }

        val release = JSONObject(readUrl(RELEASE_API).toString(Charsets.UTF_8))
        val assets = release.optJSONArray("assets")
            ?: return "No hay paquetes de motor publicados todavía."

        fun assetUrl(name: String): String? {
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                if (item.optString("name") == name) {
                    return item.optString("browser_download_url")
                        .takeIf { it.startsWith("https://") }
                }
            }
            return null
        }

        val manifestUrl = assetUrl("runtime-update-manifest.json")
            ?: return "No hay una actualización incremental publicada."
        val manifest = JSONObject(readUrl(manifestUrl).toString(Charsets.UTF_8))
        val version = manifest.optString("version")
        require(version.isNotBlank()) { "El manifiesto no indica una versión." }

        val installed = prefs.getString("node_tools_version", BUNDLED_VERSION) ?: BUNDLED_VERSION
        if (version == installed || version == BUNDLED_VERSION) {
            return "Los motores ya están actualizados ($installed)."
        }

        val assetName = manifest.optString("asset")
        require(assetName == "node-npm-delta.zip") { "El nombre del paquete incremental no es válido." }
        val deltaUrl = assetUrl(assetName)
            ?: return "La actualización está publicada, pero falta el paquete descargable."
        val bytes = readUrl(deltaUrl)
        require(sha256(bytes).equals(manifest.optString("sha256"), ignoreCase = true)) {
            "La verificación SHA-256 del paquete no coincide."
        }

        val fileHashes = manifest.optJSONObject("files")
            ?: throw IllegalStateException("El manifiesto no contiene la lista de archivos.")
        require(fileHashes.length() > 0) { "El paquete incremental está vacío." }

        val root = File(context.filesDir, "embedded/node").canonicalFile
        if (!root.exists() && !root.mkdirs()) {
            throw IllegalStateException("No se pudo crear la carpeta del motor.")
        }
        val staging = File(context.cacheDir, "node-update-staging").apply {
            deleteRecursively()
            mkdirs()
        }.canonicalFile
        val extracted = linkedSetOf<String>()

        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\\\', '/')
                require(!name.startsWith("/") && name.split('/').none { it == ".." || it.isBlank() }) {
                    "El paquete contiene una ruta no segura."
                }
                require(name.startsWith("npm/")) { "El paquete contiene una ruta fuera de npm/." }
                if (!entry.isDirectory) {
                    val expected = fileHashes.optString(name)
                    require(expected.matches(Regex("[a-fA-F0-9]{64}"))) {
                        "El manifiesto no valida el archivo $name."
                    }
                    val destination = File(staging, name).canonicalFile
                    require(destination.path.startsWith(staging.path + File.separator)) {
                        "La extracción salió de su carpeta temporal."
                    }
                    destination.parentFile?.mkdirs()
                    destination.outputStream().buffered().use { output -> zip.copyTo(output) }
                    require(sha256(destination.readBytes()).equals(expected, ignoreCase = true)) {
                        "El archivo $name no superó la verificación."
                    }
                    extracted.add(name)
                }
                zip.closeEntry()
            }
        }
        require(extracted.size == fileHashes.length()) {
            "El paquete no contiene todos los archivos declarados."
        }

        extracted.forEach { name ->
            val source = File(staging, name)
            val target = File(root, name).canonicalFile
            require(target.path.startsWith(root.path + File.separator)) {
                "Destino de actualización no seguro."
            }
            target.parentFile?.mkdirs()
            val temporary = File(target.parentFile, target.name + ".update")
            source.copyTo(temporary, overwrite = true)
            if (target.exists() && !target.delete()) {
                throw IllegalStateException("No se pudo reemplazar ${target.name}.")
            }
            if (!temporary.renameTo(target)) {
                throw IllegalStateException("No se pudo instalar ${target.name}.")
            }
        }

        val envelope = File(
            root,
            "npm/node_modules/@sigstore/protobuf-specs/dist/__generated__/envelope.js"
        )
        require(envelope.isFile) { "La actualización no contiene el módulo npm esperado." }

        prefs.edit().putString("node_tools_version", version).apply()
        staging.deleteRecursively()
        return "Motores actualizados a $version. Solo se descargó el paquete incremental."
    }

    private fun readUrl(address: String): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", "LocalHost-QR-Android")
        connection.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        return try {
            val code = connection.responseCode
            require(code in 200..299) { "El servidor respondió HTTP $code." }
            connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
