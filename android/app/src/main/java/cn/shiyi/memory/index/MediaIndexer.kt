package cn.shiyi.memory.index

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import cn.shiyi.memory.data.IndexDb
import cn.shiyi.memory.data.MediaItem
import cn.shiyi.memory.data.Pictures
import cn.shiyi.memory.model.ClipEncoder
import cn.shiyi.memory.model.LocalModels
import cn.shiyi.memory.model.OcrEngine
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MediaIndexer(private val context: Context) {
    data class Progress(val total: Int, val completed: Int, val name: String)

    suspend fun scan(report: suspend (Progress) -> Unit): Int = lock.withLock {
        val db = IndexDb.get(context)
        val gallery = if (canReadGallery(context)) gallery() else null
        val items = samples() + gallery.orEmpty()
        val pending = db.pending(items)
        var failures = 0
        OcrEngine(context).use { ocr ->
            items.forEachIndexed { index, item ->
                currentCoroutineContext().ensureActive()
                if (item.id !in pending) return@forEachIndexed
                report(Progress(items.size, index, item.name))
                val bitmap = try {
                    Pictures.decode(context, Uri.parse(item.uri), 1280)
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
                if (bitmap == null) {
                    failures++
                    return@forEachIndexed
                }
                try {
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val text = ocr.recognize(bitmap)
                    currentCoroutineContext().ensureActive()
                    val vector = ClipEncoder.get(context).encodeImage(pixels, bitmap.width, bitmap.height)
                    db.upsert(item, text, vector)
                } finally {
                    bitmap.recycle()
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (gallery != null && canReadGallery(context)) db.deleteAbsent(gallery.mapTo(hashSetOf()) { it.id })
        report(Progress(items.size, items.size, ""))
        failures
    }

    fun galleryCount(): Int? {
        if (!canReadGallery(context)) return null
        return context.contentResolver.query(collection, arrayOf(Media._ID), null, null, null)?.use { it.count }
    }

    private val collection
        get() = if (Build.VERSION.SDK_INT >= 29) Media.getContentUri(MediaStoreVolume) else Media.EXTERNAL_CONTENT_URI

    private fun gallery(): List<MediaItem> {
        val projection = arrayOf(Media._ID, Media.DISPLAY_NAME, Media.BUCKET_DISPLAY_NAME, Media.DATE_TAKEN,
            Media.DATE_MODIFIED, Media.SIZE, if (Build.VERSION.SDK_INT >= 29) Media.RELATIVE_PATH else Media.DATA)
        val rows: List<MediaItem> = context.contentResolver.query(collection, projection, null, null, null)?.use { cursor ->
            buildList<MediaItem> {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    add(MediaItem(id, ContentUris.withAppendedId(collection, id).toString(),
                        cursor.getString(1) ?: "相册图片", cursor.getString(2) ?: "相册",
                        cursor.getString(6).orEmpty(), cursor.getLong(3), cursor.getLong(4) * 1000,
                        cursor.getLong(5), 0))
                }
            }
        } ?: error("暂时无法读取相册")
        return rows.sortedWith(compareByDescending<MediaItem> { it.screenshot }.thenByDescending { it.date })
    }

    suspend fun removeSamples() = lock.withLock {
        val directory = File(context.filesDir, "sample")
        if (directory.exists()) check(directory.deleteRecursively()) { "无法删除示例图片副本" }
        IndexDb.get(context).deleteSamples()
        check(settings.edit().putBoolean(SAMPLES_REMOVED, true).commit()) { "无法保存示例相册设置" }
    }

    private val settings get() = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun samples(): List<MediaItem> {
        if (settings.getBoolean(SAMPLES_REMOVED, false)) return emptyList()
        return context.assets.list("sample").orEmpty().sorted().map { name ->
            val image = LocalModels.file(context, "sample/$name")
            val hash = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8))
            val id = ByteBuffer.wrap(hash).long or Long.MIN_VALUE
            MediaItem(id, Uri.fromFile(image).toString(), name, "示例相册", "", 0, image.lastModified(), image.length(), 1)
        }
    }

    companion object {
        const val SAMPLES_REMOVED = "samples_removed"
        private val lock = Mutex()
        private const val MediaStoreVolume = "external"
        fun permission(): String = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
            else Manifest.permission.READ_EXTERNAL_STORAGE

        fun canReadGallery(context: Context) =
            context.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED
    }
}
