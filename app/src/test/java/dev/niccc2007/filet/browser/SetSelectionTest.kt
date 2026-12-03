package dev.niccc2007.filet.browser

import dev.niccc2007.filet.browser.SetSelection.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every part of one split set selected stands for that set; anything mixed in does not. */
class SetSelectionTest {

    @Test fun every_zip_volume_with_its_last_plain_zip_is_the_set() {
        val parts = listOf(Part("sound.z01", "sound", true), Part("sound.z02", "sound", true), Part("sound.zip", null))
        assertEquals(0, SetSelection.standIn(parts))
    }

    @Test fun the_last_zip_with_its_own_verdict_counts_too() {
        val parts = listOf(Part("sound.zip", "sound", true), Part("sound.z01", "sound", true))
        assertEquals(0, SetSelection.standIn(parts))
    }

    @Test fun numbered_parts_are_the_set_and_some_of_them_still_are() {
        assertEquals(0, SetSelection.standIn(listOf(Part("x.7z.001", "x.7z"), Part("x.7z.002", "x.7z"), Part("x.7z.003", "x.7z"))))
        assertEquals(0, SetSelection.standIn(listOf(Part("x.7z.002", "x.7z"), Part("x.7z.003", "x.7z"))))
    }

    @Test fun anything_else_in_the_selection_is_not_one_set() {
        assertNull(SetSelection.standIn(listOf(Part("sound.z01", "sound", true), Part("notes.txt", null))))
        assertNull(SetSelection.standIn(listOf(Part("a.7z.001", "a.7z"), Part("b.7z.001", "b.7z"))))
        // A plain .zip is the last volume only of its own set, and only of a zip-volume set.
        assertNull(SetSelection.standIn(listOf(Part("sound.z01", "sound", true), Part("other.zip", null))))
        assertNull(SetSelection.standIn(listOf(Part("x.7z.001", "x.7z"), Part("x.7z.zip", null))))
    }

    @Test fun one_file_or_nothing_known_is_left_to_the_one_file_rule() {
        assertNull(SetSelection.standIn(listOf(Part("x.7z.001", "x.7z"))))
        assertNull(SetSelection.standIn(listOf(Part("a.zip", null), Part("b.zip", null))))
    }
}
