package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.nikhil.notepad.app.AppDialog
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.AppState
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.ReaderState
import dev.nikhil.notepad.app.SpeechIntent
import dev.nikhil.notepad.app.SpeechSource
import dev.nikhil.notepad.app.TranslateIntent
import dev.nikhil.notepad.app.TranslatedPage
import dev.nikhil.notepad.data.PageStyle
import dev.nikhil.notepad.narrator.NarrationState
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Book
import dev.nikhil.notepad.reader.ParagraphKind
import dev.nikhil.notepad.reader.SpanKind
import dev.nikhil.notepad.text.TextMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A book, one chapter at a time. */
@Composable
internal fun ReaderScreen(state: AppState, reader: ReaderState, narration: StateFlow<NarrationState>, isTouch: Boolean, send: (AppIntent) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ReaderBar(state, reader, isTouch, send)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.shownTranslation(reader)?.let { TranslationLine(state, it, send) }
        val source = state.speech.source as? SpeechSource.BookChapter
        val isRead = source?.bookId == reader.id && source.chapter == reader.chapterIndex
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // An edit gives a new chapter, whose paragraphs have to be measured again.
            key(reader.id, reader.chapter) {
                if (reader.asPages && reader.chapter.pages.isNotEmpty()) {
                    OriginalPages(reader, narration, isRead, state.dialog == null, send)
                } else {
                    ChapterPage(reader, state.settings.page, state.shownTranslation(reader), narration, isRead, state.speech.isAvailable, state.translation.isAvailable, state.dialog == null, isTouch, send)
                }
            }
        }
        if (state.speech.source != null) SpeechBar(state.speech, narration, isTouch, send)
        ProgressRow(reader, isTouch, send)
    }
}

@Composable
private fun ReaderBar(state: AppState, reader: ReaderState, isTouch: Boolean, send: (AppIntent) -> Unit) {
    val size = if (isTouch) 44.dp else 36.dp
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ToolButton(Icons.Back, "Close the book", { send(ReaderIntent.CloseBook) }, size = size)
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(reader.book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (reader.book.chapters.size > 1) {
                Text(
                    reader.chapterTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.speech.isAvailable && state.speech.source == null) {
            ToolButton(Icons.Speaker, "Read aloud", { send(SpeechIntent.Start) }, size = size)
        }
        val isMarked = reader.bookmarksHere.isNotEmpty()
        ToolButton(
            if (isMarked) Icons.BookmarkSet else Icons.Bookmark,
            if (isMarked) "Remove bookmark" else "Add bookmark",
            { send(ReaderIntent.ToggleBookmark) },
            size = size,
        )
        ToolButton(Icons.Search, "Search the book", { send(AppIntent.ShowDialog(AppDialog.SearchBook)) }, size = size)
        ToolButton(Icons.Contents, "Contents, bookmarks and highlights", { send(AppIntent.ShowDialog(AppDialog.BookContents)) }, size = size)
        Box {
            var isOpen by remember { mutableStateOf(false) }
            ToolButton(Icons.More, "More", { isOpen = true }, size = size)
            PagedMenu(isOpen, { isOpen = false }) { bookMenu(reader, state.translation.isAvailable, send) }
        }
    }
}

private fun bookMenu(reader: ReaderState, canTranslate: Boolean, send: (AppIntent) -> Unit): List<MenuEntry> = listOfNotNull(
    if (reader.asPages) null else MenuEntry.Item("Page look…") { send(AppIntent.ShowDialog(AppDialog.PageLook)) },
    if (reader.chapter.pages.isEmpty()) null else MenuEntry.Item(if (reader.asPages) "Show as text" else "Show original pages") {
        send(ReaderIntent.ShowPages(!reader.asPages))
    },
    if (canTranslate) MenuEntry.Item("Translate with Google…") { send(TranslateIntent.Book) } else null,
    MenuEntry.Divider,
    MenuEntry.Item("Save highlights and notes…", enabled = reader.highlights.isNotEmpty() || reader.bookmarks.isNotEmpty()) { send(ReaderIntent.ExportNotes) },
    MenuEntry.Item("Save a copy as EPUB…") { send(ReaderIntent.ExportBook) },
)

/** The translation of the page on screen, with the wish to see the original above it. */
private class ShownTranslation(val page: TranslatedPage, val keepOriginal: Boolean)

private fun AppState.shownTranslation(reader: ReaderState): ShownTranslation? =
    translation.page?.takeIf { it.chapter === reader.chapter && !reader.asPages }?.let { ShownTranslation(it, settings.translation.keepOriginal) }

/** Names the translator, and leads back to the original. */
@Composable
private fun TranslationLine(state: AppState, shown: ShownTranslation, send: (AppIntent) -> Unit) {
    val credit = state.translation.credit
    val text = if (shown.page.isComplete) credit else "Translating. $credit"
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Credit(text, Modifier.weight(1f))
        TextButton({ send(TranslateIntent.Book) }) { Text("Change") }
        TextButton({ send(TranslateIntent.StopBook) }) { Text("Show original") }
    }
}

