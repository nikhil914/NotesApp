package dev.nikhil.notepad.text

/** Every edit or caret move that needs no argument. Menus, shortcuts and macros all use these. */
enum class EditorAction {
    MoveLeft, MoveRight, MoveUp, MoveDown,
    MoveWordLeft, MoveWordRight,
    MoveLineStart, MoveLineEnd,
    MoveDocumentStart, MoveDocumentEnd,
    SelectLeft, SelectRight, SelectUp, SelectDown,
    SelectWordLeft, SelectWordRight,
    SelectLineStart, SelectLineEnd,
    SelectDocumentStart, SelectDocumentEnd,
    SelectAll, SelectWord, SelectLine,

    NewLine, Tab, Outdent,
    DeleteLeft, DeleteRight, DeleteWordLeft, DeleteWordRight,

    DuplicateLine, DeleteLine, MoveLineUp, MoveLineDown, JoinLines, ToggleComment,
    UpperCase, LowerCase, TitleCase,
    SortAscending, SortDescending, RemoveDuplicateLines, RemoveBlankLines, TrimTrailingSpaces,

    AddCaretAbove, AddCaretBelow, ColumnSelectLeft, ColumnSelectRight,
    SelectNextOccurrence, SelectAllOccurrences, SplitSelectionIntoLines, SingleCaret,

    ToggleBookmark, NextBookmark, PreviousBookmark, ClearBookmarks,
    Undo, Redo,
}

/** What the actions need to know about the current settings and language. */
data class EditingRules(
    val tabSize: Int = 4,
    val useSpaces: Boolean = true,
    val autoIndent: Boolean = true,
    val lineComment: String? = null,
) {
    val indentUnit: String get() = if (useSpaces) " ".repeat(tabSize) else "\t"
}

/** Runs [EditorAction]s and text input against a [TextDocument]. */
class EditorCommands(val document: TextDocument, var rules: EditingRules = EditingRules()) {

    /** Column that vertical moves aim for, so crossing a short line does not lose the position. */
    private var goalColumns: List<Int>? = null

    /** Told about each step the user takes. The macro recorder listens here. */
    var onStep: ((MacroStep) -> Unit)? = null

    private val text: Rope get() = document.text

    /** Inserts typed text at every caret. */
    fun type(input: String) {
        onStep?.invoke(MacroStep.Insert(input))
        insert(input)
    }

    private fun insert(input: String) {
        goalColumns = null
        val kind = if ('\n' in input || input.length > 32) EditKind.Other else EditKind.Typing
        document.apply(document.carets.map { TextEdit(it.start, it.end, input) }, kind)
        if (input.isNotEmpty() && input.last().isWhitespace()) document.closeUndoGroup()
    }

    /**
     * Pastes [input]. With several carets and the same number of lines, each caret gets one line,
     * which makes copying and pasting a column work.
     */
    fun paste(input: String) {
        goalColumns = null
        val clean = LineEnding.normalize(input)
        onStep?.invoke(MacroStep.Insert(clean))
        val lines = clean.removeSuffix("\n").split('\n')
        val carets = document.carets
        val edits = if (carets.size > 1 && lines.size == carets.size) {
            carets.mapIndexed { index, caret -> TextEdit(caret.start, caret.end, lines[index]) }
        } else {
            carets.map { TextEdit(it.start, it.end, clean) }
        }
        document.apply(edits)
    }

    /**
     * Applies what an on-screen keyboard did around the caret: removes [before] characters in front
     * of each selection and [after] behind it, then inserts [input].
     */
    fun replaceAround(before: Int, after: Int, input: String) {
        goalColumns = null
        onStep?.let { step ->
            repeat(before) { step(MacroStep.Run(EditorAction.DeleteLeft)) }
            repeat(after) { step(MacroStep.Run(EditorAction.DeleteRight)) }
            if (input.isNotEmpty()) step(MacroStep.Insert(input))
        }
        var floor = 0
        val edits = document.carets.map { caret ->
            val start = (caret.start - before).coerceAtLeast(floor)
            val end = (caret.end + after).coerceAtMost(text.length)
            floor = end
            TextEdit(start, end, input)
        }
        document.apply(edits, if (input.isEmpty()) EditKind.Deleting else EditKind.Typing)
    }

