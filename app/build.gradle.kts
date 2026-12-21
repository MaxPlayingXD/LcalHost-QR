import java.net.URL
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val embeddedRuntimeRoot = layout.buildDirectory.dir("generated/embedded-runtimes")
val embeddedJniLibs = embeddedRuntimeRoot.map { it.dir("jniLibs") }
val embeddedAssets = embeddedRuntimeRoot.map { it.dir("assets") }

android {
    namespace = "com.localhostqr"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.localhostqr"
        minSdk = 26
        targetSdk = 35
        versionCode = 8
        versionName = "2.0.0"
        ndk {
            // The bundled Node/Python command-line runtimes are AArch64 only.
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Exec-form runtimes must be extracted to nativeLibraryDir. Android blocks
    // exec from ordinary app-writable data directories on modern target SDKs.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += setOf(
                "**/libnode_cli.so",
                "**/libpython_cli.so",
                "**/libnode.so",
                "**/libc++_shared.so",
                "**/libnpm.so",
                "**/libnpx.so",
                "**/libcorepack.so",
                "**/libpip.so",
                "**/libpip3.so"
            )
        }
    }

    sourceSets.getByName("main").jniLibs.srcDir(embeddedJniLibs)
    sourceSets.getByName("main").assets.srcDir(embeddedAssets)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jmdns:jmdns:3.6.3")
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.3.10")

    // Supplies the Android C++ shared runtime required by the matching Node CLI.
    runtimeOnly("io.github.fellow99:node-runtime:26.13.0")
}

val prepareEmbeddedRuntimes by tasks.registering {
    group = "build setup"
    description = "Downloads, checksum-verifies and stages the pinned Android ARM64 Node.js and Python runtimes."
    outputs.dir(embeddedRuntimeRoot)

    doLast {
        val root = embeddedRuntimeRoot.get().asFile
        project.delete(root)
        val downloadDir = layout.buildDirectory.dir("runtime-downloads").get().asFile
        val extractDir = layout.buildDirectory.dir("runtime-extracted").get().asFile
        downloadDir.mkdirs()
        extractDir.mkdirs()
        root.mkdirs()

        fun downloadPinned(url: String, filename: String, expectedSha256: String): File {
            val target = File(downloadDir, filename)
            if (!target.exists()) {
                val connection = URL(url).openConnection()
                connection.connectTimeout = 30_000
                connection.readTimeout = 180_000
                connection.setRequestProperty("User-Agent", "LocalHost-QR-Android-Build")
                connection.getInputStream().use { input ->
                    target.outputStream().buffered().use { output -> input.copyTo(output) }
                }
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(target.readBytes()).joinToString("") { "%02x".format(it) }
            check(digest.equals(expectedSha256, ignoreCase = true)) {
                "SHA-256 mismatch for $filename: got $digest"
            }
            return target
        }

        fun extract(archive: File, folderName: String): File {
            val folder = File(extractDir, folderName)
            project.delete(folder)
            folder.mkdirs()
            val process = ProcessBuilder("tar", "-xzf", archive.absolutePath, "-C", folder.absolutePath)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            check(exitCode == 0) { "Could not extract ${archive.name}: $output" }
            return folder
        }

        fun findFile(folder: File, name: String): File =
            folder.walkTopDown().firstOrNull { it.isFile && it.name == name }
                ?: error("Runtime archive is missing $name")

        fun copyTree(source: File, target: File) {
            check(source.isDirectory) { "Missing runtime data directory: $source" }
            source.copyRecursively(target, overwrite = true)
        }

        val nodeArchive = downloadPinned(
            "https://github.com/fellow99/aosp-node-cli/releases/download/v26.13.0/node-cli-v26.13.0-android-arm64-v8a.tar.gz",
            "node-cli-v26.13.0-android-arm64-v8a.tar.gz",
            "f336a8c2adb272a70346215115bf60f8dfc5c532edd0942f9634747612f8e9a1"
        )
        val pythonArchive = downloadPinned(
            "https://github.com/fellow99/aosp-python-cli/releases/download/v3.14.10/python-cli-v3.14.10-android-arm64-v8a.tar.gz",
            "python-cli-v3.14.10-android-arm64-v8a.tar.gz",
            "b4b90341bfad6bf2e423842fe7bafb49b27d5f0b9585c3581d36b6567757571c"
        )

        val nodeExtracted = extract(nodeArchive, "node")
        val pythonExtracted = extract(pythonArchive, "python")

        val jniDir = File(embeddedJniLibs.get().asFile, "arm64-v8a").apply { mkdirs() }
        listOf("libnode_cli.so", "libnpm.so", "libnpx.so", "libcorepack.so").forEach { name ->
            findFile(nodeExtracted, name).copyTo(File(jniDir, name), overwrite = true)
        }
        listOf("libpython_cli.so", "libpip.so", "libpip3.so").forEach { name ->
            findFile(pythonExtracted, name).copyTo(File(jniDir, name), overwrite = true)
        }

        // The Node CLI's npm/corepack trees and CPython's stdlib/pip wheels are
        // bundled as data assets and copied into app-private storage on first use.
        val nodeTools = nodeExtracted.walkTopDown().firstOrNull {
            it.isDirectory && it.name == "node-bridge-tools"
        } ?: error("Node release is missing node-bridge-tools")
        check(File(nodeTools, "npm/bin/npm-cli.js").isFile) { "Node release is missing npm-cli.js" }
        check(File(nodeTools, "corepack/dist/corepack.js").isFile) { "Node release is missing corepack.js" }

        val pythonStdlib = pythonExtracted.walkTopDown().firstOrNull {
            it.isDirectory && it.name == "stdlib-assets"
        } ?: error("Python release is missing stdlib-assets")
        check(File(pythonStdlib, "lib/python3.14/os.py").isFile) {
            "Python release is missing its POSIX standard library (lib/python3.14/os.py)"
        }
        check(File(pythonStdlib, "lib/python3.14/site-packages/pip").isDirectory) {
            "Python release is missing pip site-packages"
        }
        check(File(pythonStdlib, "lib/python3.14/ensurepip/_bundled").isDirectory) {
            "Python release is missing ensurepip wheels"
        }
        check(File(pythonStdlib, "cacert.pem").isFile) {
            "Python release is missing its CA bundle"
        }
        copyTree(nodeTools, File(embeddedAssets.get().asFile, "node-runtime-tools"))
        copyTree(pythonStdlib, File(embeddedAssets.get().asFile, "python-runtime-tools"))

        println("Embedded runtimes staged: Node.js 26.13.0 + npm; CPython 3.14.10 + pip (arm64-v8a).")
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareEmbeddedRuntimes)
}
