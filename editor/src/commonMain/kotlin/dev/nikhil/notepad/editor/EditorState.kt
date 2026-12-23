package dev.nikhil.notepad.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntSize
import dev.nikhil.notepad.text.Caret
import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.EditorCommands
import dev.nikhil.notepad.text.Language
import dev.nikhil.notepad.text.Languages
import dev.nikhil.notepad.text.MacroStep
import dev.nikhil.notepad.text.SyntaxHighlighter
import dev.nikhil.notepad.text.TextDocument
import dev.nikhil.notepad.text.TextMatch
import dev.nikhil.notepad.text.Words
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One drawn piece of a line. Long lines are cut into parts that are stacked like wrapped rows. */
internal class Block(
    val line: Int,
    val part: Int,
    val start: Int,
    val end: Int,
    val isLastPart: Boolean,
    val display: DisplayText,
    val layout: TextLayoutResult,
    val top: Float,
) {
    val height: Float get() = layout.size.height.toFloat()
    val bottom: Float get() = top + height

    fun displayOffset(offset: Int) = display.displayOffset(offset - start)
    fun caretRect(offset: Int): Rect = layout.getCursorRect(displayOffset(offset)).translate(0f, top)
}

internal class Frame(val blocks: List<Block>, val gutterWidth: Float) {
    fun blockAt(offset: Int): Block? = blocks.lastOrNull { offset >= it.start && offset <= it.end }
}

/**
 * Scroll position, layout and input for one view of a [document].
 *
 * The scroll position is a line plus a pixel offset, not a distance from the top. That way nothing
 * needs the height of text that was never measured, which is what keeps big files fast.
 *
 * Two states can share a document, for example in split view.
 */
@Stable
class EditorState(val document: TextDocument, val commands: EditorCommands, language: Language = Languages.PlainText) {

    /** Changes with every document update, so drawing and layout read it to stay current. */
    internal var revision by mutableIntStateOf(document.revision)
        private set

    /** Read this in a composable to follow the document. */
    val version: Int get() = revision

    private var topLineState by mutableIntStateOf(0)
    private var topPart by mutableIntStateOf(0)
    private var topOffset by mutableFloatStateOf(0f)
    internal var scrollX by mutableFloatStateOf(0f)
        private set
    internal var viewport by mutableStateOf(IntSize.Zero)
        private set
    private var highlightVersion by mutableIntStateOf(0)
    internal var highlightTarget by mutableStateOf<Int?>(null)
        private set

    var matches by mutableStateOf<List<TextMatch>>(emptyList())
    var currentMatch by mutableStateOf<TextMatch?>(null)

    /** The words being read aloud. An edit clears it, because its position may no longer fit. */
    var spoken by mutableStateOf<TextMatch?>(null)
        private set
    var isFocused by mutableStateOf(false)
        internal set

    /** True after a touch selection, when handles and the floating toolbar make sense. */
    internal var touchSelection by mutableStateOf(false)
    internal var composition by mutableStateOf<TextRange?>(null)

    internal val focusRequester = FocusRequester()

    private var highlighter: SyntaxHighlighter? = null
    private var languageInUse: Language = language
    private var setup: Setup? = null
    private var frameKey: FrameKey? = null
    private var frame = Frame(emptyList(), 0f)
    private val layouts = LayoutCache()
    private var widest = 0f
    private var goalX: Float? = null
    private var pendingTopLine = -1

    /** First line on screen, zero-based. Saved with the session. */
    val topLine: Int get() = topLineState

    init {
        highlighter = SyntaxHighlighter(language)
        document.onTextChange { change ->
            highlighter?.onTextChange(change)
            spoken = null
            if (change.firstLine < topLineState) {
                topLineState = (topLineState + change.addedLines - change.removedLines).coerceAtLeast(change.firstLine)
            }
        }
        document.onUpdate { revision = document.revision }
    }

    fun setLanguage(language: Language) {
        if (language === languageInUse) return
        languageInUse = language
        highlighter = SyntaxHighlighter(language)
        highlightVersion++
    }

    fun requestFocus() {
        runCatching { focusRequester.requestFocus() }
    }

