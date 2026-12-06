package dev.niccc2007.filet.music

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Music's Genres: one genre per name by key, a tag that names several split, no genre is none. */
class GenresTest {

    private fun song(file: String, genre: String?, album: String? = null, artist: String = "Chase Atlantic", track: Int = 0) =
        Song(VPath("local", "/Music/$file"), file.substringBefore('.'), artist, album = album, track = track, genre = genre)

    @Test
    fun `a tag that names several genres is split, and numbers and placeholders are none`() {
        assertEquals(listOf("Rock", "Pop"), MusicLibrary.genreNames("Rock; Pop"))
        assertEquals(listOf("Rock", "Pop"), MusicLibrary.genreNames("Rock/Pop"))
        assertEquals(listOf("Rock", "Pop", "Indie"), MusicLibrary.genreNames("Rock | Pop, Indie"))
        assertEquals(listOf("Rock", "Pop"), MusicLibrary.genreNames("Rock\u0000Pop"))
        assertEquals(listOf("Rock"), MusicLibrary.genreNames("Rock; rock; ROCK"))
        assertEquals(listOf("Pop"), MusicLibrary.genreNames("(13)Pop"))
        assertEquals(emptyList<String>(), MusicLibrary.genreNames("17"))
        assertEquals(emptyList<String>(), MusicLibrary.genreNames("<unknown>"))
        assertEquals(emptyList<String>(), MusicLibrary.genreNames("  "))
        assertEquals(emptyList<String>(), MusicLibrary.genreNames(null))
    }

    @Test
    fun `genres group by name in its most used spelling, and a song with no genre is in none`() {
        val a = song("a.mp3", "Alternative")
        val b = song("b.mp3", "alternative")
        val c = song("c.mp3", "Alternative; R&B")
        val none = song("d.mp3", null)
        val blank = song("e.mp3", "")
        val songs = listOf(a, b, c, none, blank)
        val genres = MusicLibrary.genres(songs, emptyList())
        assertEquals(listOf("Alternative", "R&B"), genres.map { it.name })
        assertEquals(listOf(a.path, b.path, c.path), genres[0].songs.map { it.path })
        assertEquals(listOf(c.path), genres[1].songs.map { it.path })
        assertTrue(genres.none { g -> g.songs.any { it.path == none.path || it.path == blank.path } })
        assertTrue(genres.all { it.key.startsWith(MusicLibrary.GENRE_KEY) })
    }

    @Test
    fun `a genre holds the albums it has songs on, and the library carries it`() {
        val songs = listOf(
            song("1.mp3", "Alternative", album = "Chase Atlantic", track = 1),
            song("2.mp3", "Pop", album = "Chase Atlantic", track = 2),
            song("3.mp3", "Pop", album = "Beauty in Death", track = 1),
            song("4.mp3", "Pop", album = "Beauty in Death", track = 2),
        )
        val library = MusicLibrary.of(songs)
        val pop = library.genres.single { it.name == "Pop" }
        assertEquals(setOf("Chase Atlantic", "Beauty in Death"), pop.albums.map { it.name }.toSet())
        // On the album shared with another genre, only Pop's song sits under its heading.
        val sections = MusicLibrary.artistSections(pop).toMap()
        assertEquals(listOf("2"), sections.getValue("Chase Atlantic").map { it.title })
        // A genre never shares a key with an act of the same name.
        assertTrue(library.genres.none { g -> library.artists.any { it.key == g.key } })
    }
}
