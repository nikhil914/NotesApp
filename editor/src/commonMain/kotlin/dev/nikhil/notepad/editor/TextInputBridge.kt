package dev.nikhil.notepad.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.nikhil.notepad.text.Caret
import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.TextDocument

/**
 * Connects the platform keyboard to the document.
 *
 * A real but invisible text field holds a small window of text around the caret. The keyboard edits
 * that window, and this class works out what changed and applies it to the document. The keyboard
 * keeps autocorrect, suggestions, swipe typing and composed input, and never sees the whole file.
 */
internal class TextInputBridge(private val state: EditorState) {

    private val document: TextDocument get() = state.document
    private var windowStart = 0

    /** False when the selection does not fit the window and a placeholder stands in for it. */
    private var mirrorsText = true

    var value: TextFieldValue = TextFieldValue()
        private set

    /** Call after each document change. Leaves the field alone when it already matches. */
    fun sync() {
        if (!matches()) rebuild()
    }

    private fun matches(): Boolean {
        val caret = document.primary
        val text = value.text
        if (!mirrorsText || windowStart + text.length > document.text.length) return false
        val selection = value.selection
        if (windowStart + selection.start != caret.anchor || windowStart + selection.end != caret.head) return false
        // Keep some text on both sides, so the keyboard always has context to work with.
        val nearStart = selection.min < 1 && windowStart > 0
        val nearEnd = selection.max == text.length && windowStart + text.length < document.text.lineEnd(document.text.lineAt(caret.end))
        if (nearStart || nearEnd || text.length > MAX_WINDOW) return false
        return document.text.substring(windowStart, windowStart + text.length) == text
    }

    private fun rebuild() {
        val caret = document.primary
        val text = document.text
        state.composition = null
        if (caret.end - caret.start > WINDOW) {
            mirrorsText = false
            value = TextFieldValue(PLACEHOLDER, TextRange(0, PLACEHOLDER.length))
            return
        }
        mirrorsText = true
        // One character of the previous line is included, so Backspace at a line start does something.
        val lineStart = text.lineStart(text.lineAt(caret.start))
        var start = maxOf(lineStart - 1, caret.start - WINDOW, 0)
        var end = minOf(text.lineEnd(text.lineAt(caret.end)), caret.end + WINDOW)
        if (start > 0 && text[start].isLowSurrogate()) start--
        if (end < text.length && text[end].isLowSurrogate()) end++
        windowStart = start
        value = TextFieldValue(text.substring(start, end), TextRange(caret.anchor - start, caret.head - start))
    }

    /** Selection that the field dropped in this frame, in case the reason was losing the focus. */
    private var justCollapsed: List<Caret>? = null

    /**
     * A text field drops its selection when it loses the focus, just before it reports that.
     * The document keeps its selection, so this puts it back.
     */
    fun onFocusLost() {
        justCollapsed?.let { document.setCarets(it) }
        justCollapsed = null
    }

    fun onFrameDrawn() {
        justCollapsed = null
    }

    fun onInput(new: TextFieldValue) {
        val old = value
        value = new
        if (new.text == old.text) {
            if (new.selection != old.selection && mirrorsText) {
                justCollapsed = document.carets.takeIf { new.selection.collapsed && !old.selection.collapsed }
                document.select(windowStart + new.selection.start, windowStart + new.selection.end)
                state.revealCaret()
            }
            updateComposition(new)
            return
        }
        applyDifference(old, new)
        updateComposition(new)
        sync()
        state.touchSelection = false
        state.revealCaret()
    }

    private fun applyDifference(old: TextFieldValue, new: TextFieldValue) {
        // The change always includes the selection, so the shared text is only looked for outside it.
        val selection = old.selection
        val prefixLimit = minOf(selection.min, new.text.length)
        var prefix = 0
        while (prefix < prefixLimit && old.text[prefix] == new.text[prefix]) prefix++
        val suffixLimit = minOf(old.text.length - selection.max, new.text.length - prefix)
        var suffix = 0
        while (suffix < suffixLimit && old.text[old.text.length - 1 - suffix] == new.text[new.text.length - 1 - suffix]) suffix++

        val inserted = new.text.substring(prefix, new.text.length - suffix)
        val before = if (mirrorsText) selection.min - prefix else 0
        val after = if (mirrorsText) old.text.length - suffix - selection.max else 0
        when {
            inserted == "\n" && before == 0 && after == 0 -> state.commands.run(EditorAction.NewLine)
            before == 0 && after == 0 && inserted.isNotEmpty() -> state.commands.type(inserted)
            else -> {
                state.commands.replaceAround(before, after, inserted)
                // Autocorrect can change text behind the caret and leave the caret where it was.
                val caret = new.selection
                if (mirrorsText && document.carets.size == 1) {
                    val target = windowStart + caret.end
                    if (target != document.primary.head && target <= document.text.length) {
                        document.select(windowStart + caret.start, target)
                    }
                }
            }
        }
    }

    private fun updateComposition(new: TextFieldValue) {
        state.composition = new.composition?.takeIf { mirrorsText && !it.collapsed }
            ?.let { TextRange(windowStart + it.min, windowStart + it.max) }
    }

    private companion object {
        const val WINDOW = 1_000
        const val MAX_WINDOW = 4 * WINDOW
        const val PLACEHOLDER = " "
    }
}
