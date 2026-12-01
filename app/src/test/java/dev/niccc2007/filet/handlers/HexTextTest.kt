package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.handlers.HexText.Encoding
import dev.niccc2007.filet.handlers.HexText.Glyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the hex editor's text column shows: whole characters over their bytes, in any script. */
class HexTextTest {

    private fun utf8(s: String) = s.toByteArray(Charsets.UTF_8)

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    /** The first row of [data], as the viewer reads it: the row and the bytes after it. */
    private fun first(data: ByteArray, encoding: Encoding = Encoding.UTF8) =
        HexText.line(data.copyOf(minOf(data.size, 16 + HexText.CONTEXT)), 0, minOf(16, data.size), encoding)

    private fun drawn(line: HexText.Line) = line.glyphs.filter { !it.plain }

    @Test fun ascii_reads_as_it_always_did() {
        val line = first(utf8("Hello, world\t\u0000!"))
        assertEquals("Hello, world..!", String(line.column()))
        assertTrue(line.glyphs.all { it.plain })
    }

    @Test fun hindi_is_drawn_a_syllable_at_a_time_over_its_bytes() {
        // ह ि ं is one syllable of three code points, nine bytes; द ी is the next, six.
        val line = first(utf8("हिंदी"))
        assertEquals(listOf(Glyph(0, 8, "हिं"), Glyph(9, 14, "दी")), line.glyphs)
        assertEquals(" ".repeat(15), String(line.column()))
    }

    @Test fun a_conjunct_is_one_character() {
        // क ् ष ि: a vowel sign or a virama drawn alone would carry a dotted circle.
        assertEquals(listOf(Glyph(0, 11, "क्षि")), first(utf8("क्षि")).glyphs)
    }

    @Test fun emoji_with_a_skin_tone_and_flags_are_never_split() {
        assertEquals(listOf(Glyph(0, 7, "👍🏽")), first(utf8("👍🏽")).glyphs)
        assertEquals(listOf(Glyph(0, 7, "🇵🇭")), first(utf8("🇵🇭")).glyphs)
    }

    @Test fun other_scripts_by_their_byte_count() {
        // Cyrillic two bytes, Chinese three; each drawn over its own.
        assertEquals(listOf(Glyph(0, 1, "Ж"), Glyph(2, 4, "中")), first(utf8("Ж中")).glyphs)
    }

    @Test fun a_character_across_a_rows_edge_is_drawn_in_the_row_it_starts_in() {
        val data = utf8("abcdefghijklmn" + "क" + "op")
        val top = first(data)
        assertEquals(Glyph(14, 15, "क", runsOn = true), drawn(top).single())
        // The next row, read with the bytes before it: its first cell is the end of that क.
        val next = HexText.line(data, 16, data.size - 16, Encoding.UTF8)
        assertEquals(1, next.carried)
        assertEquals(" op", String(next.column()))
        assertTrue(drawn(next).isEmpty())
    }

    @Test fun bytes_that_are_not_text_stay_dots() {
        // A lone continuation, a byte UTF-8 never uses, an overlong NUL, an encoded surrogate, a cut sequence.
        val line = first(bytes(0x80, 0xFF, 0xC0, 0x80, 0xED, 0xA0, 0x80, 0x41, 0xE0, 0xA4))
        assertEquals(".......A..", String(line.column()))
        assertEquals(listOf(Glyph(7, 7, "A")), line.glyphs)
    }

    @Test fun a_byte_order_mark_and_controls_draw_nothing() {
        val line = first(utf8("﻿hi‎"))
        assertEquals("...hi...", String(line.column()))
    }

    @Test fun utf16_by_its_byte_order_mark() {
        val le = bytes(0xFF, 0xFE) + "hiह".toByteArray(Charsets.UTF_16LE)
        assertEquals(Encoding.UTF16LE, HexText.guess(le))
        assertEquals(Encoding.UTF16BE, HexText.guess(bytes(0xFE, 0xFF, 0, 0x41)))
        assertEquals(Encoding.UTF8, HexText.guess(utf8("hi")))
        assertEquals(Encoding.UTF8, HexText.guess(ByteArray(0)))
        val line = first(le, Encoding.UTF16LE)
        assertEquals(listOf(Glyph(2, 3, "h"), Glyph(4, 5, "i"), Glyph(6, 7, "ह")), line.glyphs)
        // A surrogate pair is one character over four bytes.
        val be = HexText.line("😀".toByteArray(Charsets.UTF_16BE), 0, 4, Encoding.UTF16BE)
        assertEquals(listOf(Glyph(0, 3, "😀")), be.glyphs)
    }

    @Test fun ascii_mode_is_the_old_column() {
        assertEquals("...A", String(first(utf8("कA"), Encoding.ASCII).column()))
    }

    @Test fun the_status_line_names_the_code_point_under_the_caret() {
        val data = utf8("aक")
        assertEquals("U+0915", HexText.codePointsAt(data, 2, Encoding.UTF8))
        assertNull(HexText.codePointsAt(data, 0, Encoding.UTF8))
        assertNull(HexText.codePointsAt(bytes(0xFF), 0, Encoding.UTF8))
    }
}
