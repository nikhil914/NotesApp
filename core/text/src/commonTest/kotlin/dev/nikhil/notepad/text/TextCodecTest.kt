package dev.nikhil.notepad.text

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextCodecTest {
    private val sample = "Grüße, €5\nмир 你好 \uD83D\uDE00\n"

    @Test
    fun unicodeEncodingsRoundTrip() {
        val unicode = listOf(TextEncoding.Utf8, TextEncoding.Utf8Bom, TextEncoding.Utf16Le, TextEncoding.Utf16Be)
        for (encoding in unicode) for (ending in LineEnding.entries) {
            val encoded = TextCodec.encode(Rope.of(sample), encoding, ending)
            val decoded = TextCodec.decode(encoded.bytes)
            assertEquals(sample, decoded.text.toString(), "$encoding $ending")
            assertEquals(encoding, decoded.encoding)
            assertEquals(ending, decoded.lineEnding)
            assertFalse(decoded.malformed)
        }
    }

    @Test
    fun everyByteSurvivesSingleByteEncodings() {
        // 0x0D is left out because line breaks are normalised.
        val bytes = ByteArray(256) { it.toByte() }.filter { it != 13.toByte() }.toByteArray()
        for (encoding in listOf(TextEncoding.Windows1252, TextEncoding.Windows1251, TextEncoding.Iso8859_1, TextEncoding.Iso8859_15)) {
            val decoded = TextCodec.decode(bytes, encoding)
            val encoded = TextCodec.encode(decoded.text, encoding, LineEnding.Lf)
            assertContentEquals(bytes, encoded.bytes, encoding.label)
            assertEquals(0, encoded.unmappable)
        }
    }

    @Test
    fun detectsUtf16WithoutByteOrderMark() {
        val bytes = TextCodec.encode(Rope.of("plain english text"), TextEncoding.Utf16Le, LineEnding.Lf).bytes
        assertEquals(TextEncoding.Utf16Le, TextCodec.detect(bytes.copyOfRange(2, bytes.size)))
    }

    @Test
    fun invalidUtf8FallsBackToWindows1252() {
        val decoded = TextCodec.decode(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte()))
        assertEquals(TextEncoding.Windows1252, decoded.encoding)
        assertEquals("café", decoded.text.toString())
        assertFalse(TextCodec.isUtf8(byteArrayOf(0xC0.toByte(), 0x80.toByte())))
        assertFalse(TextCodec.isUtf8(byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte())))
        assertFalse(TextCodec.isUtf8(byteArrayOf(0xE2.toByte(), 0x82.toByte())))
    }

    @Test
    fun countsCharactersThatDoNotFit() {
        val encoded = TextCodec.encode(Rope.of("a€\uD83D\uDE00你"), TextEncoding.Windows1252, LineEnding.Lf)
        assertEquals(2, encoded.unmappable)
        assertContentEquals(byteArrayOf(0x61, 0x80.toByte(), 0x3F, 0x3F), encoded.bytes)
    }

    @Test
    fun mixedLineEndingsAreReported() {
        val decoded = TextCodec.decode("a\r\nb\r\nc\nd\re".encodeToByteArray())
        assertEquals("a\nb\nc\nd\ne", decoded.text.toString())
        assertEquals(LineEnding.CrLf, decoded.lineEnding)
        assertTrue(decoded.mixedLineEndings)
    }

    @Test
    fun emptyFileUsesDefaults() {
        val decoded = TextCodec.decode(ByteArray(0), defaultLineEnding = LineEnding.CrLf)
        assertEquals(TextEncoding.Utf8, decoded.encoding)
        assertEquals(LineEnding.CrLf, decoded.lineEnding)
        assertTrue(decoded.text.isEmpty())
    }

    @Test
    fun recognisesBinaryFiles() {
        assertTrue(TextCodec.decode(ByteArray(2_000) { (it * 7).toByte() }).looksBinary)
        assertFalse(TextCodec.decode("normal\ttext\n".encodeToByteArray()).looksBinary)
    }
}
