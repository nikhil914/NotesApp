package dev.nikhil.notepad.text

import kotlin.test.Test
import kotlin.test.assertEquals

class EditorCommandsTest {

    private fun editor(text: String, vararg carets: Caret, rules: EditingRules = EditingRules()): EditorCommands {
        val document = TextDocument(Rope.of(text))
        if (carets.isNotEmpty()) document.setCarets(carets.toList())
        return EditorCommands(document, rules)
    }

    private val EditorCommands.content get() = document.text.toString()

    @Test
    fun typesAtEveryCaret() {
        val editor = editor("ab\ncd\nef", Caret(0), Caret(3), Caret(6))
        editor.type("-")
        editor.type(">")
        assertEquals("->ab\n->cd\n->ef", editor.content)
        editor.run(EditorAction.DeleteLeft)
        assertEquals("-ab\n-cd\n-ef", editor.content)
    }

    @Test
    fun columnSelectionCopiesAndPastesLineByLine() {
        val editor = editor("one1\ntwo2\nsix6")
        editor.selectColumn(0, 0, 2, 3)
        assertEquals("one\ntwo\nsix", editor.copyText())
        editor.document.setCarets(listOf(Caret(4), Caret(9), Caret(14)))
        editor.paste("one\ntwo\nsix")
        assertEquals("one1one\ntwo2two\nsix6six", editor.content)
    }

    @Test
    fun newLineKeepsIndent() {
        val editor = editor("    if (x)", Caret(10))
        editor.run(EditorAction.NewLine)
        assertEquals("    if (x)\n    ", editor.content)
        assertEquals(15, editor.document.primary.head)
    }

    @Test
    fun tabMovesToTheNextTabStopAndIndentsBlocks() {
        val editor = editor("ab", Caret(2))
        editor.run(EditorAction.Tab)
        assertEquals("ab  ", editor.content)

        val block = editor("a\n\nb\nc", Caret(0, 5))
        block.run(EditorAction.Tab)
        assertEquals("    a\n\n    b\nc", block.content)
        block.run(EditorAction.Outdent)
        assertEquals("a\n\nb\nc", block.content)
        assertEquals(Caret(0, 5), block.document.primary)
    }

    @Test
    fun verticalMovesRememberTheColumn() {
        val editor = editor("long line\nx\nlong line", Caret(7))
        editor.run(EditorAction.MoveDown)
        assertEquals(11, editor.document.primary.head)
        editor.run(EditorAction.MoveDown)
        assertEquals(19, editor.document.primary.head)
    }

    @Test
    fun deletesWholeEmojiAndAccents() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val flag = "\uD83C\uDDEE\uD83C\uDDF3"
        val editor = editor("a$family${flag}e\u0301", Caret(0))
        editor.run(EditorAction.MoveDocumentEnd)
        editor.run(EditorAction.DeleteLeft)
        assertEquals("a$family$flag", editor.content)
        editor.run(EditorAction.DeleteLeft)
        assertEquals("a$family", editor.content)
        editor.run(EditorAction.DeleteLeft)
        assertEquals("a", editor.content)
    }

    @Test
    fun movesByWord() {
        val editor = editor("foo.bar  baz\nqux", Caret(0))
        val stops = generateSequence {
            editor.run(EditorAction.MoveWordRight)
            editor.document.primary.head
        }.take(6).toList()
        assertEquals(listOf(3, 4, 9, 12, 13, 16), stops)
    }

    @Test
    fun lineOperations() {
        val editor = editor("b\na\nb\n", Caret(0))
        editor.run(EditorAction.SortAscending)
        assertEquals("a\nb\nb\n", editor.content)
        editor.run(EditorAction.RemoveDuplicateLines)
        assertEquals("a\nb\n", editor.content)
        editor.run(EditorAction.DuplicateLine)
        assertEquals("a\na\nb\n", editor.content)
        assertEquals(2, editor.document.primary.head)
        editor.run(EditorAction.MoveLineDown)
        assertEquals("a\nb\na\n", editor.content)
        editor.run(EditorAction.DeleteLine)
        assertEquals("a\nb\n", editor.content)
        editor.run(EditorAction.MoveDocumentStart)
        editor.run(EditorAction.JoinLines)
        assertEquals("a b\n", editor.content)
    }

    @Test
    fun deletesTheLastLineWithItsBreak() {
        val editor = editor("a\nb", Caret(3))
        editor.run(EditorAction.DeleteLine)
        assertEquals("a", editor.content)
    }

    @Test
    fun togglesComments() {
        val editor = editor("  a\n\n    b", Caret(0, 9), rules = EditingRules(lineComment = "//"))
        editor.run(EditorAction.ToggleComment)
        assertEquals("  // a\n\n  //   b", editor.content)
        editor.run(EditorAction.ToggleComment)
        assertEquals("  a\n\n    b", editor.content)
    }

    @Test
    fun selectsNextOccurrences() {
        val editor = editor("cat dog cat bird cat", Caret(1))
        repeat(3) { editor.run(EditorAction.SelectNextOccurrence) }
        assertEquals(3, editor.document.carets.size)
        editor.type("cow")
        assertEquals("cow dog cow bird cow", editor.content)
    }

    @Test
    fun keyboardReplacementsReachBothSidesOfTheCaret() {
        val editor = editor("teh quick", Caret(3))
        editor.replaceAround(before = 3, after = 0, input = "the")
        assertEquals("the quick", editor.content)
        assertEquals(3, editor.document.primary.head)
    }

    @Test
    fun copyWithoutSelectionTakesTheLine() {
        val editor = editor("one\ntwo\n", Caret(5))
        assertEquals("two\n", editor.copyText())
        assertEquals("two\n", editor.cutText())
        assertEquals("one\n", editor.content)
    }

    @Test
    fun macrosReplay() {
        val recorder = MacroRecorder()
        val editor = editor("a\nb\nc", Caret(0))
        recorder.start()
        fun insert(text: String) { recorder.record(MacroStep.Insert(text)); editor.type(text) }
        fun act(action: EditorAction) { recorder.record(MacroStep.Run(action)); editor.run(action) }
        insert("-"); insert(" ")
        act(EditorAction.MoveDown)
        act(EditorAction.MoveLineStart)
        val steps = recorder.stop()
        assertEquals(3, steps.size)
        editor.play(steps, times = 1)
        assertEquals("- a\n- b\nc", editor.content)
    }
}
