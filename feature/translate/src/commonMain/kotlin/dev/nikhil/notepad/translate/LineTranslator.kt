package dev.nikhil.notepad.translate

/**
 * Translates text line by line and leaves its shape alone: blank lines, indents, bullets and numbers stay.
 *
 * @param sentences splits a line into ranges that the engine can handle one at a time.
 */
class LineTranslator(private val engine: TranslationEngine, private val sentences: (String) -> List<IntRange>) {

    suspend fun translate(line: String, from: String, to: String): String {
        val start = MARKER.matchAt(line, 0)?.value?.length ?: 0
        val end = line.trimEnd().length
        if (start >= end || line.none { it.isLetter() }) return line
        val body = line.substring(start, end)
        val result = StringBuilder(line.substring(0, start))
        var last = -1
        for (range in sentences(body)) {
            if (last >= 0 && to !in SPACELESS) result.append(' ')
            result.append(engine.translate(body.substring(range), from, to).trim())
            last = range.last
        }
        if (last < 0) return line
        return result.append(line, end, line.length).toString()
    }

    private companion object {
        /** Indent, then quote marks, a bullet, a heading sign or a number, and a check box. */
        val MARKER = Regex("""\s*(?:(?:>\s*)+|[-*+•–]\s+|#{1,6}\s+|\d{1,3}[.)]\s+)?(?:\[[ xX]]\s+)?""")

        /** Languages that put no space between sentences. */
        val SPACELESS = setOf("zh", "ja", "th")
    }
}
