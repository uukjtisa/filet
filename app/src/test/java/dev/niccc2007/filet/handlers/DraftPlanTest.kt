package dev.niccc2007.filet.handlers

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A draft is offered only when it holds something the file does not, and is read back exactly. */
class DraftPlanTest {

    private val notes = VPath.of("local", "/storage/emulated/0/notes.txt")

    @Test
    fun offeredOnlyWhenItDiffersFromTheFile() {
        val d = Draft("a\nb\nc", at = 1L, baseSize = 5, baseModified = 10)
        assertTrue(DraftPlan.offer(d, "a\nb"))
        assertFalse(DraftPlan.offer(d, "a\nb\nc"))
        // nobody remembers "anything"
        assertFalse(DraftPlan.offer(null, "anything"))
    }

    @Test
    fun aFileChangedSinceIsSaid() {
        val d = Draft("x", at = 1L, baseSize = 5, baseModified = 10)
        assertFalse(DraftPlan.changedSince(d, size = 5, modified = 10))
        assertTrue(DraftPlan.changedSince(d, size = 6, modified = 10))
        assertTrue(DraftPlan.changedSince(d, size = 5, modified = 11))
    }

    @Test
    fun linesDifferingCountsChangedAddedAndRemoved() {
        assertEquals(0, DraftPlan.linesDiffering("a\nb", "a\nb"))
        assertEquals(1, DraftPlan.linesDiffering("a\nb", "a\nB"))
        assertEquals(2, DraftPlan.linesDiffering("a", "a\nb\nc"))
    }

    @Test
    fun theStoredFormRoundTripsAndRefusesAnotherPath() {
        val d = Draft("line one\n\"quoted\"\n", at = 42L, baseSize = 7, baseModified = 99)
        val raw = DraftPlan.encode(notes, d)
        assertEquals(d, DraftPlan.decode(raw, notes))
        assertNull(DraftPlan.decode(raw, VPath.of("local", "/storage/emulated/0/other.txt")))
        assertNull(DraftPlan.decode("not json", notes))
    }

    @Test
    fun theKeyNamesNothingAndDiffersPerPath() {
        val k = DraftPlan.keyOf(notes)
        assertFalse(k.contains("notes"))
        assertEquals(24, k.length)
        assertNotEquals(k, DraftPlan.keyOf(VPath.of("local", "/storage/emulated/0/notes2.txt")))
    }
}
