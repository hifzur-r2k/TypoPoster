package com.typoposter.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTextChunkerTest {

    @Test
    fun emptyOrShortNote_staysSingleChunk() {
        assertEquals(listOf(""), WidgetTextChunker.sliceIntoChunks(""))
        assertEquals(
            listOf("Tap to write…"),
            WidgetTextChunker.sliceIntoChunks("Tap to write…")
        )

        val shortMultiLine = "Buy coffee\nReview PR\nCall Mom"
        assertEquals(
            listOf(shortMultiLine),
            WidgetTextChunker.sliceIntoChunks(shortMultiLine)
        )
    }

    @Test
    fun manyShortLines_splitCleanlyAtNewlineBoundaries() {
        val text = (1..10).joinToString("\n") { "Line $it" }
        val chunks = WidgetTextChunker.sliceIntoChunks(
            text = text,
            maxChunkChars = 260,
            maxLinesPerChunk = 4
        )

        assertEquals(3, chunks.size)
        assertEquals("Line 1\nLine 2\nLine 3\nLine 4", chunks[0].toString())
        assertEquals("Line 5\nLine 6\nLine 7\nLine 8", chunks[1].toString())
        assertEquals("Line 9\nLine 10", chunks[2].toString())
    }

    @Test
    fun blankLinesBetweenParagraphs_preserveVerticalSpacing() {
        val text = "Para 1\n\nPara 2\nLine 3\nLine 4"
        val chunks = WidgetTextChunker.sliceIntoChunks(
            text = text,
            maxChunkChars = 260,
            maxLinesPerChunk = 2
        )

        assertEquals(3, chunks.size)
        assertEquals("Para 1\n", chunks[0].toString())
        assertEquals("Para 2\nLine 3", chunks[1].toString())
        assertEquals("Line 4", chunks[2].toString())
    }

    @Test
    fun longSingleParagraph_splitsOnWordBoundariesWithoutExceedingLimit() {
        val words = (1..60).joinToString(" ") { "word$it" }
        val chunks = WidgetTextChunker.sliceIntoChunks(
            text = words,
            maxChunkChars = 80,
            maxLinesPerChunk = 6
        )

        assertTrue(chunks.size > 1)
        chunks.forEach { chunk ->
            assertTrue("Chunk too long: ${chunk.length}", chunk.length <= 80)
            assertTrue(chunk.isNotEmpty())
        }
        assertEquals(words, chunks.joinToString(" ") { it.toString() })
    }

    @Test
    fun longUnbreakableToken_hardSplitsWithinLimit() {
        val token = "a".repeat(250)
        val chunks = WidgetTextChunker.sliceIntoChunks(
            text = token,
            maxChunkChars = 100,
            maxLinesPerChunk = 6
        )

        assertEquals(listOf("a".repeat(100), "a".repeat(100), "a".repeat(50)), chunks.map { it.toString() })
    }
}
