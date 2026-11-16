package dev.niccc2007.filet.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A script's file carries its name; see [ScriptNames]. */
class ScriptNamesTest {

    @Test fun a_name_becomes_a_file_name_without_the_characters_no_file_system_takes() {
        assertEquals("Sort downloads", ScriptNames.fileName("Sort downloads"))
        assertEquals("a b c", ScriptNames.fileName("a/b:c"))
        assertEquals("Script", ScriptNames.fileName("  ??  "))
        assertEquals("dots", ScriptNames.fileName("..dots.."))
        assertEquals(80, ScriptNames.fileName("x".repeat(200)).length)
    }

    @Test fun a_taken_name_gets_a_number_whatever_its_case() {
        assertEquals("Tidy", ScriptNames.unique("Tidy", setOf("Other")))
        assertEquals("Tidy 2", ScriptNames.unique("Tidy", setOf("tidy")))
        assertEquals("Tidy 3", ScriptNames.unique("Tidy", setOf("Tidy", "TIDY 2")))
    }

    @Test fun only_the_old_timestamp_names_are_renamed() {
        assertTrue(ScriptNames.isLegacy("s1731412345678"))
        assertFalse(ScriptNames.isLegacy("Sort downloads"))
        assertFalse(ScriptNames.isLegacy("s12"))
    }

    @Test fun renaming_changes_the_name_line_and_nothing_else() {
        val src = "-- @name    Old\n-- @read    local:///a\n\nprint('hi')"
        assertEquals("-- @name    New one\n-- @read    local:///a\n\nprint('hi')", ScriptNames.withName(src, "New one"))
        assertEquals("New one", ScriptPermissions.parse(ScriptNames.withName(src, "New one")).first)
    }

    @Test fun a_script_without_a_name_line_gets_one_at_the_top() {
        val out = ScriptNames.withName("print('hi')", "Hello")
        assertEquals("Hello", ScriptPermissions.parse(out).first)
        assertTrue(out.endsWith("print('hi')"))
    }

    @Test fun a_name_line_after_the_header_is_not_the_name() {
        val src = "-- @read local:///a\nprint('x')\n-- @name not this"
        val out = ScriptNames.withName(src, "Real")
        assertEquals("Real", ScriptPermissions.parse(out).first)
        assertTrue(out.endsWith("-- @name not this"))
    }
}
