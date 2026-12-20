package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleRepairTest {

    private fun song(title: String?, artist: String?, file: String = title.orEmpty() + ".mp3") =
        Song(VPath("local", "/Music/$file"), title, artist)

    /** The library the screenshot's songs sit in: Post Malone and D4vd are acts with songs of their own. */
    private val library = listOf(
        song("Rockstar", "Post Malone", "a.mp3"),
        song("Romantic Homicide", "D4vd", "b.mp3"),
    )

    private fun repaired(title: String, artist: String?, extra: List<Song> = library): Pair<String, String?> {
        val s = song(title, artist)
        val r = TitleRepair.repaired(s, TitleRepair.knownBy(extra + s))!!
        return r.title to r.artist
    }

    @Test
    fun `a download stamp goes only at the very end`() {
        assertEquals("Circles", TitleRepair.stripStamp("Circles _054104"))
        assertEquals("Candy Paint", TitleRepair.stripStamp("Candy Paint_054646"))
        assertEquals("Song_123456 Live", TitleRepair.stripStamp("Song_123456 Live"))
        assertEquals("Song_12345", TitleRepair.stripStamp("Song_12345"))
        assertEquals("Song_1234567", TitleRepair.stripStamp("Song_1234567"))
    }

    @Test
    fun `junk brackets go and version words and unknown brackets stay`() {
        assertEquals("Candy Paint", TitleRepair.stripJunk("Candy Paint (Official Lyrics)").text)
        assertEquals("I Like Me Better", TitleRepair.stripJunk("I Like Me Better (LyricsLyric Video)").text)
        assertEquals("Hello", TitleRepair.stripJunk("Hello [HD] (official audio)").text)
        assertEquals("Hello", TitleRepair.stripJunk("Hello (4K) (MV)").text)
        for (keep in listOf(
            "Celeste (Slowed Reverb)", "Hello (Sped Up)", "Hello (Remix)", "Hello (Acoustic)", "Hello (Live)",
            "Hello (Remastered)", "Hello (Explicit)", "Hello (feat. X)", "Goodbyes (Rated R)",
            "Sorry (PURPOSE - The Movement)",
        )) {
            assertEquals(keep, TitleRepair.stripJunk(keep).text)
        }
        // An unclosed bracket (a title cut short) is left alone.
        assertEquals("Sunflower (Spider-Man Into the", TitleRepair.stripJunk("Sunflower (Spider-Man Into the").text)
    }

    @Test
    fun `placeholders are no artist`() {
        for (p in listOf(null, "", "  ", "Music", "music", "<unknown>", "Unknown", "Unknown artist")) {
            assertTrue(p.orEmpty(), TitleRepair.placeholder(p))
        }
        assertFalse(TitleRepair.placeholder("Post Malone"))
        assertFalse(TitleRepair.placeholder("The Music"))
    }

    @Test
    fun `the screenshot's titles under a real artist lose their stamp, junk and credit`() {
        assertEquals("Candy Paint" to "Post Malone", repaired("Candy Paint (Official Lyrics)_054646", "Post Malone").let { it.first to it.second })
        assertEquals("Circles", repaired("Circles _054104", "Post Malone").first)
        assertEquals("Lover", repaired("Lover _014543", "Taylor Swift").first)
        assertEquals("Malibu Nights", repaired("Malibu Nights _125613", "LANY").first)
        assertEquals("Goodbyes (Rated R) (feat. Young Thug)", repaired("Goodbyes ft. Young Thug (Rated R)_054232", "Post Malone").first)
        assertEquals("Psycho (feat. Ty Dolla \$ign)", repaired("Psycho ft. Ty Dolla \$ign_054332", "Post Malone").first)
        // The artist tag was a real one: it stays.
        assertEquals("Post Malone", repaired("Circles _054104", "Post Malone").second)
    }

    @Test
    fun `the screenshot's titles under a placeholder artist give the artist back`() {
        assertEquals("Let Me Love You (feat. Justin Bieber)" to "DJ Snake", repaired("DJ Snake ft. Justin Bieber - Let Me Love You _014649", "Music"))
        assertEquals("Love Myself" to "Hailee Steinfeld", repaired("Hailee Steinfeld - Love Myself _035346", "Music"))
        assertEquals("Starving (feat. Zedd)" to "Hailee Steinfeld, Grey", repaired("Hailee Steinfeld, Grey - Starving ft. Zedd_035441", "Music"))
        assertEquals("Sorry (PURPOSE - The Movement)" to "Justin Bieber", repaired("Justin Bieber - Sorry (PURPOSE - The Movement)_035233", "Music"))
        assertEquals("I Like Me Better" to "Lauv", repaired("Lauv - I Like Me Better (LyricsLyric Video)_054150", "Music"))
        assertEquals("Girls Like You (feat. Cardi B)" to "Maroon 5", repaired("Maroon 5 - Girls Like You ft. Cardi B_054512", "Music"))
        assertEquals(
            "Sunflower (Spider-Man Into the Spider-Verse)" to "Post Malone, Swae Lee",
            repaired("Post Malone, Swae Lee - Sunflower (Spider-Man Into the Spider-Verse)", "Music"),
        )
        assertEquals("Memories" to "Maroon 5", repaired("Maroon 5 - Memories _054428", "Music"))
        assertEquals("Celeste (Slowed Reverb)" to "D4vd", repaired("D4vd-Celeste (Slowed Reverb)", "<unknown>"))
    }

    @Test
    fun `en and em dashes cut like a hyphen with spaces`() {
        assertEquals("Song" to "Band", repaired("Band – Song", "Music"))
        assertEquals("Song" to "Band", repaired("Band — Song", ""))
        // The first dash is the cut.
        assertEquals("Song - Live Tonight" to "Band", repaired("Band - Song - Live Tonight", "Music"))
    }

    @Test
    fun `a dash is not read when it cannot be between an artist and a title`() {
        // A real artist tag: nothing to replace.
        assertEquals("Band - Song" to "Real Artist", repaired("Band - Song", "Real Artist"))
        // A version after the dash, a track number before it.
        assertEquals("Song - Live" to "Music", repaired("Song - Live", "Music"))
        assertEquals("01 - Song" to "Music", repaired("01 - Song", "Music"))
    }

    @Test
    fun `a dash with no spaces is certain for a known act and a guess for an unknown one`() {
        val known = song("D4vd-Celeste", "<unknown>")
        val unknown = song("Spider-Man Theme", "Music")
        val r = TitleRepair.plan(library + known + unknown)
        val strong = r.items.single { it.id == TitleRepair.artistId(known.path) }
        assertEquals("D4vd", strong.artist)
        assertEquals("Celeste", strong.to)
        assertTrue(strong.strong)
        val weak = r.items.single { it.id == TitleRepair.artistId(unknown.path) }
        assertEquals("Spider", weak.artist)
        assertFalse(weak.strong)
        assertEquals(setOf(weak.id), TitleRepair.defaultOff(r.items))
        // Unticked by default: the guess writes nothing, the certainty does.
        val edits = TitleRepair.plan(library + known + unknown, TitleRepair.defaultOff(r.items)).edits
        assertEquals(listOf(known.path), edits.map { it.path })
        // Three letters each side, or it is not offered at all.
        assertNull(TitleRepair.split("Jay-Z", "Music") { false })
    }

    @Test
    fun `credits are written at the end of the title`() {
        assertEquals("Song (feat. X)", TitleRepair.moveCredit("Song ft. X"))
        assertEquals("Song (feat. X)", TitleRepair.moveCredit("Song feat X"))
        assertEquals("Song (feat. X)", TitleRepair.moveCredit("Song featuring X"))
        assertEquals("Song (feat. X)", TitleRepair.moveCredit("Song (ft. X)"))
        assertEquals("Song (feat. X)", TitleRepair.moveCredit("Song [feat. X]"))
        assertEquals("Song (Live) (feat. X)", TitleRepair.moveCredit("Song ft. X (Live)"))
        assertEquals("Song (feat. X & Y)", TitleRepair.moveCredit("Song ft. X & Y"))
        // Already as written: left where it is.
        assertEquals("Song (feat. X) (Live)", TitleRepair.moveCredit("Song (feat. X) (Live)"))
        assertEquals("Song", TitleRepair.moveCredit("Song"))
        assertEquals("Little Feat", TitleRepair.moveCredit("Little Feat"))
    }

    @Test
    fun `only a change is offered, with the page's reasons`() {
        val clean = song("Lover", "Taylor Swift")
        val stamped = song("Circles _054104", "Post Malone")
        val named = song("DJ Snake ft. Justin Bieber - Let Me Love You _014649", "Music")
        val r = TitleRepair.plan(listOf(clean, stamped, named))
        assertEquals(2, r.items.size)
        val repair = r.items.single { it.kind == CleanUp.Kind.TITLE_REPAIR }
        assertEquals(listOf("Circles _054104"), repair.from)
        assertEquals("Circles", repair.to)
        assertEquals("download number removed", repair.why)
        assertTrue(repair.strong)
        val artist = r.items.single { it.kind == CleanUp.Kind.ARTIST_FROM_TITLE }
        assertEquals("DJ Snake", artist.artist)
        assertEquals("Let Me Love You (feat. Justin Bieber)", artist.to)
        assertEquals("download number removed; artist taken from the title; credit moved to the end", artist.why)
        assertTrue(artist.strong)
        assertEquals(2, r.edits.size)
        val edit = r.edits.single { it.path == named.path }
        assertEquals(CleanUp.Change("Music", "DJ Snake"), edit.fields[TagField.ARTIST])
        assertEquals(CleanUp.Change(named.title, "Let Me Love You (feat. Justin Bieber)"), edit.fields[TagField.TITLE])
        // Running it on its own output offers nothing.
        val again = listOf(song("Circles", "Post Malone"), song("Let Me Love You (feat. Justin Bieber)", "DJ Snake"))
        assertTrue(TitleRepair.plan(again).items.isEmpty())
    }

    @Test
    fun `a line switched off writes nothing`() {
        val s = song("Circles _054104", "Post Malone")
        val r = TitleRepair.plan(listOf(s), setOf(TitleRepair.repairId(s.path)))
        assertEquals(1, r.items.size)
        assertTrue(r.edits.isEmpty())
    }

    @Test
    fun `a guess with its title line off still splits the title as it stands`() {
        val s = song("Spider-Man Theme_054104", "Music")
        val all = TitleRepair.plan(listOf(s))
        assertEquals(2, all.items.size)
        // Both on: stamp off, artist read.
        assertEquals("Man Theme", all.edits.single().fields[TagField.TITLE]!!.new)
        // The repair off, the guess on: the title keeps its stamp, since only the dash is read.
        val e = TitleRepair.plan(listOf(s), setOf(TitleRepair.repairId(s.path))).edits.single()
        assertEquals("Man Theme_054104", e.fields[TagField.TITLE]!!.new)
    }

    @Test
    fun `a file with no title gives nothing`() {
        assertTrue(TitleRepair.plan(listOf(song(null, "Music"), song("  ", "Music"))).items.isEmpty())
    }

    // ── a downloader that names files "<video title>-<uploader>-<code>" and writes no tags ──

    @Test
    fun `the uploader and the code go, and the uploader is the artist when there is none`() {
        // YouTube's channel for the act: certain.
        val sing = song("Sing Me Your Song Again, Daddy-Jose Mari Chan   Topic-e2a7b8b9470c5e3ab72f015570d060ff", null)
        assertEquals("Sing Me Your Song Again, Daddy" to "Jose Mari Chan", repaired(sing.title!!, null))
        val lines = TitleRepair.plan(listOf(sing)).items
        assertEquals(1, lines.size)
        assertTrue(lines[0].strong)
        assertEquals("Jose Mari Chan", lines[0].artist)
        // Any other channel is a guess, offered unticked, and still what is looked up.
        assertEquals("Don't Forget To Remember" to "beegees", repaired("Don't Forget To Remember-beegees-3b2b67f9b34278cd6a39c76b5d6b615f", "<unknown>"))
        val guess = TitleRepair.plan(listOf(song("Leader of the Band-Dan Fogelberg-1d8d7cec92ef7ec4cf5196ae282ee6f3", "<unknown>"))).items
        assertTrue(guess.any { it.kind == CleanUp.Kind.ARTIST_FROM_TITLE && !it.strong && it.artist == "Dan Fogelberg" })
    }

    @Test
    fun `the dash the downloader took out still splits the title, and junk still goes`() {
        val raw = "Luther Vandross   Dance With My Father (Official Video)-Luther Vandross-02b1754006cf390a6ba0e9b6c7b4cd73"
        assertEquals("Dance With My Father" to "Luther Vandross", repaired(raw, null))
        assertEquals("Luther Vandross - Dance With My Father", TitleRepair.clean(raw).text)
        assertTrue(TitleRepair.needs(song(raw, "Luther Vandross")))
    }

    @Test
    fun `the act's own name comes off the front of its title`() {
        assertEquals("Dance With My Father" to "Luther Vandross", repaired("Luther Vandross - Dance With My Father", "Luther Vandross"))
        // Another act's name, or a version after the dash, is left as it is.
        assertEquals("Someone - Dance With My Father" to "Luther Vandross", repaired("Someone - Dance With My Father", "Luther Vandross"))
        assertEquals("Luther Vandross - Live" to "Luther Vandross", repaired("Luther Vandross - Live", "Luther Vandross"))
    }

    @Test
    fun `a title with no code at its end is not read as a downloader's`() {
        assertNull(TitleRepair.clean("Spider-Man-Theme").uploader)
        assertNull(TitleRepair.clean("Song-Artist-0123456789abcdef").uploader)
        assertFalse(TitleRepair.needs(song("Spider-Man-Theme", "Danny Elfman")))
    }
}
