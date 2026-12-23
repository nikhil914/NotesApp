package dev.nikhil.notepad.app

import kotlinx.coroutines.CoroutineDispatcher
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
)
