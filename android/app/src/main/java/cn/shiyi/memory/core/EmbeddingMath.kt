package cn.shiyi.memory.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

object EmbeddingMath {
    fun normalize(vector: FloatArray): FloatArray {
        val norm = sqrt(dot(vector, vector))
        return if (norm == 0.0) vector.copyOf() else FloatArray(vector.size) { (vector[it] / norm).toFloat() }
    }

    fun cosine(first: FloatArray, second: FloatArray): Double {
        require(first.size == second.size) { "向量维度必须一致" }
        val denominator = sqrt(dot(first, first) * dot(second, second))
        return if (denominator == 0.0) 0.0 else (dot(first, second) / denominator).coerceIn(-1.0, 1.0)
    }

    // 使用小端顺序，与桌面版向量存储格式一致。
    fun toBytes(vector: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(vector.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asFloatBuffer().put(vector)
        return buffer.array()
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        require(bytes.size % Float.SIZE_BYTES == 0) { "字节长度须为四的倍数" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    private fun dot(first: FloatArray, second: FloatArray): Double {
        var sum = 0.0
        for (index in first.indices) sum += first[index].toDouble() * second[index]
        return sum
    }
}