    /** Scrolls so that [line] is at the top. Used to restore a session and by the scroll bar. */
    fun scrollToLine(line: Int) {
        topLineState = line.coerceIn(0, document.text.lineCount - 1)
        topPart = 0
        topOffset = 0f
        if (setup == null || viewport.height == 0) pendingTopLine = topLineState else settle()
    }

    // Layout

    internal data class Setup(val options: EditorOptions, val measurer: TextMeasurer, val padding: Float, val gutterGap: Float)

    private data class FrameKey(
        val setup: Setup, val revision: Int, val viewport: IntSize, val line: Int, val part: Int, val offset: Float, val highlight: Int,
    )

    internal fun configure(newSetup: Setup) {
        if (newSetup == setup) return
        val old = setup
        setup = newSetup
        widest = 0f
        if (newSetup.options.wordWrap) scrollX = 0f
        if (old == null || old.options.textStyle != newSetup.options.textStyle || old.options.wordWrap != newSetup.options.wordWrap) {
            topOffset = 0f
        }
        highlightVersion++
    }

    internal fun resize(size: IntSize) {
        if (size == viewport) return
        val caretWasVisible = viewport.height > 0 && isFocused && isCaretVisible()
        viewport = size
        if (pendingTopLine >= 0) scrollToLine(pendingTopLine).also { pendingTopLine = -1 }
        // The on-screen keyboard shrinks the view. Keep the caret above it.
        if (caretWasVisible) revealCaret() else settle()
    }

    internal fun frame(): Frame {
        val current = setup ?: return frame
        clampTop()
        val key = FrameKey(current, revision, viewport, topLineState, topPart, topOffset, highlightVersion)
        if (key == frameKey) return frame
        val gutter = gutterWidth(current)
        val blocks = ArrayList<Block>()
        var line = topLineState
        var part = topPart
        var y = -topOffset
        while (y < viewport.height) {
            val block = measure(line, part, y)
            blocks += block
            y = block.bottom
            if (!current.options.wordWrap) widest = max(widest, block.layout.size.width.toFloat())
            if (!block.isLastPart) {
                part++
            } else {
                line++
                part = 0
                if (line >= document.text.lineCount) break
            }
        }
        frame = Frame(blocks, gutter)
        frameKey = key
        return frame
    }

    private fun clampTop() {
        val last = document.text.lineCount - 1
        if (topLineState > last) {
            topLineState = last
            topPart = 0
            topOffset = 0f
        }
        val parts = partCount(topLineState)
        if (topPart >= parts) topPart = parts - 1
    }

    internal fun gutterWidth(current: Setup): Float {
        if (!current.options.lineNumbers) return current.padding
        val digits = max(2, document.text.lineCount.toString().length)
        return layouts.digitWidth(current) * digits + current.gutterGap * 2
    }

    internal fun lineNumber(line: Int, active: Boolean): TextLayoutResult? =
        setup?.let { layouts.lineNumber(line + 1, active, it) }

    private fun wrapWidth(current: Setup): Int =
        if (current.options.wordWrap) max(40, (viewport.width - gutterWidth(current) - current.padding).toInt()) else Int.MAX_VALUE

    private fun partCount(line: Int): Int {
        val text = document.text
        val length = text.lineEnd(line) - text.lineStart(line)
        return if (length <= PART_LENGTH) 1 else (length + PART_LENGTH - 1) / PART_LENGTH
    }

    private fun partStart(line: Int, part: Int): Int {
        val text = document.text
        val start = text.lineStart(line)
        val offset = start + part * PART_LENGTH
        val end = text.lineEnd(line)
        if (offset >= end) return end
        return if (part > 0 && text[offset].isLowSurrogate()) offset + 1 else offset
    }

    private fun measure(line: Int, part: Int, top: Float = 0f): Block {
        val current = checkNotNull(setup)
        val text = document.text
        val parts = partCount(line)
        val start = partStart(line, part)
        val end = if (part == parts - 1) text.lineEnd(line) else partStart(line, part + 1)
        val content = text.substring(start, end)
        val tokens = if (parts == 1) highlighter?.tokens(text, line, content) else emptyList()
        if (tokens == null) highlightTarget = max(highlightTarget ?: 0, line)
        val (display, layout) = layouts.get(content, tokens.orEmpty(), current, wrapWidth(current))
        return Block(line, part, start, end, part == parts - 1, display, layout, top)
    }

    /** Reads further ahead for the highlighter, a slice at a time. Returns false when done. */
    internal fun highlightMore(): Boolean {
        val target = highlightTarget ?: return false
        val current = highlighter ?: return false
        val done = current.advance(document.text, min(target, current.knownLines + SyntaxHighlighter.LINES_PER_STEP))
        if (current.knownLines > min(target, document.text.lineCount - 1) || (done && current.knownLines > target)) {
            highlightTarget = null
            highlightVersion++
            return false
        }
        return true
    }

    private fun blockOf(offset: Int): Block {
        val line = document.text.lineAt(offset)
        var part = ((offset - document.text.lineStart(line)) / PART_LENGTH).coerceAtMost(partCount(line) - 1)
        if (part > 0 && offset < partStart(line, part)) part--
        return measure(line, part)
    }

    // Scrolling

    /** Moves the view by [delta] pixels and returns how much of it was used. */
    internal fun scrollBy(delta: Float): Float {
        if (setup == null || viewport.height == 0 || delta == 0f) return 0f
        topOffset += delta
        val leftover = normalizeTop()
        val excess = if (delta > 0) pullBackFromEnd() else 0f
        return delta - leftover - excess
    }

    internal fun scrollHorizontallyBy(delta: Float): Float {
        val current = setup ?: return 0f
        if (current.options.wordWrap) return 0f
        val visible = viewport.width - gutterWidth(current) - current.padding
        val limit = max(0f, widest - visible + visible / 4)
        val before = scrollX
        scrollX = (scrollX + delta).coerceIn(0f, max(limit, 0f))
        return scrollX - before
    }

    private fun settle() {
        if (setup == null || viewport.height == 0) return
        clampTop()
        normalizeTop()
        pullBackFromEnd()
    }

    /** Turns any pixel offset into a block plus an offset inside it. Returns what lies outside. */
    private fun normalizeTop(): Float {
        clampTop()
        while (topOffset < 0f) {
            if (topPart > 0) {
                topPart--
            } else if (topLineState > 0) {
                topLineState--
                topPart = partCount(topLineState) - 1
            } else {
                return topOffset.also { topOffset = 0f }
            }
            topOffset += measure(topLineState, topPart).height
        }
        while (true) {
            val block = measure(topLineState, topPart)
            if (topOffset < block.height) return 0f
            if (!block.isLastPart) {
                topPart++
            } else if (topLineState < document.text.lineCount - 1) {
                topLineState++
                topPart = 0
            } else {
                return (topOffset - block.height).also { topOffset = block.height }
            }
            topOffset -= block.height
        }
    }

    /** Keeps the last line at the bottom edge instead of letting the text scroll away. */
    private fun pullBackFromEnd(): Float {
        var line = topLineState
        var part = topPart
        var below = -topOffset
        while (below < viewport.height) {
            val block = measure(line, part)
            below += block.height
            if (!block.isLastPart) part++ else { line++; part = 0 }
            if (line >= document.text.lineCount) break
        }
        val gap = viewport.height - below
        if (gap <= 0f) return 0f
        topOffset -= gap
        val unused = normalizeTop()
        return gap + unused
    }

    /** Thumb position and size for the scroll bar, both from 0 to 1. Null when all text fits. */
    internal fun scrollFraction(): Pair<Float, Float>? {
        val visible = frame()
        val lines = document.text.lineCount
        val first = visible.blocks.firstOrNull() ?: return null
        val last = visible.blocks.last()
        if (first.line == 0 && first.part == 0 && first.top >= 0f && last.line == lines - 1 && last.isLastPart && last.bottom <= viewport.height + 1) return null
        val shown = max(1, last.line - first.line)
        val size = (shown.toFloat() / lines).coerceIn(0f, 1f)
        val scrollable = max(1, lines - shown)
        return ((first.line - first.top / max(1f, first.height)) / scrollable).coerceIn(0f, 1f) to size
    }

