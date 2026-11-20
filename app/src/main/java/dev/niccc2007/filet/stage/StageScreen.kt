package dev.niccc2007.filet.stage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.NameDialog
import dev.niccc2007.filet.handlers.FocusStep
import dev.niccc2007.filet.handlers.VideoFocus
import dev.niccc2007.filet.handlers.noisyWatch
import dev.niccc2007.filet.home.CategoryQuery
import dev.niccc2007.filet.home.MediaCategory
import dev.niccc2007.filet.pick.PickFilter
import dev.niccc2007.filet.pick.PickResult
import dev.niccc2007.filet.pick.PickSpec
import dev.niccc2007.filet.ui.clearOfHoles
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One Stage, full screen: the bar, the board and its tiles. Edited as a working copy on every
 * gesture frame and saved 500 ms after the changes stop, and at once when it is left. See
 * docs/design/specs/filet-stage-spec.md, section 5.
 *
 * @param parked a pick this Stage started is running in the browser. The Stage stays composed,
 *   so nothing it holds is lost, but it takes no Back and plays nothing.
 * @param covered a viewer opened from one of its tiles is over it. The Stage pauses as a whole
 *   and lets every decoder go, so the viewer has them, and carries on when the viewer closes.
 */
@Composable
fun StageScreen(vm: BrowserViewModel, id: String, parked: Boolean, covered: Boolean) {
    // Clipped to its own box. Bug identified here: a Stage parked for a pick is laid out at zero
    // size, and its tiles are laid out at their own size whatever the room (so one larger than
    // the screen is not squeezed), so with nothing clipping them the videos went on drawing over
    // the picker as ghosts of the Stage.
    Box(Modifier.fillMaxSize().clipToBounds()) {
        // One composition per Stage. Bug identified here: opening another Stage while one was
        // composed (New Stage from a player opened on a tile) kept the screen and swapped its id,
        // so the first Stage's last save read the second one's state, which was still empty.
        key(id) { OneStage(vm, id, parked, covered) }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun OneStage(vm: BrowserViewModel, id: String, parked: Boolean, covered: Boolean) {
    val hub = vm.stages
    val entries by hub.store.entries.collectAsStateWithLifecycle()
    var stage by remember(id) { mutableStateOf<Stage?>(null) }
    LaunchedEffect(id) {
        hub.ensureLoaded()
        // A Stage deleted from under its own screen, or one that cannot be read: nothing to show.
        if (hub.store.get(id) == null) hub.close()
    }
    val stored = (entries.firstOrNull { it.id == id } as? StageEntry.Ok)?.stage
    LaunchedEffect(stored) { if (stage == null && stored != null) stage = stored }

    BackHandler(enabled = !parked && !covered) { hub.close() }
    val s = stage
    if (s == null) {
        Box(Modifier.fillMaxSize().background(BOARD))
        return
    }

    val context = LocalContext.current
    val players = remember(id) { StagePlayers() }
    val update: ((Stage) -> Stage) -> Unit = remember(id) { { f -> stage?.let { stage = f(it) } } }
    var gone by remember(id) { mutableStateOf(false) }

    // Leaving Filet follows the video player's Uninterruptible switch (decision 13).
    val uninterrupted by vm.prefs.videoUninterrupted.collectAsStateWithLifecycle()
    var away by remember { mutableStateOf(false) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watch = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> away = true
                Lifecycle.Event.ON_START -> away = false
                else -> Unit
            }
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }

    // One audio focus for the whole Stage, not one per tile (decision 14). Losing it holds the
    // Stage as a whole without touching any tile's own Play, so getting it back resumes exactly
    // the tiles that were playing.
    var focusHeld by remember { mutableStateOf(false) }
    val paused = parked || covered || (away && !uninterrupted) || focusHeld
    val audible = !paused && s.tiles.any { it.kind != TileKind.PICTURE && it.playing }
    val audibleNow by rememberUpdatedState(audible)
    val focus = remember(id) {
        VideoFocus(context, ignoring = { vm.prefs.videoUninterrupted.value }, playing = { audibleNow }) { step ->
            when (step) {
                FocusStep.PAUSE -> focusHeld = true
                FocusStep.RESUME -> focusHeld = false
                FocusStep.NONE -> Unit
            }
        }
    }
    LaunchedEffect(focus, audible, uninterrupted, focusHeld) {
        when {
            uninterrupted -> {
                focus.abandon()
                focusHeld = false
            }
            audible -> {
                focus.steps.forget()
                focus.request()
            }
            // Kept while held, so the focus coming back can still be heard.
            !focusHeld -> focus.abandon()
        }
    }
    DisposableEffect(focus) { onDispose { focus.abandon() } }
    LaunchedEffect(audible) {
        hub.setPlaying(if (audible) id else null)
        // Filet's own music player pauses when a Stage starts, as it does for the video player.
        if (audible && vm.playback.state.value.playing) vm.playback.pause()
    }
    // Headphones out, Bluetooth gone: the Stage pauses, whatever the setting says.
    DisposableEffect(id) {
        val noisy = noisyWatch(context) {
            focus.steps.forget()
            update { st -> st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = false) else it }) }
        }
        onDispose { noisy.close() }
    }

    // Saved after the changes stop, so a drag is one write and not sixty.
    LaunchedEffect(id) {
        snapshotFlow { stage }.filterNotNull().drop(1).debounce(SAVE_AFTER_MS).collect { latest ->
            if (!gone) hub.write { save(latest) }
        }
    }
    // Where each video and song has got to, every few seconds, so a crash loses at most that much.
    LaunchedEffect(id) {
        while (true) {
            delay(POSITIONS_EVERY_MS)
            val st = stage ?: continue
            if (players.engines.isEmpty()) continue
            stage = withPositions(st, players)
        }
    }
    // And when the Stage pauses as a whole, once its engines have let go.
    LaunchedEffect(paused) {
        if (paused) stage?.let { stage = withPositions(it, players) }
    }
    DisposableEffect(id) {
        onDispose {
            val last = stage
            if (last != null && !gone) {
                val final = withPositions(last, players)
                hub.write { save(final) }
            }
            players.releaseAll()
            if (hub.playing.value == id) hub.setPlaying(null)
        }
    }

    StageBoard(
        vm = vm,
        hub = hub,
        s = s,
        players = players,
        current = { stage },
        update = update,
        paused = paused,
        wake = { focusHeld = false },
        onDelete = {
            // Marked first: the save on leaving would otherwise write the Stage back after it.
            gone = true
            hub.close()
            hub.write { delete(id) }
        },
    )
}

