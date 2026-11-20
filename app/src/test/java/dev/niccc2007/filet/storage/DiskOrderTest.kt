package dev.niccc2007.filet.storage

import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Disk map's order and shares. Bug identified here: Disk map forced largest first whatever the
 * list's sort said, and rows jumped while the walk ran. It keeps the list's own sort now; Size
 * means a folder's measured total, and that order holds until the walk ends.
 */
class DiskOrderTest {

    private fun n(name: String, dir: Boolean = false, size: Long = -1, at: Long = 0) =
        VNode(path = VPath.parse("file:///storage/emulated/0/$name"), isDir = dir, size = size, mtime = at)

    private val bySize = SortSpec(key = SortKey.SIZE, descending = true, foldersFirst = false)

    @Test fun `by name it is the list's own order, folders first`() {
        val rows = listOf(n("zeta.iso", size = 9), n("Movies", true), n("alpha.txt", size = 1), n("Books", true))
        val out = DiskOrder.sorted(rows, SortSpec(key = SortKey.NAME), sizeOf = { 5L })
        assertEquals(listOf("Books", "Movies", "alpha.txt", "zeta.iso"), out.map { it.name })
    }

    @Test fun `by size a folder sorts by its measured total, mixed with files, unread last`() {
        val sizes = mapOf("Movies" to 21_000L, "Books" to 300L)
        val rows = listOf(n("Books", true), n("zeta", true), n("iso.img", size = 6_000), n("alpha", true), n("Movies", true))
        val out = DiskOrder.sorted(rows, bySize, sizeOf = { if (it.isDir) sizes[it.name] else it.size })
        assertEquals(listOf("Movies", "iso.img", "Books", "alpha", "zeta"), out.map { it.name })
    }

    @Test fun `smallest first still puts the unread at the end`() {
        val rows = listOf(n("Big", true), n("Unread", true), n("small.txt", size = 5))
        val out = DiskOrder.sorted(rows, bySize.copy(descending = false), sizeOf = { if (it.isDir) mapOf("Big" to 900L)[it.name] else it.size })
        assertEquals(listOf("small.txt", "Big", "Unread"), out.map { it.name })
    }

    @Test fun `folders sorted by size on their own key, files by name`() {
        val spec = SortSpec(key = SortKey.NAME, foldersFirst = true, folderKey = SortKey.SIZE, folderDescending = true)
        val rows = listOf(n("b.txt", size = 1), n("Small", true), n("a.txt", size = 9), n("Large", true))
        val out = DiskOrder.sorted(rows, spec, sizeOf = { mapOf("Small" to 1L, "Large" to 50L)[it.name] ?: it.size })
        assertEquals(listOf("Large", "Small", "a.txt", "b.txt"), out.map { it.name })
        assertTrue(DiskOrder.bySize(spec))
        assertFalse(DiskOrder.bySize(SortSpec(key = SortKey.MODIFIED)))
    }

    @Test fun `the rows handed back are the listing's own, not the stand-ins`() {
        val folder = n("Movies", true)
        assertEquals(-1L, DiskOrder.sorted(listOf(folder), bySize, sizeOf = { 70L }).single().size)
    }

    @Test fun `equal sizes keep one order however they arrive`() {
        val rows = listOf(n("30.jpg"), n("4.jpg"), n("100.jpg"))
        val one = DiskOrder.sorted(rows, bySize, sizeOf = { 7L }).map { it.name }
        val two = DiskOrder.sorted(rows.reversed(), bySize, sizeOf = { 7L }).map { it.name }
        assertEquals(one, two)
        assertEquals(listOf("4.jpg", "30.jpg", "100.jpg"), one)
    }

    @Test fun `while the walk runs the order holds, and new rows follow`() {
        val a = n("A", true); val b = n("B", true); val c = n("C", true)
        // B grew past A during the walk; the order taken when the folder opened holds.
        val held = DiskOrder.held(listOf(b, a, c), listOf(a.path, b.path))
        assertEquals(listOf("A", "B", "C"), held.map { it.name })
        // A row gone since is simply not there.
        assertEquals(listOf("B"), DiskOrder.held(listOf(b), listOf(a.path, b.path)).map { it.name })
        // Nothing held yet: the sort as it is.
        assertEquals(listOf("B", "A"), DiskOrder.held(listOf(b, a), emptyList()).map { it.name })
    }

    @Test fun `a share is never printed as empty when something is there`() {
        assertEquals("61%", DiskOrder.percent(61, 100))
        assertEquals("<1%", DiskOrder.percent(40, 128_000))
        assertEquals("0%", DiskOrder.percent(0, 100))
        assertEquals("", DiskOrder.percent(null, 100))
        assertEquals(0.5f, DiskOrder.share(50, 100), 0f)
        assertEquals(0f, DiskOrder.share(5, 0), 0f)
    }

    @Test
    fun `a header tap orders the folders too when they have an order of their own`() {
        val split = SortSpec(key = SortKey.MODIFIED, descending = true, foldersFirst = true, folderKey = SortKey.NAME, folderDescending = true)
        val bySize = DiskSort.tapped(split, SortKey.SIZE)
        assertEquals(SortKey.SIZE, bySize.key)
        assertEquals(SortKey.SIZE, bySize.folderKey)
        assertEquals(true, bySize.folderDescending)
        val turned = DiskSort.tapped(bySize, SortKey.SIZE)
        assertFalse(turned.descending)
        assertEquals(false, turned.folderDescending)
        // One order for everything stays one order.
        val uniform = DiskSort.tapped(SortSpec(key = SortKey.NAME, foldersFirst = true), SortKey.SIZE)
        assertEquals(null, uniform.folderKey)
    }
    @Test fun `a row the list counts as a folder sorts with the folders, by name and by size`() {
        val rows = listOf(n("zeta.txt", size = 9), n("Music.ft_lnk", size = 120), n("Books", true))
        val linkIsDir: (VNode) -> Boolean = { it.isDir || it.name.endsWith(".ft_lnk") }
        val byName = DiskOrder.sorted(rows, SortSpec(key = SortKey.NAME), sizeOf = { 5L }, dirLike = linkIsDir)
        assertEquals(listOf("Books", "Music.ft_lnk", "zeta.txt"), byName.map { it.name })
        val spec = SortSpec(key = SortKey.NAME, foldersFirst = true, folderKey = SortKey.SIZE, folderDescending = true)
        val bySize = DiskOrder.sorted(rows, spec, sizeOf = { if (it.name == "Books") 1L else it.size }, dirLike = linkIsDir)
        assertEquals(listOf("Music.ft_lnk", "Books", "zeta.txt"), bySize.map { it.name })
    }
}
