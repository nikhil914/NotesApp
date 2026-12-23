package dev.nikhil.notepad.reader

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Puts the lines of printed pages back together into paragraphs.
 *
 * A PDF only knows where each piece of text sits on the page. Paragraphs and headings are recognized by the
 * distances and sizes, and page numbers and repeated headers are left out so that the narrator does not read them.
 *
 * @param pages the pages of a chapter by their number, and some around it.
 */
internal class PdfText(pages: Map<Int, PdfPage>) {
    private class Line(val page: Int, val source: PdfLine, val columnRight: Float, val pitch: Float) {
        val text: String get() = source.text
    }

    private val pages = pages.mapValues { (_, page) -> PdfPage(page.width, page.height, readable(page.lines)) }

    private val words: Set<String> by lazy {
        val found = HashSet<String>()
        for (page in this.pages.values) {
            var isCut = false
            for (line in page.lines) {
                // The rest of a word that was cut is not a word.
                WORD.findAll(line.text).filterNot { isCut && it.range.first == 0 }.forEach { found += it.value.lowercase() }
                isCut = line.text.last() in HYPHENS
            }
        }
        found
    }

    private val repeated: Set<Pair<String, Int>> = this.pages.values
        .flatMap { page -> edges(page).map { key(it, page) }.distinct() }
        .groupingBy { it }.eachCount().filterValues { it >= REPEATS }.keys

    fun chapter(range: IntRange, path: (Int) -> String): Chapter {
        val lines = range.flatMap(::lines)
        val body = bodySize(lines)
        val blocks = ArrayList<Block>()
        val firstBlocks = HashMap<Int, Int>()
        var group = ArrayList<Line>()
        fun finish() {
            if (group.isEmpty()) return
            blocks += block(group, body)
            group = ArrayList()
        }
        // Where a page starts inside a paragraph that came from the page before.
        val insideStarts = HashMap<Int, Pair<Int, Int>>()
        val byPage = lines.groupBy { it.page }
        for (page in range) {
            val own = byPage[page].orEmpty()
            if (own.isEmpty()) {
                finish()
                firstBlocks[page] = blocks.size
                blocks += Block.Image(path(page), "Page ${page + 1}", Block.Image.PAGE)
                continue
            }
            for ((index, line) in own.withIndex()) {
                val joins = group.isNotEmpty() && continues(group, line, body)
                if (!joins) finish()
                if (index == 0) {
                    if (joins) insideStarts[page] = blocks.size to joined(group).length else firstBlocks[page] = blocks.size
                }
                group += line
            }
        }
        finish()
        val starts = Chapter(blocks).starts
        val originals = range.map { page ->
            val start = insideStarts[page]?.let { (block, offset) -> starts[block] + offset } ?: starts[firstBlocks.getValue(page)]
            val shape = pages.getValue(page).let { if (it.width > 0) it.height / it.width else DEFAULT_SHAPE }
            OriginalPage(page + 1, path(page), start, shape)
        }
        return Chapter(blocks, originals)
    }

    /** Some files do not say which letters their shapes stand for. Such a page is shown as a picture instead of nonsense. */
    private fun readable(lines: List<PdfLine>): List<PdfLine> {
        val cleaned = lines.map { it.copy(text = it.text.cleaned()) }.filter { it.text.isNotEmpty() && it.right > it.left && it.bottom > it.top }
        val total = cleaned.sumOf { line -> line.text.count { it != ' ' } }
        val known = cleaned.sumOf { line -> line.text.count { it.isLetterOrDigit() || it.category in ACCENTS } }
        return if (known < total * MIN_READABLE) emptyList() else cleaned
    }

    private fun lines(number: Int): List<Line> {
        val page = pages.getValue(number)
        val edges = edges(page).toSet()
        val kept = page.lines.filter { line ->
            !(line in edges && (key(line, page) in repeated || PAGE_NUMBER.matches(line.text)))
        }
        val pitch = kept.zipWithNext { a, b -> b.bottom - a.bottom }.filter { it > 0 }.median()
        return kept.map { line ->
            val column = kept.filter { it.left < line.right && it.right > line.left && similar(it.fontSize, line.fontSize) }.map { it.right }.sorted()
            Line(number, line, column[column.size * 9 / 10], pitch ?: (line.fontSize * 1.2f))
        }
    }

    private fun edges(page: PdfPage): List<PdfLine> {
        val lines = page.lines.sortedBy { it.top }
        return (lines.take(EDGE_LINES).filter { it.bottom < page.height * 0.15f } + lines.takeLast(EDGE_LINES).filter { it.top > page.height * 0.85f }).distinct()
    }

