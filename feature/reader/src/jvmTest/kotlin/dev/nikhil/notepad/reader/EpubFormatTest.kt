package dev.nikhil.notepad.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpubFormatTest {

    private val folder = Files.createTempDirectory("epub").toFile()
    private val format = EpubFormat(FileSystem.SYSTEM, WorkFolder(FileSystem.SYSTEM, folder.toOkioPath()), Dispatchers.IO)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private val container = """<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>"""

    private fun opf(items: String, spine: String, metadata: String = "<dc:title>The Storm</dc:title><dc:creator>A. Writer</dc:creator><dc:language>en-GB</dc:language>") =
        """<?xml version="1.0"?><package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata>$metadata</metadata><manifest>$items</manifest><spine toc="ncx">$spine</spine></package>"""

    private fun page(body: String) = """<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title/></head><body>$body</body></html>"""

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private val threePages = arrayOf(
        "META-INF/container.xml" to container,
        "OEBPS/text/cover.xhtml" to page("<img src='../images/My%20Cover.png' alt='Cover'/>"),
        "OEBPS/text/one.xhtml" to page("<h1>One</h1><p>It <em>was</em>\n  a <b>dark</b> night.<br/>Rain&#160;fell.<sup><a href='#n1'>1</a></sup></p><p>* * *</p><blockquote><p>So it goes.</p></blockquote>"),
        "OEBPS/text/two.xhtml" to page("<h1 id='a'>Two</h1><p>First.</p><h2 id='b'>Two and a half</h2><ol><li>Tea</li><li><p>Milk</p></li></ol>"),
        "OEBPS/images/my cover.png" to "picture",
    )
    private val items = """<item id="c" href="text/cover.xhtml"/><item id="p1" href="text/one.xhtml"/><item id="p2" href="text/two.xhtml"/>"""
    private val spine = """<itemref idref="c"/><itemref idref="p1"/><itemref idref="p2"/>"""

    @Test
    fun readsABookWithNavigation() = runTest {
        val nav = """<html xmlns:epub="x"><body><nav epub:type="toc"><ol><li><a href="text/one.xhtml">Chapter One</a></li>
            <li><a href="text/two.xhtml#a">Chapter Two</a><ol><li><a href="text/two.xhtml#b">Half</a></li></ol></li></ol></nav></body></html>"""
        val bytes = zip(*threePages, "OEBPS/book.opf" to opf("""$items<item id="n" href="nav.xhtml" properties="nav"/>""", spine), "OEBPS/nav.xhtml" to nav)
        assertTrue(format.accepts("storm.epub", bytes))
        val book = format.open("storm.epub", bytes)
        assertEquals("The Storm", book.title)
        assertEquals(listOf("A. Writer"), book.authors)
        assertEquals("en-GB", book.language)
        assertEquals(listOf("Opening pages" to 0, "Chapter One" to 0, "Chapter Two" to 0, "Half" to 1), book.chapters.map { it.title to it.depth })

        val cover = assertIs<Block.Image>(book.chapter(0).blocks.single())
        assertContentEquals("picture".encodeToByteArray(), book.image(cover.path))

        val one = book.chapter(1).blocks
        assertEquals(Block.Heading("One", 1), one[0])
        val paragraph = assertIs<Block.Paragraph>(one[1])
        assertEquals("It was a dark night.\nRain\u00A0fell.", paragraph.text)
        assertEquals(listOf("was" to SpanKind.Italic, "dark" to SpanKind.Bold), paragraph.spans.map { paragraph.text.substring(it.start, it.end) to it.style })
        assertEquals(Block.Divider, one[2])
        assertEquals(ParagraphKind.Quote, assertIs<Block.Paragraph>(one[3]).kind)

        assertEquals(listOf("Two", "First."), book.chapter(2).blocks.map { it.text })
        assertEquals(listOf("Two and a half", "1. Tea", "2. Milk"), book.chapter(3).blocks.map { it.text })
    }

    @Test
    fun readsAnOlderBookWithNcx() = runTest {
        val ncx = """<ncx><navMap><navPoint><navLabel><text>First</text></navLabel><content src="text/one.xhtml"/>
            <navPoint><navLabel><text>Second</text></navLabel><content src="text/two.xhtml"/></navPoint></navPoint></navMap></ncx>"""
        val book = format.open("old.epub", zip(*threePages, "OEBPS/book.opf" to opf("""$items<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>""", spine), "OEBPS/toc.ncx" to ncx))
        assertEquals(listOf("Opening pages" to 0, "First" to 0, "Second" to 1), book.chapters.map { it.title to it.depth })
    }

    @Test
    fun survivesMissingContentsAndBrokenPages() = runTest {
        val broken = "<html><body><h2>Loose<p>Not closed <i>at all<p>Next &nbsp; one</body>"
        val book = format.open(
            "My File.epub",
            zip("META-INF/container.xml" to container, "OEBPS/book.opf" to opf("""<item id="a" href="A.html"/><item id="gone" href="gone.html"/>""", """<itemref idref="a"/><itemref idref="gone"/><itemref idref="nobody"/>""", ""), "OEBPS/a.html" to broken),
        )
        assertEquals("My File", book.title)
        assertNull(book.language)
        assertEquals(1, book.chapters.size)
        val text = book.chapter(0).plainText
        assertTrue("Not closed at all" in text && "Next" in text)
        assertNull(book.image("nothing.png"))
    }

    @Test
    fun refusesProtectedAndDamagedBooks() = runTest {
        val encryption = """<encryption><enc:EncryptedData><enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/></enc:EncryptedData></encryption>"""
        val locked = zip(*threePages, "OEBPS/book.opf" to opf(items, spine), "META-INF/encryption.xml" to encryption)
        assertTrue("protected" in assertFailsWith<BookFormatException> { format.open("locked.epub", locked) }.message!!)
        assertFailsWith<BookFormatException> { format.open("bad.epub", "PK nonsense".encodeToByteArray()) }
        assertFailsWith<BookFormatException> { format.open("empty.epub", zip("a.txt" to "x")) }

        val fonts = encryption.replace("http://www.w3.org/2001/04/xmlenc#aes128-cbc", "http://www.idpf.org/2008/embedding")
        assertEquals(3, format.open("ok.epub", zip(*threePages, "OEBPS/book.opf" to opf(items, spine), "META-INF/encryption.xml" to fonts)).chapters.size)
    }

    @Test
    fun writesABookThatItCanReadAgain() = runTest {
        val nav = """<html xmlns:epub="x"><body><nav epub:type="toc"><ol><li><a href="text/one.xhtml">Chapter &lt;One&gt;</a></li>
            <li><a href="text/two.xhtml#a">Chapter Two</a><ol><li><a href="text/two.xhtml#b">Half</a></li></ol></li></ol></nav></body></html>"""
        val png = "\u0089PNG".map { it.code.toByte() }.toByteArray()
        val files = threePages.filterNot { it.first.endsWith(".png") }.toTypedArray()
        val opened = format.open("storm.epub", zip(*files, "OEBPS/book.opf" to opf("""$items<item id="n" href="nav.xhtml" properties="nav"/>""", spine), "OEBPS/nav.xhtml" to nav))
        val source = object : Book by opened {
            override suspend fun image(path: String) = png
        }
        val bytes = EpubWriter.write(source, "id", "2026-01-31T08:00:00Z") { index ->
            source.chapter(index).let { if (index == 1) it.withTexts(mapOf(3 to "Tom & <Jerry>\nran.")) else it }
        }
        val entries = java.util.zip.ZipInputStream(bytes.inputStream()).use { zip -> generateSequence { zip.nextEntry }.onEach { zip.readBytes() }.map { it.name }.toList() }
        assertEquals("mimetype", entries.first())
        assertTrue(format.accepts("renamed", bytes))

        // Only one book is open at a time, so this has to be read before the copy takes its place.
        val unchanged = source.chapter(1).blocks.dropLast(1)
        val copy = format.open("copy.epub", bytes)
        assertEquals(listOf(source.title, source.authors, source.language), listOf(copy.title, copy.authors, copy.language))
        assertEquals(source.chapters.map { it.title to it.depth }, copy.chapters.map { it.title to it.depth })
        assertContentEquals(png, copy.image(assertIs<Block.Image>(copy.chapter(0).blocks.single()).path))
        assertEquals(unchanged, copy.chapter(1).blocks.dropLast(1))
        assertEquals("Tom & <Jerry>\nran.", copy.chapter(1).blocks.last().text)
        assertEquals(ParagraphKind.Quote, assertIs<Block.Paragraph>(copy.chapter(1).blocks.last()).kind)
    }

    @Test
    fun leavesOtherFilesAlone() {
        assertFalse(format.accepts("notes.txt", "Hello".encodeToByteArray()))
        assertFalse(format.accepts("files.zip", zip("a.txt" to "x".repeat(100))))
    }

    @Test
    fun resolvesLinks() {
        assertEquals("OEBPS/images/a b.png", resolvePath("OEBPS/text/one.xhtml", "../images/a%20b.png?x#y"))
        assertEquals("top.html", resolvePath("a/b.html", "/top.html"))
        assertEquals("x.html", resolvePath("b.html", "../../x.html"))
    }
}
