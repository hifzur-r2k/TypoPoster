package com.typoposter.app.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BackupManagerTest {

    @Test
    fun defaultFileName_usesIsoDatePattern() {
        val name = BackupManager.defaultBackupFileName(LocalDate.of(2026, 12, 8))
        assertEquals("TypoPoster_Backup_2026-12-08.json", name)
    }

    @Test
    fun exportAndParse_roundTripPreservesAllNoteFieldsAndPreferences() {
        val notes = listOf(
            Note(
                id = "n1",
                title = "Work",
                content = "Ship release @tomorrow",
                themeIndex = 2,
                updatedAt = 1733649600000L,
                isLocked = false,
            ),
            Note(
                id = "n2",
                title = "Vault",
                content = "**Secret** [h1]PIN[/h1]",
                themeIndex = 5,
                updatedAt = 1733649605000L,
                isLocked = true,
            ),
        )

        val json = BackupManager.exportToJson(
            notes = notes,
            activeNoteId = "n2",
            activeThemeIndex = 5,
            countdownRemindersEnabled = false,
            exportedAt = 1733649610000L,
        )

        val result = BackupManager.parseBackupJson(json)
        assertTrue(result is BackupParseResult.Success)
        val payload = (result as BackupParseResult.Success).payload

        assertEquals(BackupManager.CURRENT_BACKUP_VERSION, payload.backupVersion)
        assertEquals(1733649610000L, payload.exportedAt)
        assertEquals("n2", payload.activeNoteId)
        assertEquals(5, payload.activeThemeIndex)
        assertFalse(payload.countdownRemindersEnabled)
        assertEquals(notes, payload.notes)
    }

    @Test
    fun mergeNotes_skipsDuplicatesAndPreservesCollidingDistinctNotes() {
        val existing = listOf(
            Note(id = "default_1", title = "Work", content = "Existing body", themeIndex = 0, isLocked = false),
            Note(id = "n2", title = "Ideas", content = "App idea", themeIndex = 1, isLocked = false),
        )

        val imported = listOf(
            // Exact duplicate of n2 -> skipped
            Note(id = "n2", title = "Ideas", content = "App idea", themeIndex = 1, isLocked = false),
            // Same content/title with different ID -> skipped as duplicate
            Note(id = "other_id", title = "Work", content = "Existing body", themeIndex = 3, isLocked = false),
            // Same ID "default_1" but different content -> kept alongside with new unique ID
            Note(id = "default_1", title = "Imported Note 1", content = "Different content", themeIndex = 4, isLocked = true),
            // Brand new note -> added as-is
            Note(id = "n4", title = "Travel", content = "Flight @20 Dec", themeIndex = 2, isLocked = false),
        )

        val merge = BackupManager.mergeNotes(existing, imported)

        assertEquals(2, merge.addedCount)
        assertEquals(4, merge.notes.size)
        assertEquals("Existing body", merge.notes.first { it.id == "default_1" }.content)
        val importedColliding = merge.notes.first { it.title == "Imported Note 1" }
        assertNotEquals("default_1", importedColliding.id)
        assertTrue(importedColliding.isLocked)
        assertTrue(merge.notes.any { it.id == "n4" && it.content == "Flight @20 Dec" })
    }

    @Test
    fun parseMalformedJson_returnsErrorWithoutCrashing() {
        assertTrue(BackupManager.parseBackupJson("") is BackupParseResult.Error)
        assertTrue(BackupManager.parseBackupJson("{not valid json") is BackupParseResult.Error)
        assertTrue(BackupManager.parseBackupJson("""{"app":"OtherApp","notes":[]}""") is BackupParseResult.Error)
        assertTrue(BackupManager.parseBackupJson("""{"app":"TypoPoster"}""") is BackupParseResult.Error)
        assertTrue(BackupManager.parseBackupJson("""{"app":"TypoPoster","notes":[]}""") is BackupParseResult.Error)
        assertTrue(BackupManager.parseBackupJson("""{"app":"TypoPoster","notes":["bad"]}""") is BackupParseResult.Error)
        assertTrue(BackupManager.parseBackupJson("""{"app":"TypoPoster","backupVersion":0,"notes":[{"id":"1","title":"A","content":"B"}]}""") is BackupParseResult.Error)
    }

    @Test
    fun parseBackup_clampsOutOfRangeThemeIndex() {
        val raw = """
            {
              "app": "TypoPoster",
              "backupVersion": 1,
              "preferences": { "activeThemeIndex": 99 },
              "notes": [
                { "id": "x1", "title": "Test", "content": "Hi", "themeIndex": 42, "isLocked": false }
              ]
            }
        """.trimIndent()

        val result = BackupManager.parseBackupJson(raw)
        assertTrue(result is BackupParseResult.Success)
        val payload = (result as BackupParseResult.Success).payload
        assertEquals(5, payload.activeThemeIndex)
        assertEquals(5, payload.notes.first().themeIndex)
    }
}
