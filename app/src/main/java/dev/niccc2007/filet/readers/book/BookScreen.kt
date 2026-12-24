package dev.niccc2007.filet.readers.book

import kotlin.math.roundToInt
import dev.niccc2007.filet.readers.marks.MarkHome
import dev.niccc2007.filet.readers.marks.PageMark
import dev.niccc2007.filet.readers.marks.SendMarks
import dev.niccc2007.filet.readers.marks.marksTab
import dev.niccc2007.filet.readers.marks.pagesTab
import dev.niccc2007.filet.readers.marks.rememberMarks
import androidx.compose.ui.graphics.luminance
import android.app.Activity
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.docs.DocIcons
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.LinkSheet
import dev.niccc2007.filet.docs.ReadingSpot
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.docs.SaveSpotOnLeave
import dev.niccc2007.filet.docs.SpotCard
import dev.niccc2007.filet.docs.SpotKind
import dev.niccc2007.filet.docs.rememberSavedSpot
import dev.niccc2007.filet.handlers.ImmersiveViewer
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.readers.ContentsDialog
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.ContentsRow
import dev.niccc2007.filet.readers.GoToDialog
import dev.niccc2007.filet.readers.ReaderNotes
import dev.niccc2007.filet.readers.behindStatusBar
import dev.niccc2007.filet.readers.belowStatusBar
import dev.niccc2007.filet.readers.ReaderMessage
import dev.niccc2007.filet.readers.book.comic.Comic
import dev.niccc2007.filet.readers.engine.BookDress
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocStart
import dev.niccc2007.filet.readers.find.FindBar
import dev.niccc2007.filet.readers.find.rememberDocFind
import dev.niccc2007.filet.readers.page.ReaderView
import dev.niccc2007.filet.readers.pick.PickLayer
import dev.niccc2007.filet.readers.page.rememberReader
import dev.niccc2007.filet.settings.ViewerOption
import dev.niccc2007.filet.settings.ViewerOptionEntries
import dev.niccc2007.filet.ui.Fingers
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.reduceMotion
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.delay

