package dev.niccc2007.filet.browser

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the ".." row heads a folder's list, and where Up goes ([UpTarget]). */
class UpRowTest {

    private val roots = listOf(VPath("local", "/storage/emulated/0"), VPath("local", "/storage/1234-ABCD"))
    private val inside = VPath("local", "/storage/emulated/0/DCIM/Camera")
    private val share = VPath("smb", "/a/Media")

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
    fun `a device drive's own top has it, Up opens the folders above the volumes`() {
        assertTrue(shows(cwd = roots[0]))
        assertTrue(shows(cwd = roots[1]))
        assertTrue(shows(cwd = VPath("local", "/storage")))
    }

    @Test
    fun `the device's top and a network drive's top have none`() {
        assertFalse(shows(cwd = VPath("local", "/")))
        assertFalse(UpRow.shows(true, true, share, false, false, false, roots + share))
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

    @Test
    fun `Up climbs the device to its top, one folder at a time`() {
        var at: VPath? = roots[0]
        val seen = ArrayList<String>()
        while (at != null) {
            seen += at.path
            at = UpTarget.of(at, roots)
        }
        assertEquals(listOf("/storage/emulated/0", "/storage/emulated", "/storage", "/"), seen)
    }

    @Test
    fun `Up stops at a network drive's top, never the remote's id`() {
        assertNull(UpTarget.of(share, roots + share))
        assertEquals(share, UpTarget.of(share.child("Films"), roots + share))
        // A path from the history under a share whose top is not where it is listed stops too.
        assertNull(UpTarget.of(VPath("smb", "/a"), roots + share))
    }

    @Test
    fun `Up from an archive's top lands in its folder`() {
        assertEquals(VPath("local", "/storage/emulated/0/Download"), UpTarget.of(VPath("zip", "/storage/emulated/0/Download/a.zip!/"), roots))
    }
}
