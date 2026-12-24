package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Document
import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.parser.Parser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.openZip

/**
 * EPUB 2 and 3 books.
 *
 * Many real books break the standard, so everything except the reading order is optional here: a
 * missing contents table, title or picture never stops a book from opening.
 */
class EpubFormat(
    private val fileSystem: FileSystem,
    private val work: WorkFolder,
    private val dispatcher: CoroutineDispatcher,
) : BookFormat {

    override fun accepts(fileName: String, bytes: ByteArray): Boolean {
        val isZip = bytes.size > 60 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        if (!isZip) return fileName.endsWith(".epub", ignoreCase = true)
        // The standard puts this at a fixed place, so books are found even under another name.
        return fileName.endsWith(".epub", ignoreCase = true) || bytes.decodeToString(30, 58) == "mimetypeapplication/epub+zip"
    }

    override suspend fun lastOpened(): ByteArray? = withContext(dispatcher) { work.load(EXTENSION) }

    override suspend fun open(fileName: String, bytes: ByteArray): Book = withContext(dispatcher) {
        try {
            EpubBook(EpubArchive(fileSystem.openZip(work.save(EXTENSION, bytes))), fileName.substringBeforeLast('.'), dispatcher)
        } catch (error: CancellationException) {
            throw error
        } catch (error: BookFormatException) {
            throw error
        } catch (error: Exception) {
            throw BookFormatException("$fileName is damaged or not an EPUB book.", error)
        }
    }

    private companion object {
        const val EXTENSION = "epub"
    }
}

/** Finds files the way lenient readers do: links may be escaped, or differ in upper and lower case. */
internal class EpubArchive(private val zip: FileSystem) {
    private val names: Map<String, Path> by lazy {
        zip.listRecursively("/".toPath()).filter { zip.metadataOrNull(it)?.isRegularFile == true }.associateBy { it.toString().lowercase() }
    }

    val paths: List<String> get() = names.values.map { it.toString().removePrefix("/") }

    fun bytes(path: String): ByteArray? {
        val file = names["/" + path.lowercase()] ?: names["/" + decodePercent(path).lowercase()] ?: return null
        return try {
            zip.read(file) { readByteArray() }
        } catch (_: IOException) {
            null
        }
    }

    fun size(path: String): Long = (names["/" + path.lowercase()] ?: names["/" + decodePercent(path).lowercase()])?.let { zip.metadataOrNull(it)?.size } ?: 0

    fun xml(path: String): Document? = bytes(path)?.let { Ksoup.parse(text(it), Parser.xmlParser()) }

    fun html(path: String): Document? = bytes(path)?.let { Ksoup.parse(selfClosed(text(it))) }

    private fun text(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> utf16(bytes, low = 0)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> utf16(bytes, low = 1)
        else -> bytes.decodeToString().removePrefix("\uFEFF")
    }

    private fun utf16(bytes: ByteArray, low: Int) = buildString {
        for (index in 2 until bytes.size - 1 step 2) {
            append(((bytes[index + low].toInt() and 0xFF) or ((bytes[index + 1 - low].toInt() and 0xFF) shl 8)).toChar())
        }
    }

}

internal class EpubBook(private val archive: EpubArchive, fallbackTitle: String, private val dispatcher: CoroutineDispatcher) : Book {

    override val title: String
    override val authors: List<String>
    override val language: String?
    override val webAddress: String?
    private val content: PagedHtml
    override val chapters: List<ChapterInfo> get() = content.chapters

    init {
        checkProtection()
        val packagePath = archive.xml("META-INF/container.xml")?.all("rootfile")?.firstOrNull()?.attr("full-path")?.takeIf { it.isNotEmpty() }
            ?: archive.paths.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
            ?: throw BookFormatException("$fallbackTitle is not an EPUB book.")
        val opf = archive.xml(packagePath) ?: throw BookFormatException("$fallbackTitle is damaged.")
        title = opf.all("title").firstOrNull()?.text()?.trim()?.ifEmpty { null } ?: fallbackTitle
        authors = opf.all("creator").map { it.text().trim() }.filter { it.isNotEmpty() }
        language = opf.all("language").firstOrNull()?.text()?.trim()?.takeUnless { it.isEmpty() || it == "und" }
        webAddress = opf.all("identifier").map { it.text().trim() }.firstOrNull { it.startsWith(WEB_IDENTIFIER) }?.removePrefix(WEB_IDENTIFIER)

        val items = opf.all("item").associateBy { it.attr("id") }
        val spine = opf.all("itemref").filter { it.attr("linear") != "no" }
            .mapNotNull { items[it.attr("idref")] }
            .map { resolvePath(packagePath, it.attr("href")) }
            .filter { archive.size(it) > 0 }
        if (spine.isEmpty()) throw BookFormatException("$title has no readable pages.")
        content = PagedHtml(spine, contents(opf, items, packagePath), archive::size, archive::html, ::resolvePath)
    }

