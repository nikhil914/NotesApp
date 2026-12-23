package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode

/**
 * Turns the body of a book page into blocks of plain text.
 *
 * Book styling is dropped on purpose: the reader's own font, margins and theme apply to every book.
 *
 * @param resolve turns a link in the page into a path inside the book.
 * @param onAnchor told the block index at which each element id starts.
 */
internal class HtmlBlocks(
    private val resolve: (String) -> String,
    private val onAnchor: (id: String, block: Int) -> Unit = { _, _ -> },
) {
    private val blocks = ArrayList<Block>()
    private val text = StringBuilder()
    private val spans = ArrayList<TextSpan>()
    private var pendingSpace = false

    fun convert(body: Element): List<Block> {
        walk(body, Context())
        flush(Context())
        return blocks
    }

    private data class Context(
        val headingLevel: Int = 0,
        val kind: ParagraphKind = ParagraphKind.Body,
        val marker: String = "",
    )

    private fun walk(parent: Element, context: Context) {
        for (node in parent.childNodes()) visit(node, context)
    }

    private fun visit(node: Node, context: Context) {
        if (node is TextNode) return append(node.getWholeText(), context)
        if (node !is Element) return
        val tag = node.tagName().lowercase().substringAfter(':')
        if (tag in SKIPPED || node.hasAttr("hidden") || isNoteMark(tag, node)) return
        val isBlock = tag in BLOCKS
        if (isBlock) flush(context)
        node.id().takeIf { it.isNotEmpty() }?.let { onAnchor(it, blocks.size) }
        when (tag) {
            "br" -> append("\n", context.copy(kind = ParagraphKind.Preformatted))
            "hr" -> blocks += Block.Divider
            "img" -> image(node.attr("src"), node.attr("alt"), context)
            "image" -> image(node.attr("xlink:href").ifEmpty { node.attr("href") }, "", context)
            "b", "strong" -> styled(SpanKind.Bold, node, context)
            "i", "em", "cite", "dfn" -> styled(SpanKind.Italic, node, context)
            "td", "th" -> {
                walk(node, context)
                pendingSpace = true
            }
            "ol", "ul" -> list(node, context, ordered = tag == "ol")
            else -> {
                val inner = when {
                    tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6' -> context.copy(headingLevel = tag[1] - '0')
                    tag == "blockquote" -> context.copy(kind = ParagraphKind.Quote)
                    tag == "pre" -> context.copy(kind = ParagraphKind.Preformatted)
                    else -> context
                }
                walk(node, inner)
                if (isBlock) flush(inner)
            }
        }
    }

    /** The small number that points to a note. Links do not work here, and read aloud it would sound like part of the sentence. */
    private fun isNoteMark(tag: String, node: Element): Boolean = when (tag) {
        "a" -> "noteref" in node.attr("epub:type") || node.attr("role") == "doc-noteref"
        "sup" -> node.selectFirst("a") != null && node.text().trim(*NOTE_MARKS).isEmpty()
        else -> false
    }

    private fun list(list: Element, context: Context, ordered: Boolean) {
        var number = list.attr("start").toIntOrNull() ?: 1
        for (item in list.children()) {
            val marker = if (ordered) "${number++}. " else "• "
            flush(context)
            val inner = context.copy(kind = ParagraphKind.ListItem, marker = marker)
            item.id().takeIf { it.isNotEmpty() }?.let { onAnchor(it, blocks.size) }
            text.append(marker)
            walk(item, inner)
            flush(inner)
            text.clear()
        }
    }

    private fun styled(style: SpanKind, node: Element, context: Context) {
        if (pendingSpace && text.isNotEmpty()) text.append(' ')
        pendingSpace = false
        val start = text.length
        walk(node, context)
        if (text.length > start) spans += TextSpan(start, text.length, style)
    }

    private fun image(source: String, description: String, context: Context) {
        if (source.isEmpty() || source.startsWith("data:")) return
        flush(context)
        blocks += Block.Image(resolve(source), description.trim().ifEmpty { null })
    }

    private fun append(raw: String, context: Context) {
        if (context.kind == ParagraphKind.Preformatted) {
            pendingSpace = false
            text.append(raw)
            return
        }
        for (char in raw) {
            if (char in INVISIBLE) continue
            if (char.isWhitespace() && char != NO_BREAK_SPACE) {
                pendingSpace = true
            } else {
                if (pendingSpace && text.isNotEmpty() && text.last() != '\n' && text.last() != ' ') text.append(' ')
                pendingSpace = false
                text.append(char)
            }
        }
    }

    private fun flush(context: Context) {
        val end = text.trimEnd().length
        val start = text.length - text.trimStart().length
        pendingSpace = false
        // The text of a list item may sit in a paragraph of its own, so its marker waits for it.
        if (context.marker.isNotEmpty() && text.toString() == context.marker) return
        if (end > start) {
            val content = text.substring(start, end)
            val kept = spans.mapNotNull { span ->
                val from = (span.start - start).coerceIn(0, content.length)
                val to = (span.end - start).coerceIn(0, content.length)
                if (from < to) TextSpan(from, to, span.style) else null
            }
            blocks += when {
                context.headingLevel > 0 -> Block.Heading(content.replace('\n', ' '), context.headingLevel)
                content.none { it.isLetterOrDigit() } && content.length <= MAX_ORNAMENT -> Block.Divider
                else -> Block.Paragraph(content, kept, context.kind)
            }
        }
        text.clear()
        spans.clear()
    }

    private companion object {
        const val NO_BREAK_SPACE = '\u00A0'
        /** Longest run of symbols, such as "* * *", that counts as a scene break. */
        const val MAX_ORNAMENT = 12
        val NOTE_MARKS = "0123456789*†‡§[]() ".toCharArray()
        val INVISIBLE = charArrayOf('\u00AD', '\u200B', '\uFEFF')
        val SKIPPED = setOf("head", "script", "style", "template", "audio", "video", "iframe", "rt", "rp", "math")
        val BLOCKS = setOf(
            "p", "div", "section", "article", "aside", "header", "footer", "main", "nav", "figure", "figcaption", "blockquote",
            "pre", "h1", "h2", "h3", "h4", "h5", "h6", "ol", "ul", "li", "dl", "dt", "dd", "table", "tr", "hr", "address", "center",
        )
    }
}
