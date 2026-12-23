package dev.nikhil.notepad.data

import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.MacroStep
import dev.nikhil.notepad.text.Rope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AppStorageTest {
    private val files = FakeFileSystem()
    private val directory = "/app".toPath()

    private fun TestScope.storage() = AppStorage(files, directory, StandardTestDispatcher(testScheduler))

    @Test
    fun missingFilesGiveDefaults() = runTest {
        assertEquals(Settings(), storage().loadSettings())
        assertEquals(SavedSession(), storage().loadSession())
        assertNull(storage().loadBackup("a"))
    }

    @Test
    fun damagedOrNewerSettingsDoNotBreakStartup() = runTest {
        files.createDirectories(directory)
        files.write(directory / "settings.json") { writeUtf8("{broken") }
        assertEquals(Settings(), storage().loadSettings())
        files.write(directory / "settings.json") { writeUtf8("""{"fontSize":20,"theme":"Sepia","later":1}""") }
        assertEquals(Settings(fontSize = 20), storage().loadSettings())
    }

    @Test
    fun sessionKeepsUnsavedTextAndDropsOldBackups() = runTest {
        val storage = storage()
        val first = SavedTab("one", "Untitled", hasBackup = true, bookmarks = listOf(2))
        val second = SavedTab("two", "b.txt", FileRef("/b.txt", "b.txt"), hasBackup = true)
        storage.saveSession(SavedSession(listOf(first, second), "two"), mapOf("one" to Rope.of("a\nb"), "two" to Rope.of("c")))
        assertEquals(listOf(first, second), storage.loadSession().tabs)
        assertEquals("a\nb", storage.loadBackup("one").toString())

        storage.saveSession(SavedSession(listOf(first), "one"), emptyMap())
        assertEquals("a\nb", storage.loadBackup("one").toString())
        assertFalse(files.exists(directory / "backups" / "two.txt"))
    }

    @Test
    fun macrosSkipUnknownActions() {
        val steps = listOf(MacroStep.Insert("x"), MacroStep.Run(EditorAction.MoveDown))
        val saved = SavedMacro.of("m", steps)
        assertEquals(steps, saved.toSteps())
        assertEquals(steps, saved.copy(steps = saved.steps + SavedMacro.SavedStep(action = "Gone")).toSteps())
    }

    @Test
    fun recentFilesHaveNoDuplicates() {
        val a = FileRef("a", "a.txt")
        val b = FileRef("b", "b.txt")
        val list = emptyList<RecentFile>().withOpened(a, 1).withOpened(b, 2).withOpened(a, 3)
        assertEquals(listOf(a, b), list.map { it.file })
        assertEquals(3, list.first().openedAt)
    }
}
