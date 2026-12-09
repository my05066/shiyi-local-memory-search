package cn.shiyi.memory.core

object DecodePlan {
    // 对有效参数，逐次翻倍，确保按整数除法计算的采样后边长不超过目标值。
    fun sampleSizeFor(edge: Int, limit: Int): Int {
        if (edge <= 0 || limit <= 0) return 1
        var sampleSize = 1
        while (edge / sampleSize > limit) {
            sampleSize *= 2
        }
        return sampleSize
    }

    // 目标值逐档降低，每档仍按采样后边长不超过该档目标值的规则计算采样率。
    fun fallbackLimits(): List<Int> = listOf(1600, 1080, 720)
}
