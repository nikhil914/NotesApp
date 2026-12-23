package dev.nikhil.notepad.reader

/** Numbers in these files are stored with the highest byte first. */
internal fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF
internal fun ByteArray.u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)
internal fun ByteArray.i32(at: Int): Int = (u16(at) shl 16) or u16(at + 2)
internal fun ByteArray.startsWith(magic: String, at: Int = 0): Boolean =
    size >= at + magic.length && magic.indices.all { this[at + it] == magic[it].code.toByte() }

/** A Palm database: the container that Kindle books are kept in. */
internal class PalmDatabase(private val bytes: ByteArray) {
    val count = bytes.u16(76)

    fun record(index: Int): ByteArray {
        val end = if (index + 1 < count) bytes.i32(RECORD_LIST + (index + 1) * 8) else bytes.size
        return bytes.copyOfRange(bytes.i32(RECORD_LIST + index * 8), end)
    }

    fun recordOrNull(index: Int): ByteArray? = try {
        if (index in 0 until count) record(index) else null
    } catch (_: IndexOutOfBoundsException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        private const val RECORD_LIST = 78
        const val TYPE = 60
    }
}

/** The first record of a book. [base] is its number, because one file can hold the same book in two versions. */
internal class MobiHeader(private val database: PalmDatabase, val base: Int) {
    private val record = database.record(base)
    private val length = if (record.startsWith("MOBI", 16)) record.i32(20) else 0
    private val extras: Map<Int, ByteArray> = extras()

    val hasMobiPart: Boolean get() = length > 0
    val compression = record.u16(0)
    val textRecords = record.u16(8)
    val isProtected = record.u16(12) != 0
    val isUtf8 = field(28) == 65001
    val version = field(36) ?: 0
    val firstPicture = field(108) ?: 0
    val huffmanStart = field(112) ?: 0
    val huffmanCount = field(116) ?: 0
    val trailers = if (length >= 228 && record.size >= 244) record.u16(242) else 0
    val contentsIndex: Int? = index(244)
    val flowTable: Int? = index(192)
    val fragmentIndex: Int? = index(248)
    val skeletonIndex: Int? = index(252)
    val newerVersion: Int? = extras[121]?.takeIf { it.size >= 4 }?.i32(0)?.takeIf { it in 1 until database.count }

    val title: String?
        get() {
            val start = field(84) ?: return null
            val name = extras[503] ?: record.copyOfRange(start.coerceIn(0, record.size), (start + (field(88) ?: 0)).coerceIn(start, record.size))
            return text(name).trim().ifEmpty { null }
        }
    val authors: List<String> get() = extras[100]?.let { text(it).split(';') }.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
    val language: String? get() = extras[524]?.let { text(it).trim().ifEmpty { null } } ?: field(92)?.let { LANGUAGES[it and 0xFF] }

    fun text(bytes: ByteArray): String = if (isUtf8) bytes.decodeToString() else windows1252(bytes)

    private fun field(at: Int): Int? = if (at + 4 <= 16 + length && at + 4 <= record.size) record.i32(at) else null

    private fun index(at: Int): Int? = field(at)?.takeIf { it > 0 && it < database.count }

    private fun extras(): Map<Int, ByteArray> {
        val start = 16 + length
        if ((field(128) ?: 0) and 0x40 == 0 || !record.startsWith("EXTH", start)) return emptyMap()
        val found = HashMap<Int, ByteArray>()
        var at = start + 12
        repeat(record.i32(start + 8)) {
            if (at + 8 > record.size) return found
            val size = record.i32(at + 4)
            if (size < 8 || at + size > record.size) return found
            val type = record.i32(at)
            val value = record.copyOfRange(at + 8, at + size)
            // A book with several authors names each of them on its own.
            found[type] = if (type == 100 && type in found) found.getValue(type) + ";".encodeToByteArray() + value else value
            at += size
        }
        return found
    }

    private companion object {
        val LANGUAGES = mapOf(
            1 to "ar", 4 to "zh", 7 to "de", 8 to "el", 9 to "en", 10 to "es", 11 to "fi", 12 to "fr", 16 to "it", 17 to "ja", 18 to "ko",
            19 to "nl", 21 to "pl", 22 to "pt", 25 to "ru", 29 to "sv", 31 to "tr", 57 to "hi",
        )
    }
}

internal fun windows1252(bytes: ByteArray): String = buildString(bytes.size) {
    for (byte in bytes) {
        val code = byte.toInt() and 0xFF
        append(if (code in 0x80..0x9F) WINDOWS_1252[code - 0x80] else code.toChar())
    }
}

private const val WINDOWS_1252 = "€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008DŽ\u008F\u0090‘’“”•–—˜™š›œ\u009DžŸ"

