package dev.niccc2007.filet.bin

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** The bin's decisions: records, days left, headings, the limits, and which drive takes what. */
class BinRulesTest {

    private val day = BinRules.DAY
    private val now = 1_800_000_000_000L
    private val top = "local:///storage/emulated/0"

    private fun item(id: String, ago: Long, bytes: Long = 100) =
        BinItem(id, top, "$top/DCIM/$id.jpg", now - ago, bytes, isDir = false)

    @Test fun `a record reads back whole, names with any letter included`() {
        val i = BinItem("k1-ab", top, "$top/A\\B/odd\nname=x.jpg", now, 4_100, isDir = true, files = 12, archive = "local:///x/a.zip")
        assertEquals(i, BinItem.decode(BinItem.encode(i)))
        assertNull(BinItem.decode("id=x\n"))
        assertEquals("odd\nname=x.jpg", i.name)
    }

    @Test fun `days left count the clock, and the last day is today`() {
        assertEquals(29, BinRules.daysLeft(item("a", 1), 30, now))
        assertEquals(1, BinRules.daysLeft(item("b", 28 * day + 1), 30, now))
        assertEquals(0, BinRules.daysLeft(item("c", 29 * day + 1), 30, now))
        assertEquals(0, BinRules.daysLeft(item("d", 40 * day), 30, now))
        assertNull(BinRules.daysLeft(item("e", 400 * day), BinRules.KEEP_FOREVER, now))
        assertEquals("tomorrow", BinRules.leftWords(1))
        assertEquals("today", BinRules.leftWords(0))
        assertEquals("30 d", BinRules.leftWords(30))
        assertTrue(BinRules.soon(3))
        assertFalse(BinRules.soon(4))
    }

    @Test fun `only what is past its time expires, and never when kept for ever`() {
        val items = listOf(item("old", 31 * day), item("new", day))
        assertEquals(listOf("old"), BinRules.expired(items, 30, now).map { it.id })
        assertTrue(BinRules.expired(items, BinRules.KEEP_FOREVER, now).isEmpty())
    }

    @Test fun `headings follow the calendar`() {
        val z = ZoneOffset.UTC
        assertEquals(BinRules.Head.TODAY, BinRules.head(now - 1000, now, z))
        assertEquals(BinRules.Head.YESTERDAY, BinRules.head(now - day, now, z))
        assertEquals(BinRules.Head.LAST_WEEK, BinRules.head(now - 6 * day, now, z))
        assertEquals(BinRules.Head.EARLIER, BinRules.head(now - 20 * day, now, z))
    }

    @Test fun `the limits clear the oldest first until both hold`() {
        val items = listOf(item("a", 3 * day, 500), item("b", 2 * day, 300), item("c", day, 200))
        assertEquals(listOf("a"), BinRules.trim(items, cap = 600, free = null, guard = 0).map { it.id })
        assertEquals(listOf("a", "b"), BinRules.trim(items, cap = null, free = 100, guard = 850).map { it.id })
        assertTrue(BinRules.trim(items, cap = 2_000, free = 10_000, guard = 1_000).isEmpty())
        assertEquals(1_000L, BinRules.capBytes(10_000, 10))
        assertNull(BinRules.capBytes(10_000, 0))
        assertFalse(BinRules.fits(1_001, 1_000))
        assertTrue(BinRules.fits(5, null))
    }

    @Test fun `each place has the bin of its own drive, or none`() {
        assertEquals(VPath.of("local", "/storage/emulated/0"), Bins.topOf(VPath.of("local", "/storage/emulated/0/DCIM/a.jpg")))
        assertEquals(VPath.of("local", "/storage/1A2B-3C4D"), Bins.topOf(VPath.of("local", "/storage/1A2B-3C4D/Movies")))
        assertNull(Bins.topOf(VPath.of("local", "/storage/emulated/0")))
        assertNull(Bins.topOf(VPath.of("local", "/data/local/tmp/x")))
        assertNull(Bins.topOf(VPath.of("local", "/storage/emulated/0/.filet-bin/files/x")))
        assertEquals(VPath.of("smb", "/nas1"), Bins.topOf(VPath.of("smb", "/nas1/Music/a.mp3")))
        assertNull(Bins.topOf(VPath.of("smb", "/nas1")))
        assertNull(Bins.topOf(VPath.of("peer", "/phone/a.jpg")))
    }

