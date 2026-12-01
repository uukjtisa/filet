package dev.niccc2007.filet.browser

import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.locker.LockerView
import dev.niccc2007.filet.storage.DiskLayout
import dev.niccc2007.filet.storage.DiskShow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A Locker's view as panes read it (hub 476721a4): its own, at Filet's defaults where unset. */
class ViewSettingsTest {

    @Test
    fun `a Locker never set up starts at Filet's defaults, not the main list's settings`() {
        val c = ViewSettings.of(LockerView.DEFAULT)
        assertEquals(Prefs.DEFAULT_VIEW_STEP, c.step)
        assertEquals(Prefs.DEFAULT_SORT, c.sort)
        assertEquals(Prefs.DEFAULT_SORT, c.diskSort)
        assertFalse(c.showHidden)
        assertFalse(c.tree)
        assertFalse(c.diskMap)
        assertEquals(DiskShow.of(null), c.diskShow)
        assertEquals(DiskLayout.of(null), c.diskLayout)
    }

    @Test
    fun `the defaults are Comfortable, files newest first, and folders apart by name A to Z`() {
        assertEquals(ViewStep.COMFORTABLE, ViewStep.of(Prefs.DEFAULT_VIEW_STEP))
        val s = Prefs.DEFAULT_SORT
        assertEquals(SortKey.MODIFIED, s.key)
        assertEquals("Newest first", SortOrder.label(s.key, s.descending))
        assertEquals(true, s.foldersFirst)
        assertEquals(SortKey.NAME, s.folderKey)
        assertEquals("A to Z", SortOrder.label(SortKey.NAME, s.folderDescending ?: s.descending))
        // The media queue's own order is untouched: a folder still plays by name.
        assertEquals(SortKey.NAME, SortSpec().key)
    }

    @Test
    fun `Disk map's order starts from the Locker's own list order`() {
        val byDate = SortSpec(SortKey.MODIFIED, descending = true)
        val c = ViewSettings.of(LockerView(sort = byDate))
        assertEquals(byDate, c.diskSort)
        assertEquals(byDate, c.sortFor(diskMap = true))
        val bySize = SortSpec(SortKey.SIZE)
        assertEquals(bySize, ViewSettings.of(LockerView(sort = byDate, diskSort = bySize)).sortFor(diskMap = true))
    }

    @Test
    fun `a changed view is kept whole and reads back the same`() {
        val c = ViewSettings.of(LockerView.DEFAULT).copy(
            step = 5, tree = true, diskMap = true, diskShow = DiskShow.BAR, diskLayout = DiskLayout.GRID,
            sort = SortSpec(SortKey.SIZE),
        )
        val kept = ViewSettings.stored(c)
        assertEquals(c, ViewSettings.of(LockerView.decode(kept.encode())))
    }

    @Test
    fun `an unknown Disk map look reads as the default`() {
        val c = ViewSettings.of(LockerView(diskShow = "SPARKLES", diskLayout = ""))
        assertEquals(DiskShow.of(null), c.diskShow)
        assertEquals(DiskLayout.of(null), c.diskLayout)
    }
}