/** Unpacks the text of a book, which is cut into records of a few kilobytes. */
internal class MobiText(private val database: PalmDatabase, private val header: MobiHeader) {

    fun load(): ByteArray {
        val unpack: (ByteArray, ByteCollector) -> Unit = when (header.compression) {
            1 -> { record, out -> out.add(record, 0, record.size) }
            2 -> ::unpackPalm
            HUFFMAN -> Huffman(List(header.huffmanCount) { database.record(header.base + header.huffmanStart + it) })::unpack
            else -> throw BookFormatException("This book is packed in a way that can not be read.")
        }
        val out = ByteCollector()
        for (index in 1..header.textRecords) unpack(withoutTrailers(database.record(header.base + index)), out)
        return out.toByteArray()
    }

    /** Records can end with extra data for Kindle devices. Its size is written backwards from the end. */
    private fun withoutTrailers(record: ByteArray): ByteArray {
        var end = record.size
        repeat((header.trailers shr 1).countOneBits()) {
            var size = 0
            for (at in maxOf(0, end - 4) until end) {
                val byte = record.u8(at)
                if (byte and 0x80 != 0) size = 0
                size = (size shl 7) or (byte and 0x7F)
            }
            end = (end - size).coerceAtLeast(0)
        }
        if (header.trailers and 1 != 0 && end > 0) end -= (record.u8(end - 1) and 3) + 1
        return record.copyOf(end.coerceAtLeast(0))
    }

    private fun unpackPalm(record: ByteArray, out: ByteCollector) {
        var at = 0
        while (at < record.size) {
            val byte = record.u8(at++)
            when {
                byte == 0 || byte in 0x09..0x7F -> out.add(byte)
                byte <= 0x08 -> {
                    val end = minOf(record.size, at + byte)
                    out.add(record, at, end)
                    at = end
                }
                byte >= 0xC0 -> {
                    out.add(' '.code)
                    out.add(byte xor 0x80)
                }
                at < record.size -> {
                    val pair = (byte shl 8) or record.u8(at++)
                    out.repeatEarlier(distance = (pair and 0x3FFF) shr 3, length = (pair and 7) + 3)
                }
            }
        }
    }

    private companion object {
        const val HUFFMAN = 17480
    }
}

internal class ByteCollector {
    private var bytes = ByteArray(1 shl 16)
    var size = 0
        private set

    fun add(byte: Int) {
        reserve(1)
        bytes[size++] = byte.toByte()
    }

    fun add(source: ByteArray, from: Int, to: Int) {
        reserve(to - from)
        source.copyInto(bytes, size, from, to)
        size += to - from
    }

    fun repeatEarlier(distance: Int, length: Int) {
        if (distance !in 1..size) throw BookFormatException("This book is damaged.")
        reserve(length)
        repeat(length) {
            bytes[size] = bytes[size - distance]
            size++
        }
    }

    fun toByteArray() = bytes.copyOf(size)

    private fun reserve(extra: Int) {
        if (size + extra > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + extra))
    }
}

/** The stronger packing of some Kindle books: codes of different lengths that stand for pieces of text. */
private class Huffman(records: List<ByteArray>) {
    private class Piece(var text: ByteArray, var isUnpacked: Boolean)

    private val shortCodes: IntArray
    private val smallest = LongArray(33)
    private val largest = LongArray(33)
    private val pieces = ArrayList<Piece>()

    init {
        val codes = records.firstOrNull()?.takeIf { it.startsWith("HUFF") } ?: throw BookFormatException("This book is damaged.")
        val first = codes.i32(8)
        val second = codes.i32(12)
        shortCodes = IntArray(256) { codes.i32(first + it * 4) }
        for (length in 1..32) {
            smallest[length] = codes.i32(second + (length - 1) * 8).toLong() and 0xFFFFFFFFL
            largest[length] = codes.i32(second + (length - 1) * 8 + 4).toLong() and 0xFFFFFFFFL
        }
        for (record in records.drop(1)) {
            val start = record.i32(4)
            val count = minOf(1 shl record.i32(12), record.i32(8) - pieces.size)
            repeat(count) { index ->
                val at = start + record.u16(start + index * 2)
                val size = record.u16(at)
                pieces += Piece(record.copyOfRange(at + 2, at + 2 + (size and 0x7FFF)), size and 0x8000 != 0)
            }
        }
    }

    fun unpack(packed: ByteArray, out: ByteCollector) = unpack(packed, out, 0)

