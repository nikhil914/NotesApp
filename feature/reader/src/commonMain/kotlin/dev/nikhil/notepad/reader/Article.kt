package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a web page is about, without the rest of the page.
 *
 * @property body only the text and pictures of the article.
 * @property language BCP 47 tag, when the page names one.
 */
internal class Article(
    val title: String,
    val author: String?,
    val site: String,
    val language: String?,
    val body: Element,
)

/** Reads the article out of a page. Returns null when the page has no text to speak of. */
internal fun readArticle(html: String, address: String): Article? {
    val page = Ksoup.parse(html, address)
    val facts = PageFacts(page, address)
    val found = ArticleFinder { Ksoup.parse(html, address) }.find()
    val told = facts.text
    // Some sites build the page with scripts, but still give search engines the whole text.
    val body = if (told != null && told.length > 2 * (found?.text()?.length ?: 0)) paragraphs(told, address) else found
    if (body == null || (body.text().length < MIN_LENGTH && body.selectFirst("img") == null)) return null
    dropTitle(body, facts.title)
    return Article(facts.title, facts.author, facts.site, facts.language, body)
}

private const val MIN_LENGTH = 140

private fun paragraphs(text: String, address: String): Element {
    val page = Ksoup.parse("", address)
    val plain = if ("</p>" in text) return Ksoup.parse(text, address).body() else text
    for (line in plain.split('\n').filter { it.isNotBlank() }) page.body().appendElement("p").text(line.trim())
    return page.body()
}

/** The title goes above the text anyway, so a heading that repeats it is one too many. */
private fun dropTitle(body: Element, title: String) {
    val heading = body.select("h1, h2").firstOrNull() ?: return
    if (sameWords(heading.text(), title)) heading.remove() else if (heading.tagName() == "h1" && body.select("h1").size == 1) heading.tagName("h2")
}

private fun sameWords(one: String, other: String): Boolean {
    fun words(text: String) = text.lowercase().split(NOT_WORD).filter { it.isNotEmpty() }
    val a = words(one)
    val b = words(other)
    if (a.isEmpty() || b.isEmpty()) return false
    return a == b || 2.0 * a.toSet().intersect(b.toSet()).size / (a.toSet().size + b.toSet().size) > 0.8
}

private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

/** What the page says about itself in its head. */
private class PageFacts(private val page: Document, address: String) {
    private val described: JsonObject? = page.select("script[type=application/ld+json]").firstNotNullOfOrNull { article(parse(it.data())) }

    val site: String = meta("og:site_name") ?: address.substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.")
    val title: String = title() ?: site
    val author: String? = (names(described?.get("author")) ?: meta("author", "article:author", "parsely-author", "dc.creator") ?: byline())
        ?.trim()?.takeUnless { it.startsWith("http") || it.length > MAX_NAME || it.equals(site, ignoreCase = true) }
    val language: String? = listOf(page.selectFirst("html")?.attr("lang"), page.selectFirst("html")?.attr("xml:lang"), meta("og:locale"), meta("content-language"))
        .firstNotNullOfOrNull { it?.trim()?.replace('_', '-')?.takeIf(LANGUAGE_TAG::matches) }
    val text: String? = described?.get("articleBody").string()

    private fun meta(vararg names: String): String? = names.firstNotNullOfOrNull { name ->
        page.select("meta").firstOrNull { tag ->
            listOf("property", "name", "http-equiv", "itemprop").any { tag.attr(it).equals(name, ignoreCase = true) } && tag.attr("content").isNotBlank()
        }?.attr("content")?.trim()
    }

    private fun byline(): String? = page.selectFirst("[rel=author], [itemprop=author]")?.text()?.takeIf { it.isNotBlank() }

    /** Page titles often end with the name of the site, which the headline does not. */
    private fun title(): String? {
        val headings = page.select("h1").map { it.text().trim() }.filter { it.isNotEmpty() }
        val full = page.title().trim()
        headings.firstOrNull { it.length > 3 && full.startsWith(it) }?.let { return it }
        val named = described?.get("headline").string() ?: meta("og:title", "twitter:title", "dc.title") ?: full.ifEmpty { return headings.firstOrNull() }
        val cut = TITLE_ENDS.findAll(named).lastOrNull() ?: return named
        val start = named.substring(0, cut.range.first).trim()
        val end = named.substring(cut.range.last + 1).trim()
        return if (end.equals(site, ignoreCase = true) || (start.count { it == ' ' } >= 2 && end.count { it == ' ' } <= 3)) start else named
    }

    private fun parse(json: String): JsonElement? = try {
        Json.parseToJsonElement(json.trim())
    } catch (_: SerializationException) {
        null
    }

    private fun article(element: JsonElement?): JsonObject? = when (element) {
        is JsonArray -> element.firstNotNullOfOrNull(::article)
        is JsonObject -> element.takeIf { isArticle(it["@type"]) } ?: article(element["@graph"]) ?: article(element["mainEntity"])
        else -> null
    }

    private fun isArticle(type: JsonElement?): Boolean = when (type) {
        is JsonArray -> type.any(::isArticle)
        is JsonPrimitive -> type.content.endsWith("Article") || type.content.endsWith("Posting") || type.content == "Report"
        else -> false
    }

    private fun names(author: JsonElement?): String? = when (author) {
        is JsonArray -> author.mapNotNull(::names).joinToString(", ").ifEmpty { null }
        is JsonObject -> author["name"].string()
        else -> author.string()
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
        ?.let { if ('&' in it) Ksoup.parse(it).wholeText().trim() else it }

    private companion object {
        const val MAX_NAME = 100
        val LANGUAGE_TAG = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*")
        val TITLE_ENDS = Regex("""\s[|\-–—»:·]\s""")
    }
}
