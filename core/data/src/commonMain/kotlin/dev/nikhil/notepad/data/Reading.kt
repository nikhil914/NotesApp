package dev.nikhil.notepad.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.IOException
import okio.Path

enum class PageTheme { System, Light, Sepia, Dark }

/** How book pages look. The editor has its own font settings. */
@Serializable
data class PageStyle(
    val theme: PageTheme = PageTheme.System,
    val font: EditorFont = EditorFont.Serif,
    val fontSize: Int = 18,
    /** In tenths of the font size. */
    val lineSpacing: Int = 15,
    /** Space beside the text, in density-independent pixels. */
    val margin: Int = 20,
) {
    fun withFontSize(size: Int) = copy(fontSize = size.coerceIn(12, 40))
    fun withLineSpacing(tenths: Int) = copy(lineSpacing = tenths.coerceIn(11, 24))
    fun withMargin(size: Int) = copy(margin = size.coerceIn(8, 80))
}

/** The voice that was chosen last. */
@Serializable
data class NarrationSettings(val provider: String? = null, val voice: String? = null, val rate: Float = 1f)

/** A position in a book: characters into the text of a chapter. It stays valid when the look changes. */
@Serializable
data class BookPlace(val chapter: Int = 0, val offset: Int = 0) : Comparable<BookPlace> {
    override fun compareTo(other: BookPlace) = compareValuesBy(this, other, BookPlace::chapter, BookPlace::offset)
}

@Serializable
data class BookBookmark(val place: BookPlace, val preview: String = "")

enum class HighlightColor { Yellow, Green, Blue, Pink }

/**
 * Marked words, with the user's own [note] or without one.
 *
 * @property end where the words end, in the same chapter as [place].
 */
@Serializable
data class BookHighlight(
    val place: BookPlace,
    val end: Int,
    val color: HighlightColor = HighlightColor.Yellow,
    val text: String = "",
    val note: String = "",
)

/**
 * A paragraph the user rewrote. The file of the book never changes.
 *
 * @property block number of the paragraph in the chapter.
 * @property original what the book says there, to find the paragraph again and to bring it back.
 */
@Serializable
data class BookEdit(val chapter: Int, val block: Int, val original: String, val text: String)

/** What the app remembers about a book. The book itself stays where the user keeps it. */
@Serializable
data class SavedBook(
    val id: String,
    val title: String = "",
    val place: BookPlace = BookPlace(),
    val bookmarks: List<BookBookmark> = emptyList(),
    /** Whether the original pages were shown. Null until the user chooses. */
    val asPages: Boolean? = null,
    val highlights: List<BookHighlight> = emptyList(),
    val edits: List<BookEdit> = emptyList(),
)

/** One short secret, such as a key for an online service. Keep [path] out of backups. */
class SecretFile(private val fileSystem: FileSystem, private val path: Path, private val dispatcher: CoroutineDispatcher) {
    suspend fun read(): String? = withContext(dispatcher) {
        try {
            fileSystem.read(path) { readUtf8() }.trim().ifEmpty { null }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun write(value: String?) = withContext(dispatcher) {
        if (value.isNullOrBlank()) {
            fileSystem.delete(path)
        } else {
            path.parent?.let(fileSystem::createDirectories)
            fileSystem.write(path) { writeUtf8(value.trim()) }
        }
    }
}
