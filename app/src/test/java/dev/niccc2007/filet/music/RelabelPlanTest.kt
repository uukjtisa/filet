package dev.niccc2007.filet.music

import dev.niccc2007.filet.metadata.BrainzIds
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Relabel writes: each mode's rules, versions, the writer's fill, the kept answers and Undo's marks. */
class RelabelPlanTest {

    private val release = "d4136fa6-e2e6-4e0c-b3f4-194da82a4e6f"
    private val recording = "ae7e31fb-bfff-4ce5-a7f6-8b9c6383fb84"

    private fun match(
        album: String = "Chase Atlantic",
        title: String = "Consume",
        artist: String = "Chase Atlantic",
        strong: Boolean = true,
        source: Source = Source.MUSICBRAINZ,
    ) = MusicFill.Match(
        album = album, year = 2017, track = 5, disc = null, albumArtist = "Chase Atlantic",
        releaseId = if (source == Source.MUSICBRAINZ) release else "",
        confidence = if (strong) MusicFill.Confidence.STRONG else MusicFill.Confidence.WEAK,
        title = title, artist = artist, source = source,
        recordingId = recording.takeIf { source == Source.MUSICBRAINZ },
        coverUrl = "https://cdn-images.dzcdn.net/x.jpg".takeIf { source == Source.DEEZER },
        genre = "Alternative",
    )

    private fun tags(
        title: String? = "Consume",
        artist: String? = "Chase Atlantic",
        album: String? = null,
        year: Int = 0,
        track: Int = 0,
        hasCover: Boolean = false,
        thumb: Boolean = false,
        genre: String? = null,
    ) = FillTags(album, year, track, 0, null, hasCover, title, artist, coverThumb = thumb, genre = genre)

    @Test
    fun `overwrite replaces a cover once, not again on the next lookup`() {
        val ids = mapOf(dev.niccc2007.filet.metadata.BrainzIds.ALBUM to release)
        // After an Apply the file carries the release's id: its cover is not offered again.
        val written = tags(album = "Chase Atlantic", year = 2017, hasCover = true).copy(ids = ids)
        assertNull(FillPlan.of(written, match(), FillPlan.Mode.OVERWRITE).coverUrl)
        // Another release's id, or none: replaced as before.
        val other = written.copy(ids = mapOf(dev.niccc2007.filet.metadata.BrainzIds.ALBUM to "another"))
        assertTrue(FillPlan.of(other, match(), FillPlan.Mode.OVERWRITE).coverReplaces)
        // A thumbnail is replaced even from the same release.
        val thumb = written.copy(coverThumb = true)
        assertTrue(FillPlan.of(thumb, match(), FillPlan.Mode.OVERWRITE).coverReplaces)
        // A Deezer match writes no id: a file that already reads as that album, artist and year keeps its cover.
        val deezer = match(source = Source.DEEZER)
        assertNull(FillPlan.of(tags(album = "Chase Atlantic", year = 2017, hasCover = true), deezer, FillPlan.Mode.OVERWRITE).coverUrl)
        assertTrue(FillPlan.of(tags(album = "Something Else", year = 2017, hasCover = true), deezer, FillPlan.Mode.OVERWRITE).coverReplaces)
    }

    @Test
    fun `an applied file leaves the lookup's list and can be looked up again`() {
        val a = dev.niccc2007.filet.vfs.VPath("local", "/Music/a.mp3")
        val failed = dev.niccc2007.filet.vfs.VPath("local", "/Music/failed.mp3")
        val found = MusicFill.Found(match(), hasCover = false)
        // Two songs looked up and found; Apply wrote a and failed on the other.
        val before = MissingDetails.State(found = mapOf(a to found, failed to found), asked = setOf(a, failed), every = true)
        val after = MissingDetails.without(before, listOf(a))
        assertTrue(a !in after.asked && a !in after.found)
        assertTrue(failed in after.asked && failed in after.found)
        assertTrue(after.every)
        assertEquals(before, MissingDetails.without(before, emptyList()))
    }

