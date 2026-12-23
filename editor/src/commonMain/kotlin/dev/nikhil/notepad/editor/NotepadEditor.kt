package dev.nikhil.notepad.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.nikhil.notepad.text.Brackets
import dev.nikhil.notepad.text.Caret
import dev.nikhil.notepad.text.TextMatch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.yield
import kotlin.math.roundToInt

/** Clipboard access that the host provides, so the editor does not depend on one Compose API. */
interface EditorClipboard {
    fun copy(text: String)
    fun paste(insert: (String) -> Unit)
}

/**
 * A text editor that measures and draws only the lines on screen.
 *
 * @param contextMenu shown at the given position after a right click, or beside a touch selection.
 */
@Composable
fun NotepadEditor(
    state: EditorState,
    options: EditorOptions,
    clipboard: EditorClipboard,
    modifier: Modifier = Modifier,
    description: String = "Text editor",
    onZoom: (steps: Int) -> Unit = {},
    onFocused: () -> Unit = {},
    contextMenu: @Composable (position: Offset, dismiss: () -> Unit) -> Unit = { _, _ -> },
    selectionToolbar: @Composable () -> Unit = {},
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val setup = remember(options, measurer, density) {
        with(density) { EditorState.Setup(options, measurer, padding = 12.dp.toPx(), gutterGap = 10.dp.toPx()) }
    }
    state.configure(setup)

    val keyboard = LocalSoftwareKeyboardController.current
    val bridge = remember(state) { TextInputBridge(state) }
    var menuPosition by remember(state) { mutableStateOf<Offset?>(null) }
    var drag by remember(state) { mutableStateOf<Pair<Offset, (Offset) -> Unit>?>(null) }
    val zoom by rememberUpdatedState(onZoom)
    val focused by rememberUpdatedState(onFocused)

    val gestures = remember(state, keyboard) {
        EditorGestureCallbacks(
            onFocus = { state.requestFocus() },
            onTapped = { keyboard?.show() },
            onContextMenu = { menuPosition = it },
            onDragSelect = { position, extendTo -> drag = position?.let { it to extendTo } },
            onZoom = { zoom(it) },
        )
    }

    HighlightAhead(state)
    ScrollWhileDragging(state, drag)

    Box(
        modifier
            .clipToBounds()
            .semantics { contentDescription = description }
            .onPreviewKeyEvent { event ->
                val command = EditorKeys.commandFor(event, options.commandKeyIsMeta) ?: return@onPreviewKeyEvent false
                // The keyboard owns Enter and Backspace while it composes a character.
                if (state.composition != null && command is KeyCommand.Edit) return@onPreviewKeyEvent false
                execute(command, state, clipboard)
                true
            },
    ) {
        HiddenInput(state, bridge, options) { isFocused ->
            state.isFocused = isFocused
            if (isFocused) focused()
        }
        EditorCanvas(
            state,
            options,
            Modifier
                .fillMaxSize()
                .onSizeChanged(state::resize)
                .pointerHoverIcon(PointerIcon.Text)
                .pointerInput(state) { detectWheelZoom { zoom(it) } }
                .scrollable(rememberScrollableState { delta -> -state.scrollBy(-delta) }, Orientation.Vertical)
                .scrollable(
                    rememberScrollableState { delta -> -state.scrollHorizontallyBy(-delta) },
                    Orientation.Horizontal,
                    enabled = !options.wordWrap,
                )
                .pointerInput(state, gestures) { detectEditorGestures(state, gestures) },
        )
        if (state.touchSelection) {
            SelectionHandles(state, options.colors.caret)
            SelectionToolbar(state, selectionToolbar)
        }
        ScrollBar(state, options.colors.scrollbar)
        menuPosition?.let { position ->
            Box(Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }) {
                contextMenu(position) { menuPosition = null }
            }
        }
    }
}

private fun execute(command: KeyCommand, state: EditorState, clipboard: EditorClipboard) {
    when (command) {
        is KeyCommand.Edit -> state.run(command.action)
        is KeyCommand.Page -> state.movePage(command.direction, command.extend)
        is KeyCommand.Scroll -> state.scrollBy(command.rows * (state.caretRect(state.document.primary.head)?.height ?: 48f))
        is KeyCommand.Clipboard -> when (command.key) {
            ClipboardKey.Copy -> clipboard.copy(state.commands.copyText())
            ClipboardKey.Cut -> {
                clipboard.copy(state.commands.cutText())
                state.revealCaret()
            }
            ClipboardKey.Paste -> clipboard.paste(state::paste)
        }
    }
}

/** Reads far lines for highlighting in short steps between frames. */
@Composable
private fun HighlightAhead(state: EditorState) {
    LaunchedEffect(state, state.highlightTarget) {
        if (state.highlightTarget != null) while (state.highlightMore()) yield()
    }
}

