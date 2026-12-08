package com.typoposter.app.data

data class NoteSearchResult(
    val note: Note,
    val titleMatched: Boolean,
    val totalMatchCount: Int,
    val matchingLines: List<String>,
    val isLocked: Boolean,
)

/**
 * Pure, offline search engine across notes.
 * - Case-insensitive substring matching for English, Hinglish, Hindi (Devanagari), amounts, and @date tokens.
 * - Strips raw markdown syntax (**, *, ~~, ##, [h1]..[h5]) from preview snippets while preserving @date tags.
 * - Biometric Lock Privacy Guard: NEVER searches inside or reveals body text of locked notes.
 */
object NoteSearchHelper {

    private const val MAX_PREVIEW_LINES = 3
    private val HIGHLIGHT_TAG_REGEX = Regex("""\[/?h[1-5]\]""")
    private val HEADING_HASH_REGEX = Regex("""(?:^|(?<=\s))#{1,6}\s+""")
    private val MULTI_SPACE_REGEX = Regex("""[ \t]{2,}""")

    fun search(notes: List<Note>, query: String): List<NoteSearchResult> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty() || notes.isEmpty()) return emptyList()

        val results = mutableListOf<NoteSearchResult>()

        for (note in notes) {
            val titleMatchCount = countOccurrences(note.title, trimmedQuery)

            if (note.isLocked) {
                // Strict privacy: locked notes match ONLY on visible title and never leak body lines
                if (titleMatchCount > 0) {
                    results.add(
                        NoteSearchResult(
                            note = note,
                            titleMatched = true,
                            totalMatchCount = titleMatchCount,
                            matchingLines = emptyList(),
                            isLocked = true,
                        )
                    )
                }
                continue
            }

            val previewLines = mutableListOf<String>()
            var bodyMatchCount = 0

            for (rawLine in note.content.lines()) {
                if (rawLine.isBlank()) continue
                val cleaned = stripMarkdownForPreview(rawLine)
                if (cleaned.isEmpty()) continue

                val lineMatches = countOccurrences(cleaned, trimmedQuery)
                if (lineMatches > 0) {
                    bodyMatchCount += lineMatches
                    if (previewLines.size < MAX_PREVIEW_LINES) {
                        previewLines.add(cleaned)
                    }
                }
            }

            val totalMatches = titleMatchCount + bodyMatchCount
            if (totalMatches > 0) {
                results.add(
                    NoteSearchResult(
                        note = note,
                        titleMatched = titleMatchCount > 0,
                        totalMatchCount = totalMatches,
                        matchingLines = previewLines,
                        isLocked = false,
                    )
                )
            }
        }

        return results.sortedWith(
            compareByDescending<NoteSearchResult> { it.titleMatched }
                .thenByDescending { it.totalMatchCount }
                .thenByDescending { it.note.updatedAt }
        )
    }

    fun stripMarkdownForPreview(rawLine: String): String {
        return rawLine
            .replace(HIGHLIGHT_TAG_REGEX, "")
            .replace("**", "")
            .replace("~~", "")
            .replace("*", "")
            .trim()
            .replace(HEADING_HASH_REGEX, "")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun countOccurrences(text: String, query: String): Int {
        if (text.isEmpty() || query.isEmpty()) return 0
        var count = 0
        var index = 0
        while (true) {
            val found = text.indexOf(query, startIndex = index, ignoreCase = true)
            if (found < 0) break
            count++
            index = found + query.length
        }
        return count
    }
}
