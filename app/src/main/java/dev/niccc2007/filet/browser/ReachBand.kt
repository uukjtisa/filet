package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.ui.theme.Filet

/**
 * One-handed mode as the screens draw it: [Hand] says what applies, [BandState] is one list's band,
 * and [ReachBandHost] stands the band above whatever a pane draws. The rules are [OneHand]'s.
 */
@Stable
class Hand(
    val on: Boolean,
    val space: ReachSpace,
    val bottom: ReachBottom,
    val hideBars: Boolean,
    /** Filet's icon and name in the band's room above the header ([dev.niccc2007.filet.signet.BandLockup]). */
    val lockup: Boolean,
    private val hidden: MutableState<Boolean>,
    private val strip: MutableState<Boolean>,
) {
    val stack: OneHand.Stack = OneHand.stack(on, bottom)

    /** Whether the bars are slid away by a scroll. Never while the choice is off. */
    var barsHidden: Boolean
        get() = on && hideBars && hidden.value
        set(v) { hidden.value = v }

    /** Whether the tab strip is slid in above the path bar, for [OneHand.Stack.tabCount]. */
    var stripOpen: Boolean
        get() = strip.value
        set(v) { strip.value = v }

    val topPullRefreshes: Boolean get() = OneHand.topPullRefreshes(on, space)

    companion object {
        val OFF = Hand(false, ReachSpace.DEFAULT, ReachBottom.DEFAULT, false, false, mutableStateOf(false), mutableStateOf(false))
    }
}

/** The mode for the screen being drawn. Provided once, by the browser. */
val LocalHand = compositionLocalOf { Hand.OFF }

/** Reads the mode and its choices, and works out whether the phone is held sideways. */
@Composable
fun rememberHand(prefs: Prefs): Hand {
    val mode by prefs.reachMode.collectAsState()
    val sidewaysToo by prefs.reachSideways.collectAsState()
    val space by prefs.reachSpace.collectAsState()
    val bottom by prefs.reachBottom.collectAsState()
    val hide by prefs.reachHideBars.collectAsState()
    val lockup by prefs.reachLockup.collectAsState()
    val config = LocalConfiguration.current
    // The same question the landscape bar asks, from the one definition (LandscapeBar.sideways).
    val on = OneHand.on(mode, sideways = LandscapeBar.sideways(config.screenWidthDp, config.screenHeightDp), sidewaysToo = sidewaysToo)
    val hidden = remember { mutableStateOf(false) }
    val strip = remember { mutableStateOf(false) }
    return remember(on, space, bottom, hide, lockup) { Hand(on, space, bottom, hide, lockup, hidden, strip) }
}

/**
 * One list's band: how open it is, 0 to 1, and its full height once measured. Open is a share
 * rather than pixels so the full height can be measured late without the two disagreeing.
 */
@Stable
class BandState(open: Float) {
    var open by mutableFloatStateOf(open)
    var fullPx by mutableFloatStateOf(0f)

    /** The page's own title and detail line, handed up by its heading (`TabHeader`). */
    var title by mutableStateOf<String?>(null)
    var detail by mutableStateOf<String?>(null)

    /** The page's own colour for the header's panel ([bandInk]); null is the accent. */
    var ink by mutableStateOf<Color?>(null)

    fun close() { open = 0f }
    fun openWhole() { open = 1f }
    val whole: Boolean get() = open >= 0.999f
}

/** The band of the list being drawn, or null when there is none (the mode off, or no list). */
val LocalBand = compositionLocalOf<BandState?> { null }

/**
 * A band per place: a new folder or page opens with its band whole (closed in Pull down), the
 * way a folder started at its top before. Null when the mode is off or the kind has no list.
 */
@Composable
fun rememberBand(hand: Hand, kind: PaneKind, place: Any?): BandState? {
    if (!hand.on || thumbPlan(kind) == ThumbBand.NONE) return null
    return remember(place, kind, hand.space) { BandState(if (OneHand.bandOpensAtArrival(hand.space)) 1f else 0f) }
}

