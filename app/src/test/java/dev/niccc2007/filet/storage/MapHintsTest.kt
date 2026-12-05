package dev.niccc2007.filet.storage

import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapHintsTest {

    private val root = "local:///storage/emulated/0"
    private val day = MapHints.DAY
    private val now = 1_800_000_000_000L
    private val mb = 1L shl 20

    private fun f(folder: String, name: String, bytes: Long, ageDays: Int = 1, kind: SizeKind = SizeKind.OTHER) =
        MapFile(if (folder.isEmpty()) root else "$root/$folder", name, bytes, now - ageDays * day, kind)

    @Test fun `an installer counts only when its app is in at that version or newer`() {
        val older = f("Download", "WhatsApp.apk", 110 * mb, kind = SizeKind.PACKAGES)
        val newer = f("Download", "Maps-beta.apk", 50 * mb, kind = SizeKind.PACKAGES)
        val absent = f("Download", "game.apk", 900 * mb, kind = SizeKind.PACKAGES)
        val broken = f("Download", "broken.apk", 1 * mb, kind = SizeKind.PACKAGES)
        val installed = mapOf("com.whatsapp" to 300L, "com.maps" to 10L)
        val h = MapHints.installers(
            listOf(older to ApkId("com.whatsapp", 300), newer to ApkId("com.maps", 11), absent to ApkId("com.game", 1), broken to null),
            installed, root,
        )!!
        assertEquals(listOf(older.path), h.paths)
        assertEquals(HintGroup.SAFE, h.group)
        assertEquals("1 APK file in Download; its app is installed at the same or a newer version.", h.why)
        // Show these is exactly those files, under the hint's name: never every APK.
        assertEquals(setOf(older.path), h.query!!.only)
        assertEquals("Installers you already have", h.query!!.label)
        assertNull(MapHints.installers(listOf(absent to ApkId("com.game", 1)), installed, root))
    }

    @Test fun `thumbnail caches are named by their folder, and say the like when there are more`() {
        val all = listOf(
            f("DCIM/.thumbnails", ".thumbdata4--1967290299", 140 * mb),
            f("DCIM/.thumbnails", "123.jpg", 10 * mb, kind = SizeKind.PICTURES),
            f("Pictures/.thumbs", "a.jpg", 1 * mb, kind = SizeKind.PICTURES),
            f("DCIM/Camera", "IMG_1.jpg", 4 * mb, kind = SizeKind.PICTURES),
        )
        val h = MapHints.thumbnails(all, root)!!
        assertEquals(3, h.count)
        assertEquals("DCIM/.thumbnails and the like. Android makes them again when needed.", h.why)
        assertFalse(h.paths.any { it.endsWith("IMG_1.jpg") })
        assertEquals("Thumbnail caches", h.query!!.label)
        assertNull(MapHints.thumbnails(all.takeLast(1), root))
    }

    @Test fun `old big videos are the filter the dialogue would make`() {
        val all = listOf(
            f("DCIM", "VID_old.mp4", 1_900 * mb, ageDays = 540, kind = SizeKind.VIDEOS),
            f("Movies", "film.mkv", 3_900 * mb, ageDays = 400, kind = SizeKind.VIDEOS),
            f("Movies", "new.mkv", 3_900 * mb, ageDays = 60, kind = SizeKind.VIDEOS),
            f("DCIM", "small.mp4", 50 * mb, ageDays = 900, kind = SizeKind.VIDEOS),
        )
        val h = MapHints.oldVideos(all, root, now)!!
        assertEquals(2, h.count)
        assertEquals("Over 100 MB, in Movies and DCIM. They may be the only copy.", h.why)
        assertEquals(HintGroup.CHECK, h.group)
        assertEquals(setOf(SizeKind.VIDEOS), h.query!!.kinds)
        assertNull(h.query!!.only)
        assertEquals(2, MemoryMapFiles().apply { all.groupBy { it.folder }.forEach { (k, v) -> add(k, v) } }.count(h.query!!).files)
    }

    @Test fun `old downloads move the map into Download, or name the files when there are two`() {
        val all = listOf(
            f("Download", "report.pdf", 2 * mb, ageDays = 300, kind = SizeKind.DOCUMENTS),
            f("Download/Telegram", "a.zip", 9 * mb, ageDays = 200, kind = SizeKind.ARCHIVES),
            f("Download", "fresh.pdf", 2 * mb, ageDays = 5),
            f("Documents", "kept.pdf", 2 * mb, ageDays = 900),
        )
        val h = MapHints.oldDownloads(all, root, now)!!
        assertEquals(2, h.count)
        assertEquals("$root/Download", h.query!!.under)
        assertEquals(now - 182 * day, h.query!!.changedBefore)
        assertTrue(h.why.startsWith("Everything in Download not changed since "))

        val two = all + f("Android/media/x/Downloads", "b.bin", 1 * mb, ageDays = 400)
        val h2 = MapHints.oldDownloads(two, root, now)!!
        assertEquals(3, h2.count)
        assertEquals(root, h2.query!!.under)
        assertEquals(3, h2.query!!.only!!.size)

        // Standing inside Download, the hint is about where you stand.
        assertEquals(listOf("$root/Download/Telegram"), MapHints.downloadFolders(all, "$root/Download/Telegram"))
    }

    @Test fun `empty folders are the topmost ones, and Android's closed folders never are`() {
        val counts = mapOf(
            root to 10, "$root/Old" to 0, "$root/Old/a" to 0, "$root/Old/a/b" to 0, "$root/Music" to 9, "$root/Music/empty" to 0,
            "$root/Android/data" to 0, "$root/Android/data/com.x" to 0, "$root/Android/obb" to 0, "$root/Android/media/y" to 0,
        )
        assertEquals(
            listOf("$root/Android/media/y", "$root/Music/empty", "$root/Old"),
            MapHints.emptyCandidates(counts, root),
        )
        assertTrue(MapHints.closed("$root/Android/data/com.x"))
        assertFalse(MapHints.closed("$root/Android/media/y"))
        val h = MapHints.emptyFolders(listOf("$root/Old"), root)!!
        assertFalse(h.frees)
        assertEquals("1 folder", h.countWords)
        assertNull(h.query)
    }

    @Test fun `totals count a file once, however many hints name it, and a file inside a named folder`() {
        val a = MapHint(HintKind.OLD_VIDEOS, HintGroup.CHECK, "", "", 1, mapOf("$root/Download/v.mp4" to 100L), null)
        val b = MapHint(HintKind.OLD_DOWNLOADS, HintGroup.CHECK, "", "", 2, mapOf("$root/Download/v.mp4" to 100L, "$root/Download/d.pdf" to 5L), null)
        val c = MapHint(HintKind.COPIES, HintGroup.SAFE, "", "", 3, mapOf("$root/Download" to 400L), null)
        val e = MapHint(HintKind.EMPTY_FOLDERS, HintGroup.TIDY, "", "", 1, mapOf("$root/Old" to 0L), null)
        assertEquals(105L, MapHints.groupTotal(listOf(a, b, c, e), HintGroup.CHECK))
        assertEquals(400L, MapHints.total(listOf(a, b, c, e)))
        assertEquals("3 hints · 400 B", MapHints.chip(listOf(a, b, c, e)))
    }

    @Test fun `places are said by size, and many become a count`() {
        val fs = listOf(f("DCIM", "a", 5), f("Movies", "b", 9), f("Music", "c", 1), f("", "d", 1), f("Pictures", "e", 2))
        assertEquals("Movies, DCIM and 3 more places", MapHints.where(fs, root))
        assertEquals("Movies", MapHints.where(fs.subList(1, 2), root))
        assertEquals("here", MapHints.where(listOf(f("", "d", 1)), root))
        assertEquals("DCIM/.thumbnails", MapHints.rel("$root/DCIM/.thumbnails", root))
    }

    private class Probe(val apks: Map<String, ApkId>, val empty: Set<String>, val bytes: Map<String, ByteArray>) : MapProbe {
        override suspend fun apk(path: String) = apks[path]
        override suspend fun isEmptyFolder(path: String) = path in empty
        override val read = MapRead { p, from ->
            val b = bytes.getValue(p)
            ByteArrayInputStream(b, from.toInt(), b.size - from.toInt())
        }
    }

    @Test fun `find runs every rule, leaves out the empty ones, and lists folders again before calling them empty`() = runBlocking {
        val keeper = MemoryMapFiles()
        val apk = f("Download", "WhatsApp.apk", 1_000, kind = SizeKind.PACKAGES)
        val a = f("DCIM", "IMG_1.jpg", 500, kind = SizeKind.PICTURES)
        val b = f("Pictures", "IMG_1 (1).jpg", 500, kind = SizeKind.PICTURES)
        listOf(apk, a, b).groupBy { it.folder }.forEach { (k, v) -> keeper.add(k, v) }
        val probe = Probe(
            mapOf(apk.path to ApkId("com.whatsapp", 5)),
            setOf("$root/Old"),
            mapOf(a.path to ByteArray(500) { 1 }, b.path to ByteArray(500) { 1 }, apk.path to ByteArray(1_000)),
        )
        val folders = mapOf(root to 3, "$root/Old" to 0, "$root/Android/data/x" to 0, "$root/Gone" to 0)
        val hints = MapHints.find(keeper, root, mapOf("com.whatsapp" to 9L), now, folders, probe)
        assertEquals(listOf(HintKind.INSTALLERS, HintKind.COPIES, HintKind.EMPTY_FOLDERS), hints.map { it.kind })
        assertEquals(listOf(b.path), hints[1].paths)
        // "Gone" is empty in the map but did not list as empty now; Android/data is never asked.
        assertEquals(listOf("$root/Old"), hints[2].paths)
    }
}
