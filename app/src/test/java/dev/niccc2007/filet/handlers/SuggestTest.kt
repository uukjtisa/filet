package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The editor's suggestion rules. See [Suggest]. */
class SuggestTest {

    private val lua = Vocabulary.forExtension("lua")

    @Test fun the_name_being_typed_and_its_owner() {
        assertEquals("fs" to "li", Suggest.prefixAt("  for x in fs.li", 16))
        assertEquals(null to "pri", Suggest.prefixAt("pri", 3))
        assertEquals("fs" to "", Suggest.prefixAt("fs.", 3))
        assertEquals(null to "", Suggest.prefixAt("x = (", 5))
    }

    @Test fun a_call_suggests_the_rest_with_what_it_takes_and_lands_inside_the_brackets() {
        val g = Suggest.complete("fs", "li", lua, emptyList())!!
        assertEquals("st()", g.insert)
        assertEquals("st(path)", g.shown)
        assertEquals(1, g.caretBack)
    }

    @Test fun a_table_suggests_a_member_as_soon_as_the_dot_is_typed() {
        assertTrue(Suggest.complete("paths", "", lua, emptyList()) != null)
        val g = Suggest.complete("paths", "dow", lua, emptyList())!!
        assertEquals("nload", g.insert)
        assertEquals(0, g.caretBack)
    }

    @Test fun a_call_that_takes_nothing_puts_the_caret_after_it() {
        val g = Suggest.complete("filet", "refr", lua, emptyList())!!
        assertEquals("esh()", g.insert)
        assertEquals(0, g.caretBack)
    }

    @Test fun a_name_typed_in_full_offers_its_brackets() {
        val g = Suggest.complete("fs", "list", lua, emptyList())!!
        assertEquals("()", g.insert)
        assertEquals("(path)", g.shown)
    }

    @Test fun globals_and_lua_s_library() {
        assertEquals("int()", Suggest.complete(null, "pr", lua, emptyList())!!.insert)
        assertEquals("rmat()", Suggest.complete("string", "fo", lua, emptyList())!!.insert)
        assertEquals("ction", Suggest.complete(null, "fun", lua, emptyList())!!.insert)
    }

    @Test fun names_from_files_come_after_the_language_and_keep_their_case() {
        val words = listOf("moved", "Movies", "bucket")
        assertEquals("ket", Suggest.complete(null, "buc", lua, words)!!.insert)
        assertEquals("ies", Suggest.complete(null, "Mov", lua, words)!!.insert)
        assertNull("one letter is not enough for a file's word", Suggest.complete(null, "b", Vocabulary.forExtension("txt"), words))
        assertEquals("ket", Suggest.complete("item", "buc", lua, words)!!.insert)
    }

    @Test fun another_language_gets_its_own_words_not_filet_s() {
        val kt = Vocabulary.forExtension("kt")
        assertNull(Suggest.complete("fs", "li", kt, emptyList()))
        assertEquals("per", Suggest.complete(null, "su", kt, emptyList())?.insert)
    }

    @Test fun inside_a_string_and_on_a_header_line() {
        assertEquals("local:///storage/emulated/0/Do", Suggest.stringAt("fs.list(\"local:///storage/emulated/0/Do", 39))
        assertNull(Suggest.stringAt("fs.list(\"a\") x", 14))
        assertEquals("local:///sto", Suggest.stringAt("-- @read    local:///sto", 24))
        assertNull(Suggest.stringAt("print(1) -- \"not a string", 25))
    }

    @Test fun a_path_suggests_the_next_folder_with_its_slash() {
        assertEquals("local:///storage/emulated/0" to "Do", Suggest.pathAt("local:///storage/emulated/0/Do"))
        assertNull(Suggest.pathAt("hello/world"))
        assertNull(Suggest.pathAt("local://"))
        val kids = listOf("Documents" to true, "Download" to true, "dog.txt" to false, ".hidden" to true)
        assertEquals("cuments/", Suggest.completePath("Do", kids)!!.insert)
        assertEquals("g.txt", Suggest.completePath("do", kids)!!.insert)
        assertNull(Suggest.completePath(".h", kids))
    }

    @Test fun words_are_counted_and_ranked() {
        val counts = Suggest.wordsOf("local moved = 0\nmoved = moved + 1\nprint(x)")
        assertEquals(3, counts["moved"])
        assertNull(counts["x"])
        assertEquals("moved", Suggest.ranked(counts).first())
    }
}
