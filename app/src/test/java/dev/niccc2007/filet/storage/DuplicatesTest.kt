package dev.niccc2007.filet.storage

import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicatesTest {

    private val root = "local:///storage/emulated/0"
    private val day = 86_400_000L
    private val t0 = 1_700_000_000_000L

    private fun f(folder: String, name: String, bytes: Long, mtime: Long = t0, kind: SizeKind = SizeKind.OTHER) =
        MapFile("$root/$folder", name, bytes, mtime, kind)

    private fun c(folder: String, name: String, bytes: Long = 10, mtime: Long = t0) =
        DupCopy("$root/$folder/$name", "$root/$folder", name, bytes, mtime)

    @Test fun `a copy's mark comes off, however it was added, and a year in brackets stays`() {
        assertEquals("IMG_2041.jpg", DupNames.original("IMG_2041 (1).jpg"))
        assertEquals("IMG_2041.jpg", DupNames.original("IMG_2041(12).jpg"))
        assertEquals("IMG_2041.jpg", DupNames.original("IMG_2041 - Copy.jpg"))
        assertEquals("IMG_2041.jpg", DupNames.original("IMG_2041 - Copy (2).jpg"))
        assertEquals("IMG_2041.jpg", DupNames.original("IMG_2041 - Copy (1).jpg"))
        assertEquals("report.pdf", DupNames.original("report copy 2.pdf"))
        assertEquals("notes", DupNames.original("notes (copy)"))
        assertEquals("Live (2009).mp3", DupNames.original("Live (2009).mp3"))
        assertEquals("Arctic Monkeys - 505.mp3", DupNames.original("Arctic Monkeys - 505.mp3"))
        assertEquals("(1).jpg", DupNames.original("(1).jpg"))
        assertTrue(DupNames.isCopy("IMG_2041 (1).jpg"))
        assertFalse(DupNames.isCopy("IMG_2041.jpg"))
        assertEquals(DupNames.key("img_2041.JPG"), DupNames.key("IMG_2041 - Copy.jpg"))
    }

    @Test fun `conventional names never make a group`() {
        for (n in listOf("cover.jpg", "Folder.jpg", "01.mp3", "Track 01.mp3", "track_7.flac", ".nomedia", "index.html", "ab.txt")) {
            assertTrue(n, DupNames.generic(n))
        }
        for (n in listOf("thesis.docx", "Arctic Monkeys - 505.mp3", "IMG_2041.jpg", "concert-2024.mkv")) {
            assertFalse(n, DupNames.generic(n))
        }
    }

    @Test fun `the copy outside Download stays, then the original name, then the oldest`() {
        val concert = listOf(c("Download", "concert-2024.mkv", mtime = t0 - 20 * day), c("Movies/concerts", "concert-2024.mkv"))
        assertEquals(DupPick(1, "not in Download"), DupKeep.sameContent(concert))

        val img = listOf(
            c("DCIM/Camera", "IMG_2041.jpg"), c("Download", "IMG_2041 - Copy.jpg"), c("Pictures", "IMG_2041 (1).jpg", mtime = t0 - day),
        )
        assertEquals(DupPick(0, "the original name"), DupKeep.sameContent(img))

        val music = listOf(c("Music/backup", "a.mp3", mtime = t0), c("Music/old", "a.mp3", mtime = t0 - 400 * day))
        assertEquals(DupPick(1, "oldest"), DupKeep.sameContent(music))

        // A date nobody knows never wins "oldest".
        assertEquals(1, DupKeep.oldest(listOf(c("a", "x", mtime = 0), c("b", "x", mtime = t0))))
        // All in Download: the rule narrows nothing and the next decides.
        assertEquals(DupPick(0, "the original name"), DupKeep.sameContent(listOf(c("Download", "a.zip"), c("Download/old", "a (1).zip"))))
    }

    @Test fun `of two sizes, media keeps the bigger and anything else the newest`() {
        val songs = listOf(c("Download", "505.mp3", bytes = 4_100_000), c("Music/Arctic Monkeys", "505.mp3", bytes = 9_400_000))
        assertEquals(DupPick(1, "better quality"), DupKeep.sameName(songs, SizeKind.AUDIO))
        val docs = listOf(c("Documents", "thesis.docx", bytes = 2_100_000, mtime = t0), c("Download", "thesis.docx", bytes = 1_900_000, mtime = t0 - 9 * day))
        assertEquals(DupPick(0, "newest"), DupKeep.sameName(docs, SizeKind.DOCUMENTS))
    }

    @Test fun `each stage splits what the last left, and a file with no answer drops out`() {
        val a = f("x", "a", 5); val b = f("y", "b", 5); val cc = f("z", "c", 5); val d = f("w", "d", 5)
        val keys = mapOf(a.path to "1", b.path to "1", cc.path to "2")
        assertEquals(listOf(listOf(a, b)), Duplicates.group(listOf(listOf(a, b, cc, d))) { keys[it.path] })
    }

    @Test fun `same content keeps one and frees the rest, its reason counting copy names`() {
        val files = listOf(
            f("DCIM/Camera", "IMG_2041.jpg", 8_000), f("Pictures", "IMG_2041 (1).jpg", 8_000), f("Download", "IMG_2041 - Copy.jpg", 8_000),
        )
        val scan = Duplicates.assemble(files, listOf(files))
        val g = scan.groups.single()
        assertEquals(DupKind.SAME, g.kind)
        assertEquals("IMG_2041.jpg", g.title)
        assertEquals("Same content · 3 copies, 2 of them copy names", g.reason)
        assertEquals(16_000L, g.couldGo)
        assertEquals("the original name", g.why)
        assertEquals(setOf("$root/Pictures/IMG_2041 (1).jpg", "$root/Download/IMG_2041 - Copy.jpg"), scan.picks)
    }

    @Test fun `two folders with the same files are one group, and their files are not counted again`() {
        val old = listOf(f("Music/old", "a.mp3", 100, t0 - 900 * day), f("Music/old", "b.mp3", 200, t0 - 900 * day))
        val backup = listOf(f("Music/backup", "a.mp3", 100), f("Music/backup", "b.mp3", 200))
        val content = listOf(listOf(old[0], backup[0]), listOf(old[1], backup[1]))
        val scan = Duplicates.assemble(old + backup, content)
        val g = scan.groups.single()
        assertEquals(DupKind.FOLDERS, g.kind)
        assertEquals("Folders · the same 2 files", g.reason)
        assertEquals("$root/Music/old", g.copies[g.keep].path)
        assertEquals("oldest", g.why)
        assertEquals(300L, g.couldGo)
        assertEquals(setOf("$root/Music/backup"), scan.picks)
    }

    @Test fun `a folder holding every file of another keeps, the other could go`() {
        val small = listOf(f("Download/WA", "1.jpg", 10), f("Download/WA", "2.jpg", 20))
        val big = listOf(f("Media/WA", "1.jpg", 10), f("Media/WA", "2.jpg", 20), f("Media/WA", "3.jpg", 30))
        val content = listOf(listOf(small[0], big[0]), listOf(small[1], big[1]))
        val g = Duplicates.assemble(small + big, content).groups.single()
        assertEquals("Folders · one holds everything in the other", g.reason)
        assertEquals("$root/Media/WA", g.copies[g.keep].path)
        assertEquals("holds all 2 of the other's files, plus 1", g.why)
        assertEquals("every file is also in the other", g.copies[1].note)
        assertEquals(30L, g.couldGo)
    }

    @Test fun `a folder with one file of its own is not a copy of anything`() {
        val a = listOf(f("A", "1.jpg", 10), f("A", "mine.jpg", 99))
        val b = listOf(f("B", "1.jpg", 10), f("B", "z.jpg", 77))
        val scan = Duplicates.assemble(a + b, listOf(listOf(a[0], b[0])))
        assertEquals(listOf(DupKind.SAME), scan.groups.map { it.kind })
    }

    @Test fun `same name at two sizes is shown, never picked, and a common name is left out`() {
        val files = listOf(
            f("Music/Arctic Monkeys", "Arctic Monkeys - 505.mp3", 9_400_000, kind = SizeKind.AUDIO),
            f("Download", "Arctic Monkeys - 505 (1).mp3", 4_100_000, kind = SizeKind.AUDIO),
            f("Music/A", "cover.jpg", 1), f("Music/B", "cover.jpg", 2),
            f("X", "same.bin", 5), f("Y", "same.bin", 5),
        ) + (1..7).map { f("Many/$it", "notes2.txt", it.toLong()) }
        val groups = Duplicates.nameGroups(files)
        val g = groups.single()
        assertEquals("Arctic Monkeys - 505.mp3", g.title)
        assertEquals("better quality", g.why)
        assertEquals(0L, g.couldGo)
        assertTrue(g.picked.isEmpty())
    }

    @Test fun `groups come largest waste first, same names after`() {
        val big = listOf(f("A", "big.mkv", 1_000), f("B", "big.mkv", 1_000))
        val small = listOf(f("A", "s.jpg", 10), f("C", "s.jpg", 10))
        val named = listOf(f("D", "song.mp3", 5, kind = SizeKind.AUDIO), f("E", "song.mp3", 9, kind = SizeKind.AUDIO))
        val scan = Duplicates.assemble(big + small + named, listOf(small, big))
        assertEquals(listOf("big.mkv", "s.jpg", "song.mp3"), scan.groups.map { it.title })
        assertEquals(1_010L, scan.couldGo)
        assertEquals(1, scan.count(DupKind.NAME))
    }

    @Test fun `the view's words say a copy by its folder, or by its path when its name differs`() {
        val files = listOf(
            f("DCIM/Camera", "IMG_2041.jpg", 8_000, t0), f("Pictures", "IMG_2041 (1).jpg", 8_000), f("Download", "IMG_2041.jpg", 8_000),
        )
        val g = Duplicates.assemble(files, listOf(files)).groups.single()
        assertEquals("DCIM/Camera/IMG_2041.jpg", DupWords.place(g, g.copies[g.keep], root))
        val concert = Duplicates.assemble(
            listOf(f("Movies/concerts", "c.mkv", 9), f("Download", "c.mkv", 9)),
            listOf(listOf(f("Movies/concerts", "c.mkv", 9), f("Download", "c.mkv", 9))),
        ).groups.single()
        assertEquals("Movies/concerts", DupWords.place(concert, concert.copies[concert.keep], root))
        assertEquals("KEEP · not in Download", DupWords.keep(concert))
        assertEquals("Android/media/com.whatsapp/…/WhatsApp Images", DupWords.short("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"))
        assertEquals("not picked", DupWords.head(Duplicates.nameGroups(listOf(f("A", "song.mp3", 5, kind = SizeKind.AUDIO), f("B", "song.mp3", 9, kind = SizeKind.AUDIO))).single()))
        assertEquals("could go · 1 group · here and below", DupWords.of(Duplicates.assemble(files, listOf(files))))
        assertEquals("Same content 1", DupWords.chip(DupFilter.SAME, Duplicates.assemble(files, listOf(files))))
        assertEquals("14 Nov 2023", DupWords.meta(c("x", "y", mtime = t0), java.time.ZoneOffset.UTC))
    }

    @Test fun `a picked copy's basket line names the one that stays, unless that one is picked too`() {
        val files = listOf(f("Movies/concerts", "c.mkv", 9), f("Download", "c.mkv", 9))
        val groups = Duplicates.assemble(files, listOf(files)).groups
        val gone = "$root/Download/c.mkv"
        val kept = "$root/Movies/concerts/c.mkv"
        assertEquals("copy of Movies/concerts/c.mkv, which stays", DupWords.basketNote(groups, setOf(gone), gone, root))
        assertEquals(null, DupWords.basketNote(groups, setOf(gone, kept), gone, root))
        assertEquals(null, DupWords.basketNote(groups, setOf(kept), kept, root))
    }

    private class Bytes(val of: Map<String, ByteArray>) : MapRead {
        val opened = ArrayList<Pair<String, Long>>()
        override suspend fun open(path: String, from: Long): java.io.InputStream {
            opened += path to from
            val b = of.getValue(path)
            return ByteArrayInputStream(b, from.toInt(), b.size - from.toInt())
        }
    }

    @Test fun `a scan reads the ends first and the whole only where the ends agree`() = runBlocking {
        val span = dev.niccc2007.filet.identity.ContentPrint.SPAN
        val big = ByteArray(3 * span) { (it % 251).toByte() }
        val bigOther = big.copyOf().also { it[span + 10] = 7 } // same ends, another middle
        val small = ByteArray(1_000) { 3 }
        val smallOther = ByteArray(1_000) { 4 }
        val keeper = MemoryMapFiles()
        keeper.add("$root/A", listOf(MapFile("$root/A", "big.bin", big.size.toLong(), t0, SizeKind.OTHER), MapFile("$root/A", "s.bin", 1_000, t0, SizeKind.OTHER)))
        keeper.add("$root/B", listOf(MapFile("$root/B", "big.bin", big.size.toLong(), t0, SizeKind.OTHER), MapFile("$root/B", "s.bin", 1_000, t0, SizeKind.OTHER)))
        keeper.add("$root/C", listOf(MapFile("$root/C", "big2.bin", big.size.toLong(), t0, SizeKind.OTHER), MapFile("$root/C", "t.bin", 1_000, t0, SizeKind.OTHER)))
        val read = Bytes(mapOf(
            "$root/A/big.bin" to big, "$root/B/big.bin" to big, "$root/C/big2.bin" to bigOther,
            "$root/A/s.bin" to small, "$root/B/s.bin" to small, "$root/C/t.bin" to smallOther,
        ))

        val quick = Duplicates.scan(keeper, root, read, whole = false)
        // By the ends alone the three big files are one; nothing was read whole.
        assertEquals(3, quick.groups.first { it.kind == DupKind.SAME }.copies.size)
        assertEquals(0, quick.readWhole)

        val full = Duplicates.scan(keeper, root, read)
        assertEquals(3, full.readWhole)
        assertEquals(6, full.checked)
        // A and B hold the same two files: one folder group, and the changed middle is out.
        val g = full.groups.single()
        assertEquals(DupKind.FOLDERS, g.kind)
        assertEquals(setOf("$root/A", "$root/B"), g.copies.map { it.path }.toSet())
    }
}