    /** Headers repeat at the same height, with only the page number changing. */
    private fun key(line: PdfLine, page: PdfPage): Pair<String, Int> =
        line.text.filterNot { it.isDigit() || it.isWhitespace() }.lowercase() to (line.top / page.height * 50).roundToInt()

    private fun bodySize(lines: List<Line>): Float {
        val lengths = HashMap<Int, Int>()
        for (line in lines) lengths[(line.source.fontSize * 2).roundToInt()] = (lengths[(line.source.fontSize * 2).roundToInt()] ?: 0) + line.text.length
        return (lengths.maxByOrNull { it.value }?.key ?: 20) / 2f
    }

    private fun continues(group: List<Line>, next: Line, body: Float): Boolean {
        val last = group.last()
        val a = last.source
        val b = next.source
        val size = a.fontSize.coerceAtLeast(1f)
        val drop = b.bottom - a.bottom
        if (!similar(a.fontSize, b.fontSize)) {
            // The first line of a chapter is often set in small capitals.
            val isClose = abs(a.fontSize - b.fontSize) < size * 0.35f && last.page == next.page && drop > 0 && drop < size * 2
            return isClose && next.text.first().isLowerCase() && !SENTENCE_END.containsMatchIn(last.text)
        }
        val isHeading = a.fontSize > body * HEADING_RATIO
        if (MARKER.containsMatchIn(next.text)) return false
        // On to the next column or page: only a sentence that is not finished goes on there.
        if (last.page != next.page || drop < -size) return !isHeading && !SENTENCE_END.containsMatchIn(last.text) && !next.text.first().isUpperCase()
        if (abs(drop) < size * 0.5f) return true
        if (isHeading) return drop < size * HEADING_PITCH
        if (drop > maxOf(last.pitch * 1.3f, size * 1.1f) && drop > size * 1.35f) return false
        val isListItem = group.size == 1 && MARKER.containsMatchIn(last.text)
        val indent = b.left - a.left
        if (!isListItem && indent > size * 0.8f && indent < size * 6 && !(isCentered(a, last) && isCentered(b, next))) return false
        val firstWord = next.text.substringBefore(' ').length * size * 0.5f
        val hadRoom = a.right + firstWord + size < last.columnRight
        return !(hadRoom && (SENTENCE_END.containsMatchIn(last.text) || !next.text.first().isLowerCase()))
    }

    private fun isCentered(line: PdfLine, context: Line): Boolean = context.columnRight - line.right > line.fontSize * 2

    private fun block(group: List<Line>, body: Float): Block {
        val text = joined(group)
        val ratio = group.first().source.fontSize / body
        return when {
            ratio > HEADING_RATIO && text.length < MAX_HEADING && text.any { it.isLetter() } -> Block.Heading(text, if (ratio > 1.6f) 1 else if (ratio > 1.3f) 2 else 3)
            MARKER.containsMatchIn(text) -> Block.Paragraph(text, kind = ParagraphKind.ListItem)
            else -> Block.Paragraph(text)
        }
    }

    private fun joined(group: List<Line>): String = buildString {
        for (line in group) {
            val isCut = length > 1 && last() in HYPHENS && this[length - 2].isLetter() && line.text.first().isLetter()
            when {
                isCut -> if (line.text.first().isLowerCase() && !isCompound(this, line.text)) setLength(length - 1)
                isNotEmpty() && last() != '—' && !(last().isIdeograph() && line.text.first().isIdeograph()) -> append(' ')
            }
            append(line.text)
        }
    }

    /** True for "well-" and "known": both are words of this book, and "wellknown" is not. */
    private fun isCompound(before: CharSequence, after: String): Boolean {
        val first = before.dropLast(1).takeLastWhile { it.isLetter() }.toString().lowercase()
        val second = after.takeWhile { it.isLetter() }.lowercase()
        return first.length > 2 && second.length > 2 && first in words && second in words && first + second !in words
    }

    private fun similar(a: Float, b: Float) = abs(a - b) <= maxOf(a, b) * 0.12f

    private fun Char.isIdeograph() = this in '\u3000'..'\u9FFF'

    private fun List<Float>.median(): Float? = if (isEmpty()) null else sorted()[size / 2]

