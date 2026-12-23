package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.parser.Parser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Kindle books without copy protection: MOBI, PRC, AZW and AZW3. */
class MobiFormat(private val work: WorkFolder, private val dispatcher: CoroutineDispatcher) : BookFormat {

    override fun accepts(fileName: String, bytes: ByteArray): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in EXTENSIONS || bytes.startsWith(MOBI, PalmDatabase.TYPE) || bytes.startsWith(PLAIN, PalmDatabase.TYPE)

    override suspend fun lastOpened(): ByteArray? = withContext(dispatcher) { work.load(EXTENSION) }

    override suspend fun open(fileName: String, bytes: ByteArray): Book = withContext(dispatcher) {
        if (NEWER_KINDLE.any { bytes.startsWith(it) }) {
            throw BookFormatException("$fileName is in Amazon's newer Kindle format, which only Kindle apps can open.")
        }
        try {
            open(fileName.substringBeforeLast('.'), PalmDatabase(bytes)).also { work.save(EXTENSION, bytes) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: BookFormatException) {
            throw error
        } catch (error: Exception) {
            throw BookFormatException("$fileName is damaged or not a Kindle book.", error)
        }
    }

    private fun open(name: String, database: PalmDatabase): Book {
        val header = MobiHeader(database, 0)
        if (header.isProtected) throw BookFormatException("This book is copy protected and can only be opened in the store's own app.")
        if (!header.hasMobiPart) {
            val text = windows1252(MobiText(database, header).load())
            if (!text.take(HTML_AREA).contains("<html", ignoreCase = true)) return TextBook(name, text)
        }
        // Many files hold the book twice, for old and for new Kindles. The new version keeps more of the book.
        val newer = header.newerVersion?.let { MobiHeader(database, it) }?.takeIf { it.hasMobiPart && it.version >= 8 }
        val best = newer ?: header
        val text = MobiText(database, best).load()
        val content = if (best.version >= 8) KindlePages(database, best, text) else MobiPages(database, best, text)
        return MobiBook(database, best, firstPicture = header.firstPicture, content, name, dispatcher)
    }

    private companion object {
        const val EXTENSION = "mobi"
        const val MOBI = "BOOKMOBI"
        const val PLAIN = "TEXtREAd"
        const val HTML_AREA = 1_000
        val EXTENSIONS = setOf("mobi", "azw", "azw3", "prc")
        val NEWER_KINDLE = listOf("TPZ", "CONT", "\u00EADRMION")
    }
}

private class MobiBook(
    private val database: PalmDatabase,
    header: MobiHeader,
    private val firstPicture: Int,
    source: MobiSource,
    fallbackTitle: String,
    private val dispatcher: CoroutineDispatcher,
) : Book {
    private val content = PagedHtml(source.pages, source.contents, source::size, source::html) { _, link -> pictureNumber(link)?.toString().orEmpty() }

    override val title = header.title?.let { Parser.unescapeEntities(it, false) } ?: fallbackTitle
    override val authors = header.authors.map { Parser.unescapeEntities(it, false) }
    override val language = header.language
    override val chapters get() = content.chapters

    override suspend fun chapter(index: Int): Chapter = withContext(dispatcher) { content.chapter(index) }

    override suspend fun image(path: String): ByteArray? = withContext(dispatcher) {
        path.toIntOrNull()?.let { database.recordOrNull(firstPicture + it - 1) }
    }

    /** Old books count pictures in decimal, new ones in base 32. */
    private fun pictureNumber(link: String): Int? =
        if (link.startsWith(EMBEDDED)) link.removePrefix(EMBEDDED).substringBefore('?').toIntOrNull(32) else link.toIntOrNull()

    private companion object {
        const val EMBEDDED = "kindle:embed:"
    }
}

/** The text of a Kindle book as pages of HTML. */
private abstract class MobiSource(private val header: MobiHeader) {
    protected class Page(val bytes: ByteArray) {
        val anchors = HashMap<Int, String>()
    }

    protected abstract val parts: List<Page>
    abstract val contents: List<TocEntry>

    val pages: List<String> get() = parts.indices.map { it.toString() }

    fun size(page: String): Long = parts[page.toInt()].bytes.size.toLong()

    fun html(page: String): Document {
        val part = parts[page.toInt()]
        val html = StringBuilder()
        var from = 0
        for ((at, id) in part.anchors.entries.sortedBy { it.key }.map { it.key to it.value }) {
            html.append(header.text(part.bytes.copyOfRange(from, at))).append("<a id=\"").append(id).append("\"></a>")
            from = at
        }
        html.append(header.text(part.bytes.copyOfRange(from, part.bytes.size)))
        val document = Ksoup.parse(selfClosed(html.toString()))
        for (picture in document.select("img[recindex]")) picture.attr("src", picture.attr("recindex"))
        return document
    }

    /** Makes a place in the text findable after it was parsed. Contents tables name places by their distance from the start. */
    protected fun mark(page: Int, position: Int): String {
        val part = parts[page]
        val at = outsideTag(part.bytes, position.coerceIn(0, part.bytes.size))
        return part.anchors.getOrPut(at) { "contents-$at" }
    }

    private fun outsideTag(bytes: ByteArray, position: Int): Int {
        var at = position
        while (at > 0) {
            when (bytes[at - 1]) {
                '>'.code.toByte() -> return position
                '<'.code.toByte() -> return at - 1
            }
            at--
        }
        return position
    }

