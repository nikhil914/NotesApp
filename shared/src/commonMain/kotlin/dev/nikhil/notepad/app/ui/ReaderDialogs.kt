package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.ReaderState
import dev.nikhil.notepad.data.BookPlace
import dev.nikhil.notepad.data.EditorFont
import dev.nikhil.notepad.data.PageStyle
import dev.nikhil.notepad.data.PageTheme

private enum class PlaceList { Chapters, Bookmarks, Highlights, Edits }

@Composable
internal fun ContentsDialog(reader: ReaderState, close: () -> Unit, send: (AppIntent) -> Unit) {
    var shown by remember { mutableStateOf(PlaceList.Chapters) }
    DialogFrame("Contents", close) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
            for (list in PlaceList.entries) {
                if (list != PlaceList.Edits || reader.edits.isNotEmpty()) ToggleChip(list.name, list.name, shown == list, { shown = list })
            }
        }
        when (shown) {
            PlaceList.Chapters -> LazyColumn(state = rememberLazyListState(maxOf(0, reader.chapterIndex - 3))) {
                itemsIndexed(reader.book.chapters) { index, chapter ->
                    Box(Modifier.padding(start = 16.dp * minOf(chapter.depth, 4))) {
                        Choice(chapter.title, isChosen = index == reader.chapterIndex) { send(ReaderIntent.GoTo(BookPlace(index))) }
                    }
                }
            }
            PlaceList.Bookmarks -> Bookmarks(reader, send)
            PlaceList.Highlights -> Highlights(reader, send)
            PlaceList.Edits -> Edits(reader, send)
        }
    }
}

@Composable
private fun Bookmarks(reader: ReaderState, send: (AppIntent) -> Unit) {
    if (reader.bookmarks.isEmpty()) return Hint("No bookmarks yet. The ribbon above the page adds one.")
    LazyColumn {
        items(reader.bookmarks) { bookmark ->
            val chapter = reader.titleOf(bookmark.place)
            SavedPlace({ send(ReaderIntent.DeleteBookmark(bookmark)) }, Icons.Delete, "Delete bookmark") {
                Choice(bookmark.preview.ifEmpty { chapter }, detail = chapter) { send(ReaderIntent.GoTo(bookmark.place)) }
            }
        }
    }
}

