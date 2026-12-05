package dev.niccc2007.filet.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.playback.CoverDrift
import dev.niccc2007.filet.playback.MOSAIC_BANNER
import dev.niccc2007.filet.playback.MosaicBanner
import dev.niccc2007.filet.playback.NowPlaying
import dev.niccc2007.filet.playback.OpenedBy
import dev.niccc2007.filet.playback.ShufflePill
import dev.niccc2007.filet.playback.TrackRow
import dev.niccc2007.filet.playback.rememberMosaicOf
import dev.niccc2007.filet.playback.rememberStatus
import dev.niccc2007.filet.playback.rememberTrackCard
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet

/*
 * An album's page and an artist's. Both open the way a playlist does: the banner, the name and
 * the count over its foot, Shuffle and Play, then the songs, a tap playing from that song in the
 * page's order.
 */

/**
 * A song page's head, All Music's own: the banner behind, Back, then the name and what is in it
 * over the banner's fade, with Shuffle and Play. Without a banner (Cover wall off) it is the same
 * words and buttons with nothing behind them.
 */
@Composable
internal fun SongPageHead(
    title: String,
    line: String,
    banner: (@Composable (Modifier) -> Unit)?,
    onBack: () -> Unit,
    onShuffle: () -> Unit,
    onPlay: () -> Unit,
) {
    val colors = Filet.colors
    Box(Modifier.fillMaxWidth()) {
        banner?.invoke(Modifier.fillMaxWidth().height(MOSAIC_BANNER))
        Column(Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 4.dp)) {
            Icon(
                FiletIcons.Back, "Back to Music",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack).padding(10.dp),
            )
            // Down to where the banner has faded, so the name is read against the page.
            if (banner != null) Spacer(Modifier.height(MOSAIC_BANNER - 76.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        fontSize = 22.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(line, fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                ShufflePill(colors.accent, onShuffle)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(colors.accent).clickable(onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(FiletIcons.PlaySolid, "Play $title", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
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

/** One song on a song page: the track row every list draws, numbered on an album. */
@Composable
private fun SongRow(
    vm: BrowserViewModel,
    song: Song,
    index: Int,
    queue: List<Song>,
    from: String,
    state: NowPlaying,
    covered: Boolean,
    number: Int?,
) {
    val path = song.path
    val mine = state.current?.id == path.toString()
    TrackRow(
        vm = vm,
        path = path,
        card = rememberTrackCard(vm.trackCards, path).value,
        playing = mine && state.active,
        sounding = mine && state.playing && !covered,
        tint = Filet.colors.accent,
        // Never: the page is the media index's answer of a moment ago, not a list saved last month.
        missing = false,
        onPlay = { playSongs(vm, queue, index, from) },
        onUp = null,
        onDown = null,
        onRemove = null,
        onAddTo = { vm.askAddToPlaylistPath(path) },
        onBeatMap = { vm.makeBeatMapForPath(path) },
        number = number,
    )
}

/**
 * An album: its cover drifting and slowly zooming behind the head (still with Style: Still, or
 * Remove animations), then its songs in disc and track order, under a heading per disc only when
 * there are two or more.
 */
@Composable
internal fun AlbumPage(vm: BrowserViewModel, album: Album, onBack: () -> Unit) {
    val wallOn by vm.prefs.musicWall.collectAsState()
    val moving by vm.prefs.musicWallMoving.collectAsState()
    val state by rememberStatus(vm.playback)
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val songs = album.songs
    val first = songs.firstOrNull()?.path
    val art = first?.let { rememberTrackCard(vm.trackCards, it).value.art }
    val cover = remember(art) { art?.asImageBitmap() }
    // Its own place per album: one album's scroll is no place to open the next at.
    val list = remember(album.key) { LazyListState() }
    LazyColumn(Modifier.fillMaxSize().downCue(list), state = list) {
        item(key = "head") {
            SongPageHead(
                title = album.name,
                line = albumLine(album, tracks = true),
                // An album always shows its cover: it is the album's one picture, not a wall.
                banner = { m -> CoverDrift(cover, m, moving = wallOn && moving, live = !covered) },
                onBack = onBack,
                onShuffle = { playSongs(vm, songs, 0, album.name, OpenedBy.QUEUE, shuffle = true) },
                onPlay = { playSongs(vm, songs, 0, album.name, OpenedBy.QUEUE) },
            )
        }
        var disc = -1
        songs.forEachIndexed { i, s ->
            if (album.discs >= 2 && s.disc != disc) {
                disc = s.disc
                val d = disc
                item(key = "disc$d") { SongHeading("DISC $d") }
            }
            item(key = s.path.toString()) {
                SongRow(vm, s, i, songs, album.name, state, covered, number = s.number)
            }
        }
        item(key = "end") { Spacer(Modifier.height(20.dp)) }
    }
}

/**
 * An artist, like an album: the head, then the songs album by album, newest first, each under its
 * album's name (which opens it), and the songs on no album last under "Other songs".
 *
 * The banner is the artist's own wall when their albums give enough covers for one, else the
 * newest album's cover drifting as an album's does; with Cover wall off, no banner.
 */
@Composable
internal fun ArtistPage(vm: BrowserViewModel, artist: Artist, onBack: () -> Unit, onAlbum: (Album) -> Unit) {
    val wallOn by vm.prefs.musicWall.collectAsState()
    val moving by vm.prefs.musicWallMoving.collectAsState()
    val songsOn by vm.prefs.musicWallSongs.collectAsState()
    val state by rememberStatus(vm.playback)
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val sections = remember(artist) { MusicLibrary.artistSections(artist) }
    val queue = remember(sections) { sections.flatMap { it.second } }
    val paths = remember(queue) { queue.map { it.path } }
    val mosaic = rememberMosaicOf(vm, paths)
    val first = artistHeads(artist).firstOrNull()
    val art = first?.let { rememberTrackCard(vm.trackCards, it).value.art }
    val cover = remember(art) { art?.asImageBitmap() }
    val list = remember(artist.key) { LazyListState() }
    val banner: (@Composable (Modifier) -> Unit)? = when {
        !wallOn -> null
        mosaic.full -> { m ->
            MosaicBanner(
                mosaic, m,
                moving = moving,
                songs = if (moving && songsOn) paths else emptyList(),
                cards = vm.trackCards,
                onSong = { p -> playSongs(vm, queue, queue.indexOfFirst { it.path == p }, artist.name, maximise = false) },
                live = !covered,
            )
        }
        else -> { m -> CoverDrift(cover, m, moving = moving, live = !covered) }
    }
    LazyColumn(Modifier.fillMaxSize().downCue(list), state = list) {
        item(key = "head") {
            SongPageHead(
                title = artist.name,
                line = artistLine(artist),
                banner = banner,
                onBack = onBack,
                onShuffle = { playSongs(vm, queue, 0, artist.name, OpenedBy.QUEUE, shuffle = true) },
                onPlay = { playSongs(vm, queue, 0, artist.name, OpenedBy.QUEUE) },
            )
        }
        var at = 0
        for ((name, songs) in sections) {
            val start = at
            val album = if (name == MusicLibrary.OTHER_SONGS) null else artist.albums.firstOrNull { a ->
                a.songs.any { it.path == songs.first().path }
            }
            item(key = "h:" + (album?.key ?: name)) {
                if (album == null) {
                    SongHeading(name.uppercase())
                } else {
                    SongHeading(album.name, sub = album.year.takeIf { it > 0 }?.toString(), onClick = { onAlbum(album) })
                }
            }
            songs.forEachIndexed { i, s ->
                item(key = s.path.toString()) {
                    SongRow(vm, s, start + i, queue, artist.name, state, covered, number = if (album != null) s.number else null)
                }
            }
            at += songs.size
        }
        item(key = "end") { Spacer(Modifier.height(20.dp)) }
    }
}
