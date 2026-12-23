package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.ReaderIntent
import dev.nikhil.notepad.app.ReaderState
import dev.nikhil.notepad.narrator.NarrationState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The pages of a chapter as they were printed. Two fingers or a double tap zoom in. */
@Composable
internal fun OriginalPages(reader: ReaderState, narration: StateFlow<NarrationState>, isRead: Boolean, takesFocus: Boolean, send: (AppIntent) -> Unit) {
    val chapter = reader.chapter
    val pages = chapter.pages
    val list = rememberLazyListState(chapter.pageAt(reader.offset))
    val sideways = rememberScrollState()
    val scope = rememberCoroutineScope()
    val place by rememberUpdatedState(reader.offset)

    LaunchedEffect(chapter, reader.jump) {
        if (list.firstVisibleItemIndex != chapter.pageAt(place)) list.scrollToItem(chapter.pageAt(place))
        snapshotFlow { list.firstVisibleItemIndex to !list.canScrollForward }.collectLatest { (index, isAtEnd) ->
            delay(SCROLL_REST_MILLIS)
            // Inside a page the exact place in the text is kept, so that switching back finds it again.
            val offset = if (chapter.pageAt(place) == index) place else pages.getOrNull(index)?.start ?: place
            send(ReaderIntent.Moved(offset, isAtEnd))
        }
    }

    val now by narration.collectAsState()
    val spokenPage = now.spoken?.takeIf { isRead }?.let { chapter.pageAt(it.start) }
    val previous = remember(chapter) { arrayOfNulls<Int>(1) }
    LaunchedEffect(chapter, spokenPage) {
        val before = previous[0]
        previous[0] = spokenPage
        val visible = list.layoutInfo.visibleItemsInfo.map { it.index }
        // Whoever scrolled away to look at something else is left alone.
        if (spokenPage != null && (before == null || before in visible) && spokenPage != list.firstVisibleItemIndex) list.animateScrollToItem(spokenPage)
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(takesFocus) { if (takesFocus) focus.requestFocus() }
    fun turnPage(direction: Int) = scope.launch { list.animateScrollBy(direction * list.layoutInfo.viewportSize.height * 0.9f) }

    var zoom by remember { mutableFloatStateOf(1f) }
    // While two fingers move, the finished picture is stretched. The pages are laid out again at the end.
    var pinch by remember { mutableFloatStateOf(1f) }
    var centre by remember { mutableStateOf(Offset.Zero) }
    fun zoomBy(change: Float, around: Offset) {
        val target = (zoom * change).coerceIn(1f, MAX_ZOOM)
        val factor = target / zoom
        pinch = 1f
        if (factor == 1f) return
        val index = list.firstVisibleItemIndex
        val down = (list.firstVisibleItemScrollOffset + around.y) * factor - around.y
        val across = (sideways.value + around.x) * factor - around.x
        zoom = target
        scope.launch {
            withFrameNanos { }
            list.scrollToItem(index, down.roundToInt())
            sideways.scrollTo(across.roundToInt())
        }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().focusRequester(focus).onKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (event.key) {
                Key.PageDown -> turnPage(1)
                Key.PageUp -> turnPage(-1)
                Key.Spacebar -> turnPage(if (event.isShiftPressed) -1 else 1)
                Key.DirectionDown -> scope.launch { list.animateScrollBy(LINE_SCROLL) }
                Key.DirectionUp -> scope.launch { list.animateScrollBy(-LINE_SCROLL) }
                else -> return@onKeyEvent false
            }
            true
        }.focusable().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) {
                        if (pinch == 1f) centre = event.calculateCentroid()
                        pinch = (pinch * event.calculateZoom()).coerceIn(1f / zoom, MAX_ZOOM / zoom)
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                if (pinch != 1f) zoomBy(pinch, centre)
            }
        }.pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { zoomBy(if (zoom > 1f) 1f / zoom else DOUBLE_TAP_ZOOM, it) })
        },
    ) {
        val screenWidth = maxWidth
        val pageWidth = min(screenWidth, MAX_PAGE_WIDTH) * zoom
        val stretched = Modifier.graphicsLayer {
            scaleX = pinch
            scaleY = pinch
            transformOrigin = TransformOrigin(centre.x / size.width.coerceAtLeast(1f), centre.y / size.height.coerceAtLeast(1f))
        }
        Box(stretched.fillMaxSize().horizontalScroll(sideways)) {
            LazyColumn(
                Modifier.width(maxOf(screenWidth, pageWidth)).fillMaxHeight(), list,
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                itemsIndexed(pages) { _, page ->
                    val picture = rememberPicture(reader.book, page.path)
                    Box(Modifier.width(pageWidth).aspectRatio(1f / page.shape.coerceIn(0.1f, 10f)).background(Color.White)) {
                        if (picture != null) Image(picture, "Page ${page.number}", Modifier.fillMaxSize())
                    }
                }
                item { Box(Modifier.width(screenWidth)) { ChapterEnd(reader, send) } }
            }
        }
    }
}

private val MAX_PAGE_WIDTH = 900.dp
private const val MAX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.2f
