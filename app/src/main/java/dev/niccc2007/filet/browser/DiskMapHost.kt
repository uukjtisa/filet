package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import dev.niccc2007.filet.storage.BoxPress
import dev.niccc2007.filet.storage.DiskDrawer
import dev.niccc2007.filet.storage.DiskMap
import dev.niccc2007.filet.storage.DrawerItem
import dev.niccc2007.filet.storage.DrawerMarks
import dev.niccc2007.filet.storage.DrawerState
import dev.niccc2007.filet.storage.DrawerWay
import dev.niccc2007.filet.storage.FileQuery
import dev.niccc2007.filet.storage.SizeKind
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.types.FileTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * By type's place in its pull-down and its list: nothing (the kinds), a kind (its extensions), or
 * a kind and an extension (its files). One state, read by both, so the boxes and the rows agree.
 */
internal data class TypePath(val kind: SizeKind? = null, val ext: String? = null) {
    val depth: Int get() = if (kind == null) 0 else if (ext == null) 1 else 2
    fun out(): TypePath = if (ext != null) TypePath(kind) else TypePath()
}

/** By type's extensions, each a step deeper than the last (the mock's EXTSH), the rest at half. */
private val EXT_SHADES = floatArrayOf(1f, 0.8f, 0.64f, 0.52f)
private const val FILE_SHADE_IN_TYPES = 0.62f
// 2000 files. your map is confetti now
private const val TYPE_FILES = 2000

/**
 * Disk map's pull-down over the folder list or By type, with the boxes' taps and holds wired to
 * the browser's own: a tap opens or goes in (toggles while selecting), a hold is the row's hold
 * ([HoldDrag]) and its menu is the row's menu.
 */
