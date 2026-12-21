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
