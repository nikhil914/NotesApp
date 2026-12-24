package dev.nikhil.notepad.reader

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebBooksTest {

    private val folder = Files.createTempDirectory("web").toFile()
    private val files = FileSystem.SYSTEM
    private val epub = EpubFormat(files, WorkFolder(files, folder.toOkioPath() / "open"), Dispatchers.IO)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private class Site(private val replies: Map<String, WebReply>) : WebSource {
        val asked = ArrayList<String>()
        override suspend fun load(address: String, limit: Long): WebReply {
            synchronized(asked) { asked += address }
            return replies[address] ?: throw WebException.forStatus(404, hostOf(address))
        }
    }

    private fun page(address: String, html: String, type: String = "text/html; charset=utf-8", charset: Charset = Charsets.UTF_8) =
        address to WebReply(address, type, null, html.toByteArray(charset))

    private fun file(address: String, bytes: ByteArray, type: String? = null, name: String? = null) = address to WebReply(address, type, name, bytes)

    private fun books(site: Site) = WebBooks(site, files, folder.toOkioPath() / "web", listOf(epub), Dispatchers.IO)

    private suspend fun read(web: WebBook): Book = epub.open(web.file.name, files.read(web.file) { readByteArray() })

    private val png = byteArrayOf(0x89.toByte()) + "PNG".encodeToByteArray() + ByteArray(2000) { 7 }

    private fun sentence(word: String) = "The $word went out before dawn, as it did every day, and the harbour was quiet, cold and grey. "

    private val article = """<!DOCTYPE html><html lang="en-GB"><head><title>A Quiet Harbour | Daily Example</title>
        <meta property="og:site_name" content="Daily Example"><meta name="author" content="Ann Writer"></head><body>
        <nav><ul><li><a href="/">Home</a></li><li><a href="/sport">Sport</a></li></ul></nav>
        <div class="cookie-consent"><p>We use cookies, and so do our 812 partners, to show you ads, more ads, and better ads.</p></div>
        <div class="page"><article><h1>A Quiet Harbour</h1>
        <div class="share-buttons"><a href="#">Share</a></div>
        <p>${sentence("boat").repeat(4)}<sup><a href="#n1">[1]</a></sup></p>
        <div class="ad-slot"><p>Buy one, get one free, today only, while stocks last, terms apply.</p></div>
        <p>Advertisement</p>
        <figure><img src="data:image/gif;base64,R0" data-src="/pictures/boat.png" alt="The boat"><figcaption>The boat at dawn</figcaption></figure>
        <h2>The crew</h2><p>${sentence("crew").repeat(4)}</p><p>${sentence("cook").repeat(3)} &amp; more.</p>
        <img src="https://count.example.com/dot.gif" width="1" height="1">
        <h3>Related stories</h3><ul><li><a href="/1">Ten boats you will not believe</a></li><li><a href="/2">Harbours, ranked</a></li></ul>
        </article><aside><p>Most read: storms, floods, more storms, and what to do about all of them.</p></aside></div>
        <div id="comments"><p>First comment, which is long, rude, and not worth reading at all, really.</p></div>
        <footer><p>Copyright, terms, privacy, careers, and everything else nobody reads.</p></footer></body></html>"""

    @Test
    fun aPageBecomesABookWithoutItsClutter() = runTest {
        val address = "https://news.example.com/a/harbour"
        val site = Site(mapOf(page(address, article), file("https://news.example.com/pictures/boat.png", png, "image/png")))
        val web = books(site).fetch(address)
        assertEquals("A Quiet Harbour.epub", web.file.name)
        val book = read(web)
        assertEquals("A Quiet Harbour", book.title)
        assertEquals(listOf("Ann Writer"), book.authors)
        assertEquals("en-GB", book.language)
        assertEquals(address, book.webAddress)
        assertEquals(1, book.chapters.size)

        val blocks = book.chapter(0).blocks
        assertEquals(Block.Heading("A Quiet Harbour", 1), blocks[0])
        assertEquals("Ann Writer, Daily Example", blocks[1].text)
        val picture = blocks.filterIsInstance<Block.Image>().single()
        assertEquals("The boat", picture.description)
        assertContentEquals(png, book.image(picture.path))
        assertEquals(listOf("A Quiet Harbour", "The crew"), blocks.filterIsInstance<Block.Heading>().map { it.text })
        assertTrue(blocks.last().text.endsWith("& more."))
        val text = book.chapter(0).plainText
        for (clutter in listOf("cookies", "Buy one", "Advertisement", "Share", "Sport", "ranked", "comment", "Copyright", "Most read", "[1]")) {
            assertFalse(clutter in text, "$clutter is still there")
        }
        assertFalse(site.asked.any { "count.example.com" in it }, "Dots that count visitors must not be loaded")
    }

    @Test
    fun theBookIsAValidArchive() = runTest {
        val address = "https://example.com/a"
        val web = books(Site(mapOf(page(address, article)))).fetch(address)
        val zip = ZipInputStream(ByteArrayInputStream(files.read(web.file) { readByteArray() }))
        val entries = generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
        assertEquals("mimetype", entries.keys.first())
        assertEquals("application/epub+zip", entries["mimetype"])
        val builder = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }.newDocumentBuilder()
        entries.filterKeys { it != "mimetype" }.forEach { (_, xml) -> builder.parse(xml.byteInputStream()) }
    }

    @Test
    fun aLongPageGetsChapters() = runTest {
        val address = "https://example.com/long"
        val parts = (1..4).joinToString("") { "<h2>Part $it</h2>" + "<p>${sentence("boat").repeat(5)}</p>".repeat(20) }
        val html = "<html><head><title>Long</title></head><body><article><h1>Long</h1><p>${sentence("start").repeat(3)}</p>$parts</article></body></html>"
        val book = read(books(Site(mapOf(page(address, html)))).fetch(address))
        assertEquals(listOf("Long", "Part 1", "Part 2", "Part 3", "Part 4"), book.chapters.map { it.title })
        assertEquals("Part 3", book.chapter(3).blocks.first().text)
        assertTrue("start" in book.chapter(0).plainText)
    }

    @Test
    fun readsOldPagesWithLineBreaksAndOtherCharacterSets() = runTest {
        val address = "https://example.com/old"
        val line = "Это старая страница, на которой абзацы разделены переносами, а не тегами, как теперь. "
        val html = "<html><head><title>Старая страница</title><meta http-equiv='Content-Type' content='text/html; charset=windows-1251'></head>" +
            "<body><table><tr><td><font>${line.repeat(4)}<br><br>${line.repeat(3)}<br>\n<br>Конец.</font></td></tr></table></body></html>"
        val book = read(books(Site(mapOf(page(address, html, "text/html", Charset.forName("windows-1251"))))).fetch(address))
        assertEquals("Старая страница", book.title)
        assertEquals(listOf(line.repeat(4).trim(), line.repeat(3).trim(), "Конец."), book.chapter(0).blocks.drop(2).map { it.text })
    }

    @Test
    fun usesTheTextForSearchEnginesWhenThePageIsBuiltByScripts() = runTest {
        val address = "https://example.com/app"
        val body = sentence("boat").repeat(5) + "\\n\\n" + sentence("crew").repeat(2)
        val html = """<html><head><script type="application/ld+json">{"@graph":[{"@type":"NewsArticle","headline":"Built late","author":[{"name":"Bo"}],"articleBody":"$body"}]}</script></head>
            <body><div id="root"></div></body></html>"""
        val book = read(books(Site(mapOf(page(address, html)))).fetch(address))
        assertEquals("Built late" to listOf("Bo"), book.title to book.authors)
        assertEquals(4, book.chapter(0).blocks.size)
    }

    @Test
    fun bookFilesAndTextFilesOpenDirectly() = runTest {
        val address = "https://example.com/a"
        val made = books(Site(mapOf(page(address, article)))).fetch(address)
        val bytes = files.read(made.file) { readByteArray() }
        val story = "Chapter 1\n\n${sentence("boat").repeat(8)}\n\nChapter 2\n\n${sentence("crew").repeat(8)}"
        val site = Site(
            mapOf(
                file("https://books.example.com/get?id=5", bytes, "application/octet-stream", "Sea <Tales>.epub"),
                file("https://books.example.com/download/77", bytes, "application/epub+zip"),
                file("https://books.example.com/story.txt", story.encodeToByteArray(), "text/plain"),
                file("https://books.example.com/film.mp4", ByteArray(100), "video/mp4"),
            ),
        )
        val direct = books(site).fetch("https://books.example.com/get?id=5")
        assertEquals("Sea Tales .epub", direct.file.name)
        assertContentEquals(bytes, files.read(direct.file) { readByteArray() })
        assertEquals("77.epub", books(site).fetch("https://books.example.com/download/77").file.name)
        assertEquals(listOf("Chapter 1", "Chapter 2"), read(books(site).fetch("https://books.example.com/story.txt")).chapters.map { it.title })
        assertFailsWith<WebException> { books(site).fetch("https://books.example.com/film.mp4") }
        assertTrue("no page" in assertFailsWith<WebException> { books(site).fetch("https://books.example.com/gone") }.message!!)
    }

    @Test
    fun aPageWithoutTextIsRefused() = runTest {
        val address = "https://example.com/empty"
        assertFailsWith<WebException> { books(Site(mapOf(page(address, "<html><body><div id=app></div></body></html>")))).fetch(address) }
    }

    @Test
    fun oldBooksAreDeletedUnlessTheyAreKept() = runTest {
        val books = books(Site(mapOf(page("https://example.com/a?utm_source=x", article), page("https://example.com/b", article))))
        val a = books.fetch("https://example.com/a?utm_source=x")
        assertEquals("https://example.com/a", a.address)
        val b = books.fetch("https://example.com/b")
        books.keepOnly(listOf("/somewhere/else.txt", b.address))
        assertEquals(false to true, files.exists(a.file) to files.exists(b.file))
    }

    @Test
    fun understandsWhatPeopleTypeAndShare() {
        assertEquals("https://example.com/a", webAddress(" example.com/a "))
        assertEquals("https://example.com/a?b=c", webAddress("http://example.com/a?b=c"))
        assertEquals("https://example.com/a_(b)", webAddress("Read this: https://example.com/a_(b)."))
        assertEquals("https://example.com/x", webAddress("“A quote” (https://example.com/x)"))
        assertEquals("https://hi.example.org/%E0%A4%A8", webAddress("https://hi.example.org/न"))
        assertNull(webAddress("just some words"))
        assertNull(webAddress("Hello there. How are you?"))
        assertNull(webAddress(""))
        assertEquals("https://example.com/a?id=1", lastingAddress("https://example.com/a?utm_source=x&id=1&fbclid=2#top"))
    }

    @Test
    fun readsTheNameOfADownload() {
        assertEquals("a b.epub", downloadName("attachment; filename=\"a b.epub\""))
        assertEquals("é.pdf", downloadName("attachment; filename=x.pdf; filename*=UTF-8''%C3%A9.pdf"))
        assertNull(downloadName("inline"))
    }

    @Test
    fun followsRedirectsAndStopsAtTheLimit() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { call ->
            val body = "x".repeat(5000).encodeToByteArray()
            when (call.requestURI.path) {
                "/old" -> call.responseHeaders.add("Location", "/new").also { call.sendResponseHeaders(301, -1) }
                "/loop" -> call.responseHeaders.add("Location", "/loop").also { call.sendResponseHeaders(302, -1) }
                "/new" -> call.responseHeaders.add("Content-Type", "text/plain").also { call.sendResponseHeaders(200, 0) }
                else -> call.sendResponseHeaders(403, -1)
            }
            if (call.requestURI.path == "/new") call.responseBody.write(body)
            call.close()
        }
        server.start()
        try {
            val home = "http://127.0.0.1:${server.address.port}"
            val source = UrlWebSource(Dispatchers.IO)
            val reply = assertNotNull(source.load("$home/old", 10_000))
            assertEquals("$home/new" to 5000, reply.address to reply.bytes.size)
            assertEquals("text/plain", reply.contentType)
            assertTrue("larger" in assertFailsWith<WebException> { source.load("$home/new", 100) }.message!!)
            assertTrue("circles" in assertFailsWith<WebException> { source.load("$home/loop", 100) }.message!!)
            assertTrue("account" in assertFailsWith<WebException> { source.load("$home/secret", 100) }.message!!)
            assertIs<WebException>(runCatching { source.load("http://127.0.0.1:1/", 100) }.exceptionOrNull())
        } finally {
            server.stop(0)
        }
    }
}