    /** The selected text, one line per caret. With nothing selected, the whole current line. */
    fun copyText(): String {
        val selections = document.carets.filterNot { it.isCollapsed }
        if (selections.isNotEmpty()) return selections.joinToString("\n") { text.substring(it.start, it.end) }
        return caretLines().joinToString("") { text.lineText(it) + "\n" }
    }

    fun cutText(): String {
        val copied = copyText()
        run(if (document.carets.all { it.isCollapsed }) EditorAction.DeleteLine else EditorAction.DeleteLeft)
        return copied
    }

    fun run(action: EditorAction) {
        onStep?.invoke(MacroStep.Run(action))
        execute(action)
    }

    private fun execute(action: EditorAction) {
        if (action !in VERTICAL_ACTIONS) goalColumns = null
        when (action) {
            EditorAction.MoveLeft -> moveHorizontally(false) { Graphemes.previous(text, it) }
            EditorAction.MoveRight -> moveHorizontally(true) { Graphemes.next(text, it) }
            EditorAction.MoveUp -> moveVertically(-1, extend = false)
            EditorAction.MoveDown -> moveVertically(1, extend = false)
            EditorAction.MoveWordLeft -> move(false, Words::previousStart)
            EditorAction.MoveWordRight -> move(false, Words::nextStart)
            EditorAction.MoveLineStart -> move(false, ::smartLineStart)
            EditorAction.MoveLineEnd -> move(false, ::lineEnd)
            EditorAction.MoveDocumentStart -> document.setCaret(0)
            EditorAction.MoveDocumentEnd -> document.setCaret(text.length)
            EditorAction.SelectLeft -> move(true) { rope, at -> Graphemes.previous(rope, at) }
            EditorAction.SelectRight -> move(true) { rope, at -> Graphemes.next(rope, at) }
            EditorAction.SelectUp -> moveVertically(-1, extend = true)
            EditorAction.SelectDown -> moveVertically(1, extend = true)
            EditorAction.SelectWordLeft -> move(true, Words::previousStart)
            EditorAction.SelectWordRight -> move(true, Words::nextStart)
            EditorAction.SelectLineStart -> move(true, ::smartLineStart)
            EditorAction.SelectLineEnd -> move(true, ::lineEnd)
            EditorAction.SelectDocumentStart -> document.select(document.primary.anchor, 0)
            EditorAction.SelectDocumentEnd -> document.select(document.primary.anchor, text.length)
            EditorAction.SelectAll -> document.select(0, text.length)
            EditorAction.SelectWord -> document.setCarets(
                document.carets.map { val word = Words.around(text, it.head); Caret(word.first, word.last + 1) },
                document.primaryIndex,
            )
            EditorAction.SelectLine -> selectLines()
            EditorAction.NewLine -> newLine()
            EditorAction.Tab -> tab()
            EditorAction.Outdent -> outdent()
            EditorAction.DeleteLeft -> delete { rope, at -> Graphemes.previous(rope, at) }
            EditorAction.DeleteRight -> delete { rope, at -> Graphemes.next(rope, at) }
            EditorAction.DeleteWordLeft -> delete(Words::previousStart)
            EditorAction.DeleteWordRight -> delete(Words::nextStart)
            EditorAction.DuplicateLine -> duplicate()
            EditorAction.DeleteLine -> deleteLines()
            EditorAction.MoveLineUp -> moveLines(-1)
            EditorAction.MoveLineDown -> moveLines(1)
            EditorAction.JoinLines -> joinLines()
            EditorAction.ToggleComment -> toggleComment()
            EditorAction.UpperCase -> changeSelections { it.uppercase() }
            EditorAction.LowerCase -> changeSelections { it.lowercase() }
            EditorAction.TitleCase -> changeSelections(::titleCase)
            EditorAction.SortAscending -> changeLines { it.sortedWith(NATURAL_ORDER) }
            EditorAction.SortDescending -> changeLines { it.sortedWith(NATURAL_ORDER.reversed()) }
            EditorAction.RemoveDuplicateLines -> changeLines { it.distinct() }
            EditorAction.RemoveBlankLines -> changeLines { lines -> lines.filter { it.isNotBlank() } }
            EditorAction.TrimTrailingSpaces -> changeLines { lines -> lines.map { it.trimEnd() } }
            EditorAction.AddCaretAbove -> addCaret(-1)
            EditorAction.AddCaretBelow -> addCaret(1)
            EditorAction.ColumnSelectLeft -> move(true) { rope, at -> maxOf(at - 1, rope.lineStart(rope.lineAt(at))) }
            EditorAction.ColumnSelectRight -> move(true) { rope, at -> minOf(at + 1, rope.lineEnd(rope.lineAt(at))) }
            EditorAction.SelectNextOccurrence -> selectNextOccurrence()
            EditorAction.SelectAllOccurrences -> selectAllOccurrences()
            EditorAction.SplitSelectionIntoLines -> splitSelection()
            EditorAction.SingleCaret -> document.setCaret(document.primary.head)
            EditorAction.ToggleBookmark -> document.toggleBookmark()
            EditorAction.NextBookmark -> jumpToBookmark(forward = true)
            EditorAction.PreviousBookmark -> jumpToBookmark(forward = false)
            EditorAction.ClearBookmarks -> document.clearBookmarks()
            EditorAction.Undo -> document.undo()
            EditorAction.Redo -> document.redo()
        }
    }

