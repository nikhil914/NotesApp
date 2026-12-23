package dev.nikhil.notepad.text

/** One caret or selection. [anchor] stays put while [head] moves. */
data class Caret(val anchor: Int, val head: Int = anchor) {
    val start: Int get() = minOf(anchor, head)
    val end: Int get() = maxOf(anchor, head)
    val isCollapsed: Boolean get() = anchor == head
}

/** Replaces `[start, end)` with [text]. */
data class TextEdit(val start: Int, val end: Int, val text: String)

/** The smallest range that covers everything one change touched. */
data class TextChange(
    val start: Int,
    val oldEnd: Int,
    val newEnd: Int,
    val firstLine: Int,
    val removedLines: Int,
    val addedLines: Int,
)

/** Neighbouring edits of the same groupable kind are undone together. */
enum class EditKind(internal val groups: Boolean) {
    Typing(true),
    Deleting(true),
    Other(false),
}

/**
 * An open text with its carets, bookmarks and undo history.
 *
 * All changes go through [apply], so listeners, bookmarks and undo can not get out of step.
 * Not thread-safe: use it from one thread, and hand [text] to background work.
 */
class TextDocument(initial: Rope = Rope.EMPTY) {

    var text: Rope = initial
        private set

    /** Never empty, sorted by position and never overlapping. */
    var carets: List<Caret> = listOf(Caret(0))
        private set

    /** Index in [carets] of the caret that the view follows. */
    var primaryIndex: Int = 0
        private set

    val primary: Caret get() = carets[primaryIndex]

    /** Zero-based bookmarked lines, sorted. */
    var bookmarks: List<Int> = emptyList()
        private set

    /** Goes up on every change of text, carets or bookmarks. */
    var revision: Int = 0
        private set

    private var savedText: Rope = initial
    private val undoStack = ArrayDeque<UndoStep>()
    private val redoStack = ArrayDeque<UndoStep>()
    private var groupOpen = false
    private val changeListeners = mutableListOf<(TextChange) -> Unit>()
    private val updateListeners = mutableListOf<() -> Unit>()

    val isModified: Boolean get() = text !== savedText
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Called after each text change. */
    fun onTextChange(listener: (TextChange) -> Unit) {
        changeListeners += listener
    }

    /** Called after any change, including caret moves. */
    fun onUpdate(listener: () -> Unit) {
        updateListeners += listener
    }

    fun markSaved(snapshot: Rope = text) {
        savedText = snapshot
        updated()
    }

    /** Marks restored text that never reached its file. */
    fun markUnsaved() {
        savedText = Rope.of("\u0000")
        updated()
    }

    fun setCarets(newCarets: List<Caret>, primary: Int = newCarets.lastIndex) {
        require(newCarets.isNotEmpty())
        groupOpen = false
        updateCarets(newCarets, primary)
        updated()
    }

    fun setCaret(offset: Int) = setCarets(listOf(Caret(offset)))

    fun select(start: Int, end: Int) = setCarets(listOf(Caret(start, end)))

    /**
     * Applies [edits], which must be sorted and must not overlap. Offsets refer to the text before
     * the change. [caretsAfter] refers to the text after it; by default each edit leaves a caret
     * behind its inserted text.
     */
    fun apply(
        edits: List<TextEdit>,
        kind: EditKind = EditKind.Other,
        caretsAfter: List<Caret>? = null,
        primaryAfter: Int = primaryIndex,
    ) {
        if (edits.isEmpty()) return
        val before = text
        val next = rewrite(before, edits)
        val growth = edits.sumOf { it.text.length - (it.end - it.start) }
        val change = describe(before, next, edits.first().start, edits.last().end, edits.last().end + growth)

        val step = UndoStep(before, next, carets, primaryIndex, bookmarks, change, kind)
        shiftBookmarks(before, edits)
        text = next
        updateCarets(caretsAfter ?: caretsBehind(edits), primaryAfter)
        step.caretsAfter = carets
        step.primaryAfter = primaryIndex
        step.bookmarksAfter = bookmarks
        remember(step)
        changed(change)
    }

    fun replace(start: Int, end: Int, replacement: String, kind: EditKind = EditKind.Other) =
        apply(listOf(TextEdit(start, end, replacement)), kind, primaryAfter = 0)

    /** Replaces everything, for reloads. The old text can be brought back with [undo]. */
    fun replaceAll(newText: Rope) {
        val before = text
        val change = describe(before, newText, 0, before.length, newText.length)
        val step = UndoStep(before, newText, carets, primaryIndex, bookmarks, change, EditKind.Other)
        text = newText
        updateCarets(carets, primaryIndex)
        bookmarks = bookmarks.filter { it < newText.lineCount }
        step.caretsAfter = carets
        step.primaryAfter = primaryIndex
        step.bookmarksAfter = bookmarks
        remember(step)
        changed(change)
    }

    /** Ends the current undo group, so the next typed text is undone on its own. */
    fun closeUndoGroup() {
        groupOpen = false
    }

    fun undo(): Boolean {
        val step = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(step)
        groupOpen = false
        text = step.before
        bookmarks = step.bookmarksBefore
        updateCarets(step.caretsBefore, step.primaryBefore)
        changed(step.change.inverted())
        return true
    }

    fun redo(): Boolean {
        val step = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(step)
        groupOpen = false
        text = step.after
        bookmarks = step.bookmarksAfter
        updateCarets(step.caretsAfter, step.primaryAfter)
        changed(step.change)
        return true
    }

    fun toggleBookmark(line: Int = text.lineAt(primary.head)) {
        bookmarks = if (line in bookmarks) bookmarks - line else (bookmarks + line).sorted()
        updated()
    }

