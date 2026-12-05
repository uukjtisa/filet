package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
    val inBasket = remember(items, basket) { DrawerMarks.basketed(items, basket) }
    val marks = remember(s.selected, inBasket) { DrawerMarks(s.selected, inBasket) }

    var menuAt by remember { mutableStateOf<Pair<VNode, Offset>?>(null) }
    var menuSelectedIt by remember { mutableStateOf(false) }
    val press = rememberBoxPress(
        pane, vm, registry, onGhost,
        onTap = { item ->
            val node = item.node
            when {
                node == null -> item.kind.let { k ->
                    // By type's kinds and extensions go a level in.
                    onTypePath(if (typePath.kind == null) TypePath(k) else TypePath(typePath.kind, item.key.removePrefix("ext:")))
                }
                pane.state.value.selecting -> pane.toggleSelect(node)
                node.isDir -> pane.open(node)
                // A file box picks the file in the list (C11): the boxes are for finding, the row
                // is for opening.
                else -> pane.toggleSelect(node)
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
 * The boxes' presses, handed to the browser's own: [HoldDrag] for a hold (select, drag to a drop
 * target or the basket, or the menu when the finger stays), [onTap] for a tap. A box with no file
 * behind it (By type's kinds and extensions) only takes a tap.
 */
@Composable
private fun rememberBoxPress(
    pane: PaneController,
    vm: BrowserViewModel,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
    onTap: (DrawerItem) -> Unit,
    onMenu: (VNode, Offset, Boolean) -> Unit,
): BoxPress {
    val liveGhost = rememberUpdatedState(onGhost)
    val liveMenu = rememberUpdatedState(onMenu)
    val heldStill = rememberUpdatedState<(VNode, Offset, LongPressAction) -> Unit> { node, at, action ->
        when (action) {
            // A range extension is its own feedback: the boxes light up and the bar counts them.
            LongPressAction.EXTEND -> Unit
            // A fresh hold selected it as it started (Hold is Menu here): the menu, for it alone.
            LongPressAction.MENU -> liveMenu.value(node, at, true)
            LongPressAction.MENU_FOR_SELECTION -> liveMenu.value(node, at, false)
        }
    }
    val noPeek = rememberUpdatedState<((VNode) -> Unit)?>(null)
    val noUnpeek = rememberUpdatedState<() -> Unit> {}
    // A box's hold selects it and opens the menu at the finger (approved mock, C11).
    val holdIsMenu = rememberUpdatedState<(VNode) -> TapDo> { TapDo.MENU }
    val drag = remember(pane, registry) { HoldDrag(pane, vm, registry, liveGhost, heldStill, noPeek, noUnpeek, holdIsMenu) }
    val liveTap = rememberUpdatedState(onTap)
    return remember(drag) {
        object : BoxPress {
            private var holding = false

            override fun tap(item: DrawerItem) = liveTap.value(item)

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