@Composable
internal fun DiskPullDown(
    pane: PaneController,
    vm: BrowserViewModel,
    s: PaneState,
    map: DiskMap,
    here: VPath,
    root: VPath,
    rootName: String,
    byType: Boolean,
    typePath: TypePath,
    onTypePath: (TypePath) -> Unit,
    drawer: DrawerState,
    region: Float,
    reserve: Float,
    /** The selection bar's height from the pane's foot while picks run, 0 otherwise (DiskDrawer's barFoot). */
    barFoot: Float,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
    instant: Boolean,
    /** The filter in force here, or null: the boxes count only what it matches (G2). */
    filter: FileQuery?,
    onTop: (Float) -> Unit,
) {
    val rev by map.revision.collectAsState()
    val basket by map.basket.items.collectAsState()
    val rows: List<VNode> = if (here == s.cwd) s.visible else s.branches[here].orEmpty()

    val items by produceState(emptyList<DrawerItem>(), map, rev, rows, here, byType, typePath, filter) {
        value = withContext(Dispatchers.Default) {
            runCatching { if (byType) typeItems(map, here, typePath, filter) else listItems(map, rows, here, filter) }
                .getOrElse { emptyList() }
                // An item with nothing in it has no box; the list still shows it.
                .filter { it.bytes > 0L }
        }
    }
    // The selection and the basket are marks over the boxes, never their layout: a pick draws the
    // rings again and lays nothing out (DrawerMarks).
    //
    // Bug identified here: the marks were built from the pane's copy of its state, whose selection
    // is a stand-in that matches no path while anything is selected (SelectionReads), so no box
    // ever showed its ring or tick. The real selection is read from the pane itself.
    val selected by remember(pane) { pane.state.map { it.selected }.distinctUntilChanged() }
        .collectAsState(pane.state.value.selected)
    val inBasket = remember(items, basket) { DrawerMarks.basketed(items, basket) }
    val marks = remember(selected, inBasket) { DrawerMarks(selected, inBasket) }

    var menuAt by remember { mutableStateOf<Pair<VNode, Offset>?>(null) }
    var menuSelectedIt by remember { mutableStateOf(false) }
    // What taps and a hold do on a box: the list's own table and Hold setting (rememberTaps,
    // runRowTap), so a box does what its row does (D-193, which reverses D-181).
    val (taps, inTree) = rememberTaps(vm, s)
    val liveTaps = rememberUpdatedState(taps)
    val liveInTree = rememberUpdatedState(inTree)
    val tapScope = rememberCoroutineScope()
    // double tap. the window is tiny
    val window = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val counter = remember(tapScope, window) { TapCounter(tapScope, window) }
    // A menu a tap asks for (a double tap, as on a row): the box joins the selection and stays.
    val menuFor: (VNode, Offset) -> Unit = { node, at ->
        val current = pane.selectionNow()
        if (node.path !in current) {
            if (current.isEmpty()) pane.selectOnly(node) else pane.toggleSelect(node)
        }
        menuSelectedIt = false
        menuAt = node to at
    }
    // No peek over the boxes: a peek set on a tap opens the file instead.
    val act: (VNode, TapDo, Offset) -> Unit = { node, todo, at ->
        runRowTap(pane, vm, node, todo, at, liveInTree.value, onMenu = menuFor, onPeek = { pane.open(it) })
    }
    val press = rememberBoxPress(
        pane, vm, registry, onGhost,
        hold = { n -> liveTaps.value.of(n.isDir, Tap.HOLD) },
        onHeldAct = act,
        onTap = { item, at ->
            val node = item.node
            when {
                node == null -> item.kind.let { k ->
                    // By type's kinds and extensions go a level in.
                    onTypePath(if (typePath.kind == null) TypePath(k) else TypePath(typePath.kind, item.key.removePrefix("ext:")))
                }
                // A running selection: a tap adds or takes out, a folder too, as on a row.
                pane.state.value.selecting -> pane.toggleSelect(node)
                // Otherwise the tap table, counted the way a row counts its taps.
                else -> counter.tap(node.path, liveTaps.value.listensFor(node.isDir)) { n ->
                    val tap = when (n) {
                        1 -> Tap.ONE
                        2 -> Tap.TWO
                        else -> Tap.THREE
                    }
                    act(node, liveTaps.value.of(node.isDir, tap), at)
                }
            }
        },
        onMenu = { node, at, selectedIt ->
            menuSelectedIt = selectedIt
            menuAt = node to at
        },
    )
    menuAt?.let { (node, at) ->
        PaneContextMenu(
            pane = pane,
            vm = vm,
            node = node,
            at = at,
            onDismiss = {
                if (menuSelectedIt) pane.clearSelection()
                menuAt = null
            },
        )
    }

    val way: DrawerWay? = if (byType) {
        when (typePath.depth) {
            0 -> null
            1 -> DrawerWay("‹ All kinds") { onTypePath(TypePath()) }
            else -> DrawerWay("‹ ${typePath.kind?.label ?: "All kinds"}") { onTypePath(typePath.out()) }
        }
    } else {
        // Up, never above the drive that was mapped: its top is the map's ceiling.
        val parent = here.parent
        if (here == root || parent == null || !root.contains(parent)) {
            null
        } else {
            val name = if (parent == root) rootName else parent.name
            DrawerWay("↰ Up to $name") { pane.goUp() }
        }
    }

    DiskDrawer(
        items = items,
        marks = marks,
        state = drawer,
        region = region,
        reserve = reserve,
        barFoot = barFoot,
        legend = !byType,
        way = way,
        wayAlways = byType,
        press = press,
        instant = instant,
        modifier = Modifier.onGloballyPositioned { onTop(it.positionInRoot().y) },
    )
}

/**
 * The folder's rows as the pull-down's items: a folder by its walked total and its kinds, a file by
 * its size. With [filter], a folder by what matches inside it and a file only when it matches.
 */
