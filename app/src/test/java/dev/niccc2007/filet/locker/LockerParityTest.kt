package dev.niccc2007.filet.locker

import dev.niccc2007.filet.browser.IN_LOCKER
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a Locker selection can do that the phone's own storage can, and what stays inside it. */
class LockerParityTest {

    private fun p(s: String) = LockerPaths.of(LockerPaths.MAIN, s)

    /** An archive opened out of the Locker, as its path reads on the phone. */
    private val opened = ArchiveProvider.mount("/data/user/0/app/cache/locker-open/ranged/k/photos.zip")

    @Test fun `what writes inside the locker, or leaves it only after its ask, is offered there`() {
        for (id in listOf("extract", "compress", "metadata", "share", "openwith", "install", "extractother")) {
            assertTrue(id, id in IN_LOCKER)
        }
    }

    @Test fun `what keeps a path in plain settings is not`() {
        // Bookmark, Shortcut, playlists, the gallery and folder icons keep paths in plain
        // settings, which no ask can take back: refused for good.
        for (id in listOf("bookmark", "shortcut", "music", "gallery", "foldericon", "tostage", "linkfile")) {
            assertFalse(id, id in IN_LOCKER)
        }
    }

    @Test fun `an archive opened out of the locker counts as the locker, so extracting out of it asks`() {
        assertFalse(LockerLeave.leaves(opened, p("/Trips")))
        assertFalse(LockerLeave.leaves(ArchiveProvider.mount("/storage/emulated/0/a.zip"), VPath("local", "/storage/emulated/0/Download")))
        assertTrue(LockerLeave.leaves(opened, VPath("local", "/storage/emulated/0/Download")))
    }

    @Test fun `a file leaves the locker only when its copy lands outside it`() {
        assertTrue(LockerLeave.leaves(p("/a.jpg"), VPath("local", "/storage/emulated/0/a.jpg")))
        assertFalse(LockerLeave.leaves(p("/a.jpg"), p("/Trips/a.jpg")))
        assertFalse(LockerLeave.leaves(VPath("local", "/storage/emulated/0/a.jpg"), p("/a.jpg")))
    }
}
