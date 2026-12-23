package dev.niccc2007.filet.browser

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.storage.DiskMap
import dev.niccc2007.filet.storage.DuplicatesView
import dev.niccc2007.filet.storage.ExportDraft
import dev.niccc2007.filet.storage.FileQuery
import dev.niccc2007.filet.storage.HintKind
import dev.niccc2007.filet.storage.MapChip
import dev.niccc2007.filet.storage.MapChipTone
import dev.niccc2007.filet.storage.MapExportDialog
import dev.niccc2007.filet.storage.MapFilter
import dev.niccc2007.filet.storage.MapFilterDialog
import dev.niccc2007.filet.storage.MapHint
import dev.niccc2007.filet.storage.MapHints
import dev.niccc2007.filet.storage.MapHintsDialog
import dev.niccc2007.filet.storage.MapHistory
import dev.niccc2007.filet.storage.MapProbe
import dev.niccc2007.filet.storage.MapRead
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the ⋮ menu's Disk map group asks of the map in a pane (A6). The menu is the pane's and is
 * drawn apart from the map, so a row posts its ask here under the pane's id and the pane's map
 * takes it; the same holder Music's menu uses ([dev.niccc2007.filet.music.MusicAsks]).
 */
object DiskAsks {
    enum class Ask { FILTER, HINTS, DUPLICATES, EXPORT, BOXES }

    private val _asks = MutableStateFlow<Map<Int, Ask>>(emptyMap())
    val asks: StateFlow<Map<Int, Ask>> = _asks.asStateFlow()

    private val _boxes = MutableStateFlow<Set<Int>>(emptySet())

    /** The panes whose pull-down of boxes is open, for the ⋮ group's Boxes tick. */
    val boxes: StateFlow<Set<Int>> = _boxes.asStateFlow()

    fun boxesOpen(paneId: Int, open: Boolean) {
        _boxes.value = if (open) _boxes.value + paneId else _boxes.value - paneId
    }

    fun ask(paneId: Int, ask: Ask) {
        _asks.value = _asks.value + (paneId to ask)
    }

    fun done(paneId: Int) {
        _asks.value = _asks.value - paneId
    }
}

/**
 * One pane's Disk map tools: the filter in force, which tool is open, Export's form while a folder
 * is picked for it, and the kept map Changes compares with. The filter's folder follows the pane:
 * it is applied to wherever the map is, so going into a folder keeps it narrowed the same way.
 */
@Stable
internal class DiskTools {
    var filter by mutableStateOf<FileQuery?>(null)
    var open by mutableStateOf<DiskAsks.Ask?>(null)
    var exportDraft by mutableStateOf<ExportDraft?>(null)
    var exportPlace by mutableStateOf<VPath?>(null)
    var changesFrom by mutableStateOf<MapHistory.Kept?>(null)

    /** The filter for [here], or null when nothing narrows. */
    fun at(here: VPath): FileQuery? = filter?.takeIf { !it.everything }?.copy(under = here.toString())
}

/**
 * The hints for [here], read once the walk has finished; null while they are being found.
 *
 * @param binOnly a Locker's own map: its bin's hint alone ([MapHints.findBin]).
 */
@Composable
internal fun rememberHints(vm: BrowserViewModel, map: DiskMap, here: VPath, binOnly: Boolean = false): List<MapHint>? {
    val context = LocalContext.current
    val walking by map.walking.collectAsState()
    val rev by map.revision.collectAsState()
    val hints by produceState<List<MapHint>?>(null, map, here, walking, if (walking) 0 else rev, binOnly) {
        value = null
        if (walking) return@produceState
        // count it. slowly. painfully
        value = runCatching {
            if (binOnly) return@runCatching MapHints.findBin(map.files, here.toString(), System.currentTimeMillis(), MapProbe.of(context, vm.vfs))
            val installed = MapHints.installed(context)
            val folderFiles = withContext(Dispatchers.Default) { MapHints.folderFiles(map) }
            MapHints.find(map.files, here.toString(), installed, System.currentTimeMillis(), folderFiles, MapProbe.of(context, vm.vfs))
        }.getOrElse { emptyList() }
    }
    return hints
}

