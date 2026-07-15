package com.local.photosorter

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri

class MediaDb(context: Context) : SQLiteOpenHelper(context, "photo_sorter.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE media(
                id INTEGER PRIMARY KEY,
                uri TEXT NOT NULL,
                name TEXT NOT NULL,
                mime TEXT NOT NULL,
                path TEXT NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                size INTEGER NOT NULL,
                duration INTEGER NOT NULL,
                taken_at INTEGER NOT NULL,
                scanned INTEGER NOT NULL DEFAULT 0,
                scan_version INTEGER NOT NULL DEFAULT 0,
                category TEXT NOT NULL DEFAULT '',
                suggestion TEXT NOT NULL DEFAULT '保留',
                risk INTEGER NOT NULL DEFAULT 0,
                hash INTEGER,
                blur REAL,
                secure_text TEXT,
                locked INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )""".trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_media_category ON media(category)")
        db.execSQL("CREATE INDEX idx_media_suggestion ON media(suggestion)")
        db.execSQL("CREATE INDEX idx_media_hash ON media(hash)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE media ADD COLUMN scan_version INTEGER NOT NULL DEFAULT 0")
            // Recognition rules changed substantially; existing rows must be classified again.
            db.execSQL("UPDATE media SET scanned=0,suggestion='保留',risk=0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE media ADD COLUMN locked INTEGER NOT NULL DEFAULT 0")
        }
    }

    fun needsScan(item: MediaItem): Boolean {
        readableDatabase.rawQuery("SELECT size,taken_at,scanned,scan_version FROM media WHERE id=?", arrayOf(item.id.toString())).use { c ->
            if (!c.moveToFirst()) return true
            return c.getLong(0) != item.size || c.getLong(1) != item.takenAt || c.getInt(2) == 0 ||
                c.getInt(3) != Classifier.VERSION
        }
    }

    fun register(item: MediaItem) {
        val v = ContentValues().apply {
            put("id", item.id); put("uri", item.uri.toString()); put("name", item.name)
            put("mime", item.mime); put("path", item.path); put("width", item.width); put("height", item.height)
            put("size", item.size); put("duration", item.duration); put("taken_at", item.takenAt)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("media", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun save(item: MediaItem, result: ScanResult) {
        val v = ContentValues().apply {
            put("uri", item.uri.toString()); put("name", item.name); put("mime", item.mime); put("path", item.path)
            put("width", item.width); put("height", item.height); put("size", item.size); put("duration", item.duration)
            put("taken_at", item.takenAt); put("scanned", 1); put("scan_version", Classifier.VERSION)
            put("category", result.category)
            put("suggestion", result.suggestion); put("risk", result.risk); put("blur", result.blur)
            put("secure_text", result.encryptedText); put("updated_at", System.currentTimeMillis())
            result.hash?.let { put("hash", it) }
        }
        writableDatabase.update("media", v, "id=?", arrayOf(item.id.toString()))
    }

    fun markDuplicates() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Keep the oldest/largest representative; only exact dHash matches are auto-grouped in v1.
            db.rawQuery(
                """SELECT hash,width,height FROM media WHERE hash IS NOT NULL AND scanned=1
                   GROUP BY hash,width,height HAVING COUNT(*) > 1""".trimIndent(), null,
            ).use { hashes ->
                while (hashes.moveToNext()) {
                    val h = hashes.getLong(0)
                    val width = hashes.getInt(1)
                    val height = hashes.getInt(2)
                    db.rawQuery(
                        "SELECT id,category,locked FROM media WHERE hash=? AND width=? AND height=? ORDER BY size DESC,taken_at ASC",
                        arrayOf(h.toString(), width.toString(), height.toString()),
                    ).use { rows ->
                        var keepFirst = true
                        while (rows.moveToNext()) {
                            if (keepFirst) { keepFirst = false; continue }
                            if (Categories.isProtected(rows.getString(1)) || rows.getInt(2) == 1) continue
                            val v = ContentValues().apply {
                                put("suggestion", Suggestions.DUPLICATE)
                                put("risk", 1)
                            }
                            db.update("media", v, "id=?", arrayOf(rows.getLong(0).toString()))
                        }
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun dashboard(): Dashboard {
        val db = readableDatabase
        fun scalar(sql: String): Long = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getLong(0) else 0 }
        val categories = mutableListOf<Pair<String, Int>>()
        db.rawQuery(
            "SELECT category,COUNT(*) n FROM media WHERE scanned=1 GROUP BY category ORDER BY n DESC", null,
        ).use { c -> while (c.moveToNext()) categories += c.getString(0) to c.getInt(1) }
        return Dashboard(
            total = scalar("SELECT COUNT(*) FROM media").toInt(),
            scanned = scalar("SELECT COUNT(*) FROM media WHERE scanned=1").toInt(),
            reclaimBytes = scalar("SELECT COALESCE(SUM(size),0) FROM media WHERE suggestion!='保留' AND locked=0"),
            suggestions = scalar("SELECT COUNT(*) FROM media WHERE suggestion!='保留' AND locked=0").toInt(),
            categories = categories,
        )
    }

    fun rows(category: String? = null, suggestionsOnly: Boolean = false, limit: Int = 500): List<GalleryRow> {
        val where = mutableListOf("scanned=1")
        val args = mutableListOf<String>()
        if (category != null) { where += "category=?"; args += category }
        if (suggestionsOnly) where += "suggestion!='保留' AND locked=0"
        val out = mutableListOf<GalleryRow>()
        readableDatabase.rawQuery(
            """SELECT id,uri,name,category,suggestion,risk,size,taken_at,locked FROM media
               WHERE ${where.joinToString(" AND ")} ORDER BY risk ASC,taken_at DESC LIMIT $limit""".trimIndent(),
            args.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) out += GalleryRow(
                c.getLong(0), Uri.parse(c.getString(1)), c.getString(2), c.getString(3), c.getString(4),
                c.getInt(5), c.getLong(6), c.getLong(7), c.getInt(8) == 1,
            )
        }
        return out
    }

    fun ocrText(id: Long): String {
        readableDatabase.rawQuery("SELECT secure_text FROM media WHERE id=?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst() || c.isNull(0)) return ""
            return SecureText.decrypt(c.getString(0))
        }
    }

    fun remove(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        writableDatabase.delete("media", "id IN (${ids.joinToString { "?" }})", ids.map(Long::toString).toTypedArray())
    }

    fun setLocked(ids: Collection<Long>, locked: Boolean) {
        if (ids.isEmpty()) return
        val values = ContentValues().apply { put("locked", if (locked) 1 else 0) }
        writableDatabase.update(
            "media", values, "id IN (${ids.joinToString { "?" }})", ids.map(Long::toString).toTypedArray(),
        )
    }
}
