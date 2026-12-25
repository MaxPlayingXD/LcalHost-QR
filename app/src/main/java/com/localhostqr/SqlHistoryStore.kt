package com.localhostqr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Historial de SQL ejecutado por proyecto (máx. 50 entradas) y utilidades de
 * copia de seguridad de la base .db del proyecto.
 */
object SqlHistoryStore {

    private fun file(context: Context, projectId: String): File {
        val dir = File(context.filesDir, "sql-history").apply { mkdirs() }
        val safe = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(80)
        return File(dir, "$safe.json")
    }

    @Synchronized
    fun record(context: Context, projectId: String, sql: String, ok: Boolean) {
        val clean = sql.trim().take(2000)
        if (clean.isBlank()) return
        try {
            val target = file(context, projectId)
            val array = if (target.isFile) runCatching { JSONArray(target.readText()) }.getOrDefault(JSONArray()) else JSONArray()
            val entry = JSONObject()
                .put("sql", clean)
                .put("ok", ok)
                .put("at", System.currentTimeMillis())
            val filtered = JSONArray()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optString("sql") != clean) filtered.put(item)
            }
            filtered.put(entry)
            val trimmed = JSONArray()
            for (i in (filtered.length() - 50).coerceAtLeast(0) until filtered.length()) {
                trimmed.put(filtered.get(i))
            }
            target.writeText(trimmed.toString(), Charsets.UTF_8)
        } catch (_: Exception) {}
    }

    fun list(context: Context, projectId: String, limit: Int = 12): List<String> {
        return try {
            val target = file(context, projectId)
            if (!target.isFile) return emptyList()
            val array = JSONArray(target.readText())
            val result = mutableListOf<String>()
            for (i in array.length() - 1 downTo 0) {
                val item = array.optJSONObject(i) ?: continue
                result.add(item.optString("sql"))
                if (result.size >= limit) break
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clear(context: Context, projectId: String) {
        runCatching { file(context, projectId).delete() }
    }

    /** Copia la base .db del proyecto al destino (con checkpoint WAL previo). */
    fun exportDatabase(context: Context, projectId: String, destination: java.io.OutputStream): Long {
        val database = ProjectDatabase(context, projectId)
        try {
            database.writableDatabase.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
        } catch (_: Exception) {}
        val safeId = projectId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val dbFile = context.getDatabasePath("localhostqr_$safeId.db")
        var copied = 0L
        if (dbFile.isFile) {
            dbFile.inputStream().buffered().use { input -> copied += input.copyTo(destination) }
        }
        return copied
    }

    /** Volcado SQL completo de las tablas de usuario (esquema + datos). */
    fun sqlDump(context: Context, projectId: String): String {
        val database = ProjectDatabase(context, projectId)
        val builder = StringBuilder()
        builder.append("-- LocalHost QR · volcado SQL · ${System.currentTimeMillis()}\n")
        builder.append("-- Proyecto: $projectId\n\n")
        val tables = database.listTables()
        fun quote(text: String): String = "'" + text.replace("'", "''") + "'"
        for (i in 0 until tables.length()) {
            val table = tables.getString(i)
            val schema = database.runSql("SELECT sql FROM sqlite_master WHERE type='table' AND name=${quote(table)}")
            val createSql = schema.optJSONArray("rows")?.optJSONArray(0)?.optString(0).orEmpty()
            if (createSql.isNotBlank()) builder.append(createSql.trimEnd(';')).append(";\n")
            val rows = database.runSql("SELECT * FROM \"$table\" LIMIT 2000")
            val columns = rows.optJSONArray("columns") ?: JSONArray()
            val data = rows.optJSONArray("rows") ?: JSONArray()
            for (r in 0 until data.length()) {
                val values = data.optJSONArray(r) ?: continue
                val cells = mutableListOf<String>()
                for (c in 0 until columns.length()) {
                    val value = values.opt(c)
                    cells.add(when (value) {
                        null, JSONObject.NULL -> "NULL"
                        is Int, is Long, is Double -> value.toString()
                        is Boolean -> if (value) "1" else "0"
                        else -> quote(value.toString())
                    })
                }
                val names = (0 until columns.length()).joinToString(", ") { "\"${columns.optString(it)}\"" }
                builder.append("INSERT INTO \"$table\" ($names) VALUES (")
                builder.append(cells.joinToString(", "))
                builder.append(");\n")
            }
            builder.append("\n")
        }
        return builder.toString()
    }
}
