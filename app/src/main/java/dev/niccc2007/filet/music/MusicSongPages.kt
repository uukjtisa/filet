package dev.niccc2007.filet.music

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.bandInk
import dev.niccc2007.filet.browser.bandTakesHeading
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.playback.ListHeader
import dev.niccc2007.filet.playback.NowPlaying
import dev.niccc2007.filet.playback.OpenedBy
import dev.niccc2007.filet.playback.Playlist
import dev.niccc2007.filet.playback.SearchTarget
import dev.niccc2007.filet.playback.SongSelectionBar
import dev.niccc2007.filet.playback.TrackRow
import dev.niccc2007.filet.playback.rememberArtPalette
import dev.niccc2007.filet.playback.rememberStatus
import dev.niccc2007.filet.playback.rememberTrackCard
import dev.niccc2007.filet.playback.runningTime
import dev.niccc2007.filet.ui.NoMatch
import dev.niccc2007.filet.ui.PULSE_MS
import dev.niccc2007.filet.ui.TextMatch
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.highlightPulse
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/*
 * An album's page and an artist's: a playlist's page with its songs read from tags. The same
 * header ([ListHeader]), the same rows ([TrackRow], covers and all), the same selection
 * ([SongSelectionBar]) and the same search: the pane's box narrows the page to the songs whose
 * title, artist, album or file name match, and a tap on one closes the box, brings the song into
 * view in the whole page, marks it and plays from it.
 *
 * Decision: one page builder, [SongPage], for both. They once had a head, a row and a banner of
 * their own, which made them a second design of the playlist's page and the plainer of the two.
 */

/** A run of a page's songs under one heading: a disc of an album, one of an artist's albums, or none. */
internal class SongSection(
    val key: String,
    /** Null: no heading, as on an album of one disc. */
    val title: String?,
    val songs: List<Song>,
    val sub: String? = null,
    /** The artist's album this heading opens; null for a disc or Other songs. */
    val album: Album? = null,
)

/** An album: its songs in disc and track order, under a heading per disc only when there are two or more. */
@Composable
internal fun AlbumPage(
    vm: BrowserViewModel,
    album: Album,
    onBack: () -> Unit,
    query: String,
    target: SearchTarget?,
    onPick: (VPath) -> Unit,
    onTargetDone: () -> Unit,
) {
    // A few songs rather than one, so a first song with no picture does not leave the cover blank;
    // fewer than four, so it is the album's cover and never a four-up of the same picture.
    val cover = remember(album.key, album.songs) {
        Playlist(id = "album:" + album.key, name = album.name, tracks = album.songs.take(3).map { it.path })
    }
    val sections = remember(album) {
        if (album.discs < 2) {
            listOf(SongSection("all", null, album.songs))
        } else {
            album.songs.groupBy { it.disc }.map { (d, songs) -> SongSection("disc$d", "DISC $d", songs) }
        }
    }
    val countLine = listOfNotNull(
        album.artist,
        album.year.takeIf { it > 0 }?.toString(),
        plural(album.size, "track", "tracks"),
        runningTime(album.songs.sumOf { it.durationMs }).ifEmpty { null },
    ).joinToString("  ·  ")
    SongPage(
        vm, album.name, cover, round = false, countLine, sections,
        // Its own place per album: one album's scroll is no place to open the next at.
        listState = remember(album.key) { LazyListState() },
        onBack = onBack, onAlbum = {}, query = query, target = target, onPick = onPick, onTargetDone = onTargetDone,
    )
}

/**
 * An artist: the songs album by album, newest first, each under its album's name (which opens the
 * album), and the songs on no album last under "Other songs".
 */
