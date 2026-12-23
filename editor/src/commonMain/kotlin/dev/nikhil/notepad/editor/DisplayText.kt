package dev.nikhil.notepad.editor

/**
 * The characters that are drawn for a piece of a line. Tabs become spaces up to the next tab stop
 * and control characters become visible, so offsets on screen and in the document can differ.
 */
internal class DisplayText private constructor(
    val text: String,
    private val toDisplay: IntArray?,
    private val toSource: IntArray?,
    /** Display ranges of the spaces and tabs to mark. */
    val marks: List<IntRange>,
    private val tabs: Set<Int>,
) {
    fun isTab(mark: IntRange): Boolean = mark.first in tabs

    fun displayOffset(source: Int): Int = toDisplay?.get(source.coerceIn(0, toDisplay.lastIndex)) ?: source.coerceIn(0, text.length)

    fun sourceOffset(display: Int): Int = toSource?.get(display.coerceIn(0, toSource.lastIndex)) ?: display.coerceIn(0, text.length)

    companion object {
        fun of(source: String, tabSize: Int, showWhitespace: Boolean): DisplayText {
            val plain = source.none { it < ' ' || it == '\u007F' || (showWhitespace && it == ' ') }
            if (plain) return DisplayText(source, null, null, emptyList(), emptySet())

            val out = StringBuilder(source.length + 16)
            val toDisplay = IntArray(source.length + 1)
            val toSource = ArrayList<Int>(source.length + 16)
            val marks = ArrayList<IntRange>()
            val tabs = HashSet<Int>()
            source.forEachIndexed { index, char ->
                toDisplay[index] = out.length
                val from = out.length
                when {
                    char == '\t' -> {
                        val width = tabSize - out.length % tabSize
                        repeat(width) { out.append(' ') }
                    }
                    char < ' ' -> out.append('\u2400' + char.code)
                    char == '\u007F' -> out.append('\u2421')
                    else -> out.append(char)
                }
                if (out.length > from && (char == '\t' || char == ' ') && showWhitespace) {
                    marks += from until out.length
                    if (char == '\t') tabs += from
                }
                // The right half of a wide tab belongs to the position after it.
                val width = out.length - from
                repeat(width) { step -> toSource += if (step * 2 > width) index + 1 else index }
            }
            toDisplay[source.length] = out.length
            toSource += source.length
            return DisplayText(out.toString(), toDisplay, toSource.toIntArray(), marks, tabs)
        }
    }
}