    override suspend fun chapter(index: Int): Chapter = withContext(dispatcher) { content.chapter(index) }

    override suspend fun image(path: String): ByteArray? = withContext(dispatcher) { archive.bytes(path) }

    /** Scrambled fonts are common and harmless, because the reader uses its own fonts. */
    private fun checkProtection() {
        val scrambled = archive.xml("META-INF/encryption.xml")?.all("EncryptionMethod").orEmpty()
        if (archive.bytes("META-INF/rights.xml") != null || scrambled.any { it.attr("Algorithm") !in FONT_SCRAMBLING }) {
            throw BookFormatException("This book is copy protected and can only be opened in the store's own app.")
        }
    }

    private fun contents(opf: Document, items: Map<String, Element>, packagePath: String): List<TocEntry> {
        val nav = items.values.firstOrNull { "nav" in it.attr("properties").split(' ') }
        if (nav != null) {
            val path = resolvePath(packagePath, nav.attr("href"))
            val list = archive.xml(path)?.all("nav")?.let { all -> all.firstOrNull { it.attr("epub:type") == "toc" } ?: all.firstOrNull() }
                ?.children()?.firstOrNull { it.tagName().endsWith("ol") }
            val entries = ArrayList<TocEntry>()
            if (list != null) readNav(list, 0, path, entries)
            if (entries.isNotEmpty()) return entries
        }
        val ncx = items[opf.all("spine").firstOrNull()?.attr("toc")] ?: items.values.firstOrNull { it.attr("media-type") == "application/x-dtbncx+xml" }
        val path = resolvePath(packagePath, ncx?.attr("href") ?: return emptyList())
        val entries = ArrayList<TocEntry>()
        archive.xml(path)?.all("navMap")?.firstOrNull()?.let { readNcx(it, 0, path, entries) }
        return entries
    }

    private fun readNav(list: Element, depth: Int, path: String, out: MutableList<TocEntry>) {
        for (item in list.children()) {
            val children = item.children()
            children.firstOrNull { it.tagName().endsWith("a") }?.let { addEntry(it.text(), it.attr("href"), depth, path, out) }
            children.firstOrNull { it.tagName().endsWith("ol") }?.let { readNav(it, depth + 1, path, out) }
        }
    }

    private fun readNcx(parent: Element, depth: Int, path: String, out: MutableList<TocEntry>) {
        for (point in parent.children().filter { it.tagName().endsWith("navPoint", ignoreCase = true) }) {
            val label = point.children().firstOrNull { it.tagName().endsWith("navLabel", ignoreCase = true) }?.text().orEmpty()
            val target = point.children().firstOrNull { it.tagName().endsWith("content", ignoreCase = true) }?.attr("src").orEmpty()
            addEntry(label, target, depth, path, out)
            readNcx(point, depth + 1, path, out)
        }
    }

    private fun addEntry(title: String, link: String, depth: Int, path: String, out: MutableList<TocEntry>) {
        if (link.isEmpty()) return
        val target = if (link.startsWith('#')) path else resolvePath(path, link)
        out += TocEntry(title.trim().ifEmpty { "Untitled" }, depth, target, link.substringAfter('#', "").ifEmpty { null })
    }

    private companion object {
        val FONT_SCRAMBLING = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")
    }
}

/** Finds elements by name, whatever prefix the file uses for the namespace. */
private fun Element.all(name: String): List<Element> =
    getAllElements().filter { it.tagName().substringAfter(':').equals(name, ignoreCase = true) }

/** Turns [link], found in [base], into a path from the top of the archive. */
internal fun resolvePath(base: String, link: String): String {
    val target = decodePercent(link.substringBefore('#').substringBefore('?'))
    val parts = if (target.startsWith('/')) ArrayList() else ArrayList(base.split('/').dropLast(1))
    for (part in target.split('/')) when (part) {
        "", "." -> Unit
        ".." -> parts.removeLastOrNull()
        else -> parts += part
    }
    return parts.joinToString("/")
}

internal fun decodePercent(path: String): String {
    if ('%' !in path) return path
    val bytes = ArrayList<Byte>(path.length)
    var index = 0
    while (index < path.length) {
        val code = if (path[index] == '%') path.substring(index + 1, minOf(index + 3, path.length)).toIntOrNull(16) else null
        if (code != null) {
            bytes += code.toByte()
            index += 3
        } else {
            val end = if (path[index].isHighSurrogate() && index + 1 < path.length) index + 2 else index + 1
            path.substring(index, end).encodeToByteArray().forEach { bytes += it }
            index = end
        }
    }
    return bytes.toByteArray().decodeToString()
}
