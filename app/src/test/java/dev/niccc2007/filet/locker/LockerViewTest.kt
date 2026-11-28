package dev.niccc2007.filet.locker

import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A Locker's own view (hub 476721a4a13a25d0): what its record keeps, and what it leaves to Filet's defaults. */
class LockerViewTest {

    @Test
    fun `a view reads back as it was kept, sorts and all`() {
        val v = LockerView(
            step = 5,
            sort = SortSpec(SortKey.MODIFIED, descending = true, foldersFirst = false, folderKey = SortKey.NAME, folderDescending = false),
            diskSort = SortSpec(SortKey.SIZE),
            diskMap = true,
            showHidden = false,
            tree = true,
            diskShow = "BAR",
            diskLayout = "GRID",
        )
        assertEquals(v, LockerView.decode(v.encode()))
        assertEquals(SortKey.SIZE, v.sortFor(diskMap = true)!!.key)
        assertEquals(SortKey.MODIFIED, v.sortFor(diskMap = false)!!.key)
    }

    @Test
    fun `a new Locker starts from Filet's defaults, and a record keeps nothing for them`() {
        assertEquals(LockerView.DEFAULT, LockerView.of(LockerMeta.DEFAULT))
        assertNull(LockerMeta.DEFAULT.withView(LockerView.DEFAULT).view)
        val m = LockerMeta.DEFAULT.withView(LockerView(showHidden = true))
        assertEquals(LockerView(showHidden = true), LockerView.of(LockerMeta.decode(m.encode())))
    }

    @Test
    fun `what does not read is left at the default, never thrown`() {
        assertEquals(LockerView.DEFAULT, LockerView.decode("not json"))
        assertEquals(LockerView.DEFAULT, LockerView.decode("""{"step":9,"sort":{"key":"COLOUR"}}"""))
        assertEquals(LockerView(step = 3), LockerView.decode("""{"step":3,"diskSort":{"key":""}}"""))
    }
}
