package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.nodes.Document

/** @property anchor id of the element where the entry starts, or null for the top of the page. */
internal class TocEntry(val title: String, val depth: Int, val page: String, val anchor: String?)

/**
 * A book made of HTML pages, cut into chapters by its contents table.
 *
 * @param pages names of the pages in reading order. Never empty.
 * @param size rough length of a page.
 * @param resolve turns a link found in a page into the path of a picture.
 */
internal class PagedHtml(
    pages: List<String>,
    contents: List<TocEntry>,
    private val size: (page: String) -> Long,
    private val html: (page: String) -> Document?,
    private val resolve: (page: String, link: String) -> String,
) {
    /** One chapter: whole pages, or part of one when the contents table points into a page. */
    private class Section(val title: String, val depth: Int, val pages: List<String>, val fromAnchor: String?, val toAnchor: String?)

    private val sections: List<Section> = sections(pages, contents)
    val chapters: List<ChapterInfo>

    init {
        val shared = sections.groupingBy { it.pages.first() }.eachCount()
        chapters = sections.map { section ->
            val length = section.pages.sumOf(size) / shared.getValue(section.pages.first())
            ChapterInfo(section.title, section.depth, length.coerceAtLeast(1))
        }
    }

    fun chapter(index: Int): Chapter {
        val section = sections[index]
        val blocks = section.pages.flatMapIndexed { position, page ->
            blocks(page, section.fromAnchor.takeIf { position == 0 }, section.toAnchor.takeIf { position == section.pages.lastIndex })
        }
        return Chapter(blocks)
    }

    private fun blocks(page: String, from: String?, to: String?): List<Block> {
        val body = html(page)?.body() ?: return emptyList()
        val anchors = HashMap<String, Int>()
        val all = HtmlBlocks({ resolve(page, it) }) { id, block -> if (id !in anchors) anchors[id] = block }.convert(body)
        val start = from?.let { anchors[it] } ?: 0
        val end = to?.let { anchors[it] } ?: all.size
        return if (start < end) all.subList(start, end) else all.subList(start.coerceAtMost(all.size), all.size)
    }

    /** Every page belongs to exactly one section, so nothing is lost when the contents table skips pages. */
    private fun sections(pages: List<String>, contents: List<TocEntry>): List<Section> {
        val order = pages.withIndex().associate { it.value.lowercase() to it.index }
        val entries = contents.filter { it.page.lowercase() in order }
            .distinctBy { it.page.lowercase() to it.anchor }
            .sortedBy { order.getValue(it.page.lowercase()) }
        if (entries.isEmpty()) {
            return pages.mapIndexed { index, page -> Section(heading(page) ?: "Part ${index + 1}", 0, listOf(page), null, null) }
        }
        val sections = ArrayList<Section>()
        val first = order.getValue(entries.first().page.lowercase())
        if (first > 0) sections += Section("Opening pages", 0, pages.subList(0, first), null, null)
        entries.forEachIndexed { index, entry ->
            val start = order.getValue(entry.page.lowercase())
            val next = entries.getOrNull(index + 1)
            val nextStart = next?.let { order.getValue(it.page.lowercase()) } ?: pages.size
            val startsPage = index == 0 || order.getValue(entries[index - 1].page.lowercase()) != start
            // Text above the first anchor of a page belongs to that page's first section.
            val from = entry.anchor.takeUnless { startsPage }
            sections += if (nextStart == start) {
                Section(entry.title, entry.depth, listOf(pages[start]), from, next?.anchor)
            } else {
                Section(entry.title, entry.depth, pages.subList(start, nextStart), from, null)
            }
        }
        return sections
    }

    private fun heading(page: String): String? =
        html(page)?.body()?.selectFirst("h1, h2, h3")?.text()?.trim()?.take(80)?.ifEmpty { null }
}

/** `<title/>` and `<a id="x"/>` are fine in XHTML, but an HTML parser reads them as never closed. */
internal fun selfClosed(html: String) = SELF_CLOSED.replace(html) { "<${it.groupValues[1]}${it.groupValues[2]}></${it.groupValues[1]}>" }

private val SELF_CLOSED = Regex("""<(a|title|script|style|span|div|p|i|b|em|strong|td|th|li)(\s[^<>]*?)?/>""", RegexOption.IGNORE_CASE)
