package dev.nikhil.notepad.reader

/** A plain text file shown as a book. Chapters come from lines such as "Chapter 5" or "Part Two". */
class TextBook(override val title: String, private val text: String, override val language: String? = null) : Book {

    private class Part(val title: String, val start: Int, val end: Int)

    private val parts: List<Part> = split()

    override val authors: List<String> get() = emptyList()
    override val chapters: List<ChapterInfo> = parts.map { ChapterInfo(it.title, size = (it.end - it.start).toLong().coerceAtLeast(1)) }

    override suspend fun chapter(index: Int): Chapter {
        val part = parts[index]
        val paragraphs = paragraphs(text.substring(part.start, part.end))
        val blocks = paragraphs.mapIndexed { position, paragraph ->
            if (position == 0 && CHAPTER_LINE.matches(paragraph)) Block.Heading(paragraph, 1) else Block.Paragraph(paragraph)
        }
        return Chapter(blocks)
    }

    private fun split(): List<Part> {
        val found = CHAPTER_START.findAll(text).map { it.groups[1]!!.range.first to it.groupValues[1].trim() }.toList()
        // Entries of a contents page follow each other closely. Only the last of such a run starts real text.
        val starts = found.filterIndexed { index, (start, _) ->
            val next = found.getOrNull(index + 1)?.first ?: text.length
            next - start >= MIN_CHAPTER || index == found.lastIndex
        }
        if (starts.size < 2) return pieces()
        val chapters = starts.mapIndexed { index, (start, name) -> Part(name, start, starts.getOrNull(index + 1)?.first ?: text.length) }
        val first = starts.first().first
        return if (text.substring(0, first).isBlank()) chapters else listOf(Part("Opening", 0, first)) + chapters
    }

    /** Without chapters, long texts are cut at paragraphs so that each part loads quickly. */
    private fun pieces(): List<Part> {
        if (text.length <= PIECE_LENGTH * 3 / 2) return listOf(Part(title, 0, text.length))
        val cuts = mutableListOf(0)
        while (text.length - cuts.last() > PIECE_LENGTH * 3 / 2) {
            val target = cuts.last() + PIECE_LENGTH
            val blank = text.indexOf("\n\n", target)
            val line = text.indexOf('\n', target)
            val cut = when {
                blank in 0..target + PIECE_LENGTH / 4 -> blank + 2
                line in 0..target + PIECE_LENGTH / 4 -> line + 1
                else -> text.lastIndexOf(' ', target).takeIf { it > cuts.last() }?.plus(1) ?: target
            }
            cuts += cut
        }
        return cuts.mapIndexed { index, start -> Part("Part ${index + 1}", start, cuts.getOrNull(index + 1) ?: text.length) }
    }

    private fun paragraphs(text: String): List<String> {
        val byBlankLine = text.split(BLANK_LINES)
        // Without blank lines every line is a paragraph. Otherwise lines were wrapped by hand and belong together.
        val raw = if (byBlankLine.size > 1) byBlankLine.flatMap(::unwrap) else text.lines()
        return raw.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Joins lines that were wrapped by hand, and leaves verse and lists as they are. */
    private fun unwrap(paragraph: String): List<String> {
        val lines = paragraph.trim('\n').lines()
        val wrapped = lines.size > 1 && lines.dropLast(1).all { it.trimEnd().length in WRAPPED_LENGTHS }
        return listOf(if (wrapped) lines.joinToString(" ") { it.trim() } else lines.joinToString("\n") { it.trimEnd() })
    }

    private companion object {
        const val MIN_CHAPTER = 400
        const val PIECE_LENGTH = 20_000
        val WRAPPED_LENGTHS = 45..100
        val BLANK_LINES = Regex("""\n[ \t]*\n\s*""")
        const val NAMED = """(?:chapter|part|book|section|letter|act)[ \t]+(?:\d+|[ivxlcdm]+|[a-z]+(?:[- ][a-z]+)?)\b(?:[ \t]*[.:—–-][^\n]{0,80})?"""
        const val ALONE = """(?:prologue|epilogue|preface|foreword|introduction|afterword)\.?"""
        val CHAPTER_START = Regex("""(?:^|\n)[ \t]*($NAMED|$ALONE)[ \t]*(?=\n|$)""", RegexOption.IGNORE_CASE)
        val CHAPTER_LINE = Regex("$NAMED|$ALONE", RegexOption.IGNORE_CASE)
    }
}