    /** Moves the caret to a one-based [line] and [column], clamped to the text. */
    fun goTo(line: Int, column: Int = 1) {
        val target = (line - 1).coerceIn(0, text.lineCount - 1)
        document.setCaret((text.lineStart(target) + (column - 1).coerceAtLeast(0)).coerceAtMost(text.lineEnd(target)))
    }

    /** Selects the rectangle between two line and column positions, with one caret per line. */
    fun selectColumn(anchorLine: Int, anchorColumn: Int, headLine: Int, headColumn: Int) {
        goalColumns = null
        val last = text.lineCount - 1
        val from = anchorLine.coerceIn(0, last)
        val to = headLine.coerceIn(0, last)
        val lines = if (from <= to) from..to else to..from
        val carets = lines.take(MAX_CARETS).map { line ->
            Caret(offsetAt(line, anchorColumn), offsetAt(line, headColumn))
        }
        document.setCarets(carets, if (from <= to) carets.lastIndex else 0)
    }

    fun toggleCaretAt(offset: Int) {
        val existing = document.carets.indexOfFirst { offset in it.start..it.end }
        if (existing >= 0 && document.carets.size > 1) {
            document.setCarets(document.carets.filterIndexed { index, _ -> index != existing })
        } else {
            document.setCarets(document.carets + Caret(offset))
        }
    }

    /** Visual column of [offset], counting a tab as a jump to the next tab stop. */
    fun columnOf(offset: Int): Int {
        val start = text.lineStart(text.lineAt(offset))
        // On a very long line the visual width of early tabs does not matter to anyone.
        if (offset - start > MAX_COLUMN_SCAN) return offset - start
        var column = 0
        for (char in text.substring(start, offset)) column += if (char == '\t') rules.tabSize - column % rules.tabSize else 1
        return column
    }

    private fun offsetAt(line: Int, column: Int): Int {
        val start = text.lineStart(line)
        val end = text.lineEnd(line)
        if (column > MAX_COLUMN_SCAN) return minOf(start + column, end)
        val content = text.substring(start, minOf(end, start + column))
        var visual = 0
        for (index in content.indices) {
            if (visual >= column) return start + index
            visual += if (content[index] == '\t') rules.tabSize - visual % rules.tabSize else 1
        }
        return start + content.length
    }

    private fun move(extend: Boolean, target: (Rope, Int) -> Int) {
        document.setCarets(
            document.carets.map { caret ->
                val head = target(text, caret.head)
                if (extend) Caret(caret.anchor, head) else Caret(head)
            },
            document.primaryIndex,
        )
    }

