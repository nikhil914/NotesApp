package dev.nikhil.notepad.text

/** Encodings the app can read and write. */
enum class TextEncoding(val label: String) {
    Utf8("UTF-8"),
    Utf8Bom("UTF-8 with BOM"),
    Utf16Le("UTF-16 LE"),
    Utf16Be("UTF-16 BE"),
    Windows1252("Windows-1252"),
    Windows1251("Windows-1251"),
    Iso8859_1("ISO-8859-1"),
    Iso8859_15("ISO-8859-15"),
}

enum class LineEnding(val label: String, val sequence: String) {
    Lf("Unix (LF)", "\n"),
    CrLf("Windows (CRLF)", "\r\n"),
    Cr("Classic Mac (CR)", "\r");

    companion object {
        fun normalize(text: String): String =
            if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text
    }
}

/**
 * @property malformed true when some bytes did not fit the encoding and became `U+FFFD`.
 * @property mixedLineEndings true when the file used more than one kind of line break.
 */
class DecodedText(
    val text: Rope,
    val encoding: TextEncoding,
    val lineEnding: LineEnding,
    val malformed: Boolean,
    val mixedLineEndings: Boolean,
    val looksBinary: Boolean,
)

/** @property unmappable how many characters the encoding can not hold; they are written as `?`. */
class EncodedText(val bytes: ByteArray, val unmappable: Int)

object TextCodec {

    /** Decodes [bytes], detecting the encoding when [encoding] is null. */
    fun decode(bytes: ByteArray, encoding: TextEncoding? = null, defaultLineEnding: LineEnding = LineEnding.Lf): DecodedText {
        val chosen = encoding ?: detect(bytes)
        val start = bomLength(bytes, chosen)
        val raw = when (chosen) {
            TextEncoding.Utf8, TextEncoding.Utf8Bom -> bytes.decodeToString(start)
            TextEncoding.Utf16Le -> decodeUtf16(bytes, start, littleEndian = true)
            TextEncoding.Utf16Be -> decodeUtf16(bytes, start, littleEndian = false)
            else -> decodeSingleByte(bytes, tableFor(chosen))
        }
        return normalized(raw, chosen, defaultLineEnding)
    }

    fun encode(text: Rope, encoding: TextEncoding, lineEnding: LineEnding): EncodedText {
        val withBreaks = if (lineEnding == LineEnding.Lf) text.toString() else text.toString().replace("\n", lineEnding.sequence)
        return when (encoding) {
            TextEncoding.Utf8 -> EncodedText(withBreaks.encodeToByteArray(), 0)
            TextEncoding.Utf8Bom -> EncodedText(UTF8_BOM + withBreaks.encodeToByteArray(), 0)
            TextEncoding.Utf16Le -> EncodedText(encodeUtf16(withBreaks, littleEndian = true), 0)
            TextEncoding.Utf16Be -> EncodedText(encodeUtf16(withBreaks, littleEndian = false), 0)
            else -> encodeSingleByte(withBreaks, tableFor(encoding))
        }
    }

    /**
     * Guesses the encoding: a byte order mark, then the zero bytes typical of UTF-16, then valid
     * UTF-8, and Windows-1252 for anything else.
     */
    fun detect(bytes: ByteArray): TextEncoding = when {
        startsWith(bytes, UTF8_BOM) -> TextEncoding.Utf8Bom
        startsWith(bytes, UTF16_LE_BOM) -> TextEncoding.Utf16Le
        startsWith(bytes, UTF16_BE_BOM) -> TextEncoding.Utf16Be
        else -> detectUtf16WithoutBom(bytes) ?: if (isUtf8(bytes)) TextEncoding.Utf8 else TextEncoding.Windows1252
    }

