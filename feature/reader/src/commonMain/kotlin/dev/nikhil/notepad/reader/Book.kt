package dev.nikhil.notepad.reader

/**
 * Extension point for the ebook reader.
 *
 * To add a format, implement [BookFormat] and list it where the app is assembled. The app asks each
 * format whether it [accepts][BookFormat.accepts] a picked file, before it falls back to the text
 * editor, so books open from the same file picker and recent files list as text.
 *
 * Planned formats: TXT (chapters found in the text), EPUB (epub4kmp is a candidate) and PDF.
 */
interface BookFormat {
    val name: String

    /** Decides from the file name and its first bytes, without reading the whole file. */
    fun accepts(fileName: String, firstBytes: ByteArray): Boolean

    /** @throws BookFormatException when the file is damaged or protected. */
    suspend fun open(source: BookSource): Book
}

/** Reads the picked file. Implementations wrap the app's file access. */
interface BookSource {
    val name: String
    suspend fun readBytes(): ByteArray
}

interface Book {
    val title: String
    val authors: List<String>
    val chapters: List<ChapterInfo>

    /** Loads one chapter at a time, so long books stay light on memory. */
    suspend fun chapter(index: Int): Chapter

    fun close() = Unit
}

/** @property depth nesting level in the table of contents, from 0. */
data class ChapterInfo(val title: String, val depth: Int = 0)

data class Chapter(val blocks: List<Block>) {
    /** Plain text of the chapter. The narrator reads this. */
    val plainText: String get() = blocks.mapNotNull { it.text }.joinToString("\n\n")
}

sealed interface Block {
    val text: String?

    data class Heading(override val text: String, val level: Int) : Block
    data class Paragraph(override val text: String) : Block
    data class Image(val bytes: ByteArray, val description: String?) : Block {
        override val text: String? get() = description
    }
}

class BookFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Survives font and margin changes, unlike a page number. */
data class ReadingPosition(val chapter: Int, val offset: Int)

data class BookBookmark(val position: ReadingPosition, val label: String, val createdAt: Long)

/** Reading mode options, kept apart from the editor's settings. */
data class ReadingStyle(
    val fontSize: Int = 18,
    val lineSpacing: Float = 1.5f,
    val margin: Int = 24,
    val theme: ReadingTheme = ReadingTheme.System,
)

enum class ReadingTheme { System, Light, Sepia, Dark }

/** Stores progress and bookmarks per book. */
interface ReadingProgressStore {
    suspend fun position(bookId: String): ReadingPosition?
    suspend fun savePosition(bookId: String, position: ReadingPosition)
    suspend fun bookmarks(bookId: String): List<BookBookmark>
    suspend fun saveBookmarks(bookId: String, bookmarks: List<BookBookmark>)
}
