package com.afarmessage.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.model.ErrorCodes
import com.afarmessage.app.service.AppLogger
import java.util.UUID

data class RetryTaskRecord(
    val id: String = UUID.randomUUID().toString().take(10),
    val channelId: String,
    val channelName: String,
    val title: String,
    val body: String,
    val attempts: Int = 0,
    val nextRetryAt: Long = System.currentTimeMillis() + 30_000L,
    val lastError: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Lightweight pure-Android SQLite store for execution logs and offline channel retry queue.
 * Zero native/KSP overhead, supports thousands of rows, error-code filtering, pagination & auto-pruning.
 */
class AfarDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS logs (
                id TEXT PRIMARY KEY,
                timestamp INTEGER NOT NULL,
                category TEXT NOT NULL,
                title TEXT NOT NULL,
                detail TEXT NOT NULL,
                success INTEGER NOT NULL,
                raw_message TEXT NOT NULL,
                error_code TEXT NOT NULL DEFAULT '',
                trace_json TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_ts ON logs(timestamp DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_code ON logs(error_code)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS retry_queue (
                id TEXT PRIMARY KEY,
                channel_id TEXT NOT NULL,
                channel_name TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                next_retry_at INTEGER NOT NULL,
                last_error TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_retry_due ON retry_queue(next_retry_at ASC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    fun insertLog(entry: LogEntry) {
        runCatching {
            val cv = ContentValues().apply {
                put("id", entry.id)
                put("timestamp", entry.timestamp)
                put("category", entry.category)
                put("title", entry.title)
                put("detail", entry.detail)
                put("success", if (entry.success) 1 else 0)
                put("raw_message", entry.rawMessage)
                put("error_code", entry.errorCode)
                put("trace_json", entry.traceJson)
            }
            writableDatabase.insertWithOnConflict("logs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            // Keep most recent MAX_LOG_ROWS (2000) rows automatically
            writableDatabase.execSQL(
                "DELETE FROM logs WHERE id NOT IN (SELECT id FROM logs ORDER BY timestamp DESC LIMIT $MAX_LOG_ROWS)"
            )
        }.onFailure {
            AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "insertLog failed", it)
        }
    }

    fun queryLogs(limit: Int = 300, offset: Int = 0, errorCodeQuery: String = ""): List<LogEntry> {
        val out = mutableListOf<LogEntry>()
        runCatching {
            val where = if (errorCodeQuery.isNotBlank()) "WHERE error_code LIKE ? OR title LIKE ? OR detail LIKE ?" else ""
            val args = if (errorCodeQuery.isNotBlank()) {
                val like = "%$errorCodeQuery%"
                arrayOf(like, like, like)
            } else null
            readableDatabase.rawQuery(
                "SELECT id, timestamp, category, title, detail, success, raw_message, error_code, trace_json FROM logs $where ORDER BY timestamp DESC LIMIT $limit OFFSET $offset",
                args
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        LogEntry(
                            id = c.getString(0),
                            timestamp = c.getLong(1),
                            category = c.getString(2),
                            title = c.getString(3),
                            detail = c.getString(4),
                            success = c.getInt(5) == 1,
                            rawMessage = c.getString(6),
                            errorCode = c.getString(7).orEmpty(),
                            traceJson = c.getString(8).orEmpty()
                        )
                    )
                }
            }
        }.onFailure {
            AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "queryLogs failed", it)
        }
        return out
    }

    fun deleteLogsByIds(ids: Collection<String>) {
        if (ids.isEmpty()) return
        runCatching {
            val placeholders = ids.joinToString(",") { "?" }
            writableDatabase.execSQL("DELETE FROM logs WHERE id IN ($placeholders)", ids.toTypedArray())
        }.onFailure {
            AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "deleteLogsByIds failed", it)
        }
    }

    fun clearAllLogs() {
        runCatching { writableDatabase.delete("logs", null, null) }
            .onFailure { AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "clearAllLogs failed", it) }
    }

    // ==================== Offline Retry Queue ====================

    fun enqueueRetry(task: RetryTaskRecord) {
        runCatching {
            val cv = ContentValues().apply {
                put("id", task.id)
                put("channel_id", task.channelId)
                put("channel_name", task.channelName)
                put("title", task.title)
                put("body", task.body)
                put("attempts", task.attempts)
                put("next_retry_at", task.nextRetryAt)
                put("last_error", task.lastError)
                put("created_at", task.createdAt)
            }
            writableDatabase.insertWithOnConflict("retry_queue", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            // Bound queue size to 200 items
            writableDatabase.execSQL(
                "DELETE FROM retry_queue WHERE id NOT IN (SELECT id FROM retry_queue ORDER BY created_at DESC LIMIT 200)"
            )
        }.onFailure {
            AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "enqueueRetry failed", it)
        }
    }

    fun queryDueRetries(nowMs: Long = System.currentTimeMillis(), includeAll: Boolean = false): List<RetryTaskRecord> {
        val out = mutableListOf<RetryTaskRecord>()
        runCatching {
            val sql = if (includeAll) {
                "SELECT id, channel_id, channel_name, title, body, attempts, next_retry_at, last_error, created_at FROM retry_queue ORDER BY created_at ASC LIMIT 30"
            } else {
                "SELECT id, channel_id, channel_name, title, body, attempts, next_retry_at, last_error, created_at FROM retry_queue WHERE next_retry_at <= ? ORDER BY next_retry_at ASC LIMIT 20"
            }
            val args = if (includeAll) null else arrayOf(nowMs.toString())
            readableDatabase.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        RetryTaskRecord(
                            id = c.getString(0),
                            channelId = c.getString(1),
                            channelName = c.getString(2),
                            title = c.getString(3),
                            body = c.getString(4),
                            attempts = c.getInt(5),
                            nextRetryAt = c.getLong(6),
                            lastError = c.getString(7).orEmpty(),
                            createdAt = c.getLong(8)
                        )
                    )
                }
            }
        }.onFailure {
            AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "queryDueRetries failed", it)
        }
        return out
    }

    fun updateRetryAttempt(id: String, attempts: Int, nextRetryAt: Long, lastError: String) {
        runCatching {
            val cv = ContentValues().apply {
                put("attempts", attempts)
                put("next_retry_at", nextRetryAt)
                put("last_error", lastError)
            }
            writableDatabase.update("retry_queue", cv, "id = ?", arrayOf(id))
        }.onFailure {
            AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "updateRetryAttempt failed", it)
        }
    }

    fun removeRetry(id: String) {
        runCatching { writableDatabase.delete("retry_queue", "id = ?", arrayOf(id)) }
            .onFailure { AppLogger.error("AfarDatabase", ErrorCodes.E8002_DB_IO_FAIL, "removeRetry failed", it) }
    }

    companion object {
        private const val DB_NAME = "afarmessage_store.db"
        private const val DB_VERSION = 1
        private const val MAX_LOG_ROWS = 2000

        // Exponential backoff schedule: 30s -> 2m -> 10m -> 30m -> 30m (max 5 attempts)
        val BACKOFF_MS = longArrayOf(30_000L, 120_000L, 600_000L, 1_800_000L, 1_800_000L)
        const val MAX_RETRY_ATTEMPTS = 5
    }
}