    /** Left and right collapse a selection to its edge instead of moving past it. */
    private fun moveHorizontally(forward: Boolean, target: (Int) -> Int) {
        document.setCarets(
            document.carets.map { caret ->
                when {
                    caret.isCollapsed -> Caret(target(caret.head))
                    forward -> Caret(caret.end)
                    else -> Caret(caret.start)
                }
            },
            document.primaryIndex,
        )
    }

    private fun moveVertically(step: Int, extend: Boolean) {
        val columns = goalColumns?.takeIf { it.size == document.carets.size }
            ?: document.carets.map { columnOf(it.head) }
        document.setCarets(
            document.carets.mapIndexed { index, caret ->
                val line = text.lineAt(caret.head) + step
                val head = when {
                    line < 0 -> 0
                    line >= text.lineCount -> text.length
                    else -> offsetAt(line, columns[index])
                }
                if (extend) Caret(caret.anchor, head) else Caret(head)
            },
            document.primaryIndex,
        )
        goalColumns = columns.takeIf { it.size == document.carets.size }
    }

    /** First press goes to the first visible character, second press to the real line start. */
    private fun smartLineStart(rope: Rope, offset: Int): Int {
        val line = rope.lineAt(offset)
        val start = rope.lineStart(line)
        var first = start
        val end = rope.lineEnd(line)
        while (first < end && (rope[first] == ' ' || rope[first] == '\t')) first++
        return if (offset == first) start else first
    }

    private fun lineEnd(rope: Rope, offset: Int): Int = rope.lineEnd(rope.lineAt(offset))

    private fun newLine() {
        val edits = document.carets.map { caret ->
            val indent = if (rules.autoIndent) indentOf(text.lineAt(caret.start), caret.start) else ""
            TextEdit(caret.start, caret.end, "\n$indent")
        }
        document.apply(edits)
    }

    private fun indentOf(line: Int, limit: Int = Int.MAX_VALUE): String {
        val start = text.lineStart(line)
        val end = minOf(text.lineEnd(line), limit)
        var index = start
        while (index < end && (text[index] == ' ' || text[index] == '\t')) index++
        return text.substring(start, index)
    }

    private fun tab() {
        val spansLines = document.carets.any { text.lineAt(it.start) != text.lineAt(it.end) }
        if (spansLines) {
            editLineStarts { line -> if (text.lineStart(line) == text.lineEnd(line)) null else 0 to rules.indentUnit }
        } else if (rules.useSpaces) {
            document.apply(
                document.carets.map {
                    TextEdit(it.start, it.end, " ".repeat(rules.tabSize - columnOf(it.start) % rules.tabSize))
                },
                EditKind.Typing,
            )
        } else {
            insert("\t")
        }
    }

    private fun outdent() = editLineStarts { line ->
        val indent = indentOf(line)
        val remove = if (indent.startsWith("\t")) 1 else indent.takeWhile { it == ' ' }.length.coerceAtMost(rules.tabSize)
        if (remove == 0) null else remove to ""
    }

    private fun toggleComment() {
        val marker = rules.lineComment ?: return
        val lines = selectedLines().filter { text.lineText(it).isNotBlank() }
        if (lines.isEmpty()) return
        val allCommented = lines.all { text.lineText(it).trimStart().startsWith(marker) }
        val indent = lines.minOf { indentOf(it).length }
        val edits = lines.map { line ->
            val start = text.lineStart(line)
            if (allCommented) {
                val at = start + indentOf(line).length
                val spaced = text.substring(at, text.lineEnd(line)).startsWith("$marker ")
                TextEdit(at, at + marker.length + if (spaced) 1 else 0, "")
            } else {
                TextEdit(start + indent, start + indent, "$marker ")
            }
        }
        applyKeepingCarets(edits)
    }

    /** [change] gives how many characters to remove at the line start and what to insert there. */
    private fun editLineStarts(change: (line: Int) -> Pair<Int, String>?) {
        val edits = selectedLines().mapNotNull { line ->
            val (remove, insert) = change(line) ?: return@mapNotNull null
            val start = text.lineStart(line)
            TextEdit(start, start + remove, insert)
        }
        applyKeepingCarets(edits)
    }

