package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Test

/** One tap on Save, for each remembered way: a file is never overwritten or copied by surprise. */
class SavePlanTest {
    @org.junit.Test
    fun `edit here names the remembered way, and promises nothing when save asks`() {
        org.junit.Assert.assertEquals("Crop, draw, turn, resize.", SavePlan.editHereDetail(SaveWay.ASK))
        org.junit.Assert.assertEquals("Crop, draw, turn, resize. Replaces the file.", SavePlan.editHereDetail(SaveWay.REPLACE))
        org.junit.Assert.assertEquals("Crop, draw, turn, resize. Saved as a copy.", SavePlan.editHereDetail(SaveWay.NEW))
    }


    @Test
    fun askAlwaysOpensTheMenu() {
        assertEquals(SavePlan.Step.MENU, SavePlan.of(SaveWay.ASK, canReplace = true))
        assertEquals(SavePlan.Step.MENU, SavePlan.of(SaveWay.ASK, canReplace = false))
    }

    @Test
    fun replaceWritesOverOnlyWhenItCan() {
        assertEquals(SavePlan.Step.REPLACE, SavePlan.of(SaveWay.REPLACE, canReplace = true))
        // Nothing changed, a read-only folder, a format that cannot be written back: the menu.
        assertEquals(SavePlan.Step.MENU, SavePlan.of(SaveWay.REPLACE, canReplace = false))
    }

    @Test
    fun saveAsNewAlwaysGoesToThePicker() {
        assertEquals(SavePlan.Step.NEW, SavePlan.of(SaveWay.NEW, canReplace = true))
        assertEquals(SavePlan.Step.NEW, SavePlan.of(SaveWay.NEW, canReplace = false))
    }

    @Test
    fun anUnknownStoredWayIsAsk() {
        assertEquals(SaveWay.ASK, SaveWay.parse(null))
        assertEquals(SaveWay.ASK, SaveWay.parse("SOMETHING_OLD"))
        assertEquals(SaveWay.REPLACE, SaveWay.parse("REPLACE"))
    }

    @Test
    fun eachEditorHasItsOwnKey() {
        assertEquals(SaveEditor.entries.size, SaveEditor.entries.map { it.key }.toSet().size)
    }
}
