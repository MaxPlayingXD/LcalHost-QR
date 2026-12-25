package com.localhostqr

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Clonar" repositorios públicos descargando el zipball de GitHub (equivalente
 * a git clone --depth 1 para uso local): sin binarios git, con HTTPS y
 * java.util.zip, compatible al 100% con Android.
 */
object GitClone {

    data class Parsed(val owner: String, val repo: String)

    /** Acepta URLs tipo github.com/usuario/repo(.git), con o sin https://. */
    fun parse(url: String): Parsed? {
        val clean = url.trim().removePrefix("https://").removePrefix("http://")
            .removePrefix("www.").removeSuffix(".git").trimEnd('/')
        val parts = clean.split('/').filter { it.isNotBlank() }
        if (parts.size < 3) return null
        val (host, owner, repo) = Triple(parts[0].lowercase(), parts[1], parts[2])
        if (host != "github.com") return null
        // Segmentos extra: solo se tolera /tree/<rama> (enlace pegado del navegador)
        if (parts.drop(3).any { it == ".." || it == "." }) return null
        if (parts.size > 3 && parts[3] != "tree") return null
        if (!owner.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) return null
        if (!repo.matches(Regex("[A-Za-z0-9_.-]{1,100}"))) return null
        return Parsed(owner, repo)
    }

    /** Descarga el zipball del repo y lo extrae en el workspace del proyecto. */
    fun cloneIntoWorkspace(url: String, workspace: File): Int {
        val parsed = parse(url) ?: throw IllegalArgumentException(
            "URL no reconocida. Usa un repositorio público de GitHub, por ejemplo https://github.com/usuario/repo")
        // Vía principal: codeload con HEAD (sin API, sin límites por IP).
        val primary = "https://codeload.github.com/${parsed.owner}/${parsed.repo}/zip/HEAD"
        try {
            val code = openZipball(primary)
            if (code in 200..299) return downloadAndExtract(primary, workspace)
        } catch (_: Exception) {}
        // Respaldo: zipball de la API (requiere más cuota).
        val api = "https://api.github.com/repos/${parsed.owner}/${parsed.repo}/zipball"
        val code = openZipball(api)
        if (code == 404) throw IllegalArgumentException("Repositorio no encontrado o privado: ${parsed.owner}/${parsed.repo}")
        if (code !in 200..299) throw IllegalStateException("GitHub respondió $code al descargar el repositorio.")
        return downloadAndExtract(api, workspace)
    }

    private fun openZipball(endpoint: String): Int {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 20_000
        connection.readTimeout = 60_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "LocalHostQR-Android")
        val code = connection.responseCode
        connection.disconnect()
        return code
    }

    private fun downloadAndExtract(endpoint: String, workspace: File): Int {
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 180_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "LocalHostQR-Android")
        try {
            return ZipUtils.extract(connection.inputStream, workspace, stripSingleRoot = true)
        } finally {
            connection.disconnect()
        }
    }

    /** Versión probada en pruebas unitarias: el endpoint que se va a pedir. */
    fun zipballUrl(url: String): String? = parse(url)?.let { "https://api.github.com/repos/${it.owner}/${it.repo}/zipball" }

    /** Metadatos básicos del repo (opcional; tolerante a fallos). */
    fun fetchInfo(url: String): JSONObject? = try {
        val parsed = parse(url) ?: return null
        val connection = URL("https://api.github.com/repos/${parsed.owner}/${parsed.repo}").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "LocalHostQR-Android")
        val text = connection.inputStream.bufferedReader().use { it.readText() }
        connection.disconnect()
        JSONObject(text)
    } catch (_: Exception) { null }
}
