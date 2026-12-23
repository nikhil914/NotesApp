package dev.nikhil.notepad.narrator

/** `[start, end)` of one piece of the source text, without surrounding white space. */
data class SpeechSegment(val start: Int, val end: Int)

/**
 * Splits text into sentences short enough for any speech engine. Android, for one, rejects more
 * than 4000 characters at a time.
 */
object SpeechSegmenter {

    fun split(text: String, maxLength: Int = 400): List<SpeechSegment> {
        require(maxLength > 0)
        val segments = ArrayList<SpeechSegment>()
        var start = 0
        var index = 0
        while (index < text.length) {
            val endsParagraph = text[index] == '\n' && index + 1 < text.length && text[index + 1] == '\n'
            if (endsParagraph || endsSentence(text, index)) {
                var end = index + 1
                while (end < text.length && text[end] in CLOSING) end++
                addPieces(text, start, end, maxLength, segments)
                start = end
                index = end
            } else {
                index++
            }
        }
        addPieces(text, start, text.length, maxLength, segments)
        return segments
    }

    private fun endsSentence(text: String, index: Int): Boolean {
        val char = text[index]
        if (char in FULL_WIDTH_STOPS) return true
        if (char !in STOPS) return false
        var next = index + 1
        while (next < text.length && text[next] in CLOSING) next++
        if (next < text.length && !text[next].isWhitespace()) return false
        if (char != '.') return true
        val word = text.substring(0, index).takeLastWhile { it.isLetter() || it == '.' }
        return word.lowercase() !in ABBREVIATIONS && !(word.length == 1 && word[0].isUpperCase())
    }

    private fun addPieces(text: String, from: Int, to: Int, maxLength: Int, out: MutableList<SpeechSegment>) {
        var start = from
        var end = to
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        while (end - start > maxLength) {
            val limit = start + maxLength
            val space = text.lastIndexOf(' ', limit)
            var cut = if (space > start) space else limit
            if (cut == limit && text[cut - 1].isHighSurrogate() && cut - 1 > start) cut--
            out += SpeechSegment(start, cut)
            start = cut
            while (start < end && text[start].isWhitespace()) start++
        }
        if (start < end) out += SpeechSegment(start, end)
    }

    private const val STOPS = ".!?…"
    private const val FULL_WIDTH_STOPS = "。！？"
    private const val CLOSING = "\"')]»”’"
    private val ABBREVIATIONS = setOf("mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "e.g", "i.e", "fig", "no")
}
