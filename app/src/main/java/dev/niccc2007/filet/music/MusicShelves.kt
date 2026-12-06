package dev.niccc2007.filet.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.browser.rememberKeptListState
import dev.niccc2007.filet.playback.OpenedBy
import dev.niccc2007.filet.playback.Playlist
import dev.niccc2007.filet.playback.PlaylistCover
import dev.niccc2007.filet.playback.tracksOf
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/*
 * Albums and Artists on the Music page: the shelves, the cards, the switch, and the See all pages.
 * The cards are the playlist card with another cover: an album's own, or an artist's albums made
 * round (FILET-STANDARD §5, a shelf row; §7, the round artist card).
 */

/**
 * Where the Music page is. Its own pages share the one kept `open` slot with the playlists' ids,
 * which never start with this prefix.
 */
object MusicOpen {
    private const val P = "music:"
    const val ALBUMS = P + "albums"
    const val ARTISTS = P + "artists"
    const val GENRES = P + "genres"
    const val CLEAN_UP = P + "cleanup"
    private const val ALBUM = P + "album:"
    private const val ARTIST = P + "artist:"
    private const val GENRE = P + "genre:"

    fun album(key: String) = ALBUM + key
    fun artist(key: String) = ARTIST + key
    fun albumKey(open: String?): String? = open?.takeIf { it.startsWith(ALBUM) }?.removePrefix(ALBUM)
    fun artistKey(open: String?): String? = open?.takeIf { it.startsWith(ARTIST) }?.removePrefix(ARTIST)
    fun genre(key: String) = GENRE + key
    fun genreKey(open: String?): String? = open?.takeIf { it.startsWith(GENRE) }?.removePrefix(GENRE)

    /** One of Music's own pages, rather than a playlist or All Music. */
    fun isPage(open: String?): Boolean = open?.startsWith(P) == true
}

/** A card on a shelf: about two and a half across a phone, so the shelf says it goes on. */
internal val SHELF_CARD = 124.dp

/** The most a shelf shows before See all. */
internal const val SHELF_MAX = 20

/** The space between a shelf's cards, and before the first and after the last. */
private val SHELF_GAP = 4.dp
private val SHELF_PAD = 10.dp

/**
 * How far along a shelf its cards draw their covers, decided off the device.
 *
 * Bug identified here: a shelf is a row of up to [SHELF_MAX] cards built all at once, and every
 * card asked for its cover the moment the Music page opened: three songs an album and up to six an
 * artist, so the two shelves put up to a hundred and eighty files to be read in the queue while
 * five or six cards showed. The queue serves the newest request first and drops the oldest when it
 * is full, so the cards on screen, asked for first, were served last or dropped and asked for
 * again. A card now asks only once the shelf has come within [AHEAD] cards of it, and keeps its
 * cover after that.
 */
internal object ShelfReach {
    /** Cards past the last one showing that read their covers already, so a slow drag meets them drawn. */
    const val AHEAD = 2

    /**
     * How many cards from the start draw their covers: every card that starts inside the shown
     * width, then [ahead] more, at most [count].
     *
     * @param scrollPx how far the shelf is scrolled. @param viewPx the width it shows.
     * @param cardPx a card's width. @param gapPx the space between two. @param padPx the space before the first.
     */
    fun cards(scrollPx: Int, viewPx: Int, cardPx: Float, gapPx: Float, padPx: Float, count: Int, ahead: Int = AHEAD): Int {
        if (count <= 0) return 0
        val step = cardPx + gapPx
        if (step <= 0f) return count
        // The shown width's far edge, measured from the first card's start.
        val edge = scrollPx + viewPx - padPx
        val starting = if (edge <= 0f) 0 else kotlin.math.ceil(edge / step).toInt()
        return (starting + ahead).coerceIn(0, count)
    }
}

/**
 * Whether the card drawn under it is near enough the screen to read its cover. True outside a
 * shelf: the grids of every album and every artist are lazy, and build only the cards near the screen.
 */
private val LocalShelfNear = compositionLocalOf { true }

/** A cover's place while it waits for its turn: the colour an empty cover is drawn on. */
@Composable
private fun CoverWaits(side: Dp, radius: Dp) {
    Box(Modifier.size(side).clip(RoundedCornerShape(radius)).background(Filet.colors.sunken))
}

/**
 * Play [songs] from [index], in that order: the queue is the page being looked at.
 *
 * @param maximise false for a song tapped as it slid over the banner: the mini player says what
 *   started, and the page stays.
 */
internal fun playSongs(
    vm: BrowserViewModel,
    songs: List<Song>,
    index: Int,
    from: String,
    by: OpenedBy = OpenedBy.OPEN,
    shuffle: Boolean = false,
    maximise: Boolean = true,
) {
    if (songs.isEmpty()) return
    vm.playback.play(
        tracksOf(songs.map { VNode(it.path, false, -1, 0) }),
        index.coerceIn(0, songs.lastIndex),
        asAudio = true, from = from, by = by,
    )
    if (shuffle) vm.playback.setShuffle(true)
    if (maximise) vm.maximisePlayer()
}

