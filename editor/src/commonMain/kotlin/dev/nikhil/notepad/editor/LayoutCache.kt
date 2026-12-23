package dev.nikhil.notepad.editor

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import dev.nikhil.notepad.text.Token
import dev.nikhil.notepad.text.TokenType

/** Remembers recent line layouts, so scrolling and typing only measure what is new. */
internal class LayoutCache {

    private data class Key(val text: String, val tokens: List<Token>)

    private val entries = LinkedHashMap<Key, Pair<DisplayText, TextLayoutResult>>()
    private val numbers = HashMap<Pair<Int, Boolean>, TextLayoutResult>()
    private var setup: EditorState.Setup? = null
    private var width = 0
    private var digit = 0f

    fun get(text: String, tokens: List<Token>, setup: EditorState.Setup, wrapWidth: Int): Pair<DisplayText, TextLayoutResult> {
        reset(setup)
        if (wrapWidth != width) {
            entries.clear()
            width = wrapWidth
        }
        val key = Key(text, tokens)
        entries.remove(key)?.let { found ->
            entries[key] = found
            return found
        }
        val options = setup.options
        val display = DisplayText.of(text, options.tabSize, options.showWhitespace)
        val layout = setup.measurer.measure(
            text = styled(display, tokens, options),
            style = options.textStyle,
            softWrap = options.wordWrap,
            constraints = if (options.wordWrap) Constraints(maxWidth = wrapWidth) else Constraints(),
            skipCache = true,
        )
        val result = display to layout
        entries[key] = result
        if (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
        return result
    }

    fun lineNumber(number: Int, active: Boolean, setup: EditorState.Setup): TextLayoutResult {
        reset(setup)
        if (numbers.size > MAX_ENTRIES) numbers.clear()
        return numbers.getOrPut(number to active) {
            val colors = setup.options.colors
            setup.measurer.measure(
                number.toString(),
                setup.options.textStyle.copy(color = if (active) colors.gutterActiveText else colors.gutterText),
                skipCache = true,
            )
        }
    }

    fun digitWidth(setup: EditorState.Setup): Float {
        reset(setup)
        if (digit == 0f) digit = setup.measurer.measure("0000000000", setup.options.textStyle, skipCache = true).size.width / 10f
        return digit
    }

    private fun reset(newSetup: EditorState.Setup) {
        if (newSetup == setup) return
        setup = newSetup
        entries.clear()
        numbers.clear()
        digit = 0f
    }

    private fun styled(display: DisplayText, tokens: List<Token>, options: EditorOptions): AnnotatedString {
        if (tokens.isEmpty()) return AnnotatedString(display.text)
        val spans = ArrayList<AnnotatedString.Range<SpanStyle>>(tokens.size)
        for (token in tokens) {
            val start = display.displayOffset(token.start)
            val end = display.displayOffset(token.end)
            if (start < end) spans += AnnotatedString.Range(styleOf(token.type, options), start, end)
        }
        return AnnotatedString(display.text, spans)
    }

    private fun styleOf(type: TokenType, options: EditorOptions) = SpanStyle(
        color = options.colors.tokens[type] ?: options.colors.text,
        fontWeight = if (type == TokenType.Heading || type == TokenType.Emphasis) FontWeight.SemiBold else null,
        fontStyle = if (type == TokenType.Comment) FontStyle.Italic else null,
    )

    private companion object {
        const val MAX_ENTRIES = 600
    }
}
