package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stale folder, and the syscall storm that must not replace it.
 *
 * Every test here is one of the two failure modes. A rule that always returns true fixes the
 * report and re-reads a directory every time a tab is tapped; a rule that always returns false
 * is what shipped. Both are covered, so neither can pass by accident.
 */
class FolderFreshnessTest {

    private fun ask(
        isFolder: Boolean = true,
        hasPath: Boolean = true,
        loading: Boolean = false,
        visible: Boolean = true,
        listedAt: Int = 4,
        world: Int = 4,
    ) = FolderFreshness.shouldRelist(isFolder, hasPath, loading, visible, listedAt, world)

    // ── the report ──

    @Test
    fun `a visible folder that is behind the world is re-read`() {
        // A file was moved out of a folder that another tab was showing. That tab is behind.
        assertTrue(ask(listedAt = 4, world = 5))
    }

    @Test
    fun `a tab that was hidden when the move happened is re-read as soon as it is shown`() {
        assertFalse("nothing is read while it is off screen", ask(visible = false, listedAt = 4, world = 9))
        assertTrue("and it is read the moment it comes back", ask(visible = true, listedAt = 4, world = 9))
    }

    @Test
    fun `a pane that has never listed anything reads`() {
        assertTrue(ask(listedAt = FolderFreshness.NEVER, world = 0))
    }

    @Test
    fun `revision zero is a real revision and not treated as never`() {
        // NEVER is -1 precisely so this case works: a pane that listed at the very first
        // revision is up to date, not unread.
        assertFalse(ask(listedAt = 0, world = 0))
    }

    // ── the storm this must not become ──

    @Test
    fun `an up-to-date folder is left alone`() {
        assertFalse("this is the whole reason for the counter", ask(listedAt = 7, world = 7))
    }

    @Test
    fun `a read already in flight is not raced with a second one`() {
        assertFalse(ask(loading = true, listedAt = 4, world = 5))
    }

    @Test
    fun `panes that are not folders are never decided here`() {
        // Home, Nearby, Scripts and Settings answer to refreshPlan. Re-listing Nearby on a tab
        // tap would restart peer discovery every time the strip was touched.
        assertFalse(ask(isFolder = false, listedAt = 1, world = 99))
    }

    @Test
    fun `a folder pane with no path has nothing to read`() {
        assertFalse(ask(hasPath = false, listedAt = 1, world = 99))
    }

    // ── the control ──

    @Test
    fun `the rule can say yes and no on the same inputs bar one`() {
        // A positive control against a rule that is accidentally constant. If either of these
        // stops holding, every assertion above is passing for the wrong reason.
        assertTrue(ask(listedAt = 1, world = 2))
        assertFalse(ask(listedAt = 2, world = 2))
    }

    @Test
    fun `a stale pane waits rather than re-listing under a drag`() {
        // Replacing the list replaces the row the finger is on, its pointer handler goes with
        // it, and the gesture dies. Reported as a drag near the bottom of a pane letting go by
        // itself, which was the volume poll landing mid-gesture on its own eight-second timer.
        assertFalse(
            FolderFreshness.shouldRelist(
                isFolder = true, hasPath = true, loading = false, visible = true,
                listedAtRevision = 1, worldRevision = 2, dragging = true,
            ),
        )
    }

    @Test
    fun `a complete listing is drawn whole, whatever was on screen`() {
        // Nothing drawn chunk by chunk: a big folder entered with nothing on screen changed its
        // top rows at every chunk, and a re-list replaced its rows with a scattering of them.
        val all = (1..2328).map { "f$it" }
        // nothing before, something after. wow
        assertEquals(all, FolderFreshness.rowsAfter(shown = emptyList(), arrived = all, complete = true))
        assertEquals(all, FolderFreshness.rowsAfter(shown = listOf("old"), arrived = all, complete = true))
        // An empty folder read to the end is empty, not unknown.
        assertEquals(emptyList<String>(), FolderFreshness.rowsAfter(shown = listOf("gone"), arrived = emptyList(), complete = true))
    }

    @Test
    fun `a listing that fails part way keeps what was read only when nothing was shown`() {
        val part = listOf("a", "b")
        assertEquals(part, FolderFreshness.rowsAfter(shown = emptyList(), arrived = part, complete = false))
        // A re-list that fails leaves the rows on screen; the error says the rest.
        assertNull(FolderFreshness.rowsAfter(shown = listOf("a", "b", "c"), arrived = part, complete = false))
        // Nothing read and nothing shown: the error alone.
        assertNull(FolderFreshness.rowsAfter(shown = emptyList(), arrived = emptyList<String>(), complete = false))
    }

    @Test
    fun `the same pane re-lists as soon as the drag is over`() {
        // Deferred, not dropped: the revision that made it stale is still there.
        assertTrue(
            FolderFreshness.shouldRelist(
                isFolder = true, hasPath = true, loading = false, visible = true,
                listedAtRevision = 1, worldRevision = 2, dragging = false,
            ),
        )
    }
}
