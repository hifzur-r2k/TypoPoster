package com.typoposter.app.date

import com.typoposter.app.data.Note
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ScheduledReminderTarget(
    val tag: String,
    val triggerAt: LocalDateTime,
    val delayMillis: Long,
    val hasExplicitTime: Boolean,
)

data class ScheduledReminderGroup(
    val triggerAt: LocalDateTime,
    val triggerTimestampEpochMs: Long,
    val delayMillis: Long,
    val dueLabel: String,
    val hasExplicitTime: Boolean,
    val matchingTags: List<String>,
)

data class DueLineMatch(
    val lineIndex: Int,
    val cleanedLine: String,
    val hasExplicitTime: Boolean,
)

data class NotificationDisplayContent(
    val title: String,
    val collapsedText: String,
    val expandedText: String,
    val dueLines: List<String>,
)

/**
 * Pure offline calculator and notification content builder reusing [CountdownHelper.parseAll].
 * - Date + time tags fire at exact due time; date-only tags fire at 09:00 AM local time.
 * - Past dates/times relative to [now] are ignored.
 * - Groups all future occurrences inside a note by exact trigger timestamp.
 * - Extracts exact due lines at fire time and formats single/grouped/locked notifications.
 */
object CountdownReminderCalculator {

    val DEFAULT_REMINDER_TIME: LocalTime = LocalTime.of(9, 0)
    private val DAY_MONTH_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    private val TAG_MARKUP_REGEX = Regex("""\[/?h[1-5]\]""")
    private val HEADING_MARKDOWN_REGEX = Regex("""(?:^|(?<=\s))#{1,6}\s+""")
    private val LEADING_BULLET_REGEX = Regex("""^[-•]\s+""")
    private val LEADING_NUMBER_REGEX = Regex("""^\d{1,3}[.)]\s+""")
    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")

