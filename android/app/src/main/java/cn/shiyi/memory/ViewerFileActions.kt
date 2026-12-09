package cn.shiyi.memory

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

internal object ViewerFileActions {
    private const val ALBUM = "拾忆"
    private const val ALBUM_PATH = "Pictures/拾忆"

    fun saveCopy(context: Context, source: Uri, name: String): String {
        val filename = name.substringAfterLast('/').substringAfterLast('\\').trim()
            .takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "图片"
        return if (Build.VERSION.SDK_INT >= 29) {
            saveToAlbum(context, source, filename)
        } else {
            saveToAppPictures(context, source, filename)
        }
    }

    private fun saveToAlbum(context: Context, source: Uri, filename: String): String {
        val resolver = context.contentResolver
        val extension = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val mime = resolver.getType(source)?.takeIf { it.startsWith("image/") && it != "image/*" }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                ?.takeIf { it.startsWith("image/") }
            ?: "image/*"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$ALBUM_PATH/")
            put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val destination = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法在相册中创建副本")
        try {
            val actualName = resolver.query(
                destination, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null } ?: filename
            val output = resolver.openOutputStream(destination)
                ?: throw IOException("无法写入相册")
            copyBytes(context, source, output)
            // 写完才公开，避免相册看到不完整的图片。
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(destination, ready, null, null) <= 0) {
                throw IOException("无法将副本发布到相册")
            }
            return "$ALBUM_PATH/$actualName"
        } catch (failure: Throwable) {
            runCatching { resolver.delete(destination, null, null) }
            throw failure
        }
    }

    private fun saveToAppPictures(context: Context, source: Uri, filename: String): String {
        val pictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: throw IOException("应用图片目录不可用")
        val folder = File(pictures, ALBUM)
        if (!folder.mkdirs() && !folder.isDirectory) throw IOException("无法创建应用图片目录")

        val dot = filename.lastIndexOf('.')
        val stem = if (dot > 0) filename.substring(0, dot) else filename
        val extension = if (dot > 0) filename.substring(dot) else ""
        var destination = File(folder, filename)
        var suffix = 1
        while (!destination.createNewFile()) {
            destination = File(folder, "$stem (${suffix++})$extension")
        }
        try {
            copyBytes(context, source, destination.outputStream())
            return destination.absolutePath
        } catch (failure: Throwable) {
            runCatching { destination.delete() }
            throw failure
        }
    }

    private fun copyBytes(context: Context, source: Uri, output: OutputStream) {
        output.use { target ->
            val input = context.contentResolver.openInputStream(source)
                ?: throw IOException("无法读取原图")
            input.use { it.copyTo(target) }
        }
    }

    fun shareIntent(context: Context, source: Uri): Intent {
        val uri = grantableUri(context, source)
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("图片", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun openIntent(context: Context, source: Uri): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(grantableUri(context, source), "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    private fun grantableUri(context: Context, source: Uri): Uri = when (source.scheme) {
        "content" -> source
        "file" -> FileProvider.getUriForFile(
            context, "cn.shiyi.memory.fileprovider",
            File(source.path ?: throw IOException("图片路径缺失")),
        )
        else -> throw IOException("无法识别图片地址")
    }
}