/** "Arctic Monkeys · 2013 · 12", or with [tracks] "... · 12 tracks" for an album's own page. */
internal fun albumLine(a: Album, tracks: Boolean = false): String = listOfNotNull(
    a.artist,
    a.year.takeIf { it > 0 }?.toString(),
    if (tracks) plural(a.size, "track", "tracks") else a.size.toString(),
).joinToString(" · ")

/** "4 albums · 48 tracks". */
internal fun artistLine(a: Artist): String = listOfNotNull(
    a.albums.size.takeIf { it > 0 }?.let { plural(it, "album", "albums") },
    plural(a.songs.size, "track", "tracks"),
).joinToString(" · ")

/**
 * The songs an artist's card is drawn from: the first of each album, newest first, so the four-up
 * is four covers rather than one cover four times. An artist with no albums here shows a song's.
 */
internal fun artistHeads(a: Artist): List<VPath> =
    a.albums.mapNotNull { it.songs.firstOrNull()?.path }.take(6).ifEmpty { a.songs.take(3).map { it.path } }

/**
 * A section's heading on the Music page: its name in caps, and what it offers at the end (New,
 * See all, the sort). The PLAYLISTS row's shape, kept for every section.
 */
@Composable
internal fun MusicHeading(label: String, end: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp).heightIn(min = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            color = Filet.colors.fg3,
            modifier = Modifier.weight(1f),
        )
        end()
    }
}

/** A heading's action in the accent: "+ New", "See all 34 ›". */
@Composable
internal fun HeadingAction(text: String, lead: androidx.compose.ui.graphics.vector.ImageVector? = null, trail: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null) {
            Icon(lead, null, tint = colors.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, fontSize = 12.5.sp, color = colors.accent, fontWeight = FontWeight.SemiBold)
        if (trail) Icon(FiletIcons.Chevron, null, tint = colors.accent, modifier = Modifier.size(15.dp))
    }
}

/** ⇅ and its menu of orders, the one in use ticked. */
@Composable
internal fun <T> SortButton(choices: List<Pair<T, String>>, current: T, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Icon(
            FiletIcons.Sort, "Order",
            tint = Filet.colors.fg2,
            modifier = Modifier.size(34.dp).clip(CircleShape).clickable { open = true }.padding(9.dp),
        )
        PopMenu(expanded = open, onDismiss = { open = false }) {
            for ((value, label) in choices) {
                PopRow(FiletIcons.Sort, label, checked = value == current) {
                    onPick(value)
                    open = false
                }
            }
        }
    }
}

/**
 * The Switch layout's row: the sections' names, the one shown in the page's ink with a 2 dp accent
 * line under it, the rest in `fg3`; then what the shown one offers.
 */
@Composable
internal fun MusicSwitch(ids: List<String>, on: String, onPick: (String) -> Unit, end: @Composable RowScope.() -> Unit) {
    val colors = Filet.colors
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().height(44.dp).padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        for (id in ids) {
            val lit = id == on
            Text(
                MusicSections.label(id),
                fontSize = 11.sp,
                letterSpacing = 1.4.sp,
                fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Normal,
                color = if (lit) ink else colors.fg3,
                modifier = Modifier
                    .clickable { onPick(id) }
                    .padding(vertical = 6.dp)
                    .drawBehind {
                        if (!lit) return@drawBehind
                        val h = 2.dp.toPx()
                        drawRoundRect(colors.accent, Offset(0f, size.height - h), Size(size.width, h), CornerRadius(h / 2))
                    },
            )
        }
        Spacer(Modifier.weight(1f))
        end()
    }
}

