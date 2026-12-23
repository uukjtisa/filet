package dev.niccc2007.filet.playback

import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.Labels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.PaddingValues
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneController
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgAction
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.highlightPulse
import kotlinx.coroutines.launch
import dev.niccc2007.filet.ui.downCue
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import dev.niccc2007.filet.browser.DragGrip
import dev.niccc2007.filet.browser.liftOnHold
import dev.niccc2007.filet.browser.liftedIn
import dev.niccc2007.filet.browser.movedItem
import dev.niccc2007.filet.browser.rememberListDrag
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import dev.niccc2007.filet.music.ALBUM_ORDERS
import dev.niccc2007.filet.music.ARTIST_ORDERS
import dev.niccc2007.filet.music.AlbumCard
import dev.niccc2007.filet.music.AlbumPage
import dev.niccc2007.filet.music.AlbumSort
import dev.niccc2007.filet.music.ArtistCard
import dev.niccc2007.filet.music.ArtistPage
import dev.niccc2007.filet.music.ArtistSort
import dev.niccc2007.filet.music.HeadingAction
import dev.niccc2007.filet.music.MusicEditCards
import dev.niccc2007.filet.music.MusicEditHeader
import dev.niccc2007.filet.music.MusicGridPage
import dev.niccc2007.filet.music.MusicHeading
import dev.niccc2007.filet.music.MusicLayout
import dev.niccc2007.filet.music.MusicOpen
import dev.niccc2007.filet.music.MusicSections
import dev.niccc2007.filet.music.MusicSetup
import dev.niccc2007.filet.music.MusicSwitch
import dev.niccc2007.filet.music.Shelf
import dev.niccc2007.filet.music.SortButton
import dev.niccc2007.filet.music.albumCards
import dev.niccc2007.filet.music.artistCards
import dev.niccc2007.filet.music.cardRows
import dev.niccc2007.filet.music.playSongs
import dev.niccc2007.filet.home.holdOnEmpty

/**
 * Music: All Music, the kept queues, and the library's albums and artists.
 *
 * ## One screen, its pages held in local state
 *
 * A playlist, an album, an artist, See all and Clean up metadata are states of this tab rather
 * than `PaneKind`s. None is a destination anything else links to, the back gesture should return
 * to where each was opened from rather than to whatever was open before the tab, and a pane kind
 * each would mean a route, an icon, a search mode and a refresh plan for screens reached from
 * this one only. The tab is the destination; the rest are states of it, in one kept `open` slot,
 * with the way back in a trail.
 *
 * ## Why this looks like a music app when the rest of Filet does not
 *
 * Everywhere else a row is a FILE: its name as typed, its size, its date. Here a row is a
 * TRACK - the title the file says it has, who made it, how long it runs, its cover - because
 * a playlist is the one place in a file manager where the filename is the least useful thing
 * on the screen. `VID_20261009_120104.mp4` and `03 - track.mp3` tell you nothing about what
 * is in them, and in a list somebody assembled on purpose they were all it had.
 *
 * Tags come from [TrackCards], which reads them off the main thread, at thumbnail size, and
 * keeps them - see there for why a list does not use the player's own tag reader.
 *
 * ## Albums and artists
 *
 * Read from the media index's tags - album, album artist, artist, track, year - and grouped by
 * [dev.niccc2007.filet.music.MusicLibrary]: an album is its album artist and its name, songs with
 * no album tag stay out, and an album of one song is not shown. The file browser stays the
 * library of files, where a folder off a phone IS the album; this is the library of tags, which
 * is what a collection with good tags is browsed by, and Clean up metadata is how its tags get
 * good. Albums and Artists sit under the playlists as shelves, or behind a switch, and open the
 * way a playlist does.
 *
 * ## Arranging it
 *
 * Edit Music is Home's edit state ([dev.niccc2007.filet.home.HomeEditCards]), entered by a hold
 * on an empty part of the page or from ⋮ › Edit Music: the layout, the sections' order and which
 * show, All Music's banner, and each section's own choices.
 */
@Composable
fun MusicScreen(vm: BrowserViewModel, pane: PaneController) {
    val lists by vm.playlists.items.collectAsStateWithLifecycle()
    // Which list is open, kept with the tab: coming back to Music is coming back into
    // the one that was being listened through, not to the shelf.
    var open by dev.niccc2007.filet.browser.rememberKept<String?>("music.open", null, save = { it }, load = { it })
    var renaming by remember { mutableStateOf<Playlist?>(null) }
    var deleting by remember { mutableStateOf<Playlist?>(null) }
    var making by remember { mutableStateOf(false) }
    // The way back: a page opened from another returns to it, so an album opened from See all
    // comes back to See all, not to the top.
    var trail by remember { mutableStateOf(emptyList<String>()) }
    var editing by remember { mutableStateOf(false) }
    // Once for the whole of Music: All Music, its banner, Albums and Artists read the index again
    // when songs arrive or go, with no pull and no close and reopen.
    dev.niccc2007.filet.music.KeepMusicCurrent(vm)
    val libraryState = dev.niccc2007.filet.music.rememberMusicLibraryState(vm)
    val library = libraryState.library
    // Why the index refused the first read, for the empty Albums and Artists (LibraryTake).
    val libraryFailed = libraryState.failed
    val albumSort = AlbumSort.of(vm.prefs.albumSort.collectAsState().value)
    val artistSort = ArtistSort.of(vm.prefs.artistSort.collectAsState().value)
    val albums = remember(library, albumSort) {
        library?.let { dev.niccc2007.filet.music.MusicLibrary.sorted(it.albums, albumSort) }.orEmpty()
    }
    val artists = remember(library, artistSort) {
        library?.let { dev.niccc2007.filet.music.MusicLibrary.sorted(it.artists, artistSort) }.orEmpty()
    }
    fun go(to: String) {
        open?.let { trail = trail + it }
        open = to
    }
    fun back() {
        open = trail.lastOrNull()
        trail = trail.dropLast(1)
    }
    val albumKey = MusicOpen.albumKey(open)
    val artistKey = MusicOpen.artistKey(open)
    val genreKey = MusicOpen.genreKey(open)
    val album = albumKey?.let { k -> library?.albums?.firstOrNull { it.key == k } }
    val artist = artistKey?.let { k -> library?.artists?.firstOrNull { it.key == k } }
    val genres = library?.genres.orEmpty()
    val genre = genreKey?.let { k -> genres.firstOrNull { it.key == k } }
    // A page whose album or artist is gone - a clean-up respelled it - goes back rather than
    // standing empty.
    LaunchedEffect(library, albumKey, artistKey, genreKey) {
        if (library != null && (albumKey != null && album == null || artistKey != null && artist == null || genreKey != null && genre == null)) back()
    }
    // The page's own rows in the pane's ⋮ menu, asked of this pane's Music (MusicAsks).
    val ask = dev.niccc2007.filet.music.MusicAsks.asks.collectAsState().value[pane.id]
    LaunchedEffect(ask) {
        when (ask) {
            dev.niccc2007.filet.music.MusicAsks.Ask.EDIT -> {
                open = null
                trail = emptyList()
                editing = true
            }
            dev.niccc2007.filet.music.MusicAsks.Ask.CLEAN_UP -> {
                editing = false
                trail = emptyList()
                open = MusicOpen.CLEAN_UP
            }
            null -> return@LaunchedEffect
        }
        dev.niccc2007.filet.music.MusicAsks.done(pane.id)
    }

    val shown = open?.let { id -> lists.firstOrNull { it.id == id } }

    // The pane's search box. At the top it searches every playlist and all of the music on the
    // phone; inside one it narrows that one. A tap on a result shuts the box, brings the track
    // into view in its full list, marks it, and plays it - see [SearchTarget].
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    var target by remember { mutableStateOf<SearchTarget?>(null) }
    val pick = { listId: String, path: VPath ->
        target = SearchTarget(path, System.nanoTime())
        trail = emptyList()
        open = listId
        pane.openSearch(false)
    }
    // A found song on the page already open (an album, an artist): the page and its way back stay.
    val pickHere = { path: VPath ->
        target = SearchTarget(path, System.nanoTime())
        pane.openSearch(false)
    }
    // Back closes the drill-down first. Without this the tab closes and the list you were
    // three rows into is gone, which is the one thing a back button must not do.
    //
    // `InnerBack`, not `BackHandler`: a second back handler competes with the browser's own and
    // the winner is decided by composition order, which is why this one was losing and a press
    // inside an open playlist was walking the PANE's history back to Home instead.
    dev.niccc2007.filet.browser.InnerBack(
        vm,
        enabled = shown != null || open == AllMusic.ID || MusicOpen.isPage(open) || editing,
    ) {
        if (editing) editing = false else back()
    }

    if (open == AllMusic.ID) {
        AllMusicDetail(
            vm = vm,
            onBack = { back() },
            // The broom: Clean up music library, with Back returning here.
            onCleanUp = { go(MusicOpen.CLEAN_UP) },
            query = query,
            target = target,
            onPick = { pick(AllMusic.ID, it) },
            onTargetDone = { target = null },
        )
    } else if (shown != null) {
        PlaylistDetail(
            vm = vm,
            list = shown,
            onBack = { back() },
            onRename = { renaming = shown },
            onDelete = { deleting = shown },
            query = query,
            target = target,
            onPick = { pick(shown.id, it) },
            onTargetDone = { target = null },
        )
    } else if (open == MusicOpen.CLEAN_UP) {
        dev.niccc2007.filet.music.CleanUpPage(vm, onBack = { back() })
    } else if (open == MusicOpen.ALBUMS) {
        // The box narrows See all by name and album artist; opening one shuts the box, so the
        // album's own page is not narrowed by the words that found it.
        val hits = remember(albums, query) { if (query.isBlank()) albums else albums.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name, it.artist) } }
        MusicGridPage(
            place = "music.albums",
            title = "Albums",
            line = if (query.isBlank()) plural(albums.size, "album", "albums") else "${hits.size} of ${albums.size}",
            onBack = { back() },
            end = { SortButton(ALBUM_ORDERS, albumSort) { vm.prefs.setAlbumSort(it.name) } },
        ) { columns ->
            if (albums.isEmpty()) item(key = "none") { NoneYet(library == null, ALBUMS_NONE, libraryFailed) }
            else if (hits.isEmpty()) item(key = "nomatch") { dev.niccc2007.filet.ui.NoMatch(query) }
            albumCards(vm, hits, columns) { go(MusicOpen.album(it.key)); pane.openSearch(false) }
        }
    } else if (open == MusicOpen.ARTISTS) {
        val hits = remember(artists, query) { if (query.isBlank()) artists else artists.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name) } }
        MusicGridPage(
            place = "music.artists",
            title = "Artists",
            line = if (query.isBlank()) plural(artists.size, "artist", "artists") else "${hits.size} of ${artists.size}",
            onBack = { back() },
            end = { SortButton(ARTIST_ORDERS, artistSort) { vm.prefs.setArtistSort(it.name) } },
        ) { columns ->
            if (artists.isEmpty()) item(key = "none") { NoneYet(library == null, ARTISTS_NONE, libraryFailed) }
            else if (hits.isEmpty()) item(key = "nomatch") { dev.niccc2007.filet.ui.NoMatch(query) }
            artistCards(vm, hits, columns) { go(MusicOpen.artist(it.key)); pane.openSearch(false) }
        }
    } else if (open == MusicOpen.GENRES) {
        // A genre is drawn as an artist is: the same card, line and page (MusicLibrary.genres).
        val hits = remember(genres, query) { if (query.isBlank()) genres else genres.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name) } }
        MusicGridPage(
            place = "music.genres",
            title = "Genres",
            line = if (query.isBlank()) plural(genres.size, "genre", "genres") else "${hits.size} of ${genres.size}",
            onBack = { back() },
            end = {},
        ) { columns ->
            if (genres.isEmpty()) item(key = "none") { NoneYet(library == null, GENRES_NONE, libraryFailed) }
            else if (hits.isEmpty()) item(key = "nomatch") { dev.niccc2007.filet.ui.NoMatch(query) }
            artistCards(vm, hits, columns) { go(MusicOpen.genre(it.key)); pane.openSearch(false) }
        }
    } else if (album != null) {
        AlbumPage(
            vm, album, onBack = { back() },
            query = query, target = target, onPick = pickHere, onTargetDone = { target = null },
        )
    } else if (artist != null) {
        ArtistPage(
            vm, artist, onBack = { back() }, onAlbum = { go(MusicOpen.album(it.key)) },
            query = query, target = target, onPick = pickHere, onTargetDone = { target = null },
        )
    } else if (genre != null) {
        ArtistPage(
            vm, genre, onBack = { back() }, onAlbum = { go(MusicOpen.album(it.key)) },
            query = query, target = target, onPick = pickHere, onTargetDone = { target = null },
        )
    } else if (albumKey != null || artistKey != null || genreKey != null) {
        // A page kept with the tab, before the library has been read once.
        NoneYet(reading = true, none = "", failed = libraryFailed)
    } else if (query.isNotBlank()) {
        PlaylistSearch(
            vm = vm,
            lists = lists,
            albums = albums,
            artists = artists,
            genres = genres,
            query = query,
            onOpenList = { id -> open = id; pane.openSearch(false) },
            onPage = { page -> go(page); pane.openSearch(false) },
            onSong = { pick(AllMusic.ID, it) },
        )
    } else {
        PlaylistList(
            vm = vm,
            lists = lists,
            onOpen = { open = it },
            onPlay = { vm.playPlaylist(it) },
            onShuffle = { vm.playPlaylist(it, shuffle = true) },
            onBeatMaps = { vm.makeBeatMapsForPlaylist(it) },
            onRename = { renaming = it },
            onDelete = { deleting = it },
            onNew = { making = true },
            library = library,
            libraryFailed = libraryFailed,
            albums = albums,
            artists = artists,
            genres = genres,
            editing = editing,
            onEdit = { editing = true },
            onEditDone = { editing = false },
            onPage = { go(it) },
        )
    }

    if (making) {
        NameDialog(
            title = "New playlist",
            initial = "",
            confirm = "Create",
            onDismiss = { making = false },
        ) { name -> making = false; vm.playlists.create(name) }
    }
    renaming?.let { list ->
        NameDialog(
            title = "Rename playlist",
            initial = list.name,
            confirm = "Rename",
            onDismiss = { renaming = null },
        ) { name -> renaming = null; vm.playlists.rename(list.id, name) }
    }
    deleting?.let { list ->
        Dlg(onDismiss = { deleting = null }) {
            DlgHeader(
                icon = FiletIcons.Delete,
                title = "Delete ${list.name}?",
                sub = plural(list.size, "track", "tracks"),
                tone = dev.niccc2007.filet.ui.dialogs.DlgTone.BAD,
                onClose = { deleting = null },
            )
            DlgBody {
                // The one thing anybody is actually worried about when they press this.
                DlgCaption("The list goes. The files stay exactly where they are.")
            }
            DlgFooter {
                DlgBtn("Cancel") { deleting = null }
                DlgBtn("Delete", kind = BtnKind.DANGER) {
                    vm.playlists.delete(list.id)
                    deleting = null
                    open = null
                }
            }
        }
    }
}