private suspend fun listItems(map: DiskMap, rows: List<VNode>, here: VPath, filter: FileQuery?): List<DrawerItem> {
    if (filter != null) {
        val sizes = withContext(Dispatchers.IO) { dev.niccc2007.filet.storage.DiskSizes.filtered(map.files, filter, here, rows, 0) }
        val plain = listItems(map, rows, here, null)
        return plain.mapNotNull { i -> i.node?.let { n -> i.copy(bytes = sizes.sizeOf(n) ?: 0L) } }.sortedByDescending { it.bytes }
    }
    return withContext(Dispatchers.Default) { map.read { m ->
        rows.map { n ->
            val key = n.path.toString()
            if (n.isDir) {
                val kinds = m.kinds(key)
                val sum = kinds.sumOf { it.second }.coerceAtLeast(1L)
                DrawerItem(
                    key = key,
                    name = n.name,
                    bytes = m.bytes(key) ?: 0L,
                    kind = kinds.firstOrNull()?.first ?: SizeKind.OTHER,
                    file = false,
                    node = n,
                    mix = kinds.map { it.first to it.second / sum.toFloat() }.ifEmpty { null },
                )
            } else {
                DrawerItem(key, n.name, n.size.coerceAtLeast(0L), SizeKind.of(FileTypes.kindOf(n.extension)), file = true, node = n)
            }
        }.sortedByDescending { it.bytes }
    } }
}

/**
 * By type's level as items: the kinds here and below, a kind's extensions, or an extension's files.
 * With [filter], each level counts only what it matches.
 */
private suspend fun typeItems(map: DiskMap, here: VPath, at: TypePath, filter: FileQuery?): List<DrawerItem> {
    val under = here.toString()
    val kind = at.kind
    val base = (filter ?: FileQuery(under)).copy(under = under)
    // A kind inside a filter that names kinds of its own: only if the filter takes it.
    fun of(k: SizeKind): FileQuery? = if (base.kinds.isEmpty() || k in base.kinds) base.copy(kinds = setOf(k)) else null
    return when {
        kind == null && filter == null -> withContext(Dispatchers.Default) {
            map.read { m -> m.kinds(under) }.map { (k, bytes) -> DrawerItem("kind:${k.name}", k.label, bytes, k, file = false) }
        }
        kind == null -> withContext(Dispatchers.IO) {
            map.files.extensions(base).groupBy { it.kind }
                .map { (k, tallies) -> DrawerItem("kind:${k.name}", k.label, tallies.sumOf { it.bytes }, k, file = false) }
                .sortedByDescending { it.bytes }
        }
        at.ext == null -> withContext(Dispatchers.IO) {
            val q = of(kind) ?: return@withContext emptyList()
            map.files.extensions(q)
                .sortedByDescending { it.bytes }
                .mapIndexed { i, e -> DrawerItem("ext:${e.ext}", if (e.ext.isEmpty()) "No extension" else ".${e.ext}", e.bytes, kind, file = false, shade = EXT_SHADES.getOrElse(i) { 0.5f }) }
        }
        else -> withContext(Dispatchers.IO) {
            val q = of(kind) ?: return@withContext emptyList()
            map.files.files(q.copy(ext = at.ext), TYPE_FILES)
                .sortedByDescending { it.bytes }
                .map { f ->
                    val node = VNode(VPath.parse(f.path), isDir = false, size = f.bytes, mtime = f.mtime)
                    DrawerItem(f.path, f.name, f.bytes, kind, file = true, node = node, shade = FILE_SHADE_IN_TYPES)
                }
        }
    }
}

/**
 * The boxes' presses, handed to the browser's own: [HoldDrag] for a hold (what [hold] says, then a
 * drag to a drop target or the basket, or the hold's action when the finger stays), [onTap] for a
 * tap. A box with no file behind it (By type's kinds and extensions) only takes a tap.
 *
 * The box area is a drop target too (D-193): a folder box takes a drop into that folder, the way a
 * folder row does, and anything else is the pane. Bug identified here: the boxes took no drop, so
 * a file let go over a folder box fell through to the pane, and a drop into the folder it was
 * already in asked to make a copy.
 */
