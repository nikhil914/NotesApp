package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.nodes.Comment
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import kotlin.math.abs
import kotlin.math.min

/**
 * Finds the main text of a web page and leaves out ads, menus, comments and links to other pages.
 *
 * It works like the reading views of browsers. Every paragraph gives points to the elements around it: long sentences
 * with commas count for an element, and links count against it. The element with the most points holds the article.
 *
 * @param parse makes a new copy of the page, because each attempt takes the page apart.
 */
internal class ArticleFinder(private val parse: () -> Document) {

    /** A strict attempt may throw away the article together with the clutter, so later ones keep more. */
    private class Rules(val dropUnlikely: Boolean, val useNames: Boolean, val dropDoubtful: Boolean)

    private lateinit var rules: Rules
    private val points = HashMap<Element, Double>()

    fun find(): Element? {
        var best: Element? = null
        for (attempt in ATTEMPTS) {
            rules = attempt
            points.clear()
            val found = attempt()
            if (found.text().length >= ENOUGH_TEXT) return found
            if (found.text().length > (best?.text()?.length ?: 0)) best = found
        }
        return best
    }

    private fun attempt(): Element {
        val body = parse().body()
        restorePictures(body)
        removeClutter(body)
        wrapLooseText(body)
        score(body)
        val top = top(body)
        val article = Element("div").also { it.setBaseUri(body.baseUri()) }
        for (part in withSiblings(top)) article.appendChild(part)
        clean(article)
        return article
    }

    // Before scoring

    /** Pictures that load late hide their address in other attributes, or in a copy for browsers without scripts. */
    private fun restorePictures(body: Element) {
        for (fallback in body.select("noscript")) {
            val real = fallback.selectFirst("img") ?: continue
            val before = fallback.previousElementSibling()
            val placeholder = if (before?.tagName() == "img") before else before?.select("img")?.singleOrNull()?.takeIf { before.text().isBlank() }
            if (placeholder != null) placeholder.replaceWith(real) else fallback.before(real)
        }
    }

    private fun removeClutter(body: Element) {
        body.select(NEVER_TEXT).remove()
        for (element in body.getAllElements().drop(1)) {
            if (element.parent() == null) continue
            if (isHidden(element) || element.attr("role").lowercase() in CLUTTER_ROLES || isNoteMark(element)) element.remove()
            else if (rules.dropUnlikely && isUnlikely(element)) element.remove()
        }
        removeComments(body)
    }

    private fun removeComments(parent: Node) {
        for (node in parent.childNodes().toList()) if (node is Comment) node.remove() else removeComments(node)
    }

    private fun isHidden(element: Element): Boolean {
        val style = element.attr("style").lowercase().filterNot { it.isWhitespace() }
        return "display:none" in style || "visibility:hidden" in style || element.hasAttr("hidden") ||
            (element.attr("aria-hidden") == "true" && element.tagName() != "img" && element.selectFirst("p") == null)
    }

    private fun isUnlikely(element: Element): Boolean {
        val tag = element.tagName()
        if (tag == "body" || tag == "article" || tag == "main" || tag == "a" || tag in HEADINGS) return false
        val names = names(element)
        return UNLIKELY.containsMatchIn(names) && !LIKELY.containsMatchIn(names) && element.closest("table, pre, code") == null
    }

    /** The small number in brackets that points to a note at the end. */
    private fun isNoteMark(element: Element) = element.tagName() == "sup" && element.selectFirst("a") != null && element.text().length <= MAX_NOTE_MARK &&
        element.text().none { it.isLetter() && it.lowercaseChar() !in "abcdenot" }

