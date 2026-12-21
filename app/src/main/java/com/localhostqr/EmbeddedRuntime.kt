package com.localhostqr

import android.content.Context
import java.io.File

object EmbeddedRuntime {
    private const val NODE_ASSET_ROOT = "node-runtime-tools"
    private const val PYTHON_ASSET_ROOT = "python-runtime-tools"

    fun nodeBinary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libnode_cli.so")

    fun pythonBinary(context: Context): File =
        File(context.applicationInfo.nativeLibraryDir, "libpython_cli.so")

    fun nodeNpm(context: Context): File =
        File(File(context.filesDir, "embedded/node"), "npm/bin/npm-cli.js")

    fun nodeCorepack(context: Context): File =
        File(File(context.filesDir, "embedded/node"), "corepack/dist/corepack.js")

    fun pythonHome(context: Context): File =
        File(context.filesDir, "embedded/python")

    @Synchronized
    fun prepare(context: Context, runtimeId: String) {
        when (runtimeId) {
            "node" -> {
                val target = File(context.filesDir, "embedded/node")
                val marker = File(target, ".lhr-runtime-installed")
                if (!marker.isFile || !nodeNpm(context).isFile || !nodeCorepack(context).isFile) {
                    copyAssetTree(context, NODE_ASSET_ROOT, target)
                    marker.writeText("26.13.0")
                }
                require(nodeBinary(context).isFile) { "El ejecutable Node.js no está empaquetado." }
                require(nodeNpm(context).isFile) { "El paquete npm no está disponible." }
                require(nodeCorepack(context).isFile) { "Corepack no está disponible." }
            }
            "python" -> {
                val target = pythonHome(context)
                val marker = File(target, ".lhr-runtime-installed")
                if (!marker.isFile || !File(target, "Lib").isDirectory) {
                    copyAssetTree(context, PYTHON_ASSET_ROOT, target)
                    marker.writeText("3.14.10")
                }
                require(pythonBinary(context).isFile) { "El ejecutable Python no está empaquetado." }
                require(File(target, "Lib").isDirectory) { "La biblioteca estándar de Python no está completa." }
            }
        }
    }

    fun processEnvironment(context: Context, runtimeId: String, projectDir: File, port: Int): Map<String, String> {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val home = File(context.filesDir, "embedded/home").apply { mkdirs() }
        val temp = File(context.cacheDir, "runtime-tmp").apply { mkdirs() }
        val env = linkedMapOf(
            "HOME" to home.absolutePath,
            "TMPDIR" to temp.absolutePath,
            "PATH" to "$nativeDir:/system/bin:/system/xbin",
            "PORT" to port.toString(),
            "HOST" to "0.0.0.0",
            "HOSTNAME" to "0.0.0.0",
            "LOCALHOSTQR_PROJECT" to projectDir.absolutePath,
            "LD_LIBRARY_PATH" to nativeDir
        )
        when (runtimeId) {
            "node" -> {
                env["NODE_PATH"] = File(projectDir, "node_modules").absolutePath
                env["npm_config_cache"] = File(home, ".npm").absolutePath
                env["npm_config_update_notifier"] = "false"
                env["npm_config_audit"] = "false"
                env["npm_config_fund"] = "false"
                env["NODE_OPTIONS"] = "--max-old-space-size=768"
            }
            "python" -> {
                val pythonRoot = pythonHome(context)
                val packages = File(projectDir, ".python-packages")
                env["PYTHONHOME"] = pythonRoot.absolutePath
                env["PYTHONPATH"] = packages.absolutePath + File.pathSeparator + File(pythonRoot, "Lib").absolutePath
                env["PYTHONNOUSERSITE"] = "1"
                val ca = File(pythonRoot, "cacert.pem")
                if (ca.isFile) env["SSL_CERT_FILE"] = ca.absolutePath
                env["PIP_CACHE_DIR"] = File(home, ".cache/pip").absolutePath
                env["PIP_DISABLE_PIP_VERSION_CHECK"] = "1"
            }
        }
        return env
    }

    private fun copyAssetTree(context: Context, assetPath: String, destination: File) {
        val names = context.assets.list(assetPath) ?: emptyArray()
        if (names.isEmpty()) {
            destination.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                destination.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            return
        }
        if (!destination.exists() && !destination.mkdirs()) {
            throw IllegalStateException("No se pudo crear ${destination.absolutePath}")
        }
        names.forEach { name ->
            copyAssetTree(context, "$assetPath/$name", File(destination, name))
        }
    }
}
