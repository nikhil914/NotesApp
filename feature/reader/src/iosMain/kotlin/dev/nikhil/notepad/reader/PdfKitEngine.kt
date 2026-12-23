package dev.nikhil.notepad.reader

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import okio.Path
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSMakeRange
import platform.Foundation.NSURL
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFDocumentAuthorAttribute
import platform.PDFKit.PDFDocumentTitleAttribute
import platform.PDFKit.PDFOutline
import platform.PDFKit.PDFSelection
import platform.PDFKit.kPDFDisplayBoxCropBox
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy

/** PDF files on iOS, with the library of the system. */
class PdfKitEngine : PdfEngine {
    override fun open(path: Path): PdfFile {
        val document = PDFDocument(NSURL.fileURLWithPath(path.toString()))
        if (document.isLocked()) throw BookFormatException("This PDF needs a password, which is not supported yet.")
        return PdfKitFile(document)
    }
}

@OptIn(ExperimentalForeignApi::class)
private class PdfKitFile(private val document: PDFDocument) : PdfFile {
    override val title = document.documentAttributes?.get(PDFDocumentTitleAttribute) as? String
    override val author = document.documentAttributes?.get(PDFDocumentAuthorAttribute) as? String
    override val pageCount = document.pageCount.toInt()
    override val outline: List<PdfOutlineEntry> = buildList { document.outlineRoot?.let { read(it, 0, this) } }

    override fun page(index: Int): PdfPage {
        val page = document.pageAtIndex(index.toULong()) ?: return PdfPage(1f, 1f, emptyList())
        val box = page.boundsForBox(kPDFDisplayBoxCropBox)
        val isTurned = page.rotation % 180 != 0L
        return box.useContents {
            val left = origin.x
            val ceiling = origin.y + size.height
            val all = page.selectionForRange(NSMakeRange(0u, page.numberOfCharacters))
            val lines = all?.selectionsByLine().orEmpty().filterIsInstance<PDFSelection>().map { line ->
                line.boundsForPage(page).useContents {
                    PdfLine(
                        text = line.string.orEmpty(),
                        left = (origin.x - left).toFloat(),
                        top = (ceiling - origin.y - size.height).toFloat(),
                        right = (origin.x - left + size.width).toFloat(),
                        bottom = (ceiling - origin.y).toFloat(),
                        fontSize = (size.height * FONT_PART).toFloat(),
                    )
                }
            }
            PdfPage((if (isTurned) size.height else size.width).toFloat(), (if (isTurned) size.width else size.height).toFloat(), lines)
        }
    }

    override fun render(index: Int, width: Int): ByteArray? {
        val page = document.pageAtIndex(index.toULong()) ?: return null
        val shape = page.boundsForBox(kPDFDisplayBoxCropBox).useContents {
            if (page.rotation % 180 != 0L) size.width / size.height else size.height / size.width
        }
        val picture = page.thumbnailOfSize(CGSizeMake(width.toDouble(), width * shape), kPDFDisplayBoxCropBox)
        return UIImageJPEGRepresentation(picture, JPEG_QUALITY)?.toByteArray()
    }

    override fun close() = Unit

    private fun read(parent: PDFOutline, depth: Int, out: MutableList<PdfOutlineEntry>) {
        if (depth > MAX_DEPTH) return
        for (index in 0uL until parent.numberOfChildren) {
            val entry = parent.childAtIndex(index) ?: continue
            entry.destination?.page?.let { out += PdfOutlineEntry(entry.label.orEmpty(), depth, document.indexForPage(it).toInt()) }
            read(entry, depth + 1, out)
        }
    }

    private fun NSData.toByteArray(): ByteArray {
        val copy = ByteArray(length.toInt())
        if (copy.isNotEmpty()) copy.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
        return copy
    }

    private companion object {
        const val JPEG_QUALITY = 0.9
        const val MAX_DEPTH = 3
        /** Lines are a little higher than their letters. */
        const val FONT_PART = 0.85
    }
}
