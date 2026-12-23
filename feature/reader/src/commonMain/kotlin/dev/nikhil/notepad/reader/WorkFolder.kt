package dev.nikhil.notepad.reader

import okio.FileSystem
import okio.IOException
import okio.Path

/** Holds a copy of the open book, because a picked file may only be readable once. */
class WorkFolder(private val fileSystem: FileSystem, private val folder: Path) {

    /** Replaces the book that was here before. */
    fun save(extension: String, bytes: ByteArray): Path {
        fileSystem.createDirectories(folder)
        for (old in fileSystem.list(folder)) {
            try {
                fileSystem.delete(old)
            } catch (_: IOException) {
                // Windows keeps a file while something still reads it. The next book gets another name then.
            }
        }
        val copy = generateSequence(1) { it + 1 }.map { folder / (if (it == 1) "open.$extension" else "open-$it.$extension") }
            .first { !fileSystem.exists(it) }
        fileSystem.write(copy) { write(bytes) }
        return copy
    }

    fun load(extension: String): ByteArray? = try {
        fileSystem.listOrNull(folder).orEmpty()
            .filter { it.name.endsWith(".$extension") }
            .maxByOrNull { fileSystem.metadataOrNull(it)?.lastModifiedAtMillis ?: 0 }
            ?.let { path -> fileSystem.read(path) { readByteArray() } }
    } catch (_: IOException) {
        null
    }
}
