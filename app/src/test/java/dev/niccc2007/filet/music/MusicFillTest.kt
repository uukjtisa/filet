package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

@OptIn(ExperimentalCoroutinesApi::class)
class MusicFillTest {

    private val circles: String = javaClass.classLoader!!.getResourceAsStream("music/recording-circles.json")!!
        .bufferedReader().use { it.readText() }

    private val uuid = "8d2b4e6f-0a1c-4b3d-8f5e-9c7a1b2d3e05"

    /** One recording search answer: [releases] are release objects. */
    private fun answer(title: String, credit: String, releases: String, score: Int = 100) = """
        {"recordings":[{"id":"r","score":$score,"title":"$title",
          "artist-credit":[{"name":"$credit","artist":{"name":"$credit"}}],
          "releases":[$releases]}]}
    """.trimIndent()

    private fun release(
        title: String, type: String, date: String = "2019-01-01", status: String = "Official",
        secondary: String = "", media: String = """[{"position":1,"track":[{"number":"2"}],"track-count":10,"track-offset":1}]""",
        credit: String = """[{"name":"Band"}]""", total: Int = 10,
    ): String {
        val types = if (secondary.isEmpty()) "" else ",\"secondary-types\":[$secondary]"
        return """{"id":"$uuid","title":"$title","status":"$status","date":"$date","track-count":$total,
            "artist-credit":$credit,
            "release-group":{"primary-type":"$type"$types},
            "media":$media}"""
    }

    @Test
    fun `the realistic answer picks the Official original album, not a single, a compilation or a bootleg`() {
        val m = MusicFill.pick(circles, "Circles", "Post Malone")!!
        assertEquals("Hollywood's Bleeding", m.album)
        assertEquals(2019, m.year)
        assertEquals(3, m.track)
        assertNull(m.disc)
        assertEquals("Post Malone", m.albumArtist)
        assertEquals("8d2b4e6f-0a1c-4b3d-8f5e-9c7a1b2d3e05", m.releaseId)
        assertEquals(MusicFill.Confidence.STRONG, m.confidence)
    }

    @Test
    fun `a recording is taken only on a close score, the same title and one of the credited acts`() {
        assertNull(MusicFill.pick(circles, "Circles Pt 2", "Post Malone"))
        assertNull(MusicFill.pick(circles, "Circles", "Somebody Else"))
        assertNull(MusicFill.pick(answer("Circles", "Post Malone", release("A", "Album"), score = 89), "Circles", "Post Malone"))
        assertNull(MusicFill.pick("""{"count":0}""", "Circles", "Post Malone"))
        // A cover band at 71 and a live version are not Post Malone's Circles.
        assertEquals("Hollywood's Bleeding", MusicFill.pick(circles, "circles", "POST MALONE")!!.album)
        // A credit of several acts matches on any one of them.
        assertNotNull(MusicFill.pick(circles, "Circles", "Swae Lee, Post Malone"))
        assertNotNull(MusicFill.pick(circles, "Circles", "Post Malone ft. Someone"))
    }

    private fun assertNotNull(m: MusicFill.Match?) = assertTrue(m != null)

    @Test
    fun `official beats an earlier unofficial album, and the earliest official wins`() {
        val json = answer(
            "Song", "Band",
            listOf(
                release("Reissue", "Album", date = "2021-05-01"),
                release("Promo", "Album", date = "2015-01-01", status = "Promotion"),
                release("Original", "Album", date = "2019-03-01"),
                release("Undated", "Album", date = ""),
            ).joinToString(","),
        )
        val m = MusicFill.pick(json, "Song", "Band")!!
        assertEquals("Original", m.album)
        assertEquals(2019, m.year)
    }

    @Test
    fun `secondary types are never an album`() {
        for (sec in listOf("\"Compilation\"", "\"Live\"", "\"Soundtrack\"", "\"DJ-mix\"")) {
            assertNull(sec, MusicFill.pick(answer("Song", "Band", release("X", "Album", secondary = sec)), "Song", "Band"))
        }
        // An album with a secondary type does not hide one without.
        val both = answer("Song", "Band", release("Live", "Album", secondary = "\"Live\"", date = "2010-01-01") + "," + release("Studio", "Album"))
        assertEquals("Studio", MusicFill.pick(both, "Song", "Band")!!.album)
    }

