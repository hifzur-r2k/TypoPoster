package com.typoposter.app.ui

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.typoposter.app.TypoPosterApp
import com.typoposter.app.data.BackupManager
import com.typoposter.app.data.BackupParseResult
import com.typoposter.app.data.BackupPayload
import com.typoposter.app.data.Note
import com.typoposter.app.data.NoteStore
import com.typoposter.app.data.NoteUndoManager
import com.typoposter.app.data.RestoreMode
import com.typoposter.app.data.TextSnapshot
import com.typoposter.app.date.CountdownReminderCalculator
import com.typoposter.app.date.NoteDateSorter
import com.typoposter.app.notifications.CountdownScheduler
import com.typoposter.app.theme.PosterTheme
import com.typoposter.app.theme.ThemeEngine
import com.typoposter.app.widget.NoteWidget
import com.typoposter.app.widget.NoteWidgetReceiver
import com.typoposter.app.widget.PinWidgetReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorSnapshotEvent(
    val nonce: Long,
    val noteId: String,
    val snapshot: TextSnapshot,
)

data class NoteUiState(
    val notes: List<Note> = emptyList(),
    val activeNote: Note = Note(),
    val theme: PosterTheme = ThemeEngine.Executive,
    val isThemeSheetVisible: Boolean = false,
    val isRenameDialogVisible: Boolean = false,
    val isScanSheetVisible: Boolean = false,
    val autoLaunchCameraOnScan: Boolean = false,
    val unlockedNoteIds: Set<String> = emptySet(),
    val isUtilitiesSheetVisible: Boolean = false,
    val countdownRemindersEnabled: Boolean = true,
    val scheduledReminderCount: Int = 0,
    val pendingRestoreBackup: BackupPayload? = null,
    val statusBannerMessage: String? = null,
    val notificationPermissionTriggerCount: Int = 0,
    val isSearchSheetVisible: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val pendingEditorSnapshot: EditorSnapshotEvent? = null,
) {
    val isCurrentNoteUnlocked: Boolean
        get() = !activeNote.isLocked || unlockedNoteIds.contains(activeNote.id)
}

class NoteViewModel(application: Application) : AndroidViewModel(application) {

    private val store: NoteStore = (application as TypoPosterApp).noteStore

    private val _uiState = MutableStateFlow(NoteUiState())
    val uiState: StateFlow<NoteUiState> = _uiState.asStateFlow()

    private val undoManager = NoteUndoManager()
    private var snapshotEventCounter = 0L
    private var hasSyncedRemindersOnInit = false
    private var promptedPermissionOnCountdownSave = false

    init {
        viewModelScope.launch {
            combine(
                store.notes,
                store.activeNoteId,
                store.countdownRemindersEnabled,
            ) { notesList, activeId, remindersEnabled ->
                Triple(notesList, activeId, remindersEnabled)
            }.collect { (notesList, activeId, remindersEnabled) ->
                if (!hasSyncedRemindersOnInit) {
                    hasSyncedRemindersOnInit = true
                    CountdownScheduler.syncAll(getApplication(), notesList, remindersEnabled)
                }

                _uiState.update { state ->
                    val active = notesList.firstOrNull { it.id == activeId }
                        ?: notesList.firstOrNull()
                        ?: Note()
                    val currentActive = state.activeNote
                    val resolvedActive = if (
                        saveTextJob?.isActive == true &&
                        active.id == currentActive.id &&
                        currentActive.updatedAt >= active.updatedAt
                    ) {
                        currentActive.copy(
                            title = active.title,
                            themeIndex = active.themeIndex,
                            isLocked = active.isLocked,
                        )
                    } else {
                        active
                    }
                    val updatedNotesList = notesList.map { note ->
                        if (note.id == resolvedActive.id) resolvedActive else note
                    }
                    updatedNotesList.forEach { note ->
                        undoManager.ensureInitialized(note.id, note.content)
                    }
                    val reminderCount = CountdownScheduler.countSchedulableNotes(
                        notes = updatedNotesList,
                        remindersEnabled = remindersEnabled,
                    )
                    state.copy(
                        notes = updatedNotesList,
                        activeNote = resolvedActive,
                        theme = ThemeEngine.getTheme(resolvedActive.themeIndex),
                        countdownRemindersEnabled = remindersEnabled,
                        scheduledReminderCount = reminderCount,
                        canUndo = undoManager.canUndo(resolvedActive.id),
                        canRedo = undoManager.canRedo(resolvedActive.id),
                    )
                }
            }
        }
    }