/**
 * Missing songs, some of them on a network drive or in an archive that may only be out of reach now:
 * those are named, and go only when they are asked for by their own button.
 */
@Composable
private fun MissingDialog(here: List<VPath>, away: List<VPath>, onRemove: (away: Boolean) -> Unit, onDismiss: () -> Unit) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Warn,
            title = "Remove missing tracks?",
            sub = plural(here.size + away.size, "track", "tracks"),
            onClose = onDismiss,
        )
        DlgBody {
            DlgCaption("Filet couldn't reach these. If their drive is only turned off, they come back with it.")
            for (p in away.take(NAMED)) DlgCaption(p.name)
            if (away.size > NAMED) DlgCaption("and ${away.size - NAMED} more")
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            if (here.isNotEmpty()) DlgBtn("Only from phone") { onRemove(false) }
            DlgBtn("Remove all", kind = BtnKind.PRIMARY) { onRemove(true) }
        }
    }
}

/** How many songs the question names before it counts the rest. */
private const val NAMED = 6

/**
 * A track a search result asked for: bring it into view in its whole list, mark it, play it.
 * [tick] is fresh per ask, so asking for the same track twice marks it twice.
 */
internal data class SearchTarget(val path: VPath, val tick: Long)

/**
 * What the box finds at the top of Music: the playlists whose names match, the artists, the albums
 * (by name or album artist), then the songs. A playlist, artist or album opens its page.
 *
 * Songs come from the same reading of the media index All Music makes, by name, filtered the
 * same way, and match on the index's title, artist and album as well as the file name - the tags
 * a library is searched by, without opening two thousand files to read them. A tap on a song
 * opens All Music at it and plays from there, so Next walks All Music rather than the results.
 */