/**
 * The band over a pane's list, and the list under it.
 *
 * A column, not padding inside each list: twenty-one kinds draw their own lists and a folder's is
 * only one of them, so the band lives here once and every list under it behaves the same. A scroll
 * up the list closes the band before the list moves; a pull at the list's top opens it again,
 * which is what the folder's padded gap did. The header is drawn at the band's foot and moves up
 * with it, so it scrolls away with the rows.
 *
 * The full height is measured once per place and per width and then held, as the gap was: the
 * viewport changes under a reader all the time (the selection pill, the music strip, the bars
 * hiding) and a band measured live would move every row each time.
 */
@Composable
fun ReachBandHost(
    band: BandState?,
    hand: Hand,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (band == null) {
        content()
        return
    }
    val density = LocalDensity.current
    val pull = hand.space == ReachSpace.PULL
    val connection = remember(band, pull) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (band.fullPx <= 0f) return Offset.Zero
                val (next, used) = OneHand.bandBefore(band.open * band.fullPx, available.y)
                if (used == 0f) return Offset.Zero
                band.open = next / band.fullPx
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (band.fullPx <= 0f) return Offset.Zero
                // Pulled down opens only for a finger: a fling that lands on the top is not asking.
                if (pull && source != NestedScrollSource.UserInput) return Offset.Zero
                val (next, used) = OneHand.bandAfter(band.open * band.fullPx, band.fullPx, available.y)
                if (used == 0f) return Offset.Zero
                band.open = next / band.fullPx
                return Offset(0f, used)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewportDp = maxHeight.value
        val widthDp = maxWidth.value.toInt()
        var headerPx by remember { mutableIntStateOf(0) }
        // Latched per place and width: see above.
        val latched = remember(band, widthDp, hand.space, headerPx) {
            OneHand.bandDp(true, hand.space, viewportDp, headerPx / density.density)
        }
        SideEffect { band.fullPx = latched * density.density }
        val shownDp = (latched * band.open).dp
        Column(Modifier.fillMaxSize().nestedScroll(connection)) {
            // The band answers a drag of its own: it is half the screen, and the padded gap it
            // replaces scrolled with the list wherever the finger started. Up closes it, down opens
            // it, and letting go settles it whole or closed by the fling.
            val drag = androidx.compose.foundation.gestures.rememberDraggableState { dy ->
                if (band.fullPx > 0f) band.open = ((band.open * band.fullPx + dy) / band.fullPx).coerceIn(0f, 1f)
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(shownDp)
                    .clipToBounds()
                    .draggable(
                        drag,
                        androidx.compose.foundation.gestures.Orientation.Vertical,
                        onDragStopped = { velocity ->
                            val target = OneHand.bandSettlesOpen(band.open, velocity)
                            androidx.compose.animation.core.animate(band.open, if (target) 1f else 0f) { v, _ -> band.open = v }
                        },
                    ),
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Bottom, unbounded = true)) {
                    // The room above the header holds Filet, when it is on and there is room for
                    // it. It rides on the header, so it is the first thing a closing band covers.
                    val roomDp = latched - headerPx / density.density
                    // no room for the logo. ego hurt
                    if (OneHand.lockupFits(hand.lockup, hand.space, roomDp, dev.niccc2007.filet.signet.LOCKUP_DP.value)) {
                        Box(Modifier.fillMaxWidth().height(roomDp.dp), contentAlignment = Alignment.Center) {
                            dev.niccc2007.filet.signet.BandLockup(live = { band.open > 0f })
                        }
                    }
                    // The header is a panel in the page's colour, as Disk map's strip is: on the
                    // page's own ground it read as hardly there.
                    val ink = band.ink ?: Filet.colors.accent
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .onSizeChanged { headerPx = it.height }
                            .bandPanel(ink)
                            .padding(top = BAND_PANEL_TOP),
                    ) {
                        CompositionLocalProvider(LocalBand provides band) { header() }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                CompositionLocalProvider(LocalBand provides band) { content() }
            }
        }
    }
}

/** The space above the header's first line, inside its panel. */
private val BAND_PANEL_TOP = 14.dp