/** Keeps scrolling while a selection is dragged past the top or bottom edge. */
@Composable
private fun ScrollWhileDragging(state: EditorState, drag: Pair<Offset, (Offset) -> Unit>?) {
    LaunchedEffect(drag) {
        val (position, extendTo) = drag ?: return@LaunchedEffect
        val height = state.viewport.height
        val overshoot = when {
            position.y < 0 -> position.y
            position.y > height -> position.y - height
            else -> return@LaunchedEffect
        }
        while (isActive) {
            withFrameNanos { }
            state.scrollBy((overshoot * 0.3f).coerceIn(-120f, 120f))
            extendTo(position)
        }
    }
}

/**
 * The invisible field that the keyboard talks to. It sits at the caret, so windows for composed
 * input open in the right place.
 */
@Composable
private fun HiddenInput(state: EditorState, bridge: TextInputBridge, options: EditorOptions, onFocus: (Boolean) -> Unit) {
    val revision = state.revision
    val value = remember(revision, bridge) {
        bridge.sync()
        bridge.value
    }
    var shown by remember(bridge) { mutableStateOf(value) }
    if (shown != value && bridge.value == value) shown = value
    LaunchedEffect(bridge, revision) {
        withFrameNanos { }
        bridge.onFrameDrawn()
    }
    var inner by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .offset {
                val caret = state.caretRect(state.document.primary.head) ?: Rect.Zero
                IntOffset(caret.left.roundToInt().coerceIn(0, maxOf(0, state.viewport.width - 2)), caret.top.roundToInt())
            }
            .size(1.dp, 24.dp)
            .clipToBounds()
            .alpha(0f),
    ) {
        BasicTextField(
            value = shown,
            onValueChange = {
                bridge.onInput(it)
                shown = bridge.value
            },
            modifier = Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .offset { IntOffset(-inner.x.roundToInt(), -inner.y.roundToInt()) }
                .width(600.dp)
                .focusRequester(state.focusRequester)
                .onFocusChanged {
                    if (!it.isFocused) bridge.onFocusLost()
                    onFocus(it.isFocused)
                },
            textStyle = options.textStyle,
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = KeyboardType.Text),
            onTextLayout = { layout ->
                val end = shown.selection.end
                if (end <= layout.layoutInput.text.length) inner = layout.getCursorRect(end).topLeft
            },
        )
    }
}

@Composable
private fun EditorCanvas(state: EditorState, options: EditorOptions, modifier: Modifier) {
    var caretOn by remember { mutableStateOf(true) }
    LaunchedEffect(state.revision, state.isFocused) {
        caretOn = true
        while (state.isFocused) {
            delay(CARET_BLINK_MILLIS)
            caretOn = !caretOn
        }
    }
    val brackets = remember(state.revision) {
        val caret = state.document.carets.singleOrNull()?.takeIf { it.isCollapsed }
        caret?.let { Brackets.matchAt(state.document.text, it.head) }
    }
    Canvas(modifier) {
        val colors = options.colors
        drawRect(colors.background)
        val frame = state.frame()
        val carets = state.document.carets
        val activeLine = state.document.text.lineAt(state.document.primary.head)
        clipRect(left = if (options.lineNumbers) frame.gutterWidth - 4.dp.toPx() else 0f) {
            val left = frame.gutterWidth - state.scrollX
            for (block in frame.blocks) {
                if (options.highlightCurrentLine && block.line == activeLine && carets.size == 1 && carets[0].isCollapsed) {
                    drawRect(colors.currentLine, Offset(0f, block.top), Size(size.width, block.height))
                }
                translate(left, block.top) {
                    state.spoken?.let { drawRange(block, it.start, it.end, colors.spoken) }
                    drawMatches(state, block, colors)
                    for (caret in carets.overlapping(block)) {
                        // The current match has its own color. Two layers on top of each other would be hard to read.
                        if (caret.start == state.currentMatch?.start && caret.end == state.currentMatch?.end) continue
                        drawRange(block, caret.start, caret.end, colors.selection, caret.end > block.end)
                    }
                    brackets?.let { (a, b) ->
                        for (at in intArrayOf(a, b)) if (at >= block.start && at < block.end) drawRange(block, at, at + 1, colors.bracket)
                    }
                    drawText(block.layout, color = colors.text)
                    if (options.showWhitespace) drawWhitespace(block, colors.whitespace)
                    state.composition?.let { drawUnderline(block, it, colors.text) }
                }
                if (state.isFocused && caretOn) {
                    for (caret in carets) if (caret.head in block.start..block.end && frame.blockAt(caret.head) === block) {
                        val rect = block.caretRect(caret.head)
                        drawRect(colors.caret, Offset(left + rect.left - 1.dp.toPx() / 2, rect.top), Size(2.dp.toPx(), rect.height))
                    }
                }
            }
        }
        if (options.lineNumbers) drawGutter(state, frame, activeLine, colors)
    }
}