@Composable
internal fun ArtistPage(
    vm: BrowserViewModel,
    artist: Artist,
    onBack: () -> Unit,
    onAlbum: (Album) -> Unit,
    query: String,
    target: SearchTarget?,
    onPick: (VPath) -> Unit,
    onTargetDone: () -> Unit,
) {
    // Their albums' covers, newest first, as their card draws them: a circle of up to four.
    val cover = remember(artist.key, artist.albums) {
        Playlist(id = "artist:" + artist.key, name = artist.name, tracks = artistHeads(artist))
    }
    val sections = remember(artist) {
        MusicLibrary.artistSections(artist).map { (name, songs) ->
            val album = if (name == MusicLibrary.OTHER_SONGS) null else artist.albums.firstOrNull { a ->
                a.songs.any { it.path == songs.first().path }
            }
            if (album == null) {
                SongSection("h:$name", name.uppercase(), songs)
            } else {
                SongSection("al:" + album.key, album.name, songs, sub = album.year.takeIf { it > 0 }?.toString(), album = album)
            }
        }
    }
    val countLine = listOfNotNull(
        plural(artist.songs.size, "track", "tracks"),
        artist.albums.size.takeIf { it > 0 }?.let { plural(it, "album", "albums") },
        runningTime(artist.songs.sumOf { it.durationMs }).ifEmpty { null },
    ).joinToString("  ·  ")
    SongPage(
        vm, artist.name, cover, round = true, countLine, sections,
        listState = remember(artist.key) { LazyListState() },
        onBack = onBack, onAlbum = onAlbum, query = query, target = target, onPick = onPick, onTargetDone = onTargetDone,
    )
}

/**
 * The page both are drawn by: [ListHeader] in the cover's colour, then the sections' songs as a
 * playlist's rows, a tap playing from that song in the page's order.
 */
@Composable
private fun SongPage(
    vm: BrowserViewModel,
    name: String,
    cover: Playlist,
    round: Boolean,
    countLine: String,
    sections: List<SongSection>,
    listState: LazyListState,
    onBack: () -> Unit,
    onAlbum: (Album) -> Unit,
    query: String,
    target: SearchTarget?,
    onPick: (VPath) -> Unit,
    onTargetDone: () -> Unit,
) {
    val colors = Filet.colors
    val state by rememberStatus(vm.playback)
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val queue = remember(sections) { sections.flatMap { it.songs } }
    val paths = remember(queue) { queue.map { it.path } }
    val inQueue = remember(paths) { paths.withIndex().associate { (i, p) -> p to i } }
    // The page's colour from its own cover, with the sampler a playlist and the player use.
    val art = cover.tracks.take(6).map { rememberTrackCard(vm.trackCards, it).value.art }.firstOrNull { it != null }
    val (tint, onTint) = rememberArtPalette(
        art = art,
        fallback = colors.accent,
        onFallback = MaterialTheme.colorScheme.onPrimary,
    )
    // Called here, not in the header's item, which is not composed while scrolled away.
    bandInk(tint)
    val banded = bandTakesHeading(name, countLine)

    val narrowed = query.isNotBlank()
    val found = remember(queue, query) {
        if (!narrowed) emptyList() else queue.filter { TextMatch.matches(query, it.title, it.artist, it.album, it.path.name) }
    }

    var picked by remember(name) { mutableStateOf(setOf<String>()) }
    val selecting = picked.isNotEmpty()
    fun flip(id: String) { picked = if (id in picked) picked - id else picked + id }
    // A read again that takes a picked song away drops it, so the count matches what is on screen.
    LaunchedEffect(paths) { picked = picked.intersect(paths.map { it.toString() }.toSet()) }
    var barPx by remember { mutableIntStateOf(0) }
    val barPad = with(LocalDensity.current) { (if (selecting) barPx else 0).toDp() }

    // Where each song sits in the whole page as drawn: the header, then each heading and its songs.
    val itemOf = remember(sections) {
        val at = HashMap<VPath, Int>(queue.size * 2)
        var n = 1
        // headings between songs
        for (sec in sections) {
            if (sec.title != null) n++
            for (s in sec.songs) at[s.path] = n++
        }
        at
    }
    LaunchedEffect(target) {
        val t = target ?: return@LaunchedEffect
        val i = inQueue[t.path]
        val item = itemOf[t.path]
        if (i == null || item == null) { onTargetDone(); return@LaunchedEffect }
        // Straight there: animated, it drew every row between.
        listState.scrollToItem(item)
        playSongs(vm, queue, i, name, maximise = false)
        // blink so they see it
        kotlinx.coroutines.delay(PULSE_MS.toLong())
        onTargetDone()
    }

    @Composable
    fun row(s: Song) {
        val id = s.path.toString()
        SongRow(
            vm, s, state, covered, tint,
            selected = if (selecting) id in picked else null,
            pulse = target?.takeIf { it.path == s.path }?.tick,
            onPlay = {
                when {
                    selecting -> flip(id)
                    narrowed -> onPick(s.path)
                    else -> playSongs(vm, queue, inQueue[s.path] ?: 0, name)
                }
            },
            onSelect = { flip(id) },
        )
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState, contentPadding = PaddingValues(bottom = barPad)) {
            item(key = "head") {
                ListHeader(
                    vm = vm,
                    name = name,
                    cover = cover,
                    round = round,
                    tracks = paths,
                    tint = tint,
                    onTint = onTint,
                    onBack = onBack,
                    onShuffle = { playSongs(vm, queue, 0, name, OpenedBy.QUEUE, shuffle = true) },
                    onPlay = { playSongs(vm, queue, 0, name, OpenedBy.QUEUE) },
                    countLine = countLine,
                    banded = banded,
                )
            }
            if (narrowed) {
                // The matches as one run, as a narrowed playlist shows them: a heading over one
                // song of twelve says less than the song's own line does.
                if (found.isEmpty()) item(key = "none") { NoMatch(query) }
                items(found, key = { "f:" + it.path }) { s -> row(s) }
            } else {
                for (sec in sections) {
                    val title = sec.title
                    if (title != null) {
                        item(key = "h:" + sec.key) {
                            val album = sec.album
                            SongHeading(title, sec.sub, if (album != null) ({ onAlbum(album) }) else null)
                        }
                    }
                    items(sec.songs, key = { it.path.toString() }) { s -> row(s) }
                }
            }
            item(key = "end") { Spacer(Modifier.height(20.dp)) }
        }
        if (selecting) {
            SongSelectionBar(
                vm = vm,
                nodes = remember(paths) { paths.map { VNode(it, isDir = false, size = -1, mtime = 0) } },
                picked = picked,
                onPicked = { picked = it },
                tint = tint,
                modifier = Modifier.align(Alignment.BottomCenter),
                onHeight = { barPx = it },
            )
        }
    }
}

