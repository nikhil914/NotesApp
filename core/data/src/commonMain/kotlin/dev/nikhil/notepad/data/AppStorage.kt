package dev.nikhil.notepad.data

import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.Rope
import dev.nikhil.notepad.text.TextCodec
import dev.nikhil.notepad.text.TextEncoding
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * The app's private files: settings, recent files, macros, places in books, and the session with its backups.
 *
 * Files are written beside the old one and then moved over it, so a crash in the middle of a save
 * leaves the previous version. Unreadable files count as missing instead of stopping the app.
 */
class AppStorage(
    private val fileSystem: FileSystem,
    private val directory: Path,
    private val dispatcher: CoroutineDispatcher,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val lock = Mutex()
    private val backups = directory / "backups"

    suspend fun loadSettings(): Settings = read("settings.json", Settings.serializer()) ?: Settings()

    suspend fun saveSettings(settings: Settings) = write("settings.json", Settings.serializer(), settings)

    suspend fun loadRecentFiles(): List<RecentFile> = read("recent.json", ListSerializer(RecentFile.serializer())).orEmpty()

    suspend fun saveRecentFiles(files: List<RecentFile>) = write("recent.json", ListSerializer(RecentFile.serializer()), files)

    suspend fun loadMacros(): List<SavedMacro> = read("macros.json", ListSerializer(SavedMacro.serializer())).orEmpty()

    suspend fun saveMacros(macros: List<SavedMacro>) = write("macros.json", ListSerializer(SavedMacro.serializer()), macros)

    suspend fun loadSession(): SavedSession = read("session.json", SavedSession.serializer()) ?: SavedSession()

    /**
     * Saves the session. [changedBackups] holds only texts that changed since the last call.
     * Backups are written first, so the session never points at text that is not there.
     */
    suspend fun saveSession(session: SavedSession, changedBackups: Map<String, Rope>) = locked {
        for ((id, text) in changedBackups) {
            val bytes = TextCodec.encode(text, TextEncoding.Utf8, LineEnding.Lf).bytes
            replaceFile(backups / backupName(id), bytes)
        }
        replaceFile(directory / "session.json", json.encodeToString(SavedSession.serializer(), session).encodeToByteArray())
        val keep = session.tabs.filter { it.hasBackup }.map { backupName(it.id) }.toSet()
        fileSystem.listOrNull(backups).orEmpty().filter { it.name !in keep }.forEach { fileSystem.delete(it) }
    }

    suspend fun loadBackup(id: String): Rope? = locked {
        try {
            TextCodec.decode(fileSystem.read(backups / backupName(id)) { readByteArray() }, TextEncoding.Utf8).text
        } catch (_: IOException) {
            null
        }
    }

    /** @param id letters and digits only. */
    suspend fun loadBook(id: String): SavedBook? = read("books/$id.json", SavedBook.serializer())

    suspend fun saveBook(book: SavedBook) = write("books/${book.id}.json", SavedBook.serializer(), book)

    /** @return why the last sign-in failed, empty when the app ended in the middle of one, or null when there is nothing to tell. */
    suspend fun loadSignInProblem(): String? = read(SIGN_IN_FILE, String.serializer())

    suspend fun saveSignInProblem(problem: String?) {
        if (problem != null) return write(SIGN_IN_FILE, String.serializer(), problem)
        locked { fileSystem.delete(directory / SIGN_IN_FILE, mustExist = false) }
    }

    private suspend fun <T> read(name: String, serializer: KSerializer<T>): T? = locked {
        try {
            json.decodeFromString(serializer, fileSystem.read(directory / name) { readUtf8() })
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        }
    }

    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T) = locked {
        replaceFile(directory / name, json.encodeToString(serializer, value).encodeToByteArray())
    }

    private fun replaceFile(path: Path, bytes: ByteArray) {
        val parent = path.parent ?: directory
        fileSystem.createDirectories(parent)
        val temporary = parent / "${path.name}.tmp"
        fileSystem.write(temporary) { write(bytes) }
        fileSystem.atomicMove(temporary, path)
    }

    private fun backupName(id: String) = id.filter { it.isLetterOrDigit() || it == '-' } + ".txt"

    private suspend fun <T> locked(block: () -> T): T = withContext(dispatcher) { lock.withLock { block() } }

    private companion object {
        const val SIGN_IN_FILE = "sign-in.json"
    }
}

/** Newest first, one entry per file. */
fun List<RecentFile>.withOpened(file: FileRef, openedAt: Long, limit: Int = 20): List<RecentFile> =
    (listOf(RecentFile(file, openedAt)) + filterNot { it.file.isSameFileAs(file) }).take(limit)
