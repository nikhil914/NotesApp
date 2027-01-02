package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.FileRef
import io.github.vinceglb.filekit.BookmarkData
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.bookmarkData
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import io.github.vinceglb.filekit.dialogs.openFileSaver
import io.github.vinceglb.filekit.fromBookmarkData
import io.github.vinceglb.filekit.lastModified
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.write
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.io.encoding.Base64

/** @property modifiedAt lets the app notice that another program changed the file. */
class LoadedFile(val bytes: ByteArray, val modifiedAt: Long?)

class SavedFile(val file: FileRef, val modifiedAt: Long?)

class FileAccessException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Everything the app does with the user's files. Tests replace it with a fake. */
interface DocumentFiles {
    suspend fun pickToOpen(): List<FileRef>

    /** Asks where to save. The file may not exist until [write] is called. */
    suspend fun pickToSave(suggestedName: String): FileRef?

    /** @throws FileAccessException with a message that can be shown to the user. */
    suspend fun read(file: FileRef): LoadedFile

    /** Writes and returns a reference that also works after a restart. */
    suspend fun write(file: FileRef, bytes: ByteArray): SavedFile

    suspend fun modifiedAt(file: FileRef): Long?

    /** In bytes, to turn down large files before [read]. Null when nobody knows. */
    suspend fun size(file: FileRef): Long? = null

    /** A reference to a file that the app itself keeps at [path]. */
    suspend fun ownFile(path: String, name: String): FileRef = FileRef(path, name, path)
}

/**
 * Uses FileKit, which wraps the Storage Access Framework on Android, the document picker with
 * security-scoped bookmarks on iOS, and the native file dialogs on desktop.
 */
class FileKitDocumentFiles(private val dispatcher: CoroutineDispatcher) : DocumentFiles {

    /** Files picked in this run. Android and iOS may refuse a lasting permission for some of them. */
    private val picked = HashMap<String, PlatformFile>()

    override suspend fun pickToOpen(): List<FileRef> = guarded("Could not open the file picker") {
        FileKit.openFilePicker(type = FileKitType.File(), mode = FileKitMode.Multiple()).orEmpty().map { reference(it) }
    }

    override suspend fun pickToSave(suggestedName: String): FileRef? = guarded("Could not open the save dialog") {
        val dot = suggestedName.lastIndexOf('.')
        val stem = if (dot > 0) suggestedName.substring(0, dot) else suggestedName
        val extension = if (dot > 0) suggestedName.substring(dot + 1) else null
        // No bookmark yet: iOS can only make one for a file that exists.
        FileKit.openFileSaver(suggestedName = stem, defaultExtension = extension)?.let { sessionReference(it) }
    }

    /** For files handed over by the system, such as "Open with". */
    suspend fun reference(file: PlatformFile): FileRef = withContext(dispatcher) {
        val token = try {
            BOOKMARK + Base64.encode(file.bookmarkData().bytes)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return@withContext sessionReference(file)
        }
        FileRef(token, file.name, file.path).also { picked[it.token] = file }
    }

    override suspend fun ownFile(path: String, name: String): FileRef = reference(PlatformFile(path))

    override suspend fun read(file: FileRef): LoadedFile = guarded("Could not open ${file.name}") {
        withContext(dispatcher) {
            val source = resolve(file)
            val size = source.size()
            if (size > MAX_FILE_SIZE) {
                throw FileAccessException("${file.name} is ${size / MEGABYTE} MB. The limit is ${MAX_FILE_SIZE / MEGABYTE} MB.")
            }
            LoadedFile(source.readBytes(), modified(source))
        }
    }

    override suspend fun write(file: FileRef, bytes: ByteArray): SavedFile = guarded("Could not save ${file.name}") {
        withContext(dispatcher) {
            // The session keeps a backup of unsaved text until this returns, so a failed write loses nothing.
            val target = resolve(file)
            target write bytes
            val lasting = if (file.token.startsWith(BOOKMARK)) file else reference(target)
            SavedFile(lasting, modified(target))
        }
    }

    override suspend fun modifiedAt(file: FileRef): Long? = withContext(dispatcher) {
        try {
            modified(resolve(file))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun size(file: FileRef): Long? = guarded("Could not open ${file.name}") {
        withContext(dispatcher) { resolve(file).size() }
    }

    private fun sessionReference(file: PlatformFile) =
        FileRef(PATH + file.path, file.name, file.path).also { picked[it.token] = file }

    private fun resolve(file: FileRef): PlatformFile = picked.getOrPut(file.token) {
        if (file.token.startsWith(BOOKMARK)) {
            PlatformFile.fromBookmarkData(BookmarkData(Base64.decode(file.token.removePrefix(BOOKMARK))))
        } else {
            PlatformFile(file.token.removePrefix(PATH))
        }
    }

    private fun modified(file: PlatformFile): Long? = try {
        file.lastModified().toEpochMilliseconds().takeIf { it > 0 }
    } catch (_: Exception) {
        null
    }

    private suspend fun <T> guarded(failure: String, block: suspend () -> T): T = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: FileAccessException) {
        throw error
    } catch (error: Exception) {
        throw FileAccessException("$failure. ${reason(error)}", error)
    }

    private fun reason(error: Exception): String {
        val message = error.message.orEmpty()
        return when {
            "denied" in message.lowercase() || "permission" in message.lowercase() -> "The app has no permission for it."
            "no such file" in message.lowercase() || "not found" in message.lowercase() || "not exist" in message.lowercase() ->
                "It may have been moved or deleted."
            else -> message.ifEmpty { "Please try again." }
        }
    }

    private companion object {
        const val BOOKMARK = "bookmark:"
        const val PATH = "path:"
        const val MEGABYTE = 1024L * 1024L
        const val MAX_FILE_SIZE = 100 * MEGABYTE
    }
}
