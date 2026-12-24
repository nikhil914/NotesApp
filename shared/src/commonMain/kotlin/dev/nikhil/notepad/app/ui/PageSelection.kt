package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.text.TextMatch
import kotlin.math.roundToInt

/**
 * Selects text on a book page with a finger or the mouse.
 *
 * Compose's own selection forgets paragraphs that scroll out of view and does not tell which text is selected.
 * This one only keeps two positions in the chapter's text.
 */
internal class PageSelection(private val page: PageLayout, private val onChange: (TextMatch) -> Unit) {
    /** True while a finger or the mouse changes the selection. */
    var isMoving by mutableStateOf(false)
        private set

    private var pointer = Offset.Zero
    private var anchor = TextMatch(0, 0)
    private var byWord = false
    private var last: TextMatch? = null

    /** @param from always stays selected, unless it is empty. */
    fun start(from: TextMatch, byWord: Boolean, at: Offset) {
        anchor = from
        pointer = at
        last = null
        this.byWord = byWord
        isMoving = true
        update()
    }

    fun moveTo(point: Offset) {
        pointer = point
        update()
    }

    fun end() {
        isMoving = false
    }

    private fun update() {
        val offset = page.offsetAt(pointer) ?: return
        val reached = (if (byWord) page.wordAt(pointer) else null) ?: TextMatch(offset, offset)
        val range = TextMatch(minOf(anchor.start, reached.start), maxOf(anchor.end, reached.end))
        if (range.start == range.end || range == last) return
        last = range
        onChange(range)
    }

    /** Keeps the page moving while the pointer rests at its upper or lower edge. */
    suspend fun scrollAtEdges(edge: Float) {
        while (true) {
            withFrameNanos { }
            val height = page.list.layoutInfo.viewportSize.height
            val beyond = when {
                pointer.y < edge -> pointer.y - edge
                pointer.y > height - edge -> pointer.y - (height - edge)
                else -> 0f
            }
            if (beyond != 0f && page.list.scrollBy(beyond.coerceIn(-edge, edge) / SCROLL_FRAMES) != 0f) update()
        }
    }

    private companion object {
        const val SCROLL_FRAMES = 4f
    }
}

/** A long press or a double click selects a word, and moving on selects more. Dragging with the mouse selects at once. */
internal suspend fun PointerInputScope.detectSelection(page: PageLayout, selection: PageSelection, haptic: HapticFeedback, onTap: (Offset) -> Unit) {
    var lastDown: PointerInputChange? = null
    var clicks = 0
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.isConsumed) return@awaitEachGesture
        if (down.type != PointerType.Mouse) return@awaitEachGesture touch(down, page, selection, haptic, onTap)
        if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture

        val before = lastDown
        val isRepeated = before != null && down.uptimeMillis - before.uptimeMillis < viewConfiguration.doubleTapTimeoutMillis &&
            (down.position - before.position).getDistance() < viewConfiguration.touchSlop
        clicks = if (isRepeated) clicks + 1 else 1
        lastDown = down
        val offset = page.offsetAt(down.position) ?: return@awaitEachGesture
        when (clicks) {
            1 -> Unit
            2 -> page.wordAt(down.position)?.let { selection.start(it, byWord = true, down.position) }
            else -> selection.start(page.paragraphAt(offset), byWord = true, down.position)
        }
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (selection.isMoving) {
                    selection.moveTo(change.position)
                } else if (clicks == 1 && (change.position - down.position).getDistance() > MOUSE_SLOP) {
                    selection.start(TextMatch(offset, offset), byWord = false, change.position)
                }
                change.consume()
            }
            if (clicks == 1 && !selection.isMoving) onTap(down.position)
        } finally {
            selection.end()
        }
    }
}

private suspend fun AwaitPointerEventScope.touch(
    down: PointerInputChange, page: PageLayout, selection: PageSelection, haptic: HapticFeedback, onTap: (Offset) -> Unit,
) {
    try {
        val up = withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
        if (up != null) onTap(up.position)
        return
    } catch (_: PointerEventTimeoutCancellationException) {
        // The finger is still down and has not moved: a long press.
    }
    val word = page.wordAt(down.position) ?: return
    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    selection.start(word, byWord = true, down.position)
    try {
        while (true) {
            // Taken before the list sees it, or the list would scroll along.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            selection.moveTo(change.position)
        }
    } finally {
        selection.end()
    }
}

/** The grip at one end of the selection, for fingers. */
@Composable
internal fun SelectionHandle(page: PageLayout, selection: PageSelection, range: TextMatch, isStart: Boolean) {
    val now by rememberUpdatedState(range)
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier
            .offset {
                val edge = page.edge(now, isStart)
                val isShown = edge != null && edge.bottom in 0f..page.list.layoutInfo.viewportSize.height.toFloat()
                if (edge == null || !isShown) return@offset FAR_AWAY
                IntOffset((if (isStart) edge.left - HANDLE_TARGET.toPx() else edge.left).roundToInt(), edge.bottom.roundToInt())
            }
            .size(HANDLE_TARGET)
            .semantics { contentDescription = if (isStart) "Start of the selection" else "End of the selection" }
            .pointerInput(page, isStart) {
                var at = Offset.Zero
                detectDragGestures(
                    onDragStart = {
                        page.edge(now, isStart)?.let { edge ->
                            at = edge.center
                            val fixed = if (isStart) now.end else now.start
                            selection.start(TextMatch(fixed, fixed), byWord = false, at)
                        }
                    },
                    onDragEnd = selection::end,
                    onDragCancel = selection::end,
                ) { change, moved ->
                    change.consume()
                    at += moved
                    if (selection.isMoving) selection.moveTo(at)
                }
            },
    ) {
        val radius = HANDLE_RADIUS.toPx()
        val x = if (isStart) size.width - radius else radius
        drawCircle(color, radius, Offset(x, radius))
        drawRect(color, Offset(if (isStart) x else 0f, 0f), Size(radius, radius))
    }
}

/** Scrolls while [selection] is dragged to an edge of the page. */
@Composable
internal fun ScrollWithSelection(selection: PageSelection, edge: Float) {
    if (selection.isMoving) LaunchedEffect(selection) { selection.scrollAtEdges(edge) }
}

private val HANDLE_TARGET = 40.dp
private val HANDLE_RADIUS = 10.dp
private val FAR_AWAY = IntOffset(-10_000, 0)
private const val MOUSE_SLOP = 3f
