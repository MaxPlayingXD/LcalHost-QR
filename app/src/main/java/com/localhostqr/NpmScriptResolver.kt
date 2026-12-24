package com.localhostqr

import org.json.JSONObject
import java.io.File

/**
 * Ejecución directa de scripts npm sin pasar por `sh -c`.
 *
 * En Android moderno (apps con targetSdk ≥ 29) el sistema bloquea `execve`
 * sobre archivos dentro de los directorios de datos de la app (política
 * W^X). Los binarios de `node_modules/.bin` son scripts JS con shebang
 * (`#!/usr/bin/env node`) y `sh` intenta ejecutarlos con `execve`, lo que
 * falla con EACCES aunque el shebang apunte a un intérprete válido.
 *
 * Este resolutor reemplaza `npm run <script>` por la invocación directa del
 * intérprete nativo empaquetado en la APK:
 *
 *     "dev": "vite"                       → node node_modules/vite/bin/vite.js
 *     "start": "node src/server.ts"       → node --experimental-strip-types src/server.ts
 *     "dev": "next dev"                   → node node_modules/next/dist/bin/next dev
 *
 * Si el script usa operadores de shell (&&, |, >, variables $…), o el comando
 * no se puede resolver a un archivo JS seguro, se devuelve null y el servicio
 * usa el camino clásico (`npm-cli.js run <script>`), que sigue funcionando en
 * dispositivos sin la restricción W^X.
 */
object NpmScriptResolver {

    class Resolved(val command: List<String>, val extraEnv: Map<String, String>)

    private val interpreterCommands = setOf(
        "node", "nodejs", "npm", "npx", "corepack", "pnpm", "yarn",
        "python", "python3", "pip", "pip3", "sh", "bash", "ash", "dash", "env"
    )

    private val jsExtensions = setOf("js", "mjs", "cjs", "ts", "mts", "cts")

    /** Resuelve un script npm a un comando directo, o null para usar `npm run`. */
    fun resolve(
        projectDir: File,
        scriptName: String,
        nodeBinary: File,
        port: Int,
        log: (String) -> Unit = {}
    ): Resolved? {
        val manifest = File(projectDir, "package.json")
        if (!manifest.isFile) return null
        val script = runCatching {
            JSONObject(manifest.readText(Charsets.UTF_8))
                .optJSONObject("scripts")?.optString(scriptName, "").orEmpty()
        }.getOrNull() ?: return null
        if (script.isBlank()) return null

        val shellOperators = Regex("&&|\\|\\||[;|&<>`*?]")
        if (script.contains('$') || script.contains(shellOperators)) {
            log("El script \"$script\" usa características de shell; se ejecuta con npm run.")
            return null
        }
        val tokens = tokenize(script) ?: return null
        if (tokens.isEmpty()) return null

        val env = linkedMapOf<String, String>()
        var index = 0
        while (index < tokens.size && tokens[index].matches(Regex("[A-Za-z_][A-Za-z0-9_]*=.*"))) {
            val token = tokens[index]
            env[token.substringBefore('=')] = token.substringAfter('=')
            index += 1
        }
        val rest = tokens.drop(index)
        if (rest.isEmpty()) return null
        val head = rest.first()
        val tail = rest.drop(1)

        val command: List<String> = when {
            head == "node" || head == "nodejs" -> buildList {
                add(nodeBinary.absolutePath)
                val firstArg = tail.firstOrNull()
                if (firstArg != null && firstArg.endsWith(".ts")) add("--experimental-strip-types")
                addAll(tail)
            }
            head in interpreterCommands -> {
                // npm/npx/corepack/pip/etc.: el camino clásico los maneja mejor.
                return null
            }
            else -> {
                val resolved = resolveBinCommand(projectDir, head, nodeBinary) ?: return null
                resolved + tail
            }
        }

        val final = maybeInjectPort(command, port, log)
        return Resolved(final, env)
    }