/**
 * A book, as a book: its pages fill the screen and turn under the finger, two side by side when the
 * phone is, and everything else is a tap in the middle away.
 *
 * The engine lays the pages out and this turns them (see [PageTurner]), so a finger is always ours:
 * a tap is handed to the page first, for a link under it, and comes back when there is none. Only in
 * the scrolling view does the page take the finger itself.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookScreen(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val prefs = remember { FiletApp.graphOf(context).prefs }
    val kept by prefs.bookLook.collectAsState()
    val comics by prefs.comicTurning.collectAsState()
    val still = reduceMotion()
    val comic = remember(node.path) { if (DocEngines.isComic(node.name)) Comic(FiletApp.graphOf(context), node) else null }
    DisposableEffect(comic) { onDispose { comic?.close() } }
    // A comic turns its own way. What is written back is always [kept], never this.
    val look = if (comic != null) kept.copy(turning = comics) else kept
    val state = rememberReader(node, bytes = comic?.bytes)
    val pad = rememberMarks(vm, node, MarkHome.FILET)
    val find = rememberDocFind(state)
    val turner = remember(state) { PageTurner(state, context as? Activity, scope) }
    val paper = look.paper.colours()
    val screen = LocalConfiguration.current
    val fixed = state.book?.fixed == true
    val backwards = state.book?.backwards == true
    val scrolls = look.turning == Turning.SCROLL && !fixed
    val turning = if (still) Turning.INSTANT else if (fixed) look.turning.paged else look.turning
    // On sheets of one size a pinch looks nearer at the page, as in a comic, and never lays it out again.
    val sheeted = !fixed && !scrolls && look.pages == BookLook.Pages.FIXED
    val two = screen.screenWidthDp > screen.screenHeightDp && !fixed && !scrolls && state.book?.single != true

    var bars by remember(state) { mutableStateOf(false) }
    var contents by remember(state) { mutableStateOf(false) }
    var reading by remember(state) { mutableStateOf(false) }
    var going by remember(state) { mutableStateOf(false) }
    var back by remember(state) { mutableStateOf<BookPlace.Back?>(null) }
    var pinched by remember(state) { mutableStateOf<Int?>(null) }
    var zoom by remember(state) { mutableStateOf(Zoom()) }
    var peeked by remember(state) { mutableStateOf("") }
    ImmersiveViewer(active = state.shown && !bars && !find.open)

    // Where the camera is, whether the bars are up or not: the pages lie behind the status bar ([behindStatusBar]) and
    // are never laid out again for one.
    val top = with(density) { WindowInsets.displayCutout.getTop(this).toDp() }
    val asked = BookDress(
        look.size, look.font.tag, look.lines.height, look.margins.width, paper.ground, paper.ink, colors.accent, look.even, look.edges,
        turning = if (look.turning == Turning.INSTANT) "none" else look.turning.name.lowercase(), top = top.value.toInt(), pages = look.pages.tag,
    )
    SendMarks(state, pad, dark = paper.ground.luminance() < 0.3f)
    val sent = remember(state) { arrayOf(asked) }
    LaunchedEffect(asked, state.shown) {
        if (!state.shown || sent[0] == asked) return@LaunchedEffect
        sent[0] = asked
        turner.finish()
        state.ask(DocOrder.Dress(asked))
    }

    val place = state.place
    val page = place?.item ?: 0
    // A bookmark is on this page when its place is, however the pages are counted now.
    val onPage: (PageMark) -> Boolean = { p -> place != null && if (fixed) p.item == place.item else p.spot == place.mark || p.spot in place.held }
    pad.countedBy = look.counts
    LaunchedEffect(state.shown, state.attempt, pad.ready, pad.book.pages) { if (state.shown && pad.ready && !fixed) state.ask(DocOrder.Ribbons(pad.book.pages.map { it.spot }.filter { it.isNotEmpty() })) }
    fun jump(to: DocOrder) {
        place?.let { back = BookPlace.Back(it.mark, it.item) }
        turner.finish()
        state.ask(to)
    }
    // Taps and swipes alike: three the wrong way in a book bound on the right, with no proper turn between.
    val wrong = remember(state) { WrongWay() }
    fun tried(way: Int) {
        if (!backwards || !wrong.tried(way)) return
        val lines = WrongWay.lines(WrongWay.language(state.book?.language.orEmpty()))
        val (i, seen) = WrongWay.next(prefs.wrongWaySeen, lines.size) { it.random() }
        prefs.wrongWaySeen = seen
        vm.toast(lines[i])
    }
    fun step(way: Int) {
        if (state.picked != null) state.ask(DocOrder.Unpick)
        if (sheeted) zoom = Zoom()
        turner.go(way, turning, two)
        back = back?.turned()
    }
    SideEffect {
        state.onTurned = turner::turned
        state.onPeek = { peeked = it }
        state.onSheets = { pad.counted(it) }
        state.onJumped = { mark -> back = BookPlace.Back(mark, page) }
        state.onTap = { x, _ ->
            val way = if (scrolls) 0 else TurnRule.tap(x, backwards)
            if (state.picked != null) state.ask(DocOrder.Unpick) else if (pad.open != null) pad.open = null else if (way == 0) bars = !bars else { tried(way); step(way) }
        }
    }

    val saved = rememberSavedSpot(node.path.toString(), SpotKind.BOOK)
    val now by rememberUpdatedState(place to state.pages)
    SaveSpotOnLeave(node.path) {
        val (at, _) = now
        if (at == null) return@SaveSpotOnLeave
        val path = node.path.toString()
        ReadingSpots.of(context).left(path, SpotKind.BOOK, top = at.top, end = at.end) {
            val label = (if (at.label.isEmpty()) "" else at.label + " · ") + "page ${at.item + 1}"
            ReadingSpot(path, SpotKind.BOOK, item = at.item, within = at.whole, label = label, anchor = at.mark, stamp = node.mtime)
        }
    }

    // What the page looks like, and so whether a picture of it still stands.
    val name = listOf(place?.mark, asked, screen.orientation, find.words, state.found?.at)
    // The card that offers the last place goes by itself; until then it lies over the page too.
    var carded by remember(state) { mutableStateOf(true) }
    LaunchedEffect(saved, state.shown) { if (saved != null && state.shown) { delay(ReadingSpots.SHOWN_MS + 600); carded = false } }
    val covered = bars || find.open || back != null || pinched != null || saved != null && carded
    SideEffect { turner.name = name; turner.covered = covered }
    LaunchedEffect(name, covered, state.shown, turner.turn == null) {
        if (!state.shown || covered || scrolls || turning == Turning.INSTANT || turner.turn != null) return@LaunchedEffect
        // Once the page has settled: quick turns never wait for it.
        delay(200)
        turner.keep(name)
    }

    val focus = remember { FocusRequester() }
    val keys = look.volumeKeys && !scrolls && !find.open
    LaunchedEffect(keys, state.shown, bars, reading, contents, going) {
        if (!keys || !state.shown) return@LaunchedEffect
        // The page would keep the keys to itself.
        state.view?.isFocusable = false
        // please have the focus. please
        runCatching { focus.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .behindStatusBar()
            .background(paper.ground)
            .onPreviewKeyEvent { e ->
                val way = when (e.key) { Key.VolumeDown -> 1; Key.VolumeUp -> -1; else -> 0 }
                if (!keys || way == 0) return@onPreviewKeyEvent false
                // Both halves of the press are taken, or the volume would change with the page.
                if (e.type == KeyEventType.KeyDown) step(way)
                true
            }
            .focusRequester(focus)
            .focusable(keys),
    ) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
            val turn = turner.turn
            // Sliding back, the page comes in over the picture of the one it covers.
            val under = turn != null && turn.turning == Turning.SLIDE && turn.way < 0
            // Bug identified here: a pinch whose first finger had begun a turn zoomed the page behind the turn's picture,
            // unseen until the turn was taken back. The picture goes with it, unless it was taken of a page already zoomed.
            val flat = remember(turn) { zoom.scale == 1f }
            val along = if (!flat) Modifier else Modifier.graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.x * size.width
                translationY = zoom.y * size.height
            }
            if (turn != null && under) Canvas(Modifier.fillMaxSize().then(along)) { drawImage(turn.shot) }
            // Its highlights and the count of its sheets go in with it, and are there in a blink.
            if (pad.ready) ReaderView(
                state, DocEngines.Draw.BOOK, paper.ground,
                Modifier.fillMaxSize().graphicsLayer {
                    val t = turner.turn
                    translationX = if (t != null && t.way < 0 && t.turning == Turning.SLIDE && t.arrived) (turner.over - 1) * size.width * (if (backwards) -1 else 1) else 0f
                },
            ) {
                DocStart.Book(DocEngines.bookKind(node.name).orEmpty(), asked, mark = state.place?.mark.orEmpty(), onward = "Next chapter", sheets = pad.book.sheets)
            }
            if (turn != null && !under) Canvas(Modifier.fillMaxSize().then(along)) {
                // Until the next page has come, an empty one lies under the turn, never the one being left.
                if (!turn.arrived && turner.over > 0f) drawRect(paper.ground)
                drawTurn(turn, turner.over, backwards, paper.ground)
            }
            if (state.shown && !scrolls) {
                Box(
                    Modifier.fillMaxSize().fingers(
                        turner, turning, two, backwards, fixed || sheeted,
                        zoom = { zoom },
                        onZoom = { zoom = it; state.ask(DocOrder.Zoom(it.scale, it.x, it.y)) },
                        onTap = { x, y -> state.ask(if (state.picked != null) DocOrder.Unpick else DocOrder.Tap(x, y)) },
                        // Pages that are pictures have no words to hold.
                        onHold = { x, y -> if (!fixed) state.ask(DocOrder.Hold(x, y)) },
                        onBegin = { if (state.picked != null) state.ask(DocOrder.Unpick) },
                        onTurned = { back = back?.turned(); if (sheeted) zoom = Zoom() },
                        onTry = ::tried,
                        size = { look.size },
                        onSize = { percent, done ->
                            // The book itself follows the fingers. Let go where it began, it is only dressed as it was.
                            if (!done && percent != pinched) state.ask(DocOrder.Dress(asked.copy(size = percent), live = true))
                            pinched = if (done) null else percent
                            if (done) { if (percent != look.size) prefs.setBookLook(kept.copy(size = percent)) else state.ask(DocOrder.Dress(asked)) }
                        },
                    ),
                )
            }
            if (turn == null) PickLayer(vm, state, onward = !scrolls, marks = pad.takeIf { !fixed })
        }
        // A comic that couldn't be taken out of its archive says so itself: the engine only knows that nothing came.
        val trouble = comic?.trouble?.collectAsState()?.value
        if (trouble != null && !state.shown) {
            ReaderMessage("This comic can't be opened", trouble, onElsewhere = { vm.openExternally(node, force = true) }, onClose = vm::closeHandler)
        } else ReaderNotes(vm, node, state, plain = DocEngines.Draw.BOOK.plainly)
        if (state.shown && comic?.slow?.collectAsState()?.value == true) CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.accent, strokeWidth = 2.dp)

        // Seen through for the two frames a picture of the page is taken in, never taken away and put back.
        val aside = Modifier.graphicsLayer { alpha = if (turner.hiding) 0f else 1f }
        if (bars || find.open || !state.shown) {
            Column(aside.fillMaxWidth().then(if (state.shown) Modifier.background(scheme.background.copy(alpha = 0.96f)) else Modifier).belowStatusBar()) {
                ViewerBar(title = node.name, subtitle = node.path.parent?.path.orEmpty(), onClose = { vm.closeHandler() }) {
                    ViewerAction(DocIcons.Contents, "Contents", enabled = state.shown) { contents = true }
                    if (!fixed) {
                        ViewerAction(DocIcons.TextSize, "Reading", enabled = state.shown) { reading = true }
                        ViewerAction(FiletIcons.Search, "Search", active = find.open, enabled = state.shown) { find.toggle() }
                    }
                    ViewerMore(vm, node, ViewerKind.BOOK, viewHeading = if (comic != null) "For every comic" else "For every book", view = { close ->
                        val rows = if (comic != null) ViewerOption.COMIC else if (fixed) ViewerOption.PICTURE_BOOK else ViewerOption.BOOK
                        ViewerOptionEntries(prefs, rows, close, vm::toast)
                        if (!fixed && comic == null) PanelRow("More reading options", colors.accent, on = null, chevron = true) { close(); reading = true }
                    })
                }
                FindBar(find, state)
            }
        }
        if (bars && !find.open && place != null) {
            SeekPanel(
                state, place, peeked,
                onPeek = { state.ask(DocOrder.Peek(it.toDouble())) },
                onSeek = { jump(DocOrder.ToShare(it.toDouble())) },
                onPage = { going = true },
                scrolls = scrolls,
                ribbon = pad.book.pages.any(onPage),
                onRibbon = {
                    val there = pad.book.pages.filter(onPage)
                    if (there.isNotEmpty()) there.forEach(pad::page)
                    else pad.page(PageMark(place.item, if (fixed) "" else place.mark, place.label, if (fixed) place.whole else place.far, by = look.counts))
                },
                modifier = aside.align(Alignment.BottomCenter),
            )
        }
        back?.let { b ->
            BackPill(
                b.page + 1,
                onGo = { back = null; turner.finish(); state.ask(DocOrder.ToMark(b.mark)) },
                onStay = { back = null },
                modifier = aside.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp, bottom = if (bars && !find.open) 104.dp else 34.dp),
            )
        }
        pinched?.let {
            Text(
                "$it%", fontSize = 14.sp, color = colors.accent,
                modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(colors.raised).padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
        SpotCard(saved.takeIf { state.shown }, aside.align(Alignment.TopEnd).belowStatusBar().padding(top = if (bars || find.open) 56.dp else 0.dp)) { s ->
            carded = false
            turner.finish()
            state.ask(if (s.anchor.isEmpty()) DocOrder.ToShare(s.within.toDouble()) else DocOrder.ToMark(s.anchor))
        }
    }

    if (contents) {
        val list = state.contents
        val close = { contents = false }
        fun named(share: Float, item: Int, by: String) = when {
            fixed -> "Page ${item + 1}"
            look.pages == BookLook.Pages.PRINT && state.book?.printed == true -> ""
            // A sheet's number is known for what was marked on sheets like these. For the rest, how far in it is.
            sheeted -> if (by == look.counts) "Page ${item + 1}" else "${(share * 100).roundToInt()}%"
            else -> "Page ${BookPlace.pageAt(share, state.pages) + 1}"
        }
        ContentsDialog(
            sub = if (list.size == 1) "1 chapter" else "${list.size} chapters",
            rows = list.map { ContentsRow(it.title, it.depth, "page ${BookPlace.pageAt(it.at, state.pages) + 1}") },
            here = BookPlace.entryAt(list, place?.whole ?: 0f),
            onPick = { jump(DocOrder.ToMark(list[it].mark)) },
            onDismiss = close,
            more = listOfNotNull(
                if (fixed) null else marksTab(vm, pad, close, where = { m -> listOf(m.label, named(m.share, m.item, m.by)).filter { it.isNotEmpty() }.joinToString(" · ") }) { jump(DocOrder.See(it.id)) },
                pagesTab(pad, close, name = { named(it.share, it.item, it.by) }) { jump(if (it.spot.isEmpty()) DocOrder.ToShare((it.item + 0.02) / state.pages.coerceAtLeast(1)) else DocOrder.ToMark(it.spot)) },
            ),
        )
    }
    if (reading) ReadingSheet(kept, printed = state.book?.printed == true, onDismiss = { reading = false }) {
        // The page to go back to was numbered by the count that is left now.
        if (it.pages != kept.pages) back = null
        prefs.setBookLook(it)
    }
    if (going) {
        val print = look.pages == BookLook.Pages.PRINT && state.book?.printed == true
        GoToDialog("page", if (print) MOST_PRINTED else state.pages, onGo = {
            going = false
            jump(if (print) DocOrder.Paper("${it + 1}") else if (sheeted) DocOrder.Sheet(it) else DocOrder.ToShare((it + 0.02) / state.pages.coerceAtLeast(1)))
        }, onDismiss = { going = false }, open = print)
    }
    state.link?.let { url -> LinkSheet(url, onDismiss = { state.link = null }, say = { vm.toast(it) }) }
}

/** The largest number a printed page is asked for by. */
private const val MOST_PRINTED = 99_999

