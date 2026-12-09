package cn.shiyi.memory.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import kotlin.math.ceil
import kotlin.math.roundToInt

class OcrEngine(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private val detector = lazy { LocalModels.open(app, "ocr/ch_PP-OCRv4_det_infer.onnx") }
    private val recognizer = lazy { LocalModels.open(app, "ocr/ch_PP-OCRv4_rec_infer.onnx") }
    private val direction = lazy { LocalModels.open(app, "ocr/ch_ppocr_mobile_v2.0_cls_infer.onnx") }
    private val dictionary by lazy {
        // 字典逐行对应编号 1 起，编号 0 是空白，末尾额外加一个空格。
        listOf("") + app.assets.open("ocr/字典.txt").bufferedReader().use { it.readLines() } + " "
    }

    fun recognize(bitmap: Bitmap): String = try {
        recognizeImage(bitmap)
    } catch (_: Exception) {
        ""
    } catch (_: LinkageError) {
        ""
    }

    private fun recognizeImage(bitmap: Bitmap): String {
        val scale = minOf(1.0, 960.0 / maxOf(bitmap.width, bitmap.height))
        fun aligned(size: Int) = ((size * scale / 32).roundToInt() * 32).coerceIn(32, 960)
        val width = aligned(bitmap.width)
        val height = aligned(bitmap.height)
        val fittedWidth = (bitmap.width * scale).roundToInt().coerceIn(1, width)
        val fittedHeight = (bitmap.height * scale).roundToInt().coerceIn(1, height)
        val map = LocalModels.floats(detector.value,
            pixels(bitmap, fittedWidth, fittedHeight, width, height, true),
            1, 3, height.toLong(), width.toLong())
        val mapWidth = map.shape.last().toInt()
        val mapHeight = map.shape[map.shape.size - 2].toInt()
        return readingOrder(boxes(map.values, mapWidth, mapHeight)).mapNotNull { box ->
            val left = (box.left.toDouble() / fittedWidth * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
            val top = (box.top.toDouble() / fittedHeight * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
            val right = ceil(box.right.toDouble() / fittedWidth * bitmap.width).toInt().coerceIn(left + 1, bitmap.width)
            val bottom = ceil(box.bottom.toDouble() / fittedHeight * bitmap.height).toInt().coerceIn(top + 1, bitmap.height)
            if (box.left >= fittedWidth || box.top >= fittedHeight) return@mapNotNull null
            val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
            try {
                recognizeLine(crop).takeIf(String::isNotBlank)
            } finally {
                if (crop !== bitmap) crop.recycle()
            }
        }.joinToString("\n")
    }

    private fun readingOrder(boxes: List<Rect>): List<Rect> {
        val lines = mutableListOf<MutableList<Rect>>()
        for (box in boxes.sortedBy { it.centerY() }) {
            val line = lines.lastOrNull()?.takeIf {
                val first = it.first()
                box.centerY() - first.centerY() <= minOf(box.height(), first.height()) / 2
            }
            if (line == null) lines.add(mutableListOf(box)) else line.add(box)
        }
        return lines.flatMap { line -> line.sortedBy { it.left } }
    }

    private fun recognizeLine(crop: Bitmap): String {
        val classWidth = ceil(48.0 * crop.width / crop.height).toInt().coerceIn(1, 192)
        val classes = LocalModels.floats(direction.value, pixels(crop, classWidth, 48, 192, 48), 1, 3, 48, 192)
        val line = if (classes.values.getOrElse(1) { 0f } > .9f) {
            Bitmap.createBitmap(crop, 0, 0, crop.width, crop.height, Matrix().apply { setRotate(180f) }, true)
        } else crop
        try {
            val width = ceil(48.0 * line.width / line.height).toInt().coerceIn(8, 1536)
            val padded = ((width + 7) / 8 * 8).coerceAtLeast(320)
            val output = LocalModels.floats(recognizer.value, pixels(line, width, 48, padded, 48),
                1, 3, 48, padded.toLong())
            val count = output.shape.last().toInt()
            check(count == dictionary.size) { "文字识别字典与模型不匹配" }
            return buildString {
                var previous = 0
                for (offset in output.values.indices step count) {
                    var best = 0
                    for (index in 1 until count) {
                        if (output.values[offset + index] > output.values[offset + best]) best = index
                    }
                    if (best != 0 && best != previous) append(dictionary[best])
                    previous = best
                }
            }
        } finally {
            if (line !== crop) line.recycle()
        }
    }

    private fun pixels(bitmap: Bitmap, w: Int, h: Int, width: Int, height: Int, detection: Boolean = false): FloatArray {
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val argb = IntArray(w * h)
        try {
            scaled.getPixels(argb, 0, w, 0, 0, w, h)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        val values = FloatArray(3 * width * height)
        val means = if (detection) floatArrayOf(.485f, .456f, .406f) else floatArrayOf(.5f, .5f, .5f)
        val deviations = if (detection) floatArrayOf(.229f, .224f, .225f) else floatArrayOf(.5f, .5f, .5f)
        for (channel in 0..2) {
            val shift = channel * 8
            for (y in 0 until h) for (x in 0 until w) {
                val value = (argb[y * w + x] shr shift and 255) / 255f
                values[(channel * height + y) * width + x] = (value - means[channel]) / deviations[channel]
            }
        }
        return values
    }

    private fun boxes(values: FloatArray, width: Int, height: Int): List<Rect> {
        val visited = BooleanArray(width * height)
        val queue = IntArray(visited.size)
        val result = mutableListOf<Rect>()
        for (start in visited.indices) {
            if (visited[start] || values[start] < .3f) continue
            var tail = 0
            fun enqueue(index: Int) {
                if (!visited[index] && values[index] >= .3f) {
                    visited[index] = true
                    queue[tail++] = index
                }
            }
            enqueue(start)
            var head = 0
            val bounds = Rect(start % width, start / width, start % width + 1, start / width + 1)
            var confidence = 0f
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                bounds.union(x, y, x + 1, y + 1)
                confidence += values[index]
                if (x > 0) enqueue(index - 1)
                if (x + 1 < width) enqueue(index + 1)
                if (y > 0) enqueue(index - width)
                if (y + 1 < height) enqueue(index + width)
            }
            if (tail < 12 || bounds.width() < 4 || bounds.height() < 3 || confidence / tail < .5f) continue
            // 截图以水平文字为主，用带边距的轴对齐框近似倾斜文本轮廓。
            val margin = (minOf(bounds.width(), bounds.height()) * .55f).roundToInt().coerceAtLeast(2)
            bounds.inset(-margin, -margin)
            bounds.intersect(0, 0, width, height)
            result.add(bounds)
        }
        return result
    }

    override fun close() {
        for (session in listOf(detector, recognizer, direction)) {
            if (session.isInitialized()) session.value.close()
        }
    }
}
