package cn.shiyi.memory.core

import java.time.Instant
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.round

object SearchFusion {
    // 真实模型实测：真正匹配最低 0.290，无关查询最高 0.246。
    const val MIN_SCORE = 0.27

    data class Candidate(
        val sourceId: String,
        val fileName: String,
        val modified: Instant,
        val type: String = fileName.substringAfterLast('.', ""),
        val body: String = "",
        val embedding: FloatArray? = null,
        val colors: Set<String> = emptySet(),
        val page: Int? = null,
    )

    data class Result(
        val candidate: Candidate,
        val score: Double,
        val semantic: Double,
        val keyword: Double,
        val visual: Double,
        val metadata: Double,
    )

    private val timeWords = listOf("上个月", "本月", "去年", "今天", "最近")
    private val imageTypes = setOf("png", "jpg", "jpeg", "webp", "bmp")
    private val typeWords = mapOf(
        "截图" to imageTypes, "照片" to imageTypes, "图片" to imageTypes,
        "文档" to setOf("docx", "pdf", "md", "txt"), "课件" to setOf("pdf", "pptx"),
        "幻灯片" to setOf("pptx"), "pdf" to setOf("pdf"), "ppt" to setOf("pptx"), "pptx" to setOf("pptx"),
    )
    private val colorWords = listOf("蓝色", "绿色", "红色", "黄色", "白色", "黑色")
    private val filler = Regex("老师发的|发给我的|那张|那个|那份|帮我找|找一下|有关|关于|背景|上面有|[的和与里]")
    private val fragments = Regex("[a-z0-9]+|[一-鿿]+")
    private val spaces = Regex("[\\p{Z}\\s]+")

    fun search(
        query: String,
        candidates: Iterable<Candidate>,
        embedding: FloatArray? = null,
        now: ZonedDateTime = ZonedDateTime.now(),
        limit: Int = 24,
    ): List<Result> {
        require(limit >= 0) { "结果上限不能为负数" }
        val lower = query.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return emptyList()
        val window = timeWords.firstOrNull { it in lower }?.let { timeRange(it, now) }
        val types = typeWords.keys.filter { it in lower }
        val colors = colorWords.filter { it in lower }
        val clean = (timeWords + types + colors).sortedByDescending { it.length }.fold(lower) { text, word ->
            text.replace(word, " ")
        }
        val terms = keywords(filler.replace(clean, " "))
        val totalWeight = terms.values.sum().coerceAtLeast(1.0)
        val allowedTypes = types.flatMap { typeWords.getValue(it) }.toSet()

        val best = mutableMapOf<Pair<String, Int?>, Result>()
        for (candidate in candidates) {
            if (window != null && (candidate.modified < window.first || candidate.modified >= window.second)) continue
            if (allowedTypes.isNotEmpty() && candidate.type.trimStart('.').lowercase(Locale.ROOT) !in allowedTypes) continue
            val name = candidate.fileName.substringBeforeLast('.').lowercase(Locale.ROOT)
            val body = spaces.replace(candidate.body, " ").lowercase(Locale.ROOT)
            val keyword = terms.entries.sumOf { (term, weight) ->
                val inBody = term in body
                weight * when {
                    term in name && inBody -> 1.0
                    term in name -> .60
                    inBody -> .55
                    else -> 0.0
                }
            } / totalWeight
            val other = candidate.embedding
            val semantic = if (embedding != null && other?.size == embedding.size) {
                ((EmbeddingMath.cosine(embedding, other) - .15) / .65).coerceIn(0.0, 1.0)
            } else 0.0
            val visual = colors.count { it in candidate.colors }.toDouble() / colors.size.coerceAtLeast(1)
            if (terms.isNotEmpty() && keyword == 0.0 && semantic == 0.0 && visual == 0.0) continue
            if (colors.isNotEmpty() && terms.isEmpty() && semantic == 0.0 && visual == 0.0) continue
            if (terms.isEmpty() && types.isEmpty() && colors.isEmpty() && window == null && semantic == 0.0) continue
            val metadata = (if (types.isNotEmpty() || window != null) .10 else 0.0) +
                (if (types.any { it in name }) .04 else 0.0)
            val score = (.52 * keyword + .35 * semantic + .13 * visual + metadata) /
                (if (embedding == null) .75 else 1.0)
            val key = candidate.sourceId to candidate.page
            if ((best[key]?.score ?: -1.0) < score) {
                best[key] = Result(candidate, score, semantic, keyword, visual, metadata)
            }
        }
        return best.values.sortedWith(compareByDescending<Result> { it.score }
            .thenBy { it.candidate.fileName }.thenBy { it.candidate.page ?: 0 })
            .filter { it.score >= MIN_SCORE }
            .take(limit).map { it.copy(score = round(it.score.coerceAtMost(1.0) * 1000) / 1000) }
    }

    private fun keywords(clean: String): Map<String, Double> = buildMap {
        for (match in fragments.findAll(clean)) {
            val word = match.value
            if (word.first() in '一'..'鿿' && word.length > 2) {
                put(word, 2.0)
                for (pair in word.windowed(2)) put(pair, 1.0)
            } else {
                put(word, 1.5)
            }
        }
    }

    private fun timeRange(word: String, now: ZonedDateTime): Pair<Instant, Instant> {
        val date = now.toLocalDate()
        val month = date.withDayOfMonth(1)
        val year = date.withDayOfYear(1)
        if (word == "最近") return now.minusDays(30).toInstant() to now.plusSeconds(1).toInstant()
        val (start, end) = when (word) {
            "今天" -> date to date.plusDays(1)
            "本月" -> month to month.plusMonths(1)
            "上个月" -> month.minusMonths(1) to month
            "去年" -> year.minusYears(1) to year
            else -> error("无法识别的时间条件")
        }
        return start.atStartOfDay(now.zone).toInstant() to end.atStartOfDay(now.zone).toInstant()
    }
}