    fun restoreBookmarks(lines: List<Int>) {
        bookmarks = lines.filter { it in 0 until text.lineCount }.distinct().sorted()
        updated()
    }

    fun clearBookmarks() = restoreBookmarks(emptyList())

    private fun remember(step: UndoStep) {
        redoStack.clear()
        val last = undoStack.lastOrNull()
        val joins = last != null && groupOpen && step.kind.groups && last.kind == step.kind &&
            last.after === step.before && last.caretsAfter == step.caretsBefore && last.after !== savedText
        if (joins && last != null) {
            undoStack.removeLast()
            undoStack.addLast(last.joinedWith(step))
        } else {
            undoStack.addLast(step)
            if (undoStack.size > MAX_UNDO_STEPS) undoStack.removeFirst()
        }
        groupOpen = step.kind.groups
    }

    private fun caretsBehind(edits: List<TextEdit>): List<Caret> {
        var shift = 0
        return edits.map { edit ->
            val offset = edit.start + shift + edit.text.length
            shift += edit.text.length - (edit.end - edit.start)
            Caret(offset)
        }
    }

    private fun updateCarets(newCarets: List<Caret>, primary: Int) {
        val limit = text.length
        val clamped = newCarets.map { Caret(it.anchor.coerceIn(0, limit), it.head.coerceIn(0, limit)) }
        val followed = clamped[primary.coerceIn(clamped.indices)]
        val merged = ArrayList<Caret>(clamped.size)
        var primaryPosition = 0
        for (caret in clamped.sortedWith(compareBy({ it.start }, { it.end }))) {
            val last = merged.lastOrNull()
            val touches = last != null &&
                (caret.start < last.end || (caret.start == last.end && (caret.isCollapsed || last.isCollapsed)))
            if (last != null && touches) {
                val end = maxOf(last.end, caret.end)
                val forward = if (last.isCollapsed) caret.head >= caret.anchor else last.head >= last.anchor
                merged[merged.lastIndex] = if (forward) Caret(last.start, end) else Caret(end, last.start)
            } else {
                merged += caret
            }
            if (caret == followed) primaryPosition = merged.lastIndex
        }
        carets = merged
        primaryIndex = primaryPosition
    }

    private fun shiftBookmarks(before: Rope, edits: List<TextEdit>) {
        if (bookmarks.isEmpty()) return
        var lines = bookmarks
        for (edit in edits.asReversed()) {
            val first = before.lineAt(edit.start)
            val removed = before.lineAt(edit.end) - first
            val added = edit.text.count { it == '\n' }
            if (removed == 0 && added == 0) continue
            val pushesLineDown = edit.start == before.lineStart(first) && edit.start == edit.end
            lines = lines.map { line ->
                when {
                    line < first || (line == first && !pushesLineDown) -> line
                    line <= first + removed && removed > 0 -> first
                    else -> line + added - removed
                }
            }.distinct()
        }
        bookmarks = lines
    }

    private fun changed(change: TextChange) {
        changeListeners.forEach { it(change) }
        updated()
    }

    private fun updated() {
        revision++
        updateListeners.forEach { it() }
    }

    private class UndoStep(
        val before: Rope,
        val after: Rope,
        val caretsBefore: List<Caret>,
        val primaryBefore: Int,
        val bookmarksBefore: List<Int>,
        val change: TextChange,
        val kind: EditKind,
    ) {
        var caretsAfter: List<Caret> = emptyList()
        var primaryAfter: Int = 0
        var bookmarksAfter: List<Int> = emptyList()

        fun joinedWith(next: UndoStep): UndoStep {
            val start = minOf(change.start, next.change.start)
            val oldEnd = maxOf(change.oldEnd, next.change.oldEnd - (change.newEnd - change.oldEnd))
            val newEnd = oldEnd + next.after.length - before.length
            return UndoStep(
                before, next.after, caretsBefore, primaryBefore, bookmarksBefore,
                describe(before, next.after, start, oldEnd, newEnd), kind,
            ).also {
                it.caretsAfter = next.caretsAfter
                it.primaryAfter = next.primaryAfter
                it.bookmarksAfter = next.bookmarksAfter
            }
        }
    }

    private companion object {
        const val MAX_UNDO_STEPS = 2000

        const val REBUILD_THRESHOLD = 500

        fun rewrite(before: Rope, edits: List<TextEdit>): Rope {
            var previousEnd = 0
            for (edit in edits) {
                require(edit.start in previousEnd..edit.end) { "Edits must be sorted and separate" }
                previousEnd = edit.end
            }
            if (edits.size < REBUILD_THRESHOLD) {
                return edits.asReversed().fold(before) { text, edit -> text.replace(edit.start, edit.end, edit.text) }
            }
            // Many edits, such as Replace all: one pass over the text beats thousands of tree updates.
            val builder = Rope.Builder()
            var copied = 0
            for (edit in edits) {
                builder.append(before.substring(copied, edit.start)).append(edit.text)
                copied = edit.end
            }
            return builder.append(before.substring(copied, before.length)).build()
        }

        fun describe(before: Rope, after: Rope, start: Int, oldEnd: Int, newEnd: Int): TextChange {
            val firstLine = before.lineAt(start)
            return TextChange(
                start, oldEnd, newEnd, firstLine,
                removedLines = before.lineAt(oldEnd) - firstLine,
                addedLines = after.lineAt(newEnd) - firstLine,
            )
        }

        fun TextChange.inverted() = TextChange(start, newEnd, oldEnd, firstLine, addedLines, removedLines)
    }
}
