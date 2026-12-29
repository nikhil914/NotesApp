package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.AppStorage
import dev.nikhil.notepad.reader.BookFormat
import dev.nikhil.notepad.reader.EpubFormat
import dev.nikhil.notepad.reader.MobiFormat
import dev.nikhil.notepad.reader.PdfEngine
import dev.nikhil.notepad.reader.PdfFormat
import dev.nikhil.notepad.reader.WebBooks
import dev.nikhil.notepad.reader.WebSource
import dev.nikhil.notepad.reader.WorkFolder
import dev.nikhil.notepad.translate.TranslationEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import okio.FileSystem
import okio.Path

/** What each platform has to provide. Everything else is shared. */
class AppPlatform(
    val fileSystem: FileSystem,
    val dataDirectory: Path,
    val ioDispatcher: CoroutineDispatcher,
    /** Current date and time in the user's format, for "Insert date and time". */
    val dateTimeText: () -> String,
    /** True where shortcuts use Command instead of Control. */
    val usesCommandKey: Boolean = false,
    val isTouchFirst: Boolean = false,
    /** Shares a text file with other apps. Null where the system has no share sheet. */
    val share: (suspend (name: String, bytes: ByteArray) -> Unit)? = null,
    val exit: (() -> Unit)? = null,
    val speech: SpeechSupport = SpeechSupport(),
    val pdf: PdfEngine? = null,
    val translator: TranslationEngine? = null,
    val web: WebSource? = null,
    /** Null in builds without a server, which then show nothing about sync. */
    val sync: SyncSupport? = null,
    /** Holds the books made from web pages. */
    val webFolder: Path = dataDirectory / "web-books",
    /** Shown in "About". Null leaves it out. */
    val version: String? = null,
) {
    /** New book formats go into the list here. */
    private fun bookFormats(): List<BookFormat> {
        val work = WorkFolder(fileSystem, dataDirectory / "open-book")
        return listOfNotNull(
            EpubFormat(fileSystem, work, ioDispatcher),
            MobiFormat(work, ioDispatcher),
            pdf?.let { PdfFormat(it, work, ioDispatcher) },
        )
    }

    /** Puts the app together. */
    fun createStore(files: DocumentFiles, scope: CoroutineScope): NotepadStore {
        val formats = bookFormats()
        return NotepadStore(
            storage = AppStorage(fileSystem, dataDirectory, ioDispatcher),
            files = files,
            scope = scope,
            dateTimeText = dateTimeText,
            share = share,
            bookFormats = formats,
            speech = speech,
            translator = translator,
            web = web?.let { WebBooks(it, fileSystem, webFolder, formats, ioDispatcher) },
            sync = sync,
        )
    }
}
