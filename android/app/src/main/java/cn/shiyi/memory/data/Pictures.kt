package cn.shiyi.memory.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import cn.shiyi.memory.core.DecodePlan

object Pictures {
    fun decode(context: Context, uri: Uri, limit: Int): Bitmap? {
        if (limit <= 0) return null
        try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val edge = maxOf(bounds.outWidth, bounds.outHeight)
            if (edge <= 0) return null

            val orientation = try {
                resolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                    )
                }
            } catch (_: Throwable) {
                null
            }

            for (fallbackLimit in DecodePlan.fallbackLimits()) {
                var decoded: Bitmap? = null
                try {
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = DecodePlan.sampleSizeFor(edge, minOf(limit, fallbackLimit))
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val bitmap = resolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options).also { decoded = it }
                    } ?: continue
                    val matrix = orientationMatrix(orientation)
                    if (matrix == null) {
                        decoded = null
                        return bitmap
                    }
                    val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                    if (oriented === bitmap) decoded = null
                    return oriented
                } catch (_: Throwable) {
                    // 当前档失败，释放已解码的位图后再尝试下一档。
                } finally {
                    decoded?.recycle()
                }
            }
        } catch (_: Throwable) {
            // 无法读取尺寸或初始化解码时，由调用方显示失败状态。
        }
        return null
    }

    private fun orientationMatrix(orientation: Int?): Matrix? = when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Matrix().apply { setScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_180 -> Matrix().apply { setRotate(180f) }
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> Matrix().apply { setScale(1f, -1f) }
        ExifInterface.ORIENTATION_TRANSPOSE -> Matrix().apply {
            setRotate(90f)
            postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> Matrix().apply { setRotate(90f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> Matrix().apply {
            setRotate(90f)
            postScale(1f, -1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> Matrix().apply { setRotate(270f) }
        else -> null
    }
}
