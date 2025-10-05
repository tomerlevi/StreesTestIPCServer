package com.example.streestestipcserver.collector

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/* =======================  Disk-backed FIFO store  ======================= */

data class Row(val id: Long, val ts: Long, val data: ByteArray)

class BacklogStore(
    ctx: Context,
    private val maxHours: Long,
    private val maxBytes: Long,
    private val deleteChunk: Int = 500
) {
    private val dbh = BacklogDb(ctx.applicationContext)

    fun enqueue(bytes: ByteArray) {
        val now = System.currentTimeMillis()
        dbh.writableDatabase.use { db ->
            val cv = ContentValues().apply {
                put("ts", now)
                put("data", bytes)
            }
            db.insert("pending", null, cv)
        }
        // best-effort trimming (do size/age outside the insert transaction)
        trimOld()
        trimSize()
    }

    fun fetchBatch(limit: Int): List<Row> {
        val out = ArrayList<Row>(limit)
        dbh.readableDatabase.use { db ->
            db.rawQuery(
                "SELECT _id, ts, data FROM pending ORDER BY _id ASC LIMIT ?",
                arrayOf(limit.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val ts = c.getLong(1)
                    val data = c.getBlob(2)
                    out.add(Row(id, ts, data))
                }
            }
        }
        return out
    }

    fun deleteIds(ids: List<Long>) {
        if (ids.isEmpty()) return
        dbh.writableDatabase.beginTransaction()
        try {
            val db = dbh.writableDatabase
            val stmt = db.compileStatement("DELETE FROM pending WHERE _id=?")
            ids.forEach { id ->
                stmt.bindLong(1, id)
                stmt.executeUpdateDelete()
            }
            dbh.writableDatabase.setTransactionSuccessful()
        } finally {
            dbh.writableDatabase.endTransaction()
        }
    }

    fun trimOld(now: Long = System.currentTimeMillis()) {
        val cutoff = now - maxHours * 3_600_000L
        dbh.writableDatabase.execSQL("DELETE FROM pending WHERE ts < ?", arrayOf(cutoff))
    }

    fun trimSize() {
        var total = totalBytes()
        if (total <= maxBytes) return
        val db = dbh.writableDatabase
        // Delete oldest rows in chunks until under cap
        while (total > maxBytes) {
            db.execSQL(
                "DELETE FROM pending WHERE _id IN (" +
                        "SELECT _id FROM pending ORDER BY _id ASC LIMIT ?" +
                        ")",
                arrayOf(deleteChunk)
            )
            total = totalBytes()
        }
    }

    private fun totalBytes(): Long {
        dbh.readableDatabase.rawQuery(
            "SELECT IFNULL(SUM(LENGTH(data)),0) FROM pending", null
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }
}

private class BacklogDb(ctx: Context) :
    SQLiteOpenHelper(ctx, "collector_backlog.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending(
                _id INTEGER PRIMARY KEY AUTOINCREMENT,
                ts  INTEGER NOT NULL,
                data BLOB NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pending_ts ON pending(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // no-op for now
    }
}