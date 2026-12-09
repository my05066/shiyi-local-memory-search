package cn.shiyi.memory.core

import java.text.Normalizer
import java.util.Locale

class BertTokenizer(private val vocabulary: Map<String, Int>) {
    constructor(lines: List<String>) : this(lines.withIndex().associate { it.value to it.index })

    data class Encoding(val ids: IntArray, val mask: IntArray, val types: IntArray)

    // 标记编号取自词表的零起始行号，当前随包词表为 0、100、101、102。
    private val pad = vocabulary.getValue("[PAD]")
    private val unknown = vocabulary.getValue("[UNK]")
    private val cls = vocabulary.getValue("[CLS]")
    private val sep = vocabulary.getValue("[SEP]")
    private val special = Regex("\\[(?:PAD|UNK|CLS|SEP|MASK)\\]")
    private val accents = Regex("\\p{Mn}+")

    fun encode(text: String, maxLength: Int = 64): Encoding {
        require(maxLength >= 2) { "长度必须容纳起止标记" }
        val ids = IntArray(maxLength) { pad }
        val mask = IntArray(maxLength)
        ids[0] = cls
        var position = 1
        for (token in tokens(text)) {
            for (id in pieces(token)) {
                if (position == maxLength - 1) break
                ids[position++] = id
            }
            if (position == maxLength - 1) break
        }
        ids[position] = sep
        mask.fill(1, toIndex = position + 1)
        return Encoding(ids, mask, IntArray(maxLength))
    }

    private fun tokens(text: String) = sequence {
        var start = 0
        for (match in special.findAll(text)) {
            yieldAll(basicTokens(text.substring(start, match.range.first)))
            yield(match.value)
            start = match.range.last + 1
        }
        yieldAll(basicTokens(text.substring(start)))
    }

    private fun basicTokens(text: String): List<String> {
        val clean = StringBuilder()
        text.codePoints().forEach { cp ->
            val category = Character.getType(cp)
            when {
                cp in 9..10 || cp == 13 || category in separatorTypes -> clean.append(' ')
                cp == 0xFFFD || category in controlTypes -> Unit
                isChinese(cp) -> clean.append(' ').appendCodePoint(cp).append(' ')
                else -> clean.appendCodePoint(cp)
            }
        }
        val tokens = mutableListOf<String>()
        for (word in clean.toString().split(' ').filter { it.isNotEmpty() }) {
            val normalized = Normalizer.normalize(word, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            val plain = accents.replace(Normalizer.normalize(normalized, Normalizer.Form.NFD), "")
            val current = StringBuilder()
            plain.codePoints().forEach { cp ->
                if (isPunctuation(cp)) {
                    if (current.isNotEmpty()) tokens.add(current.toString())
                    current.setLength(0)
                    tokens.add(String(Character.toChars(cp)))
                } else {
                    current.appendCodePoint(cp)
                }
            }
            if (current.isNotEmpty()) tokens.add(current.toString())
        }
        return tokens
    }

    private fun pieces(token: String): List<Int> {
        vocabulary[token]?.let { return listOf(it) }
        val points = token.codePoints().toArray()
        if (points.size > 100) return listOf(unknown)
        val result = mutableListOf<Int>()
        var start = 0
        while (start < points.size) {
            var end = points.size
            var id: Int? = null
            while (end > start) {
                val part = String(points, start, end - start)
                id = vocabulary[if (start == 0) part else "##$part"]
                if (id != null) break
                end--
            }
            result.add(id ?: return listOf(unknown))
            start = end
        }
        return result
    }

    private fun isPunctuation(cp: Int): Boolean =
        cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126 ||
            Character.getType(cp) in punctuationTypes

    private fun isChinese(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x2A6DF ||
            cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F || cp in 0x2B820..0x2CEAF ||
            cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F

    private companion object {
        val separatorTypes = setOf(Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR,
            Character.PARAGRAPH_SEPARATOR).map { it.toInt() }.toSet()
        val controlTypes = setOf(Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE,
            Character.SURROGATE, Character.UNASSIGNED).map { it.toInt() }.toSet()
        val punctuationTypes = setOf(Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
            Character.START_PUNCTUATION, Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION).map { it.toInt() }.toSet()
    }
}
