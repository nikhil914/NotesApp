package dev.nikhil.notepad.android

import android.app.Activity
import android.app.Application
import dev.nikhil.notepad.app.AppPlatform
import dev.nikhil.notepad.app.FileKitDocumentFiles
import dev.nikhil.notepad.app.NotepadStore
import dev.nikhil.notepad.app.androidPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Owns the store, so open tabs outlive the activity. */
class NotepadApplication : Application() {
    val scope: CoroutineScope = MainScope()

    /** Set while the app is on screen. */
    var activity: Activity? = null

    lateinit var platform: AppPlatform
        private set
    lateinit var files: FileKitDocumentFiles
        private set
    lateinit var store: NotepadStore
        private set

    override fun onCreate() {
        super.onCreate()
        platform = androidPlatform(this) { activity }
        files = FileKitDocumentFiles(platform.ioDispatcher)
        store = platform.createStore(files, scope)
        scope.launch {
            // Speech can only go on in the background when this starts while the app is on screen.
            store.narration.map { it.isPlaying }.distinctUntilChanged().collect { if (it) NarrationService.startOrPause(this@NotepadApplication, store) }
        }
    }
}