@Composable
private fun ProgressRow(reader: ReaderState, isTouch: Boolean, send: (AppIntent) -> Unit) {
    val size = if (isTouch) 44.dp else 32.dp
    val chapters = reader.book.chapters.size
    LinearProgressIndicator({ reader.progress }, Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (chapters > 1) {
            ToolButton(Icons.Left, "Previous chapter", { send(ReaderIntent.TurnChapter(-1)) }, enabled = reader.chapterIndex > 0, size = size)
        }
        val percent = "${(reader.progress * 100).roundToInt()}%"
        Text(
            when {
                reader.page != null -> "$percent of the book, page ${reader.page}"
                chapters > 1 -> "$percent of the book, chapter ${reader.chapterIndex + 1} of $chapters"
                else -> percent
            },
            Modifier.weight(1f).padding(vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        if (chapters > 1) ToolButton(Icons.Right, "Next chapter", { send(ReaderIntent.TurnChapter(1)) }, enabled = reader.hasNext, size = size)
    }
}

@Composable
private fun ChapterPage(
    reader: ReaderState, style: PageStyle, translation: ShownTranslation?, narration: StateFlow<NarrationState>, isRead: Boolean, canReadAloud: Boolean, canTranslate: Boolean,
    takesFocus: Boolean, isTouch: Boolean, send: (AppIntent) -> Unit,
) {
    val chapter = reader.chapter
    val list = rememberLazyListState(chapter.blockAt(reader.offset))
    val page = remember(chapter) { PageLayout(chapter, list) }
    val target by rememberUpdatedState(reader.offset)
    val scope = rememberCoroutineScope()

    // Runs again after a jump and when the look changes, because lines are elsewhere then.
    LaunchedEffect(page, reader.jump, style) {
        page.scrollTo(target)
        snapshotFlow { page.topOffset() to !list.canScrollForward }.collectLatest { (offset, isAtEnd) ->
            delay(SCROLL_REST_MILLIS)
            send(ReaderIntent.Moved(offset, isAtEnd))
        }
    }

    val now by narration.collectAsState()
    val spoken = now.spoken.takeIf { isRead }
    val previous = remember(page) { arrayOfNulls<Int>(1) }
    LaunchedEffect(page, spoken?.start) {
        val before = previous[0]
        previous[0] = spoken?.start
        // Whoever scrolled away to read something else is left alone.
        if (spoken != null && (before == null || page.position(before) != null) && page.position(spoken.start) == null) page.follow(spoken.start)
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(takesFocus) { if (takesFocus) focus.requestFocus() }
    fun turnPage(direction: Int) = scope.launch { list.animateScrollBy(direction * list.layoutInfo.viewportSize.height * 0.9f) }

    val clipboard = rememberEditorClipboard()
    fun copy() {
        clipboard.copy(reader.selectedText)
        send(ReaderIntent.Select(null))
    }

    val selection = remember(page) { PageSelection(page) { send(ReaderIntent.Select(it)) } }
    ScrollWithSelection(selection, with(LocalDensity.current) { EDGE.toPx() })
    val haptic = LocalHapticFeedback.current
    val tap by rememberUpdatedState { at: Offset ->
        when {
            reader.selection != null -> send(ReaderIntent.Select(null))
            else -> {
                val marked = page.wordAt(at)?.let(reader::highlightsIn)?.firstOrNull()
                if (marked != null) send(ReaderIntent.Select(TextMatch(marked.place.offset, marked.end))) else if (isRead) page.offsetAt(at)?.let { send(SpeechIntent.Seek(it)) }
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val highlights = reader.highlights.filter { it.place.chapter == reader.chapterIndex }.map { it to it.color.onPage() }
    val selected = colors.primary.copy(alpha = SELECTION_ALPHA)

    Box(
        Modifier.fillMaxSize().focusRequester(focus).onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            if (event.isCtrlPressed || event.isMetaPressed) {
                when (event.key) {
                    Key.C -> if (reader.selection != null) copy()
                    Key.A -> send(ReaderIntent.Select(TextMatch(0, chapter.plainText.length)))
                    else -> return@onKeyEvent false
                }
                return@onKeyEvent true
            }
            when (event.key) {
                Key.PageDown -> turnPage(1)
                Key.PageUp -> turnPage(-1)
                Key.Spacebar -> turnPage(if (event.isShiftPressed) -1 else 1)
                Key.DirectionDown -> scope.launch { list.animateScrollBy(LINE_SCROLL) }
                Key.DirectionUp -> scope.launch { list.animateScrollBy(-LINE_SCROLL) }
                else -> return@onKeyEvent false
            }
            true
        }.focusable(),
    ) {
        val left = remember { floatArrayOf(0f) }
        LazyColumn(
            Modifier.fillMaxSize().onPlaced { left[0] = it.positionInRoot().x }.pointerInput(page) {
                detectSelection(page, selection, haptic) {
                    focus.requestFocus()
                    tap(it)
                }
            },
            list, contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(chapter.blocks) { index, block ->
                Box(Modifier.widthIn(max = MAX_TEXT_WIDTH + style.margin.dp * 2).fillMaxWidth().padding(horizontal = style.margin.dp)) {
                    val start = chapter.starts[index]
                    val end = start + block.text.length
                    val marks = highlights.mapNotNull { (it, color) -> mark(it.place.offset, it.end, start, end, color, it.note.isNotEmpty()) } + listOfNotNull(
                        spoken?.let { mark(it.start, it.end, start, end, colors.primaryContainer) },
                        reader.selection?.let { mark(it.start, it.end, start, end, selected) },
                    )
                    val translated = translation?.page?.blocks?.get(index)
                    val showsOriginal = translated == null || translation.keepOriginal
                    // Positions on the page belong to the original text, so without it there are none.
                    if (!showsOriginal) LaunchedEffect(page, index) { page.texts -= index }
                    Column {
                        if (showsOriginal) {
                            BlockView(reader.book, block, style, marks, onLayout = { page.texts[index] = it }, onPlaced = { page.lefts[index] = it - left[0] })
                        }
                        if (translated != null) {
                            // Sentences do not match one to one, so the whole paragraph is marked while it is read.
                            val isSpoken = !showsOriginal && spoken != null && spoken.start < end && spoken.end > start
                            val spokenMark = if (isSpoken) listOf(Mark(0, translated.length, colors.primaryContainer, hasNote = false)) else emptyList()
                            Box(Modifier.alpha(if (showsOriginal) 0.7f else 1f)) {
                                BlockView(reader.book, block.withText(translated), style, spokenMark, onLayout = {}, onPlaced = {})
                            }
                        }
                    }
                }
            }
            item { ChapterEnd(reader, send) }
        }
        val range = reader.selection
        if (range != null) {
            if (isTouch) {
                SelectionHandle(page, selection, range, isStart = true)
                SelectionHandle(page, selection, range, isStart = false)
            }
            if (!selection.isMoving) SelectionMenu(page, range, reader, canReadAloud, canTranslate, ::copy, send)
        }
    }
}

private fun Block.withText(text: String): Block = when (this) {
    is Block.Heading -> copy(text = text)
    is Block.Paragraph -> copy(text = text, spans = emptyList())
    is Block.Image, Block.Divider -> this
}

/** Color behind some characters of a block. */
private data class Mark(val start: Int, val end: Int, val color: Color, val hasNote: Boolean)

/** The part of a range in the chapter that falls into the block from [blockStart] to [blockEnd]. */
private fun mark(start: Int, end: Int, blockStart: Int, blockEnd: Int, color: Color, hasNote: Boolean = false): Mark? =
    if (start < blockEnd && end > blockStart) {
        // The sign for a note stands once, beside the first line.
        Mark(maxOf(start, blockStart) - blockStart, minOf(end, blockEnd) - blockStart, color, hasNote && start >= blockStart)
    } else {
        null
    }

@Composable
private fun BlockView(book: Book, block: Block, style: PageStyle, marks: List<Mark>, onLayout: (TextLayoutResult) -> Unit, onPlaced: (Float) -> Unit) {
    val body = TextStyle(
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = style.font.family,
        fontSize = style.fontSize.sp,
        lineHeight = (style.lineSpacing / 10f).em,
    )
    // The user removed this paragraph.
    if (block !is Block.Image && block != Block.Divider && block.text.isEmpty()) return
    val space = (style.fontSize * 0.8f).dp
    when (block) {
        is Block.Heading -> {
            val scale = HEADING_SCALES[(block.level - 1).coerceIn(HEADING_SCALES.indices)]
            val heading = body.copy(fontSize = body.fontSize * scale, fontWeight = FontWeight.Bold, lineHeight = 1.25.em)
            PageText(AnnotatedString(block.text), heading, Modifier.padding(bottom = space * 1.4f).semantics { heading() }, marks, onLayout, onPlaced)
        }
        is Block.Paragraph -> {
            val text = remember(block) { styled(block) }
            val indent = when (block.kind) {
                ParagraphKind.Quote -> 24.dp
                ParagraphKind.ListItem -> 12.dp
                else -> 0.dp
            }
            val face = if (block.kind == ParagraphKind.Preformatted) body.copy(fontFamily = FontFamily.Monospace, fontSize = body.fontSize * 0.85f) else body
            PageText(text, face, Modifier.padding(start = indent, bottom = space), marks, onLayout, onPlaced)
        }
        is Block.Image -> Picture(book, block, Modifier.padding(bottom = space))
        Block.Divider -> HorizontalDivider(Modifier.padding(horizontal = 48.dp, vertical = space), color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun PageText(
    text: AnnotatedString, style: TextStyle, modifier: Modifier, marks: List<Mark>, onLayout: (TextLayoutResult) -> Unit, onPlaced: (Float) -> Unit,
) {
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    val noteSign = MaterialTheme.colorScheme.primary
    Text(
        text,
        modifier.fillMaxWidth().onPlaced { onPlaced(it.positionInRoot().x) }.drawBehind {
            val shown = layout[0] ?: return@drawBehind
            for (mark in marks) {
                if (mark.end > shown.layoutInput.text.length) continue
                drawPath(shown.getPathForRange(mark.start, mark.end), mark.color)
                if (mark.hasNote) {
                    val line = shown.getLineForOffset(mark.start)
                    drawCircle(noteSign, NOTE_SIGN.toPx(), Offset(-NOTE_SIGN.toPx() * 2, (shown.getLineTop(line) + shown.getLineBottom(line)) / 2))
                }
            }
        },
        style = style,
        color = Color.Unspecified,
        onTextLayout = {
            layout[0] = it
            onLayout(it)
        },
    )
}

private fun styled(paragraph: Block.Paragraph): AnnotatedString = buildAnnotatedString {
    append(paragraph.text)
    for (span in paragraph.spans) {
        val look = when (span.style) {
            SpanKind.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
            SpanKind.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
        }
        addStyle(look, span.start, span.end)
    }
}

/** Null until the picture is loaded, and when it can not be shown. */
@Composable
internal fun rememberPicture(book: Book, path: String): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, book, path) {
        value = withContext(Dispatchers.Default) {
            // Books contain pictures in formats that not every system can show, such as SVG.
            runCatching { book.image(path)?.decodeToImageBitmap() }.getOrNull()
        }
    }
    return picture
}

@Composable
private fun Picture(book: Book, image: Block.Image, modifier: Modifier) {
    val shown = rememberPicture(book, image.path)
    if (shown != null) {
        Image(shown, image.description, modifier.fillMaxWidth().heightIn(max = 560.dp), contentScale = ContentScale.Inside)
    } else if (!image.description.isNullOrBlank()) {
        Text(image.description.orEmpty(), modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ChapterEnd(reader: ReaderState, send: (AppIntent) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), Alignment.Center) {
        if (reader.hasNext) {
            TextButton({ send(ReaderIntent.TurnChapter(1)) }) {
                Text("Next: ${reader.book.chapters[reader.chapterIndex + 1].title}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text("The end", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val HEADING_SCALES = listOf(1.6f, 1.35f, 1.2f, 1.1f)
private val MAX_TEXT_WIDTH = 680.dp
private val EDGE = 48.dp
private val NOTE_SIGN = 3.dp
private const val SELECTION_ALPHA = 0.3f
internal const val LINE_SCROLL = 80f
internal const val SCROLL_REST_MILLIS = 250L
