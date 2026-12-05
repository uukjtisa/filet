package dev.niccc2007.filet.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Disk map's file table: the questions a total cannot answer. Every rule here is the reference
 * the database keeper must agree with, so the rules are tested on the memory keeper.
 */
class MapFilesTest {

    private val root = "/storage/emulated/0"
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun keeper() = MemoryMapFiles().apply {
        add("$root/DCIM/Camera", listOf(
            MapFile("$root/DCIM/Camera", "VID_1.mp4", 2_000_000_000, now - 400 * day, SizeKind.VIDEOS),
            MapFile("$root/DCIM/Camera", "IMG_1.jpg", 4_000_000, now - 10 * day, SizeKind.PICTURES),
            MapFile("$root/DCIM/Camera", "IMG_2.jpg", 4_000_000, now - 2 * day, SizeKind.PICTURES),
        ))
        add("$root/Download", listOf(
            MapFile("$root/Download", "app.apk", 80_000_000, now - 200 * day, SizeKind.PACKAGES),
            MapFile("$root/Download", "IMG_1.jpg", 4_000_000, now - 3 * day, SizeKind.PICTURES),
        ))
        add(root, listOf(MapFile(root, "notes.txt", 4_000, 0L, SizeKind.DOCUMENTS)))
    }

    @Test fun `a query covers the folder and everything below it, and nothing beside it`() {
        assertTrue(FileQuery.inside("$root/DCIM/Camera", "$root/DCIM"))
        assertTrue(FileQuery.inside("$root/DCIM", "$root/DCIM"))
        assertFalse(FileQuery.inside("$root/DCIMX", "$root/DCIM"))
        assertEquals(3, keeper().count(FileQuery("$root/DCIM")).files)
        assertEquals(6, keeper().count(FileQuery(root)).files)
    }

    @Test fun `age, size, kind and extension each narrow, and an unknown date never counts as old`() {
        val k = keeper()
        assertEquals(listOf("VID_1.mp4", "app.apk"), k.files(FileQuery(root, changedBefore = now - 180 * day), 10).map { it.name })
        assertEquals(listOf("VID_1.mp4", "app.apk"), k.files(FileQuery(root, atLeast = 10_000_000), 10).map { it.name })
        assertEquals(3, k.count(FileQuery(root, kinds = setOf(SizeKind.PICTURES))).files)
        assertEquals(1, k.count(FileQuery(root, ext = "apk")).files)
        assertTrue(FileQuery(root).everything)
        assertFalse(FileQuery(root, atLeast = 1).everything)
    }

    @Test fun `a named set narrows to exactly its files, inside the folder, with the other parts`() {
        val k = keeper()
        val named = setOf("$root/Download/app.apk", "$root/DCIM/Camera/IMG_2.jpg", "$root/Music/gone.mp3")
        val q = FileQuery(root, only = named, label = "Installers you already have")
        assertEquals(listOf("app.apk", "IMG_2.jpg"), k.files(q, 10).map { it.name })
        assertEquals(FileCount(2, 84_000_000), k.count(q))
        assertFalse(q.everything)
        // Outside the folder asked about, a named file still does not count.
        assertEquals(1, k.count(q.copy(under = "$root/Download")).files)
        // The other parts narrow it further; the label narrows nothing.
        assertEquals(1, k.count(q.copy(kinds = setOf(SizeKind.PICTURES))).files)
        assertEquals(k.count(q), k.count(q.copy(label = null)))
        assertEquals(0, k.count(FileQuery(root, only = emptySet())).files)
        // The same name in another folder is another file.
        assertEquals(1, k.count(FileQuery(root, only = setOf("$root/Download/IMG_1.jpg"))).files)
    }

    @Test fun `files come largest first, and equal sizes keep one order`() {
        val names = keeper().files(FileQuery(root), 10).map { it.path }
        assertEquals("$root/DCIM/Camera/VID_1.mp4", names[0])
        assertEquals(names, keeper().files(FileQuery(root), 10).map { it.path })
        assertEquals(listOf("$root/DCIM/Camera/IMG_1.jpg", "$root/DCIM/Camera/IMG_2.jpg", "$root/Download/IMG_1.jpg"), names.subList(2, 5))
    }

