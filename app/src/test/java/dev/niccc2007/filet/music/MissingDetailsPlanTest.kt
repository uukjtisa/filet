package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Clean up's one plan with title repair and Missing details in it: one edit per file, nothing
 * written for a line that is off, and a guess that says so.
 */
class MissingDetailsPlanTest {

    private fun song(file: String, title: String, artist: String?, album: String? = null, year: Int = 0, track: Int = 0) =
        Song(VPath("local", "/Music/$file"), title, artist, album, null, track, year)

    private val release = "8d2b4e6f-0a1c-4b3d-8f5e-9c7a1b2d3e05"

    private fun match(album: String = "Hollywood's Bleeding", strong: Boolean = true) = MusicFill.Match(
        album = album, year = 2019, track = 5, disc = null, albumArtist = "Post Malone",
        releaseId = release, confidence = if (strong) MusicFill.Confidence.STRONG else MusicFill.Confidence.WEAK,
    )

    @Test
    fun `a stamped title is one repair line, not a second junk line too`() {
        val s = song("a.mp3", "Candy Paint (Official Lyrics)_054646", "Post Malone")
        val plan = CleanUp.plan(listOf(s, song("b.mp3", "Rockstar", "Post Malone")))
        val lines = plan.items.filter { it.from.firstOrNull() == s.title }
        assertEquals(listOf(CleanUp.Kind.TITLE_REPAIR), lines.map { it.kind })
        assertEquals("Candy Paint", plan.edits.single { it.path == s.path }.fields[TagField.TITLE]?.new)
    }

    @Test
    fun `an artist read from the title with a placeholder artist goes into the one edit`() {
        val s = song("m.mp3", "Maroon 5 - Memories _054428", "Music")
        val plan = CleanUp.plan(listOf(s))
        val e = plan.edits.single { it.path == s.path }
        assertEquals("Memories", e.fields[TagField.TITLE]?.new)
        assertEquals("Maroon 5", e.fields[TagField.ARTIST]?.new)
    }

    @Test
    fun `a placeholder artist with no stamp is still title repair's`() {
        val s = song("m.mp3", "Maroon 5 - Memories", "Music")
        val plan = CleanUp.plan(listOf(s))
        assertEquals(listOf(CleanUp.Kind.ARTIST_FROM_TITLE), plan.items.map { it.kind })
        assertEquals("Maroon 5", plan.edits.single().fields[TagField.ARTIST]?.new)
    }

    @Test
    fun `an artist title repair reads takes the library's spelling`() {
        val known = song("k.mp3", "Do I Wanna Know?", "Arctic Monkeys")
        val s = song("s.mp3", "arctic monkeys - R U Mine? _054646", "Music")
        val plan = CleanUp.plan(listOf(known, s))
        val e = plan.edits.single { it.path == s.path }
        assertEquals("R U Mine?", e.fields[TagField.TITLE]?.new)
        assertEquals("Arctic Monkeys", e.fields[TagField.ARTIST]?.new)
    }

    @Test
    fun `a credit the older kinds do not read goes to title repair`() {
        val s = song("d.mp3", "Let Me Love You ft. Justin Bieber", "DJ Snake")
        val plan = CleanUp.plan(listOf(s))
        assertEquals(listOf(CleanUp.Kind.TITLE_REPAIR), plan.items.map { it.kind })
        assertEquals("Let Me Love You (feat. Justin Bieber)", plan.edits.single().fields[TagField.TITLE]?.new)
    }

    @Test
    fun `a repair line switched off writes nothing for that file`() {
        val s = song("c.mp3", "Circles _054104", "Post Malone")
        val plan = CleanUp.plan(listOf(s), CleanUp.Choices(off = setOf(TitleRepair.repairId(s.path))))
        assertTrue(plan.edits.none { it.path == s.path })
        // Still listed, so the page does not move under a finger.
        assertTrue(plan.items.any { it.id == TitleRepair.repairId(s.path) })
    }