/** A page of pictures seen larger: [scale] times, moved by shares of the screen. */
internal data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    /** Two fingers went [by] times further apart about a spot, given from the middle, and moved by [dx], [dy]. Shares of the screen. */
    fun pinched(by: Float, mx: Float, my: Float, dx: Float, dy: Float): Zoom {
        val s = (scale * by).coerceIn(1f, 5f)
        val k = s / scale
        return Zoom(s, mx - (mx - dx - x) * k, my - (my - dy - y) * k).kept()
    }

    fun moved(dx: Float, dy: Float): Zoom = copy(x = x + dx, y = y + dy).kept()

    /** Inside its own edges, but not yet settled: what a gesture goes on from. */
    private fun kept(): Zoom = ((scale - 1) / 2).let { most -> copy(x = x.coerceIn(-most, most), y = y.coerceIn(-most, most)) }

    /** Never past the page's own edges, and exactly in place at its own size. */
    fun held(): Zoom {
        val s = scale.coerceIn(1f, 5f)
        val most = (s - 1) / 2
        return if (s < 1.02f) Zoom() else Zoom(s, x.coerceIn(-most, most), y.coerceIn(-most, most))
    }
}

/** How long a finger holds still before the word under it is selected. */
private const val HOLD_MS = 480L

/** One finger turns or taps; two change the text size, or make a page of pictures larger. */
@Composable
private fun Modifier.fingers(
    turner: PageTurner,
    turning: Turning,
    two: Boolean,
    backwards: Boolean,
    fixed: Boolean,
    zoom: () -> Zoom,
    onZoom: (Zoom) -> Unit,
    onTap: (Float, Float) -> Unit,
    onHold: (Float, Float) -> Unit,
    onBegin: () -> Unit,
    onTurned: () -> Unit,
    onTry: (Int) -> Unit,
    size: () -> Int,
    onSize: (Int, Boolean) -> Unit,
): Modifier {
    // The gesture outlives many changes of the look. Held as they were when it began, a pinch would write
    // back the paper and the font of the moment the page was opened.
    val zoomNow by rememberUpdatedState(zoom)
    val zoomed by rememberUpdatedState(onZoom)
    val tapped by rememberUpdatedState(onTap)
    val turned by rememberUpdatedState(onTurned)
    val trying by rememberUpdatedState(onTry)
    val holding by rememberUpdatedState(onHold)
    val begun by rememberUpdatedState(onBegin)
    val sizeNow by rememberUpdatedState(size)
    val resized by rememberUpdatedState(onSize)
    return pointerInput(turner, turning, two, backwards, fixed) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val w = this.size.width.toFloat()
            val h = this.size.height.toFloat()
            val speed = VelocityTracker()
            var way = 0
            var moved = false
            var pinched = false
            val fingers = Fingers()
            var from = zoomNow()
            var sized = 0
            var size = 0f
            var t = 0f
            var held = false
            while (true) {
                // Pages that are pictures have nothing to hold, and a finger resting on one may yet be joined by another.
                val still = !held && !moved && !pinched && !fixed
                // time left before this counts as holding
                val left = HOLD_MS - (SystemClock.uptimeMillis() - down.uptimeMillis)
                val event = when {
                    !still -> awaitPointerEvent()
                    left > 0 -> withTimeoutOrNull(left) { awaitPointerEvent() }
                    else -> null
                }
                if (event == null) {
                    held = true
                    holding((down.position.x / w).coerceIn(0f, 1f), (down.position.y / h).coerceIn(0f, 1f))
                    continue
                }
                // What is held is selected, and the rest of this touch is no turn, no tap and no pinch.
                if (held) {
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) break
                    continue
                }
                val on = event.changes.filter { it.pressed }
                val step = fingers.move(on.map { Fingers.Finger(it.id.value, it.position.x, it.position.y) })
                if (on.size >= 2) {
                    // A turn that had only begun is taken back: it was the first finger of a pinch.
                    if (way != 0) { turner.release(goes = false); way = 0; t = 0f }
                    if (!pinched) { from = zoomNow(); size = sizeNow().toFloat() }
                    pinched = true
                    moved = true
                    if (fixed) {
                        from = from.pinched(step.ratio, step.cx / w - 0.5f, step.cy / h - 0.5f, step.dx / w, step.dy / h)
                        zoomed(from.held())
                    } else {
                        size = (size * step.ratio).coerceIn(BookLook.SIZES.first().toFloat(), BookLook.SIZES.last().toFloat())
                        sized = BookLook.sizeOf(size)
                        resized(sized, false)
                    }
                    event.changes.forEach { it.consume() }
                    continue
                }
                val finger = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                val dx = finger.position.x - down.position.x
                val dy = finger.position.y - down.position.y
                if (on.isEmpty()) {
                    when {
                        way != 0 -> {
                            speed.addPosition(finger.uptimeMillis, finger.position)
                            val v = TurnRule.along(speed.calculateVelocity().x, w, way, backwards) - TurnRule.along(-speed.calculateVelocity().x, w, way, backwards)
                            val goes = TurnRule.goes(t, v)
                            turner.release(goes)
                            if (goes) { turned(); if (way > 0) trying(way) }
                        }
                        sized != 0 -> resized(sized, true)
                        !moved && fixed && SystemClock.uptimeMillis() - down.uptimeMillis > HOLD_MS -> Unit
                        !moved -> tapped((finger.position.x / w).coerceIn(0f, 1f), (finger.position.y / h).coerceIn(0f, 1f))
                        turning == Turning.INSTANT && !pinched && zoomNow().scale == 1f && abs(dx) > 30.dp.toPx() -> { val to = TurnRule.way(dx, backwards); trying(to); turner.go(to, turning, two); turned() }
                    }
                    finger.consume()
                    break
                }
                // The finger left over after a pinch moves the page about, and does nothing else.
                if (pinched) {
                    if (fixed) { from = from.moved(step.dx / w, step.dy / h); zoomed(from.held()) }
                    event.changes.forEach { it.consume() }
                    continue
                }
                if (!moved && hypot(dx, dy) > 8.dp.toPx()) {
                    moved = true
                    from = zoomNow()
                    if (from.scale == 1f && turning != Turning.INSTANT && abs(dx) > abs(dy)) {
                        val to = TurnRule.way(dx, backwards)
                        begun()
                        if (to < 0) trying(to)
                        if (turner.begin(to, turning, two)) way = to
                    }
                }
                if (way != 0) {
                    speed.addPosition(finger.uptimeMillis, finger.position)
                    t = TurnRule.along(dx, w, way, backwards)
                    turner.over = t
                } else if (moved && from.scale > 1f) {
                    from = from.moved(step.dx / w, step.dy / h)
                    zoomed(from.held())
                }
                finger.consume()
            }
        }
    }
}
