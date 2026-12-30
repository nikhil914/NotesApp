package dev.nikhil.notepad.app

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dev.nikhil.notepad.data.SecretFile
import dev.nikhil.notepad.narrator.AndroidAudioOutput
import dev.nikhil.notepad.narrator.AndroidDeviceVoices
import dev.nikhil.notepad.narrator.AndroidSupertonic
import dev.nikhil.notepad.narrator.ElevenLabs
import dev.nikhil.notepad.narrator.NaturalVoices
import dev.nikhil.notepad.narrator.SupertonicPack
import dev.nikhil.notepad.narrator.SynthesizedSpeech
import dev.nikhil.notepad.narrator.UrlHttpCaller
import dev.nikhil.notepad.reader.PdfiumEngine
import dev.nikhil.notepad.reader.UrlWebSource
import dev.nikhil.notepad.sync.AndroidSyncDetails
import dev.nikhil.notepad.sync.CredentialSignIn
import dev.nikhil.notepad.sync.JavaCrypto
import dev.nikhil.notepad.sync.SyncConfig
import dev.nikhil.notepad.sync.SyncLog
import dev.nikhil.notepad.sync.SyncStorage
import dev.nikhil.notepad.sync.UrlSyncConnection
import dev.nikhil.notepad.translate.MlKitEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.text.DateFormat
import java.util.Date

/** @param activity the one on screen, for windows that have to open on top of it. */
fun androidPlatform(context: Context, activity: () -> Activity?): AppPlatform {
    val app = context.applicationContext
    return AppPlatform(
        fileSystem = FileSystem.SYSTEM,
        dataDirectory = File(app.filesDir, "notepad").toOkioPath(),
        ioDispatcher = Dispatchers.IO,
        dateTimeText = { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date()) },
        isTouchFirst = true,
        share = { name, bytes -> shareText(app, name, bytes) },
        speech = androidSpeech(app),
        pdf = PdfiumEngine(),
        translator = MlKitEngine(app),
        web = UrlWebSource(Dispatchers.IO),
        // Android stops backing up an app that has more than 25 MB, and notes matter more than pages that can be fetched again.
        webFolder = File(app.noBackupFilesDir, "web-books").toOkioPath(),
        sync = androidSync(app, activity),
        version = app.packageManager.getPackageInfo(app.packageName, 0).versionName,
    )
}

/** A second device that starts from a backup of this one needs its own session, so nothing of this goes into backups. */
private fun androidSync(context: Context, activity: () -> Activity?): SyncSupport? {
    val config = SyncConfig.builtIn?.takeIf { it.webClientId.isNotEmpty() } ?: return null
    val log = SyncLog(FileSystem.SYSTEM, File(context.noBackupFilesDir, "sync-log.txt").toOkioPath(), AndroidSyncDetails(context, config))
    (context as? Application)?.let { AndroidSyncDetails.watch(it, log) }
    return SyncSupport(
        config.address,
        UrlSyncConnection(Dispatchers.IO),
        JavaCrypto(Dispatchers.Default),
        CredentialSignIn(context, config, log, activity),
        SyncStorage(FileSystem.SYSTEM, File(context.noBackupFilesDir, "sync").toOkioPath(), Dispatchers.IO),
        log,
    )
}

/** The voices and the key stay out of backups: one is large, the other is secret. */
private fun androidSpeech(context: Context): SpeechSupport {
    val folder = context.noBackupFilesDir
    val pack = SupertonicPack(File(folder, "voices"), Dispatchers.IO)
    val key = SecretFile(FileSystem.SYSTEM, File(folder, "elevenlabs.key").toOkioPath(), Dispatchers.IO)
    val output = AndroidAudioOutput()
    return SpeechSupport(
        providers = listOf(
            SynthesizedSpeech(NaturalVoices(pack, Dispatchers.IO.limitedParallelism(1), ::AndroidSupertonic), output),
            AndroidDeviceVoices(context),
            SynthesizedSpeech(ElevenLabs(UrlHttpCaller(Dispatchers.IO), key::read), output),
        ),
        pack = pack,
        onlineKey = key,
    )
}

private suspend fun shareText(context: Context, name: String, bytes: ByteArray) {
    val uri: Uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, SHARED_FOLDER).apply { 
            deleteRecursively()
            mkdirs()
         }
        val file = File(folder, name.replace('/', '_')).apply { writeBytes(bytes) }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet reads the permission for its preview from here.
        .apply { clipData = ClipData.newRawUri(name, uri) }
    try {
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (error: ActivityNotFoundException) {
        throw FileAccessException("No app can receive the file.", error)
    }
}

/** Has to match `res/xml/file_paths.xml` in the Android app. */
private const val SHARED_FOLDER = "shared"