    internal fun scrollToFraction(fraction: Float) {
        val visible = frame().blocks
        val shown = if (visible.isEmpty()) 1 else max(1, visible.last().line - visible.first().line)
        scrollToLine((fraction.coerceIn(0f, 1f) * max(1, document.text.lineCount - shown)).roundToInt())
    }

    private fun isCaretVisible(): Boolean {
        val rect = caretRect(document.primary.head) ?: return false
        return rect.top >= 0 && rect.bottom <= viewport.height
    }

    /** Brings the caret into view. Jumps that land far away put it in the upper third. */
    fun revealCaret() = reveal(document.primary.head)

    /** Brings [offset] into view, in the same way. */
    fun reveal(offset: Int) {
        val current = setup ?: return
        if (viewport.height == 0) return
        clampTop()
        val block = blockOf(offset)
        val caret = block.caretRect(offset)
        val visible = frame().blocks.firstOrNull { it.line == block.line && it.part == block.part }
        when {
            visible != null && visible.top + caret.top >= 0 && visible.top + caret.bottom <= viewport.height -> Unit
            visible != null && visible.top + caret.top < 0 -> placeTop(block, caret.top)
            visible != null -> placeTop(block, caret.bottom - viewport.height)
            block.line == topLineState - 1 -> placeTop(block, caret.top)
            block.line == (frame().blocks.lastOrNull()?.line ?: -2) + 1 -> placeTop(block, caret.bottom - viewport.height)
            else -> placeTop(block, caret.top - viewport.height / 3f)
        }
        if (!current.options.wordWrap) {
            val room = viewport.width - gutterWidth(current) - current.padding
            val margin = min(room / 8, caret.height * 2)
            widest = max(widest, block.layout.size.width.toFloat())
            if (caret.left - margin < scrollX) scrollX = max(0f, caret.left - margin)
            if (caret.left + margin > scrollX + room) scrollX = caret.left + margin - room
        }
    }

    private fun placeTop(block: Block, offset: Float) {
        topLineState = block.line
        topPart = block.part
        topOffset = offset
        settle()
    }

    // Positions

    internal fun textLeft(): Float = frame().gutterWidth - scrollX

    /** Where the caret for [offset] is drawn, or null when it is off screen. */
    internal fun caretRect(offset: Int): Rect? {
        val visible = frame()
        val block = visible.blockAt(offset) ?: return null
        return block.caretRect(offset).translate(visible.gutterWidth - scrollX, 0f)
    }

    internal fun isOnScreen(start: Int, end: Int): Boolean {
        val blocks = frame().blocks
        return blocks.isNotEmpty() && start <= blocks.last().end && end >= blocks.first().start
    }

    internal fun offsetAt(position: Offset): Int {
        val visible = frame()
        if (visible.blocks.isEmpty()) return 0
        val block = visible.blocks.firstOrNull { position.y < it.bottom } ?: visible.blocks.last()
        val local = Offset(position.x - visible.gutterWidth + scrollX, (position.y - block.top).coerceIn(0f, block.height - 1f))
        return block.start + block.display.sourceOffset(block.layout.getOffsetForPosition(local))
    }

    /** Line and visual column at [position], also right of the line's end. For column selection. */
    internal fun columnAt(position: Offset): Pair<Int, Int> {
        val current = setup ?: return 0 to 0
        val visible = frame()
        val block = visible.blocks.firstOrNull { position.y < it.bottom } ?: visible.blocks.lastOrNull() ?: return 0 to 0
        val x = position.x - visible.gutterWidth + scrollX
        val lineRight = block.layout.getLineRight(0)
        val offset = offsetAt(position)
        val column = commands.columnOf(offset)
        val extra = if (offset == block.end && block.layout.lineCount == 1) ((x - lineRight) / layouts.digitWidth(current)).roundToInt() else 0
        return block.line to column + max(0, extra)
    }

    // Caret moves that depend on wrapped rows

    fun run(action: EditorAction) {
        when (action) {
            EditorAction.MoveUp -> moveRows(-1, extend = false)
            EditorAction.MoveDown -> moveRows(1, extend = false)
            EditorAction.SelectUp -> moveRows(-1, extend = true)
            EditorAction.SelectDown -> moveRows(1, extend = true)
            else -> {
                goalX = null
                commands.run(action)
            }
        }
        touchSelection = false
        revealCaret()
    }

