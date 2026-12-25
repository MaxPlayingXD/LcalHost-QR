import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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
        versionCode = 12
        versionName = "2.3.0"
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

    // Pruebas unitarias JVM de la lógica pura (zip, git, plantillas, monitor)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")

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

        fun downloadPinnedSha512(url: String, filename: String, expectedSha512Base64: String): File {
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
            val digest = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-512").digest(target.readBytes())
            )
            check(digest == expectedSha512Base64) { "SHA-512 mismatch for $filename" }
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
        // Restore generated Sigstore protobuf files omitted from the embedded npm tree.
        val sigstoreArchive = downloadPinnedSha512(
            "https://registry.npmjs.org/@sigstore/protobuf-specs/-/protobuf-specs-0.5.2.tgz",
            "protobuf-specs-0.5.2.tgz",
            "SQqvFMt4V78fdjcDdYX6HbiVSOR4QK3ZgwCa2KOsopAgPIHy1rU5UDUmzLl02r5oyyaYcYHR1hpwDRk/yUe+Mw=="
        )

        val nodeExtracted = extract(nodeArchive, "node")
        val pythonExtracted = extract(pythonArchive, "python")

        // Consola JavaScript eruda servida por el servidor estático (asset fijado).
        val erudaFile = downloadPinned(
            "https://cdn.jsdelivr.net/npm/eruda@3.0.1/eruda.min.js",
            "eruda-3.0.1.min.js",
            "56a01acd05acdf5c96bf994fadee9645000baf902205886bbe44f3fc8c515b64"
        )
        val erudaTarget = File(embeddedAssets.get().asFile, "eruda").apply { mkdirs() }
        erudaFile.copyTo(File(erudaTarget, "eruda.min.js"), overwrite = true)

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

        val sigstoreExtracted = extract(sigstoreArchive, "sigstore-protobuf-specs")
        val sigstorePackage = File(sigstoreExtracted, "package")
        check(File(sigstorePackage, "package.json").readText().contains("\"version\": \"0.5.2\"")) {
            "Unexpected @sigstore/protobuf-specs package version"
        }
        val sigstoreTarget = File(nodeTools, "npm/node_modules/@sigstore/protobuf-specs")
        project.delete(sigstoreTarget)
        copyTree(sigstorePackage, sigstoreTarget)
        listOf(
            "envelope.js",
            "events.js",
            "sigstore_bundle.js",
            "sigstore_common.js",
            "sigstore_rekor.js",
            "sigstore_trustroot.js",
            "sigstore_verification.js",
            "sigstore_monitor.js"
        ).forEach { generatedFile ->
            check(File(sigstoreTarget, "dist/__generated__/$generatedFile").isFile) {
                "npm is missing @sigstore/protobuf-specs generated file: $generatedFile"
            }
        }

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

        // Android's asset merge drops this leading-underscore directory name on this
        // toolchain. Stage the generated files under a normal asset path and restore
        // their npm location inside app-private storage at runtime.
        val generatedDir = File(sigstoreTarget, "dist/__generated__")
        check(generatedDir.isDirectory) { "Sigstore generated directory is missing" }
        copyTree(
            generatedDir,
            File(embeddedAssets.get().asFile, "node-runtime-tools/sigstore-generated")
        )
        // Export only the generated Sigstore files as a compact future runtime delta.
        val patchFiles = generatedDir.walkTopDown().filter { it.isFile }.toList()
        check(patchFiles.isNotEmpty()) { "Sigstore generated files are missing" }
        val updateDir = layout.buildDirectory.dir("outputs/runtime-updates").get().asFile
        updateDir.mkdirs()
        val deltaZip = File(updateDir, "node-npm-delta.zip")
        ZipOutputStream(deltaZip.outputStream().buffered()).use { zip ->
            patchFiles.forEach { file ->
                val relative = file.relativeTo(generatedDir).invariantSeparatorsPath
                val entryPath = "npm/node_modules/@sigstore/protobuf-specs/dist/__generated__/$relative"
                zip.putNextEntry(ZipEntry(entryPath))
                file.inputStream().buffered().use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
        }
        val zipSha256 = MessageDigest.getInstance("SHA-256")
            .digest(deltaZip.readBytes()).joinToString("") { "%02x".format(it) }
        val fileHashes = patchFiles.joinToString(",") { file ->
            val relative = file.relativeTo(generatedDir).invariantSeparatorsPath
            val entryPath = "npm/node_modules/@sigstore/protobuf-specs/dist/__generated__/$relative"
            val sha = MessageDigest.getInstance("SHA-256")
                .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            "\"$entryPath\":\"$sha\""
        }
        File(updateDir, "runtime-update-manifest.json").writeText(
            "{\"version\":\"2.0.1-npm.2\",\"asset\":\"node-npm-delta.zip\",\"sha256\":\"$zipSha256\",\"files\":{$fileHashes}}"
        )

        println("Embedded runtimes staged: Node.js 26.13.0 + npm (Sigstore repaired); CPython 3.14.10 + pip (arm64-v8a).")
    }
}

tasks.named("preBuild").configure {
    dependsOn(prepareEmbeddedRuntimes)
}