    private companion object {
        const val EDGE_LINES = 2
        const val REPEATS = 2
        const val MIN_READABLE = 0.7f
        const val HEADING_RATIO = 1.15f
        const val HEADING_PITCH = 1.9f
        const val MAX_HEADING = 200
        const val DEFAULT_SHAPE = 1.414f
        val ACCENTS = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)
        val WORD = Regex("""(?<![\p{L}-])\p{L}{3,}(?![\p{L}-])""")
        val HYPHENS = charArrayOf('-', '\u00AD', '\u2010')
        val PAGE_NUMBER = Regex("""[-–—\s]*(?:page\s+)?(?:\d{1,4}|[ivxlc]{1,7})(?:\s*(?:/|of)\s*\d{1,4})?[-–—\s]*""", RegexOption.IGNORE_CASE)
        val MARKER = Regex("""^(?:[•▪◦‣●■·–*]\s+|\(?\d{1,2}[.)]\s+|\(?[a-z][.)]\s+)\S""")
        val SENTENCE_END = Regex("""[.!?:;…][”’"')\]]*$""")
    }
}

/** Replaces letters that exist only for printing. Voices and search do not know them. */
private fun String.cleaned(): String {
    val text = StringBuilder(length)
    for (char in this) when (char) {
        in '\uFB00'..'\uFB06' -> text.append(LIGATURES[char - '\uFB00'])
        // Some libraries report a hyphen at the end of a line as one of these.
        '\u0002', '\uFFFE' -> text.append('-')
        '\u00A0', '\t' -> text.append(' ')
        else -> if (char >= ' ' && char != '\uFEFF' && char != '\u200B') text.append(char)
    }
    return text.toString().replace(SPACES, " ").replace(LOOSE_STOP, "$1").trim()
}

private val LIGATURES = listOf("ff", "fi", "fl", "ffi", "ffl", "st", "st")
private val SPACES = Regex(" {2,}")

/** Letters that are set apart can look like words, which leaves a space before the full stop. */
private val LOOSE_STOP = Regex("""(?<=[\p{L}\d]) ([.,])(?=\s|$)""")

/** Collects single letters into lines, for libraries that only know where each letter is. */
internal class PdfLineBuilder(private val add: (PdfLine) -> Unit) {
    private val text = StringBuilder()
    private val sizes = ArrayList<Float>()
    private val baselines = ArrayList<Float>()
    private var left = 0f
    private var top = 0f
    private var right = 0f
    private var bottom = 0f

    fun letter(char: Char, left: Float, top: Float, right: Float, bottom: Float) {
        if (char == '\n' || char == '\r') return finish()
        val hasPlace = right > left && bottom > top
        if (char.isWhitespace() || !hasPlace) {
            if (sizes.isNotEmpty()) text.append(char)
            return
        }
        val size = fontSize(char, bottom - top)
        if (sizes.isNotEmpty()) {
            val typical = sizes.last().coerceAtLeast(size)
            val isElsewhere = bottom < this.top - typical * 0.3f || top > this.bottom + typical * 0.3f
            // After a hyphen the next line can follow without a line break.
            val isNextLine = left < this.right - typical && bottom > this.bottom + typical * 0.4f
            if (isElsewhere || isNextLine || left - this.right > typical * COLUMN_GAP || left < this.left - typical) finish()
        }
        if (sizes.isEmpty()) {
            this.left = left
            this.top = top
            this.right = right
            this.bottom = bottom
        } else {
            this.left = minOf(this.left, left)
            this.top = minOf(this.top, top)
            this.right = maxOf(this.right, right)
            this.bottom = maxOf(this.bottom, bottom)
        }
        text.append(char)
        sizes += size
        if (char.isLetterOrDigit() && char !in BELOW_BASELINE) baselines += bottom
    }

    fun finish() {
        if (sizes.isNotEmpty()) {
            val size = sizes.sorted()[sizes.size / 2]
            // Lines count from where the letters stand. Their ink would make a line with a "g" lower than others.
            val baseline = if (baselines.isEmpty()) bottom else baselines.sorted()[baselines.size / 2]
            add(PdfLine(text.toString().trim(), left, baseline - size * 0.75f, right, baseline + size * 0.2f, size))
        }
        text.clear()
        sizes.clear()
        baselines.clear()
    }

    /** The boxes fit the ink of each letter, so the size of the font follows from what kind of letter it is. */
    private fun fontSize(char: Char, height: Float): Float = height / when {
        char in "acemnorsuvwxz" -> 0.47f
        char in "gpqybdfhkltij" -> 0.68f
        char.isUpperCase() || char.isDigit() -> 0.69f
        char.isLetter() -> 0.7f
        else -> return if (sizes.isEmpty()) height.coerceAtLeast(1f) else sizes.last()
    }

    private companion object {
        const val COLUMN_GAP = 3f
        const val BELOW_BASELINE = "gjpqyQ"
    }
}
