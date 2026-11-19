package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeMotionTest {

    private fun dir(path: String) = VNode(VPath.of("local", path), true, -1, 0)
    private fun file(path: String) = VNode(VPath.of("local", path), false, 10, 0)

    private val root = VPath.of("local", "/")
    private val a = dir("/a")
    private val b = file("/b")
    private val top = listOf(a, b)
    private val kids = listOf(file("/a/one"), dir("/a/two"))

    private fun inputs(
        open: Set<VPath> = emptySet(),
        branches: Map<VPath, List<VNode>> = emptyMap(),
        cwd: VPath? = root,
        rows: List<VNode> = top,
    ) = TreeMotion.inputsOf(cwd, rows, open, branches, TreeRows.flatten(rows, open, branches))

    @Test
    fun `opening a folder in place is a fold`() {
        assertTrue(TreeMotion.isFold(inputs(), inputs(open = setOf(a.path))))
    }

    @Test
    fun `closing one is a fold`() {
        val open = inputs(open = setOf(a.path), branches = mapOf(a.path to kids))
        assertTrue(TreeMotion.isFold(open, inputs(branches = mapOf(a.path to kids))))
    }

    @Test
    fun `a branch arriving in place of its Reading row is a fold`() {
        val reading = inputs(open = setOf(a.path))
        val read = inputs(open = reading.open, branches = mapOf(a.path to kids))
        assertTrue(TreeMotion.isFold(reading, read))
    }

    @Test
    fun `an open branch changing its contents is not`() {
        val before = inputs(open = setOf(a.path), branches = mapOf(a.path to kids))
        val after = inputs(open = before.open, branches = mapOf(a.path to kids.drop(1)))
        assertFalse(TreeMotion.isFold(before, after))
    }

    @Test
    fun `another folder is not, nor a new top listing`() {
        val here = inputs(open = setOf(a.path))
        assertFalse(TreeMotion.isFold(here, inputs(open = setOf(a.path), cwd = a.path)))
        assertFalse(TreeMotion.isFold(here, inputs(open = emptySet(), rows = listOf(b, a))))
    }

    @Test
    fun `the same inputs are not a change at all`() {
        val here = inputs(open = setOf(a.path))
        assertFalse(TreeMotion.isFold(here, here))
    }
}
