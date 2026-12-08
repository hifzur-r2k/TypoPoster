package com.typoposter.app.data

import org.junit.Assert.*
import org.junit.Test

class NoteUndoManagerTest {

    @Test
    fun perNoteIsolation_editsAndUndosNeverCrossNotes() {
        val manager = NoteUndoManager()
        manager.ensureInitialized("note_a", "")
        manager.ensureInitialized("note_b", "")

        // Edit Note A
        manager.recordEdit("note_a", "A", 1, 1, timestampMs = 100L)
        manager.recordEdit("note_a", "AB", 2, 2, timestampMs = 150L)

        // Switch to Note B and edit
        manager.recordEdit("note_b", "X", 1, 1, timestampMs = 200L)
        manager.recordEdit("note_b", "XY", 2, 2, timestampMs = 250L)

        assertTrue(manager.canUndo("note_a"))
        assertTrue(manager.canUndo("note_b"))

        // Undo Note B -> Note A remains untouched
        val undoB = manager.undo("note_b")
        assertEquals(TextSnapshot("", 0, 0), undoB)
        assertFalse(manager.canUndo("note_b"))
        assertTrue(manager.canRedo("note_b"))

        // Note A still has its own independent undo history
        assertTrue(manager.canUndo("note_a"))
        assertFalse(manager.canRedo("note_a"))
        val undoA = manager.undo("note_a")
        assertEquals(TextSnapshot("", 0, 0), undoA)
        assertEquals(TextSnapshot("AB", 2, 2), manager.redo("note_a"))
    }

    @Test
    fun rapidTypingCoalescesWhilePauseWhitespaceDirectionFlipAndDiscreteSplit() {
        val manager = NoteUndoManager(coalesceTimeoutMs = 600L)
        manager.ensureInitialized("n1", "")

        // 1. Rapid word "Hello " -> coalesces into one undo step
        manager.recordEdit("n1", "H", 1, 1, timestampMs = 100L)
        manager.recordEdit("n1", "He", 2, 2, timestampMs = 160L)
        manager.recordEdit("n1", "Hel", 3, 3, timestampMs = 220L)
        manager.recordEdit("n1", "Hell", 4, 4, timestampMs = 280L)
        manager.recordEdit("n1", "Hello", 5, 5, timestampMs = 340L)
        manager.recordEdit("n1", "Hello ", 6, 6, timestampMs = 400L)

        // 2. Typing after space starts a new step ("World")
        manager.recordEdit("n1", "Hello W", 7, 7, timestampMs = 460L)
        manager.recordEdit("n1", "Hello Wo", 8, 8, timestampMs = 520L)
        manager.recordEdit("n1", "Hello Wor", 9, 9, timestampMs = 550L)
        manager.recordEdit("n1", "Hello Worl", 10, 10, timestampMs = 565L)
        manager.recordEdit("n1", "Hello World", 11, 11, timestampMs = 580L)

        // 3. Pause >= 600ms starts a new step ("!")
        manager.recordEdit("n1", "Hello World!", 12, 12, timestampMs = 1300L)

        // 4. Switching immediately to Backspace delete starts a new step
        manager.recordEdit("n1", "Hello World", 11, 11, timestampMs = 1400L)

        // 5. Discrete formatting toggle starts a standalone snapshot
        manager.recordEdit("n1", "**Hello World**", 0, 15, forceDiscrete = true, timestampMs = 1450L)

        // 6. Discrete bulk paste (> 1 char) starts a standalone snapshot
        manager.recordEdit("n1", "**Hello World** pasted", 22, 22, timestampMs = 1500L)

        // Walk back step by step
        assertEquals(TextSnapshot("**Hello World**", 0, 15), manager.undo("n1"))
        assertEquals(TextSnapshot("Hello World", 11, 11), manager.undo("n1"))
        assertEquals(TextSnapshot("Hello World!", 12, 12), manager.undo("n1"))
        assertEquals(TextSnapshot("Hello World", 11, 11), manager.undo("n1"))
        assertEquals(TextSnapshot("Hello ", 6, 6), manager.undo("n1"))
        assertEquals(TextSnapshot("", 0, 0), manager.undo("n1"))
        assertNull(manager.undo("n1"))
    }

    @Test
    fun redoWorksAndClearsOnNewEditAfterUndo() {
        val manager = NoteUndoManager()
        manager.ensureInitialized("n1", "Start", 5, 5)

        manager.recordEdit("n1", "Start One", 9, 9, forceDiscrete = true, timestampMs = 100L)
        manager.recordEdit("n1", "Start Two", 9, 9, forceDiscrete = true, timestampMs = 200L)

        assertEquals(TextSnapshot("Start One", 9, 9), manager.undo("n1"))
        assertTrue(manager.canRedo("n1"))
        assertEquals(TextSnapshot("Start Two", 9, 9), manager.redo("n1"))
        assertFalse(manager.canRedo("n1"))

        // Undo twice, then make a new edit -> redo stack must clear
        manager.undo("n1")
        assertTrue(manager.canRedo("n1"))
        manager.recordEdit("n1", "Start Fresh", 11, 11, forceDiscrete = true, timestampMs = 300L)
        assertFalse(manager.canRedo("n1"))
        assertEquals(TextSnapshot("Start One", 9, 9), manager.undo("n1"))
    }

    @Test
    fun maxStackDepthTrimsOldestAndClearNoteRemovesHistory() {
        val manager = NoteUndoManager(maxHistorySize = 50)
        manager.ensureInitialized("n1", "0", 1, 1)

        // Record 60 discrete edits -> stack should cap at 50 (snapshots 10..59)
        for (i in 1..60) {
            manager.recordEdit("n1", "$i", "$i".length, "$i".length, forceDiscrete = true, timestampMs = i * 100L)
        }

        var undoCount = 0
        var lastUndone: TextSnapshot? = null
        while (manager.canUndo("n1")) {
            lastUndone = manager.undo("n1")
            undoCount++
        }

        assertEquals(50, undoCount)
        assertEquals("10", lastUndone?.text)

        manager.clearNote("n1")
        assertFalse(manager.canUndo("n1"))
        assertFalse(manager.canRedo("n1"))
    }
}
