package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.browser.FolderTotal
import dev.niccc2007.filet.browser.TotalLook
import dev.niccc2007.filet.browser.isFloor
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** From a record to the state a row prints. See [FolderState]. */
class FolderStateTest {

    private val path = VPath("local", "/d")
    private fun record(state: DirState, sub: SubTotals) = SizeRecord(path, state, DirFacts.EMPTY, 0, sub)

    @Test fun `no record is a dash, or a running count from zero`() {
        assertEquals(FolderTotal.Unknown, FolderState.of(null, checked = false, running = false))
        assertEquals(FolderTotal.Confirming(0), FolderState.of(null, checked = false, running = true))
    }

    @Test fun `a folder known only from its parent has no figure yet`() {
        val r = record(DirState.UNLISTED, SubTotals(open = 1))
        assertEquals(FolderTotal.Unknown, FolderState.of(r, checked = false, running = false))
    }

    @Test fun `anything unread, refused or unsized beneath is a floor`() {
        for (sub in listOf(SubTotals(bytes = 5, open = 1), SubTotals(bytes = 5, blocked = 1), SubTotals(bytes = 5, unsized = 1))) {
            assertEquals(FolderTotal.AtLeast(5), FolderState.of(record(DirState.LISTED, sub), checked = true, running = false))
            assertEquals(FolderTotal.Confirming(5), FolderState.of(record(DirState.LISTED, sub), checked = true, running = true))
        }
    }

    @Test fun `complete and checked this session is settled, and complete but unchecked is last known`() {
        val r = record(DirState.LISTED, SubTotals(bytes = 9, files = 2))
        assertEquals(FolderTotal.Settled(9), FolderState.of(r, checked = true, running = false))
        assertEquals(FolderTotal.LastKnown(9, checking = false), FolderState.of(r, checked = false, running = false))
        assertEquals(FolderTotal.LastKnown(9, checking = true), FolderState.of(r, checked = false, running = true))
        assertFalse("a last-known figure prints without a +", FolderTotal.LastKnown(9, true).isFloor())
    }

    @Test fun `a last-known figure breathes only while it is checked, and never spins`() {
        assertEquals(TotalLook.CHECKING, TotalLook.of(FolderTotal.LastKnown(9, checking = true), waiting = false))
        assertEquals(TotalLook.FIGURE, TotalLook.of(FolderTotal.LastKnown(9, checking = false), waiting = true))
    }

    @Test fun `a figure nothing will re-check is marked approximate, and loses the mark while it is measured`() {
        val r = record(DirState.LISTED, SubTotals(bytes = 9, files = 2))
        assertEquals(FolderTotal.LastKnown(9, checking = false, approx = true), FolderState.of(r, checked = false, running = false, rechecks = false))
        assertEquals(FolderTotal.LastKnown(9, checking = true, approx = false), FolderState.of(r, checked = false, running = true, rechecks = false))
        assertEquals("~9 B", dev.niccc2007.filet.browser.RowDetails.totalOf(FolderTotal.LastKnown(9, false, approx = true)))
    }
}