    protected fun <T> readIndex(database: PalmDatabase, start: Int?, read: (MobiIndex) -> List<T>): List<T> = try {
        start?.let { read(MobiIndex(database, header.base + it)) }.orEmpty()
    } catch (_: IndexOutOfBoundsException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    } catch (_: BookFormatException) {
        emptyList()
    }

    protected fun titleOf(index: MobiIndex, entry: MobiIndex.Entry): String =
        index.label(entry[TITLE])?.let { Parser.unescapeEntities(header.text(it), false).trim() }.orEmpty().ifEmpty { "Untitled" }

    protected companion object {
        const val POSITION = 1
        const val TITLE = 3
        const val DEPTH = 4
        const val FRAGMENT_POSITION = 6
    }
}

/** Older books: one long page with marks where a new page starts. */
private class MobiPages(database: PalmDatabase, header: MobiHeader, private val text: ByteArray) : MobiSource(header) {
    private class Place(val title: String, val depth: Int, val position: Int)

    private val starts: List<Int>
    override val parts: List<Page>
    override val contents: List<TocEntry>

    init {
        val breaks = positions("<mbp:pagebreak")
        val found = if (breaks.isEmpty()) positions("<h1") + positions("<h2") else breaks
        starts = (listOf(0) + found.sorted()).distinct()
        parts = starts.mapIndexed { index, start -> Page(text.copyOfRange(start, starts.getOrElse(index + 1) { text.size })) }
        val places = readIndex(database, header.contentsIndex) { index ->
            index.entries.mapNotNull { entry -> entry[POSITION]?.let { Place(titleOf(index, entry), entry[DEPTH] ?: 0, it) } }
        }.ifEmpty { linkedContents() }
        contents = places.sortedBy { it.position }.map { place ->
            val page = starts.indexOfLast { it <= place.position }.coerceAtLeast(0)
            TocEntry(place.title, place.depth, page.toString(), mark(page, place.position - starts[page]))
        }
    }

    /** Books without an index often still have a page of links, which the guide at the start points to. */
    private fun linkedContents(): List<Place> {
        val guide = GUIDE.find(text.decodeToString(0, minOf(text.size, GUIDE_AREA)))?.value ?: return emptyList()
        val start = FILE_POSITION.find(guide)?.groupValues?.get(1)?.toIntOrNull() ?: return emptyList()
        val page = parts.getOrNull(starts.indexOfLast { it <= start }) ?: return emptyList()
        return Ksoup.parse(selfClosed(page.bytes.decodeToString())).select("a[filepos]").mapNotNull { link ->
            val target = link.attr("filepos").toIntOrNull()?.takeIf { it in text.indices } ?: return@mapNotNull null
            link.text().trim().ifEmpty { null }?.let { Place(it, 0, target) }
        }
    }

    private fun positions(tag: String): List<Int> {
        val pattern = tag.encodeToByteArray()
        return text.indices.filter { at ->
            text[at] == pattern[0] && at + pattern.size <= text.size && pattern.indices.all { text.u8(at + it).toChar().lowercaseChar() == tag[it] }
        }
    }

    private companion object {
        const val GUIDE_AREA = 8_000
        val GUIDE = Regex("""<reference\b[^>]*type="?toc\b[^>]*>""", RegexOption.IGNORE_CASE)
        val FILE_POSITION = Regex("""filepos="?0*(\d+)""", RegexOption.IGNORE_CASE)
    }
}

/** Newer books (AZW3): page frames, and the pieces of text that belong into them. */
private class KindlePages(database: PalmDatabase, header: MobiHeader, text: ByteArray) : MobiSource(header) {
    private class Fragment(val page: Int, val start: Int)

    override val parts: List<Page>
    override val contents: List<TocEntry>

    init {
        val frames = MobiIndex(database, header.base + (header.skeletonIndex ?: throw BookFormatException("This book is damaged.")))
        val pieces = readIndex(database, header.fragmentIndex) { it.entries }
        val fragments = ArrayList<Fragment>()
        parts = frames.entries.mapIndexed { number, frame ->
            val start = frame[FRAME_PLACE] ?: 0
            val end = start + (frame[FRAME_PLACE, 1] ?: 0)
            var page = text.copyOfRange(start, end)
            var next = end
            repeat(frame[FRAME_PIECES] ?: 0) {
                val piece = pieces[fragments.size]
                val at = (piece.name.trim().toInt() - start).coerceIn(0, page.size)
                val length = piece[FRAME_PLACE, 1] ?: 0
                page = page.copyOfRange(0, at) + text.copyOfRange(next, next + length) + page.copyOfRange(at, page.size)
                next += length
                fragments += Fragment(number, at)
            }
            Page(page)
        }
        contents = readIndex(database, header.contentsIndex) { index ->
            index.entries.mapNotNull { entry ->
                val fragment = entry[FRAGMENT_POSITION]?.let(fragments::getOrNull) ?: return@mapNotNull null
                val position = fragment.start + (entry[FRAGMENT_POSITION, 1] ?: 0)
                Triple(entry, fragment.page, position) to titleOf(index, entry)
            }
        }.sortedWith(compareBy({ it.first.second }, { it.first.third })).map { (place, title) ->
            TocEntry(title, place.first[DEPTH] ?: 0, place.second.toString(), mark(place.second, place.third))
        }
    }

    private companion object {
        const val FRAME_PIECES = 1
        const val FRAME_PLACE = 6
    }
}