    fun computeAllReminders(
        noteContent: String,
        now: LocalDateTime = LocalDateTime.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<ScheduledReminderGroup> {
        if (noteContent.isBlank()) return emptyList()

        val today = now.toLocalDate()
        val nowTime = now.toLocalTime()
        val badges = CountdownHelper.parseAll(noteContent, today = today, nowTime = nowTime)
        if (badges.isEmpty()) return emptyList()

        val futureBadges = badges.mapNotNull { badge ->
            val triggerTime = badge.targetTime ?: DEFAULT_REMINDER_TIME
            val triggerAt = LocalDateTime.of(badge.targetDate, triggerTime)
            val delayMillis = Duration.between(now, triggerAt).toMillis()
            if (delayMillis > 0L) {
                Triple(triggerAt, delayMillis, badge)
            } else {
                null
            }
        }

        if (futureBadges.isEmpty()) return emptyList()

        return futureBadges
            .groupBy { it.first }
            .entries
            .sortedBy { it.key }
            .map { (triggerAt, groupEntries) ->
                val delayMillis = Duration.between(now, triggerAt).toMillis().coerceAtLeast(1L)
                val triggerMs = triggerAt.atZone(zoneId).toInstant().toEpochMilli()
                val hasExplicitTime = groupEntries.any { it.third.targetTime != null }
                val tags = groupEntries.map { it.third.tag }.distinct()
                val dueLabel = formatDueLabel(
                    triggerAt = triggerAt,
                    hasExplicitTime = hasExplicitTime,
                    referenceDate = today,
                )
                ScheduledReminderGroup(
                    triggerAt = triggerAt,
                    triggerTimestampEpochMs = triggerMs,
                    delayMillis = delayMillis,
                    dueLabel = dueLabel,
                    hasExplicitTime = hasExplicitTime,
                    matchingTags = tags,
                )
            }
    }

    fun computeNextReminder(
        noteContent: String,
        now: LocalDateTime = LocalDateTime.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ScheduledReminderTarget? {
        val firstGroup = computeAllReminders(noteContent, now, zoneId).firstOrNull() ?: return null
        return ScheduledReminderTarget(
            tag = firstGroup.matchingTags.first(),
            triggerAt = firstGroup.triggerAt,
            delayMillis = firstGroup.delayMillis,
            hasExplicitTime = firstGroup.hasExplicitTime,
        )
    }

    fun extractDueLines(
        noteContent: String,
        triggerTimestampEpochMs: Long,
        noteUpdatedAtMs: Long = triggerTimestampEpochMs,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<DueLineMatch> {
        if (noteContent.isBlank()) return emptyList()

        val targetTriggerAt = Instant.ofEpochMilli(triggerTimestampEpochMs)
            .atZone(zoneId)
            .toLocalDateTime()
        val targetDate = targetTriggerAt.toLocalDate()
        val targetTime = targetTriggerAt.toLocalTime()
        val rawLines = noteContent.lines()

        fun findMatches(refDate: LocalDate, refTime: LocalTime): List<DueLineMatch> {
            val found = mutableListOf<DueLineMatch>()
            rawLines.forEachIndexed { index, rawLine ->
                if (rawLine.isBlank()) return@forEachIndexed
                val badges = CountdownHelper.parseAll(rawLine, today = refDate, nowTime = refTime)
                val matching = badges.filter { badge ->
                    val candidateTime = badge.targetTime ?: DEFAULT_REMINDER_TIME
                    LocalDateTime.of(badge.targetDate, candidateTime) == targetTriggerAt
                }
                if (matching.isNotEmpty()) {
                    val matchedTags = matching.map { it.tag }
                    val hasTime = matching.any { it.targetTime != null }
                    found.add(
                        DueLineMatch(
                            lineIndex = index,
                            cleanedLine = cleanLine(rawLine, matchedTags),
                            hasExplicitTime = hasTime,
                        )
                    )
                }
            }
            return found
        }

        val primary = findMatches(targetDate, targetTime)
        if (primary.isNotEmpty()) return primary

        // Fallback for relative tags like @tomorrow scheduled from note.updatedAt's day
        val updatedDate = Instant.ofEpochMilli(noteUpdatedAtMs).atZone(zoneId).toLocalDate()
        return if (updatedDate != targetDate) {
            findMatches(updatedDate, targetTime)
        } else {
            emptyList()
        }
    }

    fun buildNotificationContent(
        note: Note,
        triggerTimestampEpochMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): NotificationDisplayContent? {
        val matches = extractDueLines(
            noteContent = note.content,
            triggerTimestampEpochMs = triggerTimestampEpochMs,
            noteUpdatedAtMs = note.updatedAt,
            zoneId = zoneId,
        )
        if (matches.isEmpty()) return null

        // Strict Privacy Guard: locked notes NEVER leak title or any body lines
        if (note.isLocked) {
            return NotificationDisplayContent(
                title = "Locked Note · Reminder due",
                collapsedText = "Unlock TypoPoster to view details",
                expandedText = "Unlock TypoPoster to view details",
                dueLines = emptyList(),
            )
        }

        val targetTriggerAt = Instant.ofEpochMilli(triggerTimestampEpochMs)
            .atZone(zoneId)
            .toLocalDateTime()
        val hasExplicitTime = matches.any { it.hasExplicitTime }
        val dueLabel = formatDueLabel(
            triggerAt = targetTriggerAt,
            hasExplicitTime = hasExplicitTime,
            referenceDate = targetTriggerAt.toLocalDate(),
        )
        val safeTitle = note.title.ifBlank { "Note" }
        val rawLines = note.content.lines()

        return if (matches.size == 1) {
            val item = matches.first()
            var primary = item.cleanedLine
            val nextContext = rawLines
                .drop(item.lineIndex + 1)
                .map { cleanLine(it, emptyList(), stripAllCountdownTags = true, referenceDate = targetTriggerAt.toLocalDate()) }
                .firstOrNull { it.isNotBlank() }
            val prevContext = if (nextContext == null) {
                rawLines
                    .take(item.lineIndex)
                    .asReversed()
                    .map { cleanLine(it, emptyList(), stripAllCountdownTags = true, referenceDate = targetTriggerAt.toLocalDate()) }
                    .firstOrNull { it.isNotBlank() }
            } else null
            val nearbyContext = nextContext ?: prevContext

            if (primary.length < 8) {
                primary = when {
                    primary.isBlank() -> nearbyContext ?: "Countdown reminder is due"
                    !nearbyContext.isNullOrBlank() -> "$primary — $nearbyContext"
                    else -> primary
                }
            }

            val nonBlankLineCount = rawLines.count { it.isNotBlank() }
            val expanded = if (nonBlankLineCount <= 3 && !nearbyContext.isNullOrBlank() && !primary.contains(nearbyContext)) {
                "$primary\n$nearbyContext"
            } else {
                primary
            }

            NotificationDisplayContent(
                title = "$safeTitle · $dueLabel",
                collapsedText = primary,
                expandedText = expanded,
                dueLines = listOf(primary),
            )
        } else {
            val cleanedItems = matches.mapIndexed { idx, match ->
                match.cleanedLine.ifBlank { "Reminder ${idx + 1}" }
            }
            val compactItems = cleanedItems.map { stripLeadingListMarker(it) }
            val collapsed = compactItems.joinToString(", ")
            val expanded = cleanedItems.joinToString("\n") { "• $it" }

            NotificationDisplayContent(
                title = "$safeTitle · ${matches.size} due ($dueLabel)",
                collapsedText = collapsed,
                expandedText = expanded,
                dueLines = cleanedItems,
            )
        }
    }

    fun cleanLine(
        rawLine: String,
        matchedTags: List<String>,
        stripAllCountdownTags: Boolean = false,
        referenceDate: LocalDate = LocalDate.now(),
    ): String {
        var cleaned = rawLine

        val tagsToStrip = if (stripAllCountdownTags) {
            (matchedTags + CountdownHelper.parseAll(rawLine, today = referenceDate).map { it.tag }).distinct()
        } else {
            matchedTags
        }

        for (tag in tagsToStrip.sortedByDescending { it.length }) {
            cleaned = cleaned.replace(tag, "", ignoreCase = true)
        }

        cleaned = cleaned
            .replace(TAG_MARKUP_REGEX, "")
            .replace("**", "")
            .replace("*", "")
            .trim()
            .replace(HEADING_MARKDOWN_REGEX, "")
            .replace(LEADING_BULLET_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()

        // Trim dangling separators if an @tag sat after punctuation at the end (e.g. "Pay rent, ")
        cleaned = cleaned.trimEnd(',', '-', ':', ';', '—').trim()
        return cleaned
    }

    fun stripLeadingListMarker(line: String): String {
        return line
            .replace(LEADING_NUMBER_REGEX, "")
            .replace(LEADING_BULLET_REGEX, "")
            .trim()
    }

    fun formatDueLabel(
        triggerAt: LocalDateTime,
        hasExplicitTime: Boolean,
        referenceDate: LocalDate = LocalDate.now(),
    ): String {
        return if (hasExplicitTime) {
            if (triggerAt.toLocalDate() == referenceDate) {
                CountdownHelper.formatDisplayTime(triggerAt.toLocalTime())
            } else {
                "${triggerAt.toLocalDate().format(DAY_MONTH_FORMATTER)} · ${CountdownHelper.formatDisplayTime(triggerAt.toLocalTime())}"
            }
        } else {
            triggerAt.toLocalDate().format(DAY_MONTH_FORMATTER)
        }
    }
}
