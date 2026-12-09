package cn.shiyi.memory.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DecodePlanTest {
    @Test
    fun samplesLongEdgeWithinLimit() {
        val limit = 1600
        val cases = listOf(1100 to 1, 1600 to 1, 8000 to 8, 12000 to 8, 4032 to 4)
        for ((edge, expected) in cases) {
            val sample = DecodePlan.sampleSizeFor(edge, limit)
            assertEquals("长边 $edge 的采样率", expected, sample)
            assertTrue("采样后长边为 ${edge / sample}", edge / sample <= limit)
        }
    }

    @Test
    fun returnsOneForInvalidInputs() {
        val cases = listOf(0 to 1600, -1 to 1600, 8000 to 0, 8000 to -1)
        for ((edge, limit) in cases) {
            assertEquals("长边 $edge，目标 $limit", 1, DecodePlan.sampleSizeFor(edge, limit))
        }
    }

    @Test
    fun fallbackLimitsAreStrictlyDescending() {
        val limits = DecodePlan.fallbackLimits()
        assertEquals(listOf(1600, 1080, 720), limits)
        assertTrue(limits.zipWithNext().all { (current, next) -> current > next })
    }

    @Test
    fun samplesBothDimensionsWithinFirstLimit() {
        val limit = 1600
        val cases = listOf(
            Triple(8000, 6000, 8),
            Triple(4032, 3024, 4),
            Triple(1080, 12000, 8),
            Triple(1100, 700, 1),
        )
        for ((width, height, expected) in cases) {
            val sample = DecodePlan.sampleSizeFor(maxOf(width, height), limit)
            assertEquals("${width}×$height 的采样率", expected, sample)
            assertTrue("${width}×$height 采样后宽度超过 $limit", width / sample <= limit)
            assertTrue("${width}×$height 采样后高度超过 $limit", height / sample <= limit)
        }
    }
}