    fun selectNoteById(noteId: String) {
        // Automatically re-lock private notes when switching to another note
        _uiState.update { it.copy(unlockedNoteIds = emptySet()) }
        viewModelScope.launch {
            store.setActiveNoteId(noteId)
        }
    }

    fun unlockNote(noteId: String) {
        _uiState.update { it.copy(unlockedNoteIds = it.unlockedNoteIds + noteId) }
    }

    fun relockAllNotes() {
        _uiState.update { it.copy(unlockedNoteIds = emptySet()) }
    }

    fun toggleNoteLock(noteId: String, makeLocked: Boolean) {
        val currentNotes = _uiState.value.notes
        val target = currentNotes.firstOrNull { it.id == noteId } ?: return
        val updated = target.copy(isLocked = makeLocked, updatedAt = System.currentTimeMillis())

        _uiState.update { state ->
            val newUnlocked = if (makeLocked) state.unlockedNoteIds - noteId else state.unlockedNoteIds
            state.copy(
                activeNote = if (state.activeNote.id == noteId) updated else state.activeNote,
                unlockedNoteIds = newUnlocked
            )
        }

        viewModelScope.launch {
            store.saveNote(updated)
            NoteWidget.updateWidgetForNote(getApplication(), updated)
            CountdownScheduler.scheduleForNote(
                context = getApplication(),
                note = updated,
                remindersEnabled = _uiState.value.countdownRemindersEnabled,
            )
        }
    }

    private var saveTextJob: Job? = null

    fun updateNoteText(
        text: String,
        selectionStart: Int = text.length,
        selectionEnd: Int = text.length,
        forceDiscrete: Boolean = false,
    ) {
        val activeBefore = _uiState.value.activeNote
        undoManager.ensureInitialized(activeBefore.id, activeBefore.content)
        undoManager.recordEdit(
            noteId = activeBefore.id,
            newText = text,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            forceDiscrete = forceDiscrete,
        )

        val current = activeBefore.copy(
            content = text,
            updatedAt = System.currentTimeMillis()
        )
        // Instant in-memory state update for 0ms editing latency
        _uiState.update { state ->
            val updatedNotes = state.notes.map { if (it.id == current.id) current else it }
            val reminderCount = CountdownScheduler.countSchedulableNotes(
                notes = updatedNotes,
                remindersEnabled = state.countdownRemindersEnabled,
            )
            state.copy(
                activeNote = current,
                notes = updatedNotes,
                scheduledReminderCount = reminderCount,
                canUndo = undoManager.canUndo(current.id),
                canRedo = undoManager.canRedo(current.id),
            )
        }

        // Debounce disk persistence, widget broadcast, and reminder scheduling by 350ms
        // so rapid typing or holding down backspace runs at full 120Hz without I/O stutter
        saveTextJob?.cancel()
        saveTextJob = viewModelScope.launch {
            delay(350L)
            store.saveNote(current)
            NoteWidget.updateWidgetForNote(getApplication(), current)
            val remindersEnabled = _uiState.value.countdownRemindersEnabled
            CountdownScheduler.scheduleForNote(getApplication(), current, remindersEnabled)
            if (remindersEnabled &&
                !promptedPermissionOnCountdownSave &&
                CountdownReminderCalculator.computeNextReminder(current.content) != null
            ) {
                promptedPermissionOnCountdownSave = true
                _uiState.update {
                    it.copy(notificationPermissionTriggerCount = it.notificationPermissionTriggerCount + 1)
                }
            }
        }
    }

    fun updateSelection(selectionStart: Int, selectionEnd: Int) {
        val active = _uiState.value.activeNote
        undoManager.ensureInitialized(active.id, active.content)
        undoManager.recordEdit(
            noteId = active.id,
            newText = active.content,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
        )
    }

    fun undoActiveNote() {
        val state = _uiState.value
        if (!state.isCurrentNoteUnlocked) return
        val noteId = state.activeNote.id
        val snapshot = undoManager.undo(noteId) ?: return
        applyUndoRedoSnapshot(snapshot)
    }