/** [st] with each video and song where its player has it now. */
private fun withPositions(st: Stage, players: StagePlayers): Stage =
    st.copy(tiles = st.tiles.map { t -> players.position(t.id)?.let { t.copy(positionMs = it) } ?: t })

private const val SAVE_AFTER_MS = 500L
private const val POSITIONS_EVERY_MS = 5_000L

/** How long a tile's controls stay after the last touch on them. */
private const val CHROME_MS = 3_000L

/** Two taps on one tile this close together fill the screen with it. */
private const val DOUBLE_TAP_MS = 320L

/** The least and most a tile may be, in board units. */
private const val MIN_SIDE = 48f
private const val MAX_SIDE = 4000f

/** How near a corner a touch has to land to resize from it, in dp on screen. */
private const val GRIP_REACH = 26f

/** The bar height under the status bar, in dp, until it is measured. */
private const val BAR_HEIGHT = 52f

private const val TRAY_COUNT = 16

/** Where a tile menu opens, in pixels on screen. */
private class MenuAt(val id: String, val x: Float, val y: Float)

/** One tile filling the screen, and the view to go back to. */
private data class Filled(val id: String, val before: StageRules.View)

/** The last tap on the board, for telling a double tap. */
private class TapMemory {
    var id: String? = null
    var at = 0L
}

/** What the board gesture handler may do, read through one holder so it never acts on a stale copy. */
private class BoardActions(
    val stage: () -> Stage?,
    val selected: () -> String?,
    val update: ((Stage) -> Stage) -> Unit,
    val tap: (String?) -> Unit,
    val touch: (String) -> Unit,
    val guides: (List<StageRules.Guide>) -> Unit,
    val held: (String, Offset) -> Unit,
)

/** What a tile controls and ⋮ do. */
private class TileHandlers(
    val toggle: () -> Unit,
    val loop: () -> Unit,
    val mute: () -> Unit,
    val menu: () -> Unit,
    val seek: (Long) -> Unit,
    val fill: () -> Unit,
)

