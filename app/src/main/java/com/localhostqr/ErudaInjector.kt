package com.localhostqr

/**
 * Inyección del script de consola eruda en HTML servido por el servidor
 * estático. Objeto puro para poder probarse sin Android.
 */
object ErudaInjector {
    /** Inserta el <script> antes del cierre de </body> (o al final si no existe). */
    fun inject(html: ByteArray, route: String, tag: String): ByteArray {
        val text = String(html, Charsets.UTF_8)
        if (text.contains(route)) return html
        val lower = text.lowercase()
        val index = lower.lastIndexOf("</body>")
        val patched = if (index >= 0) {
            text.substring(0, index) + tag + text.substring(index)
        } else text + tag
        return patched.toByteArray(Charsets.UTF_8)
    }
}
