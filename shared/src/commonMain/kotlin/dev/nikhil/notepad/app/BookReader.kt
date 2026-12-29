package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.data.BookBookmark
import dev.nikhil.notepad.data.BookEdit
import dev.nikhil.notepad.data.BookHighlight
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.data.HighlightColor
import dev.nikhil.notepad.data.SavedBook
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Book
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.BookFormatException
import dev.nikhil.notepad.reader.Chapter
import dev.nikhil.notepad.reader.EpubWriter
import dev.nikhil.notepad.reader.TextBook
import dev.nikhil.notepad.reader.progress
import dev.nikhil.notepad.text.SearchQuery
import dev.nikhil.notepad.text.SearchResult
import dev.nikhil.notepad.text.TextMatch
import dev.nikhil.notepad.text.TextSearch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import kotlin.math.abs

/**
 * The open book.
 *
 * @property tabId the open document that is read as a book. Null for books from a file.
 * @property offset where the reader is, in characters of the chapter's text.
 * @property asPages shows the pages as they were printed, for books that have them.
 * @property selection the selected characters of the chapter's text. Never empty.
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
    val selection: TextMatch? = null,
    val highlights: List<BookHighlight> = emptyList(),
    val edits: List<BookEdit> = emptyList(),
    val search: BookSearch = BookSearch(),
    val tabId: String? = null,
) {
    val selectedText: String get() = selection?.let { chapter.plainText.substring(it.start, it.end) }.orEmpty()
    val chapterTitle: String get() = book.chapters[chapterIndex].title
    /** Number of the printed page, for books that have such pages. */
    val page: Int? get() = chapter.pages.getOrNull(chapter.pageAt(offset))?.number
    val hasNext: Boolean get() = chapterIndex < book.chapters.lastIndex
    val progress: Float
        get() = book.progress(chapterIndex, if (isAtEnd) 1f else offset.toFloat() / chapter.plainText.length.coerceAtLeast(1))

    fun highlightsIn(range: TextMatch): List<BookHighlight> =
        highlights.filter { it.place.chapter == chapterIndex && it.place.offset < range.end && it.end > range.start }

    /** Notes on the selected text. */
    val selectedNote: String get() = selection?.let(::highlightsIn).orEmpty().map { it.note }.filter { it.isNotEmpty() }.joinToString("\n")

    /** The change the user made to a paragraph of the open chapter. */
    fun editOf(block: Int): BookEdit? {
        val text = chapter.blocks.getOrNull(block)?.text
        return edits.filter { it.chapter == chapterIndex && it.text == text }.minByOrNull { abs(it.block - block) }
    }

    /** Bookmarks of the paragraph at the top of the screen. */
    val bookmarksHere: List<BookBookmark>
        get() {
            val block = chapter.blockAt(offset)
            return bookmarks.filter { it.place.chapter == chapterIndex && chapter.blockAt(it.place.offset) == block }
        }
}

/** A search through the whole book. [found] grows while it runs. */
data class BookSearch(
    val query: SearchQuery = SearchQuery(""),
    val found: List<FoundPlace> = emptyList(),
    val isRunning: Boolean = false,
    val isDone: Boolean = false,
    val problem: String? = null,
)

data class FoundPlace(val place: BookPlace, val end: Int, val preview: String, val previewMatch: IntRange)

sealed interface ReaderIntent : AppIntent {
    /** Shows the current tab as a book. */
    data object ReadTab : ReaderIntent
    data class GoTo(val place: BookPlace) : ReaderIntent
    data class TurnChapter(val step: Int) : ReaderIntent

    /** The page was scrolled. */
    data class Moved(val offset: Int, val isAtEnd: Boolean) : ReaderIntent
    /** Selects characters of the chapter's text, or nothing. */
    data class Select(val range: TextMatch?) : ReaderIntent
    data object ReadFromSelection : ReaderIntent
    data class ShowPages(val asPages: Boolean) : ReaderIntent
    data object ToggleBookmark : ReaderIntent
    data class DeleteBookmark(val bookmark: BookBookmark) : ReaderIntent

    /** These four act on the selected text. */
    data class Highlight(val color: HighlightColor) : ReaderIntent
    data object RemoveHighlight : ReaderIntent
    data class SaveNote(val text: String) : ReaderIntent
    data object EditSelection : ReaderIntent

    data class DeleteHighlight(val highlight: BookHighlight) : ReaderIntent

