package com.typoposter.app.data

import kotlin.math.abs

data class TextSnapshot(
    val text: String,
    val selectionStart: Int,
    val selectionEnd: Int,
)

enum class EditBurstKind {
    INSERT,
    DELETE,
}

/**
 * Pure, unit-testable per-note Undo/Redo history manager.
 * - Maintains an isolated stack per [noteId], capped at [maxHistorySize] (default 50).
 * - Coalesces rapid single-character typing into one undo step, splitting on:
 *   * typing pauses >= [coalesceTimeoutMs] (600ms),
 *   * whitespace / newline boundaries (next char starts a fresh step),
 *   * switching between inserting and deleting,
 *   * discrete actions (paste/bulk edit > 1 char, formatting, voice, OCR, calculator).
 */
class NoteUndoManager(
    private val maxHistorySize: Int = DEFAULT_MAX_HISTORY,
    private val coalesceTimeoutMs: Long = DEFAULT_COALESCE_TIMEOUT_MS,
) {

    private class NoteHistory(
        var current: TextSnapshot,
        val undoStack: ArrayDeque<TextSnapshot> = ArrayDeque(),
        val redoStack: ArrayDeque<TextSnapshot> = ArrayDeque(),
        var activeBurstKind: EditBurstKind? = null,
        var burstEndedOnWhitespace: Boolean = false,
        var lastEditTimestampMs: Long = 0L,
    )

    private val histories = mutableMapOf<String, NoteHistory>()

    fun ensureInitialized(
        noteId: String,
        text: String,
        selectionStart: Int = text.length,
        selectionEnd: Int = text.length,
    ) {
        if (!histories.containsKey(noteId)) {
            histories[noteId] = NoteHistory(
                current = TextSnapshot(
                    text = text,
                    selectionStart = selectionStart.coerceIn(0, text.length),
                    selectionEnd = selectionEnd.coerceIn(0, text.length),
                )
            )
        }
    }

    fun recordEdit(
        noteId: String,
        newText: String,
        selectionStart: Int = newText.length,
        selectionEnd: Int = newText.length,
        forceDiscrete: Boolean = false,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val clampedStart = selectionStart.coerceIn(0, newText.length)
        val clampedEnd = selectionEnd.coerceIn(0, newText.length)
        val newSnapshot = TextSnapshot(newText, clampedStart, clampedEnd)

        val history = histories[noteId]
        if (history == null) {
            histories[noteId] = NoteHistory(current = newSnapshot, lastEditTimestampMs = timestampMs)
            return
        }

        val prevSnapshot = history.current
        if (newText == prevSnapshot.text) {
            // Selection/cursor moved without changing text: keep redo stack intact
            history.current = newSnapshot
            return
        }

        val delta = newText.length - prevSnapshot.text.length
        val isSingleCharInsert = !forceDiscrete && delta == 1 && isSingleInsertEdit(prevSnapshot.text, newText)
        val isSingleCharDelete = !forceDiscrete && delta == -1 && isSingleDeleteEdit(prevSnapshot.text, newText)

        if (!isSingleCharInsert && !isSingleCharDelete) {
            // Discrete / bulk edit (paste, formatting, voice, OCR, calc, multi-char delete)
            pushUndo(history, prevSnapshot)
            history.current = newSnapshot
            history.redoStack.clear()
            history.activeBurstKind = null
            history.burstEndedOnWhitespace = false
            history.lastEditTimestampMs = timestampMs
            return
        }

        val newBurstKind = if (isSingleCharInsert) EditBurstKind.INSERT else EditBurstKind.DELETE
        val elapsedMs = timestampMs - history.lastEditTimestampMs
        val insertedChar = if (isSingleCharInsert) findInsertedChar(prevSnapshot.text, newText) else null
        val isWhitespaceInsert = insertedChar != null && insertedChar.isWhitespace()
        val isNewlineInsert = insertedChar == '\n'

        val shouldStartNewStep = history.activeBurstKind == null ||
            history.activeBurstKind != newBurstKind ||
            elapsedMs >= coalesceTimeoutMs ||
            (history.burstEndedOnWhitespace && (!isWhitespaceInsert || isNewlineInsert))

        if (shouldStartNewStep) {
            pushUndo(history, prevSnapshot)
        }

        history.current = newSnapshot
        history.redoStack.clear()
        history.activeBurstKind = newBurstKind
        history.burstEndedOnWhitespace = isSingleCharInsert && isWhitespaceInsert
        history.lastEditTimestampMs = timestampMs
    }

    fun canUndo(noteId: String): Boolean = histories[noteId]?.undoStack?.isNotEmpty() == true

    fun canRedo(noteId: String): Boolean = histories[noteId]?.redoStack?.isNotEmpty() == true

    fun undo(noteId: String): TextSnapshot? {
        val history = histories[noteId] ?: return null
        if (history.undoStack.isEmpty()) return null

        val previous = history.undoStack.removeLast()
        pushRedo(history, history.current)
        history.current = previous
        history.activeBurstKind = null
        history.burstEndedOnWhitespace = false
        return previous
    }

    fun redo(noteId: String): TextSnapshot? {
        val history = histories[noteId] ?: return null
        if (history.redoStack.isEmpty()) return null

        val next = history.redoStack.removeLast()
        pushUndo(history, history.current)
        history.current = next
        history.activeBurstKind = null
        history.burstEndedOnWhitespace = false
        return next
    }

    fun clearNote(noteId: String) {
        histories.remove(noteId)
    }

    fun clearAll() {
        histories.clear()
    }

    private fun pushUndo(history: NoteHistory, snapshot: TextSnapshot) {
        history.undoStack.addLast(snapshot)
        while (history.undoStack.size > maxHistorySize) {
            history.undoStack.removeFirst()
        }
    }

    private fun pushRedo(history: NoteHistory, snapshot: TextSnapshot) {
        history.redoStack.addLast(snapshot)
        while (history.redoStack.size > maxHistorySize) {
            history.redoStack.removeFirst()
        }
    }

    private fun isSingleInsertEdit(oldText: String, newText: String): Boolean {
        if (newText.length != oldText.length + 1) return false
        var prefix = 0
        while (prefix < oldText.length && oldText[prefix] == newText[prefix]) {
            prefix++
        }
        var suffix = 0
        while (suffix < oldText.length - prefix &&
            oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
        ) {
            suffix++
        }
        return prefix + suffix == oldText.length
    }

    private fun isSingleDeleteEdit(oldText: String, newText: String): Boolean {
        if (abs(oldText.length - newText.length) != 1) return false
        return isSingleInsertEdit(newText, oldText)
    }

    private fun findInsertedChar(oldText: String, newText: String): Char? {
        var prefix = 0
        while (prefix < oldText.length && oldText[prefix] == newText[prefix]) {
            prefix++
        }
        return newText.getOrNull(prefix)
    }

    companion object {
        const val DEFAULT_MAX_HISTORY = 50
        const val DEFAULT_COALESCE_TIMEOUT_MS = 600L
    }
}
