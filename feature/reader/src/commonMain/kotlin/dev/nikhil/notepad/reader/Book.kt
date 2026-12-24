package dev.nikhil.notepad.reader

/**
 * Reads one kind of ebook file.
 *
 * To add a format, implement this and list it where the app is assembled. The app asks each format
 * whether it [accepts] a picked file before it falls back to the text editor.
 */
interface BookFormat {
    /** Decides from the file name and its first bytes, without parsing the file. */
    fun accepts(fileName: String, bytes: ByteArray): Boolean

    /** @throws BookFormatException with a message that can be shown to the user. */
    suspend fun open(fileName: String, bytes: ByteArray): Book

    /** The file that was opened last, if this format keeps a copy. It helps when the original can not be read again. */
    suspend fun lastOpened(): ByteArray? = null
}

interface Book {
    val title: String
    val authors: List<String>

    /** BCP 47 tag such as `en`, when the book names one. */
    val language: String?

    /** The page that the book was made from. */
    val webAddress: String? get() = null

    /** Never empty. */
    val chapters: List<ChapterInfo>

    /** Loads one chapter at a time, so long books stay light on memory. */
    suspend fun chapter(index: Int): Chapter

    /** Bytes of a [Block.Image], or null when the file is missing or damaged. */
    suspend fun image(path: String): ByteArray? = null

    fun close() = Unit
}

/**
 * @property depth nesting level in the table of contents, from 0.
 * @property size rough length, only used to weigh chapters against each other for the progress.
 */
data class ChapterInfo(val title: String, val depth: Int = 0, val size: Long = 1)

/**
 * Positions in a chapter count characters of [plainText], which is also what the narrator reads.
 *
 * @property pages the original pages, for books that have a fixed look. Empty for all others.
 */
class Chapter(val blocks: List<Block>, val pages: List<OriginalPage> = emptyList()) {
    val plainText: String

    /** Where each block starts in [plainText]. */
    val starts: List<Int>

    init {
        val text = StringBuilder()
        starts = blocks.map { block ->
            if (text.isNotEmpty() && block.text.isNotEmpty()) text.append(SEPARATOR)
            text.length.also { text.append(block.text) }
        }
        plainText = text.toString()
    }

    /** The block that holds [offset], or the nearest one before it. */
    fun blockAt(offset: Int): Int = starts.indexOfLast { it <= offset }.coerceAtLeast(0)

    /** The original page that holds [offset], as an index into [pages]. */
    fun pageAt(offset: Int): Int = pages.indexOfLast { it.start <= offset }.coerceAtLeast(0)

    /** The same chapter with other words in some of its blocks. Pictures and dividers stay as they are. */
    fun withTexts(texts: Map<Int, String>): Chapter {
        if (texts.isEmpty()) return this
        val changed = Chapter(blocks.mapIndexed { index, block -> texts[index]?.let(block::withText) ?: block })
        return if (pages.isEmpty()) changed else Chapter(changed.blocks, pages.map { it.copy(start = place(it.start, changed)) })
    }

    /** Where a position of this chapter is in [other], the same chapter with other words. */
    fun place(offset: Int, other: Chapter): Int {
        val block = blockAt(offset)
        val before = blocks.getOrNull(block)?.text ?: return 0
        val inside = (offset - starts[block]).coerceIn(0, before.length)
        return other.starts[block] + movedTo(inside, before, other.blocks[block].text)
    }

    private companion object {
        const val SEPARATOR = "\n\n"
    }
}

/**
 * A page as it was printed.
 *
 * @property number as people count, from 1.
 * @property path the picture of the page, for [Book.image].
 * @property start where the page begins in the chapter's text.
 * @property shape height divided by width.
 */
data class OriginalPage(val number: Int, val path: String, val start: Int, val shape: Float)

sealed interface Block {
    /** What the block adds to the chapter's text. Empty for dividers and most pictures. */
    val text: String

    data class Heading(override val text: String, val level: Int) : Block
    data class Paragraph(
        override val text: String,
        val spans: List<TextSpan> = emptyList(),
        val kind: ParagraphKind = ParagraphKind.Body,
    ) : Block

    data class Image(val path: String, val description: String?, override val text: String = "") : Block {
        companion object {
            /** Stands in the text for a page that is only a picture, so that each of these pages has its own position. */
            const val PAGE = "\uFFFC"
        }
    }

    data object Divider : Block {
        override val text: String get() = ""
    }
}

private fun Block.withText(text: String): Block = when (this) {
    is Block.Heading -> copy(text = text)
    is Block.Paragraph -> copy(
        text = text,
        spans = spans.map { it.copy(start = movedTo(it.start, this.text, text), end = movedTo(it.end, this.text, text)) }.filter { it.start < it.end },
    )
    is Block.Image, Block.Divider -> this
}

/** Finds a position again after an edit. What the two texts share at their start and end stays with its characters. */
private fun movedTo(offset: Int, before: String, after: String): Int {
    val start = before.commonPrefixWith(after).length
    val end = minOf(before.commonSuffixWith(after).length, minOf(before.length, after.length) - start)
    return when {
        offset <= start -> offset
        offset >= before.length - end -> offset + after.length - before.length
        else -> minOf(offset, after.length - end)
    }
}

enum class ParagraphKind { Body, Quote, ListItem, Preformatted }

data class TextSpan(val start: Int, val end: Int, val style: SpanKind)

enum class SpanKind { Bold, Italic }

class BookFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** How far into the whole book a position is, from 0 to 1. */
fun Book.progress(chapter: Int, fraction: Float): Float {
    val total = chapters.sumOf { it.size }.coerceAtLeast(1)
    val before = chapters.take(chapter).sumOf { it.size }
    val inside = (chapters.getOrNull(chapter)?.size ?: 0) * fraction.coerceIn(0f, 1f)
    return ((before + inside) / total).coerceIn(0f, 1f)
}