    /** Resuelve `vite`, `next`, `tsx`, … a su archivo JS real vía node_modules/.bin. */
    private fun resolveBinCommand(projectDir: File, command: String, nodeBinary: File): List<String>? {
        val base = projectDir.canonicalPath + File.separator
        val bin = File(File(projectDir, "node_modules"), ".bin/$command")
        if (bin.isFile) {
            val target = runCatching { bin.canonicalFile }.getOrNull() ?: return null
            if (!target.path.startsWith(base) || !target.isFile) return null
            return when (classifyExecutable(target)) {
                ExecutableKind.NODE -> buildList {
                    add(nodeBinary.absolutePath)
                    add(target.absolutePath)
                }
                else -> return null
            }
        }
        // Scripts que apuntan a archivos del propio proyecto ("dev": "server.mjs").
        val candidate = File(projectDir, command)
        if (candidate.isFile && candidate.extension.lowercase() in jsExtensions) {
            val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
            if (!canonical.path.startsWith(base)) return null
            return buildList {
                add(nodeBinary.absolutePath)
                if (canonical.extension.lowercase() in setOf("ts", "mts", "cts")) add("--experimental-strip-types")
                add(canonical.absolutePath)
            }
        }
        return null
    }

    private enum class ExecutableKind { NODE, SHELL, UNKNOWN }

    private fun classifyExecutable(target: File): ExecutableKind {
        val bytes = runCatching { target.readBytes() }.getOrNull() ?: return ExecutableKind.UNKNOWN
        if (bytes.size > 4 && bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte()) {
            return ExecutableKind.UNKNOWN
        }
        val firstLine = String(bytes, 0, minOf(bytes.size, 200), Charsets.UTF_8)
            .lineSequence().firstOrNull()?.trim().orEmpty()
        if (firstLine.startsWith("#!")) {
            return when {
                firstLine.contains("node") -> ExecutableKind.NODE
                else -> ExecutableKind.UNKNOWN
            }
        }
        return if (target.extension.lowercase() in jsExtensions) ExecutableKind.NODE
        else ExecutableKind.UNKNOWN
    }

    /**
     * Para Vite y Next.js inyecta el puerto y host del proyecto si el script
     * no define uno, de modo que la dirección y el QR mostrados por la app
     * coincidan con el servidor real.
     */
    private fun maybeInjectPort(command: List<String>, port: Int, log: (String) -> Unit): List<String> {
        val binPath = command.getOrNull(1) ?: return command
        val subcommand = command.getOrNull(2)?.lowercase().orEmpty()
        if (command.size > 3 && command.drop(2).any { it == "--port" || it == "-p" || it.startsWith("--port=") }) {
            return command
        }
        return when {
            binPath.contains("/vite/") && (subcommand.isEmpty() || subcommand in setOf("dev", "serve", "preview")) ->
                command + listOf("--port", port.toString(), "--host", "0.0.0.0").also {
                    log("Vite: se inyectan --port $port --host 0.0.0.0 para que el QR y la vista previa apunten al servidor.")
                }
            binPath.contains("/next/") && subcommand in setOf("dev", "start") ->
                command + listOf("-p", port.toString(), "-H", "0.0.0.0").also {
                    log("Next.js: se inyectan -p $port -H 0.0.0.0 para que el QR y la vista previa apunten al servidor.")
                }
            else -> command
        }
    }

    /** Tokenizador simple con soporte de comillas simples y dobles. */
    private fun tokenize(script: String): List<String>? {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var hasToken = false
        for (character in script) {
            when {
                quote != null -> if (character == quote) quote = null else current.append(character)
                character == '\'' || character == '"' -> {
                    quote = character
                    hasToken = true
                }
                character.isWhitespace() -> if (hasToken) {
                    tokens.add(current.toString())
                    current.clear()
                    hasToken = false
                }
                else -> {
                    current.append(character)
                    hasToken = true
                }
            }
        }
        if (quote != null) return null
        if (hasToken) tokens.add(current.toString())
        return tokens
    }
}
