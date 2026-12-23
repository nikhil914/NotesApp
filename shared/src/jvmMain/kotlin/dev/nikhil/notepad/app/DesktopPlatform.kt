package dev.nikhil.notepad.app

import kotlinx.coroutines.Dispatchers
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun desktopPlatform(exit: () -> Unit): AppPlatform {
    val os = System.getProperty("os.name").lowercase()
    val isMac = os.startsWith("mac")
    val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
    return AppPlatform(
        fileSystem = FileSystem.SYSTEM,
        dataDirectory = dataFolder(isMac, isWindows = os.startsWith("windows")).toOkioPath(),
        ioDispatcher = Dispatchers.IO,
        dateTimeText = { LocalDateTime.now().format(format) },
        usesCommandKey = isMac,
        exit = exit,
    )
}

private fun dataFolder(isMac: Boolean, isWindows: Boolean): File {
    val home = System.getProperty("user.home")
    val base = when {
        isMac -> "$home/Library/Application Support"
        isWindows -> System.getenv("LOCALAPPDATA") ?: "$home/AppData/Local"
        else -> System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() } ?: "$home/.local/share"
    }
    return File(base, "Notepad KMP")
}
