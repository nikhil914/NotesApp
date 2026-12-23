package dev.nikhil.notepad.narrator

/** Silence after a piece of speech. */
enum class Pause(val millis: Int) { None(60), Sentence(320), Line(420), Paragraph(650), Heading(950), Scene(1_300) }

/** `[start, end)` of one piece of the source text, without surrounding white space. */
data class SpeechSegment(val start: Int, val end: Int, val pause: Pause = Pause.Sentence)

/**
 * Splits text into sentences short enough for any speech engine. Android, for one, rejects more
 * than 4000 characters at a time.
 */
object SpeechSegmenter {

    /** @param minLength joins sentences of one paragraph until they are at least this long. */
    fun split(text: String, maxLength: Int = 400, minLength: Int = 0): List<SpeechSegment> {
        require(maxLength > 0)
        val segments = ArrayList<SpeechSegment>()
        var start = 0
        var index = 0
        while (index < text.length) {
            val pause = pauseAt(text, start, index)
            if (pause != null) {
                var end = index + 1
                // After a line break, a quotation mark opens the next sentence.
                while (text[index] != '\n' && end < text.length && text[end] in CLOSING) end++
                addPieces(text, start, end, maxLength, pause, segments)
                start = end
                index = end
            } else {
                index++
            }
        }
        addPieces(text, start, text.length, maxLength, Pause.Sentence, segments)
        return if (minLength > 0) joined(segments, minLength, maxLength) else segments
    }

    private fun pauseAt(text: String, start: Int, index: Int): Pause? {
        if (text[index] == '\n') {
            var next = index + 1
            while (next < text.length && text[next] in " \t\r") next++
            if (next < text.length && text[next] == '\n') return paragraphEnd(text, start, index)
            // A line that stops early was ended on purpose, as in a list or a verse. Others are only wrapped.
            val lineStart = if (index == 0) 0 else text.lastIndexOf('\n', index - 1) + 1
            val isShort = index - lineStart < SHORT_LINE
            val startsItem = next < text.length && (text[next] in BULLETS || text[next].isDigit())
            return if (isShort || startsItem) Pause.Line else null
        }
        if (!endsSentence(text, index)) return null
        // The line break that follows decides about the pause, so leave the sentence to it.
        var next = index + 1
        while (next < text.length && (text[next] in CLOSING || text[next] in " \t\r")) next++
        if (next >= text.length || text[next] != '\n') return Pause.Sentence
        next++
        while (next < text.length && text[next] in " \t\r") next++
        val endsParagraph = next < text.length && text[next] == '\n'
        return if (endsParagraph) null else Pause.Sentence
    }

    private fun paragraphEnd(text: String, start: Int, end: Int): Pause {
        val content = text.substring(start, end).trim()
        val last = content.trimEnd(*CLOSING.toCharArray()).lastOrNull()
        val isHeading = content.length in 1..LONGEST_HEADING && '\n' !in content && last != null && last !in "$STOPS$FULL_WIDTH_STOPS,;:"
        return if (isHeading) Pause.Heading else Pause.Paragraph
    }

    private fun endsSentence(text: String, index: Int): Boolean {
        val char = text[index]
        if (char in FULL_WIDTH_STOPS) return true
        if (char !in STOPS) return false
        var next = index + 1
        while (next < text.length && text[next] in CLOSING) next++
        if (next < text.length && !text[next].isWhitespace()) return false
        // "Wait!" she said. The sentence goes on in lower case.
        val following = text.substring(next, minOf(next + 3, text.length)).firstOrNull { !it.isWhitespace() }
        if (following != null && following.isLowerCase() && char != '.') return false
        if (char != '.') return true
        val word = text.substring(maxOf(0, index - 12), index).takeLastWhile { it.isLetter() || it == '.' }
        val isInitial = word.length == 1 && word[0].isUpperCase() && word != "I"
        return word.lowercase() !in ABBREVIATIONS && !isInitial
    }

    private fun addPieces(text: String, from: Int, to: Int, maxLength: Int, pause: Pause, out: MutableList<SpeechSegment>) {
        var start = from
        var end = to
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (start == end) {
            // White space alone can still end a paragraph.
            if (pause > Pause.Sentence && out.isNotEmpty() && out.last().pause < pause) out[out.lastIndex] = out.last().copy(pause = pause)
            return
        }
        if ((start until end).none { text[it].isLetterOrDigit() }) {
            // A line of stars or dashes is a break between scenes, not something to read.
            if (out.isNotEmpty()) out[out.lastIndex] = out.last().copy(pause = Pause.Scene)
            return
        }
        while (end - start > maxLength) {
            val cut = cutBefore(text, start, start + maxLength)
            out += SpeechSegment(start, cut, Pause.None)
            start = cut
            while (start < end && text[start].isWhitespace()) start++
        }
        if (start < end) out += SpeechSegment(start, end, pause)
    }

    /** The best place to breathe: after a comma or dash in the second half, otherwise between words. */
    private fun cutBefore(text: String, start: Int, limit: Int): Int {
        for (index in limit - 1 downTo start + (limit - start) / 2) {
            if (text[index] in CLAUSE_ENDS && index + 1 < text.length && text[index + 1].isWhitespace()) return index + 1
        }
        val space = text.lastIndexOf(' ', limit)
        if (space > start) return space
        return if (text[limit - 1].isHighSurrogate() && limit - 1 > start) limit - 1 else limit
    }

    private fun joined(segments: List<SpeechSegment>, minLength: Int, maxLength: Int): List<SpeechSegment> {
        val result = ArrayList<SpeechSegment>()
        for (segment in segments) {
            val last = result.lastOrNull()
            val fits = last != null && last.pause == Pause.Sentence && segment.end - last.start <= maxLength
            val isShort = last != null && (last.end - last.start < minLength || segment.end - segment.start < minLength / 2)
            if (last != null && fits && isShort) result[result.lastIndex] = SpeechSegment(last.start, segment.end, segment.pause) else result += segment
        }
        return result
    }

    private const val SHORT_LINE = 45
    private const val LONGEST_HEADING = 90
    private const val STOPS = ".!?…"
    private const val FULL_WIDTH_STOPS = "。！？।"
    private const val CLOSING = "\"')]»”’"
    private const val CLAUSE_ENDS = ",;:—–"
    private const val BULLETS = "•-*–"
    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "rev", "hon", "gen", "col", "capt", "lt", "sgt", "sr", "jr", "st", "mt",
        "vs", "etc", "e.g", "i.e", "cf", "approx", "fig", "no", "vol", "ch", "pp", "p", "ed", "a.m", "p.m",
    )
}