@Composable
private fun StageBoard(
    vm: BrowserViewModel,
    hub: StageHub,
    s: Stage,
    players: StagePlayers,
    current: () -> Stage?,
    update: ((Stage) -> Stage) -> Unit,
    paused: Boolean,
    wake: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = Filet.colors
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    var limit by remember { mutableIntStateOf(StageRules.LEAST_LIMIT) }
    LaunchedEffect(Unit) { limit = withContext(Dispatchers.IO) { StageLimit.of(vm.prefs) } }
    var boardW by remember { mutableFloatStateOf(0f) }
    var boardH by remember { mutableFloatStateOf(0f) }
    var barH by remember { mutableFloatStateOf(BAR_HEIGHT) }
    var selected by remember { mutableStateOf<String?>(null) }
    var guides by remember { mutableStateOf(emptyList<StageRules.Guide>()) }
    var tray by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var chromeFor by remember { mutableStateOf<String?>(null) }
    var chromeTick by remember { mutableIntStateOf(0) }
    var tileMenu by remember { mutableStateOf<MenuAt?>(null) }
    var filled by remember { mutableStateOf<Filled?>(null) }
    val lastTap = remember { TapMemory() }

    // The controls go a few seconds after the last touch on them, and stay while the ⋮ is open.
    LaunchedEffect(chromeFor, chromeTick, tileMenu) {
        if (chromeFor != null && tileMenu == null) {
            delay(CHROME_MS)
            chromeFor = null
        }
    }

    fun poke() {
        chromeTick++
    }

    fun editTile(id: String, f: (StageTile) -> StageTile) =
        update { st -> st.copy(tiles = st.tiles.map { if (it.id == id) f(it) else it }) }

    fun sounding(st: Stage) = st.tiles.filter { it.kind != TileKind.PICTURE }

    val wanted = s.tiles.filter { it.kind == TileKind.VIDEO && it.playing }.mapTo(HashSet()) { it.id }
    val budget = StageRules.budget(s.tiles, wanted, limit, players.lastTouched)
    val anyPlaying = !paused && sounding(s).any { it.playing }

    // Each file placed in turn, so each one lands clear of the ones before it; [done] after each.
    suspend fun placeAll(items: List<Pair<VNode, Long>>, done: () -> Unit) {
        for ((node, at) in items) {
            val kind = StageRules.kindOf(node.path.name, node.isDir)
            if (kind == null) {
                done()
                continue
            }
            val aspect = aspectOf(vm, node, kind)
            val (w, h) = StageRules.newSize(kind, aspect)
            val newId = StageHub.newId()
            update { st ->
                val onScreen = StageRules.visible(StageRules.View(st.boardX, st.boardY, st.zoom), boardW, boardH)
                val (x, y) = StageRules.place(onScreen, st.tiles.map(StageRules::bounds), w, h)
                val tile = StageTile(
                    id = newId, path = node.path.toString(), kind = kind,
                    x = x, y = y, w = w, h = h, z = (st.tiles.maxOfOrNull { it.z } ?: 0) + 1,
                    positionMs = at,
                )
                st.copy(tiles = st.tiles + tile)
            }
            players.touch(newId)
            done()
        }
    }

    // Files land one after another. [arriving] files the Stage did not get to before it went
    // (closed while they were still being measured) are queued for it again, so they land the
    // next time it opens instead of being lost with the screen.
    fun add(items: List<Pair<VNode, Long>>, arriving: Boolean = false) {
        scope.launch {
            var placed = 0
            try {
                placeAll(items) { placed++ }
            } catch (gone: kotlinx.coroutines.CancellationException) {
                if (arriving && placed < items.size) {
                    hub.bring(s.id, items.drop(placed).map { (n, at) -> StageHub.Arrival(n.path.toString(), at) })
                }
                throw gone
            }
            wake()
        }
    }

    // Files brought from outside: Add to Stage, Move to Stage. Placed once the board has a size.
    val arrived by hub.arrived.collectAsStateWithLifecycle()
    LaunchedEffect(boardW > 0f, arrived, s.id) {
        if (boardW <= 0f) return@LaunchedEffect
        val waiting = hub.take(s.id)
        if (waiting.isEmpty()) return@LaunchedEffect
        val nodes = withContext(Dispatchers.IO) {
            waiting.mapNotNull { a -> runCatching { vm.vfs.stat(VPath.parse(a.path)) }.getOrNull()?.let { it to a.positionMs } }
        }
        dev.niccc2007.filet.log.FiletLog.i("stage", "arrived on ${s.id}: ${waiting.size} brought, ${nodes.size} found")
        if (nodes.size < waiting.size) vm.toast(StageWays.missing(waiting.size - nodes.size))
        add(nodes, arriving = true)
    }

    fun pick() {
        tray = false
        vm.pick(
            PickSpec(
                title = "Choose videos, pictures and songs for ${s.name}",
                want = PickSpec.Want.FILES,
                accept = PickFilter.StageMedia,
                confirmLabel = "Add",
                subject = s.name,
            ),
        ) { result ->
            val paths = (result as? PickResult.Picked)?.paths ?: return@pick
            scope.launch {
                val nodes = withContext(Dispatchers.IO) { paths.mapNotNull { runCatching { vm.vfs.stat(it) }.getOrNull() } }
                add(nodes.map { it to 0L })
            }
        }
    }

    fun fill(id: String) {
        val st = current() ?: return
        val t = st.tiles.firstOrNull { it.id == id } ?: return
        val b = StageRules.bounds(t)
        if (boardW <= 0f || b.width <= 0f || b.height <= 0f) return
        val z = minOf(boardW / b.width, boardH / b.height)
        val was = filled
        filled = if (was == null) Filled(id, StageRules.View(st.boardX, st.boardY, st.zoom)) else was.copy(id = id)
        update { it.copy(boardX = boardW / 2f - b.cx * z, boardY = boardH / 2f - b.cy * z, zoom = z) }
        selected = id
        chromeFor = id
        poke()
    }

    fun unfill() {
        val f = filled ?: return
        filled = null
        update { it.copy(boardX = f.before.boardX, boardY = f.before.boardY, zoom = f.before.zoom) }
    }
    BackHandler(enabled = filled != null) { unfill() }

    fun tap(id: String?) {
        val now = System.currentTimeMillis()
        if (id != null && lastTap.id == id && now - lastTap.at < DOUBLE_TAP_MS) {
            lastTap.id = null
            if (filled?.id == id) unfill() else fill(id)
            return
        }
        lastTap.id = id
        lastTap.at = now
        selected = id
        chromeFor = id
        if (id != null) poke()
    }

    fun toggle(id: String) {
        val t = current()?.tiles?.firstOrNull { it.id == id } ?: return
        if (!t.playing) {
            players.touch(id)
            wake()
        }
        editTile(id) { it.copy(playing = !it.playing) }
        poke()
    }

    fun ended(id: String) {
        players.seek(id, 0L)
        editTile(id) { it.copy(playing = false, positionMs = 0L) }
    }

    fun menuAt(t: StageTile) {
        val st = current() ?: return
        val (x, y) = corners(t)[1]
        tileMenu = MenuAt(t.id, (x * st.zoom + st.boardX) * density, (y * st.zoom + st.boardY) * density)
    }

    fun handlers(t: StageTile) = TileHandlers(
        toggle = { toggle(t.id) },
        loop = { editTile(t.id) { it.copy(loop = !it.loop) }; poke() },
        mute = { editTile(t.id) { it.copy(muted = !it.muted) }; poke() },
        menu = { menuAt(t) },
        seek = { ms -> players.seek(t.id, ms); editTile(t.id) { it.copy(positionMs = ms) }; poke() },
        fill = { if (filled?.id == t.id) unfill() else fill(t.id) },
    )

    val actions = rememberUpdatedState(
        BoardActions(
            // The live copy, not this composition one: between two frames of a drag the board has
            // already moved, and a handler reading the older one would lose the step.
            stage = current,
            selected = { selected },
            update = update,
            tap = { tap(it) },
            touch = { players.touch(it) },
            guides = { guides = it },
            held = { id, at ->
                selected = id
                tileMenu = MenuAt(id, at.x, at.y)
            },
        ),
    )

    Box(Modifier.fillMaxSize().background(BOARD)) {
        // The board: everything under the bar.
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { boardW = it.width / density; boardH = it.height / density }
                .drawBehind { drawGround(s, density) }
                .pointerInput(Unit) { boardGestures(actions) },
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    translationX = s.boardX * density
                    translationY = s.boardY * density
                    scaleX = s.zoom
                    scaleY = s.zoom
                    transformOrigin = TransformOrigin(0f, 0f)
                },
            ) {
                for (t in s.tiles.sortedBy { it.z }) {
                    key(t.id) {
                        val volume = if (s.allMuted || t.muted) 0f else t.volume
                        val live = !paused && t.id in budget.play
                        val h = handlers(t)
                        Box(
                            Modifier
                                .offset((t.x - t.w / 2f).dp, (t.y - t.h / 2f).dp)
                                // Laid out at its own size even when larger than the screen: a
                                // tile clamped to the screen would be centred on it instead.
                                .wrapContentSize(Alignment.TopStart, unbounded = true)
                                .requiredSize(t.w.dp, t.h.dp)
                                .graphicsLayer { rotationZ = t.turn }
                                .clip(RoundedCornerShape(3.dp)),
                        ) {
                            when (t.kind) {
                                TileKind.VIDEO -> VideoTile(
                                    vm, t, players,
                                    live = live,
                                    waiting = !paused && t.id in budget.wait,
                                    limit = limit,
                                    volume = volume,
                                    modifier = Modifier.fillMaxSize(),
                                    onEnded = { ended(t.id) },
                                )
                                TileKind.PICTURE -> PictureTile(vm, t, Modifier.fillMaxSize())
                                TileKind.SONG -> SongTile(
                                    vm, t, players,
                                    live = !paused,
                                    volume = volume,
                                    modifier = Modifier.fillMaxSize(),
                                    onToggle = h.toggle,
                                    onLoop = h.loop,
                                    onMute = h.mute,
                                    onMenu = h.menu,
                                    onEnded = { ended(t.id) },
                                )
                            }
                            if (chromeFor == t.id && t.kind != TileKind.SONG) TileChrome(t, s.zoom, players, live, h)
                        }
                    }
                }
            }
            // The selected tile outline and corners, and the snap guides, at screen scale.
            Canvas(Modifier.fillMaxSize()) {
                val sel = s.tiles.firstOrNull { it.id == selected }
                val toScreen = { bx: Float, by: Float -> Offset((bx * s.zoom + s.boardX) * density, (by * s.zoom + s.boardY) * density) }
                if (sel != null && filled == null) {
                    val pts = corners(sel).map { (x, y) -> toScreen(x, y) }
                    for (i in pts.indices) drawLine(colors.accent, pts[i], pts[(i + 1) % pts.size], strokeWidth = 2.dp.toPx())
                    val half = 5.dp.toPx()
                    for (p in pts) {
                        drawRect(BOARD, Offset(p.x - half, p.y - half), Size(half * 2, half * 2))
                        drawRect(colors.accent, Offset(p.x - half, p.y - half), Size(half * 2, half * 2), style = Stroke(2.dp.toPx()))
                    }
                }
                for (g in guides) {
                    if (g.vertical) {
                        val x = (g.at * s.zoom + s.boardX) * density
                        drawLine(colors.warn, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    } else {
                        val y = (g.at * s.zoom + s.boardY) * density
                        drawLine(colors.warn, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    }
                }
            }
            if (s.tiles.isEmpty()) EmptyBoard(onAdd = { tray = true })
        }

        if (filled == null) {
            StageBar(
                s = s,
                playing = anyPlaying,
                onBack = { hub.close() },
                onRename = { renaming = true },
                onPlayAll = {
                    if (anyPlaying) {
                        update { st -> st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = false) else it }) }
                    } else {
                        wake()
                        update { st -> st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = true) else it }) }
                    }
                },
                onMuteAll = { update { it.copy(allMuted = !it.allMuted) } },
                onRestart = {
                    players.rewindAll()
                    wake()
                    update { st ->
                        st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = true, positionMs = 0L) else it })
                    }
                },
                onFit = {
                    if (s.tiles.isNotEmpty()) {
                        val v = StageRules.fitAll(s.tiles.map(StageRules::bounds), boardW, boardH - barH, StageRules.FIT_MARGIN)
                        update { it.copy(boardX = v.boardX, boardY = v.boardY + barH, zoom = v.zoom) }
                    }
                },
                menu = menu,
                onMenu = { menu = it },
                onAdd = { tray = true },
                onStopAll = {
                    players.rewindAll()
                    update { st ->
                        st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = false, positionMs = 0L) else it })
                    }
                },
                onDelete = { deleting = true },
                onHeight = { barH = it / density },
            )
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .clearOfHoles()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${(s.zoom * 100).roundToInt()}%",
                    color = Color(0xFFE9E7E1).copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xCC1A1A18)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(colors.accent).clickable { tray = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(FiletIcons.Plus, "Add", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(24.dp))
                }
            }
        }

        tileMenu?.let { at ->
            val t = s.tiles.firstOrNull { it.id == at.id }
            if (t == null) {
                tileMenu = null
            } else {
                Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
                    TileMenu(
                        vm, t,
                        onDismiss = { tileMenu = null },
                        edit = { f -> editTile(t.id, f) },
                        front = { update { st -> st.copy(tiles = st.tiles.map { if (it.id == t.id) it.copy(z = (st.tiles.maxOf { x -> x.z }) + 1) else it }) } },
                        fillScreen = { fill(t.id) },
                        open = {
                            scope.launch {
                                val node = withContext(Dispatchers.IO) { runCatching { vm.vfs.stat(VPath.parse(t.path)) }.getOrNull() }
                                if (node != null) vm.openNode(node)
                            }
                        },
                        details = {
                            scope.launch {
                                val node = withContext(Dispatchers.IO) { runCatching { vm.vfs.stat(VPath.parse(t.path)) }.getOrNull() }
                                if (node != null) vm.showProperties(node)
                            }
                        },
                        remove = {
                            update { st -> st.copy(tiles = st.tiles.filter { it.id != t.id }) }
                            players.frames.remove(t.id)
                            players.positions.remove(t.id)
                            players.durations.remove(t.id)
                            if (selected == t.id) selected = null
                        },
                    )
                }
            }
        }

        if (tray) {
            AddTray(
                s.name,
                onAdd = { nodes -> tray = false; add(nodes.map { it to 0L }) },
                onPick = { pick() },
                onClose = { tray = false },
            )
        }
    }

    if (renaming) {
        NameDialog(title = "Rename Stage", initial = s.name, confirm = "Rename", onDismiss = { renaming = false }) { name ->
            renaming = false
            name.trim().takeIf { it.isNotEmpty() }?.let { clean -> update { it.copy(name = clean) } }
        }
    }
    if (deleting) {
        Dlg(onDismiss = { deleting = false }) {
            DlgHeader(icon = FiletIcons.Delete, title = "Delete ${s.name}?", sub = counts(s), tone = DlgTone.BAD, onClose = { deleting = false })
            DlgBody { DlgCaption("The Stage goes. Its videos, pictures and songs stay where they are.") }
            DlgFooter {
                DlgBtn("Cancel") { deleting = false }
                DlgBtn("Delete", kind = BtnKind.DANGER) {
                    deleting = false
                    onDelete()
                }
            }
        }
    }
}

