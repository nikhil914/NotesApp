package dev.nikhil.notepad.narrator

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SupertonicPackTest {

    private val folder = Files.createTempDirectory("voices").toFile()
    private val names = listOf(
        "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx",
        "tts.json", "unicode_indexer.bin", "voice.bin",
    )
    private val archive = archive(names)
    private val ranges = mutableListOf<String?>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            exchange.sendResponseHeaders(if (range == null) 200 else 206, (archive.size - from).toLong())
            exchange.responseBody.use { it.write(archive, from, archive.size - from) }
        }
        start()
    }

    @AfterTest
    fun cleanUp() {
        server.stop(0)
        folder.deleteRecursively()
    }

    private fun archive(files: List<String>): ByteArray {
        val tar = ByteArrayOutputStream()
        for (name in files) {
            val content = ByteArray(700) { name.length.toByte() }
            val header = ByteArray(512)
            "model/$name".encodeToByteArray().copyInto(header)
            content.size.toString(8).padStart(11, '0').encodeToByteArray().copyInto(header, 124)
            header[156] = '0'.code.toByte()
            tar.write(header)
            tar.write(content.copyOf(1_024))
        }
        tar.write(ByteArray(1_024))
        return ByteArrayOutputStream().also { out -> BZip2CompressorOutputStream(out).use { it.write(tar.toByteArray()) } }.toByteArray()
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun pack(sha: String = sha(archive)) =
        SupertonicPack(folder, Dispatchers.IO, PackSource("http://127.0.0.1:${server.address.port}/", sha, archive.size.toLong()))

    @Test
    fun installsAndRemoves() = runBlocking {
        val pack = pack()
        assertEquals(VoicePackState.Missing, pack.state.value)
        pack.install()
        assertEquals(VoicePackState.Ready, pack.state.value)
        assertEquals(700, pack.files.voices.length())
        assertEquals(listOf("supertonic-3"), folder.list()!!.toList())
        assertEquals(VoicePackState.Ready, pack().state.value)
        pack.remove()
        assertFalse(pack.isReady)
    }

    @Test
    fun continuesAnInterruptedDownload() = runBlocking {
        File(folder, "supertonic-3.part").writeBytes(archive.copyOf(100))
        val pack = pack()
        pack.install()
        assertTrue(pack.isReady)
        assertEquals(listOf<String?>("bytes=100-"), ranges)
    }

    @Test
    fun rejectsADamagedDownload() = runBlocking {
        val pack = pack(sha = "0".repeat(64))
        pack.install()
        assertIs<VoicePackState.Failed>(pack.state.value)
        assertTrue(folder.list()!!.isEmpty())
    }

    @Test
    fun lowersTheQualityOnlyOnSlowDevices() {
        val fast = Quality().apply { repeat(5) { record(1f, 4f) } }
        assertEquals(Quality.BEST, fast.steps)
        val slow = Quality().apply {
            record(4f, 4f)
            record(1f, 4f)
            record(4f, 4f)
        }
        assertEquals(Quality.BEST, slow.steps)
        slow.record(4f, 4f)
        assertEquals(Quality.FAST, slow.steps)
    }
}
