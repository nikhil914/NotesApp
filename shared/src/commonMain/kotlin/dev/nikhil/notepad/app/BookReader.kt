package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.BookBookmark
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.SavedBook
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Book
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.BookFormatException
import dev.nikhil.notepad.reader.Chapter
import dev.nikhil.notepad.reader.TextBook
import dev.nikhil.notepad.reader.progress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString.Companion.encodeUtf8
import okio.HashingSink
import okio.blackholeSink
import okio.buffer

/**
 * The open book.
 *
 * @property offset where the reader is, in characters of the chapter's text.
 * @property asPages shows the pages as they were printed, for books that have them.
 * @property jump counts the times the page has to move to [offset]. Scrolling changes only [offset].
 */
data class ReaderState(
    val id: String,
    val book: Book,
    val file: FileRef?,
    val chapterIndex: Int,
    val chapter: Chapter,
    val offset: Int,
    val jump: Int = 0,
    val isAtEnd: Boolean = false,
    val bookmarks: List<BookBookmark> = emptyList(),
    val asPages: Boolean = false,
) {
    val chapterTitle: String get() = book.chapters[chapterIndex].title
    /** Number of the printed page, for books that have such pages. */
    val page: Int? get() = chapter.pages.getOrNull(chapter.pageAt(offset))?.number
    val hasNext: Boolean get() = chapterIndex < book.chapters.lastIndex
    val progress: Float
        get() = book.progress(chapterIndex, if (isAtEnd) 1f else offset.toFloat() / chapter.plainText.length.coerceAtLeast(1))

    /** Bookmarks of the paragraph at the top of the screen. */
    val bookmarksHere: List<BookBookmark>
        get() {
            val block = chapter.blockAt(offset)
            return bookmarks.filter { it.place.chapter == chapterIndex && chapter.blockAt(it.place.offset) == block }
        }
}

sealed interface ReaderIntent : AppIntent {
    /** Shows the current tab as a book. */
    data object ReadTab : ReaderIntent
    data class GoTo(val place: BookPlace) : ReaderIntent
    data class TurnChapter(val step: Int) : ReaderIntent

    /** The page was scrolled. */
    data class Moved(val offset: Int, val isAtEnd: Boolean) : ReaderIntent
    data class ShowPages(val asPages: Boolean) : ReaderIntent
    data object ToggleBookmark : ReaderIntent
    data class DeleteBookmark(val bookmark: BookBookmark) : ReaderIntent
    data object CloseBook : ReaderIntent
}

