package dev.niccc2007.filet.music

import dev.niccc2007.filet.browser.SectionSpec
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.data.SectionLayout

/**
 * The Music page's sections, as Edit Music arranges them. All Music is not one of them: it stays
 * on top and cannot be hidden, since it is the way into every song (FILET-STANDARD §5).
 */
object MusicSections {
    const val PLAYLISTS = "playlists"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val GENRES = "genres"

    /** All Music's id in the edit state: a card that stays on top. */
    const val ALL_MUSIC = "allmusic"

    val SPECS = listOf(
        SectionSpec(PLAYLISTS, "Playlists"),
        SectionSpec(ALBUMS, "Albums"),
        SectionSpec(ARTISTS, "Artists"),
        SectionSpec(GENRES, "Genres"),
    )

    val DEFAULT_ORDER = SPECS.map { it.id }

    /** The arrangement kept in [Prefs], with any section it does not name yet in its default place. */
    fun layout(order: List<String>, hidden: Set<String>): SectionLayout =
        SectionLayout.of(DEFAULT_ORDER, order, hidden)

    /** What a label in the Switch says. */
    fun label(id: String): String = SPECS.firstOrNull { it.id == id }?.title?.uppercase() ?: id.uppercase()
}

/** How the sections are laid out on the page: one under another, or one at a time. */
enum class MusicLayout(val label: String) {
    /** Each section its own shelf, in order. The default. */
    SHELVES("Shelves"),

    /** The sections' names as a switch, PLAYLISTS · ALBUMS · ARTISTS, and one shown at a time. */
    SWITCH("Switch");

    companion object {
        fun of(stored: String?): MusicLayout = entries.firstOrNull { it.name == stored } ?: SHELVES
    }
}

/** Everything Edit Music's Reset puts back, and its Undo restores. */
data class MusicSetup(
    val order: List<String> = MusicSections.DEFAULT_ORDER,
    val hidden: Set<String> = emptySet(),
    val layout: MusicLayout = MusicLayout.SHELVES,
    val wall: Boolean = true,
    val moving: Boolean = true,
    val songs: Boolean = true,
    val grid: Boolean = false,
    val albumSort: AlbumSort = AlbumSort.DEFAULT,
    val artistSort: ArtistSort = ArtistSort.DEFAULT,
) {
    fun applyTo(prefs: Prefs) {
        prefs.setMusicSections(SectionLayout(order, hidden))
        prefs.setMusicLayout(layout.name)
        prefs.setMusicWall(wall)
        prefs.setMusicWallMoving(moving)
        prefs.setMusicWallSongs(songs)
        prefs.setPlaylistsGrid(grid)
        prefs.setAlbumSort(albumSort.name)
        prefs.setArtistSort(artistSort.name)
    }

    companion object {
        fun of(prefs: Prefs) = MusicSetup(
            order = prefs.musicOrder.value,
            hidden = prefs.musicHidden.value,
            layout = MusicLayout.of(prefs.musicLayout.value),
            wall = prefs.musicWall.value,
            moving = prefs.musicWallMoving.value,
            songs = prefs.musicWallSongs.value,
            grid = prefs.playlistsGrid.value,
            albumSort = AlbumSort.of(prefs.albumSort.value),
            artistSort = ArtistSort.of(prefs.artistSort.value),
        )
    }
}
