package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.BookBookmark
import dev.nikhil.notepad.data.BookHighlight

/** Highlights, notes and bookmarks as Markdown, in the order of the book. */
internal fun notesText(reader: ReaderState): String = buildString {
    append("# ").append(reader.book.title).append('\n')
    if (reader.book.authors.isNotEmpty()) append(reader.book.authors.joinToString()).append('\n')
    val places = (reader.highlights.map { it.place to it } + reader.bookmarks.map { it.place to it }).sortedBy { it.first }
    for ((chapter, entries) in places.groupBy { it.first.chapter }) {
        append("\n## ").append(reader.book.chapters.getOrNull(chapter)?.title ?: "Chapter ${chapter + 1}").append('\n')
        for ((_, entry) in entries) when (entry) {
            is BookHighlight -> {
                append('\n')
                entry.text.lines().filter { it.isNotBlank() }.joinTo(this, "\n>\n") { "> $it" }
                append('\n')
                if (entry.note.isNotEmpty()) append('\n').append(entry.note).append('\n')
            }
            is BookBookmark -> append("\nBookmark: ").append(entry.preview).append('\n')
        }
    }
}
