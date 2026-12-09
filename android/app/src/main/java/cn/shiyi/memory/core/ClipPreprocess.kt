package cn.shiyi.memory.core

import kotlin.math.roundToInt

object ClipPreprocess {
    const val SIZE = 224
    private val mean = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val deviation = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    fun encode(argb: IntArray, width: Int, height: Int): FloatArray {
        require(width > 0 && height > 0 && width.toLong() * height == argb.size.toLong()) {
            "像素数量与图像尺寸不符"
        }
        val result = FloatArray(3 * SIZE * SIZE)
        // 直接缩放整个画面，以双线性插值近似桌面版的双三次插值。
        val columns = Array(SIZE) { sample(it, width) }
        for (y in 0 until SIZE) {
            val row = sample(y, height)
            for (x in 0 until SIZE) {
                val column = columns[x]
                val topLeft = argb[row.low * width + column.low]
                val topRight = argb[row.low * width + column.high]
                val bottomLeft = argb[row.high * width + column.low]
                val bottomRight = argb[row.high * width + column.high]
                for (channel in 0..2) {
                    val shift = (2 - channel) * 8
                    val top = mix(component(topLeft, shift), component(topRight, shift), column.fraction)
                    val bottom = mix(component(bottomLeft, shift), component(bottomRight, shift), column.fraction)
                    val value = mix(top, bottom, row.fraction).roundToInt() / 255f
                    result[channel * SIZE * SIZE + y * SIZE + x] = (value - mean[channel]) / deviation[channel]
                }
            }
        }
        return result
    }

    private data class Sample(val low: Int, val high: Int, val fraction: Float)

    private fun sample(target: Int, length: Int): Sample {
        val coordinate = ((target + 0.5) * length / SIZE - 0.5).coerceIn(0.0, length - 1.0)
        val low = coordinate.toInt()
        return Sample(low, (low + 1).coerceAtMost(length - 1), (coordinate - low).toFloat())
    }

    private fun component(pixel: Int, shift: Int) = ((pixel ushr shift) and 255).toFloat()

    private fun mix(first: Float, second: Float, fraction: Float) = first + (second - first) * fraction
}
