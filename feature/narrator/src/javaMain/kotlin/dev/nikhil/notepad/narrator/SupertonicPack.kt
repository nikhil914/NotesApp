package dev.nikhil.notepad.narrator

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Where the model comes from. Tests replace it. */
class PackSource(val url: String, val sha256: String, val bytes: Long) {
    companion object {
        val Supertonic3 = PackSource(
            url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
            sha256 = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
            bytes = 128_774_318,
        )
    }
}

/** Downloads, checks and unpacks the natural voices into [folder]. */
class SupertonicPack(
    private val folder: File,
    private val dispatcher: CoroutineDispatcher,
    private val source: PackSource = PackSource.Supertonic3,
) : VoicePack {

    private val model = File(folder, "supertonic-3")
    private val archive = File(folder, "supertonic-3.part")
    private val busy = Mutex()

    val files = SupertonicFiles(model)
    val isReady: Boolean get() = files.isComplete

    private val mutableState = MutableStateFlow(if (isReady) VoicePackState.Ready else VoicePackState.Missing)
    override val state: StateFlow<VoicePackState> = mutableState.asStateFlow()
    override val downloadMegabytes = ((source.bytes + 500_000) / 1_000_000).toInt()

    override suspend fun install() {
        if (!busy.tryLock()) return
        try {
            withContext(dispatcher) {
                if (isReady) return@withContext
                folder.mkdirs()
                if (folder.usableSpace in 1 until source.bytes * 3) throw IOException("There is not enough free space. The voices need about ${downloadMegabytes * 3} MB while installing.")
                download()
                mutableState.value = VoicePackState.Installing
                if (checksum(archive) != source.sha256) {
                    archive.delete()
                    throw IOException("The download was damaged. Please try again.")
                }
                unpack()
                archive.delete()
            }
            mutableState.value = VoicePackState.Ready
        } catch (error: CancellationException) {
            mutableState.value = VoicePackState.Missing
            throw error
        } catch (error: IOException) {
            mutableState.value = VoicePackState.Failed(describe(error))
        } finally {
            busy.unlock()
        }
    }

    override suspend fun remove() = withContext(dispatcher) {
        model.deleteRecursively()
        archive.delete()
        mutableState.value = VoicePackState.Missing
    }

    private suspend fun download() {
        mutableState.value = VoicePackState.Downloading(archive.length().toFloat() / source.bytes)
        if (archive.length() >= source.bytes) return
        val connection = URL(source.url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        if (archive.length() > 0) connection.setRequestProperty("Range", "bytes=${archive.length()}-")
        try {
            val resumed = connection.responseCode == HttpURLConnection.HTTP_PARTIAL
            if (!resumed && connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("The server answered with error ${connection.responseCode}.")
            var done = if (resumed) archive.length() else 0L
            connection.inputStream.use { input ->
                FileOutputStream(archive, resumed).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var shown = -1
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        val percent = (done * 100 / source.bytes).toInt()
                        if (percent != shown) {
                            shown = percent
                            mutableState.value = VoicePackState.Downloading(percent / 100f)
                        }
                    }
                }
            }
            if (done < source.bytes) throw IOException("The connection was lost. Try again to continue where it stopped.")
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun unpack() {
        val temporary = File(folder, "supertonic-3.new")
        temporary.deleteRecursively()
        temporary.mkdirs()
        BZip2CompressorInputStream(archive.inputStream().buffered(256 * 1024)).use { input -> untar(input, temporary) }
        if (!SupertonicFiles(temporary).isComplete) throw IOException("The download is missing files.")
        model.deleteRecursively()
        if (!temporary.renameTo(model)) throw IOException("The voices could not be saved.")
    }

    /** Writes the plain files of a tar archive into [target]. Folders are dropped, so no entry can leave it. */
    private suspend fun untar(input: InputStream, target: File) {
        val header = ByteArray(BLOCK)
        while (readBlock(input, header) && header[0] != 0.toByte()) {
            val name = header.decodeToString(0, 100).substringBefore('\u0000').substringAfterLast('/')
            val size = header.decodeToString(124, 136).trim('\u0000', ' ').toLongOrNull(8) ?: throw IOException("The download is damaged.")
            val isFile = header[156] == '0'.code.toByte() || header[156] == 0.toByte()
            val output = if (isFile && name.isNotEmpty() && !name.startsWith("._")) File(target, name).outputStream() else null
            val buffer = ByteArray(64 * BLOCK)
            output.use {
                var left = size
                while (left > 0) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (count < 0) throw IOException("The download is damaged.")
                    output?.write(buffer, 0, count)
                    left -= count
                }
            }
            val padding = ((BLOCK - size % BLOCK) % BLOCK).toInt()
            if (padding > 0) readBlock(input, ByteArray(padding))
        }
    }

    private fun readBlock(input: InputStream, block: ByteArray): Boolean {
        var filled = 0
        while (filled < block.size) {
            val count = input.read(block, filled, block.size - filled)
            if (count < 0) return false
            filled += count
        }
        return true
    }

    private fun checksum(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private fun describe(error: IOException): String = when (error) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException, is java.net.SocketException ->
            "No connection. Try again to continue where it stopped."
        else -> error.message ?: "The download failed. Please try again."
    }

    private companion object {
        const val BLOCK = 512
        const val TIMEOUT_MILLIS = 20_000
    }
}
