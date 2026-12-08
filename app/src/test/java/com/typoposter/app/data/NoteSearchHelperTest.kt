package com.typoposter.app.data

import org.junit.Assert.*
import org.junit.Test

class NoteSearchHelperTest {

    @Test
    fun searchNamesAmountsAndDates_returnsExactMatchingLinesAndCounts() {
        val camDetails = Note(
            id = "cam_1",
            title = "Cam Details",
            content = """
                **Cam Details**
                1. Main gate 500 @10 dec
                2. Office recharge 710 @12 dec
                8. ## [h1]1Vr Tripathy 900[/h1] @30 dec
                13. **Surajnath Sir 900** @30 dec
                14. Shop 300 @3jan
            """.trimIndent(),
            updatedAt = 2000L,
            isLocked = false,
        )
        val otherNote = Note(
            id = "other_1",
            title = "Groceries",
            content = "Milk 60\nBread 45",
            updatedAt = 1000L,
            isLocked = false,
        )

        // 1. Search by name
        val byName = NoteSearchHelper.search(listOf(camDetails, otherNote), "Surajnath")
        assertEquals(1, byName.size)
        assertEquals("cam_1", byName.first().note.id)
        assertEquals(1, byName.first().totalMatchCount)
        assertEquals(listOf("13. Surajnath Sir 900 @30 dec"), byName.first().matchingLines)

        // 2. Search by amount ("900" appears twice in camDetails)
        val byAmount = NoteSearchHelper.search(listOf(camDetails, otherNote), "900")
        assertEquals(1, byAmount.size)
        assertEquals(2, byAmount.first().totalMatchCount)
        assertEquals(
            listOf(
                "8. 1Vr Tripathy 900 @30 dec",
                "13. Surajnath Sir 900 @30 dec",
            ),
            byAmount.first().matchingLines,
        )

        // 3. Search by @date token ("@30 dec" appears twice)
        val byDate = NoteSearchHelper.search(listOf(camDetails, otherNote), "@30 dec")
        assertEquals(1, byDate.size)
        assertEquals(2, byDate.first().totalMatchCount)
        assertEquals(2, byDate.first().matchingLines.size)
    }

    @Test
    fun searchCaseInsensitiveEnglishAndHindiDevanagari() {
        val hindiNote = Note(
            id = "hi_1",
            title = "दैनिक कार्य",
            content = "आज **सुबह** बाजार जाना है\nOffice Meeting at 5PM\nकल सुबह योग",
            updatedAt = 3000L,
            isLocked = false,
        )

        // Case-insensitive English
        val eng = NoteSearchHelper.search(listOf(hindiNote), "meeting")
        assertEquals(1, eng.size)
        assertEquals(listOf("Office Meeting at 5PM"), eng.first().matchingLines)

        // Hindi Devanagari ("सुबह" appears in 2 lines)
        val hindi = NoteSearchHelper.search(listOf(hindiNote), "सुबह")
        assertEquals(1, hindi.size)
        assertEquals(2, hindi.first().totalMatchCount)
        assertEquals(
            listOf("आज सुबह बाजार जाना है", "कल सुबह योग"),
            hindi.first().matchingLines,
        )
    }

    @Test
    fun markdownSyntaxStrippedCleanlyInPreviewSnippets() {
        val note = Note(
            id = "md_1",
            title = "Invoices",
            content = "**Amount:** ₹9,675\n~~**Draft:** ₹1,200~~\n## **Total:** ₹9,675",
            updatedAt = 1000L,
            isLocked = false,
        )

        val results = NoteSearchHelper.search(listOf(note), "₹9,675")
        assertEquals(1, results.size)
        assertEquals(2, results.first().totalMatchCount)
        assertEquals(
            listOf("Amount: ₹9,675", "Total: ₹9,675"),
            results.first().matchingLines,
        )
        results.first().matchingLines.forEach { snippet ->
            assertFalse(snippet.contains("**"))
            assertFalse(snippet.contains("##"))
            assertFalse(snippet.contains("~~"))
        }
    }

    @Test
    fun lockedNoteBodyIsNeverSearchedOrRevealed() {
        val lockedNote = Note(
            id = "lock_1",
            title = "Bank Vault",
            content = "PIN 9944 secret Surajnath ₹9,675 @30 dec",
            updatedAt = 5000L,
            isLocked = true,
        )

        // Body-only query must return ZERO results (zero leak!)
        val bodyQuery = NoteSearchHelper.search(listOf(lockedNote), "9944")
        assertTrue(bodyQuery.isEmpty())

        val bodyNameQuery = NoteSearchHelper.search(listOf(lockedNote), "Surajnath")
        assertTrue(bodyNameQuery.isEmpty())

        // Title query matches ONLY on title and returns empty matchingLines
        val titleQuery = NoteSearchHelper.search(listOf(lockedNote), "bank")
        assertEquals(1, titleQuery.size)
        assertTrue(titleQuery.first().isLocked)
        assertTrue(titleQuery.first().titleMatched)
        assertEquals(1, titleQuery.first().totalMatchCount)
        assertTrue(titleQuery.first().matchingLines.isEmpty())
    }

    @Test
    fun rankingPrefersTitleMatchAndHigherCountAndCapsPreviewAtThreeLines() {
        val bodyMatch = Note(
            id = "b1",
            title = "Misc",
            content = "alpha 1\nalpha 2\nalpha 3\nalpha 4",
            updatedAt = 4000L,
            isLocked = false,
        )
        val titleMatch = Note(
            id = "t1",
            title = "Alpha Project",
            content = "Kickoff @tomorrow",
            updatedAt = 1000L,
            isLocked = false,
        )

        val results = NoteSearchHelper.search(listOf(bodyMatch, titleMatch), "alpha")
        assertEquals(2, results.size)
        assertEquals("t1", results[0].note.id)
        assertEquals("b1", results[1].note.id)
        assertEquals(4, results[1].totalMatchCount)
        assertEquals(3, results[1].matchingLines.size)
    }
}