/** Selections that reach into [block]. Carets are sorted, so a binary search finds the first. */
private fun List<Caret>.overlapping(block: Block): Sequence<Caret> {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (this[middle].end <= block.start) low = middle + 1 else high = middle
    }
    return generateSequence(low) { it + 1 }.takeWhile { it < size && this[it].start <= block.end }
        .map { this[it] }.filterNot { it.isCollapsed }
}

private fun DrawScope.drawMatches(state: EditorState, block: Block, colors: EditorColors) {
    val matches = state.matches
    if (matches.isEmpty()) return
    var low = 0
    var high = matches.size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (matches[middle].end <= block.start) low = middle + 1 else high = middle
    }
    var index = low
    while (index < matches.size && matches[index].start < block.end) {
        val match: TextMatch = matches[index++]
        drawRange(block, match.start, match.end, if (match == state.currentMatch) colors.currentMatch else colors.match)
    }
}

private fun DrawScope.drawRange(block: Block, start: Int, end: Int, color: Color, includesBreak: Boolean = false) {
    val from = block.displayOffset(start.coerceIn(block.start, block.end))
    val to = block.displayOffset(end.coerceIn(block.start, block.end))
    if (from < to) drawPath(block.layout.getPathForRange(from, to), color)
    if (includesBreak && block.isLastPart) {
        val caret = block.layout.getCursorRect(block.display.text.length)
        drawRect(color, Offset(caret.left, caret.top), Size(6.dp.toPx(), caret.height))
    }
}

/** Dots for spaces and arrows for tabs. They are drawn on top, so lines still wrap at spaces. */
private fun DrawScope.drawWhitespace(block: Block, color: Color) {
    for (mark in block.display.marks) {
        val first = block.layout.getBoundingBox(mark.first)
        val middle = first.center.y
        if (!block.display.isTab(mark)) {
            drawCircle(color, 1.dp.toPx(), first.center)
            continue
        }
        val left = first.left + 2.dp.toPx()
        val right = block.layout.getBoundingBox(mark.last).right - 2.dp.toPx()
        val tip = 3.dp.toPx()
        drawLine(color, Offset(left, middle), Offset(right, middle), 1.dp.toPx())
        drawLine(color, Offset(right - tip, middle - tip), Offset(right, middle), 1.dp.toPx())
        drawLine(color, Offset(right - tip, middle + tip), Offset(right, middle), 1.dp.toPx())
    }
}

private fun DrawScope.drawUnderline(block: Block, range: TextRange, color: Color) {
    if (range.max <= block.start || range.min >= block.end) return
    val from = block.displayOffset(range.min.coerceIn(block.start, block.end))
    val to = block.displayOffset(range.max.coerceIn(block.start, block.end))
    for (row in block.layout.getLineForOffset(from)..block.layout.getLineForOffset(to)) {
        val left = if (row == block.layout.getLineForOffset(from)) block.layout.getCursorRect(from).left else 0f
        val right = if (row == block.layout.getLineForOffset(to)) block.layout.getCursorRect(to).left else block.layout.getLineRight(row)
        val y = block.layout.getLineBottom(row) - 1.dp.toPx()
        drawLine(color, Offset(left, y), Offset(right, y), 1.dp.toPx())
    }
}

private fun DrawScope.drawGutter(state: EditorState, frame: Frame, activeLine: Int, colors: EditorColors) {
    val bookmarks = state.document.bookmarks.toSet()
    val right = frame.gutterWidth - 14.dp.toPx()
    for (block in frame.blocks) {
        if (block.part != 0) continue
        val number: TextLayoutResult = state.lineNumber(block.line, block.line == activeLine) ?: continue
        if (block.line in bookmarks) {
            val inset = 4.dp.toPx()
            drawRoundRect(
                colors.bookmark,
                Offset(right - number.size.width - inset, block.top + 1.dp.toPx()),
                Size(number.size.width + inset * 2, number.size.height - 2.dp.toPx()),
                CornerRadius(4.dp.toPx()),
            )
        }
        drawText(number, topLeft = Offset(right - number.size.width, block.top))
    }
}

/** Round grips below each end of a touch selection. */
@Composable
private fun SelectionHandles(state: EditorState, color: Color) {
    val caret = state.document.primary
    state.revision
    if (caret.isCollapsed) {
        Handle(state, color, { state.document.primary.head }) { state.placeCaret(it) }
    } else {
        Handle(state, color, { state.document.primary.start }) { offset ->
            val end = state.document.primary.end
            if (offset < end) state.document.select(end, offset)
        }
        Handle(state, color, { state.document.primary.end }) { offset ->
            val start = state.document.primary.start
            if (offset > start) state.document.select(start, offset)
        }
    }
}