    @Test
    fun `fill touches only what is empty and never a name`() {
        val p = FillPlan.of(tags(title = "CONSUME", artist = "CHASE ATLANTIC"), match())
        assertNull(p.title)
        assertNull(p.artist)
        assertEquals("Chase Atlantic", p.album)
        assertEquals(2017, p.year)
        assertEquals(5, p.track)
        assertNull(p.genre)
    }

    @Test
    fun `relabel takes the source's spelling of the same name, and only of the same name`() {
        val p = FillPlan.of(tags(title = "CONSUME", artist = "chase atlantic"), match(), FillPlan.Mode.RESPELL)
        assertEquals("Consume", p.title)
        assertEquals("Chase Atlantic", p.artist)
        assertEquals("Alternative", p.genre)
        assertEquals(mapOf(BrainzIds.TRACK to recording, BrainzIds.ALBUM to release), p.ids)
        val other = FillPlan.of(tags(title = "Consume Me"), match(), FillPlan.Mode.RESPELL)
        assertNull(other.title)
    }

    @Test
    fun `an uploader's name read out of the title is replaced whatever it says`() {
        val p = FillPlan.of(tags(artist = "Uploader 42"), match(), FillPlan.Mode.RESPELL, fromTitle = true)
        assertEquals("Chase Atlantic", p.artist)
        val kept = FillPlan.of(tags(artist = "Uploader 42"), match(), FillPlan.Mode.RESPELL, fromTitle = false)
        assertNull(kept.artist)
    }

    @Test
    fun `relabel replaces a thumbnail cover but keeps a real one, and overwrite replaces both`() {
        assertEquals(null, FillPlan.of(tags(hasCover = true), match(), FillPlan.Mode.RESPELL).coverUrl)
        val thumb = FillPlan.of(tags(hasCover = true, thumb = true), match(), FillPlan.Mode.RESPELL)
        assertEquals(MusicBrainz.coverUrl(release), thumb.coverUrl)
        assertTrue(thumb.coverReplaces)
        assertTrue(FillPlan.of(tags(hasCover = true), match(), FillPlan.Mode.OVERWRITE).coverReplaces)
    }

    @Test
    fun `overwrite replaces names, album, year and track`() {
        val p = FillPlan.of(tags(title = "consume (lyrics)", artist = "Someone", album = "Singles", year = 2020, track = 1), match(), FillPlan.Mode.OVERWRITE)
        assertEquals("Consume", p.title)
        assertEquals("Chase Atlantic", p.artist)
        assertEquals("Chase Atlantic", p.album)
        assertEquals(2017, p.year)
        assertEquals(5, p.track)
    }

    @Test
    fun `outside overwrite, another release's album leaves the numbers and cover alone`() {
        val p = FillPlan.of(tags(title = "CONSUME", album = "Beauty in Death", year = 2021), match(), FillPlan.Mode.RESPELL)
        assertEquals("Consume", p.title)
        assertNull(p.album)
        assertNull(p.year)
        assertNull(p.track)
        assertNull(p.coverUrl)
    }

    @Test
    fun `a version takes the original's artist, album and cover, keeps its title and gets no track`() {
        val p = FillPlan.of(tags(title = "Consume (Slowed + Reverb)", artist = "Uploader 43"), match(), FillPlan.Mode.OVERWRITE, version = true)
        assertNull(p.title)
        assertNull(p.track)
        assertNull(p.year)
        assertEquals("Chase Atlantic", p.artist)
        assertEquals("Chase Atlantic", p.album)
        assertTrue(p.coverUrl != null)
        assertTrue(p.ids.isEmpty())
    }

    @Test
    fun `a match from Deezer writes no MusicBrainz ids and names its own cover`() {
        val m = match(source = Source.DEEZER)
        assertTrue(m.ids.isEmpty())
        assertEquals("https://cdn-images.dzcdn.net/x.jpg", m.coverRef)
        assertEquals("https://cdn-images.dzcdn.net/x.jpg", FillPlan.of(tags(), m).coverUrl)
    }

