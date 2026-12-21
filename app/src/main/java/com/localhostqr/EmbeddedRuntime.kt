package com.localhostqr

import android.content.Context
import java.io.File
import java.nio.file.Files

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

    fun nodeSigstoreEnvelope(context: Context): File =
        File(File(context.filesDir, "embedded/node"), "npm/node_modules/@sigstore/protobuf-specs/dist/__generated__/envelope.js")

    fun pythonHome(context: Context): File =
        File(context.filesDir, "embedded/python")

    @Synchronized
    fun prepare(context: Context, runtimeId: String) {
        when (runtimeId) {
            "node" -> {
                val target = File(context.filesDir, "embedded/node")
                val marker = File(target, ".lhr-runtime-installed")
                if (!marker.isFile || marker.readText() != "26.13.0-npmfix3" ||
                    !nodeNpm(context).isFile || !nodeCorepack(context).isFile ||
                    !nodeSigstoreEnvelope(context).isFile
                ) {
                    target.deleteRecursively()
                    copyAssetTree(context, NODE_ASSET_ROOT, target)

                    val generatedAssets = File(target, "sigstore-generated")
                    val generatedTarget = File(
                        target,
                        "npm/node_modules/@sigstore/protobuf-specs/dist/__generated__"
                    )
                    require(generatedAssets.isDirectory) {
                        "No se empaquetaron los módulos generados de Sigstore."
                    }
                    generatedTarget.deleteRecursively()
                    generatedAssets.copyRecursively(generatedTarget, overwrite = true)
                    generatedAssets.deleteRecursively()

                    marker.writeText("26.13.0-npmfix3")
                }
                require(nodeBinary(context).isFile) { "El ejecutable Node.js no está empaquetado." }
                require(nodeNpm(context).isFile) { "El paquete npm no está disponible." }
                require(nodeCorepack(context).isFile) { "Corepack no está disponible." }
                require(nodeSigstoreEnvelope(context).isFile) {
                    "npm está incompleto: falta el módulo generado de Sigstore. Actualiza los motores incluidos."
                }
                require(File(context.applicationInfo.nativeLibraryDir, "libnpm.so").isFile) { "No está disponible el comando npm." }
                require(File(context.applicationInfo.nativeLibraryDir, "libcorepack.so").isFile) { "No está disponible el comando corepack." }
                createCommandLinks(context, "node")
            }
            "python" -> {
                val target = pythonHome(context)
                val marker = File(target, ".lhr-runtime-installed")
                if (!marker.isFile || !File(target, "lib/python3.14/os.py").isFile) {
                    copyAssetTree(context, PYTHON_ASSET_ROOT, target)
                    marker.writeText("3.14.10")
                }
                require(pythonBinary(context).isFile) { "El ejecutable Python no está empaquetado." }
                require(File(target, "lib/python3.14/os.py").isFile) { "La biblioteca estándar de Python no está completa." }
                require(File(target, "lib/python3.14/site-packages/pip").isDirectory) { "pip no está incluido en el runtime Python." }
                require(File(target, "lib/python3.14/ensurepip/_bundled").isDirectory) { "ensurepip no está incluido en el runtime Python." }
                require(File(target, "cacert.pem").isFile) { "Falta el certificado CA para HTTPS." }
                require(File(context.applicationInfo.nativeLibraryDir, "libpip.so").isFile) { "No está disponible el comando pip." }
                createCommandLinks(context, "python")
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
            "PATH" to "${File(home, "bin").absolutePath}:$nativeDir:/system/bin:/system/xbin",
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
                env["npm_config_script_shell"] = "/system/bin/sh"
                env["NODE_OPTIONS"] = "--max-old-space-size=768"
            }
            "python" -> {
                val pythonRoot = pythonHome(context)
                val packages = File(projectDir, ".python-packages")
                env["PYTHONHOME"] = pythonRoot.absolutePath
                env["PYTHONPATH"] = projectDir.absolutePath + File.pathSeparator + packages.absolutePath +
                    File.pathSeparator + File(pythonRoot, "lib/python3.14/site-packages").absolutePath
                env["PYTHONNOUSERSITE"] = "1"
                val ca = File(pythonRoot, "cacert.pem")
                if (ca.isFile) env["SSL_CERT_FILE"] = ca.absolutePath
                env["PIP_CACHE_DIR"] = File(home, ".cache/pip").absolutePath
                env["PIP_DISABLE_PIP_VERSION_CHECK"] = "1"
            }
        }
        return env
    }

    private fun createCommandLinks(context: Context, runtimeId: String) {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val bin = File(context.filesDir, "embedded/home/bin")
        if (!bin.exists()) bin.mkdirs()
        // Only expose interpreter aliases. Upstream npm/Corepack/pip .so files
        // are shell wrappers whose dirname($0) must be nativeLibraryDir; linking
        // those wrappers into HOME/bin changes dirname($0) and breaks them.
        // Invoke npm/Corepack JS entry points through Node and pip via -m pip.
        val commands = if (runtimeId == "node") {
            mapOf("node" to "libnode_cli.so")
        } else {
            mapOf("python" to "libpython_cli.so", "python3" to "libpython_cli.so")
        }
        commands.forEach { (command, nativeName) ->
            val link = File(bin, command)
            val target = File(nativeDir, nativeName)
            require(target.isFile) { "No está disponible $nativeName." }
            if (Files.isSymbolicLink(link.toPath()) || link.exists()) Files.deleteIfExists(link.toPath())
            Files.createSymbolicLink(link.toPath(), target.toPath())
        }

        // Expose npm/Corepack/pip without symlinking their wrapper binaries:
        // those wrappers resolve sibling libraries relative to their own path.
        fun writeLauncher(name: String, nativeName: String) {
            val launcher = File(bin, name)
            launcher.writeText(
                "#!/system/bin/sh\\nexec \"$nativeDir/$nativeName\" \"\\$@\"\\n",
                Charsets.UTF_8
            )
            check(launcher.setExecutable(true, true)) { "No se pudo preparar el comando $name." }
        }
        if (runtimeId == "node") {
            writeLauncher("npm", "libnpm.so")
            writeLauncher("npx", "libnpx.so")
            writeLauncher("corepack", "libcorepack.so")
        } else {
            writeLauncher("pip", "libpip.so")
            writeLauncher("pip3", "libpip3.so")
        }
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
