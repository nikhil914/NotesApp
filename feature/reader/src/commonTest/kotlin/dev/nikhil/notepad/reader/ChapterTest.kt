package dev.nikhil.notepad.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class ChapterTest {

    private val blocks = listOf(
        Block.Heading("One", 1),
        Block.Paragraph("Teh cat sat down.", listOf(TextSpan(4, 7, SpanKind.Bold), TextSpan(8, 11, SpanKind.Italic))),
        Block.Divider,
        Block.Paragraph("The end."),
    )
    private val chapter = Chapter(blocks, listOf(OriginalPage(1, "a", 0, 1f), OriginalPage(2, "b", 24, 1f)))

    private fun Chapter.words(start: Int, end: Int) = plainText.substring(start, end)

    @Test
    fun positionsStayWithTheirWordsWhenAParagraphChanges() {
        val changed = chapter.withTexts(mapOf(1 to "The big cat sat down."))
        assertEquals("One\n\nThe big cat sat down.\n\nThe end.", changed.plainText)
        val sat = chapter.plainText.indexOf("sat")
        assertEquals("sat", changed.words(chapter.place(sat, changed), chapter.place(sat + 3, changed)))
        val end = chapter.plainText.indexOf("end")
        assertEquals("end", changed.words(chapter.place(end, changed), chapter.place(end + 3, changed)))
        assertEquals(chapter.plainText.length, changed.place(changed.plainText.length, chapter))
        assertEquals(changed.starts[3], changed.pages[1].start)
        val paragraph = changed.blocks[1] as Block.Paragraph
        assertEquals("sat", paragraph.spans.last().let { paragraph.text.substring(it.start, it.end) })
    }

    @Test
    fun aRemovedParagraphLeavesNoGapAndComesBack() {
        val without = chapter.withTexts(mapOf(1 to ""))
        assertEquals("One\n\nThe end.", without.plainText)
        val end = chapter.plainText.indexOf("end")
        assertEquals("end", without.words(chapter.place(end, without), chapter.place(end + 3, without)))
        assertEquals(end, without.place(chapter.place(end, without), chapter))
        assertEquals(0, Chapter(emptyList()).place(5, Chapter(emptyList())))
    }

    @Test
    fun picturesKeepTheirText() {
        assertEquals("One", chapter.withTexts(mapOf(2 to "x")).plainText.take(3))
        assertEquals(Block.Divider, chapter.withTexts(mapOf(2 to "x")).blocks[2])
    }
}