    fun redoActiveNote() {
        val state = _uiState.value
        if (!state.isCurrentNoteUnlocked) return
        val noteId = state.activeNote.id
        val snapshot = undoManager.redo(noteId) ?: return
        applyUndoRedoSnapshot(snapshot)
    }

    fun consumeEditorSnapshot() {
        _uiState.update { it.copy(pendingEditorSnapshot = null) }
    }

    private fun applyUndoRedoSnapshot(snapshot: TextSnapshot) {
        val state = _uiState.value
        val current = state.activeNote.copy(
            content = snapshot.text,
            updatedAt = System.currentTimeMillis(),
        )
        val nonce = ++snapshotEventCounter

        _uiState.update { cur ->
            val updatedNotes = cur.notes.map { if (it.id == current.id) current else it }
            val reminderCount = CountdownScheduler.countSchedulableNotes(
                notes = updatedNotes,
                remindersEnabled = cur.countdownRemindersEnabled,
            )
            cur.copy(
                activeNote = current,
                notes = updatedNotes,
                scheduledReminderCount = reminderCount,
                canUndo = undoManager.canUndo(current.id),
                canRedo = undoManager.canRedo(current.id),
                pendingEditorSnapshot = EditorSnapshotEvent(nonce, current.id, snapshot),
            )
        }

        saveTextJob?.cancel()
        saveTextJob = viewModelScope.launch {
            store.saveNote(current)
            NoteWidget.updateWidgetForNote(getApplication(), current)
            CountdownScheduler.scheduleForNote(
                context = getApplication(),
                note = current,
                remindersEnabled = _uiState.value.countdownRemindersEnabled,
            )
        }
    }

    fun sortActiveNoteByNearestDate() {
        val state = _uiState.value
        if (!state.isCurrentNoteUnlocked) {
            _uiState.update {
                it.copy(
                    isUtilitiesSheetVisible = false,
                    statusBannerMessage = "Unlock private note before sorting",
                )
            }
            return
        }

        val active = state.activeNote
        val result = NoteDateSorter.sortByNearestDate(active.content)
        if (result.datedCount < 2) {
            _uiState.update {
                it.copy(
                    isUtilitiesSheetVisible = false,
                    statusBannerMessage = "Add 2+ @dates to sort",
                )
            }
            return
        }
        if (!result.changed) {
            _uiState.update {
                it.copy(
                    isUtilitiesSheetVisible = false,
                    statusBannerMessage = "Already sorted by nearest date",
                )
            }
            return
        }

        undoManager.ensureInitialized(active.id, active.content)
        undoManager.recordEdit(
            noteId = active.id,
            newText = result.sortedText,
            selectionStart = 0,
            selectionEnd = 0,
            forceDiscrete = true,
        )

        val updated = active.copy(
            content = result.sortedText,
            updatedAt = System.currentTimeMillis(),
        )
        val nonce = ++snapshotEventCounter
        val snapshot = TextSnapshot(result.sortedText, 0, 0)

        _uiState.update { cur ->
            val updatedNotes = cur.notes.map { if (it.id == updated.id) updated else it }
            val reminderCount = CountdownScheduler.countSchedulableNotes(
                notes = updatedNotes,
                remindersEnabled = cur.countdownRemindersEnabled,
            )
            cur.copy(
                activeNote = updated,
                notes = updatedNotes,
                scheduledReminderCount = reminderCount,
                canUndo = undoManager.canUndo(updated.id),
                canRedo = undoManager.canRedo(updated.id),
                pendingEditorSnapshot = EditorSnapshotEvent(nonce, updated.id, snapshot),
                isUtilitiesSheetVisible = false,
                statusBannerMessage = "Sorted ${result.datedCount} dated items",
            )
        }

        saveTextJob?.cancel()
        saveTextJob = viewModelScope.launch {
            store.saveNote(updated)
            NoteWidget.updateWidgetForNote(getApplication(), updated)
            CountdownScheduler.scheduleForNote(
                context = getApplication(),
                note = updated,
                remindersEnabled = _uiState.value.countdownRemindersEnabled,
            )
        }
    }

