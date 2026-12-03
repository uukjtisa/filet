package dev.niccc2007.filet.portal

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalRulesTest {
    private val now = 1_000_000_000L
    private fun send(
        id: Long,
        link: String = "https://filet/l#x",
        expires: Long = now + 3_600_000,
        running: Boolean = false,
        draft: Boolean = false,
        failed: Boolean = false,
        size: Long = 10,
    ) = PortalSend(id, now - 1, expires, link, listOf(SentFile("a", "", size, emptyList(), failed)), running = running, draft = draft)

    @Test
    fun `each send goes on one shelf, and a draft on none`() {
        assertNull(PortalRules.shelf(send(1, draft = true), now))
        assertEquals(PortalShelf.SENDING, PortalRules.shelf(send(2, link = "", running = true), now))
        assertEquals(PortalShelf.FAILED, PortalRules.shelf(send(3, link = ""), now))
        assertEquals(PortalShelf.EXPIRED, PortalRules.shelf(send(4, expires = now - 1), now))
        assertEquals(PortalShelf.FAILED, PortalRules.shelf(send(5, failed = true), now))
        assertEquals(PortalShelf.LIVE, PortalRules.shelf(send(6), now))
    }

    @Test
    fun `the summary counts shelves, live bytes and the first to expire`() {
        val sends = listOf(send(1, size = 5), send(2, expires = now + 60_000, size = 7), send(3, link = ""), send(4, draft = true))
        val s = PortalRules.summary(sends, now)
        assertEquals(3, s.all)
        assertEquals(2, s.live)
        assertEquals(12L, s.liveBytes)
        assertEquals(2L, s.next?.id)
        assertEquals(listOf(3L), PortalRules.shown(sends, now, PortalShelf.FAILED).map { it.id })
        assertEquals(listOf(1L, 2L, 3L), PortalRules.shown(sends, now, null).map { it.id })
    }

    @Test
    fun `open location is offered for one folder, per item for several, and not for shared in`() {
        fun f(path: String) = SentFile(path.substringAfterLast('/'), path, 1, emptyList(), false)
        val one = PortalRules.place(listOf(f("local:///s/Pics/a.jpg"), f("local:///s/Pics/b.jpg")), sharedIn = { false })
        assertTrue(one is PortalPlace.One)
        assertEquals(VPath.parse("local:///s/Pics"), (one as PortalPlace.One).folder)
        assertEquals(PortalPlace.Several, PortalRules.place(listOf(f("local:///s/Pics/a.jpg"), f("local:///s/Doc/b.pdf")), sharedIn = { false }))
        // One shared-in copy beside a folder's file: the folder cannot hold them all.
        val mixed = PortalRules.place(listOf(f("local:///s/Pics/a.jpg"), f("local:///in/c.jpg")), sharedIn = { it.toString().contains("/in/") })
        assertEquals(PortalPlace.Several, mixed)
        assertEquals(PortalPlace.Nowhere, PortalRules.place(listOf(f("local:///in/c.jpg"), f("")), sharedIn = { it.toString().contains("/in/") }))
    }

    @Test
    fun `names and times read as the page shows them`() {
        assertEquals("Filet Portal", PortalRules.defaultName(emptyList()))
        assertEquals("a.jpg", PortalRules.defaultName(listOf("a.jpg")))
        assertEquals("a.jpg and 2 more", PortalRules.defaultName(listOf("a.jpg", "b", "c")))
        assertEquals("Trip_2.zip", PortalRules.zipName("Trip/2"))
        assertEquals("x.ZIP", PortalRules.zipName("x.ZIP"))
        assertEquals("Filet Portal.zip", PortalRules.zipName("   "))
        assertEquals("40 min", PortalRules.timeLeft(40 * 60_000L))
        assertEquals("3 h 12 min", PortalRules.timeLeft((3 * 60 + 12) * 60_000L))
        assertEquals("2 h", PortalRules.timeLeft(120 * 60_000L))
        assertEquals("1 day", PortalRules.timeLeft(24 * 3_600_000L))
        assertEquals("3 days", PortalRules.timeLeft(72 * 3_600_000L))
    }

    @Test
    fun `a file ends when the first of its hosts drops it, and never after its list`() {
        val at = 1_000L
        // Pieces on Litterbox and x0.at: gone with Litterbox's.
        assertEquals(at + 3 * DAY, PortalRules.fileExpires(listOf(PortalHost.X0AT, PortalHost.LITTERBOX), at, listUntil = at + X0AT_KEEP))
        // On x0.at alone, but its list only on Litterbox: the link stops opening first.
        assertEquals(at + 3 * DAY, PortalRules.fileExpires(listOf(PortalHost.X0AT), at, listUntil = at + 3 * DAY))
        assertEquals(NO_END, PortalRules.fileExpires(listOf(PortalHost.POMF), at, listUntil = NO_END))
        assertEquals(at + 7 * DAY, PortalRules.fileExpires(listOf(PortalHost.POMF, PortalHost.TMPFILELINK), at, listUntil = NO_END))
        // The list outlives its shorter copy.
        assertEquals(at + X0AT_KEEP, PortalRules.longestOf(listOf(PortalHost.LITTERBOX, PortalHost.X0AT), at))
        assertEquals(NO_END, PortalRules.longestOf(listOf(PortalHost.LITTERBOX, PortalHost.POMF), at))
        // A send ends with its first file; never with none dated.
        assertEquals(5L, PortalRules.sendExpires(listOf(9L, NO_END, 5L)))
        assertEquals(NO_END, PortalRules.sendExpires(listOf(NO_END, NO_END)))
        assertEquals(PortalShelf.LIVE, PortalRules.shelf(send(9, expires = NO_END), now = now + 365 * DAY))
    }

    @Test
    fun `a send's files say their range, and a file saved before files had their own takes the send's`() {
        assertEquals("Kept 3 days", PortalRules.keptRange(0, listOf(3 * DAY, 3 * DAY)))
        assertEquals("Kept 3 days to 4 weeks", PortalRules.keptRange(0, listOf(3 * DAY, ZERO_X0_KEEP)))
        assertEquals("Kept 3 hours, some with no end date", PortalRules.keptRange(0, listOf(3 * HOUR, NO_END)))
        assertEquals("Kept with no end date", PortalRules.keptRange(0, listOf(NO_END)))
        assertEquals("2 months", PortalRules.span(65 * DAY))
        assertEquals("1 day", PortalRules.span(DAY))
        val old = send(1, expires = 77L).let { it.copy(files = it.files.map { f -> f.copy(expires = -1) }) }
        assertEquals(77L, PortalRules.fileEnd(old.files.first(), old))
        assertTrue(PortalRules.oneEnd(old))
    }

    @Test
    fun `a host's row says how long it keeps a file`() {
        assertEquals("keeps files 3 days", PortalRules.keepsLine(PortalHost.LITTERBOX))
        assertEquals("keeps files 3 hours", PortalRules.keepsLine(PortalHost.UGUU))
        assertEquals("keeps files 7 days", PortalRules.keepsLine(PortalHost.TMPFILELINK))
        assertEquals("keeps files 4 weeks or more", PortalRules.keepsLine(PortalHost.ZERO_X0))
        assertEquals("keeps files with no end date", PortalRules.keepsLine(PortalHost.POMF))
        assertEquals("no longer sent to", PortalRules.keepsLine(PortalHost.TMPFILES))
    }

    @Test
    fun `a host's dot says off, answered, refused or new, in that order`() {
        assertEquals(HostMark.OFF, PortalRules.mark(PortalHost.LITTERBOX, on = false, last = true))
        assertEquals(HostMark.ANSWERED, PortalRules.mark(PortalHost.LITTERBOX, on = true, last = true))
        assertEquals(HostMark.REFUSED, PortalRules.mark(PortalHost.LITTERBOX, on = true, last = false))
        assertEquals(HostMark.NEW, PortalRules.mark(PortalHost.LITTERBOX, on = true, last = null))
    }

    @Test
    fun `outcomes judge only the hosts tried, and read back as saved`() {
        val o = PortalRules.outcomes(
            tried = listOf(PortalHost.LITTERBOX, PortalHost.UGUU, PortalHost.X0AT),
            holding = setOf(PortalHost.LITTERBOX),
            refused = mapOf(PortalHost.UGUU to 2, PortalHost.LITTERBOX to 1),
        )
        assertEquals(mapOf(PortalHost.LITTERBOX to true, PortalHost.UGUU to false), o)
        assertEquals(o, PortalRules.outcomesOf(PortalRules.outcomesText(o)))
        assertEquals(emptyMap<PortalHost, Boolean>(), PortalRules.outcomesOf("nope:1,,x"))
    }
}

