package dev.nikhil.notepad.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.text.DateFormat
import java.util.Date

fun androidPlatform(context: Context): AppPlatform {
    val app = context.applicationContext
    return AppPlatform(
        fileSystem = FileSystem.SYSTEM,
        dataDirectory = File(app.filesDir, "notepad").toOkioPath(),
        ioDispatcher = Dispatchers.IO,
        dateTimeText = { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date()) },
        isTouchFirst = true,
        share = { name, bytes -> shareText(app, name, bytes) },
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
