package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockerBackupTapTest {
    private fun node(name: String, dir: Boolean = false) =
        VNode(VPath.of("local", "/storage/emulated/0/Download/$name"), isDir = dir, size = 1, mtime = 0)

    @Test
    fun `a backup file is answered by Look inside, whatever the case of its extension`() {
        assertTrue(LockerBackupTap.claims(node("Locker 2026-11-28.filetlocker")))
        assertTrue(LockerBackupTap.claims(node("OLD.FILETLOCKER")))
    }

    @Test
    fun `a zip, a folder named like a backup, and a near miss are not`() {
        assertFalse(LockerBackupTap.claims(node("Locker.zip")))
        assertFalse(LockerBackupTap.claims(node("Trip.filetlocker", dir = true)))
        assertFalse(LockerBackupTap.claims(node("Trip.filetlocker.txt")))
        assertFalse(LockerBackupTap.claims(node("filetlocker")))
    }
}