class PortalManifestExtrasTest {
    private val part = ManifestPart("https://litter.catbox.moe/x.bin", 5)
    private val m = PortalManifest(
        "Pixel", 1, 2, listOf(ManifestFile("Trip.zip", 5, listOf(part), inside = 42)),
        name = "Trip", message = "Photos from Sunday",
        attachment = ManifestAttachment("cover.jpg", 5, "image/jpeg", listOf(part)),
    )

    @Test
    fun `name, message, attachment and a zip's count read back as written`() {
        assertEquals(m, PortalManifest.of(m.json()))
        assertTrue(m.json().contains("\"v\":1"))
    }

    @Test
    fun `a damaged attachment costs the picture, never the send`() {
        val notPicture = m.copy(attachment = m.attachment!!.copy(type = "application/zip"))
        assertEquals(m.copy(attachment = null), PortalManifest.of(notPicture.json()))
        val tooBig = m.copy(attachment = m.attachment!!.copy(size = PortalAttach.MAX + 1, parts = listOf(part.copy(length = PortalAttach.MAX + 1))))
        assertEquals(m.copy(attachment = null), PortalManifest.of(tooBig.json()))
    }

    @Test
    fun `a manifest without the extras reads as it always did`() {
        val old = """{"v":1,"from":"a","at":1,"exp":2,"files":[{"n":"a.txt","s":5,"p":[{"u":"https://litter.catbox.moe/x.bin","l":5}]}]}"""
        val read = PortalManifest.of(old)!!
        assertEquals("", read.name)
        assertEquals("", read.message)
        assertNull(read.attachment)
        assertEquals(0, read.files[0].inside)
    }
}
