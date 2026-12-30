package dev.nikhil.notepad.desktop

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Keeps one running app per user. Windows and Linux start a new process for every file opened from a file manager,
 * and two processes would overwrite each other's saved session.
 *
 * The first process holds a file lock, which the system releases even after a crash, and listens on a port of this computer.
 * Later ones send their files there and end. A socket file would not work for all: in the package of the Microsoft
 * Store Windows moves the app's files to another folder, where the later process does not find the socket.
 */
internal class SingleInstance(private val directory: File) {
    /** The port and a key. Other users of this computer can reach the port, but not read this file. */
    private val address = File(directory, "open.port")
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
        val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val key = UUID.randomUUID().toString()
        address.writeText("${server.localPort} $key")
        thread(isDaemon = true, name = "open-files") {
            while (true) {
                try {
                    server.accept().use { receive(it, key) }
                } catch (_: IOException) {
                    if (server.isClosed) break
                }
            }
        }
    }

    private fun receive(client: Socket, key: String) {
        client.soTimeout = TIMEOUT_MILLIS
        val parts = client.getInputStream().readBytes().decodeToString().split(SEPARATOR)
        if (parts.first() != key) return
        handedOver.trySend(parts.drop(1).filter(String::isNotEmpty).map(::File))
        client.getOutputStream().write(RECEIVED)
    }

    private fun send(files: List<File>): Boolean = try {
        val (port, key) = address.readText().split(' ')
        Socket(InetAddress.getLoopbackAddress(), port.toInt()).use { server ->
            server.soTimeout = TIMEOUT_MILLIS
            server.getOutputStream().write((listOf(key) + files.map { it.absolutePath }).joinToString(SEPARATOR.toString()).encodeToByteArray())
            server.shutdownOutput()
            server.getInputStream().read() == RECEIVED
        }
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false // The file is not written completely yet.
    } catch (_: IndexOutOfBoundsException) {
        false
    }

    private companion object {
        const val ATTEMPTS = 25
        const val RETRY_MILLIS = 200L
        const val TIMEOUT_MILLIS = 2_000
        const val RECEIVED = 1
        /** The one character that no file name can contain. */
        const val SEPARATOR = '\u0000'
    }
}