    /** Changes a paragraph of the open chapter. An empty text removes it. */
    data class SaveParagraph(val block: Int, val text: String) : ReaderIntent
    data class ShowEdit(val edit: BookEdit) : ReaderIntent
    data class UndoEdit(val edit: BookEdit) : ReaderIntent

    data class SearchBook(val query: SearchQuery) : ReaderIntent
    data class ShowFound(val found: FoundPlace) : ReaderIntent

    data object ExportNotes : ReaderIntent
    data object ExportBook : ReaderIntent
    data object CloseBook : ReaderIntent
}

/** Opens books and remembers where the user is in each of them. */
internal class BookReader(
    private val state: MutableStateFlow<AppState>,
    private val storage: AppStorage,
    private val formats: List<BookFormat>,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val onSaved: suspend (SavedBook) -> Unit = {},
) {
    private val opening = Mutex()
    private var saving: Job? = null
    private var searching: Job? = null
    private val search = TextSearch()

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
        show(id, TextBook(tab.title.substringBeforeLast('.'), text), tab.file, tab.id)
    }

    private suspend fun show(id: String, book: Book, file: FileRef?, tabId: String? = null) {
        val saved = storage.loadBook(id)
        val index = (saved?.place?.chapter ?: 0).coerceIn(book.chapters.indices)
        val chapter = load(book, index, saved?.edits.orEmpty())
        state.update {
            it.copy(
                reader = ReaderState(
                    id, book, file, index, chapter,
                    offset = (saved?.place?.offset ?: 0).coerceIn(0, chapter.plainText.length),
                    bookmarks = saved?.bookmarks.orEmpty(),
                    asPages = chapter.pages.isNotEmpty() && (saved?.asPages ?: isScanned(book, chapter)),
                    highlights = saved?.highlights.orEmpty(),
                    edits = saved?.edits.orEmpty(),
                    tabId = tabId,
                ),
            )
        }
    }

    /** A scanned book has no text, so its pages are all there is to see. A cover alone does not make it one. */
    private suspend fun isScanned(book: Book, first: Chapter): Boolean {
        fun hasText(chapter: Chapter) = chapter.blocks.any { it !is Block.Image }
        return !hasText(first) && (book.chapters.size == 1 || !hasText(raw(book, book.chapters.size / 2)))
    }

    /** @param end selects the text from [place] to here. */
    suspend fun goTo(place: BookPlace, end: Int? = null) {
        val reader = current ?: return
        val index = place.chapter
        if (index !in reader.book.chapters.indices) return
        val chapter = if (index == reader.chapterIndex) reader.chapter else load(reader.book, index, reader.edits)
        change { now ->
            if (now.book !== reader.book) now
            else now.copy(
                chapterIndex = index,
                chapter = chapter,
                offset = place.offset.coerceIn(0, chapter.plainText.length),
                jump = now.jump + 1,
                isAtEnd = false,
                selection = end?.let { TextMatch(place.offset, it) },
            )
        }
    }

    fun select(range: TextMatch?) {
        val length = current?.chapter?.plainText?.length ?: return
        val inside = range?.let { TextMatch(it.start.coerceIn(0, length), it.end.coerceIn(0, length)) }
        state.update { it.copy(reader = it.reader?.copy(selection = inside?.takeIf { it.start < it.end })) }
    }

    fun moved(offset: Int, isAtEnd: Boolean) {
        val reader = current ?: return
        if (offset > reader.chapter.plainText.length) return
        if (offset != reader.offset || isAtEnd != reader.isAtEnd) change { it.copy(offset = offset, isAtEnd = isAtEnd) }
    }

    fun showPages(asPages: Boolean) = change { it.copy(asPages = asPages && it.chapter.pages.isNotEmpty(), jump = it.jump + 1, selection = null) }

    fun toggleBookmark() = change { reader ->
        val here = reader.bookmarksHere
        if (here.isNotEmpty()) return@change reader.copy(bookmarks = reader.bookmarks - here.toSet())
        val text = reader.chapter.plainText
        val preview = text.substring(reader.offset, minOf(text.length, reader.offset + PREVIEW_LENGTH)).replace(Block.Image.PAGE, "").replace('\n', ' ').trim()
        val added = BookBookmark(BookPlace(reader.chapterIndex, reader.offset), preview.ifEmpty { reader.page?.let { "Page $it" }.orEmpty() })
        reader.copy(bookmarks = (reader.bookmarks + added).sortedBy { it.place })
    }

    /** Marks the selected text. Highlights that it touches become part of the new one. */
    fun highlight(color: HighlightColor? = null, note: String? = null) = change { reader ->
        val range = reader.selection ?: return@change reader
        val old = reader.highlightsIn(range)
        val start = minOf(range.start, old.minOfOrNull { it.place.offset } ?: range.start)
        val end = maxOf(range.end, old.maxOfOrNull { it.end } ?: range.end)
        val added = BookHighlight(
            BookPlace(reader.chapterIndex, start), end,
            color ?: old.firstOrNull()?.color ?: HighlightColor.Yellow,
            reader.chapter.plainText.substring(start, end),
            note?.trim() ?: reader.selectedNote,
        )
        reader.copy(highlights = (reader.highlights - old.toSet() + added).sortedBy { it.place }, selection = null)
    }

    fun removeHighlight() = change { reader ->
        reader.copy(highlights = reader.highlights - reader.selection?.let(reader::highlightsIn).orEmpty().toSet(), selection = null)
    }

    fun delete(highlight: BookHighlight) = change { it.copy(highlights = it.highlights - highlight) }

    /** Rewrites a paragraph. Everything the user keeps in the chapter moves along with its words. */
    suspend fun setText(chapterIndex: Int, block: Int, text: String) {
        val reader = current ?: return
        val raw = raw(reader.book, chapterIndex)
        val original = raw.blocks.getOrNull(block)?.text ?: return
        val known = raw.matching(chapterIndex, reader.edits)
        val changed = if (text == original) known - block else known + (block to BookEdit(chapterIndex, block, original, text))
        val before = raw.withTexts(known.mapValues { it.value.text })
        val after = raw.withTexts(changed.mapValues { it.value.text })
        fun BookPlace.moved() = if (chapter == chapterIndex) copy(offset = before.place(offset, after)) else this
        change { now ->
            if (now.book !== reader.book) return@change now
            val isOpen = now.chapterIndex == chapterIndex
            now.copy(
                chapter = if (isOpen) after else now.chapter,
                offset = if (isOpen) before.place(now.offset, after) else now.offset,
                jump = now.jump + 1,
                selection = null,
                bookmarks = now.bookmarks.map { it.copy(place = it.place.moved()) },
                highlights = now.highlights.mapNotNull { old ->
                    if (old.place.chapter != chapterIndex) return@mapNotNull old
                    val start = before.place(old.place.offset, after)
                    val end = before.place(old.end, after)
                    if (start < end) old.copy(place = BookPlace(chapterIndex, start), end = end, text = after.plainText.substring(start, end)) else null
                },
                edits = (now.edits - known.values.toSet() + changed.values).sortedWith(compareBy({ it.chapter }, { it.block })),
                search = BookSearch(),
            )
        }
    }

    suspend fun undo(edit: BookEdit) {
        val reader = current ?: return
        val block = raw(reader.book, edit.chapter).matching(edit.chapter, reader.edits).entries.firstOrNull { it.value == edit }?.key
        // The paragraph is gone from the book, so there is nothing to bring back.
        if (block == null) change { it.copy(edits = it.edits - edit) } else setText(edit.chapter, block, edit.original)
    }

    suspend fun show(edit: BookEdit) {
        val reader = current ?: return
        val raw = raw(reader.book, edit.chapter)
        val block = raw.matching(edit.chapter, reader.edits).entries.firstOrNull { it.value == edit }?.key ?: return
        goTo(BookPlace(edit.chapter, load(reader.book, edit.chapter, reader.edits).starts[block]))
    }

    fun search(query: SearchQuery) {
        val reader = current ?: return
        searching?.cancel()
        fun update(change: (BookSearch) -> BookSearch) = state.update { now ->
            now.copy(reader = now.reader?.let { if (it.book === reader.book) it.copy(search = change(it.search)) else it })
        }
        update { BookSearch(query, isRunning = true) }
        searching = scope.launch {
            var problem: String? = null
            for (index in reader.book.chapters.indices) {
                val room = MAX_FOUND - (current?.search?.found?.size ?: MAX_FOUND)
                if (room <= 0) break
                val text = try {
                    load(reader.book, index, reader.edits).plainText
                } catch (_: FileAccessException) {
                    // The rest of the book may still have it.
                    continue
                }
                val result = withContext(worker) { search.findAll(text, query, limit = room) }
                if (result !is SearchResult.Matches) {
                    problem = describe(result)
                    break
                }
                if (result.items.isNotEmpty()) update { now -> now.copy(found = now.found + result.items.map { foundPlace(index, text, it) }) }
            }
            update { it.copy(isRunning = false, isDone = true, problem = problem) }
        }
    }

    private fun foundPlace(chapter: Int, text: String, match: TextMatch): FoundPlace {
        // Starts with a whole word.
        val near = maxOf(0, match.start - PREVIEW_BEFORE)
        val from = if (near == 0) 0 else (near..match.start).firstOrNull { text[it - 1].isWhitespace() } ?: near
        val preview = text.substring(from, minOf(text.length, match.end + PREVIEW_LENGTH)).replace('\n', ' ')
        return FoundPlace(BookPlace(chapter, match.start), match.end, preview, match.start - from until match.end - from)
    }

    /** The whole book with the user's changes, as an EPUB file. Null when the book was closed before it was done. */
    suspend fun export(modifiedAt: String): ByteArray? {
        val reader = current ?: return null
        val bytes = try {
            withContext(worker) { EpubWriter.write(reader.book, "urn:noteread:${reader.id}", modifiedAt) { load(reader.book, it, reader.edits) } }
        } catch (error: BookFormatException) {
            throw FileAccessException(error.message.orEmpty(), error)
        }
        // A book that was closed in the meantime may have given only part of its text.
        return bytes.takeIf { current?.book === reader.book }
    }

    fun delete(bookmark: BookBookmark) = change { it.copy(bookmarks = it.bookmarks - bookmark) }

    suspend fun close() {
        val reader = current ?: return
        searching?.cancel()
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
        val book = savedBook(reader)
        storage.saveBook(book)
        // The id of an open document means nothing on other devices.
        if (reader.tabId == null) onSaved(book)
    }

    private fun savedBook(reader: ReaderState): SavedBook {
        val asPages = reader.asPages.takeIf { reader.chapter.pages.isNotEmpty() }
        return SavedBook(reader.id, reader.book.title, BookPlace(reader.chapterIndex, reader.offset), reader.bookmarks, asPages, reader.highlights, reader.edits)
    }

    /**
     * Takes over what another device saved about the open book.
     *
     * @param isNew this device and the other one had different versions so far.
     * @return false when another book is open, or none.
     */
    suspend fun adopt(remote: SavedBook, isNew: Boolean): Boolean {
        val reader = current?.takeIf { it.id == remote.id && it.tabId == null } ?: return false
        val before = savedBook(reader)
        val target = if (isNew) SyncedData.merge(null, before, remote) else remote
        val index = target.place.chapter.coerceIn(reader.book.chapters.indices)
        val chapter = load(reader.book, index, target.edits)
        change { now ->
            if (now.book !== reader.book) return@change now
            // The user may have moved while the chapter was loading.
            val merged = SyncedData.merge(before, savedBook(now), target)
            val stays = merged.place != target.place || merged.edits != target.edits
            now.copy(
                bookmarks = merged.bookmarks,
                highlights = merged.highlights,
                edits = if (stays) now.edits else merged.edits,
                chapterIndex = if (stays) now.chapterIndex else index,
                chapter = if (stays) now.chapter else chapter,
                offset = if (stays) now.offset else target.place.offset.coerceIn(0, chapter.plainText.length),
                jump = if (stays || target.place == before.place) now.jump else now.jump + 1,
                selection = if (stays || chapter !== now.chapter) null else now.selection,
            )
        }
        return true
    }

    /** Reads the bytes in place, because a second copy of a large book may not fit into memory. */
    private fun fingerprint(bytes: ByteArray): String {
        val hash = HashingSink.sha256(blackholeSink())
        hash.buffer().write(bytes).close()
        return hash.hash.hex()
    }

    /** The chapter with the user's changes. */
    private suspend fun load(book: Book, index: Int, edits: List<BookEdit>): Chapter = raw(book, index).let { chapter ->
        chapter.withTexts(chapter.matching(index, edits).mapValues { it.value.text })
    }

    private suspend fun raw(book: Book, index: Int): Chapter = try {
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
        const val PREVIEW_BEFORE = 18
        const val MAX_FOUND = 500
        const val SAVE_DELAY_MILLIS = 1_000L
    }
}

/** The edits of one chapter, by the block they belong to now. A later version of the app may cut a book into blocks differently. */
private fun Chapter.matching(chapter: Int, edits: List<BookEdit>): Map<Int, BookEdit> = buildMap {
    for (edit in edits) {
        if (edit.chapter != chapter) continue
        val block = if (blocks.getOrNull(edit.block)?.text == edit.original) {
            edit.block
        } else {
            blocks.indices.filter { blocks[it].text == edit.original && it !in this }.minByOrNull { abs(it - edit.block) }
        }
        if (block != null) put(block, edit)
    }
}
