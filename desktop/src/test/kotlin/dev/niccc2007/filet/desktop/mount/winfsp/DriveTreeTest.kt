package dev.niccc2007.filet.desktop.mount.winfsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DriveTreeTest {
    @Test
    fun `a path's file index is its own, the same in any case, and never 0`() {
        assertEquals(DriveTree.index("Music/a.txt"), DriveTree.index("music/A.TXT"))
        assertNotEquals(DriveTree.index("Music/b.txt"), DriveTree.index("Music/c.txt"))
        assertNotEquals(DriveTree.index(""), DriveTree.index("Music"))
        for (p in listOf("", "a", "Music/b.txt", "DCIM/Camera/IMG_0001.jpg")) assertNotEquals(0L, DriveTree.index(p))
    }
}
