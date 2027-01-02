package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.SavedBook
import dev.nikhil.notepad.sync.Merged
import dev.nikhil.notepad.sync.SyncItem
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the server keeps of a note.
 *
 * @property deletedAt set while the note is in the trash.
 */
@Serializable
internal data class Note(val title: String, val text: String, val language: String? = null, val changedAt: Long = 0, val deletedAt: Long? = null) {
    val isInTrash: Boolean get() = deletedAt != null

    fun sameContentAs(other: Note?): Boolean =
        other != null && title == other.title && text == other.text && language == other.language && isInTrash == other.isInTrash
}

/** The kinds of items that are synced, and how two versions of them become one. */
internal object SyncedData {
    const val NOTE = "note"
    const val BOOK = "book"

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun write(note: Note): String = json.encodeToString(Note.serializer(), note)

    /** Whether the original pages are shown depends on the screen, so each device keeps that for itself. */
    fun write(book: SavedBook): String = json.encodeToString(SavedBook.serializer(), book.copy(asPages = null))

    fun note(data: String?): Note? = read(data, Note.serializer())

    fun book(data: String?): SavedBook? = read(data, SavedBook.serializer())

    private fun <T> read(data: String?, serializer: KSerializer<T>): T? = try {
        data?.let { json.decodeFromString(serializer, it) }
    } catch (_: SerializationException) {
        null
    }

    fun merge(item: SyncItem, remote: String, newId: () -> String): Merged {
        if (item.kind == BOOK) {
            val local = book(item.local)
            val other = book(remote)
            return Merged(if (local == null || other == null) remote else write(merge(book(item.base), local, other)))
        }
        // Nobody can say which text is right, so both stay.
        val mine = note(item.local) ?: return Merged(remote)
        val theirs = note(remote)
        if (mine.sameContentAs(theirs)) return Merged(remote)
        // A change wins over moving the note to the trash.
        if (mine.isInTrash) return Merged(remote)
        if (theirs?.isInTrash == true) return Merged(write(mine))
        return Merged(remote, SyncItem(item.kind, newId(), local = write(mine.copy(title = copyName(mine.title)))))
    }

    private fun copyName(title: String) = if (title.endsWith(COPY)) title else title + COPY

    /** @param base what both devices had before. Null when they never met. */
    fun merge(base: SavedBook?, local: SavedBook, remote: SavedBook): SavedBook {
        val start = base ?: SavedBook(local.id)
        return local.copy(
            place = place(start.place, local.place, remote.place),
            bookmarks = merge(start.bookmarks, local.bookmarks, remote.bookmarks) { it.place }.sortedBy { it.place },
            highlights = merge(start.highlights, local.highlights, remote.highlights) { it.place to it.end }.sortedBy { it.place },
            edits = merge(start.edits, local.edits, remote.edits) { it.chapter to it.block }.sortedWith(compareBy({ it.chapter }, { it.block })),
        )
    }

    /** When both devices moved on, the one that got further is right. */
    private fun place(base: BookPlace, local: BookPlace, remote: BookPlace) = when (base) {
        local -> remote
        remote -> local
        else -> maxOf(local, remote)
    }

    /** Keeps what either side added, and drops what either side removed. */
    private fun <T, K> merge(base: List<T>, local: List<T>, remote: List<T>, key: (T) -> K): List<T> {
        val kept = local.filter { it in remote || it !in base }
        val added = remote.filter { it !in local && it !in base }
        return (kept + added).distinctBy(key)
    }

    private const val COPY = " (copy)"
}