/** The band header's ground: the surface, the ink over it fading down, and an edge in the ink. */
@Composable
private fun Modifier.bandPanel(ink: Color): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    return drawBehind {
        drawRect(surface)
        drawRect(Brush.verticalGradient(listOf(ink.copy(alpha = BAND_INK_TOP), ink.copy(alpha = BAND_INK_FOOT))))
        val edge = BAND_EDGE.toPx()
        drawRect(ink.copy(alpha = BAND_EDGE_ALPHA), Offset(0f, size.height - edge), Size(size.width, edge))
    }
}

private const val BAND_INK_TOP = 0.17f
private const val BAND_INK_FOOT = 0.08f
private const val BAND_EDGE_ALPHA = 0.45f
private val BAND_EDGE = 2.dp

/**
 * A page with a colour of its own (a playlist's, from its cover) gives it to the band's header
 * while it shows. Without one the header is in the accent.
 */
@Composable
fun bandInk(ink: Color) {
    val band = LocalBand.current ?: return
    DisposableEffect(band, ink) {
        band.ink = ink
        onDispose { band.ink = null }
    }
}

/**
 * For a page's own heading: in one-handed mode the band shows the page's title, large, and its
 * detail line, so the heading hands both up here and leaves them out of itself (true). Every
 * heading goes through this one call (`TabHeader` and the pages that draw their own), so no page
 * prints its title twice.
 *
 * What the heading then draws is [OneHand.headingShows]'s answer, never nothing: with nothing
 * left of it, [HeadingHandedUp]. A list whose first item has no height reads as scrolled away
 * from its top, and the band shut at every pull (#79).
 */
@Composable
fun bandTakesHeading(title: String, detail: String?): Boolean {
    val band = LocalBand.current ?: return false
    SideEffect {
        band.title = title
        band.detail = detail
    }
    // Handed back when the heading leaves: a playlist's name stayed over Music's list
    // after Back, because nothing on that list hands a title up. Only if it is still this one's,
    // so a page that has already taken the band keeps it.
    val mine = rememberUpdatedState(title)
    DisposableEffect(band) {
        onDispose {
            if (band.title == mine.value) {
                band.title = null
                band.detail = null
            }
        }
    }
    return true
}

/**
 * A heading's item in [OneHand.HeadingShows.ROOM]: [OneHand.HANDED_UP_HEADING_DP] of empty room,
 * so the list's first item is never one of no height. A bare `return` after [bandTakesHeading]
 * is the defect this replaces.
 */
@Composable
fun HeadingHandedUp() {
    Spacer(Modifier.fillMaxWidth().height(OneHand.HANDED_UP_HEADING_DP.dp))
}

/**
 * A page's header in the band: its title large, and the detail line its heading published.
 * The page's own heading drops its title while this one shows it (`TabHeader`).
 */
@Composable
fun PageBand(title: String) {
    val band = LocalBand.current
    BandTitle(band?.title ?: title, band?.detail)
}

/**
 * A folder's header in the band: its drive's room, its name, its count and size, and Search,
 * New, Sort and Select all. Every action is the one the app already has, reached from here: New
 * opens the dock's own fan, Sort the View popover's sort, Select all is More's.
 */
@Composable
fun FolderBand(
    vm: BrowserViewModel,
    pane: PaneController,
    s: PaneState,
    app: AppState,
    onNew: () -> Unit,
) {
    val colors = Filet.colors
    val cwd = s.cwd
    val drive = remember(cwd, app.volumes) {
        cwd?.let { c -> app.volumes.filter { it.node.path == c || it.node.path.contains(c) }.maxByOrNull { it.node.path.toString().length } }
    }
    val bytes = remember(s.entries) { s.entries.sumOf { if (it.isDir) 0L else it.size.coerceAtLeast(0L) } }
    val name = when {
        cwd == null -> s.title
        drive != null && drive.node.path == cwd -> drive.label
        else -> cwd.name.ifEmpty { s.title }
    }
    val detail = listOf(countLabel(s), if (bytes > 0) humanSize(bytes) else "").filter { it.isNotEmpty() }.joinToString(" · ")
    var viewPopup by remember { mutableStateOf(false) }
    val view = rememberView(vm, s.cwd)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        val total = drive?.total
        val free = drive?.free
        if (drive != null && total != null && free != null && total > 0) BandDriveLine(drive.label, total, free)
        BandTitle(name, detail.ifEmpty { null }, padded = false)
        Row(Modifier.padding(top = 13.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (searchOffered(s.kind)) BandChip(FiletIcons.Search, "Search") { pane.openSearch(true) }
            if (s.kind == PaneKind.FOLDER && !s.search.active) BandChip(FiletIcons.Plus, "New", onClick = onNew)
            Box {
                val sort = view.sortFor(false)
                BandChip(FiletIcons.Sort, SortOrder.label(sort.key, sort.descending)) { viewPopup = true }
                if (viewPopup) ViewPopover(vm) { viewPopup = false }
            }
            BandChip(FiletIcons.Check, "Select all") { pane.selectAll() }
        }
    }
}

