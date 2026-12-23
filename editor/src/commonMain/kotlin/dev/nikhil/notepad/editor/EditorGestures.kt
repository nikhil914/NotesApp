package dev.nikhil.notepad.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.drag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.positionChanged
import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.Words
import kotlin.math.abs

internal class EditorGestureCallbacks(
    val onFocus: () -> Unit,
    val onTapped: () -> Unit,
    val onContextMenu: (Offset) -> Unit,
    /** Position while a selection is dragged, or null at the end. Drives scrolling at the edges. */
    val onDragSelect: (Offset?, extendTo: (Offset) -> Unit) -> Unit,
    val onZoom: (steps: Int) -> Unit,
)

/** Like `awaitFirstDown`, but also reports the right mouse button. */
private suspend fun AwaitPointerEventScope.awaitAnyPress(): PointerInputChange {
    while (true) {
        awaitPointerEvent().changes.firstOrNull { it.changedToDown() }?.let { return it }
    }
}

/** Handles taps, clicks and selection drags. Plain touch drags are left to the scroll modifiers. */
internal suspend fun PointerInputScope.detectEditorGestures(state: EditorState, callbacks: EditorGestureCallbacks) {
    var lastDownTime = 0L
    var lastDownPosition = Offset.Unspecified
    var clicks = 0
    awaitEachGesture {
        val down = awaitAnyPress()
        val event = currentEvent
        val near = lastDownPosition != Offset.Unspecified &&
            (down.position - lastDownPosition).getDistance() < viewConfiguration.touchSlop * 2
        clicks = if (near && down.uptimeMillis - lastDownTime < viewConfiguration.doubleTapTimeoutMillis) clicks % 3 + 1 else 1
        lastDownTime = down.uptimeMillis
        lastDownPosition = down.position

        val inGutter = state.frame().gutterWidth.let { down.position.x < it * 0.85f }
        if (down.type == PointerType.Mouse) {
            callbacks.onFocus()
            if (event.buttons.isSecondaryPressed) {
                val offset = state.offsetAt(down.position)
                if (state.document.carets.none { !it.isCollapsed && offset in it.start..it.end }) state.placeCaret(offset)
                down.consume()
                // Waits for the release, or that same release would count as a click outside the menu.
                do {
                    val next = awaitPointerEvent()
                    next.changes.forEach { it.consume() }
                } while (next.changes.any { it.pressed })
                callbacks.onContextMenu(down.position)
                return@awaitEachGesture
            }
            if (!event.buttons.isPrimaryPressed) return@awaitEachGesture
            down.consume()
            if (inGutter) return@awaitEachGesture toggleBookmark(state, down.position)
            val keys = event.keyboardModifiers
            mouseSelect(
                state, down, clicks,
                extend = keys.isShiftPressed && !keys.isAltPressed,
                column = keys.isAltPressed,
                addCaret = keys.isCtrlPressed || keys.isMetaPressed,
                callbacks,
            )
        } else {
            touch(state, down, clicks, inGutter, callbacks)
        }
    }
}

private fun toggleBookmark(state: EditorState, position: Offset) {
    state.document.toggleBookmark(state.document.text.lineAt(state.offsetAt(position)))
}

private suspend fun AwaitPointerEventScope.mouseSelect(
    state: EditorState,
    down: PointerInputChange,
    clicks: Int,
    extend: Boolean,
    column: Boolean,
    addCaret: Boolean,
    callbacks: EditorGestureCallbacks,
) {
    state.touchSelection = false
    val offset = state.offsetAt(down.position)
    val extendTo: (Offset) -> Unit
    when {
        column -> {
            val anchor = state.columnAt(down.position)
            extendTo = { position ->
                val head = state.columnAt(position)
                state.commands.selectColumn(anchor.first, anchor.second, head.first, head.second)
            }
            extendTo(down.position)
        }
        addCaret -> {
            state.commands.toggleCaretAt(offset)
            return
        }
        clicks == 2 -> {
            state.selectWordAt(offset)
            extendTo = wordDrag(state)
        }
        clicks == 3 -> {
            state.commands.run(EditorAction.SelectLine)
            return
        }
        else -> {
            state.placeCaret(offset, extend)
            extendTo = { position -> state.placeCaret(state.offsetAt(position), extend = true) }
        }
    }
    try {
        drag(down.id) { change ->
            change.consume()
            extendTo(change.position)
            callbacks.onDragSelect(change.position, extendTo)
        }
    } finally {
        callbacks.onDragSelect(null, extendTo)
    }
}