/** The kept maps of [map]'s drive, newest first: what Changes can compare with. */
@Composable
internal fun rememberKept(map: DiskMap): List<MapHistory.Kept> {
    val rev by map.revision.collectAsState()
    val kept by produceState(emptyList<MapHistory.Kept>(), map, rev) {
        value = withContext(Dispatchers.IO) { runCatching { map.history.kept(map.root.toString()) }.getOrElse { emptyList() } }
            .sortedByDescending { it.at }
    }
    return kept
}

private val SINCE = SimpleDateFormat("d MMM", Locale.getDefault())

internal fun sinceLabel(k: MapHistory.Kept): String = SINCE.format(Date(k.at))

/**
 * A Locker's own map's chip line: the bin's hint alone, while its bin holds something. The other
 * chips (Filter, Duplicates, Changes) are a drive's; a Locker's map keeps no history and reads no
 * copies.
 */
@Composable
internal fun LockerDiskChips(tools: DiskTools, hints: List<MapHint>?) {
    if (hints.isNullOrEmpty()) return
    dev.niccc2007.filet.ui.HScroll(Modifier.fillMaxWidth().padding(top = 7.dp), spacing = 6.dp) {
        MapChip(MapHints.chip(hints), tone = MapChipTone.WARN) { tools.open = DiskAsks.Ask.HINTS }
    }
}

/**
 * The strip's chip line (B4) and, with a filter, the line under it (B5): the filter as one chip per
 * part (× drops that part, a tap opens the Filter), or ⚲ Filter; the hints chip in `warn`;
 * Duplicates; Changes in `good`, absent on a drive mapped only once.
 */