    @Test
    fun `a single is the fallback when there is no album, and is weak`() {
        val only = MusicFill.pick(answer("Song", "Band", release("Song", "Single")), "Song", "Band")!!
        assertEquals("Song", only.album)
        assertEquals(MusicFill.Confidence.WEAK, only.confidence)
        assertEquals(MusicFill.Confidence.WEAK, MusicFill.pick(answer("Song", "Band", release("Song EP", "EP")), "Song", "Band")!!.confidence)
        // An album, even a later one, beats an earlier single.
        val both = answer("Song", "Band", release("Single", "Single", date = "2018-01-01") + "," + release("Album", "Album", date = "2019-01-01"))
        val m = MusicFill.pick(both, "Song", "Band")!!
        assertEquals("Album", m.album)
        assertEquals(MusicFill.Confidence.STRONG, m.confidence)
        // An album that is not Official is weak.
        assertEquals(
            MusicFill.Confidence.WEAK,
            MusicFill.pick(answer("Song", "Band", release("Bootleg", "Album", status = "Bootleg")), "Song", "Band")!!.confidence,
        )
        assertNull(MusicFill.pick(answer("Song", "Band", release("Mix", "Broadcast")), "Song", "Band"))
    }

    @Test
    fun `the disc is the medium's position, and null when the release has one medium`() {
        val two = release(
            "Double", "Album", total = 30,
            media = """[{"position":2,"track":[{"number":"4"}],"track-count":15,"track-offset":3}]""",
        )
        val m = MusicFill.pick(answer("Song", "Band", two), "Song", "Band")!!
        assertEquals(2, m.disc)
        assertEquals(4, m.track)
        val one = MusicFill.pick(answer("Song", "Band", release("Single disc", "Album")), "Song", "Band")!!
        assertNull(one.disc)
        // A track number that is not a number (vinyl) falls back to its place in the medium.
        val side = release("Vinyl", "Album", media = """[{"position":1,"track":[{"number":"B3"}],"track-count":10,"track-offset":6}]""")
        assertEquals(7, MusicFill.pick(answer("Song", "Band", side), "Song", "Band")!!.track)
    }

    @Test
    fun `the album artist is joined as MusicBrainz writes it`() {
        val credit = """[{"name":"Post Malone","joinphrase":" & "},{"name":"Swae Lee"}]"""
        val m = MusicFill.pick(answer("Sunflower", "Post Malone", release("Sunflower", "Album", credit = credit)), "Sunflower", "Post Malone")!!
        assertEquals("Post Malone & Swae Lee", m.albumArtist)
        assertNull(MusicFill.joined(null))
    }

    // ── what is asked ───────────────────────────────────────────────────────────────────────

    private fun song(title: String, artist: String?) = Song(VPath("local", "/Music/$title.mp3"), title, artist)

    @Test
    fun `the lookup uses the repaired title and artist`() {
        val s = song("Maroon 5 - Memories _054428", "Music")
        val l = MusicFill.lookupFor(s, TitleRepair.knownBy(listOf(s)))
        assertEquals(MusicFill.Lookup("Memories", "Maroon 5"), l)
        val d = song("DJ Snake ft. Justin Bieber - Let Me Love You _014649", "Music")
        assertEquals(MusicFill.Lookup("Let Me Love You", "DJ Snake"), MusicFill.lookupFor(d, TitleRepair.knownBy(listOf(d))))
        val c = song("Circles _054104", "Post Malone")
        assertEquals(MusicFill.Lookup("Circles", "Post Malone"), MusicFill.lookupFor(c, TitleRepair.knownBy(listOf(c))))
        // Nothing to ask with.
        val n = song("Untitled", "Music")
        assertNull(MusicFill.lookupFor(n, TitleRepair.knownBy(listOf(n))))
        assertEquals(setOf(s.path, d.path, c.path), MusicFill.lookups(listOf(s, d, c, n)).keys)
    }

    @Test
    fun `the recording address carries the title and the lead act only`() {
        val url = MusicBrainz.recordingUrl("Let Me Love You", "Hailee Steinfeld, Grey ft. Zedd")
        assertTrue(url, url.startsWith("https://musicbrainz.org/ws/2/recording/?query="))
        val query = URLDecoder.decode(url.substringAfter("query=").substringBefore("&"), "UTF-8")
        assertEquals("recording:\"Let Me Love You\" AND artist:\"Hailee Steinfeld, Grey\"", query)
        assertTrue(url.endsWith("&fmt=json&limit=15"))
        assertFalse("Zedd" in url)
    }

    @Test
    fun `the cover address is the release's front at 500`() {
        assertEquals("https://coverartarchive.org/release/$uuid/front-500", MusicBrainz.coverUrl(uuid))
    }