    internal fun movePage(direction: Int, extend: Boolean) {
        val rowHeight = frame().blocks.firstOrNull()?.let { it.layout.getLineBottom(0) - it.layout.getLineTop(0) } ?: return
        moveRows(direction * max(1, (viewport.height / rowHeight).toInt() - 1), extend)
        touchSelection = false
        revealCaret()
    }

    private fun moveRows(rows: Int, extend: Boolean) {
        val single = document.carets.singleOrNull()
        if (setup == null || single == null || setup?.options?.wordWrap == false && kotlin.math.abs(rows) == 1) {
            goalX = null
            commands.run(
                when {
                    extend && rows < 0 -> EditorAction.SelectUp
                    extend -> EditorAction.SelectDown
                    rows < 0 -> EditorAction.MoveUp
                    else -> EditorAction.MoveDown
                },
            )
            return
        }
        // Like other editors, the first arrow key ends a selection at its edge.
        val from = if (extend || single.isCollapsed) single.head else if (rows < 0) single.start else single.end
        var block = blockOf(from)
        var row = block.layout.getLineForOffset(block.displayOffset(from))
        val x = goalX ?: block.caretRect(from).left
        var remaining = rows
        var target = from
        while (remaining != 0) {
            val step = if (remaining > 0) 1 else -1
            row += step
            if (row !in 0 until block.layout.lineCount) {
                val next = neighbour(block, step)
                if (next == null) {
                    target = if (step < 0) 0 else document.text.length
                    break
                }
                block = next
                row = if (step > 0) 0 else block.layout.lineCount - 1
            }
            remaining -= step
            if (remaining == 0) {
                val y = (block.layout.getLineTop(row) + block.layout.getLineBottom(row)) / 2
                target = block.start + block.display.sourceOffset(block.layout.getOffsetForPosition(Offset(x, y)))
            }
        }
        val action = when {
            extend && rows < 0 -> EditorAction.SelectUp
            extend -> EditorAction.SelectDown
            rows < 0 -> EditorAction.MoveUp
            else -> EditorAction.MoveDown
        }
        commands.onStep?.invoke(MacroStep.Run(action))
        document.setCarets(listOf(if (extend) Caret(single.anchor, target) else Caret(target)))
        goalX = x
    }

    private fun neighbour(block: Block, step: Int): Block? = when {
        step > 0 && !block.isLastPart -> measure(block.line, block.part + 1)
        step > 0 && block.line < document.text.lineCount - 1 -> measure(block.line + 1, 0)
        step < 0 && block.part > 0 -> measure(block.line, block.part - 1)
        step < 0 && block.line > 0 -> measure(block.line - 1, partCount(block.line - 1) - 1)
        else -> null
    }

    // Edits that come from the keyboard, the clipboard or a menu

    fun type(text: String) {
        goalX = null
        commands.type(text)
        touchSelection = false
        revealCaret()
    }

    fun paste(text: String) {
        goalX = null
        commands.paste(text)
        touchSelection = false
        revealCaret()
    }

    fun goTo(line: Int, column: Int = 1) {
        goalX = null
        commands.goTo(line, column)
        revealCaret()
    }

    /** Marks the words being read aloud, and keeps them in view unless the user scrolled away. */
    fun follow(words: TextMatch?) {
        val previous = spoken
        spoken = words
        if (words != null && (previous == null || isOnScreen(previous.start, previous.end))) reveal(words.start)
    }

    /** Selects a match and scrolls to it. */
    fun show(match: TextMatch) {
        goalX = null
        currentMatch = match
        document.select(match.start, match.end)
        touchSelection = false
        revealCaret()
    }

    internal fun placeCaret(offset: Int, extend: Boolean = false) {
        goalX = null
        if (extend) document.select(document.primary.anchor, offset) else document.setCaret(offset)
    }

    internal fun selectWordAt(offset: Int) {
        goalX = null
        val word = Words.around(document.text, offset)
        document.select(word.first, word.last + 1)
    }

    internal companion object {
        /** Lines longer than this are laid out in parts, because one huge layout would freeze the app. */
        const val PART_LENGTH = 4_000
    }
}
