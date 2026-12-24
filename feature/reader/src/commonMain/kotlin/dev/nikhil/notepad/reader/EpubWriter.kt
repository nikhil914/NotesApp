package dev.nikhil.notepad.reader

import okio.Buffer

/** Writes a book as an EPUB 3 file. Takes any [Book], so a book of another format can be saved as one too. */
object EpubWriter {

    /**
     * @param id tells this book apart from others.
     * @param modifiedAt in UTC, such as `2026-01-31T08:00:00Z`.
     * @param chapter gives the text of each chapter, which may differ from the one in [book].
     * @throws BookFormatException when the file would not fit into memory, as with a long scanned book.
     */
    suspend fun write(book: Book, id: String, modifiedAt: String, chapter: suspend (index: Int) -> Chapter): ByteArray {
        val zip = StoredZip()
        // Readers recognize the format by this file, which has to be the first one.
        zip.add("mimetype", "application/epub+zip")
        zip.add("META-INF/container.xml", CONTAINER)
        val pictures = LinkedHashMap<String, Picture?>()
        for (index in book.chapters.indices) {
            val blocks = chapter(index).blocks
            for (path in blocks.filterIsInstance<Block.Image>().map { it.path }) {
                if (path in pictures) continue
                val bytes = book.image(path)
                val type = bytes?.let(::pictureType)
                pictures[path] = if (type == null) null else Picture("images/${pictures.size + 1}.${type.first}", type.second).also { zip.add("OEBPS/${it.name}", bytes) }
            }
            if (zip.size > MAX_SIZE) throw BookFormatException("This book has too many pictures to save it as EPUB.")
            zip.add("OEBPS/${page(index)}", html(book, book.chapters[index].title, blocks.joinToString("\n") { element(it, pictures) }))
        }
        zip.add("OEBPS/nav.xhtml", html(book, "Contents", """<nav epub:type="toc">${contents(book.chapters)}</nav>"""))
        zip.add("OEBPS/book.opf", packageFile(book, id, modifiedAt, pictures.values.filterNotNull()))
        return zip.finish()
    }

    private class Picture(val name: String, val type: String)

    private fun page(index: Int) = "chapter${index + 1}.xhtml"

