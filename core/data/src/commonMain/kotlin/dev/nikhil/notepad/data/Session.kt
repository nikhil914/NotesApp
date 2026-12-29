package dev.nikhil.notepad.data

import dev.nikhil.notepad.text.EditorAction
import dev.nikhil.notepad.text.LineEnding
import dev.nikhil.notepad.text.MacroStep
import dev.nikhil.notepad.text.TextEncoding
import kotlinx.serialization.Serializable

/**
 * A file the app may open again later. [token] is whatever the platform needs for that: a path, an
 * Android content URI with a saved permission, or an iOS bookmark.
 */
@Serializable
data class FileRef(val token: String, val name: String, val location: String = "") {
    /** Tokens for one file can differ from day to day, but its location does not. */
    fun isSameFileAs(other: FileRef): Boolean =
        token == other.token || (location.isNotEmpty() && location == other.location)
}

@Serializable
data class RecentFile(val file: FileRef, val openedAt: Long)

/**
 * One open tab. When [hasBackup] is true its text lives in a backup file, because it was never
 * saved or has unsaved changes. Otherwise the text is read from [file] again.
 */
@Serializable
data class SavedTab(
    val id: String,
    val title: String,
    val file: FileRef? = null,
    val hasBackup: Boolean = false,
    val encoding: TextEncoding = TextEncoding.Utf8,
    val lineEnding: LineEnding = LineEnding.Lf,
    val languageId: String? = null,
    val anchor: Int = 0,
    val head: Int = 0,
    val topLine: Int = 0,
    val bookmarks: List<Int> = emptyList(),
    val modifiedAt: Long? = null,
    /** The synced note in this tab. */
    val noteId: String? = null,
)

@Serializable
data class SavedSession(
    val tabs: List<SavedTab> = emptyList(),
    val activeId: String? = null,
    /** The book on screen, if any. */
    val book: FileRef? = null,
)

/** A macro in a form that survives new and removed [EditorAction]s. */
@Serializable
data class SavedMacro(val name: String, val steps: List<SavedStep>) {

    @Serializable
    data class SavedStep(val insert: String? = null, val action: String? = null)

    fun toSteps(): List<MacroStep> = steps.mapNotNull { step ->
        step.insert?.let { MacroStep.Insert(it) }
            ?: EditorAction.entries.firstOrNull { it.name == step.action }?.let { MacroStep.Run(it) }
    }

    companion object {
        fun of(name: String, steps: List<MacroStep>) = SavedMacro(
            name,
            steps.map { step ->
                when (step) {
                    is MacroStep.Insert -> SavedStep(insert = step.text)
                    is MacroStep.Run -> SavedStep(action = step.action.name)
                }
            },
        )
    }
}
