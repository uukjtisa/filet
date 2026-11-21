package dev.niccc2007.filet.data

import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Test

/** Bookmarks are saved in plain settings, so nothing in the Locker is ever one. */
class BookmarksLockerTest {

    private val plain = Bookmark("Camera", VPath("local", "/storage/emulated/0/DCIM/Camera"), isDir = true)
    private val sealed = Bookmark("march.pdf", VPath(LockerPaths.SCHEME, "/Bank/march.pdf"), isDir = false)

    @Test fun a_locker_path_is_never_added() {
        assertEquals(listOf(plain), listOf(plain).adding(sealed))
        assertEquals(emptyList<Bookmark>(), emptyList<Bookmark>().adding(sealed))
    }

    @Test fun anything_else_is_added_once_at_the_end() {
        val other = Bookmark("Download", VPath("local", "/storage/emulated/0/Download"), isDir = true)
        assertEquals(listOf(plain, other), listOf(plain).adding(other))
        assertEquals(listOf(plain), listOf(plain).adding(plain.copy(label = "again")))
    }

    @Test fun one_kept_before_they_were_refused_is_dropped_on_load() {
        assertEquals(listOf(plain), listOf(sealed, plain).withoutLocker())
    }
}