/** Opens books and remembers where the user is in each of them. */
internal class BookReader(
    private val state: MutableStateFlow<AppState>,
    private val storage: AppStorage,
    private val formats: List<BookFormat>,
    private val scope: CoroutineScope,
) {
    private val opening = Mutex()
    private var saving: Job? = null

    private val current: ReaderState? get() = state.value.reader

    fun formatOf(fileName: String, bytes: ByteArray): BookFormat? = formats.firstOrNull { it.accepts(fileName, bytes) }

    /** The app's own copy of the book that was open last. */
    suspend fun copyOf(fileName: String): ByteArray? = formats.firstOrNull { it.accepts(fileName, ByteArray(0)) }?.lastOpened()

    /** @throws FileAccessException when the file is damaged. */
    suspend fun open(format: BookFormat, file: FileRef, bytes: ByteArray) = opening.withLock {
        // The new book takes the place of the old one's working copy.
        close()
        val book = try {
            format.open(file.name, bytes)
        } catch (error: BookFormatException) {
            throw FileAccessException(error.message.orEmpty(), error)
        }
        // A page that is fetched again has changed a little, but it is still the same book.
        show(book.webAddress?.encodeUtf8()?.sha256()?.hex() ?: fingerprint(bytes), book, file)
    }

    /** Text files change while they are edited, so they are recognized by their place instead of their content. */
    suspend fun open(tab: Tab, text: String) = opening.withLock {
        close()
        val id = (tab.file?.location?.ifEmpty { null } ?: tab.id).encodeUtf8().sha256().hex()
        show(id, TextBook(tab.title.substringBeforeLast('.'), text), tab.file)
    }

    private suspend fun show(id: String, book: Book, file: FileRef?) {
        val saved = storage.loadBook(id)
        val index = (saved?.place?.chapter ?: 0).coerceIn(book.chapters.indices)
        val chapter = load(book, index)
        state.update {
            it.copy(
                reader = ReaderState(
                    id, book, file, index, chapter,
                    offset = (saved?.place?.offset ?: 0).coerceIn(0, chapter.plainText.length),
                    bookmarks = saved?.bookmarks.orEmpty(),
                    asPages = chapter.pages.isNotEmpty() && (saved?.asPages ?: isScanned(book, chapter)),
                ),
            )
        }
    }

    /** A scanned book has no text, so its pages are all there is to see. A cover alone does not make it one. */
    private suspend fun isScanned(book: Book, first: Chapter): Boolean {
        fun hasText(chapter: Chapter) = chapter.blocks.any { it !is Block.Image }
        return !hasText(first) && (book.chapters.size == 1 || !hasText(load(book, book.chapters.size / 2)))
    }

    suspend fun goTo(place: BookPlace) {
        val reader = current ?: return
        val index = place.chapter
        if (index !in reader.book.chapters.indices) return
        val chapter = if (index == reader.chapterIndex) reader.chapter else load(reader.book, index)
        change { now ->
            if (now.book !== reader.book) now
            else now.copy(
                chapterIndex = index,
                chapter = chapter,
                offset = place.offset.coerceIn(0, chapter.plainText.length),
                jump = now.jump + 1,
                isAtEnd = false,
            )
        }
    }

    fun moved(offset: Int, isAtEnd: Boolean) {
        val reader = current ?: return
        if (offset != reader.offset || isAtEnd != reader.isAtEnd) change { it.copy(offset = offset, isAtEnd = isAtEnd) }
    }

    fun showPages(asPages: Boolean) = change { it.copy(asPages = asPages && it.chapter.pages.isNotEmpty(), jump = it.jump + 1) }

    fun toggleBookmark() = change { reader ->
        val here = reader.bookmarksHere
        if (here.isNotEmpty()) return@change reader.copy(bookmarks = reader.bookmarks - here.toSet())
        val text = reader.chapter.plainText
        val preview = text.substring(reader.offset, minOf(text.length, reader.offset + PREVIEW_LENGTH)).replace(Block.Image.PAGE, "").replace('\n', ' ').trim()
        val added = BookBookmark(BookPlace(reader.chapterIndex, reader.offset), preview.ifEmpty { reader.page?.let { "Page $it" }.orEmpty() })
        reader.copy(bookmarks = (reader.bookmarks + added).sortedBy { it.place })
    }

    fun delete(bookmark: BookBookmark) = change { it.copy(bookmarks = it.bookmarks - bookmark) }

    suspend fun close() {
        val reader = current ?: return
        save()
        state.update { it.copy(reader = null) }
        reader.book.close()
    }

    suspend fun save() {
        saving?.cancel()
        write()
    }

    private suspend fun write() {
        val reader = current ?: return
        val asPages = reader.asPages.takeIf { reader.chapter.pages.isNotEmpty() }
        storage.saveBook(SavedBook(reader.id, reader.book.title, BookPlace(reader.chapterIndex, reader.offset), reader.bookmarks, asPages))
    }

    /** Reads the bytes in place, because a second copy of a large book may not fit into memory. */
    private fun fingerprint(bytes: ByteArray): String {
        val hash = HashingSink.sha256(blackholeSink())
        hash.buffer().write(bytes).close()
        return hash.hash.hex()
    }

    private suspend fun load(book: Book, index: Int): Chapter = try {
        book.chapter(index)
    } catch (error: BookFormatException) {
        throw FileAccessException(error.message.orEmpty(), error)
    }

    private fun change(update: (ReaderState) -> ReaderState) {
        state.update { state -> state.copy(reader = state.reader?.let(update)) }
        saving?.cancel()
        saving = scope.launch {
            delay(SAVE_DELAY_MILLIS)
            write()
        }
    }

    private companion object {
        const val PREVIEW_LENGTH = 90
        const val SAVE_DELAY_MILLIS = 1_000L
    }
}
