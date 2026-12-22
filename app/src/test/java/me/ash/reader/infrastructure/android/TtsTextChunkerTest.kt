package me.ash.reader.infrastructure.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsTextChunkerTest {

    @Test
    fun `blank text produces no chunks`() {
        assertTrue(TtsTextChunker.chunk("   \n\n  ").isEmpty())
    }

    @Test
    fun `short text stays in a single chunk`() {
        val chunks = TtsTextChunker.chunk("Hello there. This is a short sentence.")
        assertEquals(listOf("Hello there. This is a short sentence."), chunks)
    }

    @Test
    fun `long text is split into chunks under the limit`() {
        val sentence = "This is one sentence that should stay together. "
        val text = sentence.repeat(40)
        val chunks = TtsTextChunker.chunk(text, maxLength = 120)
        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.all { it.length <= 120 })
        assertTrue(chunks.sumOf { it.length } > 1000)
    }

    @Test
    fun `long sentence without spaces is hard split`() {
        val text = "a".repeat(150)
        val chunks = TtsTextChunker.chunk(text, maxLength = 50)
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.length <= 50 })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun `CJK punctuation splits sentences`() {
        val first = "一".repeat(24) + "。"
        val second = "二".repeat(24) + "！"
        val third = "三".repeat(24) + "？"
        val chunks = TtsTextChunker.chunk(first + second + third, maxLength = 50)
        assertEquals(listOf(first, second, third), chunks)
    }

    @Test
    fun `paragraph breaks are preserved as separate text`() {
        val text = "First paragraph.\n\nSecond paragraph."
        val chunks = TtsTextChunker.chunk(text)
        assertEquals(listOf("First paragraph. Second paragraph."), chunks)
    }
}
