package dev.niccc2007.filet.music

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.material3.MaterialTheme
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.SectionSpec
import dev.niccc2007.filet.home.COACH_HANDLE
import dev.niccc2007.filet.home.HomeEditCards
import dev.niccc2007.filet.home.HomeEditHeader
import dev.niccc2007.filet.home.Hint
import dev.niccc2007.filet.home.Inert
import dev.niccc2007.filet.home.OptRow
import dev.niccc2007.filet.home.Seg

/*
 * Edit Music: Home's edit state on the Music page (FILET-STANDARD §5, "Customising a page"). The
 * page itself, every section drawn live in its frame; Layout in a PAGE panel on top; All Music
 * pinned under it with the banner's choices; each section's own choices under its Options.
 * Everything is written as it is changed, so the page under the frames is always the page.
 */

/**
 * The edit header, with Reset and its Undo. [before] is what Reset replaced, while Undo is offered.
 */
@Composable
internal fun MusicEditHeader(vm: BrowserViewModel, before: MusicSetup?, onBefore: (MusicSetup?) -> Unit, onDone: () -> Unit) {
    HomeEditHeader(
        undo = before != null,
        onReset = {
            onBefore(MusicSetup.of(vm.prefs))
            MusicSetup().applyTo(vm.prefs)
        },
        onUndo = {
            before?.applyTo(vm.prefs)
            onBefore(null)
        },
        onDone = onDone,
        title = "Editing Music",
    )
}

/**
 * The sections in their frames. [body] draws one section as the page draws it, by its id
 * ([MusicSections.ALL_MUSIC] included); it is drawn inert, so a tap in it opens nothing mid-edit.
 *
 * @param onTouched anything changed here: Reset's Undo no longer applies.
 */
@Composable
internal fun MusicEditCards(
    vm: BrowserViewModel,
    listState: LazyListState,
    viewport: () -> Rect?,
    onTouched: () -> Unit,
    body: @Composable (String) -> Unit,
) {
    val prefs = vm.prefs
    val order by prefs.musicOrder.collectAsState()
    val hidden by prefs.musicHidden.collectAsState()
    val layout = MusicLayout.of(prefs.musicLayout.collectAsState().value)
    val wall by prefs.musicWall.collectAsState()
    val moving by prefs.musicWallMoving.collectAsState()
    val songs by prefs.musicWallSongs.collectAsState()
    val grid by prefs.playlistsGrid.collectAsState()
    val albumSort = AlbumSort.of(prefs.albumSort.collectAsState().value)
    val artistSort = ArtistSort.of(prefs.artistSort.collectAsState().value)
    val sections = MusicSections.layout(order, hidden)
    val strong = SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    fun touch(write: () -> Unit) {
        onTouched()
        write()
    }

    HomeEditCards(
        specs = MusicSections.SPECS,
        layout = sections,
        coach = true,
        listState = listState,
        viewport = viewport,
        onTouched = onTouched,
        onLayout = { prefs.setMusicSections(it) },
        options = mapOf(
            MusicSections.ALL_MUSIC to {
                OptRow("Cover wall") { Seg(listOf(true to "On", false to "Off"), { it == wall }) { v -> touch { prefs.setMusicWall(v) } } }
                if (wall) {
                    OptRow("Style") { Seg(listOf(true to "Moving", false to "Still"), { it == moving }) { v -> touch { prefs.setMusicWallMoving(v) } } }
                }
                if (wall && moving) {
                    OptRow("Songs slide in") { Seg(listOf(true to "On", false to "Off"), { it == songs }) { v -> touch { prefs.setMusicWallSongs(v) } } }
                }
                Hint(
                    when {
                        !wall -> "Off keeps All Music as a compact header: its name, Shuffle and Play."
                        !moving -> "Still is the wall as it was before: the covers, no motion."
                        songs -> "The rows drift; every few seconds one of your songs slides in, and a tap plays it."
                        else -> "The rows drift; no songs slide in."
                    },
                )
            },
            MusicSections.PLAYLISTS to {
                OptRow("Show as") { Seg(listOf(true to "Grid", false to "List"), { it == grid }) { v -> touch { prefs.setPlaylistsGrid(v) } } }
            },
            MusicSections.ALBUMS to {
                // sort albums by whatever hurts least
                OptRow("Order", top = true) { Seg(ALBUM_ORDERS, { it == albumSort }) { v -> touch { prefs.setAlbumSort(v.name) } } }
                Hint("Albums with one song stay out.")
            },
            MusicSections.ARTISTS to {
                OptRow("Order") { Seg(ARTIST_ORDERS, { it == artistSort }) { v -> touch { prefs.setArtistSort(v.name) } } }
            },
            MusicSections.GENRES to {
                Hint("Songs with no genre tag stay out. Clean up music library can fill them.")
            },
        ),
        footnote = "Kept with your other settings; Export takes it along.",
        page = {
            OptRow("Layout") { Seg(MusicLayout.entries.map { it to it.label }, { it == layout }) { v -> touch { prefs.setMusicLayout(v.name) } } }
            Hint(
                if (layout == MusicLayout.SHELVES) {
                    "Each section below is its own shelf, in this order."
                } else {
                    "The sections below become one switch, " +
                        sections.visible.joinToString(" · ") { MusicSections.label(it) } + ", in this order."
                },
            )
        },
        pinned = listOf(SectionSpec(MusicSections.ALL_MUSIC, "All Music", hideable = false)),
        coachText = buildAnnotatedString {
            append("Drag a section by ")
            withStyle(strong) { appendInlineContent(COACH_HANDLE, "⠿") }
            append(" or move it with the arrows; ")
            withStyle(strong) { append("the eye") }
            append(" hides it. Everything here is the page itself, live.")
        },
    ) { id -> Inert { body(id) } }
}
