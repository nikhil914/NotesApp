package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.ReaderState
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.EditorFont
import dev.nikhil.notepad.data.PageStyle
import dev.nikhil.notepad.data.PageTheme

@Composable
internal fun ContentsDialog(reader: ReaderState, close: () -> Unit, send: (AppIntent) -> Unit) {
    var showBookmarks by remember { mutableStateOf(false) }
    DialogFrame("Contents", close) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            ToggleChip("Chapters", "Chapters", !showBookmarks, { showBookmarks = false })
            ToggleChip("Bookmarks", "Bookmarks", showBookmarks, { showBookmarks = true })
        }
        if (showBookmarks) {
            Bookmarks(reader, send)
        } else {
            LazyColumn(state = rememberLazyListState(maxOf(0, reader.chapterIndex - 3))) {
                itemsIndexed(reader.book.chapters) { index, chapter ->
                    Box(Modifier.padding(start = 16.dp * minOf(chapter.depth, 4))) {
                        Choice(chapter.title, isChosen = index == reader.chapterIndex) { send(ReaderIntent.GoTo(BookPlace(index))) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bookmarks(reader: ReaderState, send: (AppIntent) -> Unit) {
    if (reader.bookmarks.isEmpty()) return Hint("No bookmarks yet. The ribbon above the page adds one.")
    LazyColumn {
        items(reader.bookmarks) { bookmark ->
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val chapter = reader.book.chapters.getOrNull(bookmark.place.chapter)?.title.orEmpty()
                Box(Modifier.weight(1f)) {
                    Choice(bookmark.preview.ifEmpty { chapter }, detail = chapter) { send(ReaderIntent.GoTo(bookmark.place)) }
                }
                ToolButton(Icons.Delete, "Delete bookmark", { send(ReaderIntent.DeleteBookmark(bookmark)) }, size = 44.dp)
            }
        }
    }
}

@Composable
internal fun PageLookDialog(page: PageStyle, close: () -> Unit, send: (AppIntent) -> Unit) {
    fun change(edit: PageStyle.() -> PageStyle) = send(AppIntent.ChangeSettings { it.copy(page = it.page.edit()) })
    DialogFrame("Page", close) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Pick("Theme", PageTheme.entries, page.theme, { it.name }) { change { copy(theme = it) } }
            Pick("Font", EditorFont.entries, page.font, { it.label }) { change { copy(font = it) } }
            Stepper("Font size", page.fontSize) { step -> change { withFontSize(fontSize + step) } }
            Stepper("Line spacing", "${page.lineSpacing / 10}.${page.lineSpacing % 10}") { step -> change { withLineSpacing(lineSpacing + step) } }
            Stepper("Margins", page.margin) { step -> change { withMargin(margin + step * 4) } }
        }
    }
}
