package dev.niccc2007.filet.browser

import dev.niccc2007.filet.browser.QueryChips.Chip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search bar's filters as chips, and the suggestions under it. */
class QueryChipsTest {

    private val fields = listOf("type:", "ext:", "size:>", "modified:<", "name:", "from:", "dup:1")

    @Test fun a_finished_filter_becomes_a_chip() {
        val s = QueryChips.split("ext:pdf holiday")
        assertEquals(listOf(Chip("ext:pdf")), s.chips)
        assertEquals("holiday", s.tail)
        assertEquals("ext: pdf", s.chips[0].label)
    }

    @Test fun a_filter_still_being_typed_stays_text() {
        assertEquals(QueryChips.Split(emptyList(), "ext:pd"), QueryChips.split("ext:pd"))
        assertEquals(QueryChips.Split(emptyList(), "ext:"), QueryChips.split("ext:"))
    }

    @Test fun a_space_between_field_and_value_is_still_one_filter() {
        val s = QueryChips.split("ext: pdf ")
        assertEquals(listOf(Chip("ext:pdf")), s.chips)
        assertEquals("", s.tail)
        // While the value is still being typed, neither half is a chip yet.
        assertEquals(emptyList<Chip>(), QueryChips.split("ext: pd").chips)
    }

    @Test fun an_operator_alone_is_not_a_filter() {
        assertEquals(emptyList<Chip>(), QueryChips.split("size:> ").chips)
        assertEquals(listOf(Chip("size:>10mb")), QueryChips.split("size:>10mb ").chips)
    }

    @Test fun words_that_only_look_like_fields_stay_text() {
        val s = QueryChips.split("10:30 notes:draft ")
        assertEquals(emptyList<Chip>(), s.chips)
        assertEquals("10:30 notes:draft ", s.tail)
    }

    @Test fun a_query_with_or_is_shown_as_typed() {
        val q = "type:image OR ext:pdf "
        assertEquals(QueryChips.Split(emptyList(), q), QueryChips.split(q))
        assertEquals(QueryChips.Split(emptyList(), "(a b) ext:pdf "), QueryChips.split("(a b) ext:pdf "))
    }

    @Test fun a_negated_and_a_quoted_filter_are_chips() {
        val s = QueryChips.split("-in:Android in:\"My Folder\" x")
        assertEquals(listOf(Chip("-in:Android"), Chip("in:\"My Folder\"")), s.chips)
        assertEquals("-in: Android", s.chips[0].label)
        assertEquals("in: My Folder", s.chips[1].label)
        assertEquals("x", s.tail)
    }

    @Test fun the_space_after_a_typed_word_is_kept() {
        assertEquals("holiday ", QueryChips.split("ext:pdf holiday ").tail)
    }

    @Test fun joining_puts_the_filters_first_and_keeps_them_finished() {
        assertEquals("ext:pdf holiday", QueryChips.join(listOf(Chip("ext:pdf")), "holiday"))
        assertEquals("ext:pdf ", QueryChips.join(listOf(Chip("ext:pdf")), ""))
        assertEquals("plain", QueryChips.join(emptyList(), "plain"))
        val q = QueryChips.join(listOf(Chip("ext:pdf")), "")
        assertEquals(listOf(Chip("ext:pdf")), QueryChips.split(q).chips)
    }

    @Test fun the_cross_removes_one_chip() {
        assertEquals("type:image holiday", QueryChips.remove("ext:pdf type:image holiday", 0))
        assertEquals("holiday", QueryChips.remove("ext:pdf holiday", 0))
    }

    @Test fun a_tap_puts_the_chip_back_into_the_field() {
        assertEquals("type:image ext:pdf", QueryChips.edit("ext:pdf type:image ", 0))
        assertEquals("type:image holiday ext:pdf", QueryChips.edit("ext:pdf type:image holiday", 0))
        val back = QueryChips.split(QueryChips.edit("ext:pdf ", 0))
        assertEquals(QueryChips.Split(emptyList(), "ext:pdf"), back)
    }

    @Test fun backspace_on_an_empty_field_opens_the_last_chip() {
        assertEquals("ext:pdf type:image", QueryChips.unchip("ext:pdf type:image "))
        // Something typed: backspace is the field's own.
        assertEquals("ext:pdf a", QueryChips.unchip("ext:pdf a"))
        assertEquals("", QueryChips.unchip(""))
    }

    @Test fun an_empty_bar_offers_the_fields() {
        val got = QueryChips.suggest("", fields)
        assertEquals(fields, got.map { it.label })
        assertEquals("type:", got[0].query)
    }

    @Test fun a_word_typed_still_has_the_fields_after_it() {
        val got = QueryChips.suggest("holiday", fields)
        assertEquals("holiday type:", got.first { it.label == "type:" }.query)
    }

