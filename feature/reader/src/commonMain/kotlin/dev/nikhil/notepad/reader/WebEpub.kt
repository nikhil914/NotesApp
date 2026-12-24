package dev.nikhil.notepad.reader

/** One entry of the contents table. [anchor] is the id of the element where it starts, or null for the top of the page. */
internal class EpubChapter(val title: String, val depth: Int, val page: Int, val anchor: String? = null)

/** @property name file name inside the book, such as `1.jpg`. */
internal class EpubPicture(val name: String, val type: PictureType, val bytes: ByteArray)

internal enum class PictureType(val mimeType: String, val extension: String) {
    Jpeg("image/jpeg", "jpg"), Png("image/png", "png"), Gif("image/gif", "gif"), WebP("image/webp", "webp");

    companion object {
        /** Looks at the picture itself, because sites often name another type than they send. */
        fun of(bytes: ByteArray): PictureType? = when {
            bytes.size < 12 -> null
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> Jpeg
            bytes.decodeToString(1, 4) == "PNG" -> Png
            bytes.decodeToString(0, 3) == "GIF" -> Gif
            bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP" -> WebP
            else -> null
        }
    }
}

/**
 * Makes an EPUB 3 book, which other reading apps can open too.
 *
 * @param address where the text comes from.
 * @param pages the content of each page's body, as XHTML.
 * @param modified date and time in UTC, such as `2026-01-31T12:00:00Z`.
 */
internal fun writeEpub(
    title: String,
    author: String?,
    language: String?,
    address: String,
    modified: String,
    pages: List<String>,
    chapters: List<EpubChapter>,
    pictures: List<EpubPicture>,
): ByteArray {
    val tag = language ?: "und"
    fun page(title: String, body: String) = """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="$tag" lang="$tag">
<head><title>${escaped(title)}</title></head>
<body>
$body
</body>
</html>
"""
    val items = pages.indices.map { """<item id="page$it" href="page$it.xhtml" media-type="application/xhtml+xml"/>""" } +
        pictures.mapIndexed { index, picture -> """<item id="picture$index" href="images/${picture.name}" media-type="${picture.type.mimeType}"/>""" }
    val opf = """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="id">$WEB_IDENTIFIER${escaped(address)}</dc:identifier>
<dc:title>${escaped(title)}</dc:title>
<dc:language>$tag</dc:language>
<dc:source>${escaped(address)}</dc:source>
${author?.let { "<dc:creator>${escaped(it)}</dc:creator>" }.orEmpty()}
<meta property="dcterms:modified">$modified</meta>
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
${items.joinToString("\n")}
</manifest>
<spine>${pages.indices.joinToString("") { """<itemref idref="page$it"/>""" }}</spine>
</package>
"""
    val zip = ZipWriter()
    // The standard wants this file to be the first one.
    zip.add("mimetype", "application/epub+zip".encodeToByteArray())
    zip.add("META-INF/container.xml", CONTAINER.encodeToByteArray())
    zip.add("book/content.opf", opf.encodeToByteArray())
    zip.add("book/nav.xhtml", page(title, """<nav epub:type="toc">${contents(chapters)}</nav>""").encodeToByteArray())
    pages.forEachIndexed { index, body -> zip.add("book/page$index.xhtml", page(title, body).encodeToByteArray()) }
    pictures.forEach { zip.add("book/images/${it.name}", it.bytes) }
    return zip.finish()
}

/** Marks the identifier of books that were made from a web address, so the reader knows them again when the page has changed. */
internal const val WEB_IDENTIFIER = "web:"

private const val CONTAINER = """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
<rootfiles><rootfile full-path="book/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>
"""

/** Nested lists. Each step down goes only one level, as lists do. */
private fun contents(chapters: List<EpubChapter>): String = buildString {
    var level = -1
    for (chapter in chapters) {
        val depth = chapter.depth.coerceIn(0, level + 1)
        if (depth > level) append("<ol>") else append("</li>" + "</ol></li>".repeat(level - depth))
        level = depth
        append("""<li><a href="page${chapter.page}.xhtml${chapter.anchor?.let { "#$it" }.orEmpty()}">${escaped(chapter.title)}</a>""")
    }
    append("</li></ol>".repeat(level + 1))
}

/** Also drops control characters, which XML does not allow. */
internal fun escaped(text: String): String = buildString(text.length) {
    for (char in text) when {
        char == '&' -> append("&amp;")
        char == '<' -> append("&lt;")
        char == '>' -> append("&gt;")
        char == '"' -> append("&quot;")
        char < ' ' && char != '\n' && char != '\t' -> Unit
        else -> append(char)
    }
}