    private fun html(book: Book, title: String, body: String): String {
        val language = book.language?.let { """ xml:lang="${escaped(it)}"""" }.orEmpty()
        return """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"$language>
<head><title>${escaped(title)}</title></head>
<body>
$body
</body>
</html>
"""
    }

    private fun element(block: Block, pictures: Map<String, Picture?>): String = when (block) {
        is Block.Heading -> if (block.text.isEmpty()) "" else "h${block.level.coerceIn(1, 6)}".let { "<$it>${lines(block.text)}</$it>" }
        is Block.Paragraph -> {
            val text = styled(block)
            when {
                block.text.isEmpty() -> ""
                block.kind == ParagraphKind.Quote -> "<blockquote><p>$text</p></blockquote>"
                block.kind == ParagraphKind.Preformatted -> "<pre>$text</pre>"
                else -> "<p>$text</p>"
            }
        }
        is Block.Image -> pictures[block.path]?.let { """<p><img src="${it.name}" alt="${escaped(block.description.orEmpty())}"/></p>""" }.orEmpty()
        Block.Divider -> "<hr/>"
    }

    /** Styles may overlap, so every piece between two changes of style gets tags of its own. */
    private fun styled(paragraph: Block.Paragraph): String {
        val isPreformatted = paragraph.kind == ParagraphKind.Preformatted
        val text = paragraph.text
        val cuts = (paragraph.spans.flatMap { listOf(it.start, it.end) } + listOf(0, text.length)).filter { it in 0..text.length }.distinct().sorted()
        return cuts.zipWithNext().joinToString("") { (start, end) ->
            val piece = text.substring(start, end).let { if (isPreformatted) escaped(it) else lines(it) }
            val styles = paragraph.spans.filter { it.start <= start && it.end >= end }.map { it.style }.toSet()
            val italic = if (SpanKind.Italic in styles) "<em>$piece</em>" else piece
            if (SpanKind.Bold in styles) "<strong>$italic</strong>" else italic
        }
    }

    private fun lines(text: String) = escaped(text).replace("\n", "<br/>")

    private fun contents(chapters: List<ChapterInfo>): String = buildString {
        var depth = -1
        chapters.forEachIndexed { index, chapter ->
            // An entry can only be one level below the one before it.
            val next = chapter.depth.coerceIn(0, depth + 1)
            if (next > depth) append("<ol>") else repeat(depth - next) { append("</li></ol>") }.also { append("</li>") }
            depth = next
            append("""<li><a href="${page(index)}">${escaped(chapter.title)}</a>""")
        }
        repeat(depth + 1) { append("</li></ol>") }
    }

    private fun packageFile(book: Book, id: String, modifiedAt: String, pictures: List<Picture>): String {
        val pages = book.chapters.indices
        val creators = book.authors.joinToString("") { "<dc:creator>${escaped(it)}</dc:creator>" }
        val items = pages.joinToString("\n") { """<item id="c$it" href="${page(it)}" media-type="application/xhtml+xml"/>""" }
        val images = pictures.withIndex().joinToString("\n") { (index, picture) -> """<item id="i$index" href="${picture.name}" media-type="${picture.type}"/>""" }
        return """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="id">${escaped(id)}</dc:identifier><dc:title>${escaped(book.title.ifBlank { "Untitled" })}</dc:title>
<dc:language>${escaped(book.language ?: "und")}</dc:language>$creators
<meta property="dcterms:modified">${escaped(modifiedAt)}</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
$items
$images
</manifest>
<spine>${pages.joinToString("") { """<itemref idref="c$it"/>""" }}</spine>
</package>
"""
    }

    private fun pictureType(bytes: ByteArray): Pair<String, String>? = when {
        bytes.startsWith("\u00FF\u00D8\u00FF") -> "jpg" to "image/jpeg"
        bytes.startsWith("\u0089PNG") -> "png" to "image/png"
        bytes.startsWith("GIF8") -> "gif" to "image/gif"
        bytes.startsWith("RIFF") -> "webp" to "image/webp"
        "<svg" in bytes.decodeToString(0, minOf(bytes.size, 1_000)) -> "svg" to "image/svg+xml"
        else -> null
    }

    private fun escaped(text: String) = buildString(text.length) {
        for (char in text) when {
            char == '&' -> append("&amp;")
            char == '<' -> append("&lt;")
            char == '>' -> append("&gt;")
            char == '"' -> append("&quot;")
            // XML has no way to write these.
            char < ' ' && char != '\n' && char != '\t' || char == '\uFFFE' || char == '\uFFFF' -> Unit
            else -> append(char)
        }
    }

    private const val MAX_SIZE = 64L * 1024 * 1024
    private const val CONTAINER = """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="OEBPS/book.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>
"""
}

/** A ZIP file without compression. Pictures, the bulk of a book, are compressed already. */
private class StoredZip {
    private val content = Buffer()
    private val directory = Buffer()
    private var count = 0
    val size: Long get() = content.size

    fun add(name: String, text: String) = add(name, text.encodeToByteArray())

    fun add(name: String, bytes: ByteArray) {
        val offset = content.size.toInt()
        val path = name.encodeToByteArray()
        val checksum = crc32(bytes)
        fun Buffer.writeEntry() {
            writeShortLe(VERSION).writeShortLe(UTF8_NAMES).writeShortLe(0)
            writeShortLe(0).writeShortLe(FIRST_DATE)
            writeIntLe(checksum).writeIntLe(bytes.size).writeIntLe(bytes.size)
            writeShortLe(path.size).writeShortLe(0)
        }
        content.writeIntLe(0x04034b50).writeEntry()
        content.write(path).write(bytes)
        directory.writeIntLe(0x02014b50).writeShortLe(VERSION).writeEntry()
        directory.writeShortLe(0).writeShortLe(0).writeShortLe(0).writeIntLe(0).writeIntLe(offset).write(path)
        count++
    }

    fun finish(): ByteArray {
        val offset = content.size.toInt()
        val size = directory.size.toInt()
        content.writeAll(directory)
        content.writeIntLe(0x06054b50).writeShortLe(0).writeShortLe(0).writeShortLe(count).writeShortLe(count)
        content.writeIntLe(size).writeIntLe(offset).writeShortLe(0)
        return content.readByteArray()
    }

    private fun crc32(bytes: ByteArray): Int {
        var value = -1
        for (byte in bytes) value = TABLE[(value xor byte.toInt()) and 0xFF] xor (value ushr 8)
        return value.inv()
    }

    private companion object {
        const val VERSION = 20
        const val UTF8_NAMES = 0x0800
        /** 1 January 1980, where the dates of ZIP files begin. */
        const val FIRST_DATE = 0x21
        val TABLE = IntArray(256) { index ->
            (0 until 8).fold(index) { value, _ -> if (value and 1 != 0) (value ushr 1) xor 0xEDB88320.toInt() else value ushr 1 }
        }
    }
}