    @Test fun a_field_in_use_is_not_offered_again() {
        val labels = QueryChips.suggest("ext:pdf ", fields).map { it.label }
        assertTrue("ext:" !in labels)
        assertTrue("type:" in labels)
        assertTrue("dup:1" !in QueryChips.suggest("dup:1 ", fields).map { it.label })
    }

    @Test fun after_type_its_kinds_are_offered() {
        val got = QueryChips.suggest("type:", fields)
        assertEquals("image", got[0].label)
        assertEquals("type:image ", got[0].query)
        assertEquals(listOf("audio", "archive", "app"), QueryChips.suggest("type:a", fields).map { it.label })
    }

    @Test fun a_value_tap_finishes_the_filter_into_a_chip() {
        val q = QueryChips.suggest("ext:pdf holiday ext:m", fields).first { it.label == "mp4" }.query
        assertEquals("ext:pdf holiday ext:mp4 ", q)
        assertEquals(listOf(Chip("ext:pdf"), Chip("ext:mp4")), QueryChips.split(q).chips)
    }

    @Test fun a_value_after_a_space_is_completed_in_place() {
        assertEquals(listOf("pdf", "png"), QueryChips.suggest("ext: p", fields).map { it.label })
        assertEquals("ext:pdf ", QueryChips.suggest("ext: p", fields)[0].query)
        assertEquals("ext:pdf ", QueryChips.suggest("ext: ", fields)[0].query)
    }

    @Test fun a_value_typed_in_full_can_still_be_finished() {
        val got = QueryChips.suggest("type:image", fields)
        assertEquals(listOf("image"), got.map { it.label })
        assertEquals("type:image ", got[0].query)
    }

    @Test fun the_size_and_age_cut_offs_follow_their_operator() {
        assertEquals(listOf(">10mb", ">100mb", ">1gb"), QueryChips.suggest("size:>", fields).map { it.label })
        assertEquals("-type:video ", QueryChips.suggest("-type:vi", fields)[0].query)
    }

    @Test fun a_field_with_free_text_offers_nothing_while_it_is_typed() {
        assertEquals(emptyList<QueryChips.Suggestion>(), QueryChips.suggest("name:rep", fields))
    }

    @Test fun every_suggested_value_is_one_the_search_knows() {
        for (s in QueryChips.suggest("ext:", fields)) {
            assertTrue(s.label, dev.niccc2007.filet.vfs.types.FileTypes.kindOf(s.label) != null)
        }
        for (s in QueryChips.suggest("type:", fields)) {
            val known = dev.niccc2007.filet.index.QueryEval.typeKind(s.label) != null ||
                s.label in dev.niccc2007.filet.index.QueryEval.FOLDER_WORDS
            assertTrue(s.label, known)
        }
    }

    @Test fun a_finished_wildcard_is_a_pill_too() {
        val s = QueryChips.split("*.md -cache_* notes")
        assertEquals(listOf(Chip("*.md"), Chip("-cache_*")), s.chips)
        assertEquals("*.md", s.chips[0].label)
        assertEquals("-cache_*", s.chips[1].label)
        assertEquals("notes", s.tail)
        // Still being typed: text.
        assertEquals(emptyList<Chip>(), QueryChips.split("*.m").chips)
    }

    @Test fun a_space_straight_after_a_field_is_taken_back() {
        assertEquals("type:", QueryChips.absorb("type:", "type: "))
        assertEquals("a -ext:", QueryChips.absorb("a -ext:", "a -ext: "))
        // Anything else is the keyboard's.
        assertEquals("holiday ", QueryChips.absorb("holiday", "holiday "))
        assertEquals("type:image ", QueryChips.absorb("type:image", "type:image "))
        assertEquals("type:f", QueryChips.absorb("type:", "type:f"))
        assertEquals("10:30 ", QueryChips.absorb("10:30", "10:30 "))
    }

    @Test fun a_word_being_typed_is_offered_as_a_prefix() {
        val got = QueryChips.suggest("ext:pdf cache", fields)
        assertEquals("cache*", got[0].label)
        assertEquals("ext:pdf cache* ", got[0].query)
        assertEquals(listOf(Chip("ext:pdf"), Chip("cache*")), QueryChips.split(got[0].query).chips)
        // One letter, a wildcard already, or a finished word: no prefix.
        assertTrue(QueryChips.suggest("c", fields).none { it.label.endsWith("*") })
        assertTrue(QueryChips.suggest("cache*", fields).none { it.label == "cache**" })
        assertTrue(QueryChips.suggest("cache ", fields).none { it.label.endsWith("*") })
    }

    @Test fun suggestions_never_move_the_words_of_an_or_query() {
        assertEquals("a OR type:image ", QueryChips.suggest("a OR type:im", fields)[0].query)
    }
}
