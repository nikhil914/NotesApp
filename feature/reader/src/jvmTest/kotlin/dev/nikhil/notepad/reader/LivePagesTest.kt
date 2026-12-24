package dev.nikhil.notepad.reader

import com.fleeksoft.ksoup.Ksoup
import kotlinx.coroutines.*
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import kotlin.test.Test

class LivePagesTest {
    private val fixed = listOf(
        "https://en.wikipedia.org/wiki/Kotlin_(programming_language)", "https://hi.wikipedia.org/wiki/भारत", "https://paulgraham.com/greatwork.html",
        "https://www.gutenberg.org/files/1342/1342-h/1342-h.htm", "https://www.gutenberg.org/ebooks/2701.epub3.images", "https://www.gutenberg.org/cache/epub/84/pg84.txt",
        "http://www.bbc.co.uk/news/world-us-canada-33646542", "https://martinfowler.com/articles/microservices.html",
        "https://www.joelonsoftware.com/2000/08/09/the-joel-test-12-steps-to-better-code/", "https://x.com/home", "https://www.fanfiction.net/", "https://ja.wikipedia.org/wiki/猫",
        "https://developer.android.com/guide/components/activities/intro-activities", "https://github.com/square/okio", "https://nosuchhost.example/",
    )
    private val fronts = listOf(
        "https://www.bbc.com/news", "https://www.theguardian.com/international", "https://www.ndtv.com/", "https://www.thehindu.com/", "https://indianexpress.com/",
        "https://edition.cnn.com/", "https://arstechnica.com/", "https://techcrunch.com/", "https://www.theverge.com/", "https://www.npr.org/", "https://www.aljazeera.com/",
        "https://www.bhaskar.com/", "https://timesofindia.indiatimes.com/", "https://www.lemonde.fr/", "https://www.spiegel.de/", "https://dev.to/", "https://www.nytimes.com/",
    )

    @Test
    fun live() = runBlocking {
        val out = File("../../results").apply { mkdirs() }
        val folder = java.nio.file.Files.createTempDirectory("live").toFile().toOkioPath()
        val source = UrlWebSource(Dispatchers.IO)
        val lines = (fixed.map { it to false } + fronts.map { it to true }).mapIndexed { index, (start, front) ->
            async(Dispatchers.IO) {
                val epub = EpubFormat(FileSystem.SYSTEM, WorkFolder(FileSystem.SYSTEM, folder / "open$index"), Dispatchers.IO)
                val books = WebBooks(source, FileSystem.SYSTEM, folder / "web$index", listOf(epub), Dispatchers.IO)
                var address = start
                val text = StringBuilder()
                try {
                    if (front) {
                        val page = Ksoup.parse(source.load(start, 50_000_000).bytes.decodeToString(), start)
                        address = page.select("a").firstOrNull { a ->
                            val link = a.absUrl("href")
                            hostOf(link) == hostOf(start) && a.text().length > 40 && link.length > start.length + 25 && listOf("live", "video", "gallery").none { it in link }
                        }?.absUrl("href") ?: error("no article on the front page")
                    }
                    val began = System.nanoTime()
                    val web = books.fetch(webAddress(address)!!)
                    val ms = (System.nanoTime() - began) / 1_000_000
                    val book = epub.open(web.file.name, FileSystem.SYSTEM.read(web.file) { readByteArray() })
                    val blocks = book.chapters.indices.flatMap { book.chapter(it).blocks }
                    val pictures = blocks.filterIsInstance<Block.Image>()
                    text.append("OK $address\n  ${web.file.name} | ${book.authors} | ${book.language} | chapters ${book.chapters.size} | blocks ${blocks.size} | chars ${blocks.sumOf { it.text.length }} | pictures ${pictures.count { book.image(it.path) != null }}/${pictures.size} | $ms ms\n")
                    val show = blocks.filter { it.text.isNotEmpty() }
                    (show.take(7) + show.takeLast(5)).forEach { text.append("    ${it::class.simpleName!!.take(1)} ${it.text.take(170).replace('\n', ' ')}\n") }
                    book.close()
                } catch (error: Exception) {
                    text.append("FAIL $address\n  $error\n")
                }
                text.toString()
            }
        }.awaitAll()
        File(out, "live.txt").writeText(lines.joinToString("\n"))
    }
}