    /**
     * Gives text that lies loose between other blocks a paragraph of its own. Two line breaks in a row, which old pages
     * use between paragraphs, start a new one.
     */
    private fun wrapLooseText(body: Element) {
        for (element in body.select(CONTAINERS).toList() + body) {
            val hasBlocks = element.children().any(::holdsBlocks)
            val hasBreaks = element.children().zipWithNext().any { (one, two) -> one.tagName() == "br" && two.tagName() == "br" && nothingBetween(one, two) }
            if (!hasBlocks && !hasBreaks) {
                if (element.tagName() == "div" && element.hasText()) element.tagName("p")
                continue
            }
            var run = ArrayList<Node>()
            fun wrap() {
                // Not removeLast(): on Android that calls a Java method that only version 15 and newer have.
                while (run.lastOrNull()?.let(::isBreakOrSpace) == true) run.removeAt(run.lastIndex)
                if (run.isNotEmpty()) {
                    val paragraph = Element("p")
                    run.first().before(paragraph)
                    run.forEach(paragraph::appendChild)
                }
                run = ArrayList()
            }
            var breaks = 0
            for (node in element.childNodes().toList()) {
                val isBreak = node is Element && node.tagName() == "br"
                if (isBreak) breaks++ else if (!isBreakOrSpace(node)) breaks = 0
                when {
                    node is Element && holdsBlocks(node) -> wrap()
                    breaks >= 2 && isBreak -> {
                        wrap()
                        node.remove()
                    }
                    run.isNotEmpty() || !isBreakOrSpace(node) -> run += node
                    isBreak -> node.remove()
                }
            }
            wrap()
        }
    }

    private fun nothingBetween(one: Element, two: Element): Boolean {
        var node = one.nextSibling()
        while (node != null && node !== two) {
            if (!isBreakOrSpace(node)) return false
            node = node.nextSibling()
        }
        return true
    }

    private fun isBreakOrSpace(node: Node) = (node is TextNode && node.isBlank()) || (node is Element && node.tagName() == "br")

    private fun holdsBlocks(element: Element): Boolean =
        element.tagName() in BLOCKS || element.tagName().contains('-') || element.children().any(::holdsBlocks)

    // Scoring

    private fun score(body: Element) {
        for (element in body.select(SCORED)) {
            val text = element.text()
            if (text.length < MIN_PARAGRAPH) continue
            val value = 1 + text.count { it in COMMAS } + min(text.length / 100, 3)
            var parent = element.parent()
            for (level in 0 until MAX_LEVELS) {
                val holder = parent?.takeIf { it.tagName() != "html" && it.tagName() != "#root" } ?: break
                val share = if (level == 0) 1.0 else if (level == 1) 0.5 else 1.0 / (level * 3)
                points[holder] = (points[holder] ?: startingPoints(holder)) + value * share
                parent = holder.parent()
            }
        }
        for (entry in points.entries) entry.setValue(entry.value * (1 - linkShare(entry.key)))
    }

    private fun startingPoints(element: Element): Double = nameWeight(element) + when (element.tagName()) {
        "article", "main" -> 10.0
        "div" -> 5.0
        "pre", "td", "blockquote" -> 3.0
        "address", "ol", "ul", "dl", "dd", "dt", "li", "form" -> -3.0
        in HEADINGS, "th" -> -5.0
        else -> 0.0
    }

    private fun top(body: Element): Element {
        val ranked = points.entries.sortedByDescending { it.value }
        var top = ranked.firstOrNull()?.key ?: return body
        val best = ranked.first().value
        // When several parts are about as good, the article is what holds them all.
        val rivals = ranked.drop(1).take(4).filter { it.value >= best * 0.75 }.map { it.key }
        if (rivals.size >= 3) {
            top.parents().firstOrNull { holder -> holder.tagName() != "body" && rivals.count { holder in it.parents() } >= 3 }?.let { top = it }
        }
        var last = points[top] ?: 0.0
        val least = last / 3
        var parent = top.parent()
        while (parent != null && parent.tagName() != "body" && parent.tagName() != "html") {
            val value = points[parent]
            if (value != null) {
                if (value < least) break
                if (value > last) {
                    top = parent
                    break
                }
                last = value
            }
            parent = parent.parent()
        }
        while (top.tagName() != "body" && top.parent()?.let { it.tagName() != "body" && it.childrenSize() == 1 } == true) top = top.parent()!!
        return top
    }

    /** Parts of an article may lie next to its main part, such as an introduction above it. */
    private fun withSiblings(top: Element): List<Element> {
        if (top.tagName() == "body" || top.parent() == null) return listOf(top.also { if (it.tagName() == "body") it.tagName("div") })
        val best = points[top] ?: 0.0
        val limit = maxOf(10.0, best * 0.2)
        return top.parent()!!.children().toList().filter { part ->
            val bonus = if (part.className().isNotEmpty() && part.className() == top.className()) best * 0.2 else 0.0
            val text = part.text()
            val links = linkShare(part)
            when {
                part === top -> true
                (points[part]?.plus(bonus) ?: 0.0) >= limit -> true
                part.tagName() != "p" -> false
                text.length > 80 -> links < 0.25
                else -> text.isNotEmpty() && links == 0.0 && SENTENCE_END.containsMatchIn(text)
            }
        }
    }

