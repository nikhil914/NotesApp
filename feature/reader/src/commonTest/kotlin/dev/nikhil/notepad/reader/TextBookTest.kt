package dev.nikhil.notepad.reader

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TextBookTest {

    private val filler = "The rain fell on the town all night. ".repeat(20).trim()

    @Test
    fun findsChaptersAndSkipsTheContentsPage() = runTest {
        val text = "My Book\n\nChapter 1\nChapter 2\nEpilogue\n\nChapter 1\n\n$filler\n\nChapter 2: The Storm\n\n$filler\n\nEpilogue\n\n$filler"
        val book = TextBook("My Book", text)
        assertEquals(listOf("Opening", "Chapter 1", "Chapter 2: The Storm", "Epilogue"), book.chapters.map { it.title })
        val storm = book.chapter(2)
        assertIs<Block.Heading>(storm.blocks[0])
        assertEquals(filler, storm.blocks[1].text)
    }

    @Test
    fun doesNotTakeSentencesForChapters() {
        val text = "Part of the plan was simple, and everybody knew it well.\n\n$filler\n\nChapter and verse were quoted at length by the old man.\n\n$filler"
        assertEquals(listOf("Notes"), TextBook("Notes", text).chapters.map { it.title })
    }

    @Test
    fun cutsLongTextsWithoutLosingAny() = runTest {
        val text = List(400) { "$it $filler" }.joinToString("\n\n")
        val book = TextBook("Long", text)
        assertTrue(book.chapters.size > 5)
        val all = book.chapters.indices.flatMap { book.chapter(it).blocks }.map { it.text }
        assertEquals(400, all.size)
        assertEquals(List(400) { "$it" }, all.map { it.substringBefore(' ') })
    }

    @Test
    fun joinsWrappedLinesAndKeepsVerse() = runTest {
        val wrapped = "It was a dark and stormy night, and the rain fell in\ntorrents, except at occasional intervals, when it was\nchecked."
        val verse = "Roses are red\nViolets are blue"
        val blocks = TextBook("t", "$wrapped\n\n$verse").chapter(0).blocks
        assertEquals(listOf(wrapped.replace('\n', ' '), verse), blocks.map { it.text })
    }

    @Test
    fun findsBlocksByPosition() {
        val chapter = Chapter(listOf(Block.Heading("One", 1), Block.Divider, Block.Paragraph("Two"), Block.Image("a", null)))
        assertEquals("One\n\nTwo", chapter.plainText)
        assertEquals(0, chapter.blockAt(2))
        assertEquals("Two", chapter.plainText.substring(chapter.starts[2]).take(3))
        assertTrue(chapter.blockAt(6) >= 2)
    }

    @Test
    fun weighsChaptersForTheProgress() {
        val book = TextBook("t", "x")
        assertEquals(0.5f, book.progress(0, 0.5f))
        assertEquals(1f, book.progress(0, 1f))
    }
}