@Composable
private fun Handle(state: EditorState, color: Color, offset: () -> Int, onMove: (Int) -> Unit) {
    var dragged by remember { mutableStateOf<Offset?>(null) }
    val move by rememberUpdatedState(onMove)
    val target by rememberUpdatedState(offset)
    Canvas(
        Modifier
            .offset {
                val rect = state.caretRect(target())
                val half = HANDLE_TOUCH.roundToPx() / 2
                if (rect == null) IntOffset(-half * 4, 0) else IntOffset(rect.left.roundToInt() - half, rect.bottom.roundToInt() - 4)
            }
            .size(HANDLE_TOUCH)
            .pointerInput(state) {
                detectDragGestures(
                    onDragStart = {
                        // Aim at the middle of the row above the finger, so the text stays visible.
                        dragged = state.caretRect(target())?.center
                    },
                    onDragEnd = { dragged = null },
                    onDragCancel = { dragged = null },
                ) { change, amount ->
                    change.consume()
                    val position = (dragged ?: return@detectDragGestures) + amount
                    dragged = position
                    if (position.y < 0) state.scrollBy(position.y / 2)
                    if (position.y > state.viewport.height) state.scrollBy((position.y - state.viewport.height) / 2)
                    move(state.offsetAt(position))
                }
            },
    ) {
        drawCircle(color, radius = 8.dp.toPx(), center = Offset(size.width / 2, 12.dp.toPx()))
        drawRect(color, Offset(size.width / 2 - 1.dp.toPx(), 0f), Size(2.dp.toPx(), 8.dp.toPx()))
    }
}

/** Places the toolbar above the selection, or below it when there is no room. */
@Composable
private fun SelectionToolbar(state: EditorState, content: @Composable () -> Unit) {
    var toolbarHeight by remember { mutableStateOf(0) }
    var toolbarWidth by remember { mutableStateOf(0) }
    val selectionIsVisible by remember(state) {
        derivedStateOf {
            state.revision
            state.document.primary.let { state.isOnScreen(it.start, it.end) }
        }
    }
    if (!selectionIsVisible) return
    Box(
        Modifier
            .offset {
                state.revision
                val gap = 12.dp.roundToPx()
                val start = state.caretRect(state.document.primary.start)
                val end = state.caretRect(state.document.primary.end)
                val above = (start?.top ?: 0f).roundToInt() - toolbarHeight - gap
                val below = (end?.bottom ?: (state.viewport.height / 2f)).roundToInt() + HANDLE_TOUCH.roundToPx()
                val x = ((start ?: end)?.left ?: 0f).roundToInt() - toolbarWidth / 3
                IntOffset(
                    x.coerceIn(gap, maxOf(gap, state.viewport.width - toolbarWidth - gap)),
                    (if (above >= 0) above else below).coerceIn(0, maxOf(0, state.viewport.height - toolbarHeight)),
                )
            }
            .onSizeChanged {
                toolbarHeight = it.height
                toolbarWidth = it.width
            },
    ) { content() }
}

@Composable
private fun BoxScope.ScrollBar(state: EditorState, color: Color) {
    Canvas(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .width(SCROLL_BAR_WIDTH)
            .pointerInput(state) {
                var grab = 0f
                detectDragGestures(
                    onDragStart = { start ->
                        val thumb = thumb(state, size.height.toFloat(), 40.dp.toPx())
                        grab = if (thumb != null && start.y in thumb.first..thumb.first + thumb.second) start.y - thumb.first else 0f
                    },
                ) { change, _ ->
                    change.consume()
                    val thumb = thumb(state, size.height.toFloat(), 40.dp.toPx()) ?: return@detectDragGestures
                    state.scrollToFraction((change.position.y - grab) / (size.height - thumb.second))
                }
            },
    ) {
        val (top, height) = thumb(state, size.height, 40.dp.toPx()) ?: return@Canvas
        val width = 5.dp.toPx()
        drawRoundRect(color, Offset(size.width - width - 3.dp.toPx(), top), Size(width, height), CornerRadius(width / 2))
    }
}

private fun thumb(state: EditorState, track: Float, minimum: Float): Pair<Float, Float>? {
    state.revision
    val (position, size) = state.scrollFraction() ?: return null
    val height = (track * size).coerceIn(minOf(minimum, track), track)
    return position * (track - height) to height
}

private const val CARET_BLINK_MILLIS = 530L
private val HANDLE_TOUCH = 36.dp
private val SCROLL_BAR_WIDTH = 16.dp