    @Test fun `extensions are tallied largest first with their kind`() {
        val ext = keeper().extensions(FileQuery(root))
        assertEquals(listOf("mp4", "apk", "jpg", "txt"), ext.map { it.ext })
        assertEquals(ExtTally("jpg", SizeKind.PICTURES, 3, 12_000_000), ext[2])
    }

    @Test fun `an extension is lowercase, and dot-files and sentences have none`() {
        assertEquals("jpg", MapFile.extOf("IMG.JPG"))
        assertEquals("", MapFile.extOf(".nomedia"))
        assertEquals("", MapFile.extOf("Report v2.final draft"))
        assertEquals("", MapFile.extOf("trailing."))
        assertEquals("gz", MapFile.extOf("logs.tar.gz"))
    }

    @Test fun `bytes are summed into the folder's children, with its own files under the empty key`() {
        val by = keeper().bytesIn(FileQuery(root, kinds = setOf(SizeKind.PICTURES)), listOf("$root/DCIM", "$root/Download"))
        assertEquals(FileCount(2, 8_000_000), by["$root/DCIM"])
        assertEquals(FileCount(1, 4_000_000), by["$root/Download"])
        assertNull(by[""])
        assertEquals(FileCount(1, 4_000), keeper().bytesIn(FileQuery(root, ext = "txt"), emptyList())[""])
    }

    @Test fun `the child a folder is in is its first step below`() {
        assertEquals("$root/DCIM", FileQuery.childOf("$root/DCIM/Camera", root))
        assertEquals("", FileQuery.childOf(root, root))
        assertNull(FileQuery.childOf("/storage/1234-5678/x", root))
    }

    @Test fun `files of one size are suspects, largest waste first`() {
        val groups = keeper().sameSize(FileQuery(root), 1)
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].size)
        assertTrue(keeper().sameSize(FileQuery(root), 10_000_000).isEmpty())
    }

    @Test fun `a removed file or folder is gone from every answer, and a new walk starts empty`() {
        val k = keeper()
        k.remove("$root/Download/app.apk", isDir = false)
        assertEquals(0, k.count(FileQuery(root, ext = "apk")).files)
        k.remove("$root/DCIM", isDir = true)
        assertEquals(2, k.count(FileQuery(root)).files)
        k.begin()
        assertEquals(FileCount.NONE, k.count(FileQuery(root)))
    }

    @Test fun `changes sort by the size of the change, and name what is new`() {
        val c = MapChanges.of(
            now = mapOf("$root/DCIM" to 5_000L, "$root/Download" to 100L, "$root/New" to 300L, "$root/Same" to 9L),
            was = mapOf("$root/DCIM" to 2_000L, "$root/Download" to 900L, "$root/Same" to 9L),
        )
        assertEquals(listOf("$root/DCIM", "$root/Download", "$root/New", "$root/Same"), c.map { it.path })
        val size: (Long) -> String = { "$it B" }
        assertEquals("+3000 B", MapChanges.label(c[0], size))
        assertEquals("−800 B", MapChanges.label(c[1], size))
        assertEquals("new", MapChanges.label(c[2], size))
        assertEquals("same", MapChanges.label(c[3], size))
    }

    @Test fun `history keeps the last five walks of a drive, newest first`() {
        var id = 0L
        val h = MemoryMapHistory { ++id }
        for (i in 1..7) h.save(root, i * 1000L, mapOf(root to i.toLong()))
        h.save("/storage/1234-5678", 50L, emptyMap())
        val kept = h.kept(root)
        assertEquals(listOf(7000L, 6000L, 5000L, 4000L, 3000L), kept.map { it.at })
        assertEquals(mapOf(root to 7L), h.totals(kept[0].id, listOf(root)))
        h.forget(root)
        assertTrue(h.kept(root).isEmpty())
        assertEquals(1, h.kept("/storage/1234-5678").size)
    }
}