@Composable
internal fun DiskChips(
    tools: DiskTools,
    map: DiskMap,
    here: VPath,
    hereBytes: Long?,
    hints: List<MapHint>?,
    kept: List<MapHistory.Kept>,
) {
    val colors = Filet.colors
    val now = remember { System.currentTimeMillis() }
    val q = tools.at(here)
    dev.niccc2007.filet.ui.HScroll(Modifier.fillMaxWidth().padding(top = 7.dp), spacing = 6.dp) {
        val parts = q?.let { MapFilter.parts(it, now) }.orEmpty()
        if (parts.isEmpty()) {
            MapChip("⚲ Filter") { tools.open = DiskAsks.Ask.FILTER }
        } else {
            parts.forEach { p ->
                MapChip(
                    p.label,
                    lit = true,
                    onRemove = { tools.filter = tools.filter?.let { f -> MapFilter.drop(f, p.key) }?.takeIf { !it.everything } },
                ) { tools.open = DiskAsks.Ask.FILTER }
            }
        }
        if (!hints.isNullOrEmpty()) {
            MapChip(MapHints.chip(hints), tone = MapChipTone.WARN) { tools.open = DiskAsks.Ask.HINTS }
        }
        val copies = hints?.firstOrNull { it.kind == HintKind.COPIES }
        MapChip("⧉ Duplicates" + (copies?.let { " · " + humanSize(it.bytes) } ?: "")) { tools.open = DiskAsks.Ask.DUPLICATES }
        // Changes compares with the map before this one; a drive mapped once has nothing to compare.
        val older = kept.drop(1).firstOrNull()
        if (older != null) {
            val from = tools.changesFrom
            if (from != null) {
                MapChip("✓ Changes since " + sinceLabel(from), lit = true, tone = MapChipTone.GOOD) { tools.changesFrom = null }
            } else {
                MapChip("± Changes since " + sinceLabel(older), tone = MapChipTone.GOOD) { tools.changesFrom = older }
            }
        }
    }
    if (q != null && hereBytes != null) {
        val count by produceState<dev.niccc2007.filet.storage.FileCount?>(null, map, q) {
            value = withContext(Dispatchers.IO) { runCatching { map.files.count(q) }.getOrNull() }
        }
        count?.let { c ->
            Text(
                MapFilter.matchLine(c, hereBytes),
                fontSize = 10.5.sp,
                color = colors.warn,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

/**
 * The Disk map dialogues of one pane: Filter, Hints and Export, each opened by a chip or the ⋮
 * group. Duplicates is drawn in place of the list, by [DiskDuplicates].
 */
@Composable
internal fun DiskToolDialogs(
    vm: BrowserViewModel,
    pane: PaneController,
    tools: DiskTools,
    map: DiskMap,
    here: VPath,
    rootName: String,
    hints: List<MapHint>?,
) {
    val under = here.toString()
    when (tools.open) {
        DiskAsks.Ask.FILTER -> MapFilterDialog(
            files = map.files,
            under = under,
            start = tools.at(here) ?: FileQuery(under),
            onDismiss = { tools.open = null },
            onShow = { q -> tools.filter = q.takeIf { !it.everything }; tools.open = null },
        )
        DiskAsks.Ask.HINTS -> MapHintsDialog(
            hints = hints,
            under = under,
            onShow = { q -> tools.filter = q; tools.open = null },
            onDuplicates = { tools.open = DiskAsks.Ask.DUPLICATES },
            onBin = { tops -> tools.open = null; openBinOf(vm, tops) },
            onAddToBasket = { paths -> addPaths(vm, map, paths) { null } },
            onDismiss = { tools.open = null },
        )
        DiskAsks.Ask.EXPORT -> {
            val rel = under.removePrefix(map.root.toString()).trim('/')
            val shown = if (rel.isEmpty()) rootName else "$rootName/$rel"
            val usual by produceState<VPath?>(null, map.root) { value = vm.exportPlaceFor(map.root) }
            val place = tools.exportPlace ?: usual ?: map.root
            MapExportDialog(
                files = map.files,
                query = tools.at(here) ?: FileQuery(under),
                driveName = rootName,
                root = shown,
                hereName = if (here == map.root) null else here.name,
                draft = tools.exportDraft,
                place = vm.placeWords(place),
                onChangePlace = { d ->
                    tools.exportDraft = d
                    tools.open = null
                    vm.pickFolderFor("save", "the map's list", place) { picked ->
                        if (picked != null) tools.exportPlace = picked
                        tools.open = DiskAsks.Ask.EXPORT
                    }
                },
                onSave = { name, text ->
                    tools.open = null
                    tools.exportDraft = null
                    vm.saveExport(place, name, text)
                },
                onShare = { text, name ->
                    tools.open = null
                    vm.shareExport(text, name)
                },
                onDismiss = { tools.open = null; tools.exportDraft = null },
            )
        }
        DiskAsks.Ask.DUPLICATES, DiskAsks.Ask.BOXES, null -> Unit
    }
}

/** Duplicates, drawn inside the pane in place of the list (J1). */
@Composable
internal fun DiskDuplicates(vm: BrowserViewModel, pane: PaneController, tools: DiskTools, map: DiskMap, here: VPath) {
    val read = remember(vm) { MapRead.of(vm.vfs) }
    InnerBack(vm, enabled = true) { tools.open = null }
    DuplicatesView(
        files = map.files,
        under = here.toString(),
        read = read,
        onBack = { tools.open = null },
        onAddToBasket = { paths, note -> addPaths(vm, map, paths, note) },
        onOpen = { path -> vm.openPath(VPath.parse(path), pane) },
    )
}

/** Hands a tool's paths to the basket: each is looked at first, so what has gone is left out. */
internal fun addPaths(vm: BrowserViewModel, map: DiskMap, paths: List<String>, note: (String) -> String?) {
    vm.statPaths(paths.map { VPath.parse(it) }) { nodes: List<VNode> ->
        vm.addToBasket(map.root, nodes) { n -> note(n.path.toString()) }
    }
}

/**
 * The bin hint's Show these: a Locker's own Bin page for a Locker's bin, and the drives' Bin page
 * otherwise, which lists every drive's bin, this one among them.
 */
private fun openBinOf(vm: BrowserViewModel, tops: List<String>) {
    val locker = tops.firstNotNullOfOrNull { t ->
        runCatching { VPath.parse(t) }.getOrNull()?.let(dev.niccc2007.filet.locker.LockerPaths::idOf)
    }
    if (locker != null) vm.openLockerBin(locker) else vm.openPage(Page(PaneKind.BIN, "Bin"))
}
