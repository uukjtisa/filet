package dev.niccc2007.filet.text

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** A text file read and written back in the encoding it came in. */
class TextCodecTest {

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private fun roundTrip(original: ByteArray, text: String) {
        val d = TextCodec.decode(original)
        assertEquals(text, d.text)
        assertArrayEquals(original, TextCodec.encode(d.text, d.encoding))
    }

    @Test fun plain_utf8_as_before() {
        val raw = "नमस्ते दुनिया".toByteArray(Charsets.UTF_8)
        roundTrip(raw, "नमस्ते दुनिया")
        assertEquals(TextCodec.Encoding.UTF8, TextCodec.decode(raw).encoding)
    }

    @Test fun a_utf8_mark_is_not_part_of_the_text_and_is_kept() {
        roundTrip(bytes(0xEF, 0xBB, 0xBF) + "हिंदी".toByteArray(Charsets.UTF_8), "हिंदी")
    }

    @Test fun notepad_unicode_is_utf16_with_its_mark() {
        roundTrip(bytes(0xFF, 0xFE) + "हिंदी text".toByteArray(Charsets.UTF_16LE), "हिंदी text")
        roundTrip(bytes(0xFE, 0xFF) + "中文".toByteArray(Charsets.UTF_16BE), "中文")
    }

    @Test fun unmarked_utf16_by_its_nuls() {
        roundTrip("plain words here".toByteArray(Charsets.UTF_16LE), "plain words here")
        roundTrip("plain words here".toByteArray(Charsets.UTF_16BE), "plain words here")
        // A short file or one with the odd NUL stays UTF-8.
        assertEquals(TextCodec.Encoding.UTF8, TextCodec.decode(bytes(0x61, 0, 0x62)).encoding)
        assertEquals(TextCodec.Encoding.UTF8, TextCodec.decode("a\u0000bcdefgh".toByteArray()).encoding)
    }

    @Test fun a_cut_buffer_ends_on_a_whole_character() {
        val raw = "aक".toByteArray(Charsets.UTF_8) // 61 E0 A4 95
        assertEquals(4, TextCodec.wholeUtf8(raw, 4))
        assertEquals(1, TextCodec.wholeUtf8(raw, 3))
        assertEquals(1, TextCodec.wholeUtf8(raw, 2))
        assertEquals(1, TextCodec.wholeUtf8(raw, 1))
        val emoji = "👍".toByteArray(Charsets.UTF_8)
        assertEquals(0, TextCodec.wholeUtf8(emoji, 3))
        assertEquals(4, TextCodec.wholeUtf8(emoji, 4))
    }
}
