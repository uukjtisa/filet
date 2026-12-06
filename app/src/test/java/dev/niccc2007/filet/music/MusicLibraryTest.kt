package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLibraryTest {

    private fun song(
        file: String,
        artist: String? = null,
        album: String? = null,
        albumArtist: String? = null,
        track: Int = 0,
        year: Int = 0,
        added: Long = 0,
        title: String? = null,
    ) = Song(VPath("local", file), title ?: file.substringAfterLast('/').substringBeforeLast('.'), artist, album, albumArtist, track, year, added)

    @Test
    fun `two albums tagged in styled letters stay two, and are never one compilation`() {
        // Two downloads in one folder, different artists, album tags in mathematical italic
        // ("Chase - " and "Abc"): before, both names folded to "" and made one compilation.
        val albums = MusicLibrary.albums(
            listOf(
                song("/m/Music/a.mp3", "xorosee", "𝘊𝘩𝘢𝘴𝘦 - "),
                song("/m/Music/b.mp3", "Brokie", "𝘈𝘣𝘤"),
            ),
        )
        assertTrue(albums.isEmpty())
        // And a styled spelling is the same album as the plain one.
        val one = MusicLibrary.albums(
            listOf(
                song("/m/x/1.mp3", "Chase Atlantic", "𝘊𝘩𝘢𝘴𝘦"),
                song("/m/x/2.mp3", "Chase Atlantic", "Chase"),
            ),
        )
        assertEquals(1, one.size)
        assertEquals(2, one[0].size)
    }

    @Test
    fun `an album is its artist and its name, so two of one name stay two`() {
        val albums = MusicLibrary.albums(
            listOf(
                song("/m/a/1.mp3", "Queen", "Greatest Hits", "Queen"),
                song("/m/a/2.mp3", "Queen", "Greatest Hits", "Queen"),
                song("/m/b/1.mp3", "ABBA", "Greatest Hits", "ABBA"),
                song("/m/b/2.mp3", "ABBA", "Greatest Hits", "ABBA"),
            ),
        )
        assertEquals(2, albums.size)
        assertEquals(setOf("Queen", "ABBA"), albums.map { it.artist }.toSet())
        assertTrue(albums.all { it.name == "Greatest Hits" && it.size == 2 })
    }

    @Test
    fun `a single and a song with no album are in no album`() {
        val albums = MusicLibrary.albums(
            listOf(
                song("/m/1.mp3", "Adele", "Hello", "Adele"),
                song("/m/2.mp3", "Adele", null),
                song("/m/3.mp3", "Adele", "<unknown>"),
                song("/m/4.mp3", "Adele", "  "),
            ),
        )
        assertTrue(albums.isEmpty())
    }

    @Test
    fun `a compilation tagged Various Artists is one album, whoever sings`() {
        val albums = MusicLibrary.albums(
            listOf(
                song("/m/now/1.mp3", "Drake", "Now 99", "Various Artists"),
                song("/m/now/2.mp3", "Adele", "Now 99", "VA"),
                song("/m/now/3.mp3", "Queen", "Now 99", "various artists"),
            ),
        )
        assertEquals(1, albums.size)
        assertEquals(VARIOUS, albums[0].artist)
        assertTrue(albums[0].compilation)
        assertEquals(3, albums[0].size)
    }

    @Test
    fun `an untagged compilation is one album, but an artist's album with a guest is still theirs`() {
        val albums = MusicLibrary.albums(
            listOf(
                // One folder, one album name, three lead acts and no album artist: a compilation.
                song("/m/mix/1.mp3", "Drake", "Summer Mix"),
                song("/m/mix/2.mp3", "Adele", "Summer Mix"),
                song("/m/mix/3.mp3", "Queen", "Summer Mix"),
                // One lead act, a guest on one song: Drake's album.
                song("/m/views/1.mp3", "Drake", "Views"),
                song("/m/views/2.mp3", "Drake feat. Rihanna", "Views"),
                song("/m/views/3.mp3", "DRAKE ft. Future", "Views"),
            ),
        ).associateBy { it.name }
        assertEquals(VARIOUS, albums.getValue("Summer Mix").artist)
        assertEquals(3, albums.getValue("Summer Mix").size)
        val views = albums.getValue("Views")
        assertEquals("Drake", views.artist)
        assertFalse(views.compilation)
        assertEquals(3, views.size)
    }

    @Test
    fun `the same untagged album name in two folders by two artists is two albums`() {
        val albums = MusicLibrary.albums(
            listOf(
                song("/m/x/1.mp3", "Adele", "Live"),
                song("/m/x/2.mp3", "Adele", "Live"),
                song("/m/y/1.mp3", "Queen", "Live"),
                song("/m/y/2.mp3", "Queen", "Live"),
            ),
        )
        assertEquals(setOf("Adele", "Queen"), albums.map { it.artist }.toSet())
    }

    @Test
    fun `songs run in disc then track order, untagged ones last`() {
        val album = MusicLibrary.albums(
            listOf(
                song("/m/a/d2t1.mp3", "A", "Album", "A", track = 2001),
                song("/m/a/none.mp3", "A", "Album", "A", track = 0),
                song("/m/a/d1t2.mp3", "A", "Album", "A", track = 1002),
                song("/m/a/d1t1.mp3", "A", "Album", "A", track = 1001),
            ),
        ).single()
        assertEquals(listOf("d1t1", "d1t2", "none", "d2t1"), album.songs.map { it.title })
        assertEquals(2, album.discs)
        assertEquals(1, album.songs.first().disc)
        assertEquals(2, album.songs[1].number)
        assertEquals(2, album.songs.last().disc)
    }

    @Test
    fun `one album on one disc says one disc`() {
        val album = MusicLibrary.albums(
            listOf(song("/m/a/1.mp3", "A", "Album", "A", track = 2), song("/m/a/2.mp3", "A", "Album", "A", track = 1)),
        ).single()
        assertEquals(1, album.discs)
        assertEquals(listOf("2", "1"), album.songs.map { it.title })
    }

    @Test
    fun `spellings of one name are one album and one artist, shown as most files spell it`() {
        val lib = MusicLibrary.of(
            listOf(
                song("/m/am/1.mp3", "Arctic Monkeys", "AM", "Arctic Monkeys"),
                song("/m/am/2.mp3", "ARCTIC MONKEYS", "AM", "ARCTIC MONKEYS"),
                song("/m/am/3.mp3", "Arctic Monkeys", "am", "Arctic Monkeys"),
            ),
        )
        assertEquals(1, lib.albums.size)
        assertEquals("AM", lib.albums[0].name)
        assertEquals("Arctic Monkeys", lib.albums[0].artist)
        assertEquals(listOf("Arctic Monkeys"), lib.artists.map { it.name })
        assertEquals(3, lib.artists[0].songs.size)
    }

    @Test
    fun `an artist is the album artist where set, split into its acts`() {
        val lib = MusicLibrary.of(
            listOf(
                song("/m/1.mp3", "Drake feat. Rihanna", "Views", "Drake"),
                song("/m/2.mp3", "Drake", "Views", "Drake"),
                song("/m/3.mp3", "Rihanna feat. Drake", null),
                song("/m/4.mp3", "Simon & Garfunkel", null),
            ),
        )
        val names = lib.artists.map { it.name }
        assertEquals(listOf("Drake", "Rihanna", "Simon & Garfunkel"), names)
        // The album artist decides: song 1 is Drake's, not Rihanna's. Song 3 is both.
        val rihanna = lib.artists.single { it.name == "Rihanna" }
        assertEquals(listOf("/m/3.mp3"), rihanna.songs.map { it.path.path })
        val drake = lib.artists.single { it.name == "Drake" }
        assertEquals(3, drake.songs.size)
        assertEquals(listOf("Views"), drake.albums.map { it.name })
    }

    @Test
    fun `a compilation's songs go under their own artists, never Various Artists`() {
        val lib = MusicLibrary.of(
            listOf(
                song("/m/now/1.mp3", "Drake", "Now 99", "Various Artists"),
                song("/m/now/2.mp3", "Adele", "Now 99", "Various Artists"),
            ),
        )
        assertEquals(listOf("Adele", "Drake"), lib.artists.map { it.name })
        // The compilation is no artist's own album.
        assertTrue(lib.artists.all { it.albums.isEmpty() })
    }

    @Test
    fun `an artist's page runs album by album, newest first, then the other songs`() {
        val lib = MusicLibrary.of(
            listOf(
                song("/m/old/1.mp3", "Adele", "19", "Adele", track = 1, year = 2008),
                song("/m/old/2.mp3", "Adele", "19", "Adele", track = 2, year = 2008),
                song("/m/new/2.mp3", "Adele", "25", "Adele", track = 2, year = 2015),
                song("/m/new/1.mp3", "Adele", "25", "Adele", track = 1, year = 2015),
                song("/m/loose/b.mp3", "Adele", null, title = "b"),
                song("/m/loose/a.mp3", "Adele", "Hello", "Adele", title = "a"),
            ),
        )
        val sections = MusicLibrary.artistSections(lib.artists.single())
        assertEquals(listOf("25", "19", MusicLibrary.OTHER_SONGS), sections.map { it.first })
        assertEquals(listOf("/m/new/1.mp3", "/m/new/2.mp3"), sections[0].second.map { it.path.path })
        assertEquals(listOf("a", "b"), sections[2].second.map { it.title })
    }

    @Test
    fun `an album's year is the one most of its songs carry`() {
        val album = MusicLibrary.albums(
            listOf(
                song("/m/a/1.mp3", "A", "X", "A", year = 1999),
                song("/m/a/2.mp3", "A", "X", "A", year = 2001),
                song("/m/a/3.mp3", "A", "X", "A", year = 2001),
                song("/m/a/4.mp3", "A", "X", "A"),
            ),
        ).single()
        assertEquals(2001, album.year)
    }

    @Test
    fun `albums sort by name, artist, year and when added`() {
        val albums = MusicLibrary.albums(
            listOf(
                song("/m/1/1.mp3", "Zed", "Alpha", "Zed", year = 2010, added = 3),
                song("/m/1/2.mp3", "Zed", "Alpha", "Zed", year = 2010, added = 3),
                song("/m/2/1.mp3", "Abe", "The Beta", "Abe", added = 9),
                song("/m/2/2.mp3", "Abe", "The Beta", "Abe", added = 9),
                song("/m/3/1.mp3", "Max", "Gamma", "Max", year = 2020, added = 1),
                song("/m/3/2.mp3", "Max", "Gamma", "Max", year = 2020, added = 1),
            ),
        )
        fun by(s: AlbumSort) = MusicLibrary.sorted(albums, s).map { it.name }
        assertEquals(listOf("Alpha", "The Beta", "Gamma"), by(AlbumSort.NAME))
        assertEquals(listOf("The Beta", "Gamma", "Alpha"), by(AlbumSort.ARTIST))
        // No year goes last, not first.
        assertEquals(listOf("Gamma", "Alpha", "The Beta"), by(AlbumSort.YEAR))
        assertEquals(listOf("The Beta", "Alpha", "Gamma"), by(AlbumSort.ADDED))
    }

    @Test
    fun `artists sort by name or by most songs`() {
        val lib = MusicLibrary.of(
            listOf(
                song("/m/1.mp3", "Adele"),
                song("/m/2.mp3", "The Beatles"),
                song("/m/3.mp3", "The Beatles"),
                song("/m/4.mp3", "Beatles"),
                song("/m/5.mp3", "Coldplay"),
            ),
        )
        assertEquals(listOf("Adele", "The Beatles", "Coldplay"), MusicLibrary.sorted(lib.artists, ArtistSort.NAME).map { it.name })
        assertEquals("The Beatles", MusicLibrary.sorted(lib.artists, ArtistSort.SONGS).first().name)
    }

    @Test
    fun `a stored sort that is no longer a choice falls back to the default`() {
        assertEquals(AlbumSort.YEAR, AlbumSort.of("YEAR"))
        assertEquals(AlbumSort.NAME, AlbumSort.of("GONE"))
        assertEquals(ArtistSort.NAME, ArtistSort.of("ADDED"))
        assertEquals(ArtistSort.NAME, ArtistSort.of(null))
    }
}
