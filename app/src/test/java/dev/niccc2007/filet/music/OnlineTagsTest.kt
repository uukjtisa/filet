package dev.niccc2007.filet.music

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The three sources Relabel asks, read from answers saved from each (Chase Atlantic's "Consume"):
 * the same strict match rule everywhere, and MusicBrainz first.
 */
class OnlineTagsTest {

    private fun saved(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("music/relabel-$name")!!.bufferedReader().use { it.readText() }

    private val mbSearch = saved("mb-consume.json")
    private val mbById = saved("mb-consume-id.json")
    private val dzSearch = saved("dz-search.json")
    private val dzTrack = saved("dz-track.json")
    private val dzAlbum = saved("dz-album.json")
    private val itSearch = saved("it-search.json")

    private val gate = RateGate(0)

    @Test
    fun `MusicBrainz gives the album, numbers and ids of the recording`() {
        val m = MusicFill.pick(mbSearch, "Consume", "Chase Atlantic")!!
        assertEquals("Chase Atlantic", m.album)
        assertEquals(2017, m.year)
        assertEquals(5, m.track)
        assertEquals("Consume", m.title)
        assertEquals(MusicFill.Confidence.STRONG, m.confidence)
        assertEquals("ae7e31fb-bfff-4ce5-a7f6-8b9c6383fb84", m.recordingId)
        assertEquals("88c98a78-51df-43c8-b722-d73fe500a7a6", m.releaseGroupId)
        assertEquals(267_920L, m.lengthMs)
        assertEquals(Source.MUSICBRAINZ, m.source)
        assertTrue(dev.niccc2007.filet.metadata.BrainzIds.TRACK in m.ids)
    }

    @Test
    fun `every release is listed once, compilations left out`() {
        val all = MusicFill.ranked(mbSearch, "Consume", "Chase Atlantic")
        assertEquals(2, all.size)
        assertTrue(all.all { it.album == "Chase Atlantic" })
        assertEquals(all.map { it.releaseId }.distinct(), all.map { it.releaseId })
    }

    @Test
    fun `a lookup by id reads the same recording`() {
        val m = MusicFill.fromRecording(mbById)!!
        assertEquals("Chase Atlantic", m.album)
        assertEquals(5, m.track)
        assertEquals("ecab255c-3af3-4154-87ec-2685041ce297", m.artistId)
        assertEquals("ae7e31fb-bfff-4ce5-a7f6-8b9c6383fb84", m.recordingId)
    }

    @Test
    fun `Deezer's match takes its numbers from the track and its kind from the album`() {
        val hit = OnlineTags.deezerHit(dzSearch, "Consume", "Chase Atlantic")!!
        assertEquals(412210502L, hit.trackId)
        val m = OnlineTags.deezerMatch(hit, dzTrack, dzAlbum)
        assertEquals("Chase Atlantic", m.album)
        assertEquals(2017, m.year)
        assertEquals(5, m.track)
        assertNull(m.disc)
        assertEquals("Alternative", m.genre)
        assertEquals(MusicFill.Confidence.STRONG, m.confidence)
        assertEquals(Source.DEEZER, m.source)
        assertTrue(m.ids.isEmpty())
        assertTrue(m.coverRef.startsWith("https://"))
    }

    @Test
    fun `iTunes' match is the act's own album, and a single says it is near`() {
        val m = OnlineTags.itunesMatch(itSearch, "Consume", "Chase Atlantic")!!
        assertEquals("Chase Atlantic", m.album)
        assertEquals(2017, m.year)
        assertEquals(5, m.track)
        assertEquals("Alternative", m.genre)
        assertEquals(Source.ITUNES, m.source)
        assertTrue(m.coverUrl!!.contains("1000x1000bb"))
        assertEquals(MusicFill.Confidence.STRONG, m.confidence)
        // Another act's song of the same name is never the match.
        assertNull(OnlineTags.itunesMatch(itSearch, "Consume", "Polaris Tribute"))
        assertEquals("The Mortal Coil", OnlineTags.itunesMatch(itSearch, "Consume", "Polaris")!!.album)
    }

    @Test
    fun `a cover is fetched only from the sources' own image hosts`() {
        assertTrue(OnlineTags.coverHost("https://coverartarchive.org/release/x/front-500"))
        assertTrue(OnlineTags.coverHost("https://e-cdns-images.dzcdn.net/images/cover/x/1000x1000.jpg"))
        assertTrue(OnlineTags.coverHost("https://is1-ssl.mzstatic.com/image/thumb/x/1000x1000bb.jpg"))
        assertTrue(!OnlineTags.coverHost("https://example.com/cover.jpg"))
        assertTrue(!OnlineTags.coverHost("https://dzcdn.net.example.com/x.jpg"))
    }

    @Test
    fun `MusicBrainz is asked first, then Deezer, then iTunes`() = runTest {
        val asked = ArrayList<String>()
        fun tags(mb: String?, dz: String?) = OnlineTags(
            brainz = MusicBrainz(fetch = { asked += "mb"; mb }, gate = gate),
            fetch = { url ->
                when {
                    url.contains("deezer.com/search") -> { asked += "dz"; dz }
                    url.contains("deezer.com/track") -> dzTrack
                    url.contains("deezer.com/album") -> dzAlbum
                    url.contains("itunes.apple.com") -> { asked += "it"; itSearch }
                    else -> null
                }
            },
            deezerGate = gate, itunesGate = gate, coverGate = gate,
        )
        val lookup = MusicFill.Lookup("Consume", "Chase Atlantic")
        assertEquals(Source.MUSICBRAINZ, tags(mbSearch, dzSearch).find(lookup)!!.source)
        assertEquals(listOf("mb"), asked)
        asked.clear()
        assertEquals(Source.DEEZER, tags("""{"recordings":[]}""", dzSearch).find(lookup)!!.source)
        // MusicBrainz twice: by title and artist, then by title alone (MusicBrainz.recordings).
        assertEquals(listOf("mb", "mb", "dz"), asked)
        asked.clear()
        assertEquals(Source.ITUNES, tags(null, """{"data":[]}""").find(lookup)!!.source)
        assertEquals(listOf("mb", "mb", "dz", "it"), asked)
    }

    @Test
    fun `only the title and artist go into a search's address`() {
        val dz = OnlineTags.deezerSearchUrl("Consume", "Chase Atlantic")
        val it = OnlineTags.itunesUrl("Consume", "Chase Atlantic")
        assertTrue(dz.startsWith("https://api.deezer.com/search?q="))
        assertTrue(it.startsWith("https://itunes.apple.com/search?term="))
        val decoded = java.net.URLDecoder.decode(dz.substringAfter("q=").substringBefore('&'), "UTF-8")
        assertEquals("artist:\"Chase Atlantic\" track:\"Consume\"", decoded)
    }
}
