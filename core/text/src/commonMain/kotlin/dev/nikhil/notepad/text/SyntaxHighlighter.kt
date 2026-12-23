package dev.nikhil.notepad.text

/**
 * Keeps the lexer state at the start of each line, so drawing a screen only tokenizes the lines on
 * it. After an edit, only states from the changed line on are recomputed, and only when needed.
 */
class SyntaxHighlighter(private val language: Language) {

    private var states = IntArray(64)
    private var known = 1

    /** Call for each change, before asking for tokens again. */
    fun onTextChange(change: TextChange) {
        known = minOf(known, change.firstLine + 1)
    }

    /**
     * Tokens of [line], or null when the highlighter still has to read a long way to reach it. In
     * that case call [advance] in small steps and ask again.
     */
    fun tokens(text: Rope, line: Int, lineText: String): List<Token>? {
        val lexer = language.lexer ?: return emptyList()
        if (lineText.length > MAX_LINE_LENGTH) return emptyList()
        if (line >= known) advance(text, minOf(line, known + LINES_PER_STEP))
        if (line >= known) return null
        val result = lexer.tokenize(lineText, states[line])
        if (line + 1 == known) remember(result.endState)
        return result.tokens
    }

    /** Reads up to [line]. Returns true once its state is known. */
    fun advance(text: Rope, line: Int): Boolean {
        val lexer = language.lexer ?: return true
        val target = minOf(line, text.lineCount - 1)
        while (known <= target) {
            val previous = known - 1
            val tooLong = text.lineEnd(previous) - text.lineStart(previous) > MAX_LINE_LENGTH
            remember(if (tooLong) states[previous] else lexer.tokenize(text.lineText(previous), states[previous]).endState)
        }
        return target < known
    }

    /** How far [advance] has read. */
    val knownLines: Int get() = known

    private fun remember(state: Int) {
        if (known == states.size) states = states.copyOf(states.size * 2)
        states[known++] = state
    }

    companion object {
        const val LINES_PER_STEP = 5_000
        private const val MAX_LINE_LENGTH = 20_000
    }
}
