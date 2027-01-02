package dev.nikhil.notepad.app

import dev.nikhil.notepad.data.FileRef
import dev.nikhil.notepad.sync.StoredFile
import dev.nikhil.notepad.sync.SyncEngine
import dev.nikhil.notepad.sync.SyncException
import dev.nikhil.notepad.sync.SyncFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * @property files null until the server answered.
 * @property used bytes that the files of all developers take, out of [total].
 * @property activity what is going on, such as an upload.
 */
data class DeveloperState(
    val files: List<StoredFile>? = null,
    val used: Long = 0,
    val total: Long = 0,
    val activity: String? = null,
    val problem: String? = null,
)

sealed interface DeveloperIntent : AppIntent {
    data object Show : DeveloperIntent
    data class TurnOn(val code: String) : DeveloperIntent
    data object TurnOff : DeveloperIntent
    data object Upload : DeveloperIntent
    data class Download(val file: StoredFile) : DeveloperIntent
    data class Delete(val id: String) : DeveloperIntent

    /** Ends an upload or download. */
    data object Stop : DeveloperIntent
}

/**
 * Files of any kind on the server, for accounts that gave the access code.
 *
 * The server checks every request by itself. What the app shows or hides is not what keeps others out.
 */
internal class DeveloperMode(
    private val state: MutableStateFlow<AppState>,
    private val sync: Sync,
    private val files: DocumentFiles,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
) {
    private var running: Job? = null

    suspend fun handle(intent: DeveloperIntent) {
        val engine = sync.engine?.takeIf { it.canSync } ?: return
        when (intent) {
            DeveloperIntent.Show -> {
                state.update { it.copy(dialog = AppDialog.DeveloperFiles, developer = it.developer.copy(problem = null)) }
                if (state.value.sync.isDeveloper) run("Loading…") { load(engine) }
            }
            is DeveloperIntent.TurnOn -> run("Checking the code…") {
                sync.lock.withLock { engine.turnOnDeveloper(intent.code) }
                sync.show()
                load(engine)
            }
            DeveloperIntent.TurnOff -> run("Turning off…") {
                sync.lock.withLock { engine.turnOffDeveloper() }
                sync.show()
                state.update { it.copy(dialog = null, developer = DeveloperState()) }
            }
            DeveloperIntent.Upload -> if (running?.isActive != true) {
                val picked = files.pickToOpen()
                if (picked.isNotEmpty()) run("Uploading…") { upload(engine, picked) }
            }
            is DeveloperIntent.Download -> if (running?.isActive != true) {
                val target = files.pickToSave(intent.file.name) ?: return
                run("Downloading ${intent.file.name}…") {
                    files.write(target, engine.files.download(intent.file.id))
                    notify("Saved ${target.name}.")
                }
            }
            is DeveloperIntent.Delete -> {
                state.update { it.copy(dialog = AppDialog.DeveloperFiles) }
                run("Deleting…") {
                    engine.files.delete(intent.id)
                    load(engine)
                }
            }
            DeveloperIntent.Stop -> running?.cancel()
        }
    }

    /** One file that does not work is no reason to leave out the others. */
    private suspend fun upload(engine: SyncEngine, picked: List<FileRef>) {
        val problems = ArrayList<String>()
        for ((index, file) in picked.withIndex()) {
            show(if (picked.size == 1) "Uploading ${file.name}…" else "Uploading ${file.name}, ${index + 1} of ${picked.size}…")
            try {
                if ((files.size(file) ?: 0) > SyncFiles.MAX_SIZE) throw SyncFiles.tooLarge(file.name)
                engine.files.upload(file.name, files.read(file).bytes)
            } catch (error: FileAccessException) {
                problems += error.message.orEmpty()
            } catch (error: SyncException) {
                if (error.problem != SyncException.Problem.Other) throw error
                problems += error.message.orEmpty()
            }
        }
        load(engine)
        if (problems.isNotEmpty()) state.update { it.copy(developer = it.developer.copy(problem = problems.distinct().joinToString("\n"))) }
    }

    private suspend fun load(engine: SyncEngine) {
        val stored = engine.files.list()
        state.update { it.copy(developer = it.developer.copy(files = stored.files, used = stored.used, total = stored.total)) }
    }

    private fun show(activity: String?) = state.update { it.copy(developer = it.developer.copy(activity = activity)) }

    private fun run(activity: String, block: suspend () -> Unit) {
        if (running?.isActive == true) return
        state.update { it.copy(developer = it.developer.copy(activity = activity, problem = null)) }
        running = scope.launch {
            val problem = try {
                block()
                null
            } catch (error: SyncException) {
                if (error.problem == SyncException.Problem.NotDeveloper) ended()
                error.message
            } catch (error: FileAccessException) {
                error.message
            } finally {
                show(null)
            }
            if (problem != null) {
                state.update { it.copy(developer = it.developer.copy(problem = problem)) }
                if (state.value.dialog != AppDialog.DeveloperFiles) notify(problem)
            }
        }
    }

    private suspend fun ended() {
        sync.lock.withLock { sync.engine?.developerEnded() }
        sync.show()
        state.update { it.copy(developer = DeveloperState()) }
    }

    /** Uploads go on without the window. */
    fun dialogClosed() {
        if (running?.isActive != true) state.update { it.copy(developer = DeveloperState()) }
    }
}
