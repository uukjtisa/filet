package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanUpTest {

    private fun song(
        file: String,
        title: String?,
        artist: String? = null,
        album: String? = null,
        albumArtist: String? = null,
        track: Int = 0,
    ) = Song(VPath("local", file), title, artist, album, albumArtist, track)

    private fun clean(title: String, track: Int = 0) = CleanUp.cleanTitle(title, track)?.text

    @Test
    fun `junk in brackets goes, what says something about the song stays`() {
        assertEquals("Do I Wanna Know?", clean("Do I Wanna Know? (Official Video)"))
        assertEquals("Do I Wanna Know?", clean("Do I Wanna Know? (Official Music Video) [HD]"))
        assertEquals("Hello", clean("Hello [Lyrics]"))
        assertEquals("Hello", clean("Hello (lyric video)"))
        assertEquals("Hello", clean("Hello - (Official Audio)"))
        assertNull(clean("Hello (Live)"))
        assertNull(clean("Hello (Remastered 2011)"))
        assertNull(clean("Hello (feat. Someone)"))
        assertNull(clean("Hello"))
    }

    @Test
    fun `a leading track number moves to an empty track tag`() {
        assertEquals(CleanUp.Title("Intro", 1, "the number moves to the track tag"), CleanUp.cleanTitle("01. Intro", 0))
        assertEquals(CleanUp.Title("Song", 7, "the number moves to the track tag"), CleanUp.cleanTitle("07 - Song", 0))
        assertEquals("Song" to 3, CleanUp.cleanTitle("3) Song", 0)?.let { it.text to it.track })
        assertEquals("Mr. Brightside" to 10, CleanUp.cleanTitle("10. Mr. Brightside", 0)?.let { it.text to it.track })
        // The tag already says it: only the title changes.
        assertEquals(CleanUp.Title("Song", 0, "the track number removed"), CleanUp.cleanTitle("07 - Song", 1007))
        // The tag says another number: not clearly a track number, left alone.
        assertNull(CleanUp.cleanTitle("07 - Song", 3))
    }

    @Test
    fun `a number that is part of the title stays`() {
        assertNull(clean("2-Step"))
        assertNull(clean("7 Rings"))
        assertNull(clean("1.5 Degrees"))
        assertNull(clean("1979"))
        assertNull(clean("99 Problems"))
        assertNull(clean("50 - 50"))
    }

    @Test
    fun `the page is told what was taken out`() {
        assertEquals("“(Official Video)” removed", CleanUp.cleanTitle("505 (Official Video)", 0)?.why)
        assertEquals("“[HD]” and “(Lyrics)” removed", CleanUp.cleanTitle("[HD] Into It (Lyrics)", 0)?.why)
        assertEquals("Into It", CleanUp.cleanTitle("[HD] Into It (Lyrics)", 0)?.text)
    }

    @Test
    fun `a title that starts with the file's own artist loses it`() {
        val t = CleanUp.cleanTitle("chase_atlantic-swim", 0, "Chase Atlantic")!!
        assertEquals("swim", t.text)
        assertEquals("artist and underscores removed", t.why)
        assertEquals("Swim", CleanUp.cleanTitle("Chase Atlantic - Swim", 0, "Chase Atlantic feat. X")?.text)
        // Somebody else's name before the dash is part of the title.
        assertNull(CleanUp.cleanTitle("Other Band - Swim", 0, "Chase Atlantic"))
    }

    @Test
    fun `underscores for spaces become spaces`() {
        assertEquals("Arctic Monkeys - R U Mine", clean("Arctic_Monkeys_-_R_U_Mine"))
        // A title with real spaces keeps its underscores.
        assertNull(clean("snake_case song"))
    }

    @Test
    fun `an artist in the title is cut out only when it is a known act`() {
        val known = { name: String -> MusicNames.key(name) in setOf("arcticmonkeys", "drake") }
        assertEquals("Arctic Monkeys" to "R U Mine?", CleanUp.artistInTitle("Arctic Monkeys - R U Mine?", known))
        assertEquals("arctic monkeys" to "R U Mine? - Live", CleanUp.artistInTitle("arctic monkeys - R U Mine? - Live", known))
        assertEquals("Drake feat. Rihanna" to "Too Good", CleanUp.artistInTitle("Drake feat. Rihanna - Too Good", known))
        assertNull(CleanUp.artistInTitle("Somebody - Song", known))
        assertNull(CleanUp.artistInTitle("Arctic Monkeys-R U Mine?", known))
        assertNull(CleanUp.artistInTitle("Arctic Monkeys - ", known))
    }

    @Test
    fun `the spelling most files use is kept, and only the others change`() {
        val plan = CleanUp.plan(
            listOf(
                song("/m/1.mp3", "A", "Arctic Monkeys"),
                song("/m/2.mp3", "B", "Arctic Monkeys"),
                song("/m/3.mp3", "C", "ARCTIC MONKEYS"),
                song("/m/4.mp3", "D", "arctic monkeys", albumArtist = "arctic monkeys"),
            ),
        )
        val item = plan.items.single()
        assertEquals(CleanUp.Kind.ARTIST_SPELLING, item.kind)
        assertEquals("Arctic Monkeys", item.to)
        assertEquals(setOf("ARCTIC MONKEYS", "arctic monkeys"), item.from.toSet())
        assertEquals(2, item.files)
        assertEquals(listOf("/m/3.mp3", "/m/4.mp3"), plan.edits.map { it.path.path })
        val four = plan.edits.last().fields
        assertEquals(CleanUp.Change("arctic monkeys", "Arctic Monkeys"), four[TagField.ARTIST])
        assertEquals(CleanUp.Change("arctic monkeys", "Arctic Monkeys"), four[TagField.ALBUM_ARTIST])
    }

    @Test
    fun `Change puts the person's spelling over the majority's`() {
        val songs = listOf(
            song("/m/1.mp3", "A", "Arctic Monkeys"),
            song("/m/2.mp3", "B", "Arctic Monkeys"),
            song("/m/3.mp3", "C", "ARCTIC MONKEYS"),
        )
        val id = CleanUp.plan(songs).items.single().id
        val plan = CleanUp.plan(songs, CleanUp.Choices(picks = mapOf(id to "ARCTIC MONKEYS")))
        assertEquals("ARCTIC MONKEYS", plan.items.single().to)
        assertEquals(listOf("/m/1.mp3", "/m/2.mp3"), plan.edits.map { it.path.path })
    }

    @Test
    fun `a name every file spells the same way is never touched`() {
        val plan = CleanUp.plan(listOf(song("/m/1.mp3", "A", "ARCTIC MONKEYS"), song("/m/2.mp3", "B", "ARCTIC MONKEYS")))
        assertTrue(plan.items.isEmpty())
        assertTrue(plan.edits.isEmpty())
    }

    @Test
    fun `an even split waits for a pick, then follows it`() {
        val songs = listOf(
            song("/m/1.mp3", "A", "Chase Atlantic"),
            song("/m/2.mp3", "B", "ChaseAtlantic"),
        )
        val waiting = CleanUp.plan(songs)
        assertEquals(1, waiting.toPick)
        assertTrue(waiting.items.single().needsPick)
        assertEquals(setOf("Chase Atlantic", "ChaseAtlantic"), waiting.items.single().tie.toSet())
        assertTrue(waiting.edits.isEmpty())

        val id = waiting.items.single().id
        val picked = CleanUp.plan(songs, CleanUp.Choices(picks = mapOf(id to "Chase Atlantic")))
        assertEquals(0, picked.toPick)
        assertEquals(listOf("/m/2.mp3"), picked.edits.map { it.path.path })
        // Typed in: every file takes it.
        val typed = CleanUp.plan(songs, CleanUp.Choices(picks = mapOf(id to "CHASE ATLANTIC")))
        assertEquals(2, typed.edits.size)
    }

    @Test
    fun `a name inside a longer credit is respelled in place`() {
        val plan = CleanUp.plan(
            listOf(
                song("/m/1.mp3", "A", "Rihanna"),
                song("/m/2.mp3", "B", "Rihanna"),
                song("/m/3.mp3", "C", "Drake (feat. rihanna)"),
            ),
        )
        assertEquals(CleanUp.Change("Drake (feat. rihanna)", "Drake (feat. Rihanna)"), plan.edits.single().fields[TagField.ARTIST])
    }

    @Test
    fun `album spellings are settled within one album`() {
        val plan = CleanUp.plan(
            listOf(
                song("/m/am/1.mp3", "A", "Arctic Monkeys", "AM", "Arctic Monkeys"),
                song("/m/am/2.mp3", "B", "Arctic Monkeys", "AM", "Arctic Monkeys"),
                song("/m/am/3.mp3", "C", "Arctic Monkeys", "am", "Arctic Monkeys"),
            ),
        )
        val item = plan.items.single()
        assertEquals(CleanUp.Kind.ALBUM_SPELLING, item.kind)
        assertEquals("AM", item.to)
        assertEquals("Arctic Monkeys", item.by)
        assertEquals(CleanUp.Change("am", "AM"), plan.edits.single().fields[TagField.ALBUM])
    }

    @Test
    fun `junk, a track number and an artist out of the title make one file's changes`() {
        val plan = CleanUp.plan(
            listOf(
                song("/m/1.mp3", "Do I Wanna Know?", "Arctic Monkeys"),
                song("/m/2.mp3", "05 - Arctic Monkeys - R U Mine? (Official Video)", null),
            ),
        )
        assertEquals(listOf(CleanUp.Kind.TITLE_JUNK, CleanUp.Kind.ARTIST_IN_TITLE), plan.items.map { it.kind })
        val fields = plan.edits.single().fields
        assertEquals("R U Mine?", fields.getValue(TagField.TITLE).new)
        assertEquals("Arctic Monkeys", fields.getValue(TagField.ARTIST).new)
        assertEquals("5", fields.getValue(TagField.TRACK).new)
    }

    @Test
    fun `an artist out of a title takes the library's spelling and is not a vote`() {
        val plan = CleanUp.plan(
            listOf(
                song("/m/1.mp3", "Do I Wanna Know?", "Arctic Monkeys"),
                song("/m/2.mp3", "arctic monkeys - R U Mine?", null),
            ),
        )
        assertEquals(listOf(CleanUp.Kind.ARTIST_IN_TITLE), plan.items.map { it.kind })
        assertEquals("Arctic Monkeys", plan.edits.single().fields.getValue(TagField.ARTIST).new)
    }

    @Test
    fun `a line switched off changes nothing, and the list does not move`() {
        val songs = listOf(
            song("/m/1.mp3", "Hello (Official Video)", "Adele"),
            song("/m/2.mp3", "Skyfall [HD]", "Adele"),
        )
        val all = CleanUp.plan(songs)
        assertEquals(2, all.edits.size)
        val off = CleanUp.plan(songs, CleanUp.Choices(off = setOf(all.items.first().id)))
        assertEquals(all.items, off.items)
        assertEquals(1, off.edits.size)
    }

    @Test
    fun `compilations are nobody's spelling`() {
        val plan = CleanUp.plan(
            listOf(
                song("/m/1.mp3", "A", "Drake", "Now", "Various Artists"),
                song("/m/2.mp3", "B", "Adele", "Now", "VA"),
            ),
        )
        assertTrue(plan.items.isEmpty())
    }
}