    // After scoring

    private fun clean(article: Element) {
        article.select("footer, aside, nav, object, embed, link").remove()
        for (element in article.getAllElements().drop(1)) {
            if (element.parent() == null) continue
            val text = element.text()
            val isSharing = SHARING.containsMatchIn(names(element)) && text.length < ENOUGH_TEXT && element.tagName() != "a" && element.selectFirst("figure, h1, h2") == null
            if (isSharing || (text.length < MAX_LABEL && element.selectFirst("img") == null && LABEL.matches(text))) element.remove()
        }
        for (heading in article.select("h1, h2, h3, h4, h5, h6").toList()) if (nameWeight(heading) < 0) heading.remove()
        for (tag in listOf("form", "fieldset", "table", "ul", "ol", "div", "section", "dl")) {
            // From the inside out, so that a good part is judged without the clutter that was in it.
            for (element in article.select(tag).toList().asReversed()) {
                if (element !== article && element.parent() != null && rules.dropDoubtful && isDoubtful(element)) element.remove()
            }
        }
        for (element in article.select("p, div, section, li, ul, ol, h1, h2, h3, h4, h5, h6").toList().asReversed()) {
            if (element !== article && !element.hasText() && element.selectFirst("img, hr") == null) element.remove()
        }
        dropLooseEnd(article)
    }

    /** "Related stories" and the like, once the list below is gone. */
    private fun dropLooseEnd(article: Element) {
        while (true) {
            val last = article.select("p, li, pre, td, h1, h2, h3, h4, h5, h6, img, blockquote, dd").lastOrNull() ?: return
            if (last.tagName() !in HEADINGS) return
            last.remove()
        }
    }

    private fun isDoubtful(element: Element): Boolean {
        if (element.tagName() == "table" && isData(element)) return false
        if (element.closest("table")?.let { it !== element && isData(it) } == true || element.closest("pre, code, figure") != null) return false
        val weight = nameWeight(element)
        if (weight < 0) return true
        val text = element.text()
        if (text.count { it in COMMAS } >= 10) return false
        val paragraphs = element.select("p").size
        val pictures = element.select("img").size
        val items = element.select("li").size - 100
        val inputs = element.select("input, select, textarea, button").size
        val headings = element.select("h1, h2, h3, h4, h5, h6").sumOf { it.text().length }.toDouble() / text.length.coerceAtLeast(1)
        val links = linkShare(element)
        val isList = element.tagName() == "ul" || element.tagName() == "ol" ||
            element.select("ul, ol").sumOf { it.text().length } > text.length * 0.9
        val holdsFigure = element.selectFirst("figure") != null
        // A list whose items are a picture each is a gallery and part of the article.
        if (isList && pictures > 1 && pictures == items + 100 && links < 0.5) return false
        return when {
            !holdsFigure && pictures > 1 && paragraphs.toDouble() / pictures < 0.5 -> true
            !isList && items > paragraphs -> true
            inputs > paragraphs / 3 -> true
            !isList && !holdsFigure && headings < 0.9 && text.length < 25 && (pictures == 0 || pictures > 2) && links > 0 -> true
            !isList && weight < 25 && links > 0.2 -> true
            links > 0.5 -> true
            else -> false
        }
    }

    /** Tells tables with facts from tables that only place things on the page. */
    private fun isData(table: Element): Boolean {
        if (table.attr("role") == "presentation" || table.attr("datatable") == "0") return false
        if (table.selectFirst("caption, th, thead, tfoot, colgroup") != null || table.hasAttr("summary")) return true
        if (table.selectFirst("table") != null) return false
        val rows = table.select("tr")
        val columns = rows.maxOfOrNull { it.children().size } ?: 0
        return columns > 1 && rows.size > 1 && (rows.size >= 10 || columns > 4 || rows.size * columns > 10)
    }

    // Measures