/**
 * A tile controls, at a fixed size on screen whatever the zoom: drawn at the tile width as the
 * screen shows it, then scaled back by the zoom, so a button is a finger wide on a tile zoomed out
 * to a quarter. Which controls show is [StageRules.controlsFor] on that width.
 */
@Composable
private fun TileChrome(t: StageTile, zoom: Float, players: StagePlayers, live: Boolean, on: TileHandlers) {
    val w = t.w * zoom
    val set = StageRules.controlsFor(w)
    val ink = Color.White.copy(alpha = 0.95f)
    val accent = Filet.colors.accent
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .graphicsLayer {
                    scaleX = 1f / zoom
                    scaleY = 1f / zoom
                    transformOrigin = TransformOrigin(1f, 0f)
                }
                .padding(3.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f)),
        ) {
            SmallButton(FiletIcons.More, "More", ink, on.menu)
        }
        if (t.kind == TileKind.VIDEO) {
            val position = rememberPosition(players, t.id, t.playing && live)
            val duration = players.durations[t.id] ?: 0L
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .requiredWidth(w.dp)
                    .graphicsLayer {
                        scaleX = 1f / zoom
                        scaleY = 1f / zoom
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                    .padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 2.dp),
            ) {
                if (StageRules.Control.SEEK in set) {
                    SeekLine(
                        fraction = if (duration > 0) position / duration.toFloat() else 0f,
                        onSeek = { f -> if (duration > 0) on.seek((f * duration).toLong()) },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallButton(if (t.playing) FiletIcons.Pause else FiletIcons.PlaySolid, if (t.playing) "Pause" else "Play", ink, on.toggle)
                    if (StageRules.Control.TIME in set) {
                        Text("${clock(position.toLong())} / ${clock(duration)}", color = ink, fontSize = 11.sp, maxLines = 1)
                    }
                    Spacer(Modifier.weight(1f))
                    if (StageRules.Control.LOOP in set) {
                        SmallButton(FiletIcons.Repeat, "Loop", if (t.loop) accent else ink.copy(alpha = 0.45f), on.loop)
                    }
                    if (StageRules.Control.MUTE in set) {
                        SmallButton(if (t.muted) FiletIcons.VolumeOff else FiletIcons.Volume, if (t.muted) "Unmute" else "Mute", ink, on.mute)
                    }
                    if (StageRules.Control.TIME in set) SmallButton(FiletIcons.Stretch, "Fill the screen", ink, on.fill)
                }
            }
        }
    }
}