    private fun unpack(packed: ByteArray, out: ByteCollector, depth: Int) {
        if (depth > MAX_DEPTH) throw BookFormatException("This book is damaged.")
        val end = packed.size * 8
        var position = 0
        while (position < end) {
            val bits = bitsAt(packed, position)
            val short = shortCodes[(bits ushr 24).toInt()]
            var length = short and 0x1F
            var last = (short ushr 8).toLong()
            if (short and 0x80 == 0) {
                while (length < 32 && bits ushr (32 - length) < smallest[length]) length++
                last = largest[length]
            }
            if (length == 0) throw BookFormatException("This book is damaged.")
            position += length
            if (position > end) return
            val piece = pieces[(last - (bits ushr (32 - length))).toInt()]
            if (!piece.isUnpacked) {
                val whole = ByteCollector()
                unpack(piece.text, whole, depth + 1)
                piece.text = whole.toByteArray()
                piece.isUnpacked = true
            }
            out.add(piece.text, 0, piece.text.size)
        }
    }

    /** 32 bits from any bit position, with zeros after the end. */
    private fun bitsAt(bytes: ByteArray, position: Int): Long {
        val start = position shr 3
        var value = 0L
        for (index in start until start + 5) value = (value shl 8) or (if (index < bytes.size) bytes.u8(index).toLong() else 0L)
        return (value ushr (8 - (position and 7))) and 0xFFFFFFFFL
    }

    private companion object {
        const val MAX_DEPTH = 32
    }
}

/** A table inside the book. Every entry has a name and numbers under tags whose meaning depends on the table. */
internal class MobiIndex(database: PalmDatabase, start: Int) {
    class Entry(val name: String, private val values: Map<Int, List<Int>>) {
        operator fun get(tag: Int, position: Int = 0): Int? = values[tag]?.getOrNull(position)
    }

    private class Tag(val id: Int, val valuesPerEntry: Int, val mask: Int, val endsControlByte: Boolean)

    val entries: List<Entry>
    private val labels = HashMap<Int, ByteArray>()

    init {
        val head = database.record(start)
        if (!head.startsWith("INDX")) throw BookFormatException("This book is damaged.")
        val tagStart = head.i32(4)
        val controlBytes = head.i32(tagStart + 8)
        val tags = List((head.i32(tagStart + 4) - 12) / 4) {
            val at = tagStart + 12 + it * 4
            Tag(head.u8(at), head.u8(at + 1), head.u8(at + 2), head.u8(at + 3) and 1 != 0)
        }
        val records = head.i32(24)
        repeat(head.i32(52)) { readLabels(database.record(start + records + 1 + it), it shl 16) }
        entries = (1..records).flatMap { read(database.record(start + it), tags, controlBytes) }
    }

    fun label(key: Int?): ByteArray? = labels[key]

    private fun readLabels(record: ByteArray, base: Int) {
        var at = 0
        while (at < record.size) {
            val key = base + at
            val number = VarInt(record, at)
            val from = at + number.length
            if (from + number.value > record.size) return
            labels[key] = record.copyOfRange(from, from + number.value)
            at = from + number.value
        }
    }

    private fun read(record: ByteArray, tags: List<Tag>, controlBytes: Int): List<Entry> {
        val offsets = record.i32(20)
        return List(record.i32(24)) { index ->
            val start = record.u16(offsets + 4 + index * 2)
            val nameEnd = start + 1 + record.u8(start)
            Entry(record.decodeToString(start + 1, nameEnd), values(record, nameEnd, tags, controlBytes))
        }
    }

    private fun values(record: ByteArray, start: Int, tags: List<Tag>, controlBytes: Int): Map<Int, List<Int>> {
        class Plan(val tag: Tag, val count: Int, val bytes: Int)

        var control = start
        var at = start + controlBytes
        val plans = ArrayList<Plan>()
        for (tag in tags) {
            if (tag.endsControlByte) {
                control++
                continue
            }
            val value = record.u8(control) and tag.mask
            when {
                value == 0 -> Unit
                value == tag.mask && tag.mask.countOneBits() > 1 -> {
                    val number = VarInt(record, at)
                    at += number.length
                    plans += Plan(tag, 0, number.value)
                }
                else -> plans += Plan(tag, value shr tag.mask.countTrailingZeroBits(), 0)
            }
        }
        return plans.associate { plan ->
            val end = at + plan.bytes
            val values = ArrayList<Int>()
            while (if (plan.bytes > 0) at < end else values.size < plan.count * plan.tag.valuesPerEntry) {
                val number = VarInt(record, at)
                at += number.length
                values += number.value
            }
            plan.tag.id to values
        }
    }

    /** Seven bits in each byte. The highest bit marks the last one. */
    private class VarInt(record: ByteArray, at: Int) {
        val value: Int
        val length: Int

        init {
            var sum = 0
            var read = 0
            while (read < 4 && at + read < record.size) {
                val byte = record.u8(at + read++)
                sum = (sum shl 7) or (byte and 0x7F)
                if (byte and 0x80 != 0) break
            }
            value = sum
            length = maxOf(1, read)
        }
    }
}