    @Test
    fun `a cover is fetched through the gate, only for a real release id, and only if it is a picture`() = runTest {
        val asked = ArrayList<String>()
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        val mb = MusicBrainz(
            fetch = { null }, gate = RateGate(0) { testScheduler.currentTime },
            fetchBytes = { asked += it; jpeg },
        )
        assertTrue(mb.cover(uuid)!!.contentEquals(jpeg))
        assertEquals(listOf(MusicBrainz.coverUrl(uuid)), asked)
        assertNull(mb.cover("../../etc/passwd"))
        assertEquals(1, asked.size)
        val html = MusicBrainz(fetch = { null }, gate = RateGate(0) { testScheduler.currentTime }, fetchBytes = { "<html>".toByteArray() })
        assertNull(html.cover(uuid))
        assertEquals("image/jpeg", MusicFill.mimeOf(jpeg))
        assertEquals("image/png", MusicFill.mimeOf(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 0, 0, 0, 0)))
    }

    @Test
    fun `a recording is asked for and parsed`() = runTest {
        val urls = ArrayList<String>()
        val mb = MusicBrainz(fetch = { urls += it; circles }, gate = RateGate(0) { testScheduler.currentTime })
        assertEquals("Hollywood's Bleeding", mb.recording("Circles", "Post Malone")!!.album)
        assertEquals(1, urls.size)
        val none = MusicBrainz(fetch = { "<html>" }, gate = RateGate(0) { testScheduler.currentTime })
        assertNull(none.recording("Circles", "Post Malone"))
    }

    // ── what is written ─────────────────────────────────────────────────────────────────────

    private val match = MusicFill.Match(
        album = "Hollywood's Bleeding", year = 2019, track = 3, disc = 2, albumArtist = "Post Malone",
        releaseId = uuid, confidence = MusicFill.Confidence.STRONG,
    )

    private fun tags(
        album: String? = null, year: Int = 0, track: Int = 0, disc: Int = 0,
        albumArtist: String? = null, hasCover: Boolean = false,
    ) = FillTags(album, year, track, disc, albumArtist, hasCover)

    @Test
    fun `an empty file gets every field`() {
        val p = FillPlan.of(tags(), match)
        assertEquals(FillPlan("Hollywood's Bleeding", 2019, 3, 2, "Post Malone", MusicBrainz.coverUrl(uuid)), p)
        val e = p.toEdit(VPath("local", "/a.mp3"))!!
        assertEquals(
            mapOf(
                TagField.ALBUM to CleanUp.Change(null, "Hollywood's Bleeding"),
                TagField.ALBUM_ARTIST to CleanUp.Change(null, "Post Malone"),
                TagField.YEAR to CleanUp.Change(null, "2019"),
                TagField.TRACK to CleanUp.Change(null, "3"),
                TagField.DISC to CleanUp.Change(null, "2"),
            ),
            e.fields,
        )
    }

    @Test
    fun `a value that is set is never in the plan`() {
        val full = FillPlan.of(tags("Hollywood's Bleeding", 2018, 9, 1, "Austin Post", hasCover = true), match)
        assertTrue(full.isEmpty)
        assertNull(full.toEdit(VPath("local", "/a.mp3")))
        val some = FillPlan.of(tags(album = "hollywoods bleeding", year = 2018, hasCover = true), match)
        assertNull(some.album)
        assertNull(some.year)
        assertNull(some.coverUrl)
        assertEquals(3, some.track)
        assertEquals(2, some.disc)
        assertEquals("Post Malone", some.albumArtist)
    }

    @Test
    fun `zero, blank and the index's stand-in count as empty`() {
        val p = FillPlan.of(tags(album = "  ", year = 0, track = 0, disc = 0, albumArtist = MusicNames.UNKNOWN), match)
        assertEquals("Hollywood's Bleeding", p.album)
        assertEquals(2019, p.year)
        assertEquals(3, p.track)
        assertEquals("Post Malone", p.albumArtist)
        assertEquals("Hollywood's Bleeding", FillPlan.of(tags(album = MusicNames.UNKNOWN), match).album)
    }

    @Test
    fun `a match with no year, track or disc plans none`() {
        val p = FillPlan.of(tags(), match.copy(year = null, track = null, disc = null, albumArtist = null))
        assertEquals(FillPlan(album = "Hollywood's Bleeding", coverUrl = MusicBrainz.coverUrl(uuid)), p)
    }

    @Test
    fun `a file on another album is not filled from this one`() {
        assertTrue(FillPlan.of(tags(album = "Greatest Hits"), match).isEmpty)
    }

    @Test
    fun `tags are read from a song the way the index holds them`() {
        val s = Song(VPath("local", "/a.mp3"), "T", "A", "Al", "AA", track = 2003, year = 2019)
        assertEquals(FillTags("Al", 2019, 3, 2, "AA", true, title = "T", artist = "A"), FillTags.of(s, hasCover = true))
        val bare = FillTags.of(Song(VPath("local", "/b.mp3")), hasCover = false)
        assertEquals(FillTags(null, 0, 0, 0, null, false), bare)
    }
}
