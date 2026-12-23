package dev.nikhil.notepad.desktop

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.File
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.StandardOpenOption
import kotlin.concurrent.thread

/**
 * Keeps one running app per user. Windows and Linux start a new process for every file opened from a file manager,
 * and two processes would overwrite each other's saved session.
 *
 * The first process holds a file lock, which the system releases even after a crash, and listens on a local socket.
 * Later ones send their files there and end.
 */
internal class SingleInstance(private val directory: File) {
    private val address = UnixDomainSocketAddress.of(File(directory, "open.sock").path)
    private val handedOver = Channel<List<File>>(Channel.UNLIMITED)
    private var lock: FileLock? = null

    /** Files from later launches. An empty list only asks for the window. */
    val requests: ReceiveChannel<List<File>> get() = handedOver

    /** Returns true when this process should show the app, false when another one took the files. */
    fun claimOrHandOver(files: List<File>): Boolean {
        directory.mkdirs()
        repeat(ATTEMPTS) {
            if (claim()) return true
            if (send(files)) return false
            // The other process is still starting or about to end.
            Thread.sleep(RETRY_MILLIS)
        }
        return true
    }

    private fun claim(): Boolean {
        val channel = try {
            FileChannel.open(File(directory, "open.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        } catch (_: IOException) {
            return true
        }
        lock = try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }
        if (lock == null) {
            channel.close()
            return false
        }
        try {
            listen()
        } catch (_: IOException) {
            // Without the socket the app still works, only later launches cannot hand over.
        }
        return true
    }

    private fun listen() {
        address.path.toFile().delete()
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address)
        thread(isDaemon = true, name = "open-files") {
            while (true) {
                try {
                    server.accept().use(::receive)
                } catch (_: IOException) {
                    if (!server.isOpen) break
                }
            }
        }
    }

    private fun receive(client: SocketChannel) {
        val text = Channels.newInputStream(client).readBytes().decodeToString()
        handedOver.trySend(text.split(SEPARATOR).filter(String::isNotEmpty).map(::File))
        client.write(ByteBuffer.wrap(byteArrayOf(RECEIVED)))
    }

    private fun send(files: List<File>): Boolean = try {
        SocketChannel.open(address).use { server ->
            val message = ByteBuffer.wrap(files.joinToString(SEPARATOR.toString()) { it.absolutePath }.encodeToByteArray())
            while (message.hasRemaining()) server.write(message)
            server.shutdownOutput()
            server.read(ByteBuffer.allocate(1)) == 1
        }
    } catch (_: IOException) {
        false
    }

    private companion object {
        const val ATTEMPTS = 25
        const val RETRY_MILLIS = 200L
        const val RECEIVED: Byte = 1
        /** The one character that no file name can contain. */
        const val SEPARATOR = '\u0000'
    }
}
