package dev.nikhil.notepad.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class PdfTextTest {

    private val lines = ArrayList<PdfLine>()

    /** Lines of 60 characters reach the right edge of the text. */
    private fun line(text: String, y: Float, left: Float = 50f, size: Float = 10f) {
        lines += PdfLine(text, left, y - size * 0.75f, left + text.length * size * 0.5f, y + size * 0.2f, size)
    }

    private fun page(): PdfPage = PdfPage(400f, 600f, lines.toList()).also { lines.clear() }

    private fun chapter(vararg pages: PdfPage) = PdfText(pages.withIndex().associate { it.index to it.value }).chapter(pages.indices) { "p$it" }

    private fun full(start: String) = start.padEnd(60, 'x')

    @Test
    fun linesBecomeParagraphs() {
        line(full("It was a dark and stormy night and the rain "), 100f)
        line("fell in torrents.", 112f)
        line(full("Then it stopped. "), 124f, left = 65f)
        line("The end.", 136f)
        val texts = chapter(page()).blocks.map { it.text }
        assertEquals(listOf("It was a dark and stormy", "Then it stopped."), texts.map { text -> text.split(' ').take(if (text.startsWith("It")) 6 else 3).joinToString(" ") })
        assertEquals(true, texts[0].endsWith(" fell in torrents."))
    }

    @Test
    fun aWordCutAtTheEndOfALineIsWholeAgain() {
        line(full("A dark night. The house was ").dropLast(4) + " com-", 100f)
        line(full("pletely still. It was a well-known place and a ").dropLast(6) + " well-", 112f)
        line("known one, known well.", 124f)
        val text = chapter(page()).plainText
        assertEquals(true, " completely still" in text, text)
        assertEquals(true, "well-known one" in text, text)
    }

    @Test
    fun headersAndPageNumbersAreLeftOut() {
        val pages = Array(3) { number ->
            line("${number + 7}  THE STORM", 20f)
            line(full("Page text number ${"abc"[number]} is here "), 100f)
            line("and ends.", 112f)
            line("- ${number + 7} -", 580f)
            page()
        }
        val text = chapter(*pages).plainText
        assertEquals(false, "STORM" in text)
        assertEquals(false, text.any { it.isDigit() }, text)
    }

    @Test
    fun aSentenceGoesOnAcrossPages() {
        line(full("The first page ends in the middle of "), 500f)
        val first = page()
        line("a sentence.", 100f)
        line(full("Another one begins here "), 124f)
        line("and ends.", 136f)
        line("Bye.", 148f)
        val chapter = chapter(first, page())
        assertEquals(3, chapter.blocks.size)
        assertEquals(0, chapter.pageAt(10))
        assertEquals(1, chapter.pageAt(chapter.plainText.indexOf("sentence.")))
    }

    @Test
    fun largerTextIsAHeading() {
        line("Chapter One .", 40f, size = 20f)
        line("The Storm", 70f, size = 20f)
        line(full("The story begins "), 100f)
        line("here.", 112f)
        val blocks = chapter(page()).blocks
        assertEquals(Block.Heading("Chapter One. The Storm", 1), blocks[0])
        assertIs<Block.Paragraph>(blocks[1])
    }

    @Test
    fun pagesWithoutReadableTextStayPictures() {
        line("!\"# $% &'()", 100f)
        val broken = page()
        val chapter = chapter(broken, page())
        assertEquals(listOf("p0", "p1"), chapter.blocks.map { assertIs<Block.Image>(it).path })
        assertEquals(2, chapter.pages.map { it.start }.distinct().size)
    }

    @Test
    fun lettersBecomeLines() {
        val found = ArrayList<PdfLine>()
        val builder = PdfLineBuilder(found::add)
        fun write(text: String, x: Float, y: Float) = text.forEachIndexed { index, char ->
            val height = if (char.isUpperCase()) 6.9f else 4.7f
            if (char == ' ') builder.letter(char, 0f, 0f, 0f, 0f) else builder.letter(char, x + index * 5, y - height, x + index * 5 + 4, y)
        }
        write("Moon and\u0002", 50f, 100f)
        write("sea one", 50f, 110f)
        write("Next", 220f, 110f)
        builder.finish()
        assertEquals(listOf("Moon and\u0002", "sea one", "Next"), found.map { it.text })
        assertEquals(10f, found[1].fontSize, 0.5f)
    }
}
