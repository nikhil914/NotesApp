package dev.nikhil.notepad.app

import dev.nikhil.notepad.sync.BrowserSignIn
import dev.nikhil.notepad.sync.JavaCrypto
import dev.nikhil.notepad.sync.SyncConfig
import dev.nikhil.notepad.sync.SyncLog
import dev.nikhil.notepad.sync.SyncStorage
import dev.nikhil.notepad.sync.UrlSyncConnection
import kotlinx.coroutines.Dispatchers
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

internal fun desktopSync(folder: File): SyncSupport? {
    val config = SyncConfig.builtIn?.takeIf { it.desktopClientId.isNotEmpty() } ?: return null
    return SyncSupport(
        config.address,
        UrlSyncConnection(Dispatchers.IO),
        JavaCrypto(Dispatchers.Default),
        BrowserSignIn(config, Dispatchers.IO),
        SyncStorage(FileSystem.SYSTEM, File(folder, "sync").toOkioPath(), Dispatchers.IO),
        SyncLog(FileSystem.SYSTEM, File(folder, "sync-log.txt").toOkioPath()),
    )
}
