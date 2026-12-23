package dev.nikhil.notepad.text

/**
 * Finds the character boundaries a person expects when moving or deleting. Covers surrogate pairs,
 * combining marks, variation selectors, skin tones, joined emoji and flags. It is not a full
 * implementation of UAX #29.
 */
internal object Graphemes {

    fun next(rope: Rope, offset: Int): Int {
        if (offset >= rope.length) return rope.length
        val first = codePointAt(rope, offset)
        var end = offset + size(first)
        if (isFlag(first) && end < rope.length) {
            val second = codePointAt(rope, end)
            if (isFlag(second)) return end + size(second)
        }
        while (end < rope.length) {
            val code = codePointAt(rope, end)
            end = when {
                code == ZWJ && end + 1 < rope.length && rope[end + 1] != '\n' ->
                    end + 1 + size(codePointAt(rope, end + 1))
                extends(code) -> end + size(code)
                else -> return end
            }
        }
        return end
    }

    fun previous(rope: Rope, offset: Int): Int {
        if (offset <= 0) return 0
        // Walk back to a safe starting point, then forward to the last boundary before the offset.
        var start = offset
        var steps = 0
        while (start > 0 && steps < MAX_LOOKBACK) {
            start = stepBack(rope, start)
            steps++
            if (rope[start] == '\n') break
        }
        var boundary = start
        while (true) {
            val next = next(rope, boundary)
            if (next >= offset) return boundary
            boundary = next
        }
    }

    private fun stepBack(rope: Rope, offset: Int): Int {
        val index = offset - 1
        return if (index > 0 && rope[index].isLowSurrogate() && rope[index - 1].isHighSurrogate()) index - 1 else index
    }

    private fun codePointAt(rope: Rope, offset: Int): Int {
        val high = rope[offset]
        if (high.isHighSurrogate() && offset + 1 < rope.length) {
            val low = rope[offset + 1]
            if (low.isLowSurrogate()) return ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
        }
        return high.code
    }

    private fun size(codePoint: Int) = if (codePoint >= 0x10000) 2 else 1

    private fun isFlag(code: Int) = code in 0x1F1E6..0x1F1FF

    private fun extends(code: Int): Boolean = when {
        code < 0x300 -> false
        code == ZWJ || code in 0xFE00..0xFE0F || code in 0x1F3FB..0x1F3FF || code in 0xE0020..0xE007F -> true
        code >= 0x10000 -> false
        else -> when (code.toChar().category) {
            CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.COMBINING_SPACING_MARK -> true
            else -> false
        }
    }

    private const val ZWJ = 0x200D
    private const val MAX_LOOKBACK = 24
}