/** An album: its own cover, the play button on it, the name, and who · year · how many. */
@Composable
internal fun AlbumCard(vm: BrowserViewModel, album: Album, modifier: Modifier, onOpen: () -> Unit, onPlay: () -> Unit) {
    val colors = Filet.colors
    // A few songs rather than one, so a first song with no picture does not leave the card blank.
    // Fewer than four, so the cover is the album's and never a four-up of the same picture.
    val cover = remember(album.key, album.songs) {
        Playlist(id = "album:" + album.key, name = album.name, tracks = album.songs.take(3).map { it.path })
    }
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpen).padding(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = maxWidth
            val small = side < 140.dp
            if (LocalShelfNear.current) PlaylistCover(vm.trackCards, cover, side, radius = 14.dp) else CoverWaits(side, 14.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .size(if (small) 30.dp else 38.dp)
                    .clip(CircleShape)
                    .background(colors.accent)
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    FiletIcons.PlaySolid, "Play ${album.name}",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(if (small) 12.dp else 15.dp),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(album.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(albumLine(album), fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** An artist: their albums' covers in a circle, the name, and how many albums and tracks. */
@Composable
internal fun ArtistCard(vm: BrowserViewModel, artist: Artist, modifier: Modifier, onOpen: () -> Unit) {
    val colors = Filet.colors
    val cover = remember(artist.key, artist.albums) {
        Playlist(id = "artist:" + artist.key, name = artist.name, tracks = artistHeads(artist))
    }
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onOpen).padding(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (LocalShelfNear.current) PlaylistCover(vm.trackCards, cover, maxWidth, radius = maxWidth / 2) else CoverWaits(maxWidth, maxWidth / 2)
        }
        Spacer(Modifier.height(7.dp))
        Text(artist.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(artistLine(artist), fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A shelf: the first [SHELF_MAX] cards, sideways, with a fade at the edge that has more. Only the
 * cards near what shows read their covers ([ShelfReach]); the reach only grows, so a cover once
 * drawn stays when the shelf is scrolled back.
 */
@Composable
internal fun <T> Shelf(items: List<T>, card: @Composable (T, Modifier) -> Unit) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val cardPx = with(density) { SHELF_CARD.toPx() }
    val gapPx = with(density) { SHELF_GAP.toPx() }
    val padPx = with(density) { SHELF_PAD.toPx() }
    // The screen's width stands in for the shelf's until it has been measured, so the first frame
    // already asks for the covers that show.
    val screenPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    var reach by remember { mutableIntStateOf(ShelfReach.cards(scroll.value, screenPx, cardPx, gapPx, padPx, SHELF_MAX)) }
    LaunchedEffect(scroll, cardPx, gapPx, padPx, screenPx) {
        // Read here rather than in composition, so a scroll recomposes the shelf only when another
        // card comes near, not on every pixel.
        snapshotFlow {
            val view = scroll.viewportSize.takeIf { it > 0 } ?: screenPx
            ShelfReach.cards(scroll.value, view, cardPx, gapPx, padPx, SHELF_MAX)
        }.collect { if (it > reach) reach = it }
    }
    HScroll(state = scroll, contentPadding = SHELF_PAD, spacing = SHELF_GAP, verticalAlignment = Alignment.Top) {
        items.take(SHELF_MAX).forEachIndexed { i, x ->
            CompositionLocalProvider(LocalShelfNear provides (i < reach)) { card(x, Modifier.width(SHELF_CARD)) }
        }
    }
}

/** Cards two across, as the playlists' grid lays them out. */
internal fun <T> LazyListScope.cardRows(items: List<T>, key: (T) -> String, card: @Composable (T, Modifier) -> Unit) {
    items(items.chunked(2), key = { pair -> pair.joinToString("|") { key(it) } }) { pair ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            for (x in pair) card(x, Modifier.weight(1f))
            // A lone last card keeps its column's width rather than stretching across.
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** Albums, every one, two across: See all, or the Switch's Albums. */
internal fun LazyListScope.albumCards(vm: BrowserViewModel, albums: List<Album>, onOpen: (Album) -> Unit) =
    cardRows(albums, { "al:" + it.key }) { album, m ->
        AlbumCard(vm, album, m, onOpen = { onOpen(album) }, onPlay = { playSongs(vm, album.songs, 0, album.name, OpenedBy.QUEUE) })
    }

/** Artists, every one, two across. */
internal fun LazyListScope.artistCards(vm: BrowserViewModel, artists: List<Artist>, onOpen: (Artist) -> Unit) =
    cardRows(artists, { "ar:" + it.key }) { artist, m -> ArtistCard(vm, artist, m) { onOpen(artist) } }

/** The orders an album list offers, as the sort menu and Edit Music's Options name them. */
internal val ALBUM_ORDERS get() = AlbumSort.entries.map { it to it.label }

/** The orders an artist list offers. */
internal val ARTIST_ORDERS get() = ArtistSort.entries.map { it to it.label }

/**
 * See all: every album or artist, two across, under a header with Back, the count and the order.
 */
@Composable
internal fun MusicGridPage(
    place: String,
    title: String,
    line: String,
    onBack: () -> Unit,
    end: @Composable RowScope.() -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val colors = Filet.colors
    val state = rememberKeptListState(place)
    LazyColumn(Modifier.fillMaxSize().downCue(state), state = state) {
        item(key = "head") {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    FiletIcons.Back, "Back to Music",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack).padding(10.dp),
                )
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, maxLines = 1)
                    Text(line, fontSize = 11.sp, color = colors.fg3, maxLines = 1)
                }
                end()
            }
        }
        content()
        item(key = "end") { Spacer(Modifier.height(20.dp)) }
    }
}
