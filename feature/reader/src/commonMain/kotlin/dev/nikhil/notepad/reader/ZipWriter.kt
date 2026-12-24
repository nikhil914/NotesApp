package dev.nikhil.notepad.reader

import okio.Buffer

/** Puts files into a zip archive as they are. Okio can only read archives. */
internal class ZipWriter {
    private val out = Buffer()
    private val directory = Buffer()
    private var count = 0

    fun add(name: String, content: ByteArray) {
        val path = name.encodeToByteArray()
        val start = out.size
        val checksum = crc32(content)
        fun Buffer.entry() {
            writeShortLe(VERSION)
            writeShortLe(NAMES_ARE_UTF8)
            writeShortLe(STORED)
            writeShortLe(0)
            writeShortLe(FIRST_DAY)
            writeIntLe(checksum)
            writeIntLe(content.size)
            writeIntLe(content.size)
            writeShortLe(path.size)
            writeShortLe(0)
        }
        out.writeIntLe(0x04034b50)
        out.entry()
        out.write(path)
        out.write(content)

        directory.writeIntLe(0x02014b50)
        directory.writeShortLe(VERSION)
        directory.entry()
        directory.writeShortLe(0)
        directory.writeShortLe(0)
        directory.writeShortLe(0)
        directory.writeIntLe(0)
        directory.writeIntLe(start.toInt())
        directory.write(path)
        count++
    }

    fun finish(): ByteArray {
        val start = out.size.toInt()
        val size = directory.size.toInt()
        out.writeAll(directory)
        out.writeIntLe(0x06054b50)
        out.writeShortLe(0)
        out.writeShortLe(0)
        out.writeShortLe(count)
        out.writeShortLe(count)
        out.writeIntLe(size)
        out.writeIntLe(start)
        out.writeShortLe(0)
        return out.readByteArray()
    }

    private fun crc32(bytes: ByteArray): Int {
        var value = -1
        for (byte in bytes) value = TABLE[(value xor byte.toInt()) and 0xFF] xor (value ushr 8)
        return value.inv()
    }

    private companion object {
        const val VERSION = 20
        const val NAMES_ARE_UTF8 = 0x0800
        const val STORED = 0

        /** 1 January 1980, where the format's calendar starts. */
        const val FIRST_DAY = 0x21
        val TABLE = IntArray(256) { index ->
            (0 until 8).fold(index) { value, _ -> if (value and 1 != 0) (value ushr 1) xor 0xEDB88320.toInt() else value ushr 1 }
        }
    }
}