    fun selectTheme(index: Int) {
        val current = _uiState.value.activeNote.copy(
            themeIndex = index,
            updatedAt = System.currentTimeMillis()
        )
        _uiState.update {
            it.copy(
                activeNote = current,
                theme = ThemeEngine.getTheme(index),
                isThemeSheetVisible = false
            )
        }

        viewModelScope.launch {
            store.saveNote(current)
            NoteWidget.updateWidgetForNote(getApplication(), current)
        }
    }

    fun createNewNote() {
        viewModelScope.launch {
            val newNote = store.createNote()
            NoteWidget.updateWidgetForNote(getApplication(), newNote)
        }
    }

    fun deleteActiveNote() {
        val noteToDelete = _uiState.value.activeNote.id
        undoManager.clearNote(noteToDelete)
        viewModelScope.launch {
            store.deleteNote(noteToDelete)
            CountdownScheduler.cancelForNote(getApplication(), noteToDelete)
        }
    }

    fun renameActiveNote(newTitle: String) {
        if (newTitle.isBlank()) return
        val current = _uiState.value.activeNote.copy(title = newTitle.trim())
        _uiState.update {
            it.copy(
                activeNote = current,
                isRenameDialogVisible = false
            )
        }
        viewModelScope.launch {
            store.saveNote(current)
            NoteWidget.updateWidgetForNote(getApplication(), current)
            CountdownScheduler.scheduleForNote(
                context = getApplication(),
                note = current,
                remindersEnabled = _uiState.value.countdownRemindersEnabled,
            )
        }
    }

    /**
     * Directly prompts the user to place a home screen widget bound to the current note.
     */
    fun pinActiveNoteToWidget() {
        pinNote(_uiState.value.activeNote)
    }

