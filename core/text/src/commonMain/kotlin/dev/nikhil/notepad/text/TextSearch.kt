package dev.nikhil.notepad.text

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

data class SearchQuery(
    val pattern: String,
    val matchCase: Boolean = false,
    val wholeWord: Boolean = false,
    val regex: Boolean = false,
)

/** `[start, end)` of one match. */
data class TextMatch(val start: Int, val end: Int)

sealed interface SearchResult {
    /** [truncated] is true when the search stopped at its match limit. */
    data class Matches(val items: List<TextMatch>, val truncated: Boolean = false) : SearchResult
    data class InvalidPattern(val message: String) : SearchResult

    /** The pattern ran out of time or stack on this text, usually because of nested repetition. */
    data object TooComplex : SearchResult
}

sealed interface ReplaceResult {
    data class Done(val edits: List<TextEdit>) : ReplaceResult
    data class Failed(val reason: SearchResult) : ReplaceResult
}

/**
 * Finds and replaces in a text snapshot. Safe to run off the main thread.
 *
 * Regular expressions run in multi-line mode, so `^` and `$` match at line breaks.
 */
class TextSearch(private val timeLimit: Duration = 5.seconds) {

    fun findAll(text: String, query: SearchQuery, limit: Int = MAX_MATCHES): SearchResult =
        search(text, query) { regex, input ->
            val found = ArrayList<TextMatch>()
            var truncated = false
            for (match in matches(regex, input, query)) {
                if (found.size == limit) {
                    truncated = true
                    break
                }
                found += TextMatch(match.range.first, match.range.last + 1)
            }
            SearchResult.Matches(found, truncated)
        }

    /** Builds the edits that replace every match with [replacement], or only the match at [only]. */
    fun replaceAll(text: String, query: SearchQuery, replacement: String, only: TextMatch? = null): ReplaceResult {
        val edits = ArrayList<TextEdit>()
        val result = search(text, query) { regex, input ->
            for (match in matches(regex, input, query)) {
                val start = match.range.first
                val end = match.range.last + 1
                if (only != null && start < only.start) continue
                if (only != null && start > only.start) break
                edits += TextEdit(start, end, if (query.regex) expand(replacement, match) else replacement)
            }
            SearchResult.Matches(emptyList())
        }
        return if (result is SearchResult.Matches) ReplaceResult.Done(edits) else ReplaceResult.Failed(result)
    }

    private fun matches(regex: Regex, input: CharSequence, query: SearchQuery): Sequence<MatchResult> {
        val all = regex.findAll(input)
        if (!query.wholeWord) return all
        return all.filter { match ->
            if (match.range.isEmpty()) return@filter true
            val before = match.range.first - 1
            val after = match.range.last + 1
            val startsWord = before < 0 || !Words.isWordChar(input[before]) || !Words.isWordChar(input[before + 1])
            val endsWord = after >= input.length || !Words.isWordChar(input[after]) || !Words.isWordChar(input[after - 1])
            startsWord && endsWord
        }
    }

    private fun search(text: String, query: SearchQuery, block: (Regex, CharSequence) -> SearchResult): SearchResult {
        if (query.pattern.isEmpty()) return SearchResult.Matches(emptyList())
        val options = buildSet {
            if (!query.matchCase) add(RegexOption.IGNORE_CASE)
            if (query.regex) add(RegexOption.MULTILINE)
        }
        val regex = try {
            Regex(if (query.regex) query.pattern else Regex.escape(query.pattern), options)
        } catch (error: IllegalArgumentException) {
            return SearchResult.InvalidPattern(error.message?.lineSequence()?.first() ?: "Invalid pattern")
        }
        return try {
            block(regex, if (query.regex) TimedText(text, TimeSource.Monotonic.markNow() + timeLimit) else text)
        } catch (_: SearchTimeout) {
            SearchResult.TooComplex
        } catch (_: Error) {
            // The JVM engine recurses and can overflow the stack on long repeated groups.
            SearchResult.TooComplex
        }
    }

    /** Supports `$1` to `$99`, `$0`, `$$`, `\n`, `\t` and `\\`. Unknown groups become empty. */
    private fun expand(template: String, match: MatchResult): String {
        val out = StringBuilder()
        var index = 0
        while (index < template.length) {
            val char = template[index]
            val next = template.getOrNull(index + 1)
            when {
                char == '\\' && next == 'n' -> { out.append('\n'); index += 2 }
                char == '\\' && next == 't' -> { out.append('\t'); index += 2 }
                char == '\\' && next == '\\' -> { out.append('\\'); index += 2 }
                char == '$' && next == '$' -> { out.append('$'); index += 2 }
                char == '$' && next != null && next in '0'..'9' -> {
                    var number = next - '0'
                    index += 2
                    val second = template.getOrNull(index)
                    if (second != null && second in '0'..'9' && number * 10 + (second - '0') < match.groups.size) {
                        number = number * 10 + (second - '0')
                        index++
                    }
                    if (number < match.groups.size) out.append(match.groups[number]?.value.orEmpty())
                }
                else -> { out.append(char); index++ }
            }
        }
        return out.toString()
    }

    private class SearchTimeout : RuntimeException()

    /** Regex engines can not be cancelled, but they all read their input, so the check sits there. */
    private class TimedText(private val text: String, private val deadline: TimeSource.Monotonic.ValueTimeMark) : CharSequence {
        private var reads = 0
        override val length get() = text.length
        override fun get(index: Int): Char {
            if (++reads and 0xFFFF == 0 && deadline.hasPassedNow()) throw SearchTimeout()
            return text[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
        override fun toString() = text
    }

    companion object {
        const val MAX_MATCHES = 100_000
    }
}
