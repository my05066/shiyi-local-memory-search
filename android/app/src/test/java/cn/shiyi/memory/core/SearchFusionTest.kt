package cn.shiyi.memory.core

import java.time.Instant
import java.time.ZonedDateTime
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFusionTest {
    private val now = ZonedDateTime.parse("2026-12-09T12:00:00+08:00")
    private val queryVector = floatArrayOf(1f, 0f)

    @Test
    fun combinesKeywordSemanticAndColor() {
        val screenshot = candidate("实验安排截图.png", "2026-12-08T00:00:00Z").copy(
            body = "实验安排", colors = setOf("蓝色"), embedding = queryVector,
        )
        val other = candidate("风景.png", "2026-12-08T00:00:00Z").copy(embedding = queryVector)
        val results = SearchFusion.search("蓝色的实验安排截图", listOf(other, screenshot), queryVector, now)
        assertEquals(listOf(screenshot, other), results.map { it.candidate })
        assertEquals(1.0, results.first().keyword, 0.0)
        assertEquals(1.0, results.first().semantic, 0.0)
        assertEquals(1.0, results.first().visual, 0.0)
        assertEquals(.14, results.first().metadata, 1e-9)
        assertEquals(.45, results.last().score, 1e-9)
    }

    @Test
    fun filtersByPreviousMonthAndFileType() {
        val start = candidate("实验.pdf", "2026-10-31T16:00:00Z")
        val end = candidate("实验二.pdf", "2026-11-30T16:00:00Z")
        val older = candidate("实验三.pdf", "2026-10-31T15:59:59Z")
        val picture = candidate("实验.png", "2026-11-10T00:00:00Z")
        val results = SearchFusion.search("上个月的实验课件", listOf(start, end, older, picture), now = now)
        assertEquals(listOf(start), results.map { it.candidate })
        assertEquals(.10, results.single().metadata, 0.0)
    }

    @Test
    fun keepsRelevantImage() {
        val image = candidate("课表.png", "2026-12-08T00:00:00Z").copy(embedding = queryVector)
        val result = SearchFusion.search("课表", listOf(image), queryVector, now).single()
        assertEquals(image, result.candidate)
        assertTrue(result.score >= SearchFusion.MIN_SCORE)
    }

    @Test
    fun returnsNoImagesForUnrelatedQuery() {
        val image = candidate("风景.png", "2026-12-08T00:00:00Z").copy(embedding = floatArrayOf(.2f, .98f))
        assertTrue(SearchFusion.search("猫咪", listOf(image), queryVector, now).isEmpty())
    }

    @Test
    fun filtersAtMinimumScoreBeforeRounding() {
        fun imageWithScore(name: String, score: Double): SearchFusion.Candidate {
            // 只有语义分时，融合分 = 0.35 × (余弦相似度 - 0.15) / 0.65。
            // 反推余弦后作为单位向量的第一维，第二维补足长度。
            val cosine = .15 + .65 * score / .35
            val vector = floatArrayOf(cosine.toFloat(), sqrt(1 - cosine * cosine).toFloat())
            return candidate(name, "2026-12-08T00:00:00Z").copy(embedding = vector)
        }

        val below = imageWithScore("甲.png", .2699)
        val above = imageWithScore("乙.png", .2701)
        val result = SearchFusion.search("猫咪", listOf(below, above), queryVector, now).single()
        assertEquals(above, result.candidate)
        assertEquals(.27, result.score, 0.0)
    }

    private fun candidate(name: String, modified: String) =
        SearchFusion.Candidate(name, name, Instant.parse(modified))
}
