package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.SecretFile
import dev.nikhil.notepad.narrator.DesktopAudioOutput
import dev.nikhil.notepad.narrator.DesktopSupertonic
import dev.nikhil.notepad.narrator.ElevenLabs
import dev.nikhil.notepad.narrator.NaturalVoices
import dev.nikhil.notepad.narrator.SupertonicPack
import dev.nikhil.notepad.narrator.SynthesizedSpeech
import dev.nikhil.notepad.narrator.UrlHttpCaller
import dev.nikhil.notepad.reader.PdfBoxEngine
import dev.nikhil.notepad.reader.UrlWebSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    val folder = dataFolder(isMac, isWindows = os.startsWith("windows"))
    return AppPlatform(
        fileSystem = FileSystem.SYSTEM,
        dataDirectory = folder.toOkioPath(),
        ioDispatcher = Dispatchers.IO,
        dateTimeText = { LocalDateTime.now().format(format) },
        usesCommandKey = isMac,
        exit = exit,
        speech = desktopSpeech(folder),
        pdf = PdfBoxEngine(),
        web = UrlWebSource(Dispatchers.IO),
        sync = desktopSync(folder),
    )
}

private fun desktopSpeech(folder: File): SpeechSupport {
    val pack = SupertonicPack(File(folder, "voices"), Dispatchers.IO)
    val key = SecretFile(FileSystem.SYSTEM, File(folder, "elevenlabs.key").toOkioPath(), Dispatchers.IO)
    val output = DesktopAudioOutput()
    val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    return SpeechSupport(
        providers = listOf(
            SynthesizedSpeech(NaturalVoices(pack, oneAtATime, ::DesktopSupertonic), output),
            SynthesizedSpeech(ElevenLabs(UrlHttpCaller(Dispatchers.IO), key::read), output),
        ),
        pack = pack,
        onlineKey = key,
        finish = { withContext(oneAtATime) {} },
    )
}

private fun dataFolder(isMac: Boolean, isWindows: Boolean): File {
    val home = System.getProperty("user.home")
    val base = when {
        isMac -> "$home/Library/Application Support"
        isWindows -> System.getenv("LOCALAPPDATA") ?: "$home/AppData/Local"
        else -> System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() } ?: "$home/.local/share"
    }
    // The Windows installer puts the program itself into "NoteRead" in the same place.
    return File(base, if (isWindows) "NoteRead Data" else "NoteRead")
}
