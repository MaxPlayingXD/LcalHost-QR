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
    val executablePath: String? = null,
    val version: String? = null
)

object RuntimeCatalog {
    fun scan(context: Context): List<RuntimeDescriptor> {
        val node = EmbeddedRuntime.nodeBinary(context)
        val python = EmbeddedRuntime.pythonBinary(context)
        val cppRuntime = File(context.applicationInfo.nativeLibraryDir, "libc++_shared.so")
        val nodeToolsBundled = context.assets.list("node-runtime-tools")?.contains("npm") == true &&
            context.assets.list("node-runtime-tools")?.contains("corepack") == true &&
            runCatching {
                context.assets.open("node-runtime-tools/npm/node_modules/@sigstore/protobuf-specs/dist/__generated__/envelope.js")
                    .use { true }
            }.getOrDefault(false)
        val pythonToolsBundled = context.assets.list("python-runtime-tools")?.contains("lib") == true
        val pythonPipShim = File(context.applicationInfo.nativeLibraryDir, "libpip.so").isFile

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
                description = "Node.js 26.13.0 ARM64 con npm incluido en la APK.",
                availability = if (node.isFile && node.canExecute() && cppRuntime.isFile && nodeToolsBundled)
                    RuntimeAvailability.READY else RuntimeAvailability.NOT_INSTALLED,
                executablePath = node.absolutePath,
                version = "26.13.0"
            ),
            RuntimeDescriptor(
                id = "python",
                name = "Python",
                description = "CPython 3.14.10 ARM64 con biblioteca estándar y pip.",
                availability = if (python.isFile && python.canExecute() && pythonToolsBundled && pythonPipShim)
                    RuntimeAvailability.READY else RuntimeAvailability.NOT_INSTALLED,
                executablePath = python.absolutePath,
                version = "3.14.10"
            ),
            RuntimeDescriptor(
                id = "typescript",
                name = "TypeScript",
                description = "Se ejecuta sobre Node.js y las herramientas instaladas por cada proyecto.",
                availability = if (node.isFile && node.canExecute())
                    RuntimeAvailability.READY else RuntimeAvailability.NOT_INSTALLED
            )
        )
    }
}
