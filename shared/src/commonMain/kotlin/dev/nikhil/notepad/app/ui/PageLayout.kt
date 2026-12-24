package dev.nikhil.notepad.app.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import dev.nikhil.notepad.reader.Block
import dev.nikhil.notepad.reader.Chapter
import dev.nikhil.notepad.text.TextMatch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Where things are on the page: turns positions in the text into places on screen and back. */
internal class PageLayout(val chapter: Chapter, val list: LazyListState) {
    val texts = mutableStateMapOf<Int, TextLayoutResult>()

    /** Distance of each text from the left edge of the page. */
    val lefts = mutableStateMapOf<Int, Float>()

    /** Start of the first line on screen. */
    fun topOffset(): Int {
        val block = list.firstVisibleItemIndex
        if (block > chapter.blocks.lastIndex) return chapter.plainText.length
        val text = texts[block] ?: return chapter.starts[block]
        val line = text.getLineForVerticalPosition(list.firstVisibleItemScrollOffset + 1f)
        return chapter.starts[block] + text.getLineStart(line)
    }

    suspend fun scrollTo(offset: Int) {
        val block = chapter.blockAt(offset)
        list.scrollToItem(block)
        lineTop(block, offset)?.let { list.scrollBy(it) }
    }

    /** Top of a line on screen, or null when it is not there. */
    fun position(offset: Int): Float? {
        val block = chapter.blockAt(offset)
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == block } ?: return null
        // A translation has lines of its own, so there the whole paragraph counts.
        val text = texts[block] ?: return item.offset.toFloat()
        val top = item.offset + text.getLineTop(line(text, block, offset))
        return top.takeIf { it >= -1f && it < list.layoutInfo.viewportEndOffset - BOTTOM_LINES * text.size.height / text.lineCount }
    }

    suspend fun follow(offset: Int) {
        val block = chapter.blockAt(offset)
        val room = list.layoutInfo.viewportEndOffset / 5f
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == block }
        val text = texts[block]
        if (item != null && text != null) {
            list.animateScrollBy(item.offset + text.getLineTop(line(text, block, offset)) - room)
        } else {
            list.scrollToItem(block)
            lineTop(block, offset)?.let { list.scrollBy(it - room) }
        }
    }

    /** The position in the text nearest to a point on the page. */
    fun offsetAt(point: Offset): Int? {
        val items = visibleTexts()
        val item = items.firstOrNull { point.y < top(it) + it.size } ?: items.lastOrNull() ?: return null
        val text = texts.getValue(item.index)
        val start = chapter.starts[item.index]
        val y = point.y - top(item)
        return when {
            y < 0 -> start
            y > text.size.height -> start + text.layoutInput.text.length
            else -> start + text.getOffsetForPosition(Offset(point.x - left(item.index), y))
        }
    }

    /** The word at a point, or null beside the text. */
    fun wordAt(point: Offset): TextMatch? {
        val item = visibleTexts().firstOrNull { point.y >= top(it) && point.y < top(it) + texts.getValue(it.index).size.height } ?: return null
        val text = texts.getValue(item.index)
        val length = text.layoutInput.text.length
        if (length == 0) return null
        val offset = text.getOffsetForPosition(Offset(point.x - left(item.index), point.y - top(item))).coerceAtMost(length - 1)
        val word = listOf(offset, offset - 1).filter { it >= 0 }.map(text::getWordBoundary)
            .firstOrNull { it.end <= length && text.layoutInput.text.substring(it.start, it.end).isNotBlank() } ?: return null
        val start = chapter.starts[item.index]
        return TextMatch(start + word.start, start + word.end)
    }

    /** The paragraph around a position. */
    fun paragraphAt(offset: Int): TextMatch {
        val block = chapter.blockAt(offset)
        return TextMatch(chapter.starts[block], chapter.starts[block] + chapter.blocks[block].text.length)
    }

    /** A line high and without width, at the start or the end of a range. Null when that line is not laid out. */
    fun edge(range: TextMatch, isStart: Boolean): Rect? {
        val offset = if (isStart) range.start else range.end
        val block = chapter.blockAt(if (isStart) offset else offset - 1)
        val item = visibleTexts().firstOrNull { it.index == block } ?: return null
        val text = texts.getValue(block)
        val inside = (offset - chapter.starts[block]).coerceIn(0, text.layoutInput.text.length)
        // The end of a wrapped line is also the start of the next one. A range that ends there belongs to the first.
        val line = text.getLineForOffset(if (isStart) inside else maxOf(0, inside - 1))
        val x = if (!isStart && inside >= text.getLineEnd(line, visibleEnd = true)) text.getLineRight(line) else text.getHorizontalPosition(inside, true)
        return Rect(left(block) + x, top(item) + text.getLineTop(line), left(block) + x, top(item) + text.getLineBottom(line))
    }

    /** True when some of the range is on screen. */
    fun isVisible(range: TextMatch): Boolean {
        val shown = list.layoutInfo.visibleItemsInfo
        return shown.isNotEmpty() && chapter.blockAt(range.end) >= shown.first().index && chapter.blockAt(range.start) <= shown.last().index
    }

    private fun visibleTexts() = list.layoutInfo.visibleItemsInfo.filter { it.index in texts && chapter.blocks.getOrNull(it.index)?.text?.isNotEmpty() == true }

    /** Items are placed from the end of the space above the first one, not from the top of the page. */
    private fun top(item: LazyListItemInfo) = (item.offset - list.layoutInfo.viewportStartOffset).toFloat()

    private fun left(block: Int) = lefts[block] ?: 0f

    private suspend fun lineTop(block: Int, offset: Int): Float? {
        if (chapter.blocks.getOrNull(block)?.text.isNullOrEmpty() || chapter.blocks[block] is Block.Image) return null
        val text = withTimeoutOrNull(LAYOUT_TIMEOUT_MILLIS) { snapshotFlow { texts[block] }.filterNotNull().first() } ?: return null
        return text.getLineTop(line(text, block, offset))
    }

    private fun line(text: TextLayoutResult, block: Int, offset: Int): Int {
        val length = text.layoutInput.text.length
        return text.getLineForOffset((offset - chapter.starts[block]).coerceIn(0, maxOf(0, length - 1)))
    }

    private companion object {
        const val BOTTOM_LINES = 1.5f
        const val LAYOUT_TIMEOUT_MILLIS = 500L
    }
}
