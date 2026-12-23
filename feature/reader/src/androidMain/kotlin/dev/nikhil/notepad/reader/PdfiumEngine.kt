package dev.nikhil.notepad.reader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Bookmark
import io.legere.pdfiumandroid.api.PdfPasswordException
import okio.Path
import java.io.ByteArrayOutputStream

/** PDF files on Android, with the library that Chrome uses. */
class PdfiumEngine : PdfEngine {
    override fun open(path: Path): PdfFile {
        val file = ParcelFileDescriptor.open(path.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
        return try {
            PdfiumFile(PdfiumCore().newDocument(file))
        } catch (error: PdfPasswordException) {
            file.close()
            throw BookFormatException("This PDF needs a password, which is not supported yet.", error)
        } catch (error: Exception) {
            file.close()
            throw error
        }
    }
}

private class PdfiumFile(private val document: PdfDocument) : PdfFile {
    override val title: String? = document.getDocumentMeta().title
    override val author: String? = document.getDocumentMeta().author
    override val pageCount: Int = document.getPageCount()
    override val outline: List<PdfOutlineEntry> = buildList { read(document.getTableOfContents(), 0, this) }

    override fun page(index: Int): PdfPage = pageAt(index).use { page ->
        val box = page.getPageBoundingBox()
        val turns = page.getPageRotation()
        val lines = ArrayList<PdfLine>()
        page.openTextPage().use { text ->
            val builder = PdfLineBuilder(lines::add)
            for (position in 0 until text.textPageCountChars()) {
                val place = text.textPageGetCharBox(position)?.let { turned(it, box, turns) } ?: RectF()
                builder.letter(text.textPageGetUnicode(position), place.left, place.top, place.right, place.bottom)
            }
            builder.finish()
        }
        PdfPage(page.getPageWidthPoint().toFloat(), page.getPageHeightPoint().toFloat(), lines)
    }

    override fun render(index: Int, width: Int): ByteArray? = pageAt(index).use { page ->
        val shape = page.getPageHeightPoint().toFloat() / page.getPageWidthPoint().coerceAtLeast(1)
        val height = (width * shape).toInt().coerceIn(1, width * MAX_SHAPE)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            page.renderPageBitmap(bitmap, 0, 0, width, height, renderAnnot = true)
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() = document.close()

    private fun pageAt(index: Int) = document.openPage(index) ?: throw BookFormatException("Page ${index + 1} is damaged.")

    /** Letters are placed from the bottom left corner of the page before it is turned. */
    private fun turned(letter: RectF, box: RectF, turns: Int): RectF {
        val low = minOf(letter.top, letter.bottom)
        val high = maxOf(letter.top, letter.bottom)
        val floor = minOf(box.top, box.bottom)
        val ceiling = maxOf(box.top, box.bottom)
        return when (turns) {
            1 -> RectF(low - floor, letter.left - box.left, high - floor, letter.right - box.left)
            2 -> RectF(box.right - letter.right, low - floor, box.right - letter.left, high - floor)
            3 -> RectF(ceiling - high, box.right - letter.right, ceiling - low, box.right - letter.left)
            else -> RectF(letter.left - box.left, ceiling - high, letter.right - box.left, ceiling - low)
        }
    }

    private fun read(entries: List<Bookmark>, depth: Int, out: MutableList<PdfOutlineEntry>) {
        if (depth > MAX_DEPTH) return
        for (entry in entries) {
            out += PdfOutlineEntry(entry.title.orEmpty(), depth, entry.pageIdx.toInt())
            read(entry.children, depth + 1, out)
        }
    }

    private companion object {
        const val JPEG_QUALITY = 90
        const val MAX_DEPTH = 3
        const val MAX_SHAPE = 4
    }
}
