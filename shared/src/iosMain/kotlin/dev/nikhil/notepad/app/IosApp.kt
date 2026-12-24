package dev.nikhil.notepad.app

import androidx.compose.ui.window.ComposeUIViewController
import dev.nikhil.notepad.app.ui.NotepadApp
import dev.nikhil.notepad.data.SecretFile
import dev.nikhil.notepad.narrator.ElevenLabs
import dev.nikhil.notepad.narrator.IosAudioOutput
import dev.nikhil.notepad.narrator.IosDeviceVoices
import dev.nikhil.notepad.narrator.IosHttpCaller
import dev.nikhil.notepad.narrator.SynthesizedSpeech
import dev.nikhil.notepad.reader.IosWebSource
import dev.nikhil.notepad.reader.PdfKitEngine
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController

/** The part of the app that Swift talks to. */
object IosApp {
    private val platform = iosPlatform()
    private val scope = MainScope()
    private val files = FileKitDocumentFiles(platform.ioDispatcher)
    private val store = platform.createStore(files, scope)

    fun viewController(): UIViewController = ComposeUIViewController { NotepadApp(store, platform) }

    /** For files opened from the Files app or shared by another one. */
    fun open(url: NSURL) {
        scope.launch { store.dispatch(AppIntent.OpenFile(files.reference(PlatformFile(url)))) }
    }

    /** Writes unsaved text. iOS may end the app at any time after it leaves the screen. */
    fun saveSession(onDone: () -> Unit) {
        scope.launch {
            store.persist()
            onDone()
        }
    }
}

private fun iosPlatform(): AppPlatform {
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    val format = NSDateFormatter().apply {
        dateStyle = NSDateFormatterShortStyle
        timeStyle = NSDateFormatterShortStyle
    }
    return AppPlatform(
        fileSystem = FileSystem.SYSTEM,
        dataDirectory = support.toPath() / "notepad",
        ioDispatcher = Dispatchers.IO,
        dateTimeText = { format.stringFromDate(NSDate()) },
        usesCommandKey = true,
        isTouchFirst = true,
        share = ::shareText,
        speech = iosSpeech(support),
        pdf = PdfKitEngine(),
        web = IosWebSource(),
    )
}

private fun iosSpeech(folder: String): SpeechSupport {
    val key = SecretFile(FileSystem.SYSTEM, privateFolder("$folder/private").toPath() / "elevenlabs.key", Dispatchers.IO)
    return SpeechSupport(
        providers = listOf(IosDeviceVoices(), SynthesizedSpeech(ElevenLabs(IosHttpCaller(), key::read), IosAudioOutput())),
        onlineKey = key,
    )
}

/** Makes a folder that is left out of backups. */
@OptIn(ExperimentalForeignApi::class)
private fun privateFolder(path: String): String {
    NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    return path
}

@OptIn(ExperimentalForeignApi::class)
private suspend fun shareText(name: String, bytes: ByteArray) {
    val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + name.replace('/', '_'))
    withContext(Dispatchers.IO) {
        val saved = bytes.toNSData().writeToURL(url, atomically = true)
        if (!saved) throw FileAccessException("Could not prepare the file.")
    }
    val window = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { it.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }
    val root = window?.rootViewController ?: return
    val sheet = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
    // An iPad shows this as a popover, which needs something to point at.
    sheet.popoverPresentationController?.sourceView = root.view
    root.presentViewController(sheet, animated = true, completion = null)
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }
