package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tree's top gutter, a fold closed in view, and a drive asked for at once. */
class BatchRulesTest {
    private fun dir(path: String) = VNode(VPath.of("local", path), true, -1, 0)
    private fun file(path: String) = VNode(VPath.of("local", path), false, 10, 0)

    @Test
    fun `a top level of files alone keeps no room for a chevron`() {
        val files = listOf(TreeRow(file("/a.jpg"), 0), TreeRow(file("/b.pdf"), 0))
        assertFalse(TreeRows.topGutter(files))
        assertFalse("nothing at all", TreeRows.topGutter(emptyList()))
    }

    @Test
    fun `one folder at the top gives every top row the room`() {
        val mixed = listOf(TreeRow(dir("/Camera"), 0), TreeRow(file("/a.jpg"), 0))
        assertTrue(TreeRows.topGutter(mixed))
    }

    @Test
    fun `a folder one level in or a placeholder is not the top level's folder`() {
        val inner = listOf(TreeRow(file("/a.jpg"), 0), TreeRow(dir("/x/Inner"), 1))
        assertFalse(TreeRows.topGutter(inner))
        val reading = listOf(TreeRow(dir("/"), 0, loading = true), TreeRow(file("/a.jpg"), 0))
        assertFalse(TreeRows.topGutter(reading))
        val nothing = listOf(TreeRow(dir("/"), 0, empty = true))
        assertFalse(TreeRows.topGutter(nothing))
    }

    @Test
    fun `closing a fold in view leaves the list where it is`() {
        val shown = listOf(4, 5, 6, 7, 8, 9)
        assertTrue("its row on screen", RevealScroll.stays(onlyIfHidden = true, row = 6, shown = shown))
        assertTrue("partly on screen still counts", RevealScroll.stays(onlyIfHidden = true, row = 4, shown = shown))
        assertFalse("its row scrolled away above: brought back", RevealScroll.stays(onlyIfHidden = true, row = 1, shown = shown))
        assertFalse("a plain reveal always scrolls", RevealScroll.stays(onlyIfHidden = false, row = 6, shown = shown))
    }

    @Test
    fun `a drive asked for is asked whatever its backoff, the poll keeps backing off`() {
        // Sixteen misses deep, pass 3: the poll skips it; a refresh does not.
        assertFalse(VolumePolling.shouldProbe(3, misses = 6))
        assertTrue(VolumePolling.shouldProbe(3, misses = 6, asked = true))
        for (pass in 1L..15L) assertTrue(VolumePolling.shouldProbe(pass, misses = 4, asked = true))
    }
}
