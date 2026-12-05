package dev.niccc2007.filet.portal

import dev.niccc2007.filet.portal.PortalCheck.Peek
import dev.niccc2007.filet.portal.PortalCheck.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class PortalCheckTest {
    private val head = PortalCrypto.MAGIC + ByteArray(12) { it.toByte() }
    private val page = "<!DOCTYPE html><h".toByteArray()
    private val size = PortalCrypto.sealedSize(8L * 1024 * 1024)

    private fun there() = PieceCheck(Found.THERE)
    private fun gone() = PieceCheck(Found.GONE)
    private fun unsure() = PieceCheck(Found.NOT_SURE, PortalCheck.NO_ANSWER)

    // ── each host's answers ──

    @Test
    fun `a piece that is there answers 206 with its exact size and the sealed start`() {
        val p = Peek(206, "bytes 0-15/$size", 16, head)
        assertEquals(Found.THERE, PortalCheck.verdict(PortalHost.LITTERBOX, p, size).found)
        // A range with no total is judged by its first bytes.
        assertEquals(Found.THERE, PortalCheck.verdict(PortalHost.UGUU, Peek(206, "bytes 0-15/*", 16, head), size).found)
    }

    @Test
    fun `a host that ignores the range is judged by its length and first bytes`() {
        assertEquals(Found.THERE, PortalCheck.verdict(PortalHost.POMF, Peek(200, null, size, head), size).found)
        // Chunked, no length: the bytes decide.
        assertEquals(Found.THERE, PortalCheck.verdict(PortalHost.POMF, Peek(200, null, -1, head), size).found)
        assertEquals(PieceCheck(Found.GONE, PortalCheck.OTHER), PortalCheck.verdict(PortalHost.POMF, Peek(200, null, size + 1, head), size))
    }

    @Test
    fun `a web page in a piece's place is gone, whatever code it came with`() {
        // tmpfiles began answering saved links with its page (2026-12-02).
        assertEquals(PieceCheck(Found.GONE, PortalCheck.OTHER), PortalCheck.verdict(PortalHost.TMPFILES, Peek(200, null, 25_000, page), size))
        assertEquals(PieceCheck(Found.GONE, PortalCheck.OTHER), PortalCheck.verdict(PortalHost.LITTERBOX, Peek(206, "bytes 0-15/$size", 16, page), size))
        assertEquals(PieceCheck(Found.GONE, PortalCheck.OTHER), PortalCheck.verdict(PortalHost.LITTERBOX, Peek(206, "bytes 0-15/99", 16, head), size))
        assertEquals(Found.GONE, PortalCheck.verdict(PortalHost.UGUU, Peek(204, null, 0, ByteArray(0)), size).found)
    }

    @Test
    fun `missing is 404, 410, 416 or 451, and 403 only on x0 dot at`() {
        for (code in listOf(404, 410, 416, 451)) {
            assertEquals(PieceCheck(Found.GONE), PortalCheck.verdict(PortalHost.LITTERBOX, Peek(code, null, -1, ByteArray(0)), size))
        }
        assertEquals(Found.GONE, PortalCheck.verdict(PortalHost.X0AT, Peek(403, null, -1, ByteArray(0)), size).found)
        assertEquals(PieceCheck(Found.NOT_SURE, "answered 403"), PortalCheck.verdict(PortalHost.LITTERBOX, Peek(403, null, -1, ByteArray(0)), size))
    }

    @Test
    fun `a busy, broken or silent host is not sure, never gone`() {
        assertEquals(PieceCheck(Found.NOT_SURE, "is busy"), PortalCheck.verdict(PortalHost.UGUU, Peek(429, null, -1, ByteArray(0)), size))
        assertEquals(PieceCheck(Found.NOT_SURE, "answered 503"), PortalCheck.verdict(PortalHost.UGUU, Peek(503, null, -1, ByteArray(0)), size))
        assertEquals(PieceCheck(Found.NOT_SURE, PortalCheck.NO_ANSWER), PortalCheck.failed(SocketTimeoutException()))
        assertEquals(PieceCheck(Found.NOT_SURE, "could not be reached"), PortalCheck.failed(IOException("reset")))
        // A host this network cannot find says so, and is never called gone for it.
        assertEquals(PieceCheck(Found.NOT_SURE, PortalCheck.NOT_FOUND_HERE), PortalCheck.failed(java.net.UnknownHostException("temp.sh")))
        assertEquals(PieceCheck(Found.NOT_SURE, PortalCheck.NOT_FOUND_HERE), PortalCheck.failed(IOException("x", java.net.UnknownHostException("temp.sh"))))
    }

    @Test
    fun `an unknown size is not compared`() {
        assertEquals(Found.THERE, PortalCheck.verdict(PortalHost.LITTERBOX, Peek(206, "bytes 0-15/12345", 16, head), -1).found)
        assertEquals(12345L, PortalCheck.total("bytes 0-15/12345"))
        assertNull(PortalCheck.total("bytes 0-15/*"))
        assertNull(PortalCheck.total(null))
        assertFalse(PortalCheck.sealed(PortalCrypto.MAGIC.copyOf(3)))
    }

    // ── what the rows say ──

    @Test
    fun `a file's row names its gone pieces and how many are left`() {
        val one = FileCheck("IMG_2031.jpg", listOf("Litterbox"), listOf(there()))
        assertEquals(PortalCheck.Verdict("1 piece · Litterbox", "There", Tone.GOOD), PortalCheck.file(one))

        val trip = FileCheck("trip.mp4", List(12) { "Litterbox" }, List(12) { if (it == 6 || it == 8) gone() else there() })
        val v = PortalCheck.file(trip)
        assertEquals("piece 7 gone on Litterbox · piece 9 gone on Litterbox", v.line)
        assertEquals("10 of 12", v.tag)
        assertEquals(Tone.BAD, v.tone)

        assertEquals("gone on Uguu", PortalCheck.file(FileCheck("a", listOf("Uguu"), listOf(gone()))).line)
        assertEquals("Gone", PortalCheck.file(FileCheck("a", listOf("Uguu"), listOf(gone()))).tag)
        val many = FileCheck("b", List(6) { "Uguu" }, List(6) { gone() })
        assertTrue(PortalCheck.file(many).line.endsWith(" · 3 more gone"))
    }

    @Test
    fun `a host that did not answer reads as not sure, and a row still asking has no tag`() {
        val notes = FileCheck("notes.pdf", listOf("Litterbox"), listOf(unsure()))
        assertEquals(PortalCheck.Verdict("Litterbox did not answer in 10 s", "Not sure", Tone.WARN, Tone.WARN), PortalCheck.file(notes))
        assertNull(PortalCheck.file(FileCheck("c", listOf("Uguu", "Uguu"), listOf(there(), null))).tag)
        // A gone piece shows as soon as it is known, before the rest answer.
        assertEquals("Gone", PortalCheck.file(FileCheck("c", listOf("Uguu", "Uguu"), listOf(gone(), null))).tag)
        assertEquals("1 of 3", PortalCheck.file(FileCheck("c", List(3) { "Uguu" }, listOf(gone(), there(), null))).tag)
    }

    private fun mockReport(): PortalReport {
        val files = List(14) { i ->
            when (i) {
                1 -> FileCheck("trip.mp4", List(12) { "Litterbox" }, List(12) { if (it == 6 || it == 8) gone() else there() })
                2 -> FileCheck("notes.pdf", listOf("Litterbox"), listOf(unsure()))
                else -> FileCheck("IMG_${2031 + i}.jpg", listOf("Litterbox"), listOf(there()))
            }
        }
        return PortalReport(1_000, 1_800, false, listOf(there(), there()), listOf("Litterbox", "Uguu"), files)
    }

    @Test
    fun `the banner says how many pieces of how many files, and what the link still gives`() {
        val r = mockReport()
        assertEquals("2 pieces of 1 file are gone: anyone opening the link gets 13 of 14 files.", PortalCheck.headline(r))
        assertNull(PortalCheck.headline(r.copy(files = r.files.map { f -> f.copy(pieces = f.pieces.map { there() }) })))
        val dead = r.copy(lists = listOf(gone(), gone()))
        assertTrue(dead.listGone)
        assertEquals("The list of files is gone, so the link opens nothing. Share again makes a new one.", PortalCheck.headline(dead))
        val pic = r.copy(files = r.files.map { f -> f.copy(pieces = f.pieces.map { there() }) }, attachment = FileCheck("p.jpg", listOf("Litterbox"), listOf(gone())))
        assertEquals("The picture with the message is gone. The files are all there.", PortalCheck.headline(pic))
    }

    @Test
    fun `the list row counts its copies`() {
        val r = mockReport()
        assertEquals(PortalCheck.Verdict("the first thing the link asks for", "2 of 2 copies", Tone.GOOD), PortalCheck.list(r))
        assertEquals("1 of 2 copies", PortalCheck.list(r.copy(lists = listOf(there(), gone()))).tag)
        assertEquals(Tone.WARN, PortalCheck.list(r.copy(lists = listOf(there(), gone()))).tone)
        assertEquals("Gone", PortalCheck.list(r.copy(lists = listOf(gone(), gone()))).tag)
        assertNull(PortalCheck.list(r.copy(lists = listOf(there(), null))).tag)
    }

    @Test
    fun `after a check every file of an ordinary send keeps its own row`() {
        val r = mockReport()
        val (single, tail) = PortalCheck.rows(r.files)
        assertEquals(r.files.indices.toList(), single)
        assertEquals(emptyList<Int>(), tail)
    }

    @Test
    fun `what is wrong gets a row each, the first that are fine fill the rest, and the others share one`() {
        val r = mockReport()
        val (single, tail) = PortalCheck.rows(r.files, shown = 3)
        assertEquals(listOf(0, 1, 2), single)
        assertEquals((3..13).toList(), tail)
        assertEquals(PortalCheck.Verdict("all there", "11 files", Tone.GOOD), PortalCheck.tail(r.files, tail))
        // One file left over gets its own row.
        val four = r.files.take(4)
        assertEquals(listOf(0, 1, 2, 3) to emptyList<Int>(), PortalCheck.rows(four, shown = 3))
        // Still being checked: the shared row has no tag yet.
        val asking = r.files.mapIndexed { i, f -> if (i == 9) f.copy(pieces = listOf(null)) else f }
        assertNull(PortalCheck.tail(asking, tail).tag)
    }

    @Test
    fun `a send's tag on the Portal page`() {
        val r = mockReport()
        assertEquals("2 pieces gone", PortalCheck.row(r)?.tag)
        assertEquals("Link dead", PortalCheck.row(r.copy(lists = listOf(gone(), gone())))?.tag)
        assertNull(PortalCheck.row(r.copy(running = true)))
        val fine = r.copy(files = r.files.map { f -> f.copy(pieces = f.pieces.map { there() }) })
        assertEquals(PortalCheck.Verdict("", "All there", Tone.GOOD), PortalCheck.row(fine))
        assertEquals("Not sure", PortalCheck.row(fine.copy(lists = listOf(there(), unsure())))?.tag)
    }

    @Test
    fun `a report is kept and read back, an unanswered piece as one that did not answer`() {
        val r = mockReport().copy(attachment = FileCheck("p.jpg", listOf("Uguu"), listOf(PieceCheck(Found.GONE, PortalCheck.OTHER))))
        assertEquals(r, PortalReport.of(r.json()))
        val cut = r.copy(running = true, lists = listOf(there(), null))
        val back = PortalReport.of(cut.json())!!
        assertFalse(back.running)
        assertEquals(PieceCheck(Found.NOT_SURE, PortalCheck.NO_ANSWER), back.lists[1])
        assertNull(PortalReport.of(null))
    }

    // ── Share again ──

    private val mb8 = 8L * 1024 * 1024
    private fun lengths() = List(14) { i -> if (i == 1) List(12) { mb8 } else listOf(1000L) }

    @Test
    fun `only what is gone goes up when its file is still here`() {
        val a = PortalCheck.again(mockReport(), true, lengths(), emptyList(), List(14) { null }, null, null)
        assertTrue(a.onlyGone)
        assertEquals(2, a.pieces)
        assertEquals(2 * mb8, a.bytes)
        assertEquals(listOf("trip.mp4"), a.names)
        // 13 files of one piece and trip.mp4's 12, less the 2 that go up.
        assertEquals(23, a.kept)
        assertEquals(
            "2 pieces of trip.mp4 go up (16 MB). The other 23 stay where they are. The new link lasts until tomorrow 18:40, as the old one.",
            PortalCheck.againLine(a, "16 MB", "tomorrow 18:40"),
        )
    }

    @Test
    fun `only what is gone is refused with the reason when it cannot be read again`() {
        val blocked = List(14) { if (it == 1) "“trip.mp4” is not on this phone any more." else null }
        val a = PortalCheck.again(mockReport(), true, lengths(), emptyList(), blocked, null, null)
        assertFalse(a.onlyGone)
        assertEquals("“trip.mp4” is not on this phone any more.", a.why)
        // A file with nothing gone may be missing; it is not needed.
        val other = List(14) { if (it == 5) "“IMG_2036.jpg” is not on this phone any more." else null }
        assertTrue(PortalCheck.again(mockReport(), true, lengths(), emptyList(), other, null, null).onlyGone)
        assertEquals(PortalCheck.LIST_NOT_KEPT, PortalCheck.again(mockReport(), false, emptyList(), emptyList(), emptyList(), null, null).why)
        assertEquals("No host on keeps it.", PortalCheck.again(mockReport(), true, lengths(), emptyList(), List(14) { null }, null, "No host on keeps it.").why)
    }

    @Test
    fun `a gone list alone sends only the list again`() {
        val r = mockReport().let { m -> m.copy(lists = listOf(gone(), gone()), files = m.files.map { f -> f.copy(pieces = f.pieces.map { there() }) }) }
        val a = PortalCheck.again(r, true, lengths(), emptyList(), List(14) { null }, null, null)
        assertTrue(a.onlyGone)
        assertEquals(0, a.pieces)
        assertEquals(
            "Only the list of files goes up again. All 25 pieces stay where they are. The new link has no end date, as the old one.",
            PortalCheck.againLine(a, "0 B", null),
        )
    }

    @Test
    fun `how long a check took`() {
        assertEquals("1.8 s", PortalCheck.took(1_800))
        assertEquals("12 s", PortalCheck.took(12_400))
        assertEquals("1 min 4 s", PortalCheck.took(64_000))
    }
}