    private fun applyKeepingCarets(edits: List<TextEdit>) {
        if (edits.isEmpty()) return
        fun shifted(offset: Int): Int {
            var result = offset
            for (edit in edits) {
                if (edit.start > offset) break
                result += edit.text.length - (minOf(edit.end, offset) - edit.start)
            }
            return result
        }
        document.apply(edits, caretsAfter = document.carets.map { Caret(shifted(it.anchor), shifted(it.head)) })
    }

    private fun delete(target: (Rope, Int) -> Int) {
        if (document.carets.any { !it.isCollapsed }) return deleteSelections()
        var floor = 0
        val edits = document.carets.mapNotNull { caret ->
            val other = target(text, caret.head)
            val start = maxOf(minOf(other, caret.head), floor)
            val end = maxOf(other, caret.head)
            floor = maxOf(floor, end)
            if (start >= end) null else TextEdit(start, end, "")
        }
        if (edits.isNotEmpty()) document.apply(edits, EditKind.Deleting)
    }

    private fun deleteSelections() {
        val edits = document.carets.filterNot { it.isCollapsed }.map { TextEdit(it.start, it.end, "") }
        if (edits.isNotEmpty()) document.apply(edits)
    }

    private fun duplicate() {
        if (document.carets.any { !it.isCollapsed }) {
            var shift = 0
            val after = document.carets.map { caret ->
                val size = caret.end - caret.start
                shift += size
                Caret(caret.anchor + shift, caret.head + shift)
            }
            document.apply(
                document.carets.map { TextEdit(it.end, it.end, text.substring(it.start, it.end)) },
                caretsAfter = after,
            )
            return
        }
        val lines = caretLines()
        val edits = lines.map { TextEdit(text.lineEnd(it), text.lineEnd(it), "\n" + text.lineText(it)) }
        val after = document.carets.map { caret ->
            val line = text.lineAt(caret.head)
            val shift = lines.filter { it <= line }.sumOf { text.lineEnd(it) - text.lineStart(it) + 1 }
            Caret(caret.head + shift)
        }
        document.apply(edits, caretsAfter = after)
    }

    private fun deleteLines() {
        val edits = lineBlocks().map { block ->
            val start = text.lineStart(block.first)
            when {
                block.last < text.lineCount - 1 -> TextEdit(start, text.lineStart(block.last + 1), "")
                block.first > 0 -> TextEdit(start - 1, text.length, "")
                else -> TextEdit(0, text.length, "")
            }
        }
        document.apply(mergeTouching(edits))
    }

    private fun mergeTouching(edits: List<TextEdit>): List<TextEdit> {
        val merged = ArrayList<TextEdit>()
        for (edit in edits) {
            val last = merged.lastOrNull()
            if (last != null && edit.start < last.end) merged[merged.lastIndex] = TextEdit(last.start, edit.end, "") else merged += edit
        }
        return merged
    }

    private fun moveLines(step: Int) {
        val block = lineBlocks().singleOrNull() ?: return
        val target = if (step < 0) block.first - 1 else block.last + 1
        if (target !in 0 until text.lineCount) return
        val first = minOf(block.first, target)
        val last = maxOf(block.last, target)
        val moved = block.map { text.lineText(it) }
        val other = text.lineText(target)
        val lines = if (step < 0) moved + other else listOf(other) + moved
        val shift = (other.length + 1) * step
        document.apply(
            listOf(TextEdit(text.lineStart(first), text.lineEnd(last), lines.joinToString("\n"))),
            caretsAfter = document.carets.map { Caret(it.anchor + shift, it.head + shift) },
        )
    }