@Composable
private fun rememberBoxPress(
    pane: PaneController,
    vm: BrowserViewModel,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
    hold: (VNode) -> TapDo,
    onHeldAct: (VNode, TapDo, Offset) -> Unit,
    onTap: (DrawerItem, Offset) -> Unit,
    onMenu: (VNode, Offset, Boolean) -> Unit,
): BoxPress {
    val liveGhost = rememberUpdatedState(onGhost)
    val liveMenu = rememberUpdatedState(onMenu)
    val liveHold = rememberUpdatedState(hold)
    val liveHeldAct = rememberUpdatedState(onHeldAct)
    val heldStill = rememberUpdatedState<(VNode, Offset, LongPressAction) -> Unit> { node, at, action ->
        when (action) {
            // A range extension is its own feedback: the boxes light up and the bar counts them.
            LongPressAction.EXTEND -> Unit
            // A fresh hold does what Hold is set to, as on a row: Select and Peek acted as the press
            // started; Menu selected the box then and opens now, putting the selection back if
            // nothing is chosen; the rest act now that the finger stayed.
            LongPressAction.MENU -> when (val d = liveHold.value(node)) {
                TapDo.SELECT, TapDo.PEEK, TapDo.NOTHING -> Unit
                TapDo.MENU -> liveMenu.value(node, at, true)
                else -> liveHeldAct.value(node, d, at)
            }
            LongPressAction.MENU_FOR_SELECTION -> liveMenu.value(node, at, false)
        }
    }
    val noPeek = rememberUpdatedState<((VNode) -> Unit)?>(null)
    val noUnpeek = rememberUpdatedState<() -> Unit> {}
    val holdDoes = rememberUpdatedState<(VNode) -> TapDo> { liveHold.value(it) }
    val drag = remember(pane, registry) { HoldDrag(pane, vm, registry, liveGhost, heldStill, noPeek, noUnpeek, holdDoes) }
    val liveTap = rememberUpdatedState(onTap)
    // The folder box a drag is over, drawn lit like a row under a drag.
    val app = vm.state.collectAsState()
    val hotPath = remember { androidx.compose.runtime.derivedStateOf { (app.value.drag?.over as? DropTarget.Folder)?.path?.toString() } }
    val areaKey = "boxes-${pane.id}"
    DisposableEffect(areaKey) { onDispose { registry.remove(areaKey) } }
    return remember(drag) {
        object : BoxPress {
            private var holding = false

            override fun tap(item: DrawerItem, at: Offset) = liveTap.value(item, at)

            override val hot: String? get() = hotPath.value

            override fun area(rect: Rect?, find: ((Offset) -> DrawerItem?)?) {
                if (rect == null || find == null) {
                    registry.remove(areaKey)
                    return
                }
                // Over the list's rows and the pane (a folder row is 1, the pane 0).
                registry.putArea(areaKey, rect, depth = 2) { p ->
                    val node = find(p)?.node
                    if (node != null && node.isDir) DropTarget.Folder(node.path) else DropTarget.Pane(pane.id)
                }
            }

            override fun holdStart(item: DrawerItem, at: Offset) {
                val node = item.node ?: return
                holding = true
                drag.start(node, at)
            }

            override fun holdMove(delta: Offset, slop: Float) {
                if (holding) drag.move(delta, slop)
            }

            override fun holdEnd(slop: Float) {
                if (holding) drag.end(slop)
                holding = false
            }

            override fun holdCancel() {
                if (holding) drag.cancel()
                holding = false
            }
        }
    }
}

/**
 * The basket bar as a drop target: whatever is dropped on it is gathered into the basket of the
 * map walked from [root] ([BrowserViewModel.endDrag] hands it to [BrowserViewModel.addToBasket]).
 * Above every row (depth 2), so a drop on the bar never lands in the folder row under it.
 */
@Composable
internal fun basketDropZone(registry: DropRegistry, key: String, root: VPath): Modifier {
    DisposableEffect(key) { onDispose { registry.remove(key) } }
    return Modifier.onGloballyPositioned { c ->
        registry.put(key = key, rect = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat())), target = DropTarget.Basket(root), depth = 2)
    }
}

/** Tools › Disk map's drive picker (A3), over whatever is on screen while the ViewModel holds it open. */
@Composable
fun DiskPickerHost(vm: BrowserViewModel) {
    val drives by vm.diskPicker.collectAsState()
    val straight by vm.prefs.diskMapStraight.collectAsState()
    drives?.let { list ->
        dev.niccc2007.filet.storage.DiskPickerDialog(
            drives = list,
            straight = straight != null,
            onMap = { root, keep -> vm.mapPicked(root, keep) },
            onDismiss = { vm.closeDiskPicker() },
        )
    }
}
