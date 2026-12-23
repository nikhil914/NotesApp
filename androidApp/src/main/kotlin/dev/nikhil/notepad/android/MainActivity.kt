package dev.nikhil.notepad.android

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.ui.NotepadApp
import dev.nikhil.notepad.app.ui.backIntent
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.init
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app: NotepadApplication get() = application as NotepadApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FileKit.init(this)
        enableEdgeToEdge()
        setContent {
            NotepadApp(app.store, app.platform, onThemeChange = ::matchSystemBars)
            val state by app.store.state.collectAsState()
            val back = backIntent(state)
            BackHandler(enabled = back != null) { back?.let(app.store::dispatch) }
        }
        // After a rebuild the intent is an old one that was handled already.
        if (savedInstanceState == null) openFileFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFileFrom(intent)
    }

    override fun onStop() {
        super.onStop()
        app.scope.launch { app.store.persist() }
    }

    private fun openFileFrom(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_EDIT) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = intent.data ?: return
        app.scope.launch { app.store.dispatch(AppIntent.OpenFile(app.files.reference(PlatformFile(uri)))) }
    }

    /** The app has its own theme setting, which can differ from the system's. */
    private fun matchSystemBars(isDark: Boolean) {
        val style = if (isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
