package cn.shiyi.memory.core

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class TokenizerTest {
    @Test
    fun matchesReferenceIdsMasksAndTypes() {
        val path = File("src/main/assets/models/vocab.txt")
        val tokenizer = BertTokenizer(path.readLines(Charsets.UTF_8))
        val cases = checkNotNull(javaClass.getResourceAsStream("/bert.tsv")).bufferedReader(Charsets.UTF_8)
        cases.useLines { lines ->
            for (line in lines) {
                val (text, references) = line.split('\t', limit = 2)
                val expected = references.split(' ').map(String::toInt)
                val actual = tokenizer.encode(text.replace("\\t", "\t"))
                assertArrayEquals(text, IntArray(64) { expected.getOrElse(it) { 0 } }, actual.ids)
                assertArrayEquals(text, IntArray(64) { if (it < expected.size) 1 else 0 }, actual.mask)
                assertArrayEquals(text, IntArray(64), actual.types)
            }
        }
    }
}