    private fun nameWeight(element: Element): Double {
        if (!rules.useNames) return 0.0
        return listOf(element.className(), element.id()).filter { it.isNotEmpty() }.sumOf { name ->
            (if (BAD_NAME.containsMatchIn(name)) -25.0 else 0.0) + (if (GOOD_NAME.containsMatchIn(name)) 25.0 else 0.0)
        }
    }

    private fun names(element: Element) = element.className() + " " + element.id()

    /** Which part of the text is links. Links inside the page count less, because contents tables have them. */
    private fun linkShare(element: Element): Double {
        val length = element.text().length
        if (length == 0) return 0.0
        return abs(element.select("a").sumOf { it.text().length * (if (it.attr("href").startsWith('#')) 0.3 else 1.0) }) / length
    }

    private companion object {
        val ATTEMPTS = listOf(Rules(true, true, true), Rules(false, true, true), Rules(false, false, true), Rules(false, false, false))
        const val ENOUGH_TEXT = 500
        const val MIN_PARAGRAPH = 25
        const val MAX_LEVELS = 5
        const val MAX_NOTE_MARK = 9
        const val MAX_LABEL = 60

        const val NEVER_TEXT = "script, style, noscript, template, iframe, canvas, svg, link, input, button, select, textarea, nav, dialog, menu, object, embed"
        const val CONTAINERS = "div, section, article, main, td, header, center, figure"
        const val SCORED = "p, pre, td, section, h2, h3, h4, h5, h6"
        const val COMMAS = ",،﹐︐⸁⸴⸲，、"
        val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
        val BLOCKS = HEADINGS + setOf(
            "p", "div", "section", "article", "aside", "header", "footer", "main", "figure", "figcaption", "blockquote", "pre", "ol", "ul", "li", "dl",
            "dt", "dd", "table", "tbody", "thead", "tfoot", "tr", "td", "th", "caption", "hr", "address", "center", "form", "fieldset", "details", "summary",
        )
        val CLUTTER_ROLES = setOf("menu", "menubar", "complementary", "navigation", "alert", "alertdialog", "dialog", "search", "toolbar")
        val SENTENCE_END = Regex("""\.( |$)""")

        /** Names that sites give to things around an article. */
        val UNLIKELY = Regex(
            """-ad-|\bads?\b|advert|adsense|banner|breadcrumb|combx|comment|community|consent|cookie|cover-wrap|disqus|disclaimer|editsection|extra|footer|gdpr|hatnote|header|legends|menu|modal|newsletter|noprint|outbrain|pager|pagination|paywall|popup|promo|related|remark|replies|rss|shoutbox|sidebar|skyscraper|social|sponsor|subscribe|supplemental|taboola|toolbar|yom-remote""",
            RegexOption.IGNORE_CASE,
        )
        val LIKELY = Regex("""\band\b|article|body|column|content|main|shadow|story|entry""", RegexOption.IGNORE_CASE)
        val GOOD_NAME = Regex("""article|blog|body|content|entry|hentry|h-entry|main|page|post|story|text""", RegexOption.IGNORE_CASE)
        val BAD_NAME = Regex(
            """-ad-|\bads?\b|hidden|\bhid\b|banner|combx|comment|com-|contact|footer|gdpr|masthead|media-credit|meta|navbox|newsletter|outbrain|promo|related|reflist|scroll|share|shoutbox|shopping|sidebar|skyscraper|sponsor|subscribe|taboola|tags\b|widget""",
            RegexOption.IGNORE_CASE,
        )
        val SHARING = Regex("""(\b|_)(share|sharing|sharedaddy|social)(\b|_)""", RegexOption.IGNORE_CASE)

        /** Short lines that belong to the page and not to the article. */
        val LABEL = Regex(
            """(advertisement|advertising|ad|ads|anzeige|publicidad|publicité|sponsored( content)?|story continues below( advertisement)?|continue reading( the main story)?|skip (ad|advertisement|to main content)|loading\W*|share( this)?( (article|story|post))?|read more\W*|related( (articles|stories|posts|topics))?|sign up( (now|for our newsletter))?|subscribe( now)?|follow us\W*|print|email|comments?|leave a comment|recommended( for you)?)\W*""",
            RegexOption.IGNORE_CASE,
        )
    }
}
