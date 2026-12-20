package dev.niccc2007.filet.music

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

@OptIn(ExperimentalCoroutinesApi::class)
class MusicBrainzTest {

    private val artists = """
        {"artists":[
          {"name":"Atlantic Starr","score":100},
          {"name":"Chase Atlantic","score":95},
          {"name":"CHASE ATLANTIC tribute","score":60}
        ]}
    """.trimIndent()

    @Test
    fun `an artist is settled only by a close match that is the same name`() {
        assertEquals("Chase Atlantic", MusicBrainz.bestArtist(artists, MusicNames.key("chaseatlantic")))
        assertNull(MusicBrainz.bestArtist(artists, MusicNames.key("Nobody Here")))
        assertNull(MusicBrainz.bestArtist("""{"artists":[{"name":"Chase Atlantic","score":80}]}""", "chaseatlantic"))
        assertNull(MusicBrainz.bestArtist("""{"count":0}""", "chaseatlantic"))
    }

    @Test
    fun `an album is settled the same way`() {
        val groups = """{"release-groups":[{"title":"Phases","score":100},{"title":"AM","score":98}]}"""
        assertEquals("AM", MusicBrainz.bestAlbum(groups, MusicNames.key("am")))
        assertNull(MusicBrainz.bestAlbum(groups, MusicNames.key("Favourite Worst Nightmare")))
    }

    @Test
    fun `only the names asked about go into the address, quoted`() {
        val url = MusicBrainz.albumUrl("AM", "Arctic Monkeys")
        assertTrue(url, url.startsWith("https://musicbrainz.org/ws/2/release-group/?query="))
        val query = URLDecoder.decode(url.substringAfter("query=").substringBefore("&"), "UTF-8")
        assertEquals("releasegroup:\"AM\" AND artist:\"Arctic Monkeys\"", query)
        assertTrue(url.endsWith("&fmt=json&limit=5"))
        // A compilation's artist says nothing about the album.
        assertFalse("artist" in URLDecoder.decode(MusicBrainz.albumUrl("Now 99", "Various Artists"), "UTF-8").substringAfter("releasegroup"))
        assertEquals("\"say \\\"hi\\\" \\\\ there\"", MusicBrainz.phrase(" say \"hi\" \\ there "))
    }

    @Test
    fun `a failed or empty answer settles nothing`() = runTest {
        val mb = MusicBrainz(fetch = { null }, gate = RateGate(0) { testScheduler.currentTime })
        assertNull(mb.artist("Chase Atlantic"))
        val bad = MusicBrainz(fetch = { "<html>" }, gate = RateGate(0) { testScheduler.currentTime })
        assertNull(bad.artist("Chase Atlantic"))
        val good = MusicBrainz(fetch = { artists }, gate = RateGate(0) { testScheduler.currentTime })
        assertEquals("Chase Atlantic", good.artist("chase atlantic"))
    }

    @Test
    fun `no two requests go out within a second of each other`() = runTest {
        val at = ArrayList<Long>()
        val gate = RateGate(1_000) { testScheduler.currentTime }
        val mb = MusicBrainz(fetch = { at += testScheduler.currentTime; artists }, gate = gate)
        (1..4).map { async { mb.artist("Chase Atlantic") } }.awaitAll()
        assertEquals(4, at.size)
        assertTrue(at.toString(), at.zipWithNext().all { (a, b) -> b - a >= 1_000 })
    }

    @Test
    fun `an artist the phrase search can't find is found by the title alone`() = runTest {
        val bee = """{"recordings":[{"id":"r","score":100,"title":"Don't Forget to Remember",
          "artist-credit":[{"name":"Bee Gees","artist":{"name":"Bee Gees"}}],
          "releases":[{"id":"x","title":"Cucumber Castle","status":"Official","date":"1970-04-01",
            "release-group":{"primary-type":"Album"},"media":[{"position":1,"track":[{"number":"3"}],"track-count":12,"track-offset":2}]}]}]}"""
        val asked = ArrayList<String>()
        val mb = MusicBrainz(fetch = { url -> asked += url; if ("artist" in URLDecoder.decode(url, "UTF-8")) """{"recordings":[]}""" else bee }, gate = RateGate(0) { testScheduler.currentTime })
        assertEquals("Cucumber Castle", mb.recording("Don't Forget To Remember", "beegees")?.album)
        assertEquals(2, asked.size)
        assertEquals("recording:\"Don't Forget To Remember\"", URLDecoder.decode(asked[1].substringAfter("query=").substringBefore("&"), "UTF-8"))
        // Someone else's song of that name is not taken.
        assertNull(mb.recording("Don't Forget To Remember", "Somebody Else"))
    }
}