    fun pinNote(note: Note) {
        val context = getApplication<Application>()
        val appWidgetManager = AppWidgetManager.getInstance(context)

        if (appWidgetManager.isRequestPinAppWidgetSupported) {
            val provider = ComponentName(context, NoteWidgetReceiver::class.java)
            val callbackIntent = Intent(context, PinWidgetReceiver::class.java).apply {
                putExtra("EXTRA_NOTE_ID", note.id)
            }
            val successCallback = PendingIntent.getBroadcast(
                context,
                note.id.hashCode(),
                callbackIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            appWidgetManager.requestPinAppWidget(provider, null, successCallback)
        } else {
            Toast.makeText(
                context,
                "Your launcher does not support direct pinning. Long-press home screen to add.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun applyScannedText(text: String, mode: ScanApplyMode, pinToWidget: Boolean = false) {
        if (text.isBlank()) return
        viewModelScope.launch {
            val remindersEnabled = _uiState.value.countdownRemindersEnabled
            when (mode) {
                ScanApplyMode.NEW_NOTE -> {
                    val firstLine = text.lineSequence()
                        .firstOrNull { it.isNotBlank() }
                        ?.trim()
                        ?.take(20)
                        ?: "Scanned Note"
                    val newNote = store.createNote(title = firstLine)
                    val updated = newNote.copy(
                        content = text,
                        updatedAt = System.currentTimeMillis()
                    )
                    undoManager.ensureInitialized(updated.id, updated.content)
                    store.saveNote(updated)
                    _uiState.update {
                        it.copy(
                            activeNote = updated,
                            canUndo = undoManager.canUndo(updated.id),
                            canRedo = undoManager.canRedo(updated.id),
                        )
                    }
                    NoteWidget.updateWidgetForNote(getApplication(), updated)
                    CountdownScheduler.scheduleForNote(getApplication(), updated, remindersEnabled)
                    maybePromptNotificationPermission(updated, remindersEnabled)
                    if (pinToWidget) {
                        pinNote(updated)
                    }
                }
                ScanApplyMode.REPLACE -> {
                    val activeBefore = _uiState.value.activeNote
                    undoManager.ensureInitialized(activeBefore.id, activeBefore.content)
                    undoManager.recordEdit(
                        noteId = activeBefore.id,
                        newText = text,
                        selectionStart = text.length,
                        selectionEnd = text.length,
                        forceDiscrete = true,
                    )
                    val current = activeBefore.copy(
                        content = text,
                        updatedAt = System.currentTimeMillis()
                    )
                    _uiState.update {
                        it.copy(
                            activeNote = current,
                            canUndo = undoManager.canUndo(current.id),
                            canRedo = undoManager.canRedo(current.id),
                        )
                    }
                    store.saveNote(current)
                    NoteWidget.updateWidgetForNote(getApplication(), current)
                    CountdownScheduler.scheduleForNote(getApplication(), current, remindersEnabled)
                    maybePromptNotificationPermission(current, remindersEnabled)
                    if (pinToWidget) {
                        pinNote(current)
                    }
                }
                ScanApplyMode.APPEND -> {
                    val activeBefore = _uiState.value.activeNote
                    val curText = activeBefore.content
                    val combined = if (curText.isBlank()) text else "$curText\n\n$text"
                    undoManager.ensureInitialized(activeBefore.id, curText)
                    undoManager.recordEdit(
                        noteId = activeBefore.id,
                        newText = combined,
                        selectionStart = combined.length,
                        selectionEnd = combined.length,
                        forceDiscrete = true,
                    )
                    val current = activeBefore.copy(
                        content = combined,
                        updatedAt = System.currentTimeMillis()
                    )
                    _uiState.update {
                        it.copy(
                            activeNote = current,
                            canUndo = undoManager.canUndo(current.id),
                            canRedo = undoManager.canRedo(current.id),
                        )
                    }
                    store.saveNote(current)
                    NoteWidget.updateWidgetForNote(getApplication(), current)
                    CountdownScheduler.scheduleForNote(getApplication(), current, remindersEnabled)
                    maybePromptNotificationPermission(current, remindersEnabled)
                    if (pinToWidget) {
                        pinNote(current)
                    }
                }
            }
        }
    }

    private fun maybePromptNotificationPermission(note: Note, remindersEnabled: Boolean) {
        if (remindersEnabled &&
            !promptedPermissionOnCountdownSave &&
            CountdownReminderCalculator.computeNextReminder(note.content) != null
        ) {
            promptedPermissionOnCountdownSave = true
            _uiState.update {
                it.copy(notificationPermissionTriggerCount = it.notificationPermissionTriggerCount + 1)
            }
        }
    }

    // ── Countdown Reminders Toggle ──────────────────────────

    fun setCountdownRemindersEnabled(enabled: Boolean) {
        val notes = _uiState.value.notes
        val reminderCount = CountdownScheduler.countSchedulableNotes(notes, enabled)
        _uiState.update { state ->
            state.copy(
                countdownRemindersEnabled = enabled,
                scheduledReminderCount = reminderCount,
                notificationPermissionTriggerCount = if (enabled) {
                    state.notificationPermissionTriggerCount + 1
                } else {
                    state.notificationPermissionTriggerCount
                },
            )
        }
        viewModelScope.launch {
            store.setCountdownRemindersEnabled(enabled)
            CountdownScheduler.syncAll(getApplication(), notes, enabled)
        }
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        if (granted) {
            val state = _uiState.value
            CountdownScheduler.syncAll(getApplication(), state.notes, state.countdownRemindersEnabled)
        } else {
            showStatusBanner("Enable notifications in Android Settings for deadline alerts")
        }
    }

    // ── Offline Local Backup & Restore (.json) ──────────────

    fun exportBackupToUri(uri: Uri) {
        val snapshot = _uiState.value
        viewModelScope.launch {
            try {
                val json = BackupManager.exportToJson(
                    notes = snapshot.notes,
                    activeNoteId = snapshot.activeNote.id,
                    activeThemeIndex = snapshot.activeNote.themeIndex,
                    countdownRemindersEnabled = snapshot.countdownRemindersEnabled,
                )
                withContext(Dispatchers.IO) {
                    val outputStream = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Cannot open output stream")
                    outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write(json)
                    }
                }
                val count = snapshot.notes.size
                _uiState.update {
                    it.copy(
                        isUtilitiesSheetVisible = false,
                        statusBannerMessage = "Exported $count note${if (count == 1) "" else "s"} to backup",
                    )
                }
            } catch (_: Exception) {
                showStatusBanner("Export failed: unable to write backup file")
            }
        }
    }

    fun inspectBackupUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    val inputStream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Cannot open input stream")
                    inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        reader.readText()
                    }
                }
                when (val result = BackupManager.parseBackupJson(raw)) {
                    is BackupParseResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isUtilitiesSheetVisible = false,
                                pendingRestoreBackup = result.payload,
                            )
                        }
                    }
                    is BackupParseResult.Error -> {
                        showStatusBanner(result.message)
                    }
                }
            } catch (_: Exception) {
                showStatusBanner("Restore failed: unable to read selected file")
            }
        }
    }

    fun confirmRestoreBackup(mode: RestoreMode) {
        val payload = _uiState.value.pendingRestoreBackup ?: return
        _uiState.update { it.copy(pendingRestoreBackup = null) }

        viewModelScope.launch {
            val app = getApplication<Application>()
            when (mode) {
                RestoreMode.MERGE -> {
                    val existing = store.notes.first()
                    val mergeResult = BackupManager.mergeNotes(existing, payload.notes)
                    store.saveAllNotes(mergeResult.notes)
                    val remindersEnabled = _uiState.value.countdownRemindersEnabled
                    NoteWidget.updateAllWidgets(app)
                    CountdownScheduler.syncAll(app, mergeResult.notes, remindersEnabled)
                    val msg = if (mergeResult.addedCount == 0) {
                        "Backup merged • all notes already present"
                    } else {
                        "Restored ${mergeResult.addedCount} new note${if (mergeResult.addedCount == 1) "" else "s"} (merged)"
                    }
                    showStatusBanner(msg)
                }
                RestoreMode.REPLACE_ALL -> {
                    saveTextJob?.cancel()
                    undoManager.clearAll()
                    payload.notes.forEach { undoManager.ensureInitialized(it.id, it.content) }
                    val existingIds = store.notes.first().map { it.id }
                    existingIds.forEach { CountdownScheduler.cancelForNote(app, it) }

                    val resolvedActive = if (payload.activeNoteId != null) {
                        payload.notes.firstOrNull { it.id == payload.activeNoteId }
                    } else {
                        null
                    } ?: payload.notes.first()

                    _uiState.update { state ->
                        state.copy(
                            notes = payload.notes,
                            activeNote = resolvedActive,
                            theme = ThemeEngine.getTheme(resolvedActive.themeIndex),
                            unlockedNoteIds = emptySet(),
                            countdownRemindersEnabled = payload.countdownRemindersEnabled,
                            scheduledReminderCount = CountdownScheduler.countSchedulableNotes(
                                payload.notes,
                                payload.countdownRemindersEnabled,
                            ),
                            canUndo = false,
                            canRedo = false,
                        )
                    }
                    store.replaceAllNotes(
                        newNotes = payload.notes,
                        newActiveNoteId = resolvedActive.id,
                        remindersEnabled = payload.countdownRemindersEnabled,
                    )
                    NoteWidget.updateAllWidgets(app)
                    CountdownScheduler.syncAll(app, payload.notes, payload.countdownRemindersEnabled)
                    showStatusBanner("Restored ${payload.notes.size} note${if (payload.notes.size == 1) "" else "s"} (replaced all)")
                }
            }
        }
    }

    fun dismissRestoreDialog() {
        _uiState.update { it.copy(pendingRestoreBackup = null) }
    }

    fun showStatusBanner(message: String) {
        _uiState.update { it.copy(statusBannerMessage = message) }
    }

    fun clearStatusBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    fun showUtilitiesSheet() {
        _uiState.update { it.copy(isUtilitiesSheetVisible = true) }
    }

    fun hideUtilitiesSheet() {
        _uiState.update { it.copy(isUtilitiesSheetVisible = false) }
    }

    fun showSearchSheet() {
        _uiState.update { it.copy(isSearchSheetVisible = true) }
    }

    fun hideSearchSheet() {
        _uiState.update { it.copy(isSearchSheetVisible = false) }
    }

    fun showScanSheet(autoLaunchCamera: Boolean = false) {
        _uiState.update { it.copy(isScanSheetVisible = true, autoLaunchCameraOnScan = autoLaunchCamera) }
    }

    fun hideScanSheet() {
        _uiState.update { it.copy(isScanSheetVisible = false, autoLaunchCameraOnScan = false) }
    }

    fun showThemeSheet() {
        _uiState.update { it.copy(isThemeSheetVisible = true) }
    }

    fun hideThemeSheet() {
        _uiState.update { it.copy(isThemeSheetVisible = false) }
    }

    fun showRenameDialog() {
        _uiState.update { it.copy(isRenameDialogVisible = true) }
    }

    fun hideRenameDialog() {
        _uiState.update { it.copy(isRenameDialogVisible = false) }
    }
}