    @Test
    fun `the page's lines say which source and merge into the file's one edit`() {
        val s = Song(VPath("local", "/Music/a.mp3"), "CONSUME", "chase atlantic")
        val found = mapOf(s.path to MusicFill.Found(match(), hasCover = true))
        val plan = MusicFill.into(CleanUp.plan(listOf(s)), listOf(s), found, emptySet(), FillPlan.Mode.RESPELL)
        val line = plan.items.single { it.kind == CleanUp.Kind.MISSING_DETAILS }
        assertEquals("from MusicBrainz", line.why)
        val edit = plan.edits.single { it.path == s.path }
        assertEquals("Consume", edit.fields[TagField.TITLE]?.new)
        assertEquals("CONSUME", edit.fields[TagField.TITLE]?.old)
        assertEquals("Chase Atlantic", edit.fields[TagField.ARTIST]?.new)
        assertEquals(recording, edit.ids[BrainzIds.TRACK])
        // Fill on the same answer: the names stay as they are.
        val fill = MusicFill.into(CleanUp.plan(listOf(s)), listOf(s), found, emptySet(), FillPlan.Mode.FILL)
        assertNull(fill.edits.single { it.path == s.path }.fields[TagField.TITLE])
    }

    @Test
    fun `relabel asks with the title's act first and a version by its base title`() {
        val s = Song(VPath("local", "/Music/a.mp3"), "Chase Atlantic - Consume (Slowed + Reverb)", "Uploader 43")
        val ask = MusicFill.relabelLookups(listOf(s)).single()
        assertTrue(ask.version)
        assertEquals(MusicFill.Lookup("Consume", "Chase Atlantic") to true, ask.lookups.first())
        assertTrue(MusicFill.relabelLookups(listOf(s), asked = setOf(s.path)).isEmpty())
    }

    @Test
    fun `the writer fills by the format's own labels`() {
        val mp3 = listOf("Title" to "CONSUME", "Artist" to "chase atlantic", "Album" to "", "Year" to "", "Date" to "", "Track" to "", "Genre" to "")
        val out = MusicFill.forWriter(mp3, mp3.map { it.first }, match(), version = false, fromTitle = false)
        assertEquals("Consume", out["Title"])
        assertEquals("Chase Atlantic", out["Album"])
        assertEquals("2017", out["Year"])
        assertNull(out["Date"])
        assertEquals("5", out["Track"])
        val m4a = listOf("Title" to "Consume", "Artist" to "Chase Atlantic", "Album" to "", "Date" to "", "Track" to "5/14")
        val m4aOut = MusicFill.forWriter(m4a, m4a.map { it.first }, match(), version = false, fromTitle = false)
        assertEquals("2017", m4aOut["Date"])
        assertNull("a track already 5 is not changed", m4aOut["Track"])
    }

    @Test
    fun `every audio file the writer can tag gets Look up online, and no other file`() {
        val audio = listOf("mp3", "flac", "ogg", "opus", "oga", "spx", "m4a", "m4b")
        for (ext in audio) {
            val writer = dev.niccc2007.filet.metadata.MetadataSupport.writerFor(ext)
            assertTrue("a writer for .$ext", writer != null)
            assertTrue("Look up online on .$ext", MusicFill.writerLooksUp(ext, writer!!.fields))
        }
        // The same MP4 container as a video, pictures, documents, and WAV, which has no writer.
        for (ext in listOf("mp4", "m4v", "mov", "png", "jpg", "pdf", "docx", "zip", "wav")) {
            assertFalse("no Look up online on .$ext", MusicFill.writerLooksUp(ext, dev.niccc2007.filet.metadata.MetadataSupport.writerFor(ext)?.fields))
        }
        // A format with no Album field still gets it, and fills what it holds.
        val noAlbum = listOf("Title" to "CONSUME", "Artist" to "", "Date" to "")
        assertTrue(MusicFill.writerLooksUp("ogg", noAlbum.map { it.first }))
        val out = MusicFill.forWriter(noAlbum, noAlbum.map { it.first }, match(), version = false, fromTitle = false)
        assertEquals(mapOf("Title" to "Consume", "Artist" to "Chase Atlantic", "Date" to "2017"), out)
    }

