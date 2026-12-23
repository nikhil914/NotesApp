package dev.nikhil.notepad.reader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path

/** Reads PDF files with the library of the platform. Calls never overlap, because these libraries do not allow it. */
interface PdfEngine {
    /** @throws BookFormatException when the file needs a password. */
    fun open(path: Path): PdfFile
}

interface PdfFile {
    val title: String?
    val author: String?
    val pageCount: Int
    val outline: List<PdfOutlineEntry>

    fun page(index: Int): PdfPage

    /** The page as a picture file, [width] pixels wide. */
    fun render(index: Int, width: Int): ByteArray?

    fun close()
}

/** @property page number from 0. */
data class PdfOutlineEntry(val title: String, val depth: Int, val page: Int)

class PdfPage(val width: Float, val height: Float, val lines: List<PdfLine>)

/** One line of text. The place is counted from the top left corner of the page. */
data class PdfLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float, val fontSize: Float)

/** PDF files, as text that fits the screen and as the original pages. */
class PdfFormat(private val engine: PdfEngine, private val work: WorkFolder, private val dispatcher: CoroutineDispatcher) : BookFormat {

    override fun accepts(fileName: String, bytes: ByteArray): Boolean =
        if (bytes.isEmpty()) fileName.endsWith(".pdf", ignoreCase = true) else bytes.startsWith("%PDF-")

    override suspend fun lastOpened(): ByteArray? = withContext(dispatcher) { work.load(EXTENSION) }

    override suspend fun open(fileName: String, bytes: ByteArray): Book {
        val serial = dispatcher.limitedParallelism(1)
        return withContext(serial) {
            try {
                val file = engine.open(work.save(EXTENSION, bytes))
                if (file.pageCount < 1) throw BookFormatException("$fileName has no pages.")
                PdfBook(file, fileName.substringBeforeLast('.'), serial)
            } catch (error: CancellationException) {
                throw error
            } catch (error: BookFormatException) {
                throw error
            } catch (error: Exception) {
                throw BookFormatException("$fileName is damaged or not a PDF file.", error)
            }
        }
    }

    private companion object {
        const val EXTENSION = "pdf"
    }
}

private class PdfBook(private val file: PdfFile, fallbackTitle: String, private val dispatcher: CoroutineDispatcher) : Book {
    private class Part(val title: String, val depth: Int, val pages: IntRange)

    override val title = file.title?.trim()?.takeIf { it.isNotEmpty() && !it.contains(FILE_NAME) } ?: fallbackTitle
    override val authors = listOfNotNull(file.author?.trim()?.ifEmpty { null })
    override val language: String? get() = null

    private val parts = parts()
    override val chapters = parts.map { ChapterInfo(it.title, it.depth, it.pages.count().toLong()) }

    private val pages = LinkedHashMap<Int, PdfPage>()
    private var isClosed = false

    override suspend fun chapter(index: Int): Chapter = withContext(dispatcher) {
        if (isClosed) return@withContext Chapter(emptyList())
        val range = parts[index].pages
        val around = maxOf(0, range.first - NEIGHBOURS)..minOf(file.pageCount - 1, range.last + NEIGHBOURS)
        val loaded = around.associateWith(::page)
        pages.keys.retainAll(around.toSet())
        PdfText(loaded).chapter(range, ::pagePath)
    }

    override suspend fun image(path: String): ByteArray? = withContext(dispatcher) {
        val page = path.removePrefix(PAGE).toIntOrNull()
        if (isClosed || page == null) null else file.render(page, RENDER_WIDTH)
    }

    /** The file may still be drawing a page, so closing waits in the same line. */
    override fun close() {
        CoroutineScope(dispatcher).launch {
            if (!isClosed) file.close()
            isClosed = true
        }
    }

    private fun page(index: Int): PdfPage = pages.getOrPut(index) {
        try {
            file.page(index)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // One damaged page must not hide the rest of the book.
            PdfPage(A4_WIDTH, A4_HEIGHT, emptyList())
        }
    }

    private fun parts(): List<Part> {
        val count = file.pageCount
        val entries = file.outline.filter { it.page in 0 until count && it.depth <= MAX_DEPTH }
            .sortedWith(compareBy({ it.page }, { it.depth }))
            .distinctBy { it.page }
        if (entries.size < 2) {
            if (count <= PAGES_PER_PART * 3 / 2) return listOf(Part(title, 0, 0 until count))
            return (0 until count step PAGES_PER_PART).map { start ->
                val end = minOf(count, start + PAGES_PER_PART)
                Part(if (end == start + 1) "Page $end" else "Pages ${start + 1}–$end", 0, start until end)
            }
        }
        val opening = entries.first().page
        val top = entries.minOf { it.depth }
        return listOfNotNull(if (opening > 0) Part("Opening pages", 0, 0 until opening) else null) + entries.mapIndexed { index, entry ->
            Part(entry.title.trim().ifEmpty { "Page ${entry.page + 1}" }, entry.depth - top, entry.page until (entries.getOrNull(index + 1)?.page ?: count))
        }
    }

    private fun pagePath(index: Int) = PAGE + index

    private companion object {
        const val PAGE = "page:"
        const val PAGES_PER_PART = 10
        const val MAX_DEPTH = 2
        /** Pages before and after a chapter that show which lines are only page headers. */
        const val NEIGHBOURS = 3
        const val RENDER_WIDTH = 1600
        const val A4_WIDTH = 595f
        const val A4_HEIGHT = 842f
        /** Programs often store the name of their own document here instead of a title. */
        val FILE_NAME = Regex("""^untitled|^microsoft word|\.(docx?|pdf|tex|dvi|indd|qxd|rtf|pptx?)$""", RegexOption.IGNORE_CASE)
    }
}