/** A tile ⋮, by kind, as the mock section 1 lists them. A missing file offers only Take off. */
@Composable
private fun TileMenu(
    vm: BrowserViewModel,
    t: StageTile,
    onDismiss: () -> Unit,
    edit: ((StageTile) -> StageTile) -> Unit,
    front: () -> Unit,
    fillScreen: () -> Unit,
    open: () -> Unit,
    details: () -> Unit,
    remove: () -> Unit,
) {
    val found = rememberFound(vm, t.path)
    val missing = found != null && found.node == null
    val colors = Filet.colors
    PopMenu(expanded = true, onDismiss = onDismiss, below = 0.dp) {
        Text(
            VPath.parse(t.path).name,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.fg2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 230.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        )
        if (!missing) {
            if (t.kind != TileKind.PICTURE) {
                PopRow(FiletIcons.Repeat, "Loop", checked = t.loop) { edit { it.copy(loop = !it.loop) } }
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(FiletIcons.Volume, null, tint = colors.fg2, modifier = Modifier.size(16.dp))
                    Slider(
                        value = if (t.muted) 0f else t.volume,
                        onValueChange = { v -> edit { it.copy(volume = v, muted = false) } },
                        modifier = Modifier.width(140.dp).padding(horizontal = 6.dp),
                    )
                    Text("${((if (t.muted) 0f else t.volume) * 100).roundToInt()}%", fontSize = 11.sp, color = colors.fg3)
                }
                PopRow(if (t.muted) FiletIcons.VolumeOff else FiletIcons.Volume, if (t.muted) "Unmute" else "Mute") {
                    edit { it.copy(muted = !it.muted) }
                }
                PopRow(FiletIcons.Timer, "Speed", detail = speedLabel(t.speed)) { edit { it.copy(speed = nextSpeed(it.speed)) } }
                PopSeparator()
            }
            if (t.kind != TileKind.SONG) {
                PopRow(FiletIcons.RotateRight, "Turn 90°") { edit { it.copy(turn = turnedBy90(it.turn)) } }
                PopRow(FiletIcons.Crop, "Fill the tile", detail = if (t.fill) "Fill" else "Fit") { edit { it.copy(fill = !it.fill) } }
                PopRow(FiletIcons.Layers, "Bring to front") { front(); onDismiss() }
                PopRow(FiletIcons.Stretch, "Fill the screen") { onDismiss(); fillScreen() }
                PopSeparator()
            }
            PopRow(FiletIcons.Open, if (t.kind == TileKind.PICTURE) "Open in the viewer" else "Open in the player") { onDismiss(); open() }
            if (t.kind != TileKind.SONG) PopRow(FiletIcons.Info, "Details") { onDismiss(); details() }
        }
        PopRow(FiletIcons.Close, "Take off the Stage", danger = true) { onDismiss(); remove() }
    }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** The next speed up, round to the slowest after the fastest. */