/** A heading inside a song page: a disc ("DISC 2"), or an artist's album, which opens it. */
@Composable
private fun SongHeading(text: String, sub: String? = null, onClick: (() -> Unit)? = null) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onClick == null) {
            Text(text, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = colors.fg3)
        } else {
            Text(
                text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (sub != null) Text("  $sub", fontSize = 11.sp, color = colors.fg3, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Icon(FiletIcons.Chevron, "Open $text", tint = colors.fg3, modifier = Modifier.size(16.dp))
        }
    }
}

/** One song on a song page: the track row a playlist draws, in the page's colour. */
@Composable
private fun SongRow(
    vm: BrowserViewModel,
    song: Song,
    state: NowPlaying,
    covered: Boolean,
    tint: androidx.compose.ui.graphics.Color,
    selected: Boolean?,
    pulse: Long?,
    onPlay: () -> Unit,
    onSelect: () -> Unit,
) {
    val path = song.path
    val mine = state.current?.id == path.toString()
    Box(Modifier.highlightPulse(pulse)) {
        TrackRow(
            vm = vm,
            path = path,
            card = rememberTrackCard(vm.trackCards, path).value,
            playing = mine && state.active,
            sounding = mine && state.playing && !covered,
            tint = tint,
            // Never: the page is the media index's answer of a moment ago, not a list saved last month.
            missing = false,
            selected = selected,
            onPlay = onPlay,
            onSelect = onSelect,
            onUp = null,
            onDown = null,
            onRemove = null,
            onAddTo = { vm.askAddToPlaylistPath(path) },
            onBeatMap = { vm.makeBeatMapForPath(path) },
        )
    }
}
