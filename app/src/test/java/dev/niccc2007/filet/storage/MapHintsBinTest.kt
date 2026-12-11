package dev.niccc2007.filet.storage

import dev.niccc2007.filet.bin.BinItem
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Disk map's bin hint, and every other hint leaving the bin out. See [MapHints.bin]. */
class MapHintsBinTest {

    private val root = "local:///storage/emulated/0"
    private val day = MapHints.DAY
    private val now = 1_800_000_000_000L
    private val mb = 1L shl 20

    private fun f(folder: String, name: String, bytes: Long, ageDays: Int = 1, kind: SizeKind = SizeKind.OTHER) =
        MapFile(if (folder.isEmpty()) root else "$root/$folder", name, bytes, now - ageDays * day, kind)

    private fun item(id: String, ageDays: Int, bytes: Long) =
        BinItem(id, root, "$root/DCIM/$id.mp4", now - ageDays * day, bytes, isDir = false)

    /** Two things deleted, one 20 days ago and one yesterday, and their records. */
    private val binned = listOf(
        f(".filet-bin/files", "old1", 700 * mb, ageDays = 600, kind = SizeKind.VIDEOS),
        f(".filet-bin/files", "new1", 300 * mb, ageDays = 2, kind = SizeKind.VIDEOS),
        f(".filet-bin/info", "old1", 200),
        f(".filet-bin/info", "new1", 230),
    )
    private val records = mapOf(root to listOf(item("old1", 20, 700 * mb), item("new1", 1, 300 * mb)))

    @Test fun `the bin is one safe hint, with what it holds, its size, and how much is old`() {
        val h = MapHints.bin(binned, records, keepDays = 30, now = now)!!
        assertEquals(HintKind.BIN, h.kind)
        assertEquals(HintGroup.SAFE, h.group)
        assertTrue(h.frees)
        assertEquals(2, h.count)
        assertEquals(1000 * mb + 430, h.bytes)
        // Old is past half of 30 days, by when it was deleted, not by the file's own time.
        assertEquals("Deleted with Filet and kept so it can be restored. 700 MB of it was deleted over 15 days ago.", h.why)
        assertNull(h.query)
        assertFalse(h.basket)
        assertEquals(listOf(root), h.binTops)
    }

    @Test fun `kept for ever, nothing is old`() {
        val h = MapHints.bin(binned, records, keepDays = 0, now = now)!!
        assertEquals("Deleted with Filet and kept so it can be restored.", h.why)
    }

    @Test fun `an empty bin, or one holding only its records, is no hint`() {
        assertNull(MapHints.bin(emptyList(), emptyMap(), 30, now))
        assertNull(MapHints.bin(binned.filter { "/info" in it.folder }, records, 30, now))
    }

    @Test fun `every other hint leaves the bin out, and the bin's hint comes first`() = runBlocking {
        val keeper = MemoryMapFiles()
        val video = f("Movies", "film.mkv", 400 * mb, ageDays = 400, kind = SizeKind.VIDEOS)
        (binned + video).groupBy { it.folder }.forEach { (k, v) -> keeper.add(k, v) }
        val probe = object : MapProbe {
            override suspend fun apk(path: String): ApkId? = null
            override suspend fun isEmptyFolder(path: String) = true
            override val read = MapRead { _, _ -> ByteArrayInputStream(ByteArray(0)) }
            override suspend fun binned(top: String) = records[top].orEmpty()
            override val binKeepDays = 30
        }
        // The bin's folders counted as empty by the map must not become an empty-folder hint.
        val folders = mapOf(root to 2, "$root/.filet-bin/files" to 0, "$root/.filet-bin" to 0)
        val hints = MapHints.find(keeper, root, emptyMap(), now, folders, probe)
        assertEquals(listOf(HintKind.BIN, HintKind.OLD_VIDEOS), hints.map { it.kind })
        assertEquals(listOf(video.path), hints[1].paths)
        assertEquals(listOf(HintKind.BIN), MapHints.findBin(keeper, root, now, probe).map { it.kind })
    }
}