    @Test
    fun `a title that names the act gives the act and the song, whatever the artist tag says`() {
        val credit = match(artist = "Chase Atlantic feat. Goon des Garcons")
        for (tag in listOf(null, "", "Music", "<unknown>", "Uploader 44")) {
            val s = Song(VPath("local", "/Music/rip.mp3"), "Chase Atlantic - Consume", tag)
            val ask = MusicFill.relabelLookups(listOf(s)).single()
            val (lookup, fromTitle) = ask.lookups.first()
            assertEquals(MusicFill.Lookup("Consume", "Chase Atlantic"), lookup)
            assertTrue("asked from the title under artist '$tag'", fromTitle)
            // The offline title-repair lines switched off, so the lookup alone has to do it.
            val offline = CleanUp.plan(listOf(s))
            val plan = CleanUp.plan(listOf(s), CleanUp.Choices(off = offline.items.map { it.id }.toSet()))
            val found = mapOf(s.path to MusicFill.Found(credit, hasCover = true, fromTitle = fromTitle))
            val e = MusicFill.into(plan, listOf(s), found, emptySet(), FillPlan.Mode.RESPELL).edits.single { it.path == s.path }
            assertEquals("artist under '$tag'", "Chase Atlantic", e.fields[TagField.ARTIST]?.new)
            assertEquals("title under '$tag'", "Consume", e.fields[TagField.TITLE]?.new)
        }
    }

    @Test
    fun `a lookup line lists each key it writes, under the writer's name, with the file's value before`() {
        val s = Song(VPath("local", "/Music/love.flac"), "Some Of Your Love", "PARTYNEXTDOOR")
        val was = FillTags.of(s, hasCover = true, MusicFill.FileTags(coverThumb = true))
        val fill = FillPlan(title = "Some of Your Love", album = "PARTYNEXTDOOR 3 (P3)", year = 2016, track = 17, coverUrl = "https://x", coverReplaces = true)
        val read = listOf("Title" to "Some Of Your Love", "Artist" to "PARTYNEXTDOOR", "Album" to "", "Date" to "")
        assertEquals(
            listOf(
                CleanUp.Shown("Title", "Some Of Your Love", "Some of Your Love"),
                CleanUp.Shown("Album", null, "PARTYNEXTDOOR 3 (P3)"),
                CleanUp.Shown("Date", null, "2016"),
                CleanUp.Shown("Track", null, "17"),
                CleanUp.Shown("Cover", "a video thumbnail", "the release's cover"),
            ),
            MusicFill.shown(fill, was, read, s.path),
        )
        // An MP3 keeps its year under Year; a file not read falls back to the index's values.
        val mp3 = Song(VPath("local", "/Music/a.mp3"), "Consume", "Chase Atlantic", album = "Singles", track = 3, year = 2016)
        val rows = MusicFill.shown(FillPlan(album = "Chase Atlantic", year = 2017, track = 5), FillTags.of(mp3, hasCover = false), emptyList(), mp3.path)
        assertEquals(listOf(CleanUp.Shown("Album", "Singles", "Chase Atlantic"), CleanUp.Shown("Year", "2016", "2017"), CleanUp.Shown("Track", "3", "5")), rows)
        // A key that keeps its value is not a change: the index had no year, the file's Date has it.
        val ids = mapOf(BrainzIds.TRACK to "t", BrainzIds.ALBUM to "a")
        val same = MusicFill.shown(
            FillPlan(year = 2025, ids = ids), FillTags.of(s, hasCover = false, MusicFill.FileTags(ids = mapOf(BrainzIds.TRACK to "t"))),
            listOf("Date" to "2025"), s.path,
        )
        assertEquals(listOf(CleanUp.Shown("MusicBrainz ids", "track", "album")), same)
    }