internal fun nextSpeed(now: Float): Float = SPEEDS.firstOrNull { it > now + 0.01f } ?: SPEEDS.first()

internal fun speedLabel(speed: Float): String =
    (if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString().trimEnd('0')) + "×"

/** A quarter turn on, kept between -180 and 180 and snapped to the square. */
internal fun turnedBy90(turn: Float): Float {
    var t = (turn + 90f) % 360f
    if (t > 180f) t -= 360f
    if (t <= -180f) t += 360f
    return StageRules.snapAngle(t)
}

@Composable
private fun StageBar(
    s: Stage,
    playing: Boolean,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onPlayAll: () -> Unit,
    onMuteAll: () -> Unit,
    onRestart: () -> Unit,
    onFit: () -> Unit,
    menu: Boolean,
    onMenu: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onStopAll: () -> Unit,
    onDelete: () -> Unit,
    onHeight: (Int) -> Unit,
) {
    val ink = Color(0xFFE9E7E1)
    val sounds = s.tiles.any { it.kind != TileKind.PICTURE }
    Row(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .background(Color(0xE6121211))
            .windowInsetsPadding(WindowInsets.statusBars)
            .clearOfHoles()
            .height(BAR_HEIGHT.dp)
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarIcon(FiletIcons.Back, "Back", ink, onBack)
        Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClick = onRename).padding(horizontal = 4.dp, vertical = 2.dp)) {
            Text(s.name, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(counts(s), color = ink.copy(alpha = 0.6f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (sounds) {
            BarIcon(if (playing) FiletIcons.Pause else FiletIcons.PlaySolid, if (playing) "Pause all" else "Play all", ink, onPlayAll)
            BarIcon(if (s.allMuted) FiletIcons.VolumeOff else FiletIcons.Volume, if (s.allMuted) "Unmute all" else "Mute all", ink, onMuteAll)
            BarIcon(FiletIcons.Refresh, "Restart together", ink, onRestart)
        }
        BarIcon(FiletIcons.Expand, "Fit all", ink, onFit)
        Box {
            BarIcon(FiletIcons.More, "More", ink) { onMenu(true) }
            PopMenu(expanded = menu, onDismiss = { onMenu(false) }) {
                PopRow(FiletIcons.Plus, "Add") { onMenu(false); onAdd() }
                PopRow(FiletIcons.Rename, "Rename") { onMenu(false); onRename() }
                if (sounds) PopRow(FiletIcons.Undo, "Stop all", detail = "Every tile back to its start") { onMenu(false); onStopAll() }
                PopSeparator()
                PopRow(FiletIcons.Delete, "Delete Stage", danger = true) { onMenu(false); onDelete() }
            }
        }
    }
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Icon(icon, label, tint = tint, modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick).padding(10.dp))
}

@Composable
private fun EmptyBoard(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Nothing on this Stage yet", color = Color(0xFFE9E7E1), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Add videos, pictures and songs. Drag to move, pinch to size and turn, tap for controls.",
            color = Color(0xFFE9E7E1).copy(alpha = 0.6f),
            fontSize = 12.5.sp,
            textAlign = TextAlign.Center,
        )
        Box(
            Modifier.clip(RoundedCornerShape(18.dp)).background(Filet.colors.accent).clickable(onClick = onAdd)
                .padding(horizontal = 18.dp, vertical = 9.dp),
        ) {
            Text("Add", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/**
 * What to add: the newest videos and pictures on the phone, ticked with a tap and added together,
 * and Filet's own picker for anything else, songs included.
 */
@Composable
private fun AddTray(name: String, onAdd: (List<VNode>) -> Unit, onPick: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    var videos by remember { mutableStateOf<List<VNode>?>(null) }
    var pictures by remember { mutableStateOf<List<VNode>?>(null) }
    val chosen = remember { mutableStateListOf<VNode>() }
    LaunchedEffect(Unit) {
        videos = withContext(Dispatchers.IO) { runCatching { CategoryQuery.read(context, MediaCategory.VIDEOS, TRAY_COUNT) }.getOrDefault(emptyList()) }
        pictures = withContext(Dispatchers.IO) { runCatching { CategoryQuery.read(context, MediaCategory.IMAGES, TRAY_COUNT) }.getOrDefault(emptyList()) }
    }
    val colors = Filet.colors
    val pickOne: (VNode) -> Unit = { n -> if (chosen.any { it.path == n.path }) chosen.removeAll { it.path == n.path } else chosen += n }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)).clickable(onClick = onClose), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(colors.raised)
                .clickable(enabled = false) {}
                .windowInsetsPadding(WindowInsets.navigationBars)
                .clearOfHoles()
                .padding(vertical = 12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Add to $name", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(FiletIcons.Close, "Close", tint = colors.fg2, modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClose).padding(10.dp))
            }
            Text(
                "Tap to pick, then Add. Each lands in the free space nearest the middle of the screen.",
                fontSize = 12.sp,
                color = colors.fg3,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            TrayRow("Recent videos", videos, chosen, pickOne)
            TrayRow("Recent pictures", pictures, chosen, pickOne)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPick).padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(FiletIcons.Folder, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Browse files", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text("Filet's own picker: videos, pictures, songs", fontSize = 11.5.sp, color = colors.fg3)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                Text(
                    "Cancel",
                    fontSize = 13.sp,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClose).padding(horizontal = 16.dp, vertical = 9.dp),
                )
                val n = chosen.size
                Text(
                    if (n == 0) "Add" else "Add $n",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (n == 0) colors.fg3 else MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp))
                        .background(if (n == 0) colors.sel else colors.accent)
                        .clickable(enabled = n > 0) { onAdd(chosen.toList()) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun TrayRow(title: String, nodes: List<VNode>?, chosen: List<VNode>, onTap: (VNode) -> Unit) {
    val colors = Filet.colors
    Text(
        title.uppercase(), fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold, color = colors.fg3,
        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 6.dp),
    )
    when {
        nodes == null -> Spacer(Modifier.height(72.dp))
        nodes.isEmpty() -> Text("None on this phone.", fontSize = 12.sp, color = colors.fg3, modifier = Modifier.padding(horizontal = 16.dp))
        else -> LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(nodes, key = { it.path.toString() }) { n ->
                val on = chosen.any { it.path == n.path }
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                        .then(if (on) Modifier.border(BorderStroke(2.dp, colors.accent), RoundedCornerShape(8.dp)) else Modifier)
                        .clickable { onTap(n) },
                ) {
                    FileThumb(n, 72.dp, colors.fg2)
                    if (on) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp).clip(CircleShape).background(colors.accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp))
                        }
                    }
                }
            }
        }
    }
}

