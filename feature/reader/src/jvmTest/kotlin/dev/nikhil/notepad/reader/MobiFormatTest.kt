package dev.nikhil.notepad.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MobiFormatTest {

    private val folder = Files.createTempDirectory("mobi").toFile()
    private val format = MobiFormat(WorkFolder(FileSystem.SYSTEM, folder.toOkioPath()), Dispatchers.IO)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private fun database(type: String, records: List<ByteArray>): ByteArray {
        val start = 78 + records.size * 8 + 2
        val head = ByteBuffer.allocate(start)
        type.forEachIndexed { index, char -> head.put(60 + index, char.code.toByte()) }
        head.putShort(76, records.size.toShort())
        var at = start
        records.forEachIndexed { index, record ->
            head.putInt(78 + index * 8, at)
            at += record.size
        }
        return ByteArrayOutputStream().apply {
            write(head.array())
            records.forEach(::write)
        }.toByteArray()
    }

    private fun header(
        textRecords: Int, compression: Int = 1, protection: Int = 0, version: Int = 6, picture: Int = 0, numbers: Map<Int, Int> = emptyMap(),
    ): ByteArray {
        val extras = extra(503, "The Storm &amp; Sea") + extra(100, "A. Writer") + extra(100, "B. Writer") + extra(524, "en")
        val head = ByteBuffer.allocate(16 + LENGTH)
        head.putShort(0, compression.toShort()).putShort(8, textRecords.toShort()).putShort(12, protection.toShort())
        "MOBI".forEachIndexed { index, char -> head.put(16 + index, char.code.toByte()) }
        head.putInt(20, LENGTH).putInt(28, 65001).putInt(36, version).putInt(108, picture).putInt(128, 0x40)
        for (at in listOf(244, 248, 252)) head.putInt(at, -1)
        for ((at, value) in numbers) head.putInt(at, value)
        return head.array() + "EXTH".encodeToByteArray() + number(12 + extras.size) + number(4) + extras
    }

    private fun number(value: Int) = ByteBuffer.allocate(4).putInt(value).array()
    private fun extra(type: Int, value: String) = number(type) + number(8 + value.length) + value.encodeToByteArray()

    /** A number of up to 14 bits, the way index tables store it. */
    private fun packed(value: Int) = byteArrayOf((value shr 7).toByte(), (value and 0x7F or 0x80).toByte())

    /** An index whose entries have one value under each of the [tags], or two when the count says so. */
    private fun index(tags: List<Pair<Int, Int>>, entries: List<Pair<String, List<Int>>>, labels: ByteArray = ByteArray(0)): List<ByteArray> {
        val table = tags.flatMapIndexed { index, (tag, count) -> listOf(tag, count, 1 shl index, 0) } + listOf(0, 0, 0, 1)
        val head = ByteBuffer.allocate(56 + 12 + table.size)
        head.put("INDX".encodeToByteArray()).putInt(4, 56).putInt(24, 1).putInt(52, if (labels.isEmpty()) 0 else 1)
        head.position(56)
        head.put("TAGX".encodeToByteArray()).putInt(12 + table.size).putInt(1)
        table.forEach { head.put(it.toByte()) }
        val body = ByteArrayOutputStream()
        val places = entries.map { (name, values) ->
            (56 + body.size()).also {
                body.write(name.length)
                body.write(name.encodeToByteArray())
                body.write((1 shl tags.size) - 1)
                values.forEach { value -> body.write(packed(value)) }
            }
        }
        val data = ByteBuffer.allocate(56 + body.size() + 4 + places.size * 2)
        data.put("INDX".encodeToByteArray()).putInt(20, 56 + body.size()).putInt(24, places.size)
        data.position(56)
        data.put(body.toByteArray()).put("IDXT".encodeToByteArray())
        places.forEach { data.putShort(it.toShort()) }
        return listOfNotNull(head.array(), data.array(), labels.takeIf { it.isNotEmpty() })
    }

    @Test
    fun olderBooksAreCutAtTheirContentsTable() = runTest {
        val html = """<html><body><h1>One</h1><p>Rain &amp; wind.</p><img recindex="00001"/><mbp:pagebreak/><h1>Two</h1><p>Caf&#233;.</p></body></html>"""
        val labels = packed(3) + "One".encodeToByteArray() + packed(3) + "Two".encodeToByteArray()
        val contents = index(
            listOf(1 to 1, 3 to 1, 4 to 1),
            listOf("a" to listOf(html.indexOf("<h1>One"), 0, 0), "b" to listOf(html.indexOf("<h1>Two"), 5, 1)), labels,
        )
        val book = format.open("x.mobi", database("BOOKMOBI", listOf(header(1, picture = 2, numbers = mapOf(244 to 3)), html.encodeToByteArray(), "picture".encodeToByteArray()) + contents))
        assertEquals("The Storm & Sea", book.title)
        assertEquals(listOf("A. Writer", "B. Writer"), book.authors)
        assertEquals("en", book.language)
        assertEquals(listOf("One" to 0, "Two" to 1), book.chapters.map { it.title to it.depth })
        assertEquals("One\n\nRain & wind.", book.chapter(0).plainText)
        assertEquals("Two\n\nCafé.", book.chapter(1).plainText)
        assertContentEquals("picture".encodeToByteArray(), book.image(assertIs<Block.Image>(book.chapter(0).blocks.last()).path))
    }

    @Test
    fun newerBooksArePutTogetherFromFramesAndPieces() = runTest {
        val frame = "<html><body></body></html>"
        val first = "<h1>One</h1><p>Rain.</p>"
        val second = """<h2 id="b">Two</h2><p>Wind.</p>"""
        val text = frame + first + second
        val inside = frame.indexOf("</body>")
        val frames = index(listOf(1 to 1, 6 to 2), listOf("SKEL0" to listOf(2, 0, frame.length)))
        val pieces = index(
            listOf(2 to 1, 6 to 2),
            listOf("%010d".format(inside) to listOf(0, 0, first.length), "%010d".format(inside + first.length) to listOf(0, first.length, second.length)),
        )
        val labels = packed(3) + "One".encodeToByteArray() + packed(3) + "Two".encodeToByteArray()
        val contents = index(listOf(3 to 1, 6 to 2), listOf("0" to listOf(0, 0, 0), "1" to listOf(5, 1, 0)), labels)
        val numbers = mapOf(252 to 2, 248 to 4, 244 to 6)
        val book = format.open("x.azw3", database("BOOKMOBI", listOf(header(1, version = 8, numbers = numbers), text.encodeToByteArray()) + frames + pieces + contents))
        assertEquals(listOf("One", "Two"), book.chapters.map { it.title })
        assertEquals("One\n\nRain.", book.chapter(0).plainText)
        assertEquals("Two\n\nWind.", book.chapter(1).plainText)
    }

    @Test
    fun packedTextIsUnpacked() = runTest {
        // "abc", then six characters from three back, then a space and "d" in one byte.
        val packed = "abc".encodeToByteArray() + byteArrayOf(0x80.toByte(), (3 shl 3 or 3).toByte(), ('d'.code or 0x80).toByte())
        val book = format.open("x.mobi", database("BOOKMOBI", listOf(header(1, compression = 2), packed)))
        assertEquals("abcabcabc d", book.chapter(0).plainText)
    }

    @Test
    fun plainPalmBooksAreText() = runTest {
        val head = ByteBuffer.allocate(16).putShort(0, 1).putShort(8, 1).array()
        val book = format.open("old.prc", database("TEXtREAd", listOf(head, "It rained. \u0093Again\u0094.".toByteArray(Charsets.ISO_8859_1))))
        assertEquals("It rained. “Again”.", book.chapter(0).plainText)
    }

    @Test
    fun protectedAndDamagedBooksAreExplained() = runTest {
        val locked = assertFailsWith<BookFormatException> { format.open("x.azw", database("BOOKMOBI", listOf(header(1, protection = 2), ByteArray(8)))) }
        assertTrue("copy protected" in locked.message.orEmpty())
        assertFailsWith<BookFormatException> { format.open("x.mobi", ByteArray(90)) }
        assertFailsWith<BookFormatException> { format.open("x.mobi", "short".encodeToByteArray()) }
        assertTrue(format.accepts("book", database("BOOKMOBI", listOf(ByteArray(4)))))
    }

    private companion object {
        const val LENGTH = 240
    }
}