    @Test
    fun `an artist that already is the act keeps it, in the source's spelling`() {
        val credit = match(artist = "Chase Atlantic feat. Goon des Garcons")
        assertNull(FillPlan.of(tags(artist = "Chase Atlantic"), credit, FillPlan.Mode.RESPELL, fromTitle = true).artist)
        assertEquals("Chase Atlantic", FillPlan.of(tags(artist = "CHASE ATLANTIC"), credit, FillPlan.Mode.RESPELL).artist)
        assertEquals("Chase Atlantic", FillPlan.of(tags(artist = "Uploader 43"), credit, FillPlan.Mode.OVERWRITE, version = true).artist)
    }

    @Test
    fun `a match is kept as it was found`() {
        val m = match().copy(releaseGroupId = "88c98a78-51df-43c8-b722-d73fe500a7a6", lengthMs = 267_920L, artistId = "ecab255c-3af3-4154-87ec-2685041ce297")
        assertEquals(m, MusicFill.decode(MusicFill.encode(m)))
        val dz = match(source = Source.DEEZER)
        assertEquals(dz, MusicFill.decode(MusicFill.encode(dz)))
        assertNull(MusicFill.decode("not json"))
    }

    @Test
    fun `the lookup cache keeps hits and genres, never a miss`() = runTest {
        val kept = StringBuilder()
        val cache = LookupCache.parse(null) { kept.append(it) }
        val key = LookupCache.key(MusicFill.Lookup("Consume", "Chase Atlantic"))
        var asked = 0
        assertEquals(match(), cache.match(key) { asked++; match() })
        assertEquals(match(), cache.match(key) { asked++; null })
        assertEquals(1, asked)
        assertNull(cache.match("q:none") { null })
        assertEquals("Alternative", cache.genre("g1") { "Alternative" })
        val again = LookupCache.parse(kept.toString() + "{not whole")
        assertEquals(match(), again.match(key) { null })
        assertEquals("Alternative", again.genre("g1") { null })
        var missAsked = false
        again.match("q:none") { missAsked = true; null }
        assertTrue("a miss is asked again", missAsked)
        // The same name in another case or style is the same key.
        assertEquals(key, LookupCache.key(MusicFill.Lookup("CONSUME", "chase atlantic")))
    }

    @Test
    fun `styled letters are their own line and are written plain`() {
        val s = Song(VPath("local", "/Music/a.mp3"), "𝓒𝓸𝓷𝓼𝓾𝓶𝓮", "𝐂𝐡𝐚𝐬𝐞 𝐀𝐭𝐥𝐚𝐧𝐭𝐢𝐜")
        val plan = CleanUp.plan(listOf(s))
        val line = plan.items.single { it.kind == CleanUp.Kind.FANCY_LETTERS }
        assertEquals("Consume", line.to)
        val e = plan.edits.single { it.path == s.path }
        assertEquals("Consume", e.fields[TagField.TITLE]?.new)
        assertEquals("Chase Atlantic", e.fields[TagField.ARTIST]?.new)
        val off = CleanUp.plan(listOf(s), CleanUp.Choices(off = setOf(line.id)))
        assertTrue(off.edits.none { it.path == s.path })
    }

    @Test
    fun `undo never writes the journal's marks as tags`() {
        val entry = CleanUpJournal.Entry(
            VPath("local", "/Music/Chase Atlantic - Consume.mp3"),
            old = mapOf("Title" to "CONSUME"),
            new = mapOf("Title" to "Consume", CleanUpJournal.RENAME to "Chase Atlantic - Consume.mp3", CleanUpJournal.OLD_COVER to "1.jpg"),
        )
        assertEquals(mapOf("Title" to "CONSUME"), CleanUpJournal.undo(entry, mapOf("Title" to "Consume")))
    }
}