    private fun joinLines() {
        val block = lineBlocks().first()
        val last = if (block.first == block.last) block.last + 1 else block.last
        if (last >= text.lineCount) return
        val joined = (block.first..last).map { text.lineText(it) }
            .mapIndexed { index, line -> if (index == 0) line.trimEnd() else line.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        document.replace(text.lineStart(block.first), text.lineEnd(last), joined)
    }

    private fun changeSelections(change: (String) -> String) {
        if (document.carets.all { it.isCollapsed }) execute(EditorAction.SelectWord)
        var shift = 0
        val edits = document.carets.map { TextEdit(it.start, it.end, change(text.substring(it.start, it.end))) }
        val after = edits.map { edit ->
            val start = edit.start + shift
            shift += edit.text.length - (edit.end - edit.start)
            Caret(start, start + edit.text.length)
        }
        document.apply(edits, caretsAfter = after)
    }

    /** Works on the selected lines, or on the whole text when nothing is selected. */
    private fun changeLines(change: (List<String>) -> List<String>) {
        val wholeText = document.carets.all { it.isCollapsed }
        val block = if (wholeText) 0..text.lineCount - 1 else selectedLines().let { it.first()..it.last() }
        val start = text.lineStart(block.first)
        val end = text.lineEnd(block.last)
        val before = text.substring(start, end)
        // A final line break is not an extra line to sort or drop.
        val endsWithBreak = wholeText && before.endsWith("\n")
        val lines = (if (endsWithBreak) before.dropLast(1) else before).split('\n')
        val after = change(lines).joinToString("\n") + if (endsWithBreak) "\n" else ""
        if (after == before) return
        val caret = if (wholeText) Caret(document.primary.head) else Caret(start, start + after.length)
        document.apply(listOf(TextEdit(start, end, after)), caretsAfter = listOf(caret), primaryAfter = 0)
    }

    private fun titleCase(value: String): String {
        val out = StringBuilder(value.length)
        var startOfWord = true
        for (char in value) {
            out.append(if (startOfWord) char.uppercase() else char.lowercase())
            startOfWord = !(char.isLetterOrDigit() || char == '\'' || char == '’')
        }
        return out.toString()
    }

    private fun selectLines() {
        document.setCarets(
            lineBlocks().map { block ->
                val end = if (block.last < text.lineCount - 1) text.lineStart(block.last + 1) else text.length
                Caret(text.lineStart(block.first), end)
            },
        )
    }

    private fun addCaret(step: Int) {
        if (document.carets.size >= MAX_CARETS) return
        val edge = if (step < 0) document.carets.first() else document.carets.last()
        val line = text.lineAt(edge.head) + step
        if (line !in 0 until text.lineCount) return
        val columns = goalColumns ?: listOf(columnOf(edge.head))
        val added = Caret(offsetAt(line, columns.first()))
        if (step < 0) document.setCarets(listOf(added) + document.carets, 0) else document.setCarets(document.carets + added)
        goalColumns = columns
    }

    private fun selectNextOccurrence() {
        val current = document.primary
        if (current.isCollapsed) return execute(EditorAction.SelectWord)
        if (document.carets.size >= MAX_CARETS) return
        val needle = text.substring(current.start, current.end)
        val content = text.toString()
        val taken = document.carets.map { it.start }.toSet()
        var at = content.indexOf(needle, current.end)
        if (at < 0) at = content.indexOf(needle)
        while (at >= 0 && at in taken) at = content.indexOf(needle, at + needle.length)
        if (at < 0) return
        val added = Caret(at, at + needle.length)
        val all = document.carets + added
        document.setCarets(all, all.lastIndex)
    }

    private fun selectAllOccurrences() {
        if (document.primary.isCollapsed) execute(EditorAction.SelectWord)
        val current = document.primary
        if (current.isCollapsed) return
        val needle = text.substring(current.start, current.end)
        val content = text.toString()
        val found = generateSequence(content.indexOf(needle)) { content.indexOf(needle, it + needle.length) }
            .takeWhile { it >= 0 }
            .take(MAX_CARETS)
            .map { Caret(it, it + needle.length) }
            .toList()
        if (found.isNotEmpty()) document.setCarets(found, found.indexOfFirst { it.start == current.start }.coerceAtLeast(0))
    }

    private fun splitSelection() {
        val carets = document.carets.flatMap { caret ->
            (text.lineAt(caret.start)..text.lineAt(caret.end)).map { line ->
                Caret(maxOf(caret.start, text.lineStart(line)), minOf(caret.end, text.lineEnd(line)))
            }
        }
        document.setCarets(carets.take(MAX_CARETS))
    }

    private fun jumpToBookmark(forward: Boolean) {
        val marks = document.bookmarks
        if (marks.isEmpty()) return
        val line = text.lineAt(document.primary.head)
        val target = if (forward) marks.firstOrNull { it > line } ?: marks.first() else marks.lastOrNull { it < line } ?: marks.last()
        document.setCaret(text.lineStart(target))
    }

    private fun caretLines(): List<Int> = document.carets.map { text.lineAt(it.head) }.distinct()

    /** Lines touched by any selection. A selection that ends at a line start does not include that line. */
    private fun selectedLines(): List<Int> = document.carets.flatMap { caret ->
        val first = text.lineAt(caret.start)
        var last = text.lineAt(caret.end)
        if (last > first && caret.end == text.lineStart(last)) last--
        first..last
    }.distinct()

    private fun lineBlocks(): List<IntRange> {
        val blocks = ArrayList<IntRange>()
        for (line in selectedLines()) {
            val last = blocks.lastOrNull()
            if (last != null && line == last.last + 1) blocks[blocks.lastIndex] = last.first..line else blocks += line..line
        }
        return blocks
    }

    companion object {
        /** More carets than this would make each key press slow without helping anyone. */
        const val MAX_CARETS = 10_000
        private const val MAX_COLUMN_SCAN = 20_000

        private val VERTICAL_ACTIONS = setOf(
            EditorAction.MoveUp, EditorAction.MoveDown, EditorAction.SelectUp, EditorAction.SelectDown,
            EditorAction.AddCaretAbove, EditorAction.AddCaretBelow,
        )
        private val NATURAL_ORDER = compareBy<String>({ it.lowercase() }, { it })
    }
}

/** Word boundaries: runs of letters and digits, runs of symbols, and white space between them. */
object Words {