/** The four corners of [t] on the board, in order round it. */
private fun corners(t: StageTile): List<Pair<Float, Float>> {
    val r = Math.toRadians(t.turn.toDouble())
    val c = cos(r).toFloat()
    val sn = sin(r).toFloat()
    return CORNERS.map { (sx, sy) ->
        val lx = sx * t.w / 2f
        val ly = sy * t.h / 2f
        (t.x + lx * c - ly * sn) to (t.y + lx * sn + ly * c)
    }
}

private val CORNERS = listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)

/** The tile under a point on the board, topmost first, by its turned shape. */
private fun hitTile(tiles: List<StageTile>, bx: Float, by: Float): StageTile? =
    tiles.sortedByDescending { it.z }.firstOrNull { t ->
        val r = Math.toRadians(-t.turn.toDouble())
        val dx = bx - t.x
        val dy = by - t.y
        val lx = dx * cos(r) - dy * sin(r)
        val ly = dx * sin(r) + dy * cos(r)
        abs(lx) <= t.w / 2f && abs(ly) <= t.h / 2f
    }

/** The dotted ground, drawn at the board scale so the dots move and zoom with it. */
private fun DrawScope.drawGround(s: Stage, density: Float) {
    var step = StageRules.GRID * s.zoom * density
    while (step < 14f * density) step *= 2f
    val ox = ((s.boardX * density) % step + step) % step
    val oy = ((s.boardY * density) % step + step) % step
    val dots = ArrayList<Offset>()
    var x = ox
    while (x < size.width) {
        var y = oy
        while (y < size.height) {
            dots += Offset(x, y)
            y += step
        }
        x += step
    }
    drawPoints(dots, PointMode.Points, Color.White.copy(alpha = 0.10f), strokeWidth = 1.6f * density)
}

/**
 * The board one gesture handler. A touch on the empty dark drives the board: one finger moves
 * it, two zoom it about their middle. A touch on a tile drives the tile: one finger drags it with
 * snapping, two move, size and turn it at once. A touch on a selected tile corner resizes it from
 * there, the opposite corner still. A tap selects and shows the controls; two taps fill the screen
 * with the tile; a hold opens its ⋮.
 *
 * A touch a tile control has taken (a button, the seek line) is left to it.
 *
 * Everything is read through [actions], never captured: a `pointerInput` restarts only when its
 * keys change, so a handler holding the tile list directly would act on the board as it was when
 * the screen opened. See check-deadswitch.
 */