@Composable
private fun BandTitle(title: String, detail: String?, padded: Boolean = true) {
    val colors = Filet.colors
    Column(if (padded) Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp) else Modifier.fillMaxWidth()) {
        // In Fraunces, the face of Filet's mark just above it, so the band reads as one piece: in
        // the system face's regular weight a 32 sp title on the band's panel read thin.
        //
        // Both lines stay one line at any length, smaller rather than wrapped or cut (FittedLine).
        // Bug identified here: a long playlist name took two lines and ended in an ellipsis, so the
        // header grew with the name and the end of the name was lost. check-standard's `titles`
        // rule refuses a Text, a maxLines or an ellipsis in this function.
        FittedLine(
            title,
            MaterialTheme.colorScheme.onSurface,
            startSp = 32f,
            lineHeightSp = 37f,
            modifier = Modifier.fillMaxWidth(),
            fontFamily = dev.niccc2007.filet.ui.theme.FrauncesFamily,
            fontWeight = FontWeight.W600,
            letterSpacingEm = -0.0075f,
        )
        if (detail != null) {
            FittedLine(detail, colors.fg2, startSp = 13.5f, lineHeightSp = 20f, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
        }
    }
}

/**
 * The drive's line over a folder's title: its name, how full it is, and what is free. Each word is
 * one line at any length (FittedLine), and a long drive name takes at most [DRIVE_NAME_SHARE] of
 * the line, so the bar keeps its room. Bug identified here: the name was measured first and cut
 * with an ellipsis, so a long network drive's name both lost its end and squeezed the bar to
 * nothing. check-standard's `titles` rule holds this function as it holds the title.
 */
@Composable
private fun BandDriveLine(label: String, total: Long, free: Long) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        FittedLine(
            label, colors.fg2, startSp = 12f, lineHeightSp = 20f, fill = false,
            modifier = Modifier.layout { measurable, constraints ->
                val capped = if (constraints.hasBoundedWidth) {
                    constraints.copy(maxWidth = (constraints.maxWidth * DRIVE_NAME_SHARE).toInt().coerceAtLeast(constraints.minWidth))
                } else {
                    constraints
                }
                val placeable = measurable.measure(capped)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            },
        )
        Spacer(Modifier.width(9.dp))
        Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.sunken)) {
            Box(
                Modifier.fillMaxWidth(((total - free).toFloat() / total).coerceIn(0f, 1f)).height(6.dp)
                    .clip(RoundedCornerShape(3.dp)).background(colors.accent),
            )
        }
        Spacer(Modifier.width(9.dp))
        FittedLine("${humanSize(free)} free", colors.fg2, startSp = 12f, lineHeightSp = 20f, fill = false)
    }
}

/** The most of the drive's line its name may take, so the bar between keeps the rest. */
private const val DRIVE_NAME_SHARE = 0.45f

private const val BAND_CHIP_ALPHA = 0.6f

/** An action in the band: a pill a thumb lands on, sized as the mock's `.acts i` (35 dp tall). */
@Composable
private fun BandChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .height(35.dp)
            .clip(RoundedCornerShape(18.dp))
            // A step darker than the panel under it, in either theme.
            .background(colors.sunken.copy(alpha = BAND_CHIP_ALPHA))
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = colors.fg2, modifier = Modifier.size(16.dp))
        Text(label, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}
