package com.typoposter.app.date

import java.time.LocalDateTime

data class DateSortResult(
    val sortedText: String,
    val changed: Boolean,
    val datedCount: Int,
)

/**
 * Pure, unit-testable chronological sorter for multi-date notes.
 * - Keeps leading top-level headings (# / ##) at the top.
 * - Keeps trailing summary lines (Total: / Sum: / Subtotal: / ∑) at the bottom.
 * - Partitions body lines into:
 *   1. Active dated lines sorted ascending by nearest trigger timestamp.
 *   2. Active undated lines in original relative order.
 *   3. Completed / struck-through lines (~~...~~) at the bottom in original order.
 * - Strips stray divider-only lines (---) and renumbers active numbered items (1., 2., 3...).
 */
object NoteDateSorter {

    private val LEADING_HEADING_REGEX = Regex("""^\s*#{1,6}\s+.*""")
    private val SUMMARY_LINE_REGEX = Regex(
        """^\s*(?:[*_~`]*)(?:total|sum|subtotal|grand\s*total)\s*[:=]|^\s*∑\b""",
        RegexOption.IGNORE_CASE,
    )
    private val DIVIDER_LINE_REGEX = Regex("""^\s*[-_*—=]{3,}\s*$""")
    private val NUMBERED_PREFIX_REGEX = Regex("""^(\s*)(\d{1,3})([.)]\s+)(.*)$""")
    private val BULLET_PREFIX_REGEX = Regex("""^\s*(?:[•\-]|\[\s*[xX ]?\s*\])\s+""")

    fun sortByNearestDate(
        rawText: String,
        now: LocalDateTime = LocalDateTime.now(),
    ): DateSortResult {
        if (rawText.isBlank()) {
            return DateSortResult(sortedText = rawText, changed = false, datedCount = 0)
        }

        val allLines = rawText.lines()
        val today = now.toLocalDate()
        val nowTime = now.toLocalTime()

        // 1. Anchor leading top-level headings (# / ## / ###)
        var startIdx = 0
        val leadingHeaders = mutableListOf<String>()
        while (startIdx < allLines.size) {
            val line = allLines[startIdx]
            if (line.isBlank() && leadingHeaders.isEmpty()) {
                startIdx++
                continue
            }
            if (LEADING_HEADING_REGEX.matches(line)) {
                leadingHeaders.add(line)
                startIdx++
            } else {
                break
            }
        }

        // 2. Anchor trailing Total: / Sum: lines
        var endIdx = allLines.size - 1
        val trailingTotalsReversed = mutableListOf<String>()
        while (endIdx >= startIdx) {
            val line = allLines[endIdx]
            if (line.isBlank() && trailingTotalsReversed.isEmpty()) {
                endIdx--
                continue
            }
            if (SUMMARY_LINE_REGEX.containsMatchIn(line)) {
                trailingTotalsReversed.add(line)
                endIdx--
            } else {
                break
            }
        }
        val trailingTotals = trailingTotalsReversed.asReversed()

        // 3. Partition middle body lines
        data class DatedItem(
            val line: String,
            val sortKey: LocalDateTime,
        )

        val datedItems = mutableListOf<DatedItem>()
        val undatedLines = mutableListOf<String>()
        val completedLines = mutableListOf<String>()

        for (i in startIdx..endIdx) {
            val line = allLines[i]
            if (line.isBlank()) continue
            if (DIVIDER_LINE_REGEX.matches(line)) continue

            if (isStruckThroughLine(line)) {
                completedLines.add(line)
                continue
            }

            val badges = CountdownHelper.parseAll(line, today = today, nowTime = nowTime)
            if (badges.isNotEmpty()) {
                val triggerTimes = badges.map { badge ->
                    LocalDateTime.of(
                        badge.targetDate,
                        badge.targetTime ?: CountdownReminderCalculator.DEFAULT_REMINDER_TIME,
                    )
                }
                val upcoming = triggerTimes.filter { !it.isBefore(now) }
                val soonest = upcoming.minOrNull() ?: triggerTimes.minOrNull()!!
                datedItems.add(DatedItem(line = line, sortKey = soonest))
            } else {
                undatedLines.add(line)
            }
        }

        if (datedItems.size < 2) {
            return DateSortResult(
                sortedText = rawText,
                changed = false,
                datedCount = datedItems.size,
            )
        }

        val sortedDatedLines = datedItems
            .sortedWith(compareBy { it.sortKey })
            .map { it.line }

        // 4. Smart Auto-Renumbering across active lines (Group 1 + Group 2)
        val combinedActive = sortedDatedLines + undatedLines
        val hasAnyNumbered = combinedActive.any { NUMBERED_PREFIX_REGEX.matches(it) }
        var nextNumber = 1

        fun renumberIfNeeded(lines: List<String>): List<String> {
            if (!hasAnyNumbered) return lines
            return lines.map { line ->
                val m = NUMBERED_PREFIX_REGEX.matchEntire(line)
                if (m != null) {
                    val indent = m.groupValues[1]
                    val sep = m.groupValues[3]
                    val body = m.groupValues[4]
                    val num = nextNumber++
                    "$indent$num$sep$body"
                } else {
                    line
                }
            }
        }

        val renumberedDated = renumberIfNeeded(sortedDatedLines)
        val renumberedUndated = renumberIfNeeded(undatedLines)

        // 5. Reassemble cleanly with minimal single-blank-line group separation where needed
        val output = mutableListOf<String>()
        if (leadingHeaders.isNotEmpty()) {
            output.addAll(leadingHeaders)
            if (renumberedDated.isNotEmpty() || renumberedUndated.isNotEmpty() || completedLines.isNotEmpty()) {
                output.add("")
            }
        }

        output.addAll(renumberedDated)

        if (renumberedUndated.isNotEmpty()) {
            val undatedHasUnnumbered = renumberedUndated.any { !NUMBERED_PREFIX_REGEX.matches(it) }
            if (renumberedDated.isNotEmpty() && undatedHasUnnumbered) {
                output.add("")
            }
            output.addAll(renumberedUndated)
        }

        if (completedLines.isNotEmpty()) {
            if (output.isNotEmpty() && output.last().isNotEmpty()) {
                output.add("")
            }
            output.addAll(completedLines)
        }

        if (trailingTotals.isNotEmpty()) {
            if (output.isNotEmpty() && output.last().isNotEmpty()) {
                output.add("")
            }
            output.addAll(trailingTotals)
        }

        val sortedText = output.joinToString("\n")
        return DateSortResult(
            sortedText = sortedText,
            changed = sortedText != rawText,
            datedCount = datedItems.size,
        )
    }

    internal fun isStruckThroughLine(rawLine: String): Boolean {
        var core = rawLine.trim()
        if (core.isEmpty()) return false
        core = core
            .replace(Regex("""^\d{1,3}[.)]\s+"""), "")
            .replace(BULLET_PREFIX_REGEX, "")
            .trim()
        if (core.length < 4) return false
        return core.startsWith("~~") && core.endsWith("~~")
    }
}