    @Test fun `android data and obb have their bin in filet's own folder on the same mount`() {
        val own = "dev.niccc2007.filet"
        val data = "/storage/emulated/0/Android/data"
        assertEquals(VPath.of("local", "$data/$own"), Bins.topOf(VPath.of("local", "$data/bin.mt.plus/r.txt"), own))
        assertEquals(VPath.of("local", "$data/$own"), Bins.topOf(VPath.of("local", "$data/bin.mt.plus"), own))
        assertEquals(VPath.of("local", "$data/$own"), Bins.topOf(VPath.of("local", "$data/$own/files/a.txt"), own))
        assertEquals(VPath.of("local", "/storage/emulated/0/Android/obb/$own"), Bins.topOf(VPath.of("local", "/storage/emulated/0/Android/obb/com.game/main.obb"), own))
        // Never the drive's bin, which a move can't reach in place from there.
        assertNull(Bins.topOf(VPath.of("local", "$data/bin.mt.plus/r.txt")))
        assertNull(Bins.topOf(VPath.of("local", data), own))
        assertNull(Bins.topOf(VPath.of("local", "$data/$own"), own))
        assertEquals("Android/data", Bins.driveWords(VPath.of("local", "$data/$own")))
        assertEquals("Android/obb", Bins.driveWords(VPath.of("local", "/storage/emulated/0/Android/obb/$own")))
        val ownTop = "local://$data/$own"
        assertEquals("Android/data/bin.mt.plus", BinRules.folderWords(BinItem("d", ownTop, "local://$data/bin.mt.plus/r.txt", now, 1, isDir = false)))
        assertEquals("files", BinRules.folderWords(BinItem("e", ownTop, "$ownTop/files/a.txt", now, 1, isDir = false)))
    }

    @Test fun `a row says the folder it came from under its drive`() {
        assertEquals("DCIM", BinRules.folderWords(item("a", 1)))
        assertEquals("/", BinRules.folderWords(BinItem("b", top, "$top/a.txt", now, 1, isDir = false)))
        assertEquals("Download/Old.zip", BinRules.folderWords(BinItem("c", top, "zip://x/in.txt", now, 1, isDir = false, archive = "$top/Download/Old.zip")))
    }

    @Test fun `a held file keeps its extension, so it still opens and has a thumbnail`() {
        assertEquals("1-v.jpg", BinItem.heldId(1, 31, "IMG.JPG", isDir = false))
        assertEquals("1-v", BinItem.heldId(1, 31, "Photos.2024", isDir = true))
        assertEquals("1-v", BinItem.heldId(1, 31, ".nomedia", isDir = false))
    }

    @Test fun `a drive's cap is its share of the drive, and an item bigger than it can't go`() {
        val gb = 1_000_000_000L
        assertEquals(12L * gb, BinRules.capBytes(120L * gb, 10))
        assertEquals("no cap when it is off", null, BinRules.capBytes(120L * gb, 0))
        assertEquals("no cap when the drive's size is unknown", null, BinRules.capBytes(null, 10))
        assertEquals(true, BinRules.fits(12L * gb, 12L * gb))
        assertEquals(false, BinRules.fits(12L * gb + 1, 12L * gb))
        assertEquals("anything fits a drive with no cap", true, BinRules.fits(500L * gb, null))
    }

    @Test fun `the undo message counts what moved`() {
        assertEquals("1 moved to the bin", BinRules.movedWords(1))
        assertEquals("4 moved to the bin", BinRules.movedWords(4))
    }
}
