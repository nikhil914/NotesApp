package dev.nikhil.notepad.reader

import okio.Path
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringWriter
import java.util.logging.Level
import java.util.logging.Logger
import javax.imageio.ImageIO

/** PDF files on desktop. */
class PdfBoxEngine : PdfEngine {
    /** Damaged fonts are common in PDF files, and the library reports each one. */
    private val log = Logger.getLogger("org.apache.pdfbox").apply { level = Level.SEVERE }

    init {
        // PDFBox lists the installed fonts once, for files that do not embed theirs. Reading every font in full
        // for a checksum takes over a minute on Windows; the modification time is enough to notice a change.
        System.setProperty("pdfbox.fontcache.skipchecksums", "true")
    }

    override fun open(path: Path): PdfFile = try {
        PdfBoxFile(Loader.loadPDF(path.toFile()))
    } catch (error: InvalidPasswordException) {
        throw BookFormatException("This PDF needs a password, which is not supported yet.", error)
    }
}

private class PdfBoxFile(private val document: PDDocument) : PdfFile {
    override val title: String? = document.documentInformation?.title
    override val author: String? = document.documentInformation?.author
    override val pageCount: Int = document.numberOfPages
    override val outline: List<PdfOutlineEntry> = try {
        buildList { document.documentCatalog.documentOutline?.let { read(it, 0, pageNumbers(), this) } }
    } catch (_: IOException) {
        emptyList()
    }

    private val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }

    override fun page(index: Int): PdfPage {
        val page = document.getPage(index)
        val isTurned = page.rotation % 180 != 0
        val box = page.cropBox
        val lines = Lines().read(index + 1)
        return PdfPage(if (isTurned) box.height else box.width, if (isTurned) box.width else box.height, lines)
    }

    override fun render(index: Int, width: Int): ByteArray? {
        val page = document.getPage(index)
        val points = if (page.rotation % 180 != 0) page.cropBox.height else page.cropBox.width
        val picture = renderer.renderImage(index, width / points.coerceAtLeast(1f), ImageType.RGB)
        return ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
    }

    override fun close() = document.close()

    private fun pageNumbers(): Map<COSDictionary, Int> = document.pages.withIndex().associate { it.value.cosObject to it.index }

    private fun read(parent: PDOutlineNode, depth: Int, numbers: Map<COSDictionary, Int>, out: MutableList<PdfOutlineEntry>) {
        if (depth > MAX_DEPTH) return
        for (item in parent.children()) {
            val page = try {
                item.findDestinationPage(document)?.cosObject?.let(numbers::get)
            } catch (_: IOException) {
                null
            }
            if (page != null) out += PdfOutlineEntry(item.title.orEmpty(), depth, page)
            read(item, depth + 1, numbers, out)
        }
    }

    private inner class Lines : PDFTextStripper() {
        private val lines = ArrayList<PdfLine>()
        private val text = StringBuilder()
        private val places = ArrayList<TextPosition>()

        fun read(number: Int): List<PdfLine> {
            startPage = number
            endPage = number
            writeText(this@PdfBoxFile.document, StringWriter())
            finish()
            return lines
        }

        override fun writeString(string: String, positions: List<TextPosition>) {
            val last = places.lastOrNull()
            val next = positions.firstOrNull()
            // Columns of a table or page can share one line. They are kept apart, so that each reads on its own.
            if (last != null && next != null && next.xDirAdj - last.xDirAdj - last.widthDirAdj > next.fontSizeInPt * COLUMN_GAP) finish()
            text.append(string)
            places += positions
        }

        override fun writeWordSeparator() {
            text.append(' ')
        }

        override fun writeLineSeparator() = finish()

        private fun finish() {
            if (places.isNotEmpty() && text.isNotBlank()) {
                val size = places.map { it.heightDir / GLYPH_HEIGHT }.sorted()[places.size / 2].takeIf { it > 1f } ?: places.first().fontSizeInPt
                val baseline = places.maxOf { it.yDirAdj }
                val known = places.map { it.fontSizeInPt }.sorted()[places.size / 2].takeIf { it > 1f } ?: size
                lines += PdfLine(
                    text.toString().trim(), places.minOf { it.xDirAdj }, baseline - known * 0.75f,
                    places.maxOf { it.xDirAdj + it.widthDirAdj }, baseline + known * 0.2f, known,
                )
            }
            text.clear()
            places.clear()
        }
    }

    private companion object {
        const val MAX_DEPTH = 3
        const val COLUMN_GAP = 3f
        const val GLYPH_HEIGHT = 0.7f
    }
}