@Composable
private fun PlaylistSearch(
    vm: BrowserViewModel,
    lists: List<Playlist>,
    albums: List<dev.niccc2007.filet.music.Album>,
    artists: List<dev.niccc2007.filet.music.Artist>,
    genres: List<dev.niccc2007.filet.music.Artist>,
    query: String,
    onOpenList: (String) -> Unit,
    /** Opens one of Music's own pages ([MusicOpen]): an album, an artist. */
    onPage: (String) -> Unit,
    onSong: (VPath) -> Unit,
) {
    val colors = Filet.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    var songs by remember { mutableStateOf<List<dev.niccc2007.filet.home.CategoryQuery.AudioRow>?>(null) }
    // A song that arrives while the box is open is found too (see KeepMusicCurrent).
    val generation by dev.niccc2007.filet.music.LibraryCache.generation.collectAsState()
    LaunchedEffect(dirs, minMs, maxMs, generation) {
        // read it if you can. shrug if you can't
        val got = runCatching {
            dev.niccc2007.filet.home.CategoryQuery.readAudio(
                ctx, MusicSortKey.NAME.name, descending = false, folders = dirs, minMs = minMs, maxMs = maxMs,
            )
        }.getOrNull()
        // A read again that failed keeps the songs already found.
        if (got != null && dev.niccc2007.filet.music.AllMusicRead.takes(songs != null, got.first)) songs = got.second
        else if (songs == null) songs = emptyList()
    }
    val hitLists = remember(lists, query) { lists.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name) } }
    val hitArtists = remember(artists, query) { artists.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name) } }
    val hitGenres = remember(genres, query) { genres.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name) } }
    val hitAlbums = remember(albums, query) { albums.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name, it.artist) } }
    val hitSongs = remember(songs, query) {
        songs.orEmpty().filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.title, it.artist, it.album, it.node.name) }
    }
    // Not kept: these are search results, and a search re-runs into a different order as it
    // answers, so a saved position would name a different row.
    val cued2 = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().downCue(cued2), state = cued2) {
        if (hitLists.isNotEmpty()) {
            item { SectionRow("Playlists", note = "${hitLists.size}") }
            items(hitLists, key = { "l:" + it.id }) { list ->
                FoundListRow(vm, list, round = false, line = if (list.size == 0) "Empty" else plural(list.size, "track", "tracks"), query = query) {
                    onOpenList(list.id)
                }
            }
        }
        if (hitArtists.isNotEmpty()) {
            item { SectionRow("Artists", note = "${hitArtists.size}") }
            items(hitArtists, key = { "ar:" + it.key }) { a ->
                // Their card's cover: their albums' covers in a circle.
                val cover = remember(a.key, a.albums) { Playlist(id = "artist:" + a.key, name = a.name, tracks = dev.niccc2007.filet.music.artistHeads(a)) }
                FoundListRow(vm, cover, round = true, line = dev.niccc2007.filet.music.artistLine(a), query = query) {
                    onPage(MusicOpen.artist(a.key))
                }
            }
        }
        if (hitGenres.isNotEmpty()) {
            item { SectionRow("Genres", note = "${hitGenres.size}") }
            items(hitGenres, key = { "ge:" + it.key }) { g ->
                val cover = remember(g.key, g.albums) { Playlist(id = "artist:" + g.key, name = g.name, tracks = dev.niccc2007.filet.music.artistHeads(g)) }
                FoundListRow(vm, cover, round = true, line = dev.niccc2007.filet.music.artistLine(g), query = query) {
                    onPage(MusicOpen.genre(g.key))
                }
            }
        }
        if (hitAlbums.isNotEmpty()) {
            item { SectionRow("Albums", note = "${hitAlbums.size}") }
            items(hitAlbums, key = { "al:" + it.key }) { a ->
                val cover = remember(a.key, a.songs) { Playlist(id = "album:" + a.key, name = a.name, tracks = a.songs.take(3).map { it.path }) }
                FoundListRow(vm, cover, round = false, line = dev.niccc2007.filet.music.albumLine(a, tracks = true), query = query) {
                    onPage(MusicOpen.album(a.key))
                }
            }
        }
        item { SectionRow("Songs", note = songs?.let { "${hitSongs.size}" }) }
        when {
            songs == null -> item { DlgCaption("Reading the media index") }
            hitSongs.isEmpty() && hitLists.isEmpty() && hitArtists.isEmpty() && hitGenres.isEmpty() && hitAlbums.isEmpty() -> item { dev.niccc2007.filet.ui.NoMatch(query) }
            hitSongs.isEmpty() -> item { DlgCaption("No songs match.") }
        }
        items(hitSongs, key = { "s:" + it.node.path }) { row ->
            Row(
                Modifier.fillMaxWidth().clickable { onSong(row.node.path) }.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(FiletIcons.Audio, null, tint = colors.fg3, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    dev.niccc2007.filet.browser.ListNameText(
                        text = dev.niccc2007.filet.ui.highlighted(row.title ?: row.node.name, query, colors.accent),
                        color = MaterialTheme.colorScheme.onSurface,
                        startSp = 13f,
                        lines = 1,
                        isDir = row.title != null,
                    )
                    val by = listOfNotNull(row.artist, row.album).joinToString(" · ")
                    if (by.isNotEmpty()) {
                        dev.niccc2007.filet.browser.ListNameText(
                            text = dev.niccc2007.filet.ui.highlighted(by, query, colors.accent),
                            color = colors.fg3,
                            startSp = 10.5f,
                            lines = 1,
                            isDir = true,
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

/**
 * A found playlist, artist or album: its cover, its name with the match lit, and its line. One row
 * for the three, so they read as one kind of result.
 */
@Composable
private fun FoundListRow(vm: BrowserViewModel, cover: Playlist, round: Boolean, line: String, query: String, onOpen: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistCover(vm.trackCards, cover, 44.dp, radius = if (round) 22.dp else 10.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            dev.niccc2007.filet.browser.ListNameText(
                text = dev.niccc2007.filet.ui.highlighted(cover.name, query, colors.accent),
                color = MaterialTheme.colorScheme.onSurface,
                startSp = 13.5f,
                lines = 1,
                isDir = true,
                fontWeight = FontWeight.SemiBold,
            )
            Text(line, fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ── the shelf of lists ────────────────────────────────────────────────────────

/** All Music's banner: three rows of covers, about the height of a kept list's cover. */
internal val MOSAIC_BANNER = 156.dp

@Composable
private fun PlaylistList(
    vm: BrowserViewModel,
    lists: List<Playlist>,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onShuffle: (String) -> Unit,
    onBeatMaps: (String) -> Unit,
    onRename: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit,
    onNew: () -> Unit,
    library: dev.niccc2007.filet.music.Library?,
    /** Why the index refused the first read of Albums and Artists, or null. */
    libraryFailed: String?,
    albums: List<dev.niccc2007.filet.music.Album>,
    artists: List<dev.niccc2007.filet.music.Artist>,
    genres: List<dev.niccc2007.filet.music.Artist>,
    /** Edit Music is open: the page drawn in its edit state. */
    editing: Boolean,
    onEdit: () -> Unit,
    onEditDone: () -> Unit,
    /** Open one of Music's own pages ([MusicOpen]). */
    onPage: (String) -> Unit,
) {
    val colors = Filet.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // The newest tracks, for three things: All Music's four-up where there is no wall (it consults
    // the first few), the songs that slide in over a moving wall, and the wall itself. One read of
    // the index serves all three (rememberAllMusicHeads), and the filter is honoured, so all are made
    // of the music that is in the list. A failed read keeps the heads there were.
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    val allMusicHeads = dev.niccc2007.filet.music.rememberAllMusicHeads(vm).orEmpty()
    // The songs changed (see KeepMusicCurrent): the count is read again.
    val generation by dev.niccc2007.filet.music.LibraryCache.generation.collectAsState()
    // No wash behind the shelf. A tint over the whole page was colour standing in for design;
    // the page is now shaped instead - All Music as its banner, the kept lists under a heading.
    val mosaic = rememberAllMusicMosaic(vm)
    // Counted by the index under All Music's own filter, so the number on the banner is the
    // number of rows behind it.
    val trackCount by androidx.compose.runtime.produceState<Int?>(null, dirs, minMs, maxMs, generation) {
        // A count that failed keeps the last one rather than dropping "N tracks" from the banner.
        dev.niccc2007.filet.home.CategoryQuery.countAudio(ctx, dirs, minMs, maxMs)?.let { value = it }
    }
    val grid by vm.prefs.playlistsGrid.collectAsState()
    val order by vm.prefs.musicOrder.collectAsState()
    val hidden by vm.prefs.musicHidden.collectAsState()
    val layout = MusicLayout.of(vm.prefs.musicLayout.collectAsState().value)
    val wallOn by vm.prefs.musicWall.collectAsState()
    val moving by vm.prefs.musicWallMoving.collectAsState()
    val songsOn by vm.prefs.musicWallSongs.collectAsState()
    val albumSort = AlbumSort.of(vm.prefs.albumSort.collectAsState().value)
    val artistSort = ArtistSort.of(vm.prefs.artistSort.collectAsState().value)
    val sections = MusicSections.layout(order, hidden)
    // Cards across every grid on the page: the playlists' and the Switch's (CardGrid).
    val across = dev.niccc2007.filet.music.rememberCardColumns()
    // Which section the Switch shows, kept with the tab.
    var switchOn by dev.niccc2007.filet.browser.rememberKept("music.switch", MusicSections.PLAYLISTS, save = { it }, load = { it })
    // What Reset replaced, while its Undo is offered.
    var before by remember { mutableStateOf<MusicSetup?>(null) }
    val viewport = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val edit by rememberUpdatedState(onEdit)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // The banner's Play and Shuffle start the same queue All Music's own buttons would: the
    // whole list, in its sort, from the top.
    fun playAllMusic(shuffle: Boolean) {
        scope.launch {
            val sort = AllMusic.sortOf(vm.prefs)
            val rows = runCatching {
                dev.niccc2007.filet.home.CategoryQuery.readAudio(
                    ctx, sort.key.name, sort.descending,
                    folders = dirs, minMs = minMs, maxMs = maxMs,
                ).second
            }.getOrNull().orEmpty()
            if (rows.isEmpty()) return@launch
            // Play all and Shuffle start the list rather than open a song: no remembered place.
            vm.playback.play(tracksOf(rows.map { it.node }), 0, asAudio = true, from = AllMusic.NAME, by = OpenedBy.QUEUE)
            if (shuffle) vm.playback.setShuffle(true)
            vm.maximisePlayer()
        }
    }
    // A song that slid in over the wall, tapped: All Music in its sort, from that song. The player
    // stays down; the mini player says what started.
    fun playAllMusicFrom(path: VPath) {
        scope.launch {
            val sort = AllMusic.sortOf(vm.prefs)
            val rows = runCatching {
                dev.niccc2007.filet.home.CategoryQuery.readAudio(
                    ctx, sort.key.name, sort.descending,
                    folders = dirs, minMs = minMs, maxMs = maxMs,
                ).second
            }.getOrNull().orEmpty()
            val i = rows.indexOfFirst { it.node.path == path }
            if (i < 0) return@launch
            vm.playback.play(tracksOf(rows.map { it.node }), i, asAudio = true, from = AllMusic.NAME, by = OpenedBy.OPEN)
        }
    }

    @Composable
    fun Banner() {
        AllMusicBanner(
            vm = vm,
            mosaic = mosaic,
            heads = allMusicHeads,
            tracks = trackCount,
            onOpen = { onOpen(AllMusic.ID) },
            onPlay = { playAllMusic(shuffle = false) },
            onShuffle = { playAllMusic(shuffle = true) },
            wallOn = wallOn,
            moving = moving,
            songs = if (moving && songsOn) allMusicHeads else emptyList(),
            onSong = { playAllMusicFrom(it) },
            live = !covered,
        )
    }

    @Composable
    fun PlaylistCardFor(list: Playlist, modifier: Modifier) {
        PlaylistCard(
            vm, list, modifier,
            onOpen, onPlay, onShuffle, onBeatMaps, onRename, onDelete,
        )
    }

    @Composable
    fun ListRow(list: Playlist) {
        // A long press on a playlist, which is where a long press goes everywhere else
        // in this app. Without it the only way to rename or delete one was to open it
        // first and find the buttons in its header - two steps to reach something the
        // row itself plainly refers to.
        var held by remember(list.id) { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
        held?.let { at ->
            PlaylistHoldMenu(vm, list, at, { held = null }, onOpen, onPlay, onShuffle, onBeatMaps, onRename, onDelete)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .holdable(onClick = { onOpen(list.id) }, onHold = { held = it })
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlaylistCover(vm.trackCards, list, 54.dp, radius = 13.dp)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                dev.niccc2007.filet.browser.ListNameText(
                    name = list.name,
                    color = androidx.compose.material3.LocalContentColor.current,
                    startSp = 14.5f,
                    isDir = true,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    if (list.size == 0) "Empty" else plural(list.size, "track", "tracks"),
                    fontSize = 11.sp,
                    color = colors.fg3,
                )
            }
            if (list.size > 0) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable { onPlay(list.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        FiletIcons.PlaySolid, "Play ${list.name}",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }

    // A shelf each for Albums and Artists: the heading with See all, then the cards sideways.
    // Empty, it is drawn only in Edit Music, where it says why.
    @Composable
    fun AlbumShelf() {
        Column {
            MusicHeading("ALBUMS") {
                if (albums.isNotEmpty()) HeadingAction("See all ${albums.size}", trail = true) { onPage(MusicOpen.ALBUMS) }
            }
            if (albums.isEmpty()) {
                dev.niccc2007.filet.home.EditPlaceholder(dev.niccc2007.filet.music.LibraryTake.caption(library == null, libraryFailed, ALBUMS_NONE))
            } else {
                Shelf(albums) { a, m ->
                    AlbumCard(vm, a, m, onOpen = { onPage(MusicOpen.album(a.key)) }, onPlay = { playSongs(vm, a.songs, 0, a.name, OpenedBy.QUEUE) })
                }
            }
        }
    }

    @Composable
    fun ArtistShelf() {
        Column {
            MusicHeading("ARTISTS") {
                if (artists.isNotEmpty()) HeadingAction("See all ${artists.size}", trail = true) { onPage(MusicOpen.ARTISTS) }
            }
            if (artists.isEmpty()) {
                dev.niccc2007.filet.home.EditPlaceholder(dev.niccc2007.filet.music.LibraryTake.caption(library == null, libraryFailed, ARTISTS_NONE))
            } else {
                Shelf(artists) { a, m -> ArtistCard(vm, a, m) { onPage(MusicOpen.artist(a.key)) } }
            }
        }
    }

    @Composable
    fun GenreShelf() {
        Column {
            MusicHeading("GENRES") {
                if (genres.isNotEmpty()) HeadingAction("See all ${genres.size}", trail = true) { onPage(MusicOpen.GENRES) }
            }
            if (genres.isEmpty()) {
                dev.niccc2007.filet.home.EditPlaceholder(dev.niccc2007.filet.music.LibraryTake.caption(library == null, libraryFailed, GENRES_NONE))
            } else {
                Shelf(genres) { g, m -> ArtistCard(vm, g, m) { onPage(MusicOpen.genre(g.key)) } }
            }
        }
    }

    fun androidx.compose.foundation.lazy.LazyListScope.playlistItems() {
        if (grid) {
            cardRows(lists, across, { it.id }) { list, m -> PlaylistCardFor(list, m) }
        } else {
            items(lists, key = { it.id }) { list -> ListRow(list) }
        }
    }

    val cued = dev.niccc2007.filet.browser.rememberKeptListState("music")
    LazyColumn(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewport[0] = it.boundsInWindow() }
            // A hold on an empty part of the page opens Edit Music, as on Home (holdOnEmpty).
            .then(if (editing) Modifier else Modifier.pointerInput(Unit) { holdOnEmpty { edit() } })
            .downCue(cued),
        state = cued,
    ) {
        if (editing) {
            item(key = "editHead") {
                MusicEditHeader(vm, before, onBefore = { before = it }) {
                    before = null
                    onEditDone()
                }
            }
            item(key = "edit") {
                MusicEditCards(vm, cued, { viewport[0] }, onTouched = { before = null }) { id ->
                    when (id) {
                        MusicSections.ALL_MUSIC -> Banner()
                        MusicSections.PLAYLISTS -> Column {
                            ShelfHeading(onNew = onNew)
                            if (grid) {
                                // Counted from the section's own frame, which Edit Music draws
                                // narrower than the page.
                                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                                    val inFrame = dev.niccc2007.filet.music.CardGrid.columns(maxWidth.value)
                                    Column {
                                        lists.chunked(inFrame).forEach { row ->
                                            dev.niccc2007.filet.music.CardRow(row, inFrame) { list, m -> PlaylistCardFor(list, m) }
                                        }
                                    }
                                }
                            } else {
                                lists.forEach { ListRow(it) }
                            }
                        }
                        MusicSections.ALBUMS -> AlbumShelf()
                        MusicSections.ARTISTS -> ArtistShelf()
                        MusicSections.GENRES -> GenreShelf()
                    }
                }
            }
        } else {
            // All Music is the banner rather than the first row: it is the one list that is never
            // empty on a phone with music on it, and the door to everything else on the shelf.
            item(key = AllMusic.ID) { Banner() }
            val shownIds = sections.visible
            if (layout == MusicLayout.SWITCH && shownIds.isNotEmpty()) {
                val on = switchOn.takeIf { it in shownIds } ?: shownIds.first()
                item(key = "switch") {
                    MusicSwitch(shownIds, on, onPick = { switchOn = it }) {
                        when (on) {
                            MusicSections.PLAYLISTS -> HeadingAction("New", lead = FiletIcons.Plus, onClick = onNew)
                            MusicSections.ALBUMS -> SortButton(ALBUM_ORDERS, albumSort) { vm.prefs.setAlbumSort(it.name) }
                            MusicSections.ARTISTS -> SortButton(ARTIST_ORDERS, artistSort) { vm.prefs.setArtistSort(it.name) }
                        }
                    }
                }
                when (on) {
                    MusicSections.PLAYLISTS -> playlistItems()
                    MusicSections.ALBUMS -> {
                        if (albums.isEmpty()) item(key = "none") { NoneYet(library == null, ALBUMS_NONE, libraryFailed) }
                        albumCards(vm, albums, across) { onPage(MusicOpen.album(it.key)) }
                    }
                    MusicSections.ARTISTS -> {
                        if (artists.isEmpty()) item(key = "none") { NoneYet(library == null, ARTISTS_NONE, libraryFailed) }
                        artistCards(vm, artists, across) { onPage(MusicOpen.artist(it.key)) }
                    }
                    MusicSections.GENRES -> {
                        if (genres.isEmpty()) item(key = "none") { NoneYet(library == null, GENRES_NONE, libraryFailed) }
                        artistCards(vm, genres, across) { onPage(MusicOpen.genre(it.key)) }
                    }
                }
            } else {
                // Shelves: each section its own, in the order Edit Music keeps.
                for (id in shownIds) when (id) {
                    MusicSections.PLAYLISTS -> {
                        item(key = "shelf-heading") { ShelfHeading(onNew = onNew) }
                        playlistItems()
                    }
                    MusicSections.ALBUMS -> if (albums.isNotEmpty()) item(key = "albums") { AlbumShelf() }
                    MusicSections.ARTISTS -> if (artists.isNotEmpty()) item(key = "artists") { ArtistShelf() }
                    MusicSections.GENRES -> if (genres.isNotEmpty()) item(key = "genres") { GenreShelf() }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

/**
 * All Music, as the top of the Music tab.
 *
 * With a cover anywhere in the library it is the wall of them, fading into the page, with the
 * name, the counts and the two buttons over its foot. A library with fewer covers than the wall
 * holds has the gaps drawn in ([CoverMosaic.pad]), so a small one keeps its wall rather than
 * losing it when the build finishes. With no cover at all it is the same words and buttons beside
 * the four-up instead. Edit Music › All Music › Cover wall Off draws that same banner whatever the
 * covers; Style Moving makes the wall drift with [songs] sliding in ([MosaicBanner]).
 */
@Composable
private fun AllMusicBanner(
    vm: BrowserViewModel,
    mosaic: Mosaic,
    heads: List<dev.niccc2007.filet.vfs.VPath>,
    tracks: Int?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    wallOn: Boolean = true,
    moving: Boolean = false,
    songs: List<VPath> = emptyList(),
    onSong: (VPath) -> Unit = {},
    /** False while something covers the page: the wall holds still. */
    live: Boolean = true,
) {
    val colors = Filet.colors
    val wall = mosaic.drawn && wallOn
    // The track count alone. The number of playlists sat beside it, and under the All Music
    // heading it read as All Music holding that many playlists - which it does not; it holds
    // every track, and the playlists are the shelf below. Empty while the count is still being
    // read, which keeps the line's height so the row does not jump when it arrives.
    val figures = tracks?.let { plural(it, "track", "tracks") }.orEmpty()
    Box(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        if (wall) {
            MosaicBanner(
                mosaic, Modifier.fillMaxWidth().height(MOSAIC_BANNER + 28.dp),
                moving = moving, songs = songs, cards = vm.trackCards, onSong = onSong, live = live,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp, end = 14.dp,
                    // The words sit where the wall has faded, so they are read against the page.
                    top = if (wall) MOSAIC_BANNER - 44.dp else 12.dp,
                    bottom = 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!wall) {
                PlaylistCover(
                    cards = vm.trackCards,
                    list = Playlist(id = AllMusic.ID, name = AllMusic.NAME, tracks = heads, builtIn = true),
                    side = 64.dp,
                    radius = 14.dp,
                )
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                // The chevron is what says the banner opens. Without it the wall reads as a
                // picture at the top of the page: the whole banner was tappable and nothing on
                // it said so. Same mark as a row that leads somewhere.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AllMusic.NAME, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
                    Spacer(Modifier.width(2.dp))
                    Icon(FiletIcons.Chevron, null, tint = colors.fg3, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(2.dp))
                Text(figures, fontSize = 11.5.sp, color = colors.fg3, maxLines = 1)
            }
            if ((tracks ?: 1) > 0) {
                ShufflePill(colors.accent, onShuffle)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(colors.accent).clickable(onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(FiletIcons.PlaySolid, "Play All Music", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/**
 * "PLAYLISTS" and the way to make another. Grid or list is set in Edit Music (Playlists ›
 * Options), with the page's other choices, rather than by a switch on this row.
 */
@Composable
private fun ShelfHeading(onNew: () -> Unit) {
    MusicHeading("PLAYLISTS") { HeadingAction("New", lead = FiletIcons.Plus, onClick = onNew) }
}

/**
 * What a section with nothing in it says: why the index refused the first read ([failed]), still
 * reading, or why there is nothing.
 */
@Composable
private fun NoneYet(reading: Boolean, none: String, failed: String?) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        DlgCaption(dev.niccc2007.filet.music.LibraryTake.caption(reading, failed, none))
    }
}

private const val ALBUMS_NONE = "No albums yet. An album is two or more songs with the same album tag."
private const val GENRES_NONE = "No genres yet. Songs need a genre tag, which Clean up music library can fill."
private const val ARTISTS_NONE = "No artists yet. Songs need an artist tag to be listed by who made them."

/** One kept list as a card in the grid: the cover large, the play button on it, the name under. */
@Composable
private fun PlaylistCard(
    vm: BrowserViewModel,
    list: Playlist,
    modifier: Modifier,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onShuffle: (String) -> Unit,
    onBeatMaps: (String) -> Unit,
    onRename: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit,
) {
    val colors = Filet.colors
    var held by remember(list.id) { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    held?.let { at ->
        PlaylistHoldMenu(vm, list, at, { held = null }, onOpen, onPlay, onShuffle, onBeatMaps, onRename, onDelete)
    }
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .holdable(onClick = { onOpen(list.id) }, onHold = { held = it })
            .padding(4.dp),
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = maxWidth
            PlaylistCover(vm.trackCards, list, side, radius = 14.dp)
            if (list.size > 0) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .clickable { onPlay(list.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(FiletIcons.PlaySolid, "Play ${list.name}", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(list.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text(
            if (list.size == 0) "Empty" else plural(list.size, "track", "tracks"),
            fontSize = 11.sp,
            color = colors.fg3,
        )
    }
}

/**
 * A playlist's cover: one artwork, or four in a square.
 *
 * Four wherever there are four, because a playlist is a mixture by definition and a single
 * cover makes it look like an album. Taken from the first tracks that HAVE art rather than the
 * first tracks, so a list whose opening song is untagged is not represented by a blank tile.
 */
@Composable
fun PlaylistCover(cards: TrackCards, list: Playlist, side: Dp, radius: Dp) {
    val colors = Filet.colors
    // Only the first handful are consulted. A two-hundred-track list must not read two
    // hundred files to draw a 54dp square. The fifth and sixth only once one of the first four
    // is known to have no picture: most lists make their four-up from the first four, and two
    // more files a cover is a third more reads for every cover on the Music page.
    val heads = remember(list.tracks) { list.tracks.take(6) }
    val first = heads.take(4).map { rememberTrackCard(cards, it).value }
    val spare = if (first.any { !it.pending && !it.hasArt }) heads.drop(4).map { rememberTrackCard(cards, it).value } else emptyList()
    val arts = (first + spare).mapNotNull { it.art }

    Box(
        Modifier
            .size(side)
            .clip(RoundedCornerShape(radius))
            .background(if (list.builtIn) colors.accent.copy(alpha = 0.15f) else colors.sunken),
        contentAlignment = Alignment.Center,
    ) {
        when {
            arts.size >= 4 -> Column(Modifier.fillMaxSize()) {
                for (row in 0 until 2) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        for (col in 0 until 2) {
                            Image(
                                arts[row * 2 + col].asImageBitmap(), null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxSize(),
                            )
                        }
                    }
                }
            }
            arts.isNotEmpty() -> Image(
                arts.first().asImageBitmap(), null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Icon(
                if (list.builtIn) FiletIcons.Heart else FiletIcons.Audio,
                null,
                tint = if (list.builtIn) colors.accent else colors.fg3,
                modifier = Modifier.size(side * 0.34f),
            )
        }
    }
}

// ── one playlist ──────────────────────────────────────────────────────────────

@Composable
private fun PlaylistDetail(
    vm: BrowserViewModel,
    list: Playlist,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    query: String,
    target: SearchTarget?,
    onPick: (VPath) -> Unit,
    onTargetDone: () -> Unit,
) {
    val colors = Filet.colors
    // Without the position: this list - every row and its card lookup - recomposed five
    // times a second off the ticker while anything played. See `Playback.status`.
    val state by rememberStatus(vm.playback)
    // The bars are an infinite transition, so they stop under a viewer opened over this pane
    // as well as on pause. See [shouldAnimate].
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val cards = list.tracks.map { rememberTrackCard(vm.trackCards, it).value }
    val total = cards.sumOf { it.durationMs }
    // The colour of the list, taken from its own first cover with the same sampler the player
    // uses - so a playlist and the track playing out of it are the same hue rather than two
    // opinions about one album.
    val cover = cards.firstOrNull { it.art != null }?.art
    val (tint, onTint) = rememberArtPalette(
        art = cover,
        fallback = colors.accent,
        onFallback = MaterialTheme.colorScheme.onPrimary,
    )
    // In one-handed mode the band's header takes the list's colour, so it and the wash under it
    // are one hue, and its title is the playlist's own name and count: the header below then
    // keeps the cover and the buttons and leaves the name out, so it is never printed twice.
    // Called here, not in the header's list item, which is not composed while scrolled away.
    dev.niccc2007.filet.browser.bandInk(tint)
    val countLine = listOfNotNull(
        if (list.size == 0) "Empty" else plural(list.size, "track", "tracks"),
        runningTime(total).ifEmpty { null },
    ).joinToString("  ·  ")
    val banded = dev.niccc2007.filet.browser.bandTakesHeading(list.name, countLine)

    // Which entries no longer stat. Probed when the list is opened and whenever its contents
    // change - a track removed from somewhere else leaves a stale mark otherwise - and read
    // live, so the "clean up" banner disappears the moment it has done its job.
    val missing by vm.missingTracks.collectAsState()
    LaunchedEffect(list.id, list.tracks.size) { vm.checkPlaylistTracks(list.id) }
    val goneHere = remember(missing, list.tracks) { list.tracks.count { it.toString() in missing } }
    val cleanable = remember(missing, list.tracks) {
        list.tracks.count { it.toString() in missing && PlaylistHealth.removable(it.toString()) }
    }

    var askingGone by remember(list.id) { mutableStateOf(false) }
    if (askingGone) {
        val gone = list.tracks.filter { it.toString() in missing }
        MissingDialog(
            here = gone.filter { PlaylistHealth.removable(it.toString()) },
            away = gone.filterNot { PlaylistHealth.removable(it.toString()) },
            onRemove = { away -> askingGone = false; vm.prunePlaylistMissing(list.id, remote = away) },
            onDismiss = { askingGone = false },
        )
    }

    // Selecting several tracks at once, to file them somewhere else in one go.
    //
    // Held by path string rather than by index, for the same reason playing is: the list under
    // it changes - a reorder, a clean-up, a track taken out - and a set of positions survives
    // none of those while a set of paths survives all of them.
    var picked by remember(list.id) { mutableStateOf(setOf<String>()) }
    val selecting = picked.isNotEmpty()
    // Dropped when the list changes under it, so a removal cannot leave a count that no longer
    // matches anything on screen.
    LaunchedEffect(list.tracks) { picked = picked.intersect(list.tracks.map { it.toString() }.toSet()) }

    // The bar floats over the list rather than scrolling with it - see [SelectionBar] - and
    // the list is padded by exactly the bar's measured height, so the last rows can always be
    // scrolled clear of it.
    var barPx by remember { mutableIntStateOf(0) }
    // Rearrange mode: the order being made, saved only by Done. Null when the mode is not open.
    var arranging by remember(list.id) { mutableStateOf<Rearrangement?>(null) }
    val arr = arranging
    val barUp = selecting || (arr != null && arr.ticked.isNotEmpty())
    val barPad = with(LocalDensity.current) { (if (barUp) barPx else 0).toDp() }
    val listState = dev.niccc2007.filet.browser.rememberKeptListState("playlist:" + list.id)
    // While the box has letters in it: the tracks whose title, artist, album or file name has
    // them, in list order. Reordering is off while narrowed - up and down would mean "past
    // rows that are hidden", which nobody could see happen.
    val narrowed = query.isNotBlank()
    val showing = remember(list.tracks, cards, query) {
        list.tracks.withIndex().filter { (i, p) ->
            !narrowed || dev.niccc2007.filet.ui.TextMatch.matches(query, cards[i].title, cards[i].artist, cards[i].album, p.name)
        }
    }

    // ── rearranging ─────────────────────────────────────────────────────────
    //
    // Songs by their path's string, which a playlist holds once each. Two ways in: Rearrange
    // mode, and holding a song that is already selected, which carries the whole selection.
    val ids = remember(list.tracks) { list.tracks.map { it.toString() } }
    val indexOf = remember(ids) { ids.withIndex().associate { (i, id) -> id to i } }
    fun pathsOf(order: List<String>): List<VPath> = order.mapNotNull { id -> indexOf[id]?.let(list.tracks::get) }
    // While a song is lifted: the rows in their order as it moves (see ListDrag), and the songs
    // it carries, itself included.
    var draft by remember(list.id) { mutableStateOf<List<String>?>(null) }
    var carrying by remember(list.id) { mutableStateOf<List<String>>(emptyList()) }
    val order: List<String> = draft ?: arr?.items ?: ids
    val rows: List<IndexedValue<VPath>> = if (arr != null || draft != null) {
        order.mapNotNull { id -> indexOf[id]?.let { IndexedValue(it, list.tracks[it]) } }
    } else {
        showing
    }
    val lead = if (arr != null) 1 else 1 + if (goneHere > 0 && !selecting) 1 else 0
    val drag = rememberListDrag(
        listState,
        lead = lead,
        rows = rows.size,
        onLift = { key ->
            val id = key as String
            val group = when {
                arr != null && id in arr.ticked -> arr.group
                arr == null && id in picked -> ids.filter { it in picked }
                else -> emptyList()
            }
            carrying = group.ifEmpty { listOf(id) }
            if (carrying.size > 1) {
                draft = Rearrangement.gathered(order, carrying, id)
                true
            } else {
                false
            }
        },
        onMove = { from, to -> draft = (draft ?: order).movedItem(from, to) },
        onDrop = { key ->
            val placed = Rearrangement.spread(draft ?: order, carrying, key as String)
            carrying = emptyList()
            val a = arranging
            when {
                a != null -> {
                    arranging = a.arranged(placed)
                    draft = null
                }
                // Outside the mode a drop is saved at once, as Move up and Move down are. The
                // draft stays until the list shows it, so the rows never flash back.
                placed != ids -> vm.playlists.setTracks(list.id, pathsOf(placed))
                else -> draft = null
            }
        },
    )
    LaunchedEffect(list.tracks) { if (!drag.active) draft = null }

    // Done: the new order, with any song added to the list meanwhile kept, at the end.
    fun finishArranging() {
        val a = arranging ?: return
        if (a.changed) {
            val kept = a.items.filter { it in indexOf }
            val keptSet = kept.toSet()
            vm.playlists.setTracks(list.id, pathsOf(kept + ids.filterNot { it in keptSet }))
        }
        arranging = null
    }
    var askLeave by remember { mutableStateOf(false) }
    // Back while rearranging asks, when there is something to lose.
    dev.niccc2007.filet.browser.InnerBack(vm, enabled = arranging != null) {
        if (arranging?.changed == true) askLeave = true else arranging = null
    }
    if (askLeave) {
        LeaveArrangingDialog(
            name = list.name,
            moved = arr?.moved ?: 0,
            onDismiss = { askLeave = false },
            onDiscard = {
                askLeave = false
                arranging = null
            },
            onSave = {
                askLeave = false
                finishArranging()
            },
        )
    }
    // Sort by: tags first, from the cards already read where they are, else read now.
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sorting by remember { mutableStateOf(false) }
    fun sortBy(by: SongSort) {
        val a = arranging ?: return
        if (sorting) return
        sorting = true
        scope.launch {
            try {
                val paths = pathsOf(a.items)
                suspend fun card(p: VPath): TrackCard = vm.trackCards.cached(p).takeUnless { it.pending } ?: vm.trackCards.of(p)
                when (by) {
                    SongSort.TITLE, SongSort.ARTIST, SongSort.ALBUM -> {
                        val key = paths.associate { p ->
                            val c = card(p)
                            p.toString() to when (by) {
                                SongSort.TITLE -> c.title
                                SongSort.ARTIST -> c.artist
                                else -> c.album
                            }?.takeIf { it.isNotBlank() }?.lowercase()
                        }
                        arranging = arranging?.sortedBy { key[it] }
                    }
                    SongSort.LENGTH -> {
                        val key = paths.associate { p -> p.toString() to card(p).durationMs.takeIf { it > 0 } }
                        arranging = arranging?.sortedBy { key[it] }
                    }
                    SongSort.ADDED -> {
                        val at = dev.niccc2007.filet.home.CategoryQuery.addedAt(ctx, paths)
                        // Newest first; a song the index has no date for (on a share, inside an
                        // archive) goes after the rest.
                        arranging = arranging?.sortedBy { id -> indexOf[id]?.let { at[list.tracks[it]] }?.let { -it } }
                    }
                }
            } finally {
                sorting = false
            }
        }
    }

    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        val i = list.tracks.indexOf(t.path)
        if (i < 0) { onTargetDone(); return@LaunchedEffect }
        // The header, and the clean-up line when it is showing, sit above the first track.
        val above = 1 + if (goneHere > 0 && !selecting) 1 else 0
        // Straight there: animated, it drew every row between, hundreds in a long list.
        listState.scrollToItem(above + i)
        vm.playPlaylistTrack(list.id, t.path)
        // flash at them a little longer
        kotlinx.coroutines.delay(dev.niccc2007.filet.ui.PULSE_MS.toLong())
        onTargetDone()
    }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState, contentPadding = PaddingValues(bottom = barPad)) {
        if (arr == null) {
            item {
                ListHeader(
                    vm = vm,
                    name = list.name,
                    cover = list,
                    tracks = list.tracks,
                    tint = tint,
                    onTint = onTint,
                    onBack = onBack,
                    onShuffle = { vm.playPlaylist(list.id, shuffle = true) },
                    onPlay = { vm.playPlaylist(list.id) },
                    countLine = countLine,
                    banded = banded,
                    // Not while a search narrows the list: a drag past hidden rows is a move
                    // nobody could see.
                    onRearrange = if (list.size > 1 && !narrowed) ({
                        picked = emptySet()
                        arranging = Rearrangement(ids)
                    }) else null,
                ) {
                    // Favourites cannot be renamed or deleted, so it is not offered either - a
                    // disabled row is a question somebody has to answer with "oh, not that one".
                    if (!list.builtIn) {
                        Icon(
                            FiletIcons.Rename, "Rename this playlist",
                            tint = colors.fg2,
                            modifier = Modifier.size(32.dp).clip(CircleShape)
                                .clickable(onClick = onRename).padding(8.dp),
                        )
                        Icon(
                            FiletIcons.Delete, "Delete this playlist",
                            tint = colors.fg2,
                            modifier = Modifier.size(32.dp).clip(CircleShape)
                                .clickable(onClick = onDelete).padding(8.dp),
                        )
                    }
                }
            }
        } else {
            // Held at the top while the list scrolls, so Done is always in reach.
            stickyHeader(key = "arrange") {
                ArrangeTop(
                    name = list.name,
                    arrangement = arr,
                    tint = tint,
                    onTint = onTint,
                    sorting = sorting,
                    onCancel = { arranging = null },
                    onDone = { finishArranging() },
                    onSort = { sortBy(it) },
                    onReverse = { arranging = arr.reversed() },
                    onUndo = { arranging = arr.undo() },
                )
            }
        }
        // A list that still shows files somebody deleted is half the defect; the other half was
        // that the queue silently dropped them while the rows kept their positions. Both are
        // repaired by the same thing - knowing which entries are gone - so the banner and the
        // tap read the same set. See `PlaylistHealth`.
        if (goneHere > 0 && !selecting && arr == null) {
            item(key = "gone") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(FiletIcons.Warn, null, tint = colors.warn, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (goneHere == 1) {
                            "1 track is no longer where it was."
                        } else {
                            "$goneHere tracks are no longer where they were."
                        },
                        fontSize = 10.5.sp,
                        color = colors.fg3,
                        modifier = Modifier.weight(1f),
                    )
                    // Favourites too: it was left out with the lists that can't be renamed or
                    // deleted, and its missing songs could only be taken out one by one.
                    if (goneHere > 0) {
                        Text(
                            "Clean up",
                            fontSize = 11.sp,
                            color = colors.accent,
                            modifier = Modifier
                                .clickable { if (cleanable == goneHere) vm.prunePlaylistMissing(list.id) else askingGone = true }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        if (narrowed && showing.isEmpty() && list.size > 0) item { dev.niccc2007.filet.ui.NoMatch(query) }
        items(rows, key = { it.value.toString() }) { (i, path) ->
            val id = path.toString()
            val mine = state.current?.id == id
            val lifted = drag.key == id
            // Rearrange mode lifts any song; outside it, a hold on a song already selected
            // carries the selection. A hold on any other song still selects it.
            val canLift = arr != null || (selecting && !narrowed && id in picked)
            val at = if (arr != null) order.indexOf(id) else -1
            Box(
                Modifier
                    // The others make room for a lifted song, and a sort or Reverse, by sliding.
                    .animateItem(
                        fadeInSpec = null,
                        fadeOutSpec = null,
                        placementSpec = if (!lifted && (drag.active || arr != null)) tween(200) else null,
                    )
                    .liftedIn(drag, id)
                    .liftOnHold(drag, id, enabled = canLift)
                    .then(if (lifted && carrying.size > 1) Modifier.carriedStack(carrying.size, colors.raised) else Modifier)
                    .semantics {
                        if (arr != null && at >= 0) {
                            customActions = listOfNotNull(
                                if (at > 0) CustomAccessibilityAction("Move up") { arranging = arranging?.move(at, at - 1); true } else null,
                                if (at < order.lastIndex) CustomAccessibilityAction("Move down") { arranging = arranging?.move(at, at + 1); true } else null,
                            )
                        }
                    }
                    .highlightPulse(target?.takeIf { it.path == path }?.tick),
            ) {
            TrackRow(
                vm = vm,
                path = path,
                card = cards[i],
                playing = mine && state.active,
                sounding = mine && state.playing && !covered,
                tint = tint,
                missing = path.toString() in missing,
                selected = when {
                    arr != null -> if (id in arr.ticked) true else null
                    selecting -> id in picked
                    else -> null
                },
                lifted = lifted,
                // In Rearrange mode the grip takes the dots' place: the mode is for moving.
                grip = if (arr != null) ({ DragGrip(drag, id, lifted) }) else null,
                // By PATH, never by row number: the queue leaves out what has gone, so handing
                // over `i` played the song N places further down, N being the number of dead
                // entries above the tap.
                //
                // While a selection is open a tap picks rather than plays, which is how every
                // other list in this app behaves - a list where a tap means two different
                // things depending on a mode is one where the mode has to be visible, and the
                // selection bar is what makes it so.
                onPlay = {
                    if (arr != null) {
                        // A tap ticks a song in the mode, so several move together.
                        arranging = arr.tick(id)
                    } else if (selecting) {
                        picked = if (path.toString() in picked) picked - path.toString()
                        else picked + path.toString()
                    } else if (narrowed) {
                        onPick(path)
                    } else {
                        vm.playPlaylistTrack(list.id, path)
                    }
                },
                // A hold that lifts does only that; see canLift.
                onSelect = if (canLift) ({}) else ({
                    picked = if (path.toString() in picked) picked - path.toString()
                    else picked + path.toString()
                }),
                onUp = if (i > 0 && !narrowed && arr == null) ({ vm.playlists.move(list.id, i, i - 1) }) else null,
                onDown = if (i < list.size - 1 && !narrowed && arr == null) {
                    ({ vm.playlists.move(list.id, i, i + 1) })
                } else {
                    null
                },
                onRemove = { vm.playlists.remove(list.id, path) },
                onAddTo = { vm.askAddToPlaylistPath(path) },
                onBeatMap = { vm.makeBeatMapForPath(path) },
            )
            // How many songs the lifted one carries.
            if (lifted && carrying.size > 1) {
                Text(
                    "${carrying.size} songs",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onTint,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-12).dp, y = (-7).dp)
                        .clip(RoundedCornerShape(50))
                        .background(tint)
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                )
            }
            }
        }
        if (list.size == 0) {
            item {
                DlgCaption(
                    if (list.builtIn) {
                        "Nothing hearted yet. The heart on the player screen puts the track " +
                            "you are listening to in here."
                    } else {
                        "Nothing in here yet. Select tracks in a file list and choose " +
                            "Add to playlist."
                    },
                )
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
        // One place at the foot for either bar: they never show together.
        val foot = Modifier.align(Alignment.BottomCenter)
        if (arr != null && arr.ticked.isNotEmpty()) {
            ArrangeBar(
                modifier = foot,
                onHeight = { barPx = it },
                count = arr.ticked.size,
                tint = tint,
                onClear = { arranging = arr.untickAll() },
                onTop = { arranging = arr.tickedToTop() },
                onBottom = { arranging = arr.tickedToBottom() },
            )
        } else if (selecting) {
            SongSelectionBar(
                vm = vm,
                nodes = remember(list.tracks) { list.tracks.map { dev.niccc2007.filet.vfs.VNode(it, isDir = false, size = -1, mtime = 0) } },
                picked = picked,
                onPicked = { picked = it },
                tint = tint,
                modifier = foot,
                onHeight = { barPx = it },
                // A gone song has no file to send or act on; Add to playlist still files it.
                present = { it.path.toString() !in missing },
                onRemove = if (list.builtIn) null else ({
                    for (p in list.tracks.filter { it.toString() in picked }) vm.playlists.remove(list.id, p)
                }),
            )
        }
    }
}

/** `12 min` / `1 hr 4 min`. Empty when nothing in the list would say how long it is. */
fun runningTime(totalMs: Long): String {
    if (totalMs <= 0) return ""
    val minutes = (totalMs / 60_000).toInt()
    if (minutes < 1) return "under a minute"
    if (minutes < 60) return "$minutes min"
    return "${minutes / 60} hr ${minutes % 60} min"
}

/**
 * One track.
 *
 * The title is the one the FILE says it has, not the filename - which is the whole point of
 * this screen. The second line is the artist, falling back to the album and then to the
 * folder: a playlist made from several folders is the one place two tracks with the same name
 * genuinely sit next to each other, and the name alone cannot tell them apart.
 *
 * Reorder and remove are behind the overflow rather than on the row. Three buttons on every
 * row is a list that looks like a settings screen, and moving a track is something somebody
 * does once when they build a list and then never again.
 */
@Composable
internal fun TrackRow(
    vm: BrowserViewModel,
    path: VPath,
    card: TrackCard,
    playing: Boolean,
    sounding: Boolean,
    tint: Color,
    /**
     * The file behind this entry did not stat.
     *
     * Drawn rather than hidden, because a row that disappears on its own gives nobody the
     * chance to ask where it went - and on a share "did not stat" can mean the server is
     * asleep, in which case removing the row would be destroying the playlist over a cable.
     */
    missing: Boolean,
    /**
     * Null when no selection is open; true or false while one is.
     *
     * Three states rather than a boolean, because the row looks different in all three: no
     * selection draws the cover, a selection draws the cover with a tick over it, and an
     * unpicked row during a selection has to show that it COULD be picked.
     */
    selected: Boolean? = null,
    onPlay: () -> Unit,
    /** Long press, which starts a selection or adds to the one already open. */
    onSelect: (() -> Unit)? = null,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    /** Null where taking a track out means nothing - All Music is a query, not a list. */
    onRemove: (() -> Unit)?,
    onAddTo: () -> Unit,
    /** Measure this one track's beat, away from any screen. Null where it makes no sense. */
    onBeatMap: (() -> Unit)? = null,
    /** Being dragged: drawn raised, over the rows it passes. */
    lifted: Boolean = false,
    /** Drawn in place of the dots, in Rearrange mode. */
    grip: (@Composable () -> Unit)? = null,
) {
    val colors = Filet.colors
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    lifted -> colors.raised
                    selected == true -> tint.copy(alpha = 0.22f)
                    playing -> tint.copy(alpha = 0.10f)
                    else -> Color.Transparent
                },
            )
            // Long press selects, matching every other list in the app; the menu is on the
            // dots. It used to be the other way round, which meant the one gesture that means
            // "I want several of these" did something else here than everywhere else.
            .combinedClickable(
                onClick = onPlay,
                onLongClick = onSelect ?: { menu = true },
            )
            .padding(start = 14.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverWell(card, size = 44.dp, corner = 10.dp) {
            if (selected != null) {
                // Over the cover rather than beside it. A column of boxes in front of the
                // artwork would push every row across and make the list a different shape in
                // selection mode than out of it.
                Box(
                    Modifier.fillMaxSize().background(
                        Color.Black.copy(alpha = if (selected) 0.30f else 0.46f),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (selected) FiletIcons.Check else FiletIcons.Circle, null,
                        tint = if (selected) tint else Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(if (selected) 20.dp else 15.dp),
                    )
                }
            } else if (playing) {
                // The bars, over the cover, so the row that is playing is found without
                // reading anything. Still when paused - which is the state the transport
                // glyph is in too, and the one a track number could not have shown at all.
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.46f)),
                    contentAlignment = Alignment.Center,
                ) { Equaliser(tint, sounding) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            dev.niccc2007.filet.browser.ListNameText(
                // The strike rides on the text, so a missing track is crossed out at whatever
                // size its title fits at.
                text = androidx.compose.ui.text.buildAnnotatedString {
                    append(dev.niccc2007.filet.ui.highlighted(card.title, dev.niccc2007.filet.ui.LocalPaneQuery.current, tint))
                    if (missing) addStyle(androidx.compose.ui.text.SpanStyle(textDecoration = TextDecoration.LineThrough), 0, length)
                },
                startSp = 13f,
                lines = 1,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    missing -> colors.fg3
                    playing -> tint
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Said on the row rather than left to be discovered: a video in a playlist is
                // deliberate, and the badge is also the answer to "why has that one got no
                // artist" before anybody asks it.
                if (card.video && !missing) {
                    Icon(
                        FiletIcons.Video, null,
                        tint = colors.fg3, modifier = Modifier.size(11.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                if (missing) {
                    Icon(
                        FiletIcons.Warn, null,
                        tint = colors.warn, modifier = Modifier.size(11.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                }
                dev.niccc2007.filet.browser.ListNameText(
                    name = if (missing) {
                        // Two different facts, because the repair is different: one is a
                        // deleted file and the other is a share that did not answer.
                        if (PlaylistHealth.removable(path.toString())) {
                            "The file is no longer on this device"
                        } else {
                            "Out of reach - the place it is on did not answer"
                        }
                    } else {
                        card.byline(path)
                    },
                    startSp = 10.5f,
                    color = if (missing) colors.warn else colors.fg3,
                    isDir = true,
                )
            }
        }
        if (card.clock.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(card.clock, fontSize = 10.5.sp, color = colors.fg3)
        }
        if (grip != null) {
            grip()
        } else Box {
            Icon(
                FiletIcons.More, "More for ${card.title}",
                tint = colors.fg3,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable { menu = true }
                    .padding(10.dp),
            )
            PopMenu(expanded = menu, onDismiss = { menu = false }) {
                TrackMenuRows(vm, path, missing, close = { menu = false }, onAddTo, onBeatMap, onUp, onDown, onRemove)
            }
        }
    }
}

/**
 * A track row while the scroll bar is held ([ScrubRow]): [TrackRow]'s size and places, painted as
 * one element - the cover's well (and the cover only when it is already read, [TrackCards.cached],
 * never a read), the name and the line under it as plain single lines at the sizes they start at,
 * the time and the dots - with nothing to press. It becomes the full row a moment after the bar is
 * let go.
 *
 * One drawn element, not a row of composables: measured on the phone, a light row of Row, Box,
 * two BasicTexts and an Icon still cost most of a frame for each screenful a drag brought in, the
 * text measuring and the dots' vector most of it. Painted text skips both.
 */
@Composable
private fun LightTrackRow(card: TrackCard, path: VPath, playing: Boolean, selected: Boolean?, tint: Color) {
    val colors = Filet.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    val ink = if (playing) tint else MaterialTheme.colorScheme.onSurface
    val byline = card.byline(path)
    val art = card.art
    val ground = when {
        selected == true -> tint.copy(alpha = 0.22f)
        playing -> tint.copy(alpha = 0.10f)
        else -> Color.Transparent
    }
    // The full row's height: the cover's 44 dp, or the two lines when a large font makes them taller.
    val height = with(density) { maxOf(44.dp, (17.sp.toPx() + 2.dp.toPx() + 14.5.sp.toPx()).toDp()) + 12.dp }
    Spacer(
        Modifier
            .fillMaxWidth()
            .height(height)
            .drawBehind {
                if (ground != Color.Transparent) drawRect(ground)
                val cover = 44.dp.toPx()
                val left = 14.dp.toPx()
                val top = (size.height - cover) / 2f
                val corner = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
                drawRoundRect(colors.sunken, androidx.compose.ui.geometry.Offset(left, top), androidx.compose.ui.geometry.Size(cover, cover), corner)
                if (art != null) {
                    val path2 = androidx.compose.ui.graphics.Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(left, top, left + cover, top + cover, corner))
                    }
                    clipPath(path2) {
                        // Cropped to the square, as ContentScale.Crop does.
                        val side = minOf(art.width, art.height)
                        drawImage(
                            art.asImageBitmap(),
                            srcOffset = androidx.compose.ui.unit.IntOffset((art.width - side) / 2, (art.height - side) / 2),
                            srcSize = androidx.compose.ui.unit.IntSize(side, side),
                            dstOffset = androidx.compose.ui.unit.IntOffset(left.toInt(), top.toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize(cover.toInt(), cover.toInt()),
                        )
                    }
                }
                // The dots, where the full row's button draws them: three discs down a 14 dp glyph.
                val dotsX = size.width - 2.dp.toPx() - 17.dp.toPx()
                val unit = 14.dp.toPx() / 24f
                for (y in floatArrayOf(5f, 12f, 19f)) {
                    drawCircle(colors.fg3, 1.7f * unit, androidx.compose.ui.geometry.Offset(dotsX, size.height / 2f + (y - 12f) * unit))
                }
                val canvas = drawContext.canvas.nativeCanvas
                var right = size.width - 2.dp.toPx() - 34.dp.toPx()
                if (card.clock.isNotEmpty()) {
                    val p = LightText.paint(10.5.sp.toPx(), colors.fg3, false)
                    val w = p.measureText(card.clock)
                    canvas.drawText(card.clock, right - w, LightText.baseline(p, 0f, size.height), p)
                    right -= w + 8.dp.toPx()
                }
                val x = left + cover + 12.dp.toPx()
                val titleH = 17.sp.toPx()
                val lineH = 14.5.sp.toPx()
                val blockTop = (size.height - (titleH + 2.dp.toPx() + lineH)) / 2f
                val avail = (right - x).coerceAtLeast(0f)
                val tp = LightText.paint(13.sp.toPx(), ink, playing)
                canvas.drawText(LightText.fit(card.title, tp, avail), x, LightText.baseline(tp, blockTop, titleH), tp)
                val bp = LightText.paint(10.5.sp.toPx(), colors.fg3, false)
                canvas.drawText(LightText.fit(byline, bp, avail), x, LightText.baseline(bp, blockTop + titleH + 2.dp.toPx(), lineH), bp)
            },
    )
}

/** Painted single lines for the light rows: one reused paint, text cut with an ellipsis. */
private object LightText {
    private val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    /** The one paint, set for this line. Drawing happens on the main thread only. */
    fun paint(px: Float, color: Color, bold: Boolean): android.text.TextPaint = paint.apply {
        textSize = px
        this.color = color.toArgb()
        typeface = if (bold) semi else android.graphics.Typeface.DEFAULT
    }

    /** The playing row's semibold; bold below Android 9, which has no weights. */
    private val semi: android.graphics.Typeface =
        if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
        else android.graphics.Typeface.DEFAULT_BOLD

    fun fit(text: String, p: android.text.TextPaint, width: Float): String =
        android.text.TextUtils.ellipsize(text, p, width, android.text.TextUtils.TruncateAt.END).toString()

    /** The baseline that centres a line of [p] in a box [height] tall starting at [top]. */
    fun baseline(p: android.text.TextPaint, top: Float, height: Float): Float {
        val m = p.fontMetrics
        return top + (height - (m.descent - m.ascent)) / 2f - m.ascent
    }
}

/**
 * A selection of songs' bar, wired once for every song list: a playlist, All Music, an album, an
 * artist. Select all, Share, Add to playlist and the ⋮ act on the same picked songs everywhere,
 * so an action added here reaches every list at once.
 *
 * @param nodes every song the list holds, in its order: what Select all picks from.
 * @param present what Share and the ⋮ may act on. A playlist's gone songs have no file to send.
 * @param onRemove takes the picked songs out of the list; null where the list is not one somebody
 *   made (All Music, an album, an artist), where "take out" would mean deleting the file.
 */
@Composable
internal fun SongSelectionBar(
    vm: BrowserViewModel,
    nodes: List<dev.niccc2007.filet.vfs.VNode>,
    picked: Set<String>,
    onPicked: (Set<String>) -> Unit,
    tint: Color,
    modifier: Modifier = Modifier,
    onHeight: (Int) -> Unit = {},
    present: (dev.niccc2007.filet.vfs.VNode) -> Boolean = { true },
    onRemove: (() -> Unit)? = null,
) {
    val chosen = remember(nodes, picked) { nodes.filter { it.path.toString() in picked } }
    val all = picked.size >= nodes.size && nodes.isNotEmpty()
    SelectionBar(
        modifier = modifier,
        onHeight = onHeight,
        count = picked.size,
        all = all,
        tint = tint,
        onAll = { onPicked(if (all) emptySet() else nodes.map { it.path.toString() }.toSet()) },
        onShare = { vm.share(chosen.filter(present)) },
        onAddTo = {
            vm.askAddToPlaylistPaths(chosen.map { it.path })
            onPicked(emptySet())
        },
        onClear = { onPicked(emptySet()) },
        more = { close ->
            TracksMoreRows(
                vm, chosen.filter(present), close,
                onRemove = onRemove?.let { remove -> { remove(); onPicked(emptySet()) } },
                onDone = { onPicked(emptySet()) },
            )
        },
    )
}

/**
 * What a multi-selection can do, floating over the bottom of the list.
 *
 * It used to be the list's second item, under the playlist header - so after selecting tracks
 * further down, filing them meant scrolling all the way back up to find it. Now it is a card
 * pinned to the bottom of the screen, where the thumb that just selected is, and it stays put
 * however far the list scrolls. The list is padded by the card's measured height ([onHeight]),
 * so nothing ends up permanently underneath it: the last row scrolls clear like any other.
 *
 * "Add to playlist" opens the same tick-box dialogue a single track opens, which is what makes
 * filing forty tracks into a list the same gesture as filing one - see [AddToPlaylistDialog].
 */
@Composable
private fun SelectionBar(
    count: Int,
    all: Boolean,
    tint: Color,
    onAll: () -> Unit,
    /** The one share dialogue, at once, as the browser's selection bar shares. */
    onShare: () -> Unit,
    onAddTo: () -> Unit,
    onClear: () -> Unit,
    /** The ⋮'s rows ([TracksMoreRows]), given the way to close it. */
    more: @Composable ColumnScope.(close: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    onHeight: (Int) -> Unit = {},
) {
    val colors = Filet.colors
    FloatBar(tint, modifier, onHeight) {
            Icon(
                FiletIcons.Close, "Stop selecting",
                tint = colors.fg2,
                modifier = Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onClear).padding(7.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "$count selected",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            BarAction(if (all) "None" else "All", colors.fg2, onAll)
            BarAction("Share", colors.accent, onShare)
            BarAction("Add to…", colors.accent, onAddTo)
            var open by remember { mutableStateOf(false) }
            Box {
                Icon(
                    FiletIcons.More, "More for the selection",
                    tint = colors.fg2,
                    modifier = Modifier.size(30.dp).clip(CircleShape).clickable { open = true }.padding(7.dp),
                )
                // Above the bar: the bar is at the foot of the screen.
                PopMenu(expanded = open, onDismiss = { open = false }, above = true) {
                    more { open = false }
                }
            }
    }
}

/**
 * A bar floating over the foot of a playlist: the selection's, and Rearrange mode's for ticked
 * songs. The margin counts as part of the height, so the list's padding includes the gap too.
 */
@Composable
private fun FloatBar(tint: Color, modifier: Modifier, onHeight: (Int) -> Unit, content: @Composable RowScope.() -> Unit) {
    DisposableEffect(Unit) { onDispose { onHeight(0) } }
    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .shadow(8.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .background(tint.copy(alpha = 0.10f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Rearrange mode's bar while songs are ticked: move them all to the top or the bottom at once. */
@Composable
private fun ArrangeBar(
    count: Int,
    tint: Color,
    onClear: () -> Unit,
    onTop: () -> Unit,
    onBottom: () -> Unit,
    modifier: Modifier = Modifier,
    onHeight: (Int) -> Unit = {},
) {
    val colors = Filet.colors
    FloatBar(tint, modifier, onHeight) {
        Icon(
            FiletIcons.Close, "Untick all",
            tint = colors.fg2,
            modifier = Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onClear).padding(7.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "$count ticked",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        BarAction("Move to top", colors.accent, onTop)
        BarAction("Move to bottom", colors.accent, onBottom)
    }
}

/**
 * The top of Rearrange mode, in place of the playlist's header: Cancel, the name and how many
 * songs have moved, Done; then Sort by, Reverse and Undo.
 */
@Composable
private fun ArrangeTop(
    name: String,
    arrangement: Rearrangement,
    tint: Color,
    onTint: Color,
    sorting: Boolean,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    onSort: (SongSort) -> Unit,
    onReverse: () -> Unit,
    onUndo: () -> Unit,
) {
    val colors = Filet.colors
    val line = colors.lineSoft
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .heightIn(min = 54.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Cancel",
                fontSize = 12.5.sp,
                color = colors.fg2,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onCancel).padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Column(Modifier.weight(1f).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // STANDARD OK: a playlist's name, any length, on the one line of a bar.
                Text(
                    name,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (arrangement.moved == 0) "Rearranging" else "Rearranging · ${arrangement.moved} moved",
                    fontSize = 10.sp,
                    color = colors.fg3,
                )
            }
            Text(
                "Done",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = onTint,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(tint)
                    .clickable(onClick = onDone)
                    .padding(horizontal = 15.dp, vertical = 7.dp),
            )
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(line))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                var open by remember { mutableStateOf(false) }
                ToolChip(FiletIcons.Sort, if (sorting) "Sorting…" else "Sort by", enabled = !sorting, caret = true) { open = true }
                PopMenu(expanded = open, onDismiss = { open = false }) {
                    for (by in SongSort.entries) {
                        PopRow(by.icon, by.label, detail = by.detail) {
                            open = false
                            onSort(by)
                        }
                    }
                }
            }
            ToolChip(FiletIcons.FlipV, "Reverse", onClick = onReverse)
            ToolChip(FiletIcons.Undo, "Undo", enabled = arrangement.canUndo, onClick = onUndo)
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(line))
    }
}

@Composable
private fun ToolChip(icon: ImageVector, label: String, enabled: Boolean = true, caret: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(50))
            .background(colors.sunken)
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 30.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = colors.fg2, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.5.sp, color = colors.fg2)
        if (caret) {
            Spacer(Modifier.width(3.dp))
            Icon(FiletIcons.CaretDown, null, tint = colors.fg3, modifier = Modifier.size(11.dp))
        }
    }
}

/** Sort by's choices, each saying which way it goes. */
private val SongSort.icon: ImageVector
    get() = when (this) {
        SongSort.TITLE -> FiletIcons.Doc
        SongSort.ARTIST -> FiletIcons.Audio
        SongSort.ALBUM -> FiletIcons.Layers
        SongSort.LENGTH -> FiletIcons.Timer
        SongSort.ADDED -> FiletIcons.Clock
    }

/** Back with a new order not yet saved. */
@Composable
private fun LeaveArrangingDialog(name: String, moved: Int, onDismiss: () -> Unit, onDiscard: () -> Unit, onSave: () -> Unit) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Sort,
            title = "Save the new order?",
            sub = if (moved > 0) "${plural(moved, "song", "songs")} moved in “${name}”." else "“${name}” has a new order.",
            onClose = onDismiss,
        )
        DlgFooter {
            DlgBtn("Discard", kind = BtnKind.DANGER, onClick = onDiscard)
            DlgSpacer()
            DlgBtn("Save", kind = BtnKind.PRIMARY, onClick = onSave)
        }
    }
}

/** Under a lifted song that carries others: the edges of the songs it carries, stacked. */
private fun Modifier.carriedStack(n: Int, color: Color): Modifier = drawBehind {
    val r = CornerRadius(10.dp.toPx())
    val step = 4.dp.toPx()
    for (k in minOf(n - 1, 2) downTo 1) {
        val d = step * k
        drawRoundRect(
            color.copy(alpha = 0.9f - 0.15f * k),
            topLeft = Offset(d * 1.5f, d),
            size = Size(size.width - d * 3f, size.height),
            cornerRadius = r,
        )
    }
}

@Composable
private fun BarAction(label: String, tint: Color, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 11.5.sp,
        color = tint,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    )
}

/** Three bars, moving while the sound is. */
@Composable
private fun Equaliser(tint: Color, sounding: Boolean) {
    if (sounding && !reduceMotion()) LiveBars(tint) else Bars(tint) { STILL[it] }
}

/** The heights the bars rest at when playback is paused. */
private val STILL = listOf(0.34f, 0.86f, 0.52f)

@Composable
private fun LiveBars(tint: Color) {
    // ENDLESS: only while the sound plays, on the one row that is playing
    val clock = rememberInfiniteTransition(label = "eq")

    // Three periods rather than three delays: the bars drift out of phase and stay there,
    // where a shared period with offsets reads as one wave crossing the glyph.
    val a = clock.animateFloat(
        0.30f, 1f,
        infiniteRepeatable(tween(460, easing = LinearEasing), RepeatMode.Reverse),
        label = "a",
    )
    val b = clock.animateFloat(
        0.95f, 0.34f,
        infiniteRepeatable(tween(370, easing = LinearEasing), RepeatMode.Reverse),
        label = "b",
    )
    val c = clock.animateFloat(
        0.52f, 1f,
        infiniteRepeatable(tween(560, easing = LinearEasing), RepeatMode.Reverse),
        label = "c",
    )
    Bars(tint) { i -> if (i == 0) a.value else if (i == 1) b.value else c.value }
}

/** [height] is asked for while drawing, so a moving bar redraws the glyph and rebuilds no row. */
@Composable
private fun Bars(tint: Color, height: (Int) -> Float) {
    Canvas(Modifier.size(width = 14.dp, height = 14.dp)) {
        val wide = 3.dp.toPx()
        val step = wide + 2.5.dp.toPx()
        for (i in 0 until 3) {
            val tall = size.height * height(i)
            drawRoundRect(tint, Offset(step * i, size.height - tall), Size(wide, tall), CornerRadius(1.5.dp.toPx()))
        }
    }
}

/** One field and two buttons, for naming a list. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(icon = FiletIcons.Audio, title = title, onClose = onDismiss)
        DlgBody {
            DlgField(label = "Name", value = text, onValue = { text = it })
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgSpacer()
            DlgBtn(confirm, kind = BtnKind.PRIMARY) { onConfirm(text) }
        }
    }
}

// ── All Music ─────────────────────────────────────────────────────────────────

/**
 * Every audio file, sorted, played as a real queue in the order on screen.
 *
 * Re-read on open and whenever the sort changes - see [AllMusic] for why it is never stored.
 */
@Composable
private fun AllMusicDetail(
    vm: BrowserViewModel,
    onBack: () -> Unit,
    onCleanUp: () -> Unit,
    query: String,
    target: SearchTarget?,
    onPick: (VPath) -> Unit,
    onTargetDone: () -> Unit,
) {
    val colors = Filet.colors
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var sort by remember { mutableStateOf(AllMusic.sortOf(vm.prefs)) }
    var read by remember { mutableStateOf<Pair<dev.niccc2007.filet.home.CategoryResult, List<dev.niccc2007.filet.home.CategoryQuery.AudioRow>>?>(null) }
    // What qualifies. Read live and keyed into the query, so changing the filter re-reads
    // rather than waiting for the screen to be left and come back. See `AllMusicFilter`.
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    var filtering by remember { mutableStateOf(false) }
    // The songs changed under the list (one arrived, went, or was re-tagged): read again.
    val generation by dev.niccc2007.filet.music.LibraryCache.generation.collectAsState()
    // What the rows on screen are a read of, to tell a new list from the same list read again.
    val lastRead = remember { arrayOfNulls<dev.niccc2007.filet.music.AllMusicRead.Key>(1) }
    androidx.compose.runtime.LaunchedEffect(sort, dirs, minMs, maxMs, generation) {
        val key = dev.niccc2007.filet.music.AllMusicRead.Key(sort.key.name, sort.descending, dirs, minMs, maxMs)
        // A new sort or filter starts from "Reading"; the same list read again swaps its rows in
        // place, so the kept scroll stays on its row and nothing flashes.
        if (dev.niccc2007.filet.music.AllMusicRead.clears(lastRead[0], key)) read = null
        lastRead[0] = key
        val got = dev.niccc2007.filet.home.CategoryQuery.readAudio(
            ctx, sort.key.name, sort.descending,
            folders = dirs, minMs = minMs, maxMs = maxMs,
        )
        if (dev.niccc2007.filet.music.AllMusicRead.takes(read != null, got.first)) read = got
    }
    val state by rememberStatus(vm.playback)
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val rows = read?.second.orEmpty()

    /** @param by OPEN for a tapped row, QUEUE for Play all and Shuffle, which open no song on purpose. */
    fun playFrom(i: Int, maximise: Boolean = true, by: OpenedBy = OpenedBy.OPEN) {
        if (rows.isEmpty()) return
        // The queue IS the list on screen, in its sort, so Next walks the order being looked at.
        vm.playback.play(tracksOf(rows.map { it.node }), i.coerceIn(0, rows.lastIndex), asAudio = true, from = AllMusic.NAME, by = by)
        if (maximise) vm.maximisePlayer()
    }

    // Narrowed by the box: title, artist or album as the media index has them, or the file
    // name. The queue a tap starts is still the whole list - see [onPick].
    val narrowed = query.isNotBlank()
    val shown = remember(rows, query) {
        rows.withIndex().filter { (_, r) ->
            !narrowed || dev.niccc2007.filet.ui.TextMatch.matches(query, r.title, r.artist, r.album, r.node.name)
        }
    }

    // Selecting several at once, the same way the kept lists do it. This is the list it matters
    // most on: filing twenty songs off the device into a new playlist used to be twenty trips
    // through the row menu.
    var picked by remember { mutableStateOf(setOf<String>()) }
    val selecting = picked.isNotEmpty()
    fun flip(id: String) { picked = if (id in picked) picked - id else picked + id }
    // Dropped when a read again takes a picked song away, so the count matches what is on screen.
    // Not while a new sort or filter is reading, when the list is empty for a moment.
    LaunchedEffect(rows) {
        if (read != null) picked = picked.intersect(rows.map { it.node.path.toString() }.toSet())
    }

    // Wrapped so the fast scroller can sit over the list. All Music runs to two thousand
    // rows, where a flick is about a screen and reaching a letter is luck.
    val listState = dev.niccc2007.filet.browser.rememberKeptListState("allmusic")
    // Held while the scroll bar is dragged: the rows coming into view draw light. See ScrubRow.
    val scrub = rememberScrollBarHold()
    var barPx by remember { mutableIntStateOf(0) }
    val barPad = with(LocalDensity.current) { (if (selecting) barPx else 0).toDp() }
    // A search result's track: brought into view in the full list, marked, and played from -
    // with the player left down, so the mark is what is looked at.
    //
    // Keyed on the target and on the list having been read, never on the rows: a read again that
    // swapped the rows would run it a second time, scroll back and restart the song.
    val loaded = read != null
    val jumped = remember { arrayOfNulls<SearchTarget>(1) }
    LaunchedEffect(target, loaded) {
        val t = target ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        // Already played from (a new sort cut its mark short): only the mark is left to end.
        if (jumped[0] == t) { onTargetDone(); return@LaunchedEffect }
        jumped[0] = t
        val i = rows.indexOfFirst { it.node.path == t.path }
        if (i < 0) { onTargetDone(); return@LaunchedEffect }
        // Straight there: animated, it drew every row between, hundreds in a long list.
        listState.scrollToItem(1 + i)
        playFrom(i, maximise = false)
        // same flash, different list
        kotlinx.coroutines.delay(dev.niccc2007.filet.ui.PULSE_MS.toLong())
        onTargetDone()
    }
    // The banner every kept list has, made of this list's own covers. See [CoverMosaic].
    val mosaic = rememberAllMusicMosaic(vm)
    val wallOn by vm.prefs.musicWall.collectAsState()
    val moving by vm.prefs.musicWallMoving.collectAsState()
    val songsOn by vm.prefs.musicWallSongs.collectAsState()
    val rowPaths = remember(rows) { rows.map { it.node.path } }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState, contentPadding = PaddingValues(bottom = barPad)) {
        item {
            Box(Modifier.fillMaxWidth()) {
            if (wallOn) {
                MosaicBanner(
                    mosaic, Modifier.fillMaxWidth().height(MOSAIC_BANNER),
                    moving = moving,
                    songs = if (moving && songsOn) rowPaths else emptyList(),
                    cards = vm.trackCards,
                    onSong = { p -> rowPaths.indexOf(p).takeIf { it >= 0 }?.let { playFrom(it, maximise = false) } },
                    live = !covered,
                )
            }
            Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 4.dp)) {
                Icon(
                    FiletIcons.Back, "Back to Music",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack).padding(10.dp),
                )
                // Down to where the wall has faded, so the name is read against the page. The
                // same test the wall itself draws by (Mosaic.drawn). Bug identified here: this read
                // `full` while the wall drew while growing too, so a wall still filling had the
                // name laid over it, then jumped down once the wall was finished.
                if (wallOn && mosaic.drawn) Spacer(Modifier.height(MOSAIC_BANNER - 76.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(AllMusic.NAME, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
                            // Clean up music library, beside the name: the tags this list is read by.
                            Icon(
                                FiletIcons.Broom, "Clean up music library",
                                tint = colors.accent,
                                modifier = Modifier.padding(start = 4.dp).size(32.dp).clip(CircleShape).clickable(onClick = onCleanUp).padding(7.dp),
                            )
                        }
                        Text(
                            when {
                                read == null -> "Reading the media index"
                                rows.isEmpty() -> "Nothing matches the filter"
                                else -> plural(rows.size, "track", "tracks") + "  ·  " +
                                    AllMusicFilter.clock(minMs) + " to " + AllMusicFilter.clock(maxMs)
                            },
                            fontSize = 11.sp, color = colors.fg3,
                            maxLines = 1,
                        )
                    }
                    // Always offered, including when the list is empty - an empty list is the
                    // moment somebody most needs to see what is being filtered out.
                    Icon(
                        FiletIcons.Sort, "Filter",
                        tint = colors.fg2,
                        modifier = Modifier.size(34.dp).clip(CircleShape)
                            .clickable { filtering = true }.padding(9.dp),
                    )
                    if (rows.isNotEmpty()) {
                        ShufflePill(colors.accent) {
                            playFrom(0, by = OpenedBy.QUEUE)
                            vm.playback.setShuffle(true)
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(colors.accent).clickable { playFrom(0, by = OpenedBy.QUEUE) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(FiletIcons.PlaySolid, "Play All Music", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                // Sideways, with a fade at the edge so the hidden chips are announced.
                dev.niccc2007.filet.ui.HScroll(
                    contentPadding = 8.dp,
                    spacing = 6.dp,
                ) {
                        for (k in MusicSortKey.entries) {
                            val on = k == sort.key
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(if (on) colors.accent.copy(alpha = 0.18f) else colors.sunken)
                                    .clickable {
                                        sort = sort.pick(k)
                                        AllMusic.saveSort(vm.prefs, sort)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    k.label + if (on) (if (sort.descending) "  ↓" else "  ↑") else "",
                                    fontSize = 12.sp,
                                    color = if (on) colors.accent else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                }
            }
            }
        }
        when (val r = read?.first) {
            null -> Unit
            dev.niccc2007.filet.home.CategoryResult.Refused -> item {
                DlgCaption("Filet needs access to files to see the music on this device.")
                Text(
                    "Allow access", fontSize = 13.sp, color = colors.accent,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).clickable { vm.requestAllFiles() },
                )
            }
            is dev.niccc2007.filet.home.CategoryResult.Failed -> item { DlgCaption("The media index refused the query: ${r.reason}") }
            dev.niccc2007.filet.home.CategoryResult.Empty -> item {
                // An empty list is never just "no audio files" now - the filter is far more
                // likely to be the reason than the phone being empty, and an empty screen that
                // does not say which is indistinguishable from the feature being broken. So it
                // names what is being scanned and offers the one tap out of it.
                if (dirs.isNotEmpty() || minMs > 0L || maxMs > 0L) {
                    DlgCaption(
                        "Nothing matched. Scanning " +
                            (if (dirs.isEmpty()) "everywhere" else dirs.joinToString(", ")) +
                            ", " + AllMusicFilter.clock(minMs) + " to " + AllMusicFilter.clock(maxMs) + ".",
                    )
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        Text(
                            "Scan everywhere",
                            fontSize = 12.5.sp,
                            color = colors.accent,
                            modifier = Modifier.clickable {
                                vm.prefs.setAllMusicFolders(emptyList())
                                vm.prefs.setAllMusicMinMs(0L)
                                vm.prefs.setAllMusicMaxMs(0L)
                            }.padding(end = 18.dp, top = 4.dp, bottom = 4.dp),
                        )
                        Text(
                            "Change the filter",
                            fontSize = 12.5.sp,
                            color = colors.fg2,
                            modifier = Modifier.clickable { filtering = true }
                                .padding(vertical = 4.dp),
                        )
                    }
                } else {
                    DlgCaption("No audio files on this device's shared storage.")
                }
            }
            is dev.niccc2007.filet.home.CategoryResult.Found -> Unit
        }
        if (narrowed && shown.isEmpty() && rows.isNotEmpty()) item { dev.niccc2007.filet.ui.NoMatch(query) }
        items(shown, key = { it.value.node.path.toString() }) { (i, row) ->
            val path = row.node.path
            val mine = state.current?.id == path.toString()
            ScrubRow(scrub, i, light = {
                LightTrackRow(
                    card = vm.trackCards.cached(path),
                    path = path,
                    playing = mine && state.active,
                    selected = if (selecting) path.toString() in picked else null,
                    tint = colors.accent,
                )
            }) {
            Box(Modifier.highlightPulse(target?.takeIf { it.path == path }?.tick)) {
            TrackRow(
                vm = vm,
                path = path,
                // Per visible row: artwork for two thousand tracks is never read up front.
                card = rememberTrackCard(vm.trackCards, path).value,
                playing = mine && state.active,
                sounding = mine && state.playing && !covered,
                tint = colors.accent,
                // Never: All Music is a live query over the media index, so an entry in it is
                // a row the index just returned rather than a path saved last month.
                missing = false,
                selected = if (selecting) path.toString() in picked else null,
                onPlay = {
                    when {
                        selecting -> flip(path.toString())
                        narrowed -> onPick(path)
                        else -> playFrom(i)
                    }
                },
                onSelect = { flip(path.toString()) },
                onUp = null,
                onDown = null,
                onRemove = null,
                onAddTo = { vm.askAddToPlaylistPath(path) },
                onBeatMap = { vm.makeBeatMapForPath(path) },
            )
            }
            }
        }
        if (rows.size >= dev.niccc2007.filet.home.CategoryQuery.LIMIT) {
            item { DlgCaption("Showing the first ${rows.size} by ${sort.key.label.lowercase()}. Change the sort to reach the rest.") }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

        // The scrubber, over the list. Its bubble is decided by the ORDERING - a letter when
        // sorted by name, a spelled date when by date, a running time when by length - which
        // is the whole reason it is useful. See `MusicScrollLabel`.
        //
        // The index is offset by the header rows the list puts above the tracks, so the thumb
        // points at the row it names rather than at one a few places off. The header is one
        // item, always: the selection bar floats over the list now instead of being a row in it.
        // Stated as an argument because a comment saying so did not make it true.
        // The rows just outside the screen, warmed once the list stops. `warm` is the low tier
        // of the same queue the visible rows use, so this never delays a row somebody is
        // looking at - see LoadQueue.
        dev.niccc2007.filet.ui.WarmAhead(
            state = listState,
            count = shown.size,
            offset = 1,
        ) { i -> shown.getOrNull(i)?.let { vm.trackCards.warm(it.value.node.path) } }

        FastScroller(
            state = listState,
            itemCount = shown.size,
            indexOffset = 1,
            scrub = scrub,
            labelAt = { i ->
                shown.getOrNull(i)?.value?.let { row ->
                    MusicScrollLabel.of(
                        key = sort.key,
                        name = row.node.name,
                        addedAtMs = row.addedAtMs,
                        modifiedAtMs = row.node.mtime,
                        sizeBytes = row.node.size,
                        durationMs = row.durationMs,
                    )
                }
            },
        )
        // Over the list and the scroller, at the bottom where the thumb already is - see
        // [SelectionBar]. Drawn last so it is on top.
        if (selecting) {
            // No Take out: All Music is a query over the media index, not a list somebody built,
            // so "take out" would mean deleting the file.
            SongSelectionBar(
                vm = vm,
                nodes = remember(rows) { rows.map { it.node } },
                picked = picked,
                onPicked = { picked = it },
                tint = colors.accent,
                modifier = Modifier.align(Alignment.BottomCenter),
                onHeight = { barPx = it },
            )
        }
    }

    if (filtering) AllMusicFilterDialog(vm) { filtering = false }
}

/**
 * What All Music counts as music.
 *
 * Two questions, asked here rather than buried in Settings, because the only moment anybody
 * wants to change them is while looking at a list that has too much or too little in it. The
 * reasoning for both - and why "every audio file on the device" was never a usable list - is in
 * [AllMusicFilter].
 */
@Composable
private fun AllMusicFilterDialog(vm: BrowserViewModel, onDismiss: () -> Unit) {
    val colors = Filet.colors
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()

    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Audio,
            title = "What counts as music",
            sub = "Folders to scan, and how long a track has to be",
            onClose = onDismiss,
        )
        DlgBody {
            DlgSection("Folders")
            if (dirs.isEmpty()) {
                DlgCaption("Nothing listed, so the whole device is scanned - tones and voice notes included.")
            }
            for (d in dirs) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(FiletIcons.Folder, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(10.dp))
                    dev.niccc2007.filet.browser.ListNameText(
                        name = d,
                        color = MaterialTheme.colorScheme.onSurface,
                        startSp = 12f,
                        isDir = true,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        FiletIcons.Close, "Stop scanning $d",
                        tint = colors.fg3,
                        modifier = Modifier.size(26.dp).clip(CircleShape)
                            .clickable { vm.prefs.removeAllMusicFolder(d) }.padding(7.dp),
                    )
                }
            }
            DlgAction(FiletIcons.Plus, "Add a folder", onClick = { onDismiss(); vm.pickAllMusicFolder() })

            DlgSection("Length")
            // Sliders rather than a text field: these are a judgement about what a track feels
            // like, not a number anybody knows, and the readout names the answer in minutes.
            DurationRow("At least", minMs) { vm.prefs.setAllMusicMinMs(it) }
            DurationRow("At most", maxMs) { vm.prefs.setAllMusicMaxMs(it) }
            DlgCaption(
                "Either end at 0:00 means no limit. A track whose length the index never read " +
                    "is kept either way.",
            )
        }
        DlgFooter {
            DlgBtn("Reset") { vm.prefs.resetAllMusicFilter() }
            DlgSpacer()
            DlgBtn("Done", kind = BtnKind.PRIMARY, onClick = onDismiss)
        }
    }
}

/** One length bound, in whole fifteen-second steps so the thumb lands somewhere sayable. */
@Composable
private fun DurationRow(label: String, value: Long, onChange: (Long) -> Unit) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(AllMusicFilter.clock(value), fontSize = 12.sp, color = colors.accent)
        }
        androidx.compose.material3.Slider(
            value = (value.toFloat() / AllMusicFilter.CEILING_MS).coerceIn(0f, 1f),
            onValueChange = {
                val raw = (it * AllMusicFilter.CEILING_MS).toLong()
                onChange(raw / STEP_MS * STEP_MS)
            },
        )
    }
}

/** Fifteen seconds. Finer than that is a thumb's width of difference nobody meant. */
private const val STEP_MS = 15_000L

/** How many tracks All Music's cover is built from. `PlaylistCover` draws at most four. */
