package cn.shiyi.memory.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddingMathTest {
    @Test
    fun normalizesAndMeasuresAngles() {
        assertArrayEquals(floatArrayOf(.6f, .8f), EmbeddingMath.normalize(floatArrayOf(3f, 4f)), 1e-6f)
        assertEquals(-1.0, EmbeddingMath.cosine(floatArrayOf(2f), floatArrayOf(-3f)), 1e-9)
        assertEquals(0.0, EmbeddingMath.cosine(floatArrayOf(0f), floatArrayOf(3f)), 0.0)
    }

    @Test
    fun storesLittleEndianFloats() {
        val vector = floatArrayOf(1f, -2.5f)
        val bytes = EmbeddingMath.toBytes(vector)
        assertArrayEquals(byteArrayOf(0, 0, -128, 63, 0, 0, 32, -64), bytes)
        assertArrayEquals(vector, EmbeddingMath.fromBytes(bytes), 0f)
    }
}
