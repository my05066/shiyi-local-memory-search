package cn.shiyi.memory.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import cn.shiyi.memory.core.EmbeddingMath
import cn.shiyi.memory.core.SearchFusion
import java.time.Instant

data class MediaItem(
    val id: Long, val uri: String, val name: String, val album: String,
    val path: String, val taken: Long, val modified: Long, val size: Long, val source: Int
) {
    val date get() = if (taken > 0) taken else modified
    val screenshot get() = "$album/$path".let { "截图" in it || it.contains("screenshot", ignoreCase = true) }
}

data class SearchItem(val media: MediaItem, val candidate: SearchFusion.Candidate)

class IndexDb private constructor(context: Context) : SQLiteOpenHelper(context, "shiyi.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE media_items(
                media_id INTEGER PRIMARY KEY, uri TEXT NOT NULL, display_name TEXT NOT NULL,
                album TEXT NOT NULL, relative_path TEXT NOT NULL, date_taken INTEGER NOT NULL,
                date_modified INTEGER NOT NULL, size_bytes INTEGER NOT NULL, ocr_text TEXT NOT NULL,
                embedding BLOB NOT NULL, indexed_at INTEGER NOT NULL, source INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX media_source ON media_items(source)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun upsert(item: MediaItem, ocr: String, vector: FloatArray) {
        val values = ContentValues().apply {
            put("media_id", item.id)
            put("uri", item.uri)
            put("display_name", item.name)
            put("album", item.album)
            put("relative_path", item.path)
            put("date_taken", item.taken)
            put("date_modified", item.modified)
            put("size_bytes", item.size)
            put("ocr_text", ocr)
            put("embedding", EmbeddingMath.toBytes(vector))
            put("indexed_at", System.currentTimeMillis())
            put("source", item.source)
        }
        check(writableDatabase.insertWithOnConflict("media_items", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "无法保存图片索引"
        }
    }

    fun delete(id: Long) {
        writableDatabase.delete("media_items", "media_id=?", arrayOf(id.toString()))
    }

    fun deleteSamples() {
        writableDatabase.delete("media_items", "source=1", null)
    }

    fun deleteAbsent(ids: Set<Long>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.rawQuery("SELECT media_id FROM media_items WHERE source=0", null).use { cursor ->
                val missing = buildList { while (cursor.moveToNext()) if (cursor.getLong(0) !in ids) add(cursor.getLong(0)) }
                missing.forEach(::delete)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun pending(items: List<MediaItem>): Set<Long> {
        val stored = readableDatabase.rawQuery("SELECT media_id,date_modified,size_bytes FROM media_items", null)
            .use { cursor ->
                buildMap { while (cursor.moveToNext()) put(cursor.getLong(0), cursor.getLong(1) to cursor.getLong(2)) }
            }
        return items.filter { stored[it.id] != (it.modified to it.size) }.mapTo(hashSetOf()) { it.id }
    }

    fun count(includeGallery: Boolean): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM media_items" + if (includeGallery) "" else " WHERE source=1", null
    ).use { it.moveToFirst(); it.getInt(0) }

    fun searchItems(includeGallery: Boolean): List<SearchItem> = readableDatabase.rawQuery(
        """SELECT media_id,uri,display_name,album,relative_path,date_taken,date_modified,
            size_bytes,source,ocr_text,embedding FROM media_items""" +
            if (includeGallery) "" else " WHERE source=1", null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val media = MediaItem(cursor.getLong(0), cursor.getString(1), cursor.getString(2),
                    cursor.getString(3), cursor.getString(4), cursor.getLong(5), cursor.getLong(6),
                    cursor.getLong(7), cursor.getInt(8))
                add(SearchItem(media, SearchFusion.Candidate(media.id.toString(), media.name,
                    Instant.ofEpochMilli(media.date), body = cursor.getString(9),
                    embedding = EmbeddingMath.fromBytes(cursor.getBlob(10)))))
            }
        }
    }

    companion object {
        private var instance: IndexDb? = null

        @Synchronized
        fun get(context: Context): IndexDb = instance ?: IndexDb(context.applicationContext).also { instance = it }
    }
}