    private fun detectUtf16WithoutBom(bytes: ByteArray): TextEncoding? {
        val sample = minOf(bytes.size, 4096) and 1.inv()
        if (sample < 4) return null
        var evenZeros = 0
        var oddZeros = 0
        for (index in 0 until sample) if (bytes[index] == 0.toByte()) if (index % 2 == 0) evenZeros++ else oddZeros++
        val pairs = sample / 2
        return when {
            oddZeros > pairs * 0.4 && evenZeros < pairs * 0.05 -> TextEncoding.Utf16Le
            evenZeros > pairs * 0.4 && oddZeros < pairs * 0.05 -> TextEncoding.Utf16Be
            else -> null
        }
    }

    /** Strict check that also rejects overlong forms, surrogates and values past U+10FFFF. */
    internal fun isUtf8(bytes: ByteArray): Boolean {
        var index = 0
        while (index < bytes.size) {
            val lead = bytes[index].toInt() and 0xFF
            val extra = when {
                lead < 0x80 -> 0
                lead in 0xC2..0xDF -> 1
                lead in 0xE0..0xEF -> 2
                lead in 0xF0..0xF4 -> 3
                else -> return false
            }
            if (index + extra >= bytes.size) return false
            for (step in 1..extra) if (bytes[index + step].toInt() and 0xC0 != 0x80) return false
            if (extra >= 2) {
                val second = bytes[index + 1].toInt() and 0xFF
                val valid = when (lead) {
                    0xE0 -> second >= 0xA0
                    0xED -> second <= 0x9F
                    0xF0 -> second >= 0x90
                    0xF4 -> second <= 0x8F
                    else -> true
                }
                if (!valid) return false
            }
            index += extra + 1
        }
        return true
    }

    private fun normalized(raw: String, encoding: TextEncoding, default: LineEnding): DecodedText {
        var crLf = 0
        var lf = 0
        var cr = 0
        var malformed = false
        var controls = 0
        val builder = Rope.Builder()
        var from = 0
        for (index in raw.indices) {
            when (val char = raw[index]) {
                '\n' -> if (index > 0 && raw[index - 1] == '\r') crLf++ else lf++
                '\r' -> {
                    builder.append(raw.subRange(from, index))
                    from = index + 1
                    if (index + 1 >= raw.length || raw[index + 1] != '\n') {
                        cr++
                        builder.append('\n')
                    }
                }
                '\uFFFD' -> malformed = true
                else -> if (char < ' ' && char != '\t' && char != '\u000C') controls++
            }
        }
        builder.append(raw.subRange(from, raw.length))
        val most = maxOf(crLf, lf, cr)
        val ending = when {
            most == 0 -> default
            most == crLf -> LineEnding.CrLf
            most == lf -> LineEnding.Lf
            else -> LineEnding.Cr
        }
        return DecodedText(
            text = builder.build(),
            encoding = encoding,
            lineEnding = ending,
            malformed = malformed,
            mixedLineEndings = listOf(crLf, lf, cr).count { it > 0 } > 1,
            looksBinary = controls > 0 && controls > raw.length / 50,
        )
    }

    private fun String.subRange(from: Int, to: Int): String = if (from == 0 && to == length) this else substring(from, to)

    private fun bomLength(bytes: ByteArray, encoding: TextEncoding): Int = when (encoding) {
        TextEncoding.Utf8, TextEncoding.Utf8Bom -> if (startsWith(bytes, UTF8_BOM)) 3 else 0
        TextEncoding.Utf16Le -> if (startsWith(bytes, UTF16_LE_BOM)) 2 else 0
        TextEncoding.Utf16Be -> if (startsWith(bytes, UTF16_BE_BOM)) 2 else 0
        else -> 0
    }

    private fun startsWith(bytes: ByteArray, prefix: ByteArray): Boolean =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    private fun decodeUtf16(bytes: ByteArray, start: Int, littleEndian: Boolean): String {
        val count = (bytes.size - start) / 2
        val chars = CharArray(count)
        for (index in 0 until count) {
            val first = bytes[start + index * 2].toInt() and 0xFF
            val second = bytes[start + index * 2 + 1].toInt() and 0xFF
            chars[index] = (if (littleEndian) second shl 8 or first else first shl 8 or second).toChar()
        }
        val text = chars.concatToString()
        return if ((bytes.size - start) % 2 == 0) text else text + '\uFFFD'
    }

