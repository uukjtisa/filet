package dev.niccc2007.filet.browser

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** New inside ›: one folder held in Tree view, and nowhere else. See [NewInside]. */
class NewInsideTest {

    private val oneFolder = SelectionShape(count = 1, folders = 1)

    @Test
    fun `offered for one writable folder held in Tree view`() {
        assertTrue(NewInside.offered(tree = true, shape = oneFolder, picking = false, locker = false, readOnly = null))
    }

    @Test
    fun `not in a list or grid, nor for a file, two folders, a pick, the Locker or a read-only drive`() {
        assertFalse(NewInside.offered(false, oneFolder, false, false, null))
        assertFalse(NewInside.offered(true, SelectionShape(count = 1, folders = 0), false, false, null))
        assertFalse(NewInside.offered(true, SelectionShape(count = 2, folders = 2), false, false, null))
        assertFalse(NewInside.offered(true, oneFolder, true, false, null))
        assertFalse(NewInside.offered(true, oneFolder, false, true, null))
        assertFalse(NewInside.offered(true, oneFolder, false, false, "Read-only"))
    }

    @Test
    fun `the row carries the dock's three New flows, and each runs its own`() {
        val i = ImageVector.Builder("x", 1.dp, 1.dp, 1f, 1f).build()
        val icons = SelectionIcons(
            copy = i, cut = i, share = i, delete = i, zip = i, rename = i, open = i, info = i, star = i,
            wifi = i, home = i, fast = i, apk = i, cog = i, audio = i, rows = i, folder = i, lock = i,
            link = i, nodes = i, stage = i, eye = i, eyeOff = i,
        )
        val ran = mutableListOf<NewInside>()
        val on = SelectionCallbacks(
            copy = {}, move = {}, send = {}, delete = {}, compress = {}, rename = {}, openWith = {},
            details = {}, bookmark = {}, nearby = {}, shortcut = {}, newInside = { ran += it },
        )
        val rows = selectionActions(1, null, icons, on, shape = oneFolder, tree = true)
        val row = rows.single { it.id == NewInside.ROW_ID }
        assertEquals(listOf("New folder", "New file", "New archive"), row.children.map { it.label })
        row.children.forEach { it.run() }
        assertEquals(NewInside.entries, ran)
        assertFalse(selectionActions(1, null, icons, on, shape = oneFolder, tree = false).any { it.id == NewInside.ROW_ID })
    }
}
