package dev.nikhil.notepad.desktop

import java.io.File
import java.net.InetAddress
import java.net.Socket
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SingleInstanceTest {
    private val directory = createTempDirectory("np").toFile()

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun aLaterLaunchHandsItsFilesOver() {
        val first = SingleInstance(directory)
        assertTrue(first.claimOrHandOver(emptyList()))
        val files = listOf(File("/tmp/first note.txt"), File("/tmp/नोट.txt"))
        assertFalse(SingleInstance(directory).claimOrHandOver(files))
        assertEquals(files.map { it.absoluteFile }, first.requests.tryReceive().getOrNull())
    }

    @Test
    fun aLaunchWithoutFilesStillReachesTheRunningApp() {
        val first = SingleInstance(directory)
        assertTrue(first.claimOrHandOver(emptyList()))
        assertFalse(SingleInstance(directory).claimOrHandOver(emptyList()))
        assertEquals(emptyList(), first.requests.tryReceive().getOrNull())
    }

    @Test
    fun aPortLeftByACrashIsReplaced() {
        File(directory, "open.port").writeText("1 old")
        assertTrue(SingleInstance(directory).claimOrHandOver(emptyList()))
        assertFalse(SingleInstance(directory).claimOrHandOver(emptyList()))
    }

    @Test
    fun aCallWithoutTheKeyIsIgnored() {
        val first = SingleInstance(directory)
        assertTrue(first.claimOrHandOver(emptyList()))
        val port = File(directory, "open.port").readText().substringBefore(' ').toInt()
        Socket(InetAddress.getLoopbackAddress(), port).use {
            it.getOutputStream().write("wrong\u0000/tmp/file.txt".encodeToByteArray())
            it.shutdownOutput()
            assertEquals(-1, it.getInputStream().read())
        }
        assertNull(first.requests.tryReceive().getOrNull())
    }
}