    fun nextStart(rope: Rope, offset: Int): Int {
        var at = offset
        if (at >= rope.length) return rope.length
        if (rope[at] == '\n') return at + 1
        val kind = kindOf(rope[at])
        while (at < rope.length && rope[at] != '\n' && kindOf(rope[at]) == kind) at++
        while (at < rope.length && rope[at] != '\n' && kindOf(rope[at]) == SPACE) at++
        return at
    }

    fun previousStart(rope: Rope, offset: Int): Int {
        var at = offset
        if (at <= 0) return 0
        if (rope[at - 1] == '\n') return at - 1
        while (at > 0 && rope[at - 1] != '\n' && kindOf(rope[at - 1]) == SPACE) at--
        if (at == 0 || rope[at - 1] == '\n') return at
        val kind = kindOf(rope[at - 1])
        while (at > 0 && rope[at - 1] != '\n' && kindOf(rope[at - 1]) == kind) at--
        return at
    }

    /** The word at [offset], or the one that ends there. Empty when there is none. */
    fun around(rope: Rope, offset: Int): IntRange {
        fun isAt(index: Int, kind: Int) = index in 0 until rope.length && rope[index] != '\n' && kindOf(rope[index]) == kind
        val kind = when {
            isAt(offset, WORD) || isAt(offset - 1, WORD) -> WORD
            isAt(offset, SYMBOL) || isAt(offset - 1, SYMBOL) -> SYMBOL
            isAt(offset, SPACE) || isAt(offset - 1, SPACE) -> SPACE
            else -> return offset until offset
        }
        var start = offset
        var end = offset
        while (isAt(start - 1, kind)) start--
        while (isAt(end, kind)) end++
        return start until end
    }

    fun isWordChar(char: Char): Boolean = kindOf(char) == WORD

    private const val SPACE = 0
    private const val WORD = 1
    private const val SYMBOL = 2

    private fun kindOf(char: Char): Int = when {
        char.isWhitespace() -> SPACE
        char.isLetterOrDigit() || char == '_' || char.isSurrogate() || char.category in MARKS -> WORD
        else -> SYMBOL
    }

    private val MARKS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)
}