/** Extends word by word from the word that is selected now. */
private fun wordDrag(state: EditorState): (Offset) -> Unit {
    val first = state.document.primary
    return { position ->
        val offset = state.offsetAt(position)
        val word = Words.around(state.document.text, offset)
        if (offset < first.start) state.document.select(first.end, word.first) else state.document.select(first.start, maxOf(first.end, word.last + 1))
    }
}

private suspend fun AwaitPointerEventScope.touch(
    state: EditorState,
    down: PointerInputChange,
    clicks: Int,
    inGutter: Boolean,
    callbacks: EditorGestureCallbacks,
) {
    val lifted = try {
        withTimeout(viewConfiguration.longPressTimeoutMillis) { awaitLift(callbacks) }
    } catch (_: PointerEventTimeoutCancellationException) {
        if (inGutter) return
        val pressed = currentEvent.changes.firstOrNull { it.id == down.id && it.pressed } ?: return
        callbacks.onFocus()
        state.selectWordAt(state.offsetAt(down.position))
        state.touchSelection = true
        val extendTo = wordDrag(state)
        try {
            drag(pressed.id) { change ->
                change.consume()
                extendTo(change.position)
                callbacks.onDragSelect(change.position, extendTo)
            }
        } finally {
            callbacks.onDragSelect(null, extendTo)
        }
        currentEvent.changes.forEach { it.consume() }
        return
    } ?: return

    lifted.consume()
    if (inGutter) return toggleBookmark(state, down.position)
    val offset = state.offsetAt(down.position)
    val caret = state.document.primary
    callbacks.onFocus()
    if (clicks == 2) {
        state.selectWordAt(offset)
        state.touchSelection = true
    } else {
        // Tapping the caret again shows the toolbar, for paste and select all.
        val sameSpot = caret.isCollapsed && caret.head == offset && !state.touchSelection
        state.placeCaret(offset)
        state.touchSelection = sameSpot
    }
    callbacks.onTapped()
}

/** Waits for the finger to lift. Returns null when the gesture became a scroll or a pinch. */
private suspend fun AwaitPointerEventScope.awaitLift(callbacks: EditorGestureCallbacks): PointerInputChange? {
    var travelled = Offset.Zero
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) {
            pinch(callbacks)
            return null
        }
        val change = event.changes.first()
        if (change.isConsumed) return null
        if (!change.pressed) return change
        if (change.positionChanged()) travelled += change.position - change.previousPosition
        if (travelled.getDistance() > viewConfiguration.touchSlop) return null
    }
}

private suspend fun AwaitPointerEventScope.pinch(callbacks: EditorGestureCallbacks) {
    var zoom = 1f
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.none { it.pressed }) return
        if (event.changes.count { it.pressed } > 1) {
            zoom *= event.calculateZoom()
            if (abs(zoom - 1f) > 0.08f) {
                callbacks.onZoom(if (zoom > 1f) 1 else -1)
                zoom = 1f
            }
        }
        event.changes.forEach { it.consume() }
    }
}

/** Control or Command plus the mouse wheel changes the font size. */
internal suspend fun PointerInputScope.detectWheelZoom(onZoom: (Int) -> Unit) = awaitPointerEventScope {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val keys = event.keyboardModifiers
        if (event.type == PointerEventType.Scroll && (keys.isCtrlPressed || keys.isMetaPressed)) {
            val delta = event.changes.sumOf { it.scrollDelta.y.toDouble() }
            if (delta != 0.0) onZoom(if (delta < 0) 1 else -1)
            event.changes.forEach { it.consume() }
        }
    }
}
