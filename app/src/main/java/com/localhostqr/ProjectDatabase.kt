package com.localhostqr

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class ProjectDatabase(context: Context, projectId: String) : SQLiteOpenHelper(
    context,
    "localhostqr_" + projectId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".db",
    null,
    1
) {
    data class ApiPermission(val canRead: Boolean, val canWrite: Boolean, val isAdmin: Boolean)

    private val appContext = context.applicationContext
    private val safeProjectId = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    init {
        writableDatabase
    }

    override fun onCreate(db: SQLiteDatabase) {
        createSystemSchema(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        createSystemSchema(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        createSystemSchema(db)
    }

    private fun createSystemSchema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS _lh_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS _lh_users (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, salt TEXT NOT NULL, created_at INTEGER NOT NULL, active INTEGER NOT NULL DEFAULT 1)")
        db.execSQL("CREATE TABLE IF NOT EXISTS _lh_sessions (token TEXT PRIMARY KEY, user_id INTEGER NOT NULL, expires_at INTEGER NOT NULL, FOREIGN KEY(user_id) REFERENCES _lh_users(id) ON DELETE CASCADE)")
        db.execSQL("CREATE TABLE IF NOT EXISTS _lh_api_tokens (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, token TEXT NOT NULL UNIQUE, can_read INTEGER NOT NULL DEFAULT 1, can_write INTEGER NOT NULL DEFAULT 0, is_admin INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS _lh_storage (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE, mime_type TEXT NOT NULL, size INTEGER NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS _lh_stats (key TEXT PRIMARY KEY, value INTEGER NOT NULL DEFAULT 0)")
    }

    fun adminToken(): String {
        val db = writableDatabase
        val existing = db.rawQuery("SELECT value FROM _lh_meta WHERE key='admin_token' LIMIT 1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        if (!existing.isNullOrBlank()) return existing
        val token = randomToken()
        val values = ContentValues().apply { put("key", "admin_token"); put("value", token) }
        db.insertWithOnConflict("_lh_meta", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        val tokenValues = ContentValues().apply {
            put("name", "Admin principal"); put("token", token); put("can_read", 1)
            put("can_write", 1); put("is_admin", 1); put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("_lh_api_tokens", null, tokenValues, SQLiteDatabase.CONFLICT_IGNORE)
        return token
    }

    fun permissionForToken(token: String): ApiPermission? {
        if (token.isBlank()) return null
        adminToken()
        return readableDatabase.rawQuery(
            "SELECT can_read, can_write, is_admin FROM _lh_api_tokens WHERE token=? LIMIT 1",
            arrayOf(token)
        ).use {
            if (!it.moveToFirst()) null
            else ApiPermission(it.getInt(0) == 1, it.getInt(1) == 1, it.getInt(2) == 1)
        }
    }

    fun createApiToken(name: String, canRead: Boolean, canWrite: Boolean): JSONObject {
        val token = randomToken()
        val values = ContentValues().apply {
            put("name", name.trim().take(60).ifBlank { "Token de proyecto" })
            put("token", token); put("can_read", if (canRead) 1 else 0)
            put("can_write", if (canWrite) 1 else 0); put("is_admin", 0)
            put("created_at", System.currentTimeMillis())
        }
        val id = writableDatabase.insertOrThrow("_lh_api_tokens", null, values)
        return JSONObject().put("id", id).put("name", values.getAsString("name"))
            .put("canRead", canRead).put("canWrite", canWrite).put("token", token)
    }

    fun listApiTokens(): JSONArray {
        val result = JSONArray()
        readableDatabase.rawQuery(
            "SELECT id, name, can_read, can_write, is_admin, created_at FROM _lh_api_tokens ORDER BY is_admin DESC, id ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.put(JSONObject().put("id", cursor.getLong(0)).put("name", cursor.getString(1))
                    .put("canRead", cursor.getInt(2) == 1).put("canWrite", cursor.getInt(3) == 1)
                    .put("isAdmin", cursor.getInt(4) == 1).put("createdAt", cursor.getLong(5)))
            }
        }
        return result
    }

    fun revokeApiToken(id: Long): Boolean {
        return writableDatabase.delete("_lh_api_tokens", "id=? AND is_admin=0", arrayOf(id.toString())) > 0
    }

    fun runSql(sql: String): JSONObject {
        require(sql.length <= 20000) { "El script supera el límite de 20 000 caracteres." }
        val statements = splitSqlStatements(sql)
        require(statements.isNotEmpty()) { "Escribe una consulta SQL." }
        require(statements.size <= 200) { "El script supera el límite de 200 instrucciones." }

        val db = writableDatabase
        val started = System.currentTimeMillis()
        var affectedRows = 0
        var lastResult = JSONObject()
        db.beginTransaction()
        try {
            statements.forEach { statement ->
                val firstWord = statement.trimStart().split(Regex("\\s+"), limit = 2)
                    .first().uppercase()
                require(firstWord !in setOf("BEGIN", "COMMIT", "END", "ROLLBACK", "SAVEPOINT", "RELEASE")) {
                    "No incluyas BEGIN/COMMIT/ROLLBACK: LocalHost QR ejecuta el script como una transacción segura."
                }
                val isQuery = firstWord == "SELECT" || firstWord == "PRAGMA" ||
                    firstWord == "WITH" || firstWord == "EXPLAIN"
                val result = JSONObject()
                if (isQuery) {
                    val columns = JSONArray()
                    val rows = JSONArray()
                    db.rawQuery(statement, null).use { cursor ->
                        for (column in cursor.columnNames) columns.put(column)
                        var count = 0
                        while (cursor.moveToNext() && count < 1000) {
                            val row = JSONArray()
                            for (i in 0 until cursor.columnCount) row.put(cursorValue(cursor, i))
                            rows.put(row)
                            count++
                        }
                        result.put("columns", columns).put("rows", rows)
                            .put("rowCount", count).put("truncated", count == 1000)
                    }
                } else {
                    db.execSQL(statement)
                    val affected = db.rawQuery("SELECT changes()", null).use {
                        if (it.moveToFirst()) it.getInt(0) else 0
                    }
                    affectedRows += affected
                    result.put("affectedRows", affected)
                }
                incrementStat(db, "queries")
                result.put("ok", true).put("isQuery", isQuery)
                lastResult = result
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        lastResult.put("affectedRows", affectedRows)
            .put("statementsExecuted", statements.size)
            .put("durationMs", System.currentTimeMillis() - started)
        return lastResult
    }

    /**
     * Separates a SQL script without splitting semicolons inside quoted values,
     * quoted identifiers, or SQL comments.
     */
    private fun splitSqlStatements(sql: String): List<String> {
        val statements = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var lineComment = false
        var blockComment = false
        var index = 0

        while (index < sql.length) {
            val char = sql[index]
            val next = sql.getOrNull(index + 1)

            if (lineComment) {
                if (char == '\\n') {
                    lineComment = false
                    current.append(char)
                }
                index++
                continue
            }
            if (blockComment) {
                if (char == '*' && next == '/') {
                    blockComment = false
                    index += 2
                } else index++
                continue
            }
            if (quote != null) {
                current.append(char)
                if (char == quote) {
                    if (next == quote) {
                        current.append(next)
                        index += 2
                        continue
                    }
                    quote = null
                } else if (char == '\\\\' && next != null) {
                    current.append(next)
                    index += 2
                    continue
                }
                index++
                continue
            }

            if (char == '-' && next == '-') {
                lineComment = true
                index += 2
                continue
            }
            if (char == '/' && next == '*') {
                blockComment = true
                index += 2
                continue
            }
            if (char == '\'' || char == '"' || char == '`') {
                quote = char
                current.append(char)
                index++
                continue
            }
            if (char == '[') {
                quote = ']'
                current.append(char)
                index++
                continue
            }
            if (char == ';') {
                val statement = current.toString().trim()
                if (statement.isNotEmpty()) statements.add(statement)
                current.setLength(0)
                index++
                continue
            }
            current.append(char)
            index++
        }

        require(!blockComment) { "Hay un comentario /* */ sin cerrar." }
        require(quote == null) { "Hay una cadena o identificador SQL sin cerrar." }
        val finalStatement = current.toString().trim()
        if (finalStatement.isNotEmpty()) statements.add(finalStatement)
        return statements
    }

    fun listTables(): JSONArray {
        val result = JSONArray()
        readableDatabase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '_lh_%' ORDER BY name",
            null
        ).use { cursor -> while (cursor.moveToNext()) result.put(cursor.getString(0)) }
        return result
    }

    fun tableRows(table: String): JSONObject {
        require(isSafeUserTable(table)) { "Nombre de tabla no válido o tabla protegida." }
        val exists = readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? AND name NOT LIKE '_lh_%'",
            arrayOf(table)
        ).use { it.moveToFirst() }
        require(exists) { "La tabla no existe." }
        val result = JSONObject()
        val rows = JSONArray()
        readableDatabase.rawQuery("SELECT * FROM \"" + table + "\" LIMIT 100", null).use { cursor ->
            val columns = JSONArray()
            cursor.columnNames.forEach { columns.put(it) }
            while (cursor.moveToNext()) {
                val row = JSONObject()
                for (i in 0 until cursor.columnCount) row.put(cursor.getColumnName(i), cursorValue(cursor, i))
                rows.put(row)
            }
            result.put("columns", columns)
        }
        result.put("rows", rows).put("rowCount", rows.length())
        return result
    }

    fun insertRecord(table: String, data: JSONObject): Long {
        require(isSafeUserTable(table)) { "Nombre de tabla no válido o tabla protegida." }
        require(data.length() in 1..80) { "El registro debe contener entre 1 y 80 campos." }
        val exists = readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? AND name NOT LIKE '_lh_%'",
            arrayOf(table)
        ).use { it.moveToFirst() }
        require(exists) { "La tabla no existe." }
        val values = ContentValues()
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            require(key.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,62}"))) { "Nombre de campo no válido: " + key }
            val value = data.opt(key)
            when (value) {
                null, JSONObject.NULL -> values.putNull(key)
                is Boolean -> values.put(key, if (value) 1 else 0)
                is Int -> values.put(key, value)
                is Long -> values.put(key, value)
                is Double -> values.put(key, value)
                is String -> values.put(key, value)
                else -> values.put(key, value.toString())
            }
        }
        val id = writableDatabase.insertOrThrow(table, null, values)
        incrementStat(writableDatabase, "queries")
        return id
    }

    fun updateRecord(table: String, id: Long, data: JSONObject): Int {
        require(isSafeUserTable(table)) { "Nombre de tabla no válido o tabla protegida." }
        require(id > 0) { "ID de registro no válido." }
        require(data.length() in 1..80) { "El registro debe contener campos para actualizar." }
        val exists = readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? AND name NOT LIKE '_lh_%'",
            arrayOf(table)
        ).use { it.moveToFirst() }
        require(exists) { "La tabla no existe." }
        val values = ContentValues()
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            require(key != "id" && key.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,62}"))) {
                "Campo no válido para modificar: " + key
            }
            val value = data.opt(key)
            when (value) {
                null, JSONObject.NULL -> values.putNull(key)
                is Boolean -> values.put(key, if (value) 1 else 0)
                is Int -> values.put(key, value)
                is Long -> values.put(key, value)
                is Double -> values.put(key, value)
                is String -> values.put(key, value)
                else -> values.put(key, value.toString())
            }
        }
        val changed = writableDatabase.update(table, values, "id=?", arrayOf(id.toString()))
        incrementStat(writableDatabase, "queries")
        return changed
    }

    fun deleteRecord(table: String, id: Long): Int {
        require(isSafeUserTable(table)) { "Nombre de tabla no válido o tabla protegida." }
        require(id > 0) { "ID de registro no válido." }
        val exists = readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? AND name NOT LIKE '_lh_%'",
            arrayOf(table)
        ).use { it.moveToFirst() }
        require(exists) { "La tabla no existe." }
        val deleted = writableDatabase.delete(table, "id=?", arrayOf(id.toString()))
        incrementStat(writableDatabase, "queries")
        return deleted
    }

    fun registerUser(username: String, password: String): JSONObject {
        val cleanName = username.trim()
        require(cleanName.matches(Regex("[A-Za-z0-9_.-]{3,32}"))) {
            "El usuario debe tener entre 3 y 32 caracteres (letras, números, punto, guion o guion bajo)."
        }
        require(password.length >= 8) { "La contraseña debe tener al menos 8 caracteres." }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltText = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hash = passwordHash(password, salt)
        val values = ContentValues().apply {
            put("username", cleanName); put("password_hash", hash)
            put("salt", saltText); put("created_at", System.currentTimeMillis()); put("active", 1)
        }
        val id = writableDatabase.insertOrThrow("_lh_users", null, values)
        return createSession(id, cleanName)
    }

    fun loginUser(username: String, password: String): JSONObject? {
        val account = readableDatabase.rawQuery(
            "SELECT id, password_hash, salt FROM _lh_users WHERE username=? AND active=1 LIMIT 1",
            arrayOf(username.trim())
        ).use {
            if (!it.moveToFirst()) null
            else Triple(it.getLong(0), it.getString(1), it.getString(2))
        } ?: return null
        val salt = Base64.decode(account.third, Base64.DEFAULT)
        val candidate = passwordHash(password, salt)
        if (!MessageDigest.isEqual(candidate.toByteArray(), account.second.toByteArray())) return null
        return createSession(account.first, username.trim())
    }

    fun sessionUser(token: String): JSONObject? {
        if (token.isBlank()) return null
        val now = System.currentTimeMillis()
        return readableDatabase.rawQuery(
            "SELECT u.id, u.username, u.created_at FROM _lh_sessions s JOIN _lh_users u ON u.id=s.user_id WHERE s.token=? AND s.expires_at>? AND u.active=1 LIMIT 1",
            arrayOf(token, now.toString())
        ).use {
            if (!it.moveToFirst()) null
            else JSONObject().put("id", it.getLong(0)).put("username", it.getString(1))
                .put("createdAt", it.getLong(2))
        }
    }

    private fun createSession(userId: Long, username: String): JSONObject {
        val token = randomToken()
        val values = ContentValues().apply {
            put("token", token); put("user_id", userId)
            put("expires_at", System.currentTimeMillis() + 7L * 24L * 60L * 60L * 1000L)
        }
        writableDatabase.insertOrThrow("_lh_sessions", null, values)
        return JSONObject().put("ok", true).put("sessionToken", token)
            .put("user", JSONObject().put("id", userId).put("username", username))
    }

    fun userCount(): Long = scalarLong("SELECT COUNT(*) FROM _lh_users")
    
    fun stats(): JSONObject {
        val db = readableDatabase
        val fileSize = appContext.getDatabasePath(databaseName()).length()
        val storageCount = scalarLong("SELECT COUNT(*) FROM _lh_storage")
        val storageBytes = scalarLong("SELECT COALESCE(SUM(size),0) FROM _lh_storage")
        return JSONObject()
            .put("tables", listTables().length())
            .put("users", userCount())
            .put("queries", statValue("queries"))
            .put("apiRequests", statValue("api_requests"))
            .put("storageFiles", storageCount)
            .put("storageBytes", storageBytes)
            .put("databaseBytes", fileSize)
            .put("apiTokens", scalarLong("SELECT COUNT(*) FROM _lh_api_tokens"))
    }

    fun recordApiRequest() = incrementStat(writableDatabase, "api_requests")

    fun storeFile(name: String, mimeType: String, bytes: ByteArray): JSONObject {
        require(bytes.size <= 5 * 1024 * 1024) { "Cada archivo puede ocupar como máximo 5 MB." }
        val cleanName = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(100)
        require(cleanName.isNotBlank() && !cleanName.startsWith(".")) { "Nombre de archivo no válido." }
        val directory = storageDirectory()
        if (!directory.exists()) directory.mkdirs()
        val target = File(directory, cleanName)
        FileOutputStream(target).use { it.write(bytes) }
        val values = ContentValues().apply {
            put("name", cleanName); put("mime_type", mimeType.take(120))
            put("size", bytes.size.toLong()); put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("_lh_storage", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        return JSONObject().put("name", cleanName).put("size", bytes.size)
    }

    fun storedFile(name: String): File? {
        val cleanName = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val exists = readableDatabase.rawQuery(
            "SELECT 1 FROM _lh_storage WHERE name=? LIMIT 1", arrayOf(cleanName)
        ).use { it.moveToFirst() }
        val file = File(storageDirectory(), cleanName)
        return if (exists && file.isFile) file else null
    }

    fun storedMimeType(name: String): String =
        readableDatabase.rawQuery("SELECT mime_type FROM _lh_storage WHERE name=?", arrayOf(name)).use {
            if (it.moveToFirst()) it.getString(0) else "application/octet-stream"
        }

    fun storedFiles(): JSONArray {
        val result = JSONArray()
        readableDatabase.rawQuery("SELECT name, mime_type, size, created_at FROM _lh_storage ORDER BY name", null).use {
            while (it.moveToNext()) result.put(JSONObject().put("name", it.getString(0))
                .put("mimeType", it.getString(1)).put("size", it.getLong(2)).put("createdAt", it.getLong(3)))
        }
        return result
    }

    fun deleteStoredFile(name: String): Boolean {
        val cleanName = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val deleted = writableDatabase.delete("_lh_storage", "name=?", arrayOf(cleanName)) > 0
        File(storageDirectory(), cleanName).delete()
        return deleted
    }

    private fun storageDirectory(): File =
        File(File(appContext.filesDir, "localhostqr-projects"), safeProjectId).resolve("storage")

    private fun databaseName(): String =
        "localhostqr_" + safeProjectId + ".db"

    private fun isSafeUserTable(table: String): Boolean =
        table.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,62}")) && !table.startsWith("_lh_", true)

    private fun cursorValue(cursor: Cursor, index: Int): Any {
        return when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
            Cursor.FIELD_TYPE_BLOB -> Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP)
            else -> cursor.getString(index) ?: JSONObject.NULL
        }
    }

    private fun passwordHash(password: String, salt: ByteArray): String {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            spec.clearPassword()
        }
    }

    private fun randomToken(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun incrementStat(db: SQLiteDatabase, key: String) {
        val exists = db.rawQuery("SELECT 1 FROM _lh_stats WHERE key=? LIMIT 1", arrayOf(key)).use {
            it.moveToFirst()
        }
        if (exists) {
            db.execSQL("UPDATE _lh_stats SET value=value+1 WHERE key=?", arrayOf(key))
        } else {
            val initial = ContentValues().apply { put("key", key); put("value", 1) }
            db.insertWithOnConflict("_lh_stats", null, initial, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun statValue(key: String): Long = scalarLong(
        "SELECT COALESCE((SELECT value FROM _lh_stats WHERE key=?),0)",
        arrayOf(key)
    )

    private fun scalarLong(sql: String, args: Array<String> = emptyArray()): Long =
        readableDatabase.rawQuery(sql, args).use { if (it.moveToFirst()) it.getLong(0) else 0L }
}