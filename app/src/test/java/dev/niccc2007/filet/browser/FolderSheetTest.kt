package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the folder rows of Details say. See [FolderSheet]. */
class FolderSheetTest {

    private val t = FolderTally(10, 2, 1_000, 3, 1, "big", 600, true, 0, 0)
    private val now = 10L * 60 * 60 * 1000

    @Test fun `a running measure shows its progress, and a missing figure offers the button`() {
        assertEquals(FolderSheet.Sheet.Measuring(t), FolderSheet.of(FolderTotal.Confirming(1_000), t, 0, unasked = true, now = now))
        assertEquals(FolderSheet.Sheet.Empty(offer = true), FolderSheet.of(FolderTotal.Unknown, null, 0, unasked = false, now = now))
    }

    @Test fun `settled is confirmed with no button, last known names its age and offers a fresh read`() {
        val settled = FolderSheet.of(FolderTotal.Settled(1_000), t, now - 5_000, unasked = true, now = now) as FolderSheet.Sheet.Shown
        assertEquals("Confirmed", settled.status)
        assertFalse(settled.offer)
        val last = FolderSheet.of(FolderTotal.LastKnown(1_000, checking = false), t, now - 2 * 3_600_000, unasked = true, now = now) as FolderSheet.Sheet.Shown
        assertEquals("Measured 2 h ago", last.status)
        assertTrue(last.offer)
        val checking = FolderSheet.of(FolderTotal.LastKnown(1_000, checking = true), t, now - 60_000, unasked = true, now = now) as FolderSheet.Sheet.Shown
        assertEquals("Measured 1 min ago · Checking…", checking.status)
        assertFalse(checking.offer)
    }

    @Test fun `a floor says why it is one and reads at least`() {
        val refused = FolderSheet.of(FolderTotal.AtLeast(1_000), t.copy(unreadable = 2), 0, unasked = true, now = now) as FolderSheet.Sheet.Shown
        assertTrue(refused.floor)
        assertEquals("Not confirmed: 2 folders could not be read", refused.status)
        val unsized = FolderSheet.of(FolderTotal.AtLeast(1_000), t, 0, unasked = true, now = now) as FolderSheet.Sheet.Shown
        assertEquals("Not confirmed: some files gave no size", unsized.status)
    }
}
