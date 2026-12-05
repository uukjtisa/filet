package dev.niccc2007.filet.locker

import dev.niccc2007.filet.locker.LockerPlace.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockerPlaceTest {
    @Test
    fun `a backup's menu has none of the Locker's own rows`() {
        val look = LockerPlace.menu(look = true)
        assertEquals(listOf(Row.IMPORT_ALL, Row.CLOSE), look)
        for (own in listOf(Row.KEEP_UNLOCKED, Row.HISTORY, Row.BIN, Row.SETTINGS)) assertFalse(own.name, own in look)
    }

    @Test
    fun `the Locker's menu keeps its own rows and none of a backup's`() {
        val locker = LockerPlace.menu(look = false)
        assertEquals(listOf(Row.KEEP_UNLOCKED, Row.HISTORY, Row.BIN, Row.SETTINGS), locker)
        assertFalse(Row.IMPORT_ALL in locker)
        assertFalse(Row.CLOSE in locker)
    }

    @Test
    fun `Edit Home is offered only on the Locker's own Home`() {
        assertEquals(listOf(Row.KEEP_UNLOCKED, Row.HISTORY, Row.BIN, Row.EDIT_HOME, Row.SETTINGS), LockerPlace.menu(look = false, home = true))
        assertFalse(Row.EDIT_HOME in LockerPlace.menu(look = false, home = false))
        assertFalse("a backup's Home is read only", Row.EDIT_HOME in LockerPlace.menu(look = true, home = true))
    }

    @Test
    fun `a header says whose it is and a backup has no lock to describe`() {
        assertEquals("Holiday · a backup", LockerPlace.label("Holiday", "Locker"))
        assertEquals("Private", LockerPlace.label(null, "Private"))
        assertEquals("read only", LockerPlace.stateLine(look = true, lockWords = "locks when you leave"))
        assertEquals("locks when you leave", LockerPlace.stateLine(look = false, lockWords = "locks when you leave"))
    }

    @Test
    fun `disk map is over the Locker's list, All Content included, and never over its pages or gate`() {
        assertTrue("outside a Locker", LockerPlace.diskShown(inLocker = false, open = false, pageCovers = false))
        assertTrue("All Content, the list at its top", LockerPlace.diskShown(inLocker = true, open = true, pageCovers = false))
        assertFalse("its Home or a category, drawn over the list", LockerPlace.diskShown(inLocker = true, open = true, pageCovers = true))
        assertFalse("its gate, while locked", LockerPlace.diskShown(inLocker = true, open = false, pageCovers = false))
    }
}
