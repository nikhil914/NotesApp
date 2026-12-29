package dev.nikhil.notepad.android

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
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
        if (savedInstanceState == null) openFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    override fun onStart() {
        super.onStart()
        app.activity = this
        app.store.resumed()
    }

    override fun onStop() {
        super.onStop()
        if (app.activity === this) app.activity = null
        app.scope.launch {
            app.store.persist()
            // A new activity may have started already, for example after a rotation.
            if (app.activity == null) app.store.paused()
        }
    }

    private fun openFrom(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: return intent.getStringExtra(Intent.EXTRA_TEXT)?.let { app.store.dispatch(AppIntent.OpenSharedText(it)) } ?: Unit
            else -> null
        } ?: return
        app.scope.launch { app.store.dispatch(AppIntent.OpenFile(app.files.reference(PlatformFile(uri)))) }
    }

    /** The app has its own theme setting, which can differ from the system's. */
    private fun matchSystemBars(isDark: Boolean) {
        val style = if (isDark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
