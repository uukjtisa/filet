package dev.niccc2007.filet.index

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search in scripts whose vowels are marks: folded, split into words and highlighted whole. */
class ScriptSearchTest {

    @Test fun accents_still_fold_away() {
        assertEquals("resume", Fuzzy.fold("Résumé"))
        assertEquals("cafe", Fuzzy.fold("CAFÉ"))
        // Hebrew points and Arabic vowel marks are left out of names as often as written.
        assertEquals(Fuzzy.fold("محمد"), Fuzzy.fold("مُحَمَّد"))
    }

    @Test fun a_vowel_sign_is_part_of_the_word() {
        assertEquals("हिंदी", Fuzzy.fold("हिंदी"))
        assertNotEquals(Fuzzy.fold("कुल"), Fuzzy.fold("कल"))
        assertEquals("क्षत्रिय", Fuzzy.fold("क्षत्रिय"))
        // Thai tone marks change the word.
        assertNotEquals(Fuzzy.fold("ไก่"), Fuzzy.fold("ไก"))
        // が is not か.
        assertNotEquals(Fuzzy.fold("が"), Fuzzy.fold("か"))
    }

    @Test fun the_fold_keeps_a_hindi_name_its_length_so_a_match_is_marked() {
        val name = "हिंदी गाने.mp3"
        assertEquals(name.length, Fuzzy.fold(name).length)
        val v = Relevance.judge(Relevance.wordsOf("गाने"), name)
        assertNotNull(v)
        assertEquals(listOf(6..9), v!!.spans)
    }

    @Test fun a_highlight_never_ends_inside_a_syllable() {
        // "ह" alone is the start of हिं: marked whole.
        val v = Relevance.judge(Relevance.wordsOf("ह"), "हिंदी.txt")!!
        assertEquals(listOf(0..2), v.spans)
    }

    @Test fun a_hindi_name_is_read_as_its_words() {
        assertEquals(listOf(0..4, 6..9), Relevance.partsOf("हिंदी गाने"))
        // Still split where Latin splits.
        assertEquals(listOf(0..3, 4..8), Relevance.partsOf("mineCraft"))
    }

    @Test fun the_crawl_steers_by_whole_hindi_words() {
        // Nothing to assert on the order itself here: the split must not throw on marks.
        assertTrue(Relevance.wordsOf("हिंदी गाने").size == 2)
    }

    // ── the query language ──

    private class Row(
        override val name: String,
        override val isDir: Boolean = false,
        override val pathText: String = "/storage/emulated/0/$name",
    ) : Candidate {
        override val size: Long = 0
        override val mtime: Long = 0
        override val extension: String get() = if (isDir) "" else name.substringAfterLast('.', "").lowercase()
    }

    private fun matches(q: String, r: Row) = QueryEval.matches(QueryParser.parse(q).root, r, 0)

    @Test fun a_wildcard_matches_the_whole_name() {
        assertTrue(matches("*.md", Row("notes.md")))
        assertTrue(matches("*.MD", Row("Notes.md")))
        assertTrue(!matches("*.md", Row("notes.md.bak")))
        assertTrue(!matches("*.md", Row("readme.txt")))
        assertTrue(matches("IMG_????.jpg", Row("IMG_1234.jpg")))
        assertTrue(!matches("IMG_????.jpg", Row("IMG_12345.jpg")))
        assertTrue(matches("report*2026*", Row("report-q3-2026.pdf")))
        assertTrue(matches("*", Row("anything")))
        // A wildcard is a filter, not words to rank by.
        assertEquals("report", QueryParser.parse("report *.pdf").free)
        assertTrue(matches("-*.tmp", Row("a.txt")))
        assertTrue(!matches("-*.tmp", Row("a.tmp")))
    }

    @Test fun a_prefix_and_a_contains_wildcard() {
        assertTrue(Glob.matches("cache_*", "cache_thumbs.db"))
        assertFalse(Glob.matches("cache_*", "my cache_x"))
        assertTrue(Glob.matches("*cache*", "WebCache.db"))
        assertFalse(Glob.matches("*cache*", "notes.txt"))
        assertEquals("cache\\_%", Glob.like("cache_*"))
        assertEquals("%cache%", Glob.like("*cache*"))
    }

    @Test fun a_wildcard_as_sql_like() {
        assertEquals("%.md", Glob.like("*.md"))
        assertEquals("img\\_____.jpg", Glob.like("IMG_????.jpg"))
        assertEquals("50\\%%", Glob.like("50%*"))
        assertEquals("a\\_b", Glob.literal("a_b"))
    }

    @Test fun a_field_with_a_space_after_its_colon_takes_the_next_word() {
        val q = QueryParser.parse("ext: pdf")
        assertEquals("", q.free)
        assertTrue(matches("ext: pdf", Row("a.pdf")))
        assertTrue(!matches("ext: pdf", Row("pdf.txt")))
        assertEquals("holiday", QueryParser.parse("ext: pdf holiday").free)
        // Not a field word after it: left alone.
        assertTrue(QueryParser.parse("ext: type:image").unparsed.isNotEmpty())
    }

    @Test fun ext_and_type_take_lists_and_never_match_a_folder() {
        assertTrue(matches("ext:jpg,png", Row("a.png")))
        assertTrue(matches("ext:jpg;png", Row("a.jpg")))
        assertTrue(!matches("ext:jpg,png", Row("a.gif")))
        assertTrue(!matches("ext:pdf", Row("old.pdf", isDir = true)))
        assertTrue(!matches("type:image", Row("x.png", isDir = true)))
        assertTrue(matches("type:image,video", Row("a.mp4")))
    }

    @Test fun type_knows_the_words_people_use() {
        assertTrue(matches("type:pictures", Row("a.jpg")))
        assertTrue(matches("type:photo", Row("a.heic")))
        assertTrue(matches("type:music", Row("a.mp3")))
        assertTrue(matches("type:documents", Row("a.pdf")))
        assertTrue(matches("type:app", Row("a.apk")))
        assertTrue(matches("type:folders", Row("Download", isDir = true)))
        // A word it does not know is an extension.
        assertTrue(matches("type:pdf", Row("a.pdf")))
    }

    @Test fun a_field_the_row_cannot_answer_is_unknown_not_false() {
        val knows = { f: QField -> f != QField.PKG }
        fun v(q: String, r: Row) = QueryEval.verdict(QueryParser.parse(q).root, r, 0, knows)
        assertEquals(null, v("pkg:com.google", Row("a.apk")))
        assertEquals(null, v("-pkg:com.google", Row("a.apk")))
        assertEquals(false, v("type:image pkg:x", Row("a.txt")))
        assertEquals(null, v("type:image OR pkg:x", Row("a.txt")))
        assertEquals(true, v("type:image OR pkg:x", Row("a.png")))
        assertEquals(false, v("in:Download", Row("a.txt", pathText = "/storage/emulated/0/DCIM/a.txt")))
        assertEquals(true, v("*.txt", Row("a.txt")))
    }
}
