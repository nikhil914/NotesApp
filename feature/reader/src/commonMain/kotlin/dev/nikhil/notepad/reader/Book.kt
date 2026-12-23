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

/** Positions in a chapter count characters of [plainText], which is also what the narrator reads. */
class Chapter(val blocks: List<Block>) {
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

    private companion object {
        const val SEPARATOR = "\n\n"
    }
}

sealed interface Block {
    /** What the block adds to the chapter's text. Empty for pictures and dividers. */
    val text: String

    data class Heading(override val text: String, val level: Int) : Block
    data class Paragraph(
        override val text: String,
        val spans: List<TextSpan> = emptyList(),
        val kind: ParagraphKind = ParagraphKind.Body,
    ) : Block

    data class Image(val path: String, val description: String?) : Block {
        override val text: String get() = ""
    }

    data object Divider : Block {
        override val text: String get() = ""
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
