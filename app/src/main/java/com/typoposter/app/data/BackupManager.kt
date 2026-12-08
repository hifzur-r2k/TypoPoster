package com.typoposter.app.data

import com.typoposter.app.theme.ThemeEngine
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

enum class RestoreMode {
    MERGE,
    REPLACE_ALL,
}

data class BackupPayload(
    val backupVersion: Int,
    val exportedAt: Long,
    val activeNoteId: String?,
    val activeThemeIndex: Int,
    val countdownRemindersEnabled: Boolean,
    val notes: List<Note>,
)

sealed class BackupParseResult {
    data class Success(val payload: BackupPayload) : BackupParseResult()
    data class Error(val message: String) : BackupParseResult()
}

data class MergeResult(
    val notes: List<Note>,
    val addedCount: Int,
)

/**
 * Pure offline JSON serializer, validator, and merger for Typo Poster backups.
 */
object BackupManager {

    const val CURRENT_BACKUP_VERSION = 1
    private const val APP_IDENTIFIER = "TypoPoster"

    fun defaultBackupFileName(date: LocalDate = LocalDate.now()): String {
        return "TypoPoster_Backup_$date.json"
    }

    fun exportToJson(
        notes: List<Note>,
        activeNoteId: String,
        activeThemeIndex: Int,
        countdownRemindersEnabled: Boolean,
        exportedAt: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject().apply {
            put("app", APP_IDENTIFIER)
            put("backupVersion", CURRENT_BACKUP_VERSION)
            put("exportedAt", exportedAt)
            put(
                "preferences",
                JSONObject().apply {
                    put("activeNoteId", activeNoteId)
                    put("activeThemeIndex", activeThemeIndex)
                    put("countdownRemindersEnabled", countdownRemindersEnabled)
                }
            )
            put(
                "notes",
                JSONArray().apply {
                    notes.forEach { put(it.toJson()) }
                }
            )
        }
        return root.toString(2)
    }

    fun parseBackupJson(rawJson: String): BackupParseResult {
        if (rawJson.isBlank()) {
            return BackupParseResult.Error("Backup file is empty.")
        }

        return try {
            val root = JSONObject(rawJson)
            val appTag = root.optString("app", "")
            if (appTag.isNotBlank() && appTag != APP_IDENTIFIER) {
                return BackupParseResult.Error("Unsupported backup file format.")
            }

            val version = root.optInt("backupVersion", CURRENT_BACKUP_VERSION)
            if (version <= 0) {
                return BackupParseResult.Error("Invalid backup version.")
            }

            val notesArray = root.optJSONArray("notes")
                ?: return BackupParseResult.Error("Backup is missing notes data.")

            val maxThemeIndex = (ThemeEngine.allThemes.size - 1).coerceAtLeast(0)
            val parsedNotes = mutableListOf<Note>()

            for (i in 0 until notesArray.length()) {
                val obj = notesArray.optJSONObject(i)
                    ?: return BackupParseResult.Error("Backup contains malformed note entry.")

                if (!obj.has("content") && !obj.has("title") && !obj.has("id")) {
                    return BackupParseResult.Error("Backup contains invalid note structure.")
                }

                val rawId = obj.optString("id", "").trim()
                val safeId = if (rawId.isNotEmpty()) rawId else UUID.randomUUID().toString()
                val rawTitle = obj.optString("title", "Note").trim()
                val safeTitle = if (rawTitle.isNotEmpty()) rawTitle else "Note"
                val content = obj.optString("content", "")
                val themeIndex = obj.optInt("themeIndex", 0).coerceIn(0, maxThemeIndex)
                val updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                val isLocked = obj.optBoolean("isLocked", false)

                parsedNotes.add(
                    Note(
                        id = safeId,
                        title = safeTitle,
                        content = content,
                        themeIndex = themeIndex,
                        updatedAt = updatedAt,
                        isLocked = isLocked,
                    )
                )
            }

            if (parsedNotes.isEmpty()) {
                return BackupParseResult.Error("Backup file contains no notes.")
            }

            val prefsObj = root.optJSONObject("preferences")
            val activeNoteId = prefsObj?.optString("activeNoteId", "")?.takeIf { it.isNotBlank() }
            val activeThemeIndex = (prefsObj?.optInt("activeThemeIndex", 0) ?: 0)
                .coerceIn(0, maxThemeIndex)
            val remindersEnabled = prefsObj?.optBoolean("countdownRemindersEnabled", true) ?: true
            val exportedAt = root.optLong("exportedAt", System.currentTimeMillis())

            BackupParseResult.Success(
                BackupPayload(
                    backupVersion = version,
                    exportedAt = exportedAt,
                    activeNoteId = activeNoteId,
                    activeThemeIndex = activeThemeIndex,
                    countdownRemindersEnabled = remindersEnabled,
                    notes = parsedNotes,
                )
            )
        } catch (e: Exception) {
            BackupParseResult.Error("Could not read backup: invalid JSON.")
        }
    }

    /**
     * Merges imported notes alongside existing ones without duplicates:
     * - Exact duplicates (same id & content/metadata, or identical title+content+lock) are skipped.
     * - If an imported note shares an ID with a different existing note, a fresh ID is assigned
     *   so neither note overwrites the other.
     */
    fun mergeNotes(existing: List<Note>, imported: List<Note>): MergeResult {
        val merged = existing.toMutableList()
        val usedIds = existing.map { it.id }.toMutableSet()
        var addedCount = 0

        for (candidate in imported) {
            val isDuplicate = merged.any { cur ->
                (cur.id == candidate.id &&
                    cur.title == candidate.title &&
                    cur.content == candidate.content &&
                    cur.themeIndex == candidate.themeIndex &&
                    cur.isLocked == candidate.isLocked) ||
                    (cur.title == candidate.title &&
                        cur.content == candidate.content &&
                        cur.isLocked == candidate.isLocked)
            }
            if (isDuplicate) continue

            val safeNote = if (usedIds.contains(candidate.id)) {
                candidate.copy(id = UUID.randomUUID().toString())
            } else {
                candidate
            }
            usedIds.add(safeNote.id)
            merged.add(safeNote)
            addedCount++
        }

        return MergeResult(notes = merged, addedCount = addedCount)
    }
}
