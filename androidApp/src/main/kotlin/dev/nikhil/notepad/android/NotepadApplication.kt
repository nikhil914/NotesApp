package dev.nikhil.notepad.android

import android.app.Application
import dev.nikhil.notepad.app.AppPlatform
import dev.nikhil.notepad.app.FileKitDocumentFiles
import dev.nikhil.notepad.app.NotepadStore
import dev.nikhil.notepad.app.androidPlatform
import dev.nikhil.notepad.data.AppStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope

/** Owns the store, so open tabs outlive the activity. */
class NotepadApplication : Application() {
    val scope: CoroutineScope = MainScope()

    lateinit var platform: AppPlatform
        private set
    lateinit var files: FileKitDocumentFiles
        private set
    lateinit var store: NotepadStore
        private set

    override fun onCreate() {
        super.onCreate()
        platform = androidPlatform(this)
        files = FileKitDocumentFiles(platform.ioDispatcher)
        store = NotepadStore(
            storage = AppStorage(platform.fileSystem, platform.dataDirectory, platform.ioDispatcher),
            files = files,
            scope = scope,
            dateTimeText = platform.dateTimeText,
            share = platform.share,
        )
    }
}
