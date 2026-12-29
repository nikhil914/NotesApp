package dev.nikhil.notepad.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.nikhil.notepad.app.AppIntent
import dev.nikhil.notepad.app.FileKitDocumentFiles
import dev.nikhil.notepad.app.desktopPlatform
import dev.nikhil.notepad.app.ui.NotepadApp
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Frame
import java.awt.desktop.OpenFilesHandler
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import javax.imageio.ImageIO

fun main(arguments: Array<String>) {
    FileKit.init(appId = "dev.nikhil.notepad")
    val paths = arguments.map { File(it).absoluteFile }
    val instance = SingleInstance(File(desktopPlatform(exit = {}).dataDirectory.toString()))
    if (!instance.claimOrHandOver(paths)) return
    val scope = MainScope()
    application {
        val app = remember {
            DesktopApp(scope, ::exitApplication).also { it.open(paths) }
        }
        LaunchedEffect(Unit) { app.listenForFiles() }

        val state by app.store.state.collectAsState()
        val tab = state.currentTab
        val title = if (tab == null) "NoteRead" else (if (tab.isModified) "*" else "") + tab.title + " - NoteRead"
        Window(onCloseRequest = app::quit, state = rememberWindowState(size = DpSize(1000.dp, 700.dp)), title = title) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(360, 320)
                window.iconImage = ImageIO.read(DesktopApp::class.java.getResource("/icon.png"))
            }
            DisposableEffect(Unit) {
                val listener = object : WindowAdapter() {
                    override fun windowGainedFocus(event: WindowEvent) = app.store.resumed()
                    override fun windowLostFocus(event: WindowEvent) = app.store.paused()
                }
                window.addWindowFocusListener(listener)
                onDispose { window.removeWindowFocusListener(listener) }
            }
            LaunchedEffect(Unit) {
                for (handedOver in instance.requests) {
                    app.open(handedOver)
                    window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
                    window.toFront()
                }
            }
            NotepadApp(app.store, app.platform)
        }
    }
}

private class DesktopApp(private val scope: CoroutineScope, private val exit: () -> Unit) {
    val platform = desktopPlatform(::quit)
    private val files = FileKitDocumentFiles(platform.ioDispatcher)
    val store = platform.createStore(files, scope)

    fun open(paths: List<File>) {
        scope.launch {
            for (path in paths) store.dispatch(AppIntent.OpenFile(files.reference(PlatformFile(path.absoluteFile))))
        }
    }

    /** macOS hands over files as events. Other systems pass them as arguments. */
    fun listenForFiles() {
        if (!Desktop.isDesktopSupported()) return
        val desktop = Desktop.getDesktop()
        if (desktop.isSupported(Desktop.Action.APP_OPEN_FILE)) desktop.setOpenFileHandler(OpenFilesHandler { open(it.files) })
    }

    /** Unsaved text goes into the session, so closing never has to ask. */
    fun quit() {
        scope.launch {
            store.shutDown()
            exit()
        }
    }
}
