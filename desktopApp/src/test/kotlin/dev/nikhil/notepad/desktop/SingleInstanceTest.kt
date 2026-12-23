package dev.nikhil.notepad.desktop

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun aSocketLeftByACrashIsReplaced() {
        File(directory, "open.sock").writeText("")
        assertTrue(SingleInstance(directory).claimOrHandOver(emptyList()))
        assertFalse(SingleInstance(directory).claimOrHandOver(emptyList()))
    }
}
