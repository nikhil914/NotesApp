package dev.nikhil.notepad.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PdfFormatTest {

    private val folder = Files.createTempDirectory("pdf").toFile()
    private val format = PdfFormat(PdfBoxEngine(), WorkFolder(FileSystem.SYSTEM, folder.toOkioPath()), Dispatchers.IO)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private fun pdf(vararg pages: List<String>, chapters: Map<String, Int> = emptyMap(), password: String? = null): ByteArray = PDDocument().use { document ->
        val font = PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN)
        for (lines in pages) {
            val page = PDPage(PDRectangle.A5)
            document.addPage(page)
            PDPageContentStream(document, page).use { out ->
                out.beginText()
                out.setFont(font, 12f)
                out.setLeading(15f)
                out.newLineAtOffset(40f, 500f)
                for (line in lines) {
                    out.showText(line)
                    out.newLine()
                }
                out.endText()
            }
        }
        if (chapters.isNotEmpty()) {
            val outline = PDDocumentOutline()
            for ((name, page) in chapters) outline.addLast(PDOutlineItem().apply { title = name; setDestination(document.getPage(page)) })
            document.documentCatalog.documentOutline = outline
        }
        document.documentInformation.title = "The Storm"
        if (password != null) document.protect(StandardProtectionPolicy(password, password, AccessPermission()))
        ByteArrayOutputStream().also(document::save).toByteArray()
    }

    @Test
    fun chaptersComeFromTheOutline() = runTest {
        val book = format.open("storm.pdf", pdf(listOf("Title"), listOf("One."), listOf("More."), listOf("Two."), chapters = mapOf("First" to 1, "Second" to 3)))
        assertEquals("The Storm", book.title)
        assertEquals(listOf("Opening pages", "First", "Second"), book.chapters.map { it.title })
        assertEquals("One.\n\nMore.", book.chapter(1).plainText)
        assertEquals(listOf(2, 3), book.chapter(1).pages.map { it.number })
        book.close()
    }

    @Test
    fun longFilesWithoutAnOutlineAreCutIntoParts() = runTest {
        val book = format.open("storm.pdf", pdf(*Array(23) { listOf("Page.") }))
        assertEquals(listOf("Pages 1–10", "Pages 11–20", "Pages 21–23"), book.chapters.map { it.title })
        book.close()
    }

    @Test
    fun pagesCanBeShownAsTheyAre() = runTest {
        val book = format.open("storm.pdf", pdf(listOf("Rain.")))
        val page = book.chapter(0).pages.single()
        val picture = ImageIO.read(ByteArrayInputStream(assertNotNull(book.image(page.path))))
        assertEquals(page.shape, picture.height.toFloat() / picture.width, 0.01f)
        book.close()
    }

    @Test
    fun aPasswordIsExplained() = runTest {
        val error = assertFailsWith<BookFormatException> { format.open("secret.pdf", pdf(listOf("Hidden."), password = "key")) }
        assertTrue("password" in error.message.orEmpty())
    }

    @Test
    fun damagedFilesAreReported() = runTest {
        assertFailsWith<BookFormatException> { format.open("bad.pdf", "%PDF-1.7 nothing".encodeToByteArray()) }
        assertFalse(format.accepts("notes.pdf", "plain text".encodeToByteArray()))
        assertTrue(format.accepts("notes.pdf", ByteArray(0)))
    }

    @Test
    fun theOpenFileCanBeReadAgain() = runTest {
        val bytes = pdf(listOf("Rain."))
        format.open("storm.pdf", bytes).close()
        assertEquals(bytes.size, format.lastOpened()?.size)
    }
}