    /** Always writes a byte order mark, because UTF-16 without one is hard to recognise later. */
    private fun encodeUtf16(text: String, littleEndian: Boolean): ByteArray {
        val bytes = ByteArray(text.length * 2 + 2)
        (if (littleEndian) UTF16_LE_BOM else UTF16_BE_BOM).copyInto(bytes)
        for (index in text.indices) {
            val code = text[index].code
            val at = index * 2 + 2
            bytes[at] = (if (littleEndian) code else code shr 8).toByte()
            bytes[at + 1] = (if (littleEndian) code shr 8 else code).toByte()
        }
        return bytes
    }

    private fun decodeSingleByte(bytes: ByteArray, table: String): String {
        val chars = CharArray(bytes.size)
        for (index in bytes.indices) {
            val value = bytes[index].toInt() and 0xFF
            chars[index] = if (value < 0x80) value.toChar() else table[value - 0x80]
        }
        return chars.concatToString()
    }

    private fun encodeSingleByte(text: String, table: String): EncodedText {
        val lookup = HashMap<Char, Byte>(table.length * 2)
        table.forEachIndexed { index, char -> if (char != '\uFFFD') lookup[char] = (index + 0x80).toByte() }
        val out = ByteArray(text.length)
        var size = 0
        var unmappable = 0
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            val mapped = if (char.code < 0x80) char.code.toByte() else lookup[char]
            if (mapped == null) {
                unmappable++
                if (char.isHighSurrogate() && index < text.length && text[index].isLowSurrogate()) index++
            }
            out[size++] = mapped ?: '?'.code.toByte()
        }
        return EncodedText(out.copyOf(size), unmappable)
    }

    private fun tableFor(encoding: TextEncoding): String = when (encoding) {
        TextEncoding.Windows1252 -> WINDOWS_1252
        TextEncoding.Windows1251 -> WINDOWS_1251
        TextEncoding.Iso8859_15 -> ISO_8859_15
        else -> LATIN_1
    }

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val UTF16_LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val UTF16_BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

    // Characters for the bytes 0x80 to 0xFF. Unassigned bytes map to their C1 control character,
    // as browsers do, so a file survives a round trip.
    private val LATIN_1 = CharArray(128) { (it + 0x80).toChar() }.concatToString()

    private val WINDOWS_1252 =
        "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F" +
            "\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178" +
            LATIN_1.substring(32)

    private val WINDOWS_1251 =
        "\u0402\u0403\u201A\u0453\u201E\u2026\u2020\u2021\u20AC\u2030\u0409\u2039\u040A\u040C\u040B\u040F" +
            "\u0452\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u0098\u2122\u0459\u203A\u045A\u045C\u045B\u045F" +
            "\u00A0\u040E\u045E\u0408\u00A4\u0490\u00A6\u00A7\u0401\u00A9\u0404\u00AB\u00AC\u00AD\u00AE\u0407" +
            "\u00B0\u00B1\u0406\u0456\u0491\u00B5\u00B6\u00B7\u0451\u2116\u0454\u00BB\u0458\u0405\u0455\u0457" +
            CharArray(64) { (0x0410 + it).toChar() }.concatToString()

    private val ISO_8859_15 = LATIN_1.toCharArray().also {
        it[0xA4 - 0x80] = '\u20AC'
        it[0xA6 - 0x80] = '\u0160'
        it[0xA8 - 0x80] = '\u0161'
        it[0xB4 - 0x80] = '\u017D'
        it[0xB8 - 0x80] = '\u017E'
        it[0xBC - 0x80] = '\u0152'
        it[0xBD - 0x80] = '\u0153'
        it[0xBE - 0x80] = '\u0178'
    }.concatToString()
}