private suspend fun PointerInputScope.boardGestures(actions: androidx.compose.runtime.State<BoardActions>) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.isConsumed) return@awaitEachGesture
        val a = actions.value
        val st0 = a.stage() ?: return@awaitEachGesture
        val d = density
        val bx0 = (down.position.x / d - st0.boardX) / st0.zoom
        val by0 = (down.position.y / d - st0.boardY) / st0.zoom
        val sel = st0.tiles.firstOrNull { it.id == a.selected() }
        val corner = sel?.let { t ->
            corners(t).indexOfFirst { (x, y) ->
                val sx = (x * st0.zoom + st0.boardX) * d
                val sy = (y * st0.zoom + st0.boardY) * d
                (Offset(sx, sy) - down.position).getDistance() <= GRIP_REACH * d
            }.takeIf { it >= 0 }?.let { i -> CORNERS[i] }
        }
        val hit = if (corner != null) sel else hitTile(st0.tiles, bx0, by0)
        hit?.let { a.touch(it.id) }

        var rawX = hit?.x ?: 0f
        var rawY = hit?.y ?: 0f
        var rawW = hit?.w ?: 0f
        var rawH = hit?.h ?: 0f
        var rawTurn = hit?.turn ?: 0f
        var localX = 0f
        var localY = 0f
        var moved = false
        var travel = 0f
        var held = false
        var theirs = false
        val downAt = System.currentTimeMillis()
        val holdMs = viewConfiguration.longPressTimeoutMillis

        while (true) {
            val event = if (!moved && !held) {
                val left = holdMs - (System.currentTimeMillis() - downAt)
                if (left <= 0) null else withTimeoutOrNull(left) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) {
                held = true
                hit?.let { actions.value.held(it.id, down.position) }
                continue
            }
            if (!moved && event.changes.any { it.isConsumed }) {
                theirs = true
                break
            }
            if (event.changes.none { it.pressed }) break
            if (held) {
                event.changes.forEach { it.consume() }
                continue
            }
            val pan = event.calculatePan()
            val zoomBy = event.calculateZoom()
            val turnBy = event.calculateRotation()
            val pointers = event.changes.count { it.pressed }
            if (!moved) {
                travel += pan.getDistance()
                if (travel > viewConfiguration.touchSlop || pointers > 1) moved = true else continue
            }
            val now = actions.value
            val st = now.stage() ?: break
            when {
                hit == null -> {
                    val c = event.calculateCentroid(useCurrent = false)
                    val z = (st.zoom * zoomBy).coerceIn(StageRules.MIN_ZOOM, maxOf(StageRules.MAX_ZOOM, st.zoom))
                    val k = z / st.zoom
                    val cx = c.x / d
                    val cy = c.y / d
                    val nx = cx - (cx - st.boardX) * k + pan.x / d
                    val ny = cy - (cy - st.boardY) * k + pan.y / d
                    now.update { it.copy(boardX = nx, boardY = ny, zoom = z) }
                }
                corner != null -> {
                    val ux = pan.x / d / st.zoom
                    val uy = pan.y / d / st.zoom
                    val r = Math.toRadians(-hit.turn.toDouble())
                    localX += (ux * cos(r) - uy * sin(r)).toFloat()
                    localY += (ux * sin(r) + uy * cos(r)).toFloat()
                    val (sx, sy) = corner
                    val nw: Float
                    val nh: Float
                    if (hit.kind == TileKind.SONG) {
                        nw = (hit.w + sx * localX).coerceIn(MIN_SIDE * 2f, MAX_SIDE)
                        nh = hit.h
                    } else {
                        val k = 1f + (sx * localX * hit.w + sy * localY * hit.h) / (hit.w * hit.w + hit.h * hit.h)
                        val least = MIN_SIDE / minOf(hit.w, hit.h)
                        val most = MAX_SIDE / maxOf(hit.w, hit.h)
                        val kk = k.coerceIn(least, most)
                        nw = hit.w * kk
                        nh = hit.h * kk
                    }
                    val dxl = sx * (nw - hit.w) / 2f
                    val dyl = sy * (nh - hit.h) / 2f
                    val t = Math.toRadians(hit.turn.toDouble())
                    val cx = hit.x + (dxl * cos(t) - dyl * sin(t)).toFloat()
                    val cy = hit.y + (dxl * sin(t) + dyl * cos(t)).toFloat()
                    now.update { s2 -> s2.copy(tiles = s2.tiles.map { if (it.id == hit.id) it.copy(x = cx, y = cy, w = nw, h = nh) else it }) }
                }
                else -> {
                    rawX += pan.x / d / st.zoom
                    rawY += pan.y / d / st.zoom
                    if (pointers > 1) {
                        rawTurn += turnBy
                        val longest = maxOf(rawW, rawH) * zoomBy
                        val shortest = minOf(rawW, rawH) * zoomBy
                        if (longest <= MAX_SIDE && shortest >= MIN_SIDE) {
                            rawW *= zoomBy
                            if (hit.kind != TileKind.SONG) rawH *= zoomBy
                        }
                    }
                    val turn = if (hit.kind == TileKind.SONG) 0f else StageRules.snapAngle(rawTurn)
                    val probe = StageRules.bounds(hit.copy(x = rawX, y = rawY, w = rawW, h = rawH, turn = turn))
                    val others = st.tiles.filter { it.id != hit.id }.map(StageRules::bounds)
                    val snapped = StageRules.snap(probe, others, StageRules.GRID, StageRules.SNAP_REACH_DP / st.zoom)
                    now.guides(snapped.guides)
                    val x = rawX + (snapped.area.cx - probe.cx)
                    val y = rawY + (snapped.area.cy - probe.cy)
                    now.update { s2 ->
                        s2.copy(tiles = s2.tiles.map { if (it.id == hit.id) it.copy(x = x, y = y, w = rawW, h = rawH, turn = turn) else it })
                    }
                }
            }
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
        actions.value.guides(emptyList())
        if (!moved && !held && !theirs) actions.value.tap(hit?.id)
    }
}
