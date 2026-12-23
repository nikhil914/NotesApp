package dev.nikhil.notepad.text

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextDocumentTest {

    @Test
    fun typingIsUndoneWordByWord() {
        val document = TextDocument()
        val commands = EditorCommands(document)
        "one two".forEach { commands.type(it.toString()) }
        document.undo()
        assertEquals("one ", document.text.toString())
        document.undo()
        assertEquals("", document.text.toString())
        assertFalse(document.canUndo)
        document.redo()
        document.redo()
        assertEquals("one two", document.text.toString())
        assertEquals(7, document.primary.head)
    }

    @Test
    fun movingTheCaretStartsANewUndoStep() {
        val document = TextDocument()
        val commands = EditorCommands(document)
        commands.type("a")
        document.setCaret(0)
        commands.type("b")
        document.undo()
        assertEquals("a", document.text.toString())
    }

    @Test
    fun randomEditsCanAllBeUndoneAndRedone() {
        val random = Random(3)
        val document = TextDocument(Rope.of("start\nof the\ntext\n"))
        val commands = EditorCommands(document)
        val original = document.text.toString()
        val actions = EditorAction.entries - setOf(EditorAction.Undo, EditorAction.Redo)
        var changes: Int
        repeat(3_000) {
            when (random.nextInt(4)) {
                0 -> commands.type(listOf("a", "b", " ", "\n", "xyz", "\t").random(random))
                1 -> document.setCaret(random.nextInt(document.text.length + 1))
                else -> commands.run(actions.random(random))
            }
            assertTrue(document.carets.isNotEmpty())
            assertTrue(document.carets.all { it.start >= 0 && it.end <= document.text.length })
            assertTrue(document.bookmarks.all { it < document.text.lineCount })
            if (document.text.length > 20_000) document.replaceAll(Rope.of("again\n"))
        }
        val final = document.text.toString()
        changes = 0
        while (document.undo()) changes++
        if (changes < 2_000) assertEquals(original, document.text.toString())
        while (document.redo()) changes--
        assertEquals(0, changes)
        assertEquals(final, document.text.toString())
    }

    @Test
    fun savedStateFollowsUndo() {
        val document = TextDocument(Rope.of("a"))
        val commands = EditorCommands(document)
        assertFalse(document.isModified)
        commands.type("b")
        assertTrue(document.isModified)
        document.markSaved()
        assertFalse(document.isModified)
        commands.type("c")
        assertTrue(document.isModified)
        document.undo()
        assertFalse(document.isModified)
    }

    @Test
    fun bookmarksFollowTheirLines() {
        val document = TextDocument(Rope.of("0\n1\n2\n3\n4"))
        document.restoreBookmarks(listOf(1, 3))
        document.replace(0, 0, "new\n")
        assertEquals(listOf(2, 4), document.bookmarks)
        document.replace(document.text.lineStart(1), document.text.lineStart(3), "")
        assertEquals("new\n2\n3\n4", document.text.toString())
        assertEquals(listOf(1, 2), document.bookmarks)
        document.undo()
        document.undo()
        assertEquals(listOf(1, 3), document.bookmarks)
    }

    @Test
    fun overlappingSelectionsMerge() {
        val document = TextDocument(Rope.of("0123456789"))
        document.setCarets(listOf(Caret(1, 4), Caret(3, 6), Caret(8)))
        assertEquals(listOf(Caret(1, 6), Caret(8)), document.carets)
        assertEquals(Caret(8), document.primary)
    }

    @Test
    fun changesDescribeTheLinesTheyTouch() {
        val document = TextDocument(Rope.of("a\nb\nc"))
        val seen = mutableListOf<TextChange>()
        document.onTextChange { seen += it }
        document.replace(2, 4, "x\ny\nz\n")
        document.undo()
        assertEquals(TextChange(2, 4, 8, 1, 1, 3), seen[0])
        assertEquals(TextChange(2, 8, 4, 1, 3, 1), seen[1])
    }
}