@Composable
private fun Highlights(reader: ReaderState, send: (AppIntent) -> Unit) {
    if (reader.highlights.isEmpty()) return Hint("No highlights yet. Select text on a page and pick a color, or add a note.")
    LazyColumn {
        items(reader.highlights) { highlight ->
            SavedPlace({ send(ReaderIntent.DeleteHighlight(highlight)) }, Icons.Delete, "Delete highlight") {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { send(ReaderIntent.GoTo(highlight.place)) }
                        .height(IntrinsicSize.Min).heightIn(min = 44.dp).padding(start = 24.dp, top = 6.dp, bottom = 6.dp),
                ) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(highlight.color.onPage(), RoundedCornerShape(2.dp)))
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(highlight.text.replace('\n', ' '), style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (highlight.note.isNotEmpty()) Text(highlight.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        Text(
                            reader.titleOf(highlight.place),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Edits(reader: ReaderState, send: (AppIntent) -> Unit) {
    if (reader.edits.isEmpty()) return Hint("The book is as it was.")
    LazyColumn {
        items(reader.edits) { edit ->
            SavedPlace({ send(ReaderIntent.UndoEdit(edit)) }, Icons.Undo, "Bring back the original text") {
                Choice(edit.text.ifEmpty { "Removed: ${edit.original}" }.replace('\n', ' '), detail = reader.titleOf(BookPlace(edit.chapter))) {
                    send(ReaderIntent.ShowEdit(edit))
                }
            }
        }
    }
}

@Composable
private fun SavedPlace(onAction: () -> Unit, icon: ImageVector, action: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { content() }
        ToolButton(icon, action, onAction, size = 44.dp)
    }
}

private fun ReaderState.titleOf(place: BookPlace): String = book.chapters.getOrNull(place.chapter)?.title.orEmpty()

@Composable
internal fun NoteDialog(reader: ReaderState, close: () -> Unit, send: (AppIntent) -> Unit) {
    val saved = reader.selectedNote
    var note by remember { mutableStateOf(TextFieldValue(saved, TextRange(saved.length))) }
    DialogFrame(
        "Note",
        close,
        buttons = {
            TextButton(close) { Text("Cancel") }
            Button({ send(ReaderIntent.SaveNote(note.text)) }, enabled = note.text.isNotBlank() || saved.isNotEmpty()) { Text("Save") }
        },
        properties = typingDialog,
    ) {
        Text(
            reader.selectedText.replace('\n', ' '),
            Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        TextArea(note, { note = it }, "Your note", MaterialTheme.typography.bodyLarge)
    }
}

/** Changes one paragraph. The file of the book is left alone. */
@Composable
internal fun EditParagraphDialog(reader: ReaderState, block: Int, close: () -> Unit, send: (AppIntent) -> Unit) {
    val current = reader.chapter.blocks.getOrNull(block)?.text ?: return
    val original = reader.editOf(block)?.original
    var text by remember {
        val start = reader.chapter.starts[block]
        val selected = reader.selection?.let { TextRange((it.start - start).coerceIn(0, current.length), (it.end - start).coerceIn(0, current.length)) }
        mutableStateOf(TextFieldValue(current, selected ?: TextRange.Zero))
    }
    DialogFrame(
        "Edit text",
        close,
        buttons = {
            if (original != null) TextButton({ send(ReaderIntent.SaveParagraph(block, original)) }) { Text("Original") }
            TextButton(close) { Text("Cancel") }
            Button({ send(ReaderIntent.SaveParagraph(block, text.text.trim())) }, enabled = text.text.trim() != current) { Text("Save") }
        },
        properties = typingDialog,
    ) {
        TextArea(text, { text = it }, "Empty removes the paragraph", MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Serif))
        Hint("Only the app shows your change. The book file stays as it is.")
    }
}

@Composable
private fun ColumnScope.TextArea(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, placeholder: String, style: TextStyle) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value,
        onChange,
        Modifier.weight(1f, fill = false).padding(horizontal = 24.dp).fillMaxWidth().heightIn(min = 96.dp, max = 320.dp).focusRequester(focus).semantics { contentDescription = placeholder },
        textStyle = style.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { field ->
            Box(Modifier.background(colors.surface, RoundedCornerShape(6.dp)).border(1.dp, colors.primary, RoundedCornerShape(6.dp)).padding(12.dp)) {
                if (value.text.isEmpty()) Text(placeholder, style = style, color = colors.onSurfaceVariant)
                field()
            }
        },
    )
}

@Composable
internal fun SearchBookDialog(reader: ReaderState, close: () -> Unit, send: (AppIntent) -> Unit) {
    val search = reader.search
    var query by remember { mutableStateOf(search.query) }
    val start = { if (query.pattern.isNotEmpty()) send(ReaderIntent.SearchBook(query)) }
    DialogFrame(
        "Search the book",
        close,
        buttons = {
            TextButton(close) { Text("Close") }
            Button(start, enabled = query.pattern.isNotEmpty()) { Text("Search") }
        },
    ) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            SlimTextField(
                query.pattern,
                { query = query.copy(pattern = it) },
                "Find in all chapters",
                Modifier.fillMaxWidth(),
                imeAction = ImeAction.Search,
                onImeAction = start,
                focusOnShow = !search.isDone,
            )
            Row(Modifier.padding(top = 4.dp)) { SearchOptions(query) { query = it } }
        }
        if (search.isRunning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp))
        when {
            search.problem != null -> Hint("${search.problem}.")
            search.found.isNotEmpty() -> Hint("${search.found.size} found")
            search.isDone -> Hint("Not in this book.")
        }
        LazyColumn {
            items(search.found) { found ->
                MatchRow(found.preview, found.previewMatch, reader.titleOf(found.place), FontFamily.Serif) { send(ReaderIntent.ShowFound(found)) }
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