    @Test
    fun `missing details fill only empty fields and merge into the file's one edit`() {
        val s = song("c.mp3", "Circles _054104", "Post Malone")
        val base = CleanUp.plan(listOf(s))
        val plan = MusicFill.into(base, listOf(s), mapOf(s.path to MusicFill.Found(match(), hasCover = false)), emptySet())
        val e = plan.edits.single { it.path == s.path }
        assertEquals("Circles", e.fields[TagField.TITLE]?.new)
        assertEquals("Hollywood's Bleeding", e.fields[TagField.ALBUM]?.new)
        assertEquals("2019", e.fields[TagField.YEAR]?.new)
        assertEquals("5", e.fields[TagField.TRACK]?.new)
        assertEquals(release, plan.covers[s.path])
        val line = plan.items.single { it.kind == CleanUp.Kind.MISSING_DETAILS }
        assertTrue(line.strong)
        assertTrue(line.to!!.contains("Hollywood's Bleeding") && line.to!!.contains("cover"))
    }

    @Test
    fun `a missing details line that is off is listed and writes nothing`() {
        val s = song("r.mp3", "Rockstar", "Post Malone")
        val off = setOf(MusicFill.fillId(s.path))
        val plan = MusicFill.into(CleanUp.plan(listOf(s)), listOf(s), mapOf(s.path to MusicFill.Found(match(), hasCover = false)), off)
        assertTrue(plan.edits.isEmpty())
        assertTrue(plan.covers.isEmpty())
        assertEquals(1, plan.items.count { it.kind == CleanUp.Kind.MISSING_DETAILS })
    }

    @Test
    fun `a set year and a file with a cover are left alone`() {
        val s = song("r.mp3", "Rockstar", "Post Malone", year = 2018)
        val plan = MusicFill.into(CleanUp.plan(listOf(s)), listOf(s), mapOf(s.path to MusicFill.Found(match(), hasCover = true)), emptySet())
        val e = plan.edits.single()
        assertNull(e.fields[TagField.YEAR])
        assertTrue(plan.covers.isEmpty())
        assertFalse(plan.items.single { it.kind == CleanUp.Kind.MISSING_DETAILS }.to!!.contains("cover"))
    }

    @Test
    fun `a weak match is a weak line`() {
        val s = song("r.mp3", "Rockstar", "Post Malone")
        val plan = MusicFill.into(CleanUp.plan(listOf(s)), listOf(s), mapOf(s.path to MusicFill.Found(match(strong = false), false)), emptySet())
        assertFalse(plan.items.single { it.kind == CleanUp.Kind.MISSING_DETAILS }.strong)
    }

    @Test
    fun `only songs with no album and someone to ask about are candidates`() {
        val noAlbum = song("a.mp3", "Maroon 5 - Memories _054428", "Music")
        val hasAlbum = song("b.mp3", "Rockstar", "Post Malone", album = "Beerbongs & Bentleys")
        val nobody = song("c.mp3", "Untitled", "<unknown>")
        val asked = song("d.mp3", "Sunflower", "Post Malone")
        val got = MusicFill.candidates(listOf(noAlbum, hasAlbum, nobody, asked), asked = setOf(asked.path))
        assertEquals(listOf(noAlbum.path), got.map { it.first.path })
        assertEquals(MusicFill.Lookup("Memories", "Maroon 5"), got.single().second)
    }

    @Test
    fun `a year is written as Year in an mp3 and as Date elsewhere`() {
        assertEquals("Year", CleanUpRun.labelOf(TagField.YEAR, VPath("local", "/Music/a.mp3")))
        assertEquals("Date", CleanUpRun.labelOf(TagField.YEAR, VPath("local", "/Music/a.m4a")))
        assertEquals("Date", CleanUpRun.labelOf(TagField.YEAR, VPath("local", "/Music/a.flac")))
        assertEquals("Disc", CleanUpRun.labelOf(TagField.DISC, VPath("local", "/Music/a.ogg")))
    }

    @Test
    fun `undo leaves the cover mark out of the tags and knows a cover was added`() {
        val e = CleanUpJournal.Entry(
            VPath("local", "/Music/a.mp3"),
            old = mapOf("Album" to "", CleanUpJournal.COVER to ""),
            new = mapOf("Album" to "Hollywood's Bleeding", CleanUpJournal.COVER to release),
        )
        assertEquals(mapOf("Album" to ""), CleanUpJournal.undo(e, mapOf("Album" to "Hollywood's Bleeding")))
        assertTrue(CleanUpJournal.addedCover(e))
        val back = CleanUpJournal.decode(CleanUpJournal(1L, listOf(e)).encode())!!.files.single()
        assertTrue(CleanUpJournal.addedCover(back))
    }
}
