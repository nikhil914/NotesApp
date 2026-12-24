package dev.nikhil.notepad.reader

import com.fleeksoft.charset.Charsets
import com.fleeksoft.charset.decodeToString
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.Node
import com.fleeksoft.ksoup.nodes.TextNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.time.Clock

/** A book file made from, or found at, [address]. */
class WebBook(val file: Path, val address: String)

/**
 * Turns web addresses into books.
 *
 * A web page becomes an EPUB file with its main text and pictures. That way it can be read without a connection, and
 * everything that works with a book works with it. An address of a book file gives that file.
 *
 * @param folder holds one folder for each address.
 * @param formats the kinds of book files that can be opened.
 */
class WebBooks(
    private val source: WebSource,
    private val fileSystem: FileSystem,
    private val folder: Path,
    private val formats: List<BookFormat>,
    private val dispatcher: CoroutineDispatcher,
) {
    /** @throws WebException when there is nothing to read at [address]. */
    suspend fun fetch(address: String): WebBook = withContext(dispatcher) {
        val reply = source.load(address, MAX_FILE_SIZE)
        val lasting = lastingAddress(reply.address)
        val name = fileName(reply)
        val book = when {
            isPage(reply) -> {
                val article = article(reply)
                    ?: throw WebException("The app found no text to read on this page. It may need an account, or build its text with scripts.")
                fromArticle(article, lasting)
            }
            formats.any { it.accepts(name, reply.bytes) } -> return@withContext save(name, reply.bytes, lasting)
            reply.contentType.orEmpty().startsWith("text/plain") -> fromText(name.substringBeforeLast('.'), decode(reply), lasting)
            else -> throw WebException("This address is neither a web page nor a book the app can open.")
        }
        save(book.first, book.second, lasting)
    }

    /** Deletes all books but those made from [addresses]. */
    suspend fun keepOnly(addresses: List<String>) = withContext(dispatcher) {
        val kept = addresses.mapTo(HashSet(), ::placeOf)
        for (place in fileSystem.listOrNull(folder).orEmpty()) {
            if (place in kept) continue
            try {
                fileSystem.deleteRecursively(place)
            } catch (_: IOException) {
                // Windows keeps files that are still open. The next call gets them.
            }
        }
    }

    private fun placeOf(address: String) = folder / address.encodeUtf8().sha256().hex().take(16)

    private fun save(name: String, bytes: ByteArray, address: String): WebBook {
        val place = placeOf(address)
        try {
            fileSystem.createDirectories(place)
            val file = place / name
            fileSystem.list(place).filter { it != file }.forEach { fileSystem.delete(it) }
            fileSystem.write(file) { write(bytes) }
            return WebBook(file, address)
        } catch (error: IOException) {
            throw WebException("Could not save the book. The device may be out of space.", error)
        }
    }

    // Pages

    /** Some page out there will always be broken in a way that nobody thought of. */
    private fun article(reply: WebReply): Article? = try {
        readArticle(decode(reply), reply.address)
    } catch (error: Exception) {
        throw WebException("The app can not make sense of this page.", error)
    }

    private suspend fun fromArticle(article: Article, address: String): Pair<String, ByteArray> {
        val pictures = pictures(article.body)
        val headings = headings(article.body)
        val byline = listOfNotNull(article.author, article.site).joinToString(", ")
        val page = "<h1>${escaped(article.title)}</h1>\n<p><i>${escaped(byline)}</i></p>\n" + XhtmlWriter(pictures).write(article.body)
        val chapters = listOf(EpubChapter(article.title, 0, 0)) + headings.map { EpubChapter(it.text(), 0, 0, it.id()) }
        return file(article.title) to writeEpub(
            article.title, article.author ?: article.site, article.language, address, now(), listOf(page), chapters, pictures.values.distinctBy { it.name },
        )
    }

    /** Long pages get a chapter for each heading. A short one is easier to read in one go. */
    private fun headings(body: Element): List<Element> {
        body.select("[id]").forEach { it.removeAttr("id") }
        if (body.text().length < LONG_PAGE) return emptyList()
        val level = listOf("h1", "h2", "h3").firstOrNull { body.select(it).size > 1 } ?: return emptyList()
        return body.select(level).filter { it.hasText() }.onEachIndexed { index, heading -> heading.attr("id", "part${index + 1}") }
    }

    private suspend fun pictures(body: Element): Map<Element, EpubPicture> = coroutineScope {
        val images = body.select("img").filterNot(::isTiny).mapNotNull { image -> pictureAddress(image)?.let { image to it } }
        val atOnce = Semaphore(PICTURES_AT_ONCE)
        val loaded = images.map { it.second }.distinct().take(MAX_PICTURES)
            .mapIndexed { index, address -> async { atOnce.withPermit { address to picture(index + 1, address) } } }
            .awaitAll().toMap()
        var room = MAX_PICTURES_SIZE
        val kept = loaded.filterValues { picture ->
            if (picture != null) room -= picture.bytes.size
            picture != null && room >= 0
        }
        images.mapNotNull { (image, address) -> kept[address]?.let { image to it } }.toMap()
    }

    /** A missing picture does not stop the page from opening. */
    private suspend fun picture(number: Int, address: String): EpubPicture? = try {
        val bytes = source.load(address, MAX_PICTURE_SIZE).bytes
        PictureType.of(bytes)?.takeIf { bytes.size > MIN_PICTURE_SIZE }?.let { EpubPicture("$number.${it.extension}", it, bytes) }
    } catch (error: CancellationException) {
        throw error
    } catch (_: WebException) {
        null
    }

    private fun isTiny(image: Element): Boolean =
        listOf("width", "height").any { name -> image.attr(name).removeSuffix("px").toIntOrNull()?.let { it < MIN_PICTURE_SIDE } == true }

    private fun pictureAddress(image: Element): String? {
        val sets = listOf(image, *image.closest("picture")?.select("source").orEmpty().toTypedArray())
            .flatMap { listOf(it.attr("srcset"), it.attr("data-srcset"), it.attr("data-lazy-srcset")) }
        val attributes = LATE_PICTURES.map(image::attr) + listOfNotNull(sets.firstNotNullOfOrNull(::bestOf)) + image.attr("src")
        val link = attributes.firstOrNull { it.isNotBlank() && !it.startsWith("data:") && !it.startsWith("blob:") && ".svg" !in it.lowercase() } ?: return null
        image.attr("src", link.trim())
        return image.absUrl("src").takeIf { it.startsWith("http") }?.let { "https://" + it.substringAfter("://") }
    }

    /** The picture of a `srcset` that is large enough for a tablet, and not larger. */
    private fun bestOf(set: String): String? {
        val choices = CHOICE.findAll(set).map { it.groupValues[1] to (it.groupValues[2].toFloatOrNull() ?: 1f) * (if (it.groupValues[3] == "x") 600 else 1) }.toList()
        return (choices.filter { it.second >= GOOD_WIDTH }.minByOrNull { it.second } ?: choices.maxByOrNull { it.second })?.first
    }

    // Text files

    private suspend fun fromText(title: String, text: String, address: String): Pair<String, ByteArray> {
        val book = TextBook(title, text.replace("\r\n", "\n"))
        val pages = book.chapters.indices.map { index ->
            book.chapter(index).blocks.joinToString("\n") { block ->
                val tag = if (block is Block.Heading) "h1" else "p"
                "<$tag>${escaped(block.text).replace("\n", "<br/>")}</$tag>"
            }
        }
        val chapters = book.chapters.mapIndexed { index, chapter -> EpubChapter(chapter.title, 0, index) }
        return file(title) to writeEpub(title, null, null, address, now(), pages, chapters, emptyList())
    }

    // Replies

    private fun isPage(reply: WebReply): Boolean {
        val type = reply.contentType.orEmpty().substringBefore(';').trim().lowercase()
        if (type == "text/html" || type == "application/xhtml+xml") return true
        val start = reply.bytes.decodeToString(0, minOf(200, reply.bytes.size)).trimStart('\uFEFF', ' ', '\n', '\r', '\t').lowercase()
        return start.startsWith("<!doctype html") || start.startsWith("<html")
    }

    private fun decode(reply: WebReply): String {
        val bytes = reply.bytes
        val declared = CHARSET.find(reply.contentType.orEmpty()) ?: CHARSET.find(bytes.decodeToString(0, minOf(CHARSET_SEARCH, bytes.size)))
        val name = when (val found = declared?.groupValues?.get(1)?.lowercase() ?: "utf-8") {
            // Browsers read these two as the Windows character set, and so do the people who make the pages.
            "iso-8859-1", "us-ascii", "latin1" -> "windows-1252"
            "gb2312" -> "gbk"
            else -> found
        }
        if (name != "utf-8" && name != "utf8") {
            try {
                return bytes.decodeToString(Charsets.forName(name))
            } catch (_: Exception) {
                // An unknown name. Most pages are UTF-8, whatever they say.
            }
        }
        return bytes.decodeToString().removePrefix("\uFEFF")
    }

    private fun fileName(reply: WebReply): String {
        val name = clean(reply.fileName ?: decodePercent(reply.address.substringAfter("://").substringAfter('/', "").substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/')))
            .ifEmpty { "Book" }
        val bytes = reply.bytes
        val extension = when {
            bytes.size < 68 -> null
            bytes.decodeToString(0, 4) == "%PDF" -> "pdf"
            bytes.decodeToString(0, 2) == "PK" && formats.any { it.accepts("", bytes) } -> "epub"
            bytes.decodeToString(60, 68) == "BOOKMOBI" -> "mobi"
            else -> null
        }
        val known = name.substringAfterLast('.', "").lowercase()
        return if (extension == null || known == extension || (extension == "mobi" && known in KINDLE)) name else "$name.$extension"
    }

    private fun file(title: String) = clean(title).ifEmpty { "Web page" } + ".epub"

    private fun clean(name: String) = name.map { if (it in "/\\:*?\"<>|" || it < ' ') ' ' else it }.joinToString("")
        .split(' ').filter { it.isNotEmpty() }.joinToString(" ").take(MAX_NAME).trim(' ', '.')

    private fun now() = Clock.System.now().toString().substringBefore('.').removeSuffix("Z") + "Z"

    private companion object {
        const val MEGABYTE = 1024L * 1024L
        const val MAX_FILE_SIZE = 60 * MEGABYTE
        const val MAX_PICTURE_SIZE = 8 * MEGABYTE
        const val MAX_PICTURES_SIZE = 40 * MEGABYTE
        const val MAX_PICTURES = 100
        const val PICTURES_AT_ONCE = 4
        const val MIN_PICTURE_SIDE = 40

        /** Smaller ones are dots that count visitors. */
        const val MIN_PICTURE_SIZE = 500
        const val GOOD_WIDTH = 1000f
        const val LONG_PAGE = 30_000
        const val MAX_NAME = 80
        const val CHARSET_SEARCH = 2048
        val KINDLE = setOf("mobi", "azw3", "azw", "prc")
        val CHARSET = Regex("""charset\s*=\s*["']?\s*([\w:.-]+)""", RegexOption.IGNORE_CASE)
        val LATE_PICTURES = listOf("data-src", "data-original", "data-lazy-src", "data-url", "data-hi-res-src")
        val CHOICE = Regex("""(\S*[^\s,])(?:\s+([\d.]+)([wx]))?\s*(?:,|$)""")
    }
}

/** Writes the content of an article as XHTML. Only tags that mean something to a reader are kept. */
private class XhtmlWriter(private val pictures: Map<Element, EpubPicture>) {
    private val out = StringBuilder()

    fun write(body: Element): String {
        children(body)
        return out.toString()
    }

    private fun children(parent: Node) = parent.childNodes().forEach(::node)

    private fun node(node: Node) {
        if (node is TextNode) out.append(escaped(node.getWholeText()))
        if (node !is Element) return
        val tag = node.tagName().lowercase()
        when {
            tag == "img" -> pictures[node]?.let { out.append("""<img src="images/${it.name}" alt="${escaped(node.attr("alt"))}"/>""") }
            tag == "br" || tag == "hr" -> out.append("<$tag/>")
            tag in KEPT -> {
                val id = node.id()
                out.append(if (id.isEmpty()) "<$tag>" else "<$tag id=\"$id\">")
                children(node)
                out.append("</$tag>")
            }
            tag in PLAIN_BLOCKS || '-' in tag -> {
                out.append("<div>")
                children(node)
                out.append("</div>")
            }
            else -> children(node)
        }
        if (tag in ENDS_LINE) out.append('\n')
    }

    private companion object {
        val KEPT = setOf(
            "p", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "blockquote", "pre", "b", "strong", "i", "em", "cite", "dfn", "code", "sub", "sup",
            "table", "tbody", "thead", "tfoot", "tr", "td", "th", "caption", "figure", "figcaption", "dl", "dt", "dd",
        )
        val PLAIN_BLOCKS = setOf("div", "section", "article", "main", "header", "address", "center", "details", "summary")
        val ENDS_LINE = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "figure", "blockquote", "pre")
    }
}
