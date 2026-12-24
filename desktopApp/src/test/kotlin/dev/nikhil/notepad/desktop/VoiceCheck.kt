package dev.nikhil.notepad.desktop

import dev.nikhil.notepad.narrator.DesktopSupertonic
import dev.nikhil.notepad.narrator.SupertonicPack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class VoiceCheck {
    @Test
    fun theNaturalVoicesSpeak() = runBlocking {
        val pack = SupertonicPack(File(System.getenv("LOCALAPPDATA"), "NoteRead Data/voices"), Dispatchers.IO)
        pack.install()
        assertTrue(pack.isReady, pack.state.value.toString())
        val clip = DesktopSupertonic(pack.files, 4).generate("Call me Ishmael. Some years ago, never mind how long.", 0, 1f, 8, "en")
        val seconds = clip.samples.size.toFloat() / clip.sampleRate
        File("../shots").mkdirs()
        File("../shots/voice.txt").writeText("$seconds s, loudest ${clip.samples.max()}")
        assertTrue(seconds > 2)
    }
}
