package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the "..." row heads a folder's list: only where Up goes to a folder a list can show. */
class UpRowTest {

    private val roots = listOf(VPath("local", "/storage/emulated/0"), VPath("local", "/storage/1234-ABCD"))
    private val inside = VPath("local", "/storage/emulated/0/DCIM/Camera")

    private fun shows(
        cwd: VPath? = inside,
        on: Boolean = true,
        folder: Boolean = true,
        searching: Boolean = false,
        tree: Boolean = false,
        lockerTop: Boolean = false,
    ) = UpRow.shows(on, folder, cwd, searching, tree, lockerTop, roots)

    @Test
    fun `a folder inside a drive has it`() {
        assertTrue(shows())
    }

    @Test
    fun `a drive's own top has none, there is no folder above to open`() {
        assertFalse(shows(cwd = roots[0]))
        assertFalse(shows(cwd = roots[1]))
    }

    @Test
    fun `the top of an archive has it, it goes up to the folder the archive is in`() {
        assertTrue(shows(cwd = VPath("zip", "/storage/emulated/0/Download/a.zip!/")))
    }

    @Test
    fun `search, tree, the Locker's top, other panes and the setting off have none`() {
        assertFalse(shows(searching = true))
        assertFalse(shows(tree = true))
        assertFalse(shows(lockerTop = true))
        assertFalse(shows(folder = false))
        assertFalse(shows(on = false))
        assertFalse(shows(cwd = null))
    }
}
