package com.typoposter.app.date

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class NoteDateSorterTest {

    private val fixedNow = LocalDateTime.of(2026, 12, 8, 10, 0)

    @Test
    fun sortsMultiDateListChronologicallyAndRenumbersActiveItems() {
        val raw = """
            # Cam Details
            1. 2VR tripathi 900 @5 feb
            2. Office recharge 710 @12 dec
            ---
            3. Backup line 450 @7 feb
            8. 1Vr Tripathy 350 @ 30 dec
            11. A4 size paper 1 bundle 240
            13. Surajnath Sir 300 @3jan
            15. Leap renewal @30feb
            ~~19. Old paid 500 @10 dec~~
            Total: ₹2,750
        """.trimIndent()

        val result = NoteDateSorter.sortByNearestDate(raw, now = fixedNow)
        assertTrue(result.changed)
        assertEquals(6, result.datedCount)

        val expected = """
            # Cam Details

            1. Office recharge 710 @12 dec
            2. 1Vr Tripathy 350 @ 30 dec
            3. Surajnath Sir 300 @3jan
            4. 2VR tripathi 900 @5 feb
            5. Backup line 450 @7 feb
            6. Leap renewal @30feb
            7. A4 size paper 1 bundle 240

            ~~19. Old paid 500 @10 dec~~

            Total: ₹2,750
        """.trimIndent()

        assertEquals(expected, result.sortedText)
    }

    @Test
    fun undatedAndCompletedLinesPreserveRelativeOrderWithoutAddingNumbersToUnnumberedLines() {
        val raw = """
            Task C @25 dec
            Undated note alpha
            ~~Done item one @12 dec~~
            Task A @10 dec
            Undated note beta
            ~~Done item two~~
            Task B @15 dec
        """.trimIndent()

        val result = NoteDateSorter.sortByNearestDate(raw, now = fixedNow)
        assertTrue(result.changed)
        assertEquals(3, result.datedCount)

        val expected = """
            Task A @10 dec
            Task B @15 dec
            Task C @25 dec

            Undated note alpha
            Undated note beta

            ~~Done item one @12 dec~~
            ~~Done item two~~
        """.trimIndent()

        assertEquals(expected, result.sortedText)
    }

    @Test
    fun fewerThanTwoDatedLines_leavesNoteUnchanged() {
        val oneDated = "1. Rent 5000 @12 dec\n2. Groceries 400"
        val resOne = NoteDateSorter.sortByNearestDate(oneDated, now = fixedNow)
        assertFalse(resOne.changed)
        assertEquals(1, resOne.datedCount)
        assertEquals(oneDated, resOne.sortedText)

        val zeroDated = "Just plain thoughts\nNo dates here"
        val resZero = NoteDateSorter.sortByNearestDate(zeroDated, now = fixedNow)
        assertFalse(resZero.changed)
        assertEquals(0, resZero.datedCount)
        assertEquals(zeroDated, resZero.sortedText)
    }
}
