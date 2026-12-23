package dev.nikhil.notepad.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.nikhil.notepad.text.Caret
import dev.nikhil.notepad.text.EditorCommands
import dev.nikhil.notepad.text.Languages
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.TextDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plays the part of an on-screen keyboard: it edits the window it is shown. */
class TextInputBridgeTest {

    private class Keyboard(text: String, caret: Int) {
        val document = TextDocument(Rope.of(text)).apply { setCaret(caret) }
        val state = EditorState(document, EditorCommands(document), Languages.PlainText)
        val bridge = TextInputBridge(state).apply { sync() }
        val text get() = document.text.toString()

        fun send(text: String, start: Int, end: Int = start, composition: TextRange? = null) =
            bridge.onInput(TextFieldValue(text, TextRange(start, end), composition))
    }

    @Test
    fun showsTheCaretLineAndTheBreakBeforeIt() {
        val keyboard = Keyboard("one\ntwo\nthree", 5)
        assertEquals("\ntwo", keyboard.bridge.value.text)
        assertEquals(TextRange(2), keyboard.bridge.value.selection)
    }

    @Test
    fun typesAtTheCaret() {
        val keyboard = Keyboard("one\ntwo", 7)
        keyboard.send("\ntwo!", 5)
        assertEquals("one\ntwo!", keyboard.text)
        assertEquals(8, keyboard.document.primary.head)
    }

    @Test
    fun backspaceAtTheLineStartJoinsLines() {
        val keyboard = Keyboard("one\ntwo", 4)
        keyboard.send("two", 0)
        assertEquals("onetwo", keyboard.text)
        assertEquals(3, keyboard.document.primary.head)
    }

    @Test
    fun enterKeepsTheIndentation() {
        val keyboard = Keyboard("    one", 7)
        keyboard.send("    one\n", 8)
        assertEquals("    one\n    ", keyboard.text)
        assertEquals("\n    ", keyboard.bridge.value.text)
    }

    @Test
    fun autocorrectReplacesTheWordBeforeTheCaret() {
        val keyboard = Keyboard("say teh", 7)
        keyboard.send("say the ", 8)
        assertEquals("say the ", keyboard.text)
        assertEquals(8, keyboard.document.primary.head)
    }

    @Test
    fun composedTextIsReplacedUntilItIsDone() {
        val keyboard = Keyboard("", 0)
        keyboard.send("n", 1, composition = TextRange(0, 1))
        keyboard.send("に", 1, composition = TextRange(0, 1))
        assertEquals(TextRange(0, 1), keyboard.state.composition)
        keyboard.send("に", 1)
        assertNull(keyboard.state.composition)
        assertEquals("に", keyboard.text)
    }

    @Test
    fun typesAtEveryCaret() {
        val keyboard = Keyboard("a\nb", 0)
        keyboard.document.setCarets(listOf(Caret(1), Caret(3)))
        keyboard.bridge.sync()
        keyboard.send("\nb;", 3)
        assertEquals("a;\nb;", keyboard.text)
    }

    @Test
    fun aLongSelectionIsReplacedAsAWhole() {
        val keyboard = Keyboard("x".repeat(5_000), 0)
        keyboard.document.select(0, 5_000)
        keyboard.bridge.sync()
        assertTrue(keyboard.bridge.value.text.length < 10)
        keyboard.send("y", 1)
        assertEquals("y", keyboard.text)
    }

    @Test
    fun aVeryLongLineIsShownInPart() {
        val keyboard = Keyboard("x".repeat(100_000), 50_000)
        assertTrue(keyboard.bridge.value.text.length < 5_000)
        val shown = keyboard.bridge.value
        keyboard.send(shown.text.replaceRange(shown.selection.start, shown.selection.start, "!"), shown.selection.start + 1)
        assertEquals('!', keyboard.document.text[50_000])
        assertEquals(50_001, keyboard.document.primary.head)
    }

    @Test
    fun losingTheFocusKeepsTheSelection() {
        val keyboard = Keyboard("one two", 0)
        keyboard.document.select(0, 3)
        keyboard.bridge.sync()
        keyboard.send("one two", 3)
        keyboard.bridge.onFocusLost()
        assertEquals(3, keyboard.document.primary.let { it.end - it.start })
    }
}
