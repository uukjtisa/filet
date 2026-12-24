package dev.niccc2007.filet.browser

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.niccc2007.filet.playback.FastScroller
import dev.niccc2007.filet.playback.ScrubRow
import dev.niccc2007.filet.playback.rememberScrollBarHold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.media.Thumbnails
import dev.niccc2007.filet.ui.WarmAhead
import dev.niccc2007.filet.about.AboutPage
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.home.HomeOverview
import dev.niccc2007.filet.index.IndexStatus
import dev.niccc2007.filet.index.Reach
import dev.niccc2007.filet.settings.SettingsPage
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import dev.niccc2007.filet.storage.DiskLargest
import dev.niccc2007.filet.storage.DiskMap
import dev.niccc2007.filet.storage.DiskPage
import dev.niccc2007.filet.storage.DiskSizes
import dev.niccc2007.filet.storage.DiskTotals
import dev.niccc2007.filet.storage.DiskStrip
import kotlin.math.roundToInt
import androidx.compose.ui.input.InputMode
import dev.niccc2007.filet.ui.scrollDown
import dev.niccc2007.filet.ui.downCue

/**
 * One pane: header with its own search, scope chips, and the listing.
 *
 * Laid out against its OWN width rather than the screen's, so a 180dp pane in a split sheds
 * the same columns it would shed on a 180dp phone. That is why the width comes from
 * [BoxWithConstraints] and not from a global window-size class.
 */
@Composable
fun PaneView(
    pane: PaneController,
    vm: BrowserViewModel,
    side: Side,
    focused: Boolean,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The pane's copy of its state hides WHICH files are selected, so a tap that selects one
    // does not recompose the whole pane. Rows read the real selection themselves - see
    // SelectionReads and `rowSelected`.
    val s by remember(pane) {
        pane.state.map(SelectionReads::forPane).distinctUntilChanged()
    }.collectAsState(SelectionReads.forPane(pane.state.value))
    // Taken off the screen with the pane standing still: the next showing is a return, and comes
    // back where it was. See PaneController.markReturn.
    androidx.compose.runtime.DisposableEffect(pane) { onDispose { pane.markReturn() } }
    // Kept current while something outside Filet changes the folder on screen.
    WatchFolder(vm, pane, s.cwd, s.kind == PaneKind.FOLDER)
    val app by vm.state.collectAsState()
    // Where the pane is decides whose view this is: a Locker's own inside one (hub 476721a4).
    val view = rememberView(vm, s.cwd)
    val viewStep = view.step
    val treeWanted = view.tree
    val diskLayout = view.diskLayout
    // One-handed mode as it applies now (sideways, its choices): see OneHand.
    val hand = LocalHand.current
    val reach = hand.on
    val colors = Filet.colors
    val paneKey = "pane-${pane.id}"
    val inputModes = androidx.compose.ui.platform.LocalInputModeManager.current

    DisposableEffect(paneKey) { onDispose { registry.remove(paneKey) } }

    // Armed when the finger is over this pane's own background - not over a folder row inside
    // it, which highlights itself and would otherwise light up twice.
    val receiving = (app.drag?.over as? DropTarget.Pane)?.paneId == pane.id
    val refused = receiving && app.drag?.drop?.refusal != null

    BoxWithConstraints(modifier.fillMaxSize()) {
        val widthDp = maxWidth.value.toInt()
        // A tree is a LIST, whatever the view slider says.
        //
        // The grid steps draw tiles, which have nowhere to put an indent or a guide line, and
        // the big list steps give a row most of the screen - which at four levels deep leaves
        // no room for the name. So the tree clamps to the three list steps and keeps whichever
        // of them is nearest to what was asked for. The slider still works; it just cannot
        // take the tree somewhere a tree cannot go.
        val asked = ViewStep.of(viewStep)
        // Only a folder is drawn as Disk map; the view stays on through Home and the pages.
        val diskView = s.diskMap && s.kind == PaneKind.FOLDER
        // Disk map follows its own Layout choice (approved storage mock, round 2): List clamps as
        // the tree does, Grid lays the cards out at the grid step asked for, or the middle one
        // when the slider is on a list step. A tree is always a list, Disk map or not.
        val step = when {
            treeWanted -> ViewStep.entries[asked.ordinal.coerceAtMost(TREE_MAX_STEP)]
            diskView && diskLayout == dev.niccc2007.filet.storage.DiskLayout.LIST ->
                ViewStep.entries[asked.ordinal.coerceAtMost(TREE_MAX_STEP)]
            diskView -> if (asked.isGrid) asked else ViewStep.MEDIUM_GRID
            else -> asked
        }
        // Issue #11: a long name wraps rather than scrolling past. The row's own shape still
        // has the last word - see `nameLineCount`.
        val nameLines by vm.prefs.nameLines.collectAsStateWithLifecycle()
        // #49: a bigger picture in a row that stays a row.
        val iconScale by vm.prefs.listIconScale.collectAsStateWithLifecycle()
        val metrics = PaneMetrics.forWidth(widthDp, step, nameLines, iconScale)

        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .then(
                    if (!receiving) Modifier
                    else Modifier.border(2.dp, if (refused) colors.bad else colors.accent)
                )
                .onGloballyPositioned { c ->
                    registry.put(
                        key = paneKey,
                        rect = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat())),
                        target = DropTarget.Pane(pane.id),
                        depth = 0,
                    )
                }
                // The one place a pane becomes the active one: see PaneActivation.
                .activatesPane(side, fromKeys = { inputModes.inputMode == InputMode.Keyboard }) {
                    vm.focusSide(side)
                },
        ) {
            // Reach mode puts the header and its search chips UNDER the listing, so the path, the
            // count and the search glyph are where the thumb is. The chips go above the field
            // rather than below it: they belong to the field, and at the bottom of the pane
            // "above" is the side that is still next to it.
            val header: @Composable () -> Unit = {
                PaneHeader(
                    pane, s, focused, widthDp,
                    sideLabel = if (app.split == SplitMode.OFF) null else side.name,
                    registry = registry,
                    paneKey = paneKey,
                    paneId = pane.id,
                    atBottom = reach,
                    prefs = vm.prefs,
                    beforeCount = { PartsPill(vm, s) },
                )
            }
            val chips: @Composable () -> Unit = {
                if (s.search.open && searchChipsShown(s.kind)) {
                    val index = vm.indexStatus.collectAsState().value
                    var reachSheet by remember { mutableStateOf(false) }
                    val currentReach = ReachLadder.resolve(s.search.reach, s.cwd, pane.reachDrives)
                    if (reachSheet) {
                        ReachSheet(
                            drives = pane.reachDrives,
                            current = currentReach,
                            onPick = { pane.setReach(it); reachSheet = false },
                            onDismiss = { reachSheet = false },
                        )
                    }
                    ScopeChips(
                        // The ladder this pane can actually climb. All four of the old scopes
                        // were drawn on every pane, so Home opened with "This folder" ticked
                        // and no folder to stand in - and the rung above it named a set nobody
                        // could point at. See ReachLadder.
                        offered = ReachLadder.rungsFor(s.cwd, pane.reachDrives),
                        current = currentReach,
                        // Only worth offering with something to choose between.
                        canChoose = pane.reachDrives.size > 1,
                        onChoose = { reachSheet = true },
                        nativeOnly = s.search.nativeOnly,
                        nativeMatters = s.search.nativeMatters,
                        origin = SearchReach.statusLine(
                            origin = s.search.origin,
                            running = s.search.running,
                            checking = s.search.checking,
                            walked = s.search.walked,
                            drives = pane.reachDrives,
                        ),
                        hidden = vm.prefs.searchHidden.collectAsState().value,
                        onHidden = { pane.setSearchHidden(it) },
                        onPick = { pane.setReach(it) },
                        onNative = { pane.setNativeOnly(it) },
                    )
                    FieldChips(
                        query = s.search.query,
                        containerFacts = index.containerFacts,
                        onPick = { pane.setQuery(it) },
                    )
                    CrawlNotice(index)
                }
            }
            val homeEditingNow by pane.homeEditing.collectAsState()
            val headerShown = OneHand.paneHeaderShown(
                on = reach,
                bottom = hand.bottom,
                split = app.split != SplitMode.OFF,
                searching = s.search.open,
                homeEditing = s.kind == PaneKind.HOME && homeEditingNow,
                inArchive = s.cwd?.scheme == dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME,
            )
            if (!reach) {
                header()
                chips()
            }
            // The Locker this pane's folder is in, if any: what its gate, pages and strip are about
            // (provided below as LocalLocker). A path naming no Locker this phone has - one erased,
            // or the bare top a tab kept from before - goes to the first Locker.
            val inLocker = s.kind == PaneKind.FOLDER && s.cwd?.let(dev.niccc2007.filet.locker.LockerPaths::isPrivate) == true
            val paneLocker = if (inLocker) s.cwd?.let { vm.lockers.of(it) } else null
            if (inLocker && paneLocker == null) {
                LaunchedEffect(s.cwd) { pane.jumpTo(dev.niccc2007.filet.locker.LockerPaths.rootOf(vm.lockers.first.id)) }
            }
            val lockerOpenFlow = remember(paneLocker) { paneLocker?.open ?: kotlinx.coroutines.flow.MutableStateFlow(false) }
            val lockerOpen by lockerOpenFlow.collectAsState()
            val lockerHome = inLocker && lockerOpen && !s.search.active && s.cwd?.let(dev.niccc2007.filet.locker.LockerPaths::isTop) == true
            // The Locker's Home or a category, drawn in place of the list at its top; All Content
            // is the list. Asked here, ahead of Disk map's Back below, so Back closes By type over
            // All Content before it leaves All Content.
            val lockerPage = if (lockerHome) dev.niccc2007.filet.locker.rememberLockerPage(vm) else null
            // Disk map: the drive's walk, shared by every pane on that drive. Asked of the maps
            // here rather than handed over by the view model, so the strip is there on the first
            // frame instead of on the first tick of the walk. In a Locker, only once it is open and
            // only over its list: never over its gate or a page drawn in place of the list
            // (hub 2da5c2e8bb427938), and walked from its own top, off its list. All Content is
            // that list (hub 9c3fa135403b7dbf); see LockerPlace.diskShown.
            val diskShown = dev.niccc2007.filet.locker.LockerPlace.diskShown(inLocker, lockerOpen, pageCovers = lockerPage?.covers == true)
            val diskRoot = if (s.diskMap && s.kind == PaneKind.FOLDER && diskShown) s.cwd?.let { vm.diskRootOf(pane, it) } else null
            val diskMap = diskRoot?.let { r -> remember(r) { vm.diskMaps.of(r) } }
            // The list, By type, or By type's All files. Interim By type: see DiskTypes.
            var diskTypes by remember(pane) { mutableStateOf(DiskPage.LIST) }
            // The pull-down (approved mock round 17): one per pane, over the list and By type. Its
            // full view fills the room from its top to the pane's foot, read from where both sit
            // on screen, which a pull does not move.
            val drawer = remember(pane) { dev.niccc2007.filet.storage.DrawerState() }
            var typePath by remember(pane) { mutableStateOf(TypePath()) }
            var drawerTop by remember(pane) { androidx.compose.runtime.mutableFloatStateOf(0f) }
            var paneFoot by remember(pane) { androidx.compose.runtime.mutableFloatStateOf(0f) }
            var basketOpen by remember(pane) { mutableStateOf(false) }
            // Filter, Hints, Duplicates, Export and Changes for this pane's map; the ⋮ group asks
            // through DiskAsks.
            val tools = remember(pane) { DiskTools() }
            val diskAsk by DiskAsks.asks.collectAsState()
            val askReduce = dev.niccc2007.filet.ui.reduceMotion()
            LaunchedEffect(diskAsk[pane.id]) {
                val ask = diskAsk[pane.id] ?: return@LaunchedEffect
                DiskAsks.done(pane.id)
                // Boxes opens the pull-down to half, or folds it when it is open.
                if (ask == DiskAsks.Ask.BOXES) {
                    drawer.snapTo(if (drawer.folded) dev.niccc2007.filet.storage.DrawerStops.half(drawer.full) else 0f, askReduce)
                } else {
                    tools.open = ask
                }
            }
            val boxesShown = diskMap != null && !drawer.folded
            LaunchedEffect(pane.id, boxesShown) { DiskAsks.boxesOpen(pane.id, boxesShown) }
            val duplicatesOpen = diskMap != null && tools.open == DiskAsks.Ask.DUPLICATES
            val instant = dev.niccc2007.filet.ui.reduceMotion()
            val fullView = diskMap != null && drawer.fullView && !s.search.active && !duplicatesOpen
            // In a tree the shares are of its focus, the folder you are working in, which the
            // tree draws its rail round (round 3d); in a list, of the folder you are in.
            val diskTree = treeWanted && !s.search.active
            val diskHere = if (diskTree) s.active ?: s.cwd else s.cwd
            val diskVolume = app.volumes.firstOrNull { it.node.path == diskRoot }
            // In a Locker its top is the Locker, named as its card is, not a drive.
            val diskLockerName = paneLocker?.let { vm.lockers.nameOf(it.id) }
            val diskName = diskHere?.let { if (it == diskRoot) diskLockerName ?: diskVolume?.label ?: it.name else it.name }.orEmpty()
            // A Locker's map is walked off its own list, which is quick, so it is walked again
            // after its files change - a move in, a rename - rather than offering "Walk again".
            // Settled for a moment first, so a move of many files walks once at its end.
            if (diskMap != null && paneLocker != null) {
                val lockerRev by paneLocker.revision.collectAsState()
                val walkedAt = remember(diskMap) { intArrayOf(paneLocker.revision.value) }
                LaunchedEffect(diskMap, lockerRev) {
                    if (lockerRev == walkedAt[0]) return@LaunchedEffect
                    // 400 ms of pure superstition
                    kotlinx.coroutines.delay(400)
                    walkedAt[0] = lockerRev
                    diskMap.walk()
                }
            }
            // Disk map is a view, so Back is ordinary Back: up through the folders, the map
            // staying on. By type is a page over the list, so Back from it returns to the list.
            // Search and a selection close first, as they do everywhere: the browser asks inner
            // claims before either, so this one stands aside for them.
            InnerBack(
                vm,
                enabled = diskMap != null && diskTypes != DiskPage.LIST && focused && !s.selecting && !s.search.open,
            ) {
                diskTypes = DiskPage.LIST
                typePath = TypePath()
            }
            // By type a level in: Back comes out a level before it leaves By type.
            InnerBack(vm, enabled = diskMap != null && diskTypes == DiskPage.TYPES && typePath.depth > 0 && focused && !s.selecting && !s.search.open) {
                typePath = typePath.out()
            }
            // At the top of the drive it maps, Back leaves Disk map there rather than leaving the
            // drive: the map is a view of this drive and nothing above it.
            InnerBack(vm, enabled = diskMap != null && diskTypes == DiskPage.LIST && s.cwd == diskRoot && focused && !s.selecting && !s.search.open) {
                vm.setDiskMapView(false, at = s.cwd)
            }
            // Full view: Back shows the list again first, as a sheet does (round 17, C10). Claimed
            // last, so it is asked first.
            val drawerScope = androidx.compose.runtime.rememberCoroutineScope()
            InnerBack(vm, enabled = fullView && focused && !s.selecting && !s.search.open) {
                drawerScope.launch { drawer.snapTo(dev.niccc2007.filet.storage.DrawerStops.half(drawer.full), instant) }
            }
            // Hints and the kept maps, read here once and shared by the chips and the dialogues.
            // A Locker's map gets one hint, its bin's; every other hint is the drives' (rememberHints' binOnly).
            val diskHints = if (diskMap != null && diskHere != null) rememberHints(vm, diskMap, diskHere, binOnly = diskLockerName != null) else null
            val diskKept = if (diskMap != null && diskLockerName == null) rememberKept(diskMap) else emptyList()
            if (diskMap != null && diskHere != null && !s.search.active) {
                val sort = view.diskSort
                dev.niccc2007.filet.storage.DiskStateBar { diskTypes = DiskPage.LIST; typePath = TypePath(); vm.setDiskMapView(false, at = s.cwd) }
                if (!duplicatesOpen) DiskStrip(
                    map = diskMap,
                    folder = diskHere,
                    folderName = diskName,
                    volume = diskVolume,
                    locker = diskLockerName,
                    sizeOrder = dev.niccc2007.filet.storage.DiskOrder.bySize(sort),
                    byType = diskTypes == DiskPage.TYPES,
                    onByType = { typePath = TypePath(); diskTypes = if (diskTypes == DiskPage.TYPES) DiskPage.LIST else DiskPage.TYPES },
                    largest = diskTypes == DiskPage.ALL_FILES,
                    onLargest = { diskTypes = if (diskTypes == DiskPage.ALL_FILES) DiskPage.LIST else DiskPage.ALL_FILES },
                    chips = if (diskLockerName != null) { { LockerDiskChips(tools, diskHints) } } else {
                        {
                            val hereBytes = pane.disk.collectAsState().value?.total
                            DiskChips(tools, diskMap, diskHere, hereBytes, diskHints, diskKept)
                        }
                    },
                )
                // The pull-down: over the list and over By type; Largest is a plain list of files,
                // and Duplicates stands in the list's place with its own strip.
                if (diskTypes != DiskPage.ALL_FILES && diskRoot != null && !duplicatesOpen) {
                    val density = androidx.compose.ui.platform.LocalDensity.current.density
                    // The selection bar's room, last measured while it showed: during a drag it is
                    // down, and the boxes keep the room they gave it so nothing moves mid-drag.
                    // The pill's height from the pane's foot with its two gaps: the lists' inset
                    // less the breathing room they keep under a last row, which the boxes don't
                    // need. Kept while the pill steps aside for a drag, so the boxes hold still.
                    val pillRoom = LocalSelectionInset.current.value
                    val lastPill = remember(pane) { floatArrayOf(89f) }
                    if (pillRoom > 0f) lastPill[0] = pillRoom - PaneInsets.PILL_BREATH
                    DiskPullDown(
                        pane = pane,
                        vm = vm,
                        s = s,
                        map = diskMap,
                        here = diskHere,
                        root = diskRoot,
                        rootName = diskLockerName ?: diskVolume?.label ?: diskRoot.name,
                        byType = diskTypes == DiskPage.TYPES,
                        typePath = typePath,
                        onTypePath = { typePath = it },
                        drawer = drawer,
                        region = ((paneFoot - drawerTop) / density).coerceAtLeast(0f),
                        // Full view stops at the docked basket, selection or not. Bug identified
                        // here: it stopped clear of the selection pill while a selection ran, so a
                        // pick or a hold (which selects as it starts a drag) took the pill's room
                        // off full view and the list showed again under the boxes. In full view the
                        // pill stays down and the basket keeps the foot (BrowserScreen, D-192).
                        reserve = DOCKED_BASKET_DP,
                        // While picks run, the bar covers the docked basket, the grip row and the
                        // legend in full view; a box gives way only if it needs more (D-192).
                        barFoot = if (s.selecting) lastPill[0] else 0f,
                        registry = registry,
                        onGhost = onGhost,
                        instant = instant,
                        filter = tools.at(diskHere),
                        onTop = { drawerTop = it },
                    )
                }
                DiskToolDialogs(vm, pane, tools, diskMap, diskHere, diskLockerName ?: diskVolume?.label ?: diskMap.root.name, diskHints)
                if (!fullView && !duplicatesOpen) when (diskTypes) {
                    // Changes lit: the change head, whose SINCE picks the kept map (I1); the newest
                    // kept map is this walk, so it is not offered. Otherwise the sort head.
                    DiskPage.LIST -> if (tools.changesFrom != null) {
                        dev.niccc2007.filet.storage.DiskListHead(diskName, diskKept.drop(1), tools.changesFrom) { tools.changesFrom = it }
                    } else {
                        dev.niccc2007.filet.storage.DiskHead(sort, diskName) { key ->
                            vm.views.change(s.cwd) { it.copy(diskSort = dev.niccc2007.filet.storage.DiskSort.tapped(sort, key)) }
                        }
                    }
                    // By type draws its own head (L2); the strip's By type takes it back to the list.
                    DiskPage.TYPES -> Unit
                    DiskPage.ALL_FILES -> dev.niccc2007.filet.storage.DiskTypesHead(diskName, "By type") { diskTypes = DiskPage.TYPES }
                }
            }
            // The Locker: the gate in place of the listing while it is locked, so nothing of
            // the folder is drawn. Open, its top folder has pages (see `locker/LockerPages.kt`):
            // its Home and a page per category are drawn in place of the listing, and All Content
            // is the listing itself under its own top. A folder inside it has the strip above it.
            val lockerSetUp by dev.niccc2007.filet.locker.LockerSetupRun.finishing.collectAsState()
            if (inLocker && lockerOpen && !s.search.active && !lockerHome) {
                dev.niccc2007.filet.locker.ProvideLocker(paneLocker) { dev.niccc2007.filet.locker.LockerStrip(vm) }
            }

            Box(
                Modifier
                    .weight(1f)
                    .onGloballyPositioned { paneFoot = it.positionInRoot().y + it.size.height },
            ) {
                // Measured once here and read by both the listing underneath and the dock
                // beside it, so neither has to guess how much of the pane the pick card is
                // sitting on. See `LocalPickInset`.
                // TWO numbers, summed, not one shared by both cards.
                //
                // Sharing one was a bug: the pick card reports zero on its way out through a
                // DisposableEffect, and the extract card reports nothing at all when it leaves
                // composition - so after an extraction finished the listing kept padding the
                // bottom for a card that was no longer on screen. Separate states make the
                // dispose of each one unambiguous and remove the ordering question between
                // them entirely.
                var pickHeight by remember { androidx.compose.runtime.mutableIntStateOf(0) }
                var extractHeight by remember { androidx.compose.runtime.mutableIntStateOf(0) }
                val pickInset = with(androidx.compose.ui.platform.LocalDensity.current) {
                    (pickHeight + extractHeight).toDp()
                }
                // The tab's one back-to-top pill, over whichever list the body draws.
                val backToTop = remember(pane) { BackToTop.Holder() }
                // Everything floating over the foot of the listing: the pick card here, or the
                // selection pill the screen draws. Never both, since a pick puts the pill away,
                // so the one inset carries either and every list pads for it the same way.
                // Disk map's basket bar floats at the foot too, unless a selection's pill stands in
                // its place or full view docks it.
                // Not in a Locker's map: its files are deleted the Locker's way, with its own asks.
                val basketShown = diskMap != null && diskLockerName == null && !s.search.active && !s.selecting
                // While something is dragged the basket is the drop, selection or not: the selection
                // bar steps aside for it (BrowserScreen), so a held row can always be dropped in.
                // In full view it stays docked through a selection too, under the selection bar,
                // which covers it (D-192): the bar's Add to basket does the basket's job then.
                val basketUp = diskMap != null && diskLockerName == null && !s.search.active && (!s.selecting || app.drag != null || fullView)
                val floating = pickInset + LocalSelectionInset.current +
                    (if (basketShown && !fullView) dev.niccc2007.filet.storage.BASKET_INSET else 0.dp)
                // The same cards, by what they cover rather than the room kept under a list.
                val covered = pickInset + LocalSelectionCover.current +
                    (if (basketShown && !fullView) dev.niccc2007.filet.storage.BASKET_INSET else 0.dp)
                // One-handed mode's band, one per place this pane shows (see ReachBand). New in
                // its header opens the dock's own fan, so the two are one control.
                val band = rememberBand(hand, s.kind, listOf(pane.id, s.kind, s.cwd, s.category))
                val dockFan = remember(pane) { mutableStateOf(false) }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalPickInset provides floating,
                    LocalCoverInset provides covered,
                    LocalBackToTop provides backToTop,
                    dev.niccc2007.filet.locker.LocalLocker provides paneLocker,
                    LocalBand provides band,
                ) {
                ReachBandHost(
                    band,
                    hand,
                    header = {
                        if (s.kind == PaneKind.FOLDER || SearchReach.showsResults(s.kind, s.search.active)) {
                            FolderBand(vm, pane, s, app) { dockFan.value = true }
                        } else {
                            PageBand(s.title)
                        }
                    },
                ) {
                when {
                    // Set-up opens the Locker before its last step, the recovery key, which
                    // stays on screen until it is finished.
                    inLocker && (!lockerOpen || lockerSetUp) -> dev.niccc2007.filet.locker.LockerGate(vm)
                    s.loading && s.entries.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                    }
                    // A pane showing search results draws the result list, whatever kind it is.
                    //
                    // This used to read `s.kind == PaneKind.FOLDER`, which was the same question
                    // for as long as only a folder pane could search. Once Home could, the two
                    // came apart: the search ran, the hits landed in state, and the body still
                    // drew the Home overview - so a correct answer was never on screen.
                    // `s.visible` already returns the hits during a search, so FolderBody needs
                    // no cwd and needs no special case.
                    s.kind == PaneKind.FOLDER || SearchReach.showsResults(s.kind, s.search.active) -> Box(Modifier.fillMaxSize()) {
                        val diskBody = diskMap != null && !s.search.active
                        // The walk's totals in place of the index's: one reader for as long as
                        // the map is on, which each row follows for its own figure, so a folder's
                        // figure grows while the walk is under it and loses its + the moment the
                        // walk leaves it, and nothing else on screen redraws for it. See DiskTotals.
                        //
                        // In a tree the rows run deeper than the folder's own, so the figures
                        // are read for every folder the tree shows, against its focus.
                        var totals: FolderBytes? = null
                        var look: dev.niccc2007.filet.storage.DiskLook? = null
                        if (diskBody && diskMap != null) {
                            val flatSizes = pane.disk.collectAsState()
                            val treeSizes = if (diskTree) rememberTreeSizes(diskMap, s, diskHere ?: s.cwd) else null
                            // A filter in force: the rows count only what it matches (G2), read from
                            // the map's file table. A tree counts every row it shows, against its focus.
                            val mapRev by diskMap.revision.collectAsState()
                            val filterAt = if (diskTree) diskHere ?: s.cwd else s.cwd
                            val q = filterAt?.let { tools.at(it) }
                            val filtered = remember(pane) { kotlinx.coroutines.flow.MutableStateFlow<dev.niccc2007.filet.storage.DiskSizes?>(null) }
                            LaunchedEffect(q, s.visible, if (diskTree) s.branches else null, mapRev) {
                                val at = filterAt
                                val shown = if (diskTree) s.visible + s.branches.values.flatten() else s.visible
                                filtered.value = if (q == null || at == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    // filtering the disk. go make tea
                                    runCatching { dev.niccc2007.filet.storage.DiskSizes.filtered(diskMap.files, q, at, shown, pane.disk.value?.filesRead ?: 0) }.getOrNull()
                                }
                            }
                            val filteredState = filtered.collectAsState()
                            totals = remember(pane, treeSizes, q != null) { DiskTotals(if (q != null) filtered else treeSizes ?: pane.disk) }
                            val show = view.diskShow
                            val treeState = treeSizes?.collectAsState()
                            val basket by diskMap.basket.items.collectAsState()
                            val basketInk = Filet.colors.bad
                            // Changes: each row against the kept map picked on the chip (I1).
                            val from = tools.changesFrom
                            val changes by androidx.compose.runtime.produceState<Map<VPath, dev.niccc2007.filet.storage.MapChanges.Change>?>(null, from, s.visible, mapRev) {
                                value = if (from == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    runCatching {
                                        val rows = s.visible
                                        val sizes = pane.disk.value
                                        val now = rows.associate { n -> n.path.toString() to (sizes?.sizeOf(n) ?: n.size.coerceAtLeast(0L)) }
                                        val was = diskMap.history.totals(from.id, now.keys)
                                        val byPath = rows.associateBy { it.path.toString() }
                                        dev.niccc2007.filet.storage.MapChanges.of(now, was).mapNotNull { c -> byPath[c.path]?.let { it.path to c } }.toMap()
                                    }.getOrNull()
                                }
                            }
                            look = remember(show, treeState, flatSizes, filteredState, q != null, diskHere, diskTree, basket, basketInk, changes) {
                                dev.niccc2007.filet.storage.DiskLook(
                                    show = show,
                                    sizes = if (q != null) filteredState else treeState ?: flatSizes,
                                    focus = if (diskTree) diskHere else null,
                                    basket = basket,
                                    basketInk = basketInk,
                                    changes = changes,
                                )
                            }
                        }
                        // ONE call site for the listing, Disk map on or off, with By type laid
                        // over it rather than in its place.
                        //
                        // Bug identified here: By type and its All files replaced the listing, and
                        // Disk map on and off called it from two different places - each of which
                        // threw the listing away with its scroll position, so switching By type
                        // off, or coming back from it, landed at the top of the tree. Kept
                        // composed underneath, the list is where it was left.
                        CompositionLocalProvider(
                            LocalFolderBytes provides (totals ?: LocalFolderBytes.current),
                            dev.niccc2007.filet.storage.LocalDiskLook provides look,
                        ) {
                            // Drawn instead of the listing, not over it, so no sealed picture is
                            // decrypted under an opaque page.
                            if (lockerPage != null && lockerPage.covers) {
                                dev.niccc2007.filet.locker.LockerPageView(vm, pane, lockerPage)
                            } else {
                                // The up row, then the head this folder has of its own: one item
                                // above the rows, so the list counts one lead whatever is in it.
                                val upOn by vm.prefs.upRow.collectAsState()
                                val up = UpRow.shows(
                                    on = upOn,
                                    folder = s.kind == PaneKind.FOLDER,
                                    cwd = s.cwd,
                                    searching = s.search.active,
                                    tree = view.tree,
                                    lockerTop = lockerPage != null,
                                    driveRoots = pane.rootsForDevice,
                                )
                                val note = archiveNote(vm, s)
                                val copyHead = dev.niccc2007.filet.apk.workingCopyHead(vm, s)
                                val head: (@Composable () -> Unit)? = if (lockerPage != null) {
                                    { dev.niccc2007.filet.locker.LockerAllTop(vm) }
                                } else note ?: copyHead
                                FolderBody(
                                    pane, vm, s, app, metrics, side, registry, onGhost, reach, if (diskBody) pane.disk else null,
                                    top = head,
                                    // In Disk map the up row stops at the mapped drive's top (D3).
                                    up = if (up && !(diskMap != null && s.cwd == diskRoot)) ({ pane.goUp() }) else null,
                                    upInto = if (up) s.cwd?.let { pane.upFrom(it) } else null,
                                )
                            }
                        }
                        if (diskBody && diskMap != null && diskHere != null && diskTypes != DiskPage.LIST) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background)
                                    .coversBelow(),
                            ) {
                                when (diskTypes) {
                                    DiskPage.ALL_FILES -> DiskLargest(diskMap, diskHere) { vm.diskGoTo(pane, it); diskTypes = DiskPage.LIST }
                                    else -> dev.niccc2007.filet.storage.DiskTypeList(
                                        map = diskMap,
                                        folder = diskHere,
                                        folderName = diskName,
                                        filter = tools.at(diskHere),
                                        onAllFiles = { diskTypes = DiskPage.ALL_FILES },
                                        onAddToBasket = { paths -> addPaths(vm, diskMap, paths) { null } },
                                        onOpen = { path -> vm.openPath(VPath.parse(path), pane) },
                                    )
                                }
                            }
                        }
                        // Duplicates: drawn in the list's place, over it, so the list keeps its
                        // scroll for when "‹ Back to the map" brings it back (J1).
                        if (diskBody && diskMap != null && diskHere != null && duplicatesOpen) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background)
                                    .coversBelow(),
                            ) {
                                DiskDuplicates(vm, pane, tools, diskMap, diskHere)
                            }
                        }
                    }
                    else -> SpecialBody(pane, vm, s, widthDp)
                }
                }
                BackToTopPill(backToTop)
                }
                if (basketUp && diskMap != null && diskRoot != null) {
                    val basket by diskMap.basket.items.collectAsState()
                    val over = app.drag?.over == DropTarget.Basket(diskRoot)
                    dev.niccc2007.filet.storage.BasketBar(
                        items = basket,
                        docked = fullView,
                        dragging = app.drag != null,
                        hot = over,
                        instant = instant,
                        onOpen = { if (basket.isNotEmpty()) basketOpen = true },
                        dropZone = basketDropZone(registry, "basket-${pane.id}", diskRoot),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                if (basketOpen && diskMap != null) {
                    dev.niccc2007.filet.storage.BasketReview(vm, diskMap, diskVolume) { basketOpen = false }
                }
                // Floating, and in EVERY pane rather than only the focused one. The
                // per-pane part is what makes split view unambiguous: "Paste" then means
                // THIS side and there is nothing to work out.
                // Lifted clear of the pick card when one is up, so the two floating things do
                // not land on top of each other. New folder stays reachable while choosing a
                // destination, which is exactly when somebody wants it.
                // Not over the Locker's gate: New folder and Paste there would only meet the lock.
                if (!(inLocker && !lockerOpen) && !fullView) Dock(pane, vm, s, app, liftBy = floating, fan = dockFan)
                // The pick, as a floating card in the listing it is asking about rather than a
                // band of chrome above it. It reports its own height so the dock clears it
                // exactly. See `PickDock`.
                PickDock(vm, pane) { pickHeight = it }
                // The extraction's settings, in the same place and measured the same way. Only
                // in the pane it is about: in split view the other side is an ordinary browser
                // and a card there would describe a folder it is not changing.
                val pendingExtract by vm.extractPlan.collectAsState()
                pendingExtract?.let { p ->
                    if (pane === vm.focusedPane()) {
                        // Reported back to zero when the card goes, so the listing stops
                        // reserving room for it.
                        androidx.compose.runtime.DisposableEffect(Unit) {
                            onDispose { extractHeight = 0 }
                        }
                        ExtractCard(
                            plan = p.plan,
                            destinationName = p.into.path,
                            busy = p.busy,
                            onWrap = {
                                vm.adjustExtract {
                                    it.copy(
                                        wrap = if (p.plan.wrapFolder != null) {
                                            dev.niccc2007.filet.vfs.provider.WrapChoice.FORCE_OFF
                                        } else {
                                            dev.niccc2007.filet.vfs.provider.WrapChoice.FORCE_ON
                                        },
                                    )
                                }
                            },
                            // One level at a time, either way. Both are explicit numbers rather
                            // than a toggle, because the answer is "how many", not "yes or no".
                            onStripLess = {
                                vm.adjustExtract {
                                    it.copy(stripLevels = (p.plan.strippedFolders.size - 1).coerceAtLeast(0))
                                }
                            },
                            onStripMore = {
                                vm.adjustExtract {
                                    it.copy(
                                        stripLevels = (p.plan.strippedFolders.size + 1)
                                            .coerceAtMost(p.plan.strippableLevels),
                                    )
                                }
                            },
                            onCollision = { c -> vm.adjustExtract { it.copy(onCollision = c ?: it.onCollision, ask = c == null) } },
                            onConfirm = vm::confirmExtract,
                            onDismiss = vm::cancelExtract,
                            // Asked of the DESTINATION, not of the archive's own folder.
                            // Extracting OUT of a read-only volume into a writable one is the
                            // case the merge had to keep working. Out of the Locker is not refused
                            // here: Extract asks first (see BrowserViewModel.leaving).
                            readOnly = vm.writeBlockReason(p.into),
                        ) { extractHeight = it }
                    }
                }
                // Only when there are two panes: alone on screen there is nowhere to drag
                // between, so a drop target for "this pane's own folder" is a control with
                // nothing to do.
                if (app.split != SplitMode.OFF) {
                    DropHerePane(
                        pane, app, registry, paneKey,
                        Modifier.align(Alignment.CenterEnd),
                        here = s.cwd?.name?.ifEmpty { null } ?: s.title,
                    )
                }
            }
            if (reach) {
                chips()
                // Slid away with the bars while a list scrolls, unless it is holding the search.
                androidx.compose.animation.AnimatedVisibility(
                    visible = headerShown && (!hand.barsHidden || s.search.open),
                    enter = androidx.compose.animation.expandVertically(expandFrom = Alignment.Top),
                    exit = androidx.compose.animation.shrinkVertically(shrinkTowards = Alignment.Top),
                ) { header() }
            }
        }
    }
}

/**
 * A strip down the right edge meaning "this folder, not one inside it".
 *
 * Only while a drag is in flight. A permanent strip would cost horizontal width in split view,
 * which on a phone is the scarcest thing on the screen - each pane gets a little over half a
 * portrait width, and spending 44dp of it forever on a problem that exists for two seconds at
 * a time is a bad trade. This appears exactly when it is the answer to something.
 *
 * It overlays the list rather than taking layout width, because reflowing the rows mid-drag
 * would move the row out from under the finger.
 *
 * No label on it: the drag ghost already reads "Copy to <folder>" from the resolved plan, so
 * the band would be repeating in 9sp what the ghost says in full beside the finger.
 */
@Composable
private fun DropHerePane(
    pane: PaneController,
    app: AppState,
    registry: DropRegistry,
    paneKey: String,
    modifier: Modifier,
    /** The folder this pane is showing, which is exactly what dropping here means. */
    here: String,
) {
    val dragging = app.drag != null
    val bandKey = "$paneKey-band"
    // Keyed on `dragging` as well as the key, so the rectangle is withdrawn the moment the
    // band stops being drawn. A registered rectangle with nothing drawn over it is a target
    // that accepts drops onto something invisible.
    DisposableEffect(bandKey, dragging) { onDispose { registry.remove(bandKey) } }
    if (!dragging) return

    val colors = Filet.colors
    val over = (app.drag?.over as? DropTarget.Pane)?.paneId == pane.id
    val refused = over && app.drag?.drop?.refusal != null

    Column(
        modifier
            .fillMaxHeight()
            .width(44.dp)
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
            .background(
                when {
                    refused -> colors.bad.copy(alpha = 0.22f)
                    over -> colors.accent.copy(alpha = 0.22f)
                    else -> colors.raised.copy(alpha = 0.92f)
                },
            )
            .onGloballyPositioned { c ->
                registry.put(
                    key = bandKey,
                    rect = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat())),
                    target = DropTarget.Pane(pane.id),
                    // Above the folder rows it sits on top of, or it would never be reachable -
                    // which is the entire bug this exists to fix.
                    depth = 2,
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            FiletIcons.FolderOpen,
            null,
            tint = if (refused) colors.bad else colors.accent,
            modifier = Modifier.size(20.dp),
        )
        // Only once the finger is actually on it. The ghost beside the finger says the verb
        // ("Copy to ..."); this says WHERE, because the whole point of the band is that it
        // means the folder you are looking at rather than any of the folders listed in it.
        if (over) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (refused) "Cannot drop here" else "Drop in\n" + here,
                fontSize = 8.5.sp,
                lineHeight = 11.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = if (refused) colors.bad else colors.fg2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 3.dp),
            )
        }
    }
}

@Composable
private fun PaneHeader(
    pane: PaneController,
    s: PaneState,
    focused: Boolean,
    widthDp: Int,
    sideLabel: String?,
    registry: DropRegistry,
    paneKey: String,
    paneId: Int,
    /** Drawn under the listing in reach mode, so the divider goes on the side facing the rows. */
    atBottom: Boolean = false,
    /** For Home's edit header: Reset and its Undo write the whole of Home's arrangement. */
    prefs: dev.niccc2007.filet.data.Prefs,
    /** What is said about this folder before its count: the folded Merge note of a split archive. */
    beforeCount: @Composable () -> Unit = {},
) {
    val colors = Filet.colors
    val homeEditing by pane.homeEditing.collectAsState()
    val homeUndo by pane.homeUndo.collectAsState()
    // The header is a drop target for the folder it names.
    //
    // The pane's background already means "this folder", but in a folder holding only folders
    // every row is a target and the rows cover every pixel - so the background never wins the
    // hit test and there is no way to drop HERE rather than one level down. The header is the
    // one strip that is always visible, always this pane's, and never a row.
    val headerKey = "$paneKey-header"
    DisposableEffect(headerKey) { onDispose { registry.remove(headerKey) } }
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.raised)
            .onGloballyPositioned { c ->
                registry.put(
                    key = headerKey,
                    rect = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat())),
                    target = DropTarget.Pane(paneId),
                    // Above a folder row, which is depth 1. The header does not overlap a row
                    // today; saying so here keeps the ordering true if the layout changes.
                    depth = 2,
                )
            },
    ) {
        if (atBottom) HorizontalDivider(color = colors.seam)
        if (s.kind == PaneKind.HOME && homeEditing) {
            // In place of the row below and at its height, so entering the edit state moves
            // nothing on the screen but the header itself.
            dev.niccc2007.filet.home.HomeEditHeader(
                undo = homeUndo != null,
                onReset = {
                    pane.setHomeUndo(prefs.homeSetup())
                    prefs.applyHomeSetup(dev.niccc2007.filet.data.Prefs.HomeSetup())
                },
                onUndo = {
                    homeUndo?.let(prefs::applyHomeSetup)
                    pane.setHomeUndo(null)
                },
                onDone = { pane.setHomeEditing(false) },
            )
        } else Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The focus dot: with two panes, "which one do the toolbar buttons act on" must
            // be answerable without tapping something to find out.
            Box(
                Modifier.size(6.dp).clip(CircleShape)
                    .background(if (focused) colors.accent else colors.lineSoft)
            )
            Spacer(Modifier.width(7.dp))
            // A or B, on the pane itself.
            //
            // The tabs carry the badge, but the tab strip is a row away from the panes and
            // says which TAB is which side - not which half of the screen. With two panes
            // open you read the pane, so the pane is where the letter has to be.
            if (sideLabel != null) {
                Text(
                    sideLabel,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (focused) MaterialTheme.colorScheme.onPrimary else colors.fg3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (focused) colors.accent else colors.high)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
                Spacer(Modifier.width(7.dp))
            }
            if (s.search.open) {
                PaneSearchField(pane, s, Modifier.weight(1f))
            } else {
                Text(
                    text = s.cwd?.path ?: s.title,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.fg2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                beforeCount()
                if (widthDp >= 200) {
                    Text(
                        countLabel(s), fontSize = 10.sp, color = colors.fg3,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
                // On every tab that searches, Home included. Home used to draw a full search
                // card instead, and the card cost a row of drives to say what this glyph says.
                // Gated on the plan rather than on a list of kinds: a glyph on a tab with
                // nothing to search is a control that does nothing, and About is one.
                if (searchOffered(s.kind)) {
                    Icon(
                        FiletIcons.Search, "Search this pane", tint = colors.fg2,
                        modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp))
                            .clickable { pane.openSearch(true) }.padding(4.dp),
                    )
                }
                // No edit control here for Home. A worded button did not fit beside search, and a
                // pencil the size of search read as out of place in a header every tab shares; the
                // way into Home's edit state is a hold, see HomeOverview.
            }
        }
        if (!atBottom) HorizontalDivider(color = colors.seam)
    }
}

@Composable
private fun PaneSearchField(pane: PaneController, s: PaneState, modifier: Modifier) {
    val colors = Filet.colors
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    val query = s.search.query
    // Filters in the query are drawn as chips at the start of the field ("ext: pdf ×"), where the
    // query language reads back as what it does (SEARCH.md §6.2). Typed as text, `ext:` was taken
    // for part of a file name by anyone who had not read the grammar, and nothing on screen said
    // otherwise. Only on the device search: a tab's filter is plain text and parses no fields.
    val chipped = searchChipsShown(s.kind)
    val split = remember(query, chipped) {
        if (chipped) QueryChips.split(query) else QueryChips.Split(emptyList(), query)
    }
    // The field holds the words after the chips. Its last value is kept so the caret and the
    // keyboard's composing word survive each keystroke; when a chip takes words out of it, or one
    // comes back in, it starts again with the caret at the end.
    var typed by remember { mutableStateOf(TextFieldValue(split.tail, TextRange(split.tail.length))) }
    val field = if (typed.text == split.tail) typed else TextFieldValue(split.tail, TextRange(split.tail.length))
    Column(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(FiletIcons.Search, null, tint = colors.accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        PillsThenField(
            modifier = Modifier.weight(1f),
            pills = {
                if (split.chips.isNotEmpty()) {
                    // As wide as the pills, scrolling with its cue past half the bar.
                    // IntrinsicSize.Max because HScroll fills the width it is given.
                    HScroll(modifier = Modifier.width(IntrinsicSize.Max), spacing = 4.dp) {
                        split.chips.forEachIndexed { i, chip ->
                            SearchPill(
                                text = chip.label,
                                on = true,
                                onRemove = { pane.setQuery(QueryChips.remove(query, i)) },
                                onClick = { pane.setQuery(QueryChips.edit(query, i)) },
                            )
                        }
                    }
                }
            },
        ) {
        Box(Modifier.fillMaxWidth()) {
            if (query.isEmpty()) {
                Text(
                    searchFieldHint(s.kind, s.title),
                    fontSize = 13.sp, color = colors.fg3,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = field,
                onValueChange = { v ->
                    val text = if (chipped) QueryChips.absorb(field.text, v.text) else v.text
                    typed = if (text == v.text) v else TextFieldValue(text, TextRange(text.length))
                    pane.setQuery(QueryChips.join(split.chips, text))
                },
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    // Backspace with nothing typed opens the last chip back into text, to be
                    // edited, as a tag field does; the chip's × is the way to drop one whole.
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key == Key.Backspace &&
                            field.text.isEmpty() && split.chips.isNotEmpty()
                        ) {
                            pane.setQuery(QueryChips.unchip(query))
                            true
                        } else {
                            false
                        }
                    },
            )
        }
        }
        // Empties the query, pills and all, and keeps the search open; the plain cross at the end
        // closes it. FILET-STANDARD section 7.
        if (query.isNotEmpty()) {
            Icon(
                FiletIcons.Clear, "Clear search", tint = colors.fg3,
                modifier = Modifier.size(22.dp).clip(CircleShape)
                    .clickable { pane.setQuery("") }.padding(4.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        // The count is always shown once there is a query; whether it is final is the line
        // below's job. A spinner in its place hid the number while it was the thing changing.
        if (s.search.query.isNotBlank()) {
            Text("${s.search.hits.size}", fontSize = 10.sp, color = colors.fg3)
            Spacer(Modifier.width(6.dp))
        }
        Icon(
            FiletIcons.Close, "Close search", tint = colors.fg2,
            modifier = Modifier.size(22.dp).clip(RoundedCornerShape(5.dp))
                .clickable { pane.openSearch(false) }.padding(3.dp),
        )
    }
    // One thin line while ANYTHING is still working - the sources, the walkers, the checker.
    // SEARCH.md §14.8. The old spinner followed the sources alone, so it stopped while rows were
    // still arriving and the answer looked final when it was not. A spacer of the same height
    // when idle, so the field does not jump as the line comes and goes.
    if (s.search.busy) {
        androidx.compose.material3.LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(1.5.dp),
            color = colors.accent,
            trackColor = colors.lineSoft,
        )
    } else {
        Spacer(Modifier.padding(top = 4.dp).height(1.5.dp))
    }
    }
}

/**
 * The pills, then the field in the rest of the width.
 *
 * Bug identified here: the two were weighted children of the bar's row, the pills with
 * `fill = false`. A row hands each weighted child its share up front and never gives back what a
 * `fill = false` child leaves unused, so with one short pill the field took half the bar, the row
 * ended in the middle, and the count and the close cross were drawn there, next to the field. The
 * pills are measured first, up to half the width; the field gets exactly what is left.
 */
@Composable
private fun PillsThenField(
    modifier: Modifier,
    pills: @Composable () -> Unit,
    field: @Composable () -> Unit,
) {
    androidx.compose.ui.layout.Layout(contents = listOf(pills, field), modifier = modifier) { (p, f), c ->
        val gap = 5.dp.roundToPx()
        val pill = p.firstOrNull()?.measure(androidx.compose.ui.unit.Constraints(0, c.maxWidth / 2, 0, c.maxHeight))
        val used = if (pill == null) 0 else pill.width + gap
        val w = (c.maxWidth - used).coerceAtLeast(0)
        val box = f.first().measure(androidx.compose.ui.unit.Constraints(w, w, 0, c.maxHeight))
        val h = maxOf(pill?.height ?: 0, box.height).coerceIn(c.minHeight, c.maxHeight)
        layout(c.maxWidth, h) {
            pill?.placeRelative(0, (h - pill.height) / 2)
            box.placeRelative(used, (h - box.height) / 2)
        }
    }
}

/**
 * What the index is doing, while you are searching it.
 *
 * Searching during the first crawl used to look like the search being broken: the folder you
 * wanted had not been walked yet, so it returned nothing and said nothing. The crawl is now
 * steered toward the query (`CrawlPriority.kt`), and this is the half of that the user can
 * see - because a detour nobody is told about is indistinguishable from a slow index.
 */
@Composable
private fun CrawlNotice(index: dev.niccc2007.filet.index.IndexStatus) {
    if (!index.running) return
    val colors = Filet.colors
    val steered = index.steeredFor
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.sel)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp, color = colors.accent)
        Spacer(Modifier.width(9.dp))
        Text(
            // Both numbers, each labelled.
            //
            // Bug identified: this printed `scanned` and called them "files". `scanned` counts
            // THIS PASS, so it starts near zero on every launch - which made a restart look like
            // the index had shrunk from 31k to 21k. It had not: the database held 42,535 rows
            // throughout, and a pass had completed. See SearchReach.indexingLine.
            SearchReach.indexingLine(index, steered),
            fontSize = 9.5.sp,
            color = colors.fg2,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The reach chips are not decoration: tapping one is how the query language gets discovered
 * (SEARCH.md §6.2). Reach is explicit rather than guessed, because the second ambiguity after
 * "which pane" is "how far" - and the chips are in ladder order, each one strictly wider than
 * the last, so widening a search is always the next chip to the right.
 */
@Composable
private fun ScopeChips(
    current: Reach,
    nativeOnly: Boolean,
    nativeMatters: Boolean,
    origin: String,
    offered: List<Rung>,
    onPick: (Reach) -> Unit,
    onNative: (Boolean) -> Unit,
    canChoose: Boolean = false,
    onChoose: () -> Unit = {},
    hidden: Boolean = false,
    onHidden: (Boolean) -> Unit = {},
) {
    val colors = Filet.colors
    HScroll(
        modifier = Modifier.background(colors.raised).padding(vertical = 5.dp),
        contentPadding = 8.dp,
        spacing = 5.dp,
    ) {
        for (rung in offered) {
            SearchPill(rung.label, on = rung.reach == current) { onPick(rung.reach) }
        }
        // The precise path, after the fast one. Lit when the reach in force is a set of drives
        // no rung names - otherwise nothing in the row would be ticked and the chips would read
        // as having lost track of what is being searched.
        if (canChoose) {
            val custom = offered.none { it.reach == current }
            SearchPill(if (custom) driveCount(current) else "Drives…", on = custom) { onChoose() }
        }
        // Hidden folders, in the search bar itself and saved on its own. SEARCH.md §14.5. With
        // the browser's show-hidden on, the first answer to "minecraft" was a thumbnail inside
        // .hwthumbnails; whether to SEE dot-folders while browsing is not whether a cache belongs
        // in an answer, so the two are separate switches.
        SearchPill("Hidden folders", on = hidden) { onHidden(!hidden) }
        // The native switch sits with the scopes because it answers the same question they do:
        // how hard to look. An index can be cold and nobody can see that from the outside, so
        // "look again properly" is a control rather than something to be guessed at.
        //
        // Dimmed where it cannot matter. For a single folder the index declines anyway, so the
        // walk is already the only source and turning this on removes nothing - which is
        // exactly what it looked like when it was drawn the same as everywhere else.
        SearchPill(
            if (nativeMatters) "Native search" else "Native search · already",
            on = nativeOnly,
            enabled = nativeMatters,
        ) { onNative(!nativeOnly) }
        // What actually answered. Without it a re-run that finds the same rows reads as a
        // control that is not connected to anything.
        if (origin.isNotEmpty()) {
            Text(origin, fontSize = 9.5.sp, color = colors.fg3, modifier = Modifier.padding(start = 3.dp))
        }
    }
}

/**
 * The query language, as things you can tap.
 *
 * Nobody discovers `inzip:` by guessing. A chip writes the token into the box and leaves the
 * caret after it, so the field is learned by using it once - the same trick the scope chips
 * play, extended from "how far" to "by what".
 *
 * The row follows what is being typed ([QueryChips.suggest]). While a field's value is being
 * typed it offers that field's values (`type:` image, video…; `ext:` pdf, jpg…), and a tap
 * finishes the filter into a chip in the field. Bug identified here: the row only ever offered
 * the field names, so `type:` was left with no hint of what may follow it, and `type:pictures`
 * or `type:pdf` were guesses. A field already in the query is not offered again.
 *
 * The container fields are listed **only when something is registered to populate them**
 * (`IndexStatus.containerFacts`). A chip that inserts `pkg:` into an index that has never
 * looked inside an APK returns an empty list and reads as a broken search, which is exactly
 * what R1 exists to prevent.
 */
@Composable
private fun FieldChips(query: String, containerFacts: Boolean, onPick: (String) -> Unit) {
    val colors = Filet.colors
    val fields = remember(containerFacts) {
        buildList {
            addAll(listOf("type:", "ext:", "size:>", "modified:<", "name:", "from:"))
            if (containerFacts) addAll(listOf("pkg:", "class:", "perm:", "label:", "inzip:"))
            add("dup:1")
        }
    }
    val offered = remember(query, fields) { QueryChips.suggest(query, fields) }
    HScroll(
        // A floor on the height, so the list below does not jump while a value with nothing to
        // offer (`name:`) is typed.
        modifier = Modifier.background(colors.raised).heightIn(min = 28.dp).padding(vertical = 4.dp),
        contentPadding = 8.dp,
        spacing = 5.dp,
    ) {
        for (s in offered) {
            Text(
                text = s.label,
                fontSize = 10.sp,
                color = colors.fg2,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .border(1.dp, colors.lineSoft, RoundedCornerShape(5.dp))
                    .clickable { onPick(s.query) }
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
    }
}

/**
 * Disk map's figures for every folder a tree shows, measured against [focus], read off the main
 * thread on each tick of the walk. The pane's own figures cover only the folder's own rows, and a
 * tree's run deeper.
 */
@Composable
private fun rememberTreeSizes(map: DiskMap, s: PaneState, focus: VPath?): kotlinx.coroutines.flow.StateFlow<DiskSizes?>? {
    if (focus == null) return null
    val dirs = remember(s.visible, s.open, s.branches) {
        TreeRows.flatten(s.visible, s.open, s.branches)
            .filter { it.node.isDir && !it.loading && !it.empty }
            .map { it.node.path to it.node.path.toString() }
    }
    val flow = remember(map) { kotlinx.coroutines.flow.MutableStateFlow<DiskSizes?>(null) }
    LaunchedEffect(map, focus, dirs) {
        map.revision.collectLatest {
            flow.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                map.read { m -> DiskSizes.read(m, focus, focus.toString(), dirs + (focus to focus.toString()), map.walking.value) }
            }
        }
    }
    return flow
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun FolderBody(
    pane: PaneController,
    vm: BrowserViewModel,
    s: PaneState,
    app: AppState,
    metrics: PaneMetrics,
    side: Side,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
    reach: Boolean = false,
    /** Disk map's figures while it is on; non-null means Disk map is on. Rows read them through LocalDiskLook. */
    disk: kotlinx.coroutines.flow.StateFlow<DiskSizes?>? = null,
    /**
     * Drawn above the rows as the list's first item, edge to edge, and scrolled with them: the
     * Locker's Home at its top folder. Above the empty note too, so an empty folder still has it.
     */
    top: (@Composable () -> Unit)? = null,
    /**
     * The up row's action, or null when there is none (UpRow.shows). A list draws it as a row
     * under [top]; a grid as the first tile, after [top], which spans the grid. The head is the
     * folder's own, so it comes first in both.
     */
    up: (() -> Unit)? = null,
    /** Where [up] goes: files dropped on the up row are dropped into it. Null takes no drop. */
    upInto: VPath? = null,
) {
    // One-handed mode's band over this list, if any (ReachBand): the reveal and the top pull read it.
    val upKey = "up-${pane.id}"
    val band = LocalBand.current
    // The real selection, as a State that is only ever READ inside a row. Read here, it would
    // put FolderBody back in the path of every tap.
    val selection = remember(pane) {
        pane.state.map { it.selected }.distinctUntilChanged()
    }.collectAsState(pane.state.value.selected)

    // Where a held press landed, so the menu opens at the finger rather than at the top of the
    // screen. Null when no menu is open.
    var menuAt by remember { mutableStateOf<Pair<VNode, Offset>?>(null) }
    // True when the menu selected the row itself rather than being opened on a real selection -
    // dismissing without choosing then puts the selection back how it was.
    var menuSelectedIt by remember { mutableStateOf(false) }

    // What taps do here (#34): the tree's set in a tree, the lists' set otherwise - one table,
    // `TapPlan`, read live by the handlers below so a change in Settings reaches every row.
    val folderView = rememberView(vm, s.cwd)
    val (tapSet, inTree) = rememberTaps(vm, s)
    val liveTaps = rememberUpdatedState(tapSet)
    val liveInTree = rememberUpdatedState(inTree)
    var peekFor by remember { mutableStateOf<VNode?>(null) }

    // A double tap selects the row - adding it to a running selection, or starting one - and
    // opens the menu on it. The selection stays after the menu closes: it was asked for.
    val onDoubleTapRow: (VNode, Offset) -> Unit = { node, at ->
        val current = pane.selectionNow()
        if (node.path !in current) {
            if (current.isEmpty()) pane.selectOnly(node) else pane.toggleSelect(node)
        }
        menuSelectedIt = false
        menuAt = node to at
    }

    // The icon, and a grid tile's corner circle: a tap there toggles the selection whether or
    // not one is running. The rest of the row keeps meaning open.
    val onIconTap: (VNode) -> Unit = { node ->
        pane.toggleSelect(node)
    }

    // One row's action from the tap table (#34). Each is something a row already offered
    // somewhere - the menu, the peek, Details - so a tap set moves an action, never invents one.
    val runTap: (VNode, TapDo, Offset) -> Unit = { node, act, at ->
        runRowTap(pane, vm, node, act, at, liveInTree.value, onMenu = onDoubleTapRow, onPeek = { peekFor = it })
    }
    val tapRow: (VNode, Int, Offset) -> Unit = { node, n, at ->
        val tap = when (n) {
            1 -> Tap.ONE
            2 -> Tap.TWO
            else -> Tap.THREE
        }
        runTap(node, liveTaps.value.of(node.isDir, tap), at)
    }
    val holdDoes: (VNode) -> TapDo = { liveTaps.value.of(it.isDir, Tap.HOLD) }

    // `action` is what the press found when it STARTED. Read here instead, it always saw the
    // row the press had just selected, and the menu opened on every long press - covering the
    // rows somebody was about to select next, which is how it was reported.
    val onHeldStill: (VNode, Offset, LongPressAction) -> Unit = { node, at, action ->
        when (action) {
            // A range extension is its own feedback: the rows light up and the bar counts them.
            // Opening a menu on top of that would bury the thing the gesture just did.
            LongPressAction.EXTEND -> Unit
            // A fresh press does what Hold is set to. Select and Peek acted when the press
            // started (see `dragModifier`); Menu selected the row then and opens now, putting
            // the selection back if nothing is chosen; the rest act now that the finger has
            // stayed rather than dragged.
            LongPressAction.MENU -> when (val d = holdDoes(node)) {
                TapDo.SELECT, TapDo.PEEK, TapDo.NOTHING -> Unit
                TapDo.MENU -> { menuSelectedIt = true; menuAt = node to at }
                else -> runTap(node, d, at)
            }
            // Pressing what is already selected is asking about it: the menu, for all of them.
            LongPressAction.MENU_FOR_SELECTION -> { menuSelectedIt = false; menuAt = node to at }
        }
    }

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

    // A grid tile held still, lifted. Select comes first: it is what the hold used to do, now
    // one tap further away rather than gone. Delete only where the folder can be written.
    peekFor?.let { node ->
        val writable = vm.writeBlockReason(s.cwd ?: node.path.parent) == null
        dev.niccc2007.filet.handlers.TilePeek(
            vm = vm,
            node = node,
            actions = listOfNotNull(
                dev.niccc2007.filet.handlers.PeekAction(FiletIcons.Check, "Select") {
                    pane.selectOnly(node)
                },
                dev.niccc2007.filet.handlers.PeekAction(FiletIcons.Open, "Open") { rowClick(pane, node) },
                dev.niccc2007.filet.handlers.PeekAction(FiletIcons.Share, "Share") { vm.share(node) },
                if (writable) {
                    dev.niccc2007.filet.handlers.PeekAction(FiletIcons.Delete, "Delete", danger = true) {
                        vm.confirmDeleteOf(listOf(node))
                    }
                } else {
                    null
                },
            ),
            onDismiss = { peekFor = null },
        )
    }
    val peekTile: (VNode) -> Unit = { peekFor = it }
    val unpeekTile: () -> Unit = { peekFor = null }

    // Changes lit (I1): the most changed rows first, until it is turned off.
    val changedBy = dev.niccc2007.filet.storage.LocalDiskLook.current?.changes
    val rows = remember(s.visible, changedBy) { dev.niccc2007.filet.storage.DiskNotes.byChange(s.visible, changedBy) }
    // The tree is the same list with the opened folders spliced into it, and only when the
    // view is on and nothing is being searched - a search result's row already says where it
    // is, and indenting hits under folders they are not in would be a lie. See `TreeRows`.
    val treeOn = folderView.tree
    // In Disk map too, where it is TreeSize (approved storage mock, round 3): Disk map keeps the
    // list's own sort now, so a tree's folder order is no longer at odds with it.
    val tree = treeOn && !s.search.active
    // In Disk map's Size order every level of the tree is in that order too, by the measured
    // totals - once the walk has ended, as the folder's own rows are, so nothing jumps while it
    // runs. Read through a derived state that only moves when the walk settles or a settled
    // figure changes, not on every tick.
    val diskLook = dev.niccc2007.filet.storage.LocalDiskLook.current
    val sortSpec = folderView.sortFor(diskLook != null)
    val settledSizes by remember(diskLook) {
        androidx.compose.runtime.derivedStateOf { diskLook?.sizes?.value?.takeIf { !it.walking } }
    }
    val branches = remember(s.branches, sortSpec, settledSizes, tree) {
        val sizes = settledSizes
        if (!tree || sizes == null || !dev.niccc2007.filet.storage.DiskOrder.bySize(sortSpec)) {
            s.branches
        } else {
            s.branches.mapValues { (_, kids) -> dev.niccc2007.filet.storage.DiskOrder.sorted(kids, sortSpec, sizes::sizeOf) }
        }
    }
    val freshTree = remember(rows, s.open, branches, tree) {
        if (tree) TreeRows.flatten(rows, s.open, branches) else emptyList()
    }
    // A folder opening or closing in place is animated; everything else the tree does lands at
    // once. While a fold is being armed the rows on screen stay a frame or two. See TreeMotion.
    // Disk map's tree is this list too, so it moves the same way.
    val treeMotion = remember { TreeMotion() }
    val treeMoves = tree && !dev.niccc2007.filet.ui.reduceMotion()
    val treeNow = remember(freshTree, s.cwd) { TreeMotion.inputsOf(s.cwd, rows, s.open, branches, freshTree) }
    val treeRows = treeMotion.rows(freshTree, treeNow, treeMoves)
    // Room for a chevron at the tree's top level only when that level has a folder in it: a level
    // of files alone lines up at the edge, as a list does (hub 5c10f0aa54f18e51).
    val topGutter = remember(treeRows) { TreeRows.topGutter(treeRows) }
    LaunchedEffect(treeMotion, treeNow) { treeMotion.settle(freshTree, treeNow, treeMoves) }
    val listKeys = remember(tree, rows, treeRows) { rowKeys(tree, rows, treeRows) }
    // Which folder a drop on each tree row lands in. See `TreeDrop`.
    val treeHomes = remember(treeRows, s.cwd) { TreeDrop.homes(treeRows, s.cwd) }
    // The run of rows the working folder's outline goes round: the folder itself, then
    // everything under it, which in a flattened tree is always one contiguous block.
    //
    // A `loading` placeholder carries its PARENT's node, so its path equals the active
    // folder's rather than sitting under it - without allowing for that the box would stop
    // at the row saying "Reading…" and leave the branch being read outside the frame.
    val frame = remember(treeRows, s.active) {
        val at = s.active
        val first = if (at == null) -1 else with(TreeRows) {
            treeRows.indexOfFirst { it.isRowOf(at) && !it.loading }
        }
        if (first < 0 || at == null) {
            null
        } else {
            var last = first
            var i = first + 1
            while (i < treeRows.size) {
                val row = treeRows[i]
                // TreeBranch.under, so the rail runs on through an archive open inside it.
                if (!row.loading && (row.node.path == at || !TreeBranch.under(at, row.node.path))) break
                last = i
                i++
            }
            first..last
        }
    }
    // How far this tree steps in per level: fixed by the view size, and stopping at two screen
    // widths. A deep tree slides sideways instead of squeezing - see `TreeScale` and
    // `TreeSlide`. One value for every row, read by the padding and the guides alike.
    val screenDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val steps = remember(metrics.step, screenDp, metrics.icon) {
        TreeScale.of(metrics.step, screenDp, metrics.icon)
    }
    if (rows.isEmpty()) {
        val empty = if (s.search.active) {
            val current = ReachLadder.resolve(s.search.reach, s.cwd, pane.reachDrives)
            val rungs = ReachLadder.rungsFor(s.cwd, pane.reachDrives)
            emptySearchNote(
                reach = current,
                wider = rungs.dropWhile { it.reach != current }.drop(1).firstOrNull()?.label,
                index = vm.indexStatus.collectAsState().value,
            )
        // A failure says what failed in the same place (FILET-STANDARD §7, Empty states).
        // Bug identified here: the pane kept a listing's error and never drew it, so an archive
        // that could not be read - damaged, or a set with a part missing - said "This folder is
        // empty", which is the one answer that was certainly wrong.
        } else s.error ?: "This folder is empty"
        // A phone folder Android refused, Android/data and obb among them: the way out is Elevated
        // access (mock P5).
        val elevatedOn = dev.niccc2007.filet.elevated.ElevatedPoint.rememberOn()
        val closed = s.error != null && !s.search.active && !elevatedOn &&
            dev.niccc2007.filet.elevated.ElevatedPoint.opens(s.cwd, androidx.compose.ui.platform.LocalContext.current.packageName, s.refused)
        if (top == null && up == null) {
            if (closed) dev.niccc2007.filet.elevated.ElevatedClosedNote(Modifier.fillMaxSize())
            else EmptyNote(empty, Modifier.fillMaxSize())
        } else {
            Column(Modifier.fillMaxSize().scrollDown()) {
                top?.invoke()
                if (up != null) {
                    if (metrics.step.isGrid) {
                        // One cell's width, where the grid's first tile would stand.
                        val across = metrics.widthDp - 12f
                        val cell = across / TileGrid.columns(across, (metrics.step.tile ?: 1).toFloat())
                        Box(Modifier.padding(6.dp).width(cell.dp)) {
                            UpTile(metrics, up, pane::holdUp, upLit(app, upInto), upDropZone(registry, upKey, upInto))
                        }
                    } else {
                        UpRowView(metrics, up, pane::holdUp, upLit(app, upInto), upDropZone(registry, upKey, upInto))
                    }
                }
                if (closed) dev.niccc2007.filet.elevated.ElevatedClosedNote(Modifier.fillMaxWidth())
                else EmptyNote(empty, Modifier.fillMaxWidth().padding(top = 48.dp, bottom = 48.dp))
            }
        }
        return
    }
    // The lazy index of a row: what stands before the rows. In a list the up row and the top are
    // one item; in a grid the top spans a line and the up tile is a cell of its own.
    val lead = if (metrics.step.isGrid) {
        (if (top != null) 1 else 0) + (if (up != null) 1 else 0)
    } else if (top != null || up != null) 1 else 0

    // One scroll position per TAB and per FOLDER, kept by the pane.
    //
    // Bug identified here, twice. The list state was first remembered by this composable, which
    // is the same one whichever tab it is drawing, so tab 2 inherited tab 1's scroll; it was then
    // parked per pane, but only for the folder the pane was in, so Back put the folder being
    // returned to at its first row. The pane now files a position for every folder it has been
    // in (see ScrollMemory), and a folder RETURNED to - Back, Forward, Up, or a tab put back at
    // launch - is scrolled back to it. See `PaneState.resume`.
    //
    // Put back AS THE STATE IS MADE only for a return whose row is already here - a tab shown
    // again, whose rows never left - so it is drawn in place with no jump.
    //
    // Bug identified here, twice over. These states are made again every time a folder starts
    // loading, because the listing returns early while it has no rows. They used to take the
    // folder's last position unconditionally: so a folder opened FRESH, from Home or the side
    // bar, came up wherever it was left some earlier time; and a long folder returned to by Back
    // was handed an index its first chunk of rows did not reach yet, was clamped short of it, and
    // was then marked as handled - so the effect below that waits for the row never ran, and Back
    // out of an archive landed near the top. A return whose row has not arrived starts at the top
    // and leaves the position to that effect.
    val place = pane.placeOf(s)
    val parked = remember(pane.id) {
        if (!s.resume) return@remember null
        val marks = place?.let { pane.scroll.at(it) } ?: return@remember null
        val grid = metrics.step.isGrid
        val mark = (if (grid) marks.grid else marks.list) ?: return@remember null
        val settled = !s.loading && (!tree || s.cwd == null || TreeRows.foldsRead(s.cwd, s.open, s.branches))
        val keys: List<Any> = if (grid) rows.map { it.path.toString() } else listKeys
        (ScrollMemory.resolve(mark, keys, settled, lead) as? ScrollMemory.Outcome.Scroll)?.let { grid to it }
    }
    val listState = remember(pane.id) {
        val at = parked?.takeIf { !it.first }?.second
        androidx.compose.foundation.lazy.LazyListState(at?.index ?: 0, at?.offset ?: 0)
    }
    val gridState = remember(pane.id) {
        val at = parked?.takeIf { it.first }?.second
        androidx.compose.foundation.lazy.grid.LazyGridState(at?.index ?: 0, at?.offset ?: 0)
    }
    // The folder a parked position was put back for by being remembered above. The "new folder
    // starts at the top" effect skips exactly that one landing.
    var resumedIn by remember(pane.id) { mutableStateOf(if (parked != null) s.cwd else null) }

    // Filed as it changes, so leaving the folder by any route - a tap, Back, a tab switch, the
    // app closing - finds its position already written. The first value is dropped: it is the
    // position the folder arrived at, which is either the top, the one just put back, or for a
    // moment the PREVIOUS folder's, since the list state is the pane's and not the folder's.
    LaunchedEffect(pane.id, s.cwd, s.resume) {
        val at = place ?: return@LaunchedEffect
        if (s.resume) return@LaunchedEffect
        snapshotFlow {
            val moving = listState.isScrollInProgress || gridState.isScrollInProgress
            moving to ScrollMemory.Marks(list = markOf(listState), grid = markOf(gridState))
        }
            .drop(1)
            .collect { (moving, marks) ->
                if (!moving) {
                    pane.parkScroll(at, marks)
                    dev.niccc2007.filet.log.FiletLog.i("scroll") { "filed list=${marks.list} grid=${marks.grid}" }
                }
            }
    }

    // A folder with documents or books in it: the engine most of them need gets ready while the list
    // is at rest. Only names are looked at; what is started, and when it is let go, is DocEngines' own.
    val screen = LocalContext.current
    LaunchedEffect(pane.id, s.cwd, s.loading) {
        if (s.loading) return@LaunchedEffect
        val kind = dev.niccc2007.filet.readers.DocEngines.likely(s.visible.map { it.name }) ?: return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress || gridState.isScrollInProgress }.collectLatest { moving ->
            if (moving) return@collectLatest
            kotlinx.coroutines.delay(600)
            dev.niccc2007.filet.readers.DocEngines.expect(screen, kind)
        }
    }

    // The row a long press in the search results opened a menu for. The same sheet every other
    // list uses, so the actions do not differ by which screen you found the file on.
    var searchMenuFor by remember { mutableStateOf<VNode?>(null) }


    // A new folder starts at the top - unless something asked to be revealed in it, in which
    // case scrolling to the top is exactly what would undo the reveal, or it is being returned
    // to, which the effect after this one answers.
    LaunchedEffect(pane.id, s.cwd) {
        val resumed = resumedIn != null && resumedIn == s.cwd
        resumedIn = null
        // Grid and list keep their places by the same rule, yet a grid was seen landing at the
        // top on Back; these lines say which branch ran, so one session log settles where.
        dev.niccc2007.filet.log.FiletLog.i("scroll") {
            "arrived resumed=$resumed resume=${s.resume} reveal=${s.revealTarget != null} grid=${metrics.step.isGrid}"
        }
        if (resumed) {
            pane.resumeHandled()
            return@LaunchedEffect
        }
        if (s.resume) return@LaunchedEffect
        if (s.revealTarget == null) {
            listState.scrollToItem(0)
            gridState.scrollToItem(0)
            // Filed as well: the position kept for this folder is the one it was last SEEN at,
            // so a later return comes back to the top it was opened at rather than to a visit
            // before that.
            place?.let { pane.parkScroll(it, ScrollMemory.Marks(list = ScrollMemory.Mark(0, 0), grid = ScrollMemory.Mark(0, 0))) }
        }
    }

    // A folder returned to goes back to the row it was scrolled to.
    //
    // Waited for the way a reveal is: a folder arrives in chunks and a tree's branches after it,
    // so the row a position names may not be there yet, and scrolling early lands on whichever
    // file happens to be at that index so far. ScrollMemory.resolve says scroll or wait.
    LaunchedEffect(pane.id, s.cwd, s.resume, listKeys, s.loading, s.branches) {
        if (!s.resume) return@LaunchedEffect
        val grid = metrics.step.isGrid
        val marks = place?.let { pane.scroll.at(it) }
        val mark = if (grid) marks?.grid else marks?.list
        // Nothing to go back to, or something else owns the scroll: a reveal, or a search whose
        // rows are not the folder's.
        if (mark == null || s.revealTarget != null || s.search.active) {
            dev.niccc2007.filet.log.FiletLog.i("scroll") {
                "resume skipped grid=$grid mark=$mark reveal=${s.revealTarget != null} search=${s.search.active}"
            }
            if (s.revealTarget == null) {
                listState.scrollToItem(0)
                gridState.scrollToItem(0)
            }
            pane.resumeHandled()
            return@LaunchedEffect
        }
        // A drag on the list means they are reading it themselves now.
        if (listState.isScrollInProgress || gridState.isScrollInProgress) {
            pane.resumeHandled()
            return@LaunchedEffect
        }
        val treeRead = !tree || s.cwd == null || TreeRows.foldsRead(s.cwd, s.open, s.branches)
        val keysNow: List<Any> = if (grid) rows.map { it.path.toString() } else listKeys
        val o = ScrollMemory.resolve(mark, keysNow, settled = !s.loading && treeRead, lead = lead)
        dev.niccc2007.filet.log.FiletLog.i("scroll") {
            "resume grid=$grid mark=$mark rows=${keysNow.size} loading=${s.loading} -> $o"
        }
        when (o) {
            ScrollMemory.Outcome.Wait -> return@LaunchedEffect
            is ScrollMemory.Outcome.Scroll -> {
                if (grid) gridState.scrollToItem(o.index, o.offset) else listState.scrollToItem(o.index, o.offset)
                pane.resumeHandled()
            }
        }
    }

    // Scroll a revealed file into the middle, once the listing has finished arriving.
    //
    // Keyed on `loading` as well as the rows, and that key is the fix: a folder now arrives in
    // chunks, so the effect fires several times per listing and the last of those firings is the
    // one that can be trusted. See RevealScroll.act for why waiting is the answer to both
    // "is it here" and "where is it".
    //
    // In a tree the target is usually INSIDE a branch, so it is looked for in the flattened rows
    // and "settled" waits for the branches as well as the listing. Bug identified here: the
    // search ran over the pane's own listing only, so a jump that opened the tree down to a
    // folder found nothing at the top level, gave up the moment the volume's listing finished,
    // and left the folder it had just opened out of sight. See `TreeRows.foldsRead`.
    // A row just made here (#89): lit once the reveal above has brought it on screen, then let go.
    val flashIndex = s.flash?.let { f ->
        val i = if (tree) TreeRows.revealIndex(treeRows, f) else rows.indexOfFirst { it.path == f }
        if (i >= 0) i + lead else -1
    } ?: -1
    val flashLight = remember(pane) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(s.flash) {
        val made = s.flash ?: return@LaunchedEffect
        // The pane's state is a StateFlow, so it is waited on as one. Bug identified here: this
        // waited through snapshotFlow, which only sees Compose state, so it never heard the
        // reveal finish and always fell through at the timeout - the row was lit four seconds
        // after it was made, long after anyone was looking for it.
        kotlinx.coroutines.withTimeoutOrNull(4_000) {
            pane.state.first { it.revealTarget == null }
        }
        flashLight.snapTo(0f)
        flashLight.animateTo(1f, androidx.compose.animation.core.tween(160))
        kotlinx.coroutines.delay(500)
        flashLight.animateTo(0f, androidx.compose.animation.core.tween(900))
        pane.flashDone(made)
    }
    val flashColour = Filet.colors.accent

    LaunchedEffect(s.revealTarget, rows, treeRows, s.loading) {
        val target = s.revealTarget ?: return@LaunchedEffect
        val index = if (tree) TreeRows.revealIndex(treeRows, target) else rows.indexOfFirst { it.path == target }
        val count = if (tree) treeRows.size else rows.size
        val treeRead = !tree || s.cwd == null || TreeRows.foldsRead(s.cwd, s.open, s.branches)
        // A focus put back by Back or Forward scrolls only when its row is off screen: the
        // rail moving is the whole answer otherwise.
        if (s.revealIfHidden && index >= 0) {
            val shown = if (metrics.step.isGrid) gridState.layoutInfo.visibleItemsInfo.map { it.index }
            else listState.layoutInfo.visibleItemsInfo.map { it.index }
            if (RevealScroll.stays(onlyIfHidden = true, row = index + lead, shown = shown)) {
                pane.revealHandled()
                return@LaunchedEffect
            }
        }
        val act = RevealScroll.act(
            settled = !s.loading && treeRead,
            rowCount = count,
            targetIndex = index,
            // A drag on the list means they are reading it themselves now.
            userTookOver = listState.isScrollInProgress || gridState.isScrollInProgress,
        )
        when (act) {
            RevealScroll.Act.WAIT -> return@LaunchedEffect
            RevealScroll.Act.GIVE_UP -> {
                pane.revealHandled()
                return@LaunchedEffect
            }
            RevealScroll.Act.SCROLL_AGAIN, RevealScroll.Act.SCROLL_DONE -> Unit
        }
        // One-handed mode: a row that needs the list moved off its top closes the band first and
        // is centred in the viewport it will actually have. Centred under an open band, it ended a
        // quarter of the way down once the band closed behind the scroll.
        if (band != null && band.open > 0f && index > 0) {
            band.close()
            androidx.compose.runtime.withFrameNanos { }
        }
        if (metrics.step.isGrid) {
            val info = gridState.layoutInfo
            val perRow = info.visibleItemsInfo.count { it.row == 0 }.coerceAtLeast(1)
            val rowsUp = RevealScroll.rowsOnScreen(info.viewportSize.height, info.visibleItemsInfo.firstOrNull()?.size?.height ?: 0)
            gridState.scrollToItem(
                RevealScroll.firstVisibleFor(index, rowsUp * perRow, rows.size) + lead
            )
        } else {
            val info = listState.layoutInfo
            val onScreen = RevealScroll.rowsOnScreen(
                info.viewportSize.height,
                info.visibleItemsInfo.firstOrNull()?.size ?: 0,
            )
            listState.scrollToItem(RevealScroll.firstVisibleFor(index, onScreen, count) + lead)
        }
        // Only once the listing is final. Letting it go on the first hit would leave the row
        // wherever the partial list put it when the rest arrived and moved it.
        if (act == RevealScroll.Act.SCROLL_DONE) pane.revealHandled()
    }

    // Pulling past either end re-lists the folder. Both ends: the top is conventional, and
    // the bottom is where you already are when a long listing has gone stale under you.
    // Asked of whichever container is actually on screen. Combining both happens to give the
    // right answer today - an unattached lazy state reports it cannot scroll either way, so
    // the idle one is neutral under an AND - but that is a coincidence of the default, not a
    // statement about which list the finger is on.
    val listDisplay = vm.prefs.entry.collectAsState().value
    // Disk map puts the size beside every row - a folder's total, a file's own size - whatever
    // the row details say, since the size is the whole point of the mode. Nothing is saved: the
    // list is as it was when the mode is turned off.
    val display = remember(listDisplay, disk != null) {
        if (disk == null) listDisplay else listDisplay.copy(sideFile = DetailPart.SIZE, sideFolder = DetailPart.TOTAL)
    }
    // The figures themselves are never read here. Bug identified here: this body used to read
    // the walk's revision itself, so the whole list - every row on screen - was recomposed four
    // times a second while the walk ran, to move bars that only need a redraw. Each row reads
    // them through LocalDiskLook, in its draw pass.

    val grid = metrics.step.isGrid
    // In one-handed mode a pull at the top opens the band first and refreshes only once it is
    // whole; in Pull down it never refreshes (the bottom pull does). See OneHand.topPullRefreshes.
    val topRefreshes = LocalHand.current.topPullRefreshes
    val pull = Modifier.edgePullRefresh(
        atTop = { topRefreshes && (band == null || band.whole) && if (grid) !gridState.canScrollBackward else !listState.canScrollBackward },
        atBottom = { if (grid) !gridState.canScrollForward else !listState.canScrollForward },
        onRefresh = { vm.refreshPane(pane) },
    )

    // Room kept clear for the things drawn over this list. A list that fills its box and a
    // bar drawn on top of it are each correct alone and together they hide the last row -
    // scrolling does not help, because at maximum scroll the last row's bottom edge IS the
    // viewport's bottom edge, which is where the floating thing is.
    // The dock is always there on a folder pane, and it grows a paste pill above itself
    // once something is on the clipboard - so the room to keep clear has two sizes, not two
    // states of one thing. See PaneInsets.
    val dock = s.kind == PaneKind.FOLDER && s.cwd != null && !s.selecting
    val padBottom = PaneInsets.bottom(dock, loaded = app.clips.totalItems > 0).dp
    // Zero: the band overlays rather than reserving. See PaneInsets.end for why both of the
    // alternatives were worse.
    val padEnd = PaneInsets.end(app.split != SplitMode.OFF).dp
    // The tree's sideways slide, one per pane like the list's own scroll. Its limit comes from
    // the deepest row ON SCREEN, so a branch opened far down the list does not leave the rows
    // here slid off to the left; scrolling back up from a deep branch brings them home.
    val slide = remember(pane.id) { TreeSlide() }
    val slideEnd = treeTrailingDp(display, metrics)
    val depthOf = remember(treeRows, listKeys, tree) {
        if (!tree) emptyMap() else HashMap<Any, Int>(treeRows.size).also { m ->
            treeRows.forEachIndexed { i, r -> listKeys.getOrNull(i)?.let { m[it] = r.depth } }
        }
    }
    val deepest by remember(listState, depthOf) {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.maxOfOrNull { depthOf[it.key] ?: 0 } ?: 0 }
    }
    val slideScope = rememberCoroutineScope()
    val slideMax = if (!tree) 0f else with(androidx.compose.ui.platform.LocalDensity.current) {
        TreeScale.maxSlideDp(deepest, steps, metrics.icon, metrics.widthDp - padEnd.value - slideEnd).dp.toPx()
    }
    LaunchedEffect(slide, slideMax) { slide.limit(slideMax, slideScope) }
    LaunchedEffect(slide, s.cwd) { slide.reset() }

    // Reach mode's empty top. See `ThumbReach` for why this is a gap and not a reversed list.
    //
    // LATCHED, per folder and per width: it is computed once from the viewport the folder was
    // first drawn in and then held. The viewport changes height under a reader all the time - a
    // selection bar, the now-playing strip, the keyboard - and a gap recomputed from the live
    // height would move every row on each of those. Width is in the key so a rotation, which
    // genuinely changes how much room there is, does get a new one.
    //
    // It is content padding, so it scrolls away with the rows and returns only when the reader
    // scrolls back to the top, or when a new folder starts at the top. Nothing re-applies it.
    //
    // Decision: the gap moved out of this list into the band over the pane (ReachBand), which
    // every kind shares and which holds the page's header. The rows start as low as they did.
    val gap = 0.dp
    val measure = Modifier
    // Top in every mode: in one-handed mode the band above the list is what starts it low, and a
    // short listing sits right under the band's header rather than apart from it on the bottom edge.
    val anchor = Arrangement.Top

    // The folder's scroll bar (pipe scroll-bar) and the light rows it brings: while the bar is
    // held or the list is flung fast, rows coming into view are drawn light (ScrubRow) - the same
    // size, nothing loaded, nothing to press - and turn full a few a frame once it slows.
    // Bug identified here: a long folder flung by hand brought in two or three full rows a frame,
    // each starting its picture, its folder count and total, its taps and its fades, which is more
    // than a frame holds on a phone, and read as lag. All Music and the gallery had the same fault
    // and the same cure (D-112).
    val scrub = rememberScrollBarHold()
    // The heights the full rows measured, so their painted forms take them exactly (LightFileRow),
    // and the place's looks, which decide whether a row can be painted at all (LightRows.paints).
    val rowHeights = remember(metrics, display) { RowHeights() }
    val placeLook = dev.niccc2007.filet.icons.LocalPlaceLook.current
    val gridPlace = dev.niccc2007.filet.icons.LocalIconStyles.current.grid
    // What the bubble says for a row: its place in the folder's own order (FolderScrollLabel).
    val labelOf: (VNode) -> String = { n ->
        FolderScrollLabel.of(sortSpec, n.name, n.isDir, n.extension, settledSizes?.sizeOf(n) ?: n.size, n.mtime)
    }

    if (metrics.step.isGrid) {
        // A tile asks for a picture several times the area of a row's and a grid shows three
        // times as many at once, so the pre-render matters more here than in the list.
        val warmCtx = LocalContext.current
        // The tile's own slot, which grows with the cell - see TileGrid.picture.
        val warmPx = thumbPx(TileGrid.picture(metrics.widthDp - 12f, metrics.step).slot)
        WarmAhead(state = gridState, count = rows.size, offset = lead) { i ->
            val node = rows.getOrNull(i)
            if (node != null && !node.isDir && Thumbnails.canPreview(node)) {
                runCatching {
                    Thumbnails.load(
                        warmCtx, vm.vfs, node.path, node.size, node.mtime, warmPx, ahead = true,
                    )
                }
            }
        }
        FollowBackToTop(gridState)
        Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = TileGrid.cells(metrics.step.tile!!.dp),
            modifier = Modifier
                .upOnEmptyDoubleTap(!s.search.active, {
                    val info = gridState.layoutInfo
                    info.visibleItemsInfo.map { EmptyTap.span(it.offset.y, it.size.height, info.viewportStartOffset) }
                }) { pane.goUp() }
                .fillMaxSize().then(measure).then(pull)
                .downCue(gridState, fileList = s.cwd ?: Unit, bottomInset = LocalCoverInset.current)
                .drawWithContent {
                    drawContent()
                    val info = gridState.layoutInfo
                    val item = info.visibleItemsInfo.firstOrNull { it.index == flashIndex }
                    if (item != null) drawNewRowLight(flashLight.value, flashColour, item.offset.x.toFloat(), (item.offset.y - info.viewportStartOffset).toFloat(), item.size.width.toFloat(), item.size.height.toFloat())
                },
            state = gridState,
            verticalArrangement = anchor,
            contentPadding = PaddingValues(
                start = 6.dp,
                top = 6.dp + gap,
                end = 6.dp + padEnd,
                bottom = 6.dp + padBottom + LocalPickInset.current,
            ),
        ) {
            if (top != null) {
                item(key = TOP_KEY, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    // Out through the grid's 6dp sides, so it lines up with the list's top.
                    Box(Modifier.bleed(6.dp)) { top() }
                }
            }
            // The up row as the first tile, the size of the others. It was a row laid across the
            // grid's whole width, wider than every tile under it.
            if (up != null) item(key = UP_KEY) { UpTile(metrics, up, pane::holdUp, upLit(app, upInto), upDropZone(registry, upKey, upInto)) }
            itemsIndexed(rows, key = { _, it -> it.path.toString() }) { i, node ->
                val tileKey = node.path.toString()
                val isSelected = rowSelected(node.path, selection)
                val isDrop = (app.drag?.over as? DropTarget.Folder)?.path == node.path
                val tile: @Composable (Boolean) -> Unit = { light ->
                FileTile(
                    node = node,
                    metrics = metrics,
                    selected = isSelected,
                    dropTarget = isDrop,
                    // A light tile takes no presses: no drag, no hold. A full tile tells the grid
                    // its height, which its painted form then takes (RowHeights).
                    modifier = if (light) pickDim(vm, node) else dragModifier(node, pane, vm, side, registry, onGhost, onHeldStill, peekTile, unpeekTile, hold = holdDoes)
                        .then(pickDim(vm, node))
                        .onSizeChanged { rowHeights.keep(tileKey, it.width, it.height) },
                    thumbnails = metrics.icon >= 20,
                    selecting = s.selecting,
                    onIconClick = { onIconTap(node) },
                    onClick = { rowClick(pane, node) },
                    // No long-click here on purpose: the drag detector in `dragModifier` owns
                    // the long press - a peek here with nothing selected, otherwise it selects -
                    // and two long-press detectors on one tile means the loser never runs.
                    onLongClick = {},
                    onDoubleClick = { at -> onDoubleTapRow(node, at) },
                    onTaps = { n, at -> tapRow(node, n, at) },
                    listensFor = tapSet.listensFor(node.isDir),
                    // A folder tile's count, for the line under its name (RowDetails.tileParts).
                    count = rememberFolderCount(
                        vfs = vm.vfs,
                        path = node.path,
                        mtime = node.mtime,
                        enabled = !light && node.isDir && metrics.showSize,
                    ),
                    light = light,
                )
                }
                // The common tile's light form is painted (LightFileTile), as the list's rows are.
                val painted = !s.selecting && LocalSampleInside.current == null &&
                    LightRows.paints(node, tree = false, diskMap = diskLook != null, selected = isSelected, included = false, place = gridPlace)
                ScrubRow(
                    scrub, i,
                    pace = FOLDER_UPGRADE_FRAMES,
                    light = {
                        if (painted && !isChosenForPick(node.path)) {
                            LightFileTile(node, metrics, isDrop, thumbnails = metrics.icon >= 20, heights = rowHeights, key = tileKey, modifier = pickDim(vm, node))
                        } else {
                            tile(true)
                        }
                    },
                    full = { tile(false) },
                )
            }
        }
        FastScroller(
            state = gridState,
            itemCount = rows.size,
            labelAt = { i -> if (s.search.active) null else rows.getOrNull(i)?.let(labelOf) },
            indexOffset = lead,
            modifier = Modifier.padding(top = 6.dp + gap, end = padEnd, bottom = 6.dp + padBottom + LocalPickInset.current),
            scrub = scrub,
        )
        }
    } else {
        // Anything that takes layout space under the pane shrinks it - the player strip coming
        // up, say - and a list anchors its FIRST visible item, so everything below slides out
        // of view, the last row first. The selection bar used to be the main case; it floats
        // as a pill now and leaves the pane's size alone.
        //
        // Give the scroll position back the height the viewport lost. Measured rather than
        // assumed from what took it, which varies.
        var lastViewport by remember { mutableStateOf(0) }
        LaunchedEffect(listState) {
            snapshotFlow { listState.layoutInfo.viewportSize.height }
                .collect { height ->
                    if (height == 0) return@collect
                    val previous = lastViewport
                    lastViewport = height
                    val lost = previous - height
                    // Only a shrink, only a real one, and only when there is somewhere to go -
                    // at the top of a short list there is nothing to compensate with and
                    // scrolling would move content that was not going anywhere.
                    if (previous > 0 && lost > 0 && listState.canScrollForward) {
                        listState.scrollBy(lost.toFloat())
                    }
                }
        }

        // ── what the fling costs, precomputed ──────────────────────────────────────────────
        //
        // Reported as the list being choppy when scrolled fast, and these are the two things
        // that were being done per row per frame rather than once per listing.
        //
        // The KEYS. `VPath.toString()` concatenates a scheme and a path into a new String, and
        // the key lambda is called for every item that enters or leaves the viewport - which
        // during a hard fling is most of the list, repeatedly. That is a few thousand
        // short-lived strings a second handed to the collector, and a collection in the middle
        // of a fling is exactly the stutter being described. Built once per listing instead,
        // where it is one pass over a list that just changed anyway.
        val keys = listKeys
        // And the search hits. The row looked its own hit up with `firstOrNull` over every hit
        // in the result set, TWICE - once for the location and once for the state - so drawing
        // a screenful of a thousand-hit search was a million comparisons per frame.
        val hits = remember(s.search.hits) { s.search.hits.associateBy { it.node.path } }

        // One flat list unless a share is in reach, and then a header per drive. See
        // ResultGroups for why local drives are never split from each other.
        val reachNow = ReachLadder.resolve(s.search.reach, s.cwd, pane.reachDrives)
        // Remembered files of a drive that doesn't answer are left out; its header says so. One that was
        // read there a moment ago is real, whatever the drive has done since.
        val hidden by vm.filesHidden.collectAsState()
        val dimmed by vm.filesDimmed.collectAsState()
        val rows = remember(rows, hits, s.search.active, hidden) {
            if (!s.search.active || hidden.isEmpty()) rows
            else rows.filterNot { n -> hits[n.path]?.state == dev.niccc2007.filet.index.HitState.CONFIRMING && DriveStanding.isOn(n.path, hidden) }
        }
        val groups = if (s.search.active && !tree) {
            remember(rows, pane.reachDrives, reachNow, s.search.running, s.search.unreachable, s.search.walked) {
                ResultGroups.of(
                    rows, pane.reachDrives, reachNow, s.search.running, s.search.unreachable,
                    walked = s.search.walked.mapKeys { (root, _) -> dev.niccc2007.filet.index.VolumeKey(root) },
                )
            }
        } else {
            null
        }

        // One description of a result row, used by the flat list and the grouped one alike,
        // so the two cannot drift into rows that behave differently depending on whether a
        // share happened to be in reach.
        val hitRow: @Composable (VNode) -> Unit = { node ->
            val hit = hits[node.path]
            SearchResultRow(
                node = node,
                where = hit?.where ?: "",
                state = hit?.state ?: dev.niccc2007.filet.index.HitState.AVAILABLE,
                spans = hit?.spans.orEmpty(),
                metrics = metrics,
                selected = rowSelected(node.path, selection),
                dim = DriveStanding.isOn(node.path, dimmed),
                onClick = { rowClick(pane, node) },
                // Bug identified: a long press here only selected the row, so the one
                // action a search result needs more than any other - go to where this
                // actually is - was reachable from every list in the app except the
                // one whose whole point is that the file is somewhere else.
                onLongClick = { searchMenuFor = node },
            )
        }

        // What a pick (or an extraction) is about to put HERE, drawn at the top of this folder's
        // own listing: in the pane in front, which is where the pick's card is and the folder it
        // is choosing (PickCard.shownIn), and the pane an extraction is about to fill.
        val preview = vm.pickPreview.collectAsState().value
            .takeIf { pane === vm.paneFor(app.focused) }
        // Scrolled to, the moment they appear. They are inserted at the TOP of the listing, and
        // a listing somebody has scrolled down is a listing where the whole preview lands off
        // screen - so the one thing the preview exists to show would need hunting for.
        LaunchedEffect(preview != null) {
            if (preview != null) runCatching { listState.animateScrollToItem(0) }
        }

        // The rows just outside the screen, warmed once the list stops moving. This is the LOW
        // tier of the same queue the visible rows use, so a pre-render can never delay a row
        // somebody is looking at - see LoadQueue. Skipped at the two compact steps, where the
        // glyph is a few pixels wide and a decoded picture would not be visible in it.
        // The ghost rows of a live pick: list items between the lead and the folder's rows.
        val ghosts = if (preview == null) 0 else {
            preview.entries.size + if (preview.extra > 0) 1 else 0
        }
        if (metrics.icon >= 20) {
            val warmCtx = LocalContext.current
            val warmPx = thumbPx(metrics.icon.toFloat())
            WarmAhead(
                state = listState,
                count = if (tree) treeRows.size else rows.size,
                // Bug identified here: the offset left out the up row and the folder's head, so
                // the rows warmed were `lead` rows short of the ones about to scroll in.
                offset = lead + ghosts,
            ) { i ->
                val node = if (tree) treeRows.getOrNull(i)?.node else rows.getOrNull(i)
                if (node != null && !node.isDir && Thumbnails.canPreview(node)) {
                    runCatching {
                        Thumbnails.load(
                            warmCtx, vm.vfs, node.path, node.size, node.mtime, warmPx,
                            ahead = true,
                        )
                    }
                }
            }
        }

        FollowBackToTop(listState)
        Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier
                .upOnEmptyDoubleTap(!s.search.active, {
                    val info = listState.layoutInfo
                    info.visibleItemsInfo.map { EmptyTap.span(it.offset, it.size, info.viewportStartOffset) }
                }) { pane.goUp() }
                .fillMaxSize().then(measure).then(pull).then(if (tree) Modifier.treeDrag(slide) else Modifier)
                // The line between the names and the column beside them, while the tree slides;
                // none when nothing is beside the name. See treeDivider.
                .then(if (tree && slideEnd > 10f) Modifier.treeDivider(slide, listState, Filet.colors.seam, padEnd.value + slideEnd) else Modifier)
                // Last, so only the rows fade; keyed by the folder for "Until a scroll", and lifted
                // over whatever floats on the list's foot.
                .downCue(listState, fileList = s.cwd ?: Unit, bottomInset = LocalCoverInset.current)
                .drawWithContent {
                    drawContent()
                    val info = listState.layoutInfo
                    val item = info.visibleItemsInfo.firstOrNull { it.index == flashIndex }
                    if (item != null) drawNewRowLight(flashLight.value, flashColour, 0f, (item.offset - info.viewportStartOffset).toFloat(), size.width, item.size.toFloat())
                },
            state = listState,
            verticalArrangement = anchor,
            // The pick card's height is added to the bottom inset rather than drawn over the
            // list. Bug identified here: the last row was barely tappable while choosing a
            // destination - the card floats above the listing, so without this the rows it
            // covers simply cannot be reached.
            //
            // Padding rather than a draggable card. A panel somebody has to move is a control
            // to discover, a place to park it uselessly, and a gesture arbitrating against
            // every tap in the list beneath it; the actual problem is only that the list did
            // not know something was sitting on it.
            contentPadding = PaddingValues(
                top = gap, end = padEnd, bottom = padBottom + LocalPickInset.current,
            ),
        ) {
            if (top != null || up != null) {
                item(key = TOP_KEY) {
                    Column {
                        // The head first, then the up row: the head is the folder's own, and Up
                        // is the first of its rows (as the grid's first tile is).
                        top?.invoke()
                        if (up != null) UpRowView(metrics, up, pane::holdUp, upLit(app, upInto), upDropZone(registry, upKey, upInto))
                    }
                }
            }
            if (preview != null) {
                items(preview.entries.size, key = { "ghost:" + preview.entries[it].name }) { g ->
                    GhostRow(preview.entries[g])
                }
                if (preview.extra > 0) {
                    item(key = "ghost:more") {
                        Text(
                            "and ${preview.extra} more",
                            fontSize = 10.5.sp,
                            color = Filet.colors.accent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 56.dp, top = 2.dp, bottom = 8.dp),
                        )
                    }
                }
            }
            if (groups != null) {
                for (g in groups) {
                    // Sticky, so which drive a result belongs to is answerable at every scroll
                    // position without going back up for it.
                    stickyHeader(key = "drive:" + g.key) { DriveHeader(g) }
                    items(
                        count = g.nodes.size,
                        key = { j -> "hit:" + g.key + ":" + g.nodes[j].path },
                    ) { j -> hitRow(g.nodes[j]) }
                }
            }
            items(
                // Empty while grouped: the groups above have drawn every row already.
                count = if (groups != null) 0 else if (tree) treeRows.size else rows.size,
                // A tree repeats a path only as a "still reading" placeholder under the
                // folder it belongs to, so the depth goes in the key as well.
                key = { i -> keys.getOrElse(i) { i } },
            ) { i ->
                val row = if (tree) treeRows[i] else null
                val node = row?.node ?: rows[i]
                // A tree row's way in, out and along. The specs are null - no animation - except
                // around a fold, so nothing else the list does moves. See TreeMotion.
                val armed = tree && treeMotion.armed
                val moves = if (tree) {
                    Modifier.animateItem(
                        fadeInSpec = TreeMotion.fadeIn.takeIf { armed },
                        placementSpec = TreeMotion.move.takeIf { armed },
                        fadeOutSpec = TreeMotion.fadeOut.takeIf { armed },
                    )
                } else {
                    Modifier
                }
                // Only asked in a tree, and only of folders: everywhere else the answer is
                // not used and the read would be waste.
                val emptyFolder = tree && node.isDir &&
                    rememberFolderPeek(vm.folderPeek, node.path, node.mtime, true).value.empty
                // What this row opens into in a tree: a folder, or an archive's mount.
                val branch = if (tree) TreeBranch.keyOf(node) else null
                if (row?.loading == true) {
                    BranchLoading(row.depth, steps, slide, moves.then(dropZone(registry, "branch-${row.node.path}", branch ?: row.node.path)))
                } else if (row?.empty == true) {
                    BranchEmpty(row.depth, steps, slide, moves.then(dropZone(registry, "branch-${row.node.path}", branch ?: row.node.path)))
                } else if (s.search.active) {
                    hitRow(node)
                } else {
                    val rowKey = keys.getOrElse(i) { i }
                    val isSelected = rowSelected(node.path, selection)
                    val isIncluded = rowIncluded(node.path, selection)
                    val isDrop = (app.drag?.over as? DropTarget.Folder)?.path == (branch ?: node.path)
                    val fileRow: @Composable (Boolean) -> Unit = { light ->
                    FileRow(
                        node = node,
                        metrics = metrics,
                        selected = isSelected,
                        included = isIncluded,
                        dropTarget = isDrop,
                        // A light row takes no presses: no drag, no hold. A flat full row tells
                        // the list its height, which its painted form then takes (RowHeights).
                        modifier = if (light) moves.then(pickDim(vm, node)) else moves.then(
                            dragModifier(
                                node, pane, vm, side, registry, onGhost, onHeldStill, peekTile, unpeekTile,
                                into = if (row != null) treeHomes.getOrNull(i) else node.path.takeIf { node.isDir },
                                hold = holdDoes,
                            ),
                        ).then(pickDim(vm, node)).then(
                            if (tree) Modifier else Modifier.onSizeChanged { rowHeights.keep(rowKey, it.width, it.height) },
                        ),
                        // Below ~20 dp the glyph is a few pixels across and a photo in it is
                        // an unreadable smear; the icon says more at that size.
                        thumbnails = metrics.icon >= 20,
                        display = display,
                        // Only folders, and only when something on the row asks for the figure.
                        // Asking for a file's child count would be a directory read per file in
                        // the list.
                        //
                        // Bug identified here: the gate was `display.measure`, the old right-hand
                        // column's own switch. So "Item count" on the line under the name was
                        // fetched only while that column happened to be on - a part somebody had
                        // deliberately added rendered empty for a reason with no visible
                        // connection to it, and nothing failed. `RowDetails.needsCount` asks the
                        // whole configuration instead, which is the only thing that can answer.
                        count = rememberFolderCount(
                            vfs = vm.vfs,
                            path = node.path,
                            mtime = node.mtime,
                            enabled = !light && node.isDir && RowDetails.needsCount(display),
                        ),
                        treeRow = tree,
                        gutter = tree && topGutter,
                        steps = steps,
                        slide = if (tree) slide else null,
                        edge = frame?.let {
                            when {
                                i !in it -> null
                                it.first == it.last -> ActiveEdge.ONLY
                                i == it.first -> ActiveEdge.TOP
                                i == it.last -> ActiveEdge.BOTTOM
                                else -> ActiveEdge.MIDDLE
                            }
                        },
                        depth = row?.depth ?: 0,
                        spines = row?.spines.orEmpty(),
                        lastOfSiblings = row?.last == true,
                        // No arrow on a folder with nothing in it.
                        //
                        // The listing has already been read for the icon's own preview, so
                        // this costs nothing extra - and an arrow that cannot do anything is
                        // worse here than usual: you tap it, nothing moves, and you cannot
                        // tell whether the folder is empty or the app is broken.
                        openInPlace = if (branch != null && !emptyFolder) {
                            branch in s.open
                        } else {
                            null
                        },
                        onOpenInPlace = if (branch != null && !emptyFolder) {
                            // Decided by the pane when tapped, not here: a lambda that read
                            // `s.open` was a new lambda every time the state moved, and a new
                            // lambda is a row that cannot skip - see `flipBranch`.
                            ({ pane.flipBranch(branch) })
                        } else {
                            null
                        },
                        // In a tree, a tap on a row FOCUSES its branch - see `treeRowClick`.
                        onClick = if (tree) {
                            ({ treeRowClick(pane, node) })
                        } else {
                            ({ rowClick(pane, node) })
                        },
                        // See the tile above: the drag detector owns the long press.
                        onLongClick = {},
                        selecting = s.selecting,
                        onIconClick = { onIconTap(node) },
                        onDoubleClick = { at -> onDoubleTapRow(node, at) },
                        onTaps = { n, at -> tapRow(node, n, at) },
                        listensFor = tapSet.listensFor(node.isDir),
                        light = light,
                    )
                    }
                    // The common row's light form is painted (LightFileRow); what painting does not
                    // draw keeps the light switch on the full row (LightRows.paints).
                    val painted = LocalSampleInside.current == null &&
                        LightRows.paints(node, tree, diskLook != null, isSelected, isIncluded, placeLook)
                    ScrubRow(
                        scrub, i,
                        pace = FOLDER_UPGRADE_FRAMES,
                        light = {
                            if (painted && !isChosenForPick(node.path)) {
                                LightFileRow(
                                    node, metrics, display, startDp = steps.at(0), dropTarget = isDrop,
                                    thumbnails = metrics.icon >= 20, heights = rowHeights, key = rowKey,
                                    modifier = pickDim(vm, node),
                                )
                            } else {
                                fileRow(true)
                            }
                        },
                        full = { fileRow(false) },
                    )
                }
            }
        }
        // None over search results grouped by drive: their sticky headers are list items the
        // bar's row count does not hold. A tree row's bubble is its top-level folder's, the order
        // the tree's first level keeps; search results are in no order a bubble can name.
        if (groups == null) {
            FastScroller(
                state = listState,
                itemCount = if (tree) treeRows.size else rows.size,
                labelAt = { i ->
                    when {
                        s.search.active -> null
                        tree -> treeRows.getOrNull(i)?.let {
                            var j = i
                            while (j > 0 && treeRows[j].depth > 0) j--
                            labelOf(treeRows[j].node)
                        }
                        else -> rows.getOrNull(i)?.let(labelOf)
                    }
                },
                indexOffset = lead + ghosts,
                modifier = Modifier.padding(top = gap, end = padEnd, bottom = padBottom + LocalPickInset.current),
                scrub = scrub,
            )
        }
        // The list is inset at its end (padEnd), and the rows' pinned column sits inside that.
        if (tree) TreeSlideCues(slide, endDp = slideEnd + padEnd.value)
        }
    }

    if (gap > 0.dp) {
        ReachTitle(
            title = s.title,
            sub = countLabel(s),
            height = gap,
            scrolled = {
                if (grid) {
                    if (gridState.firstVisibleItemIndex > 0) null else gridState.firstVisibleItemScrollOffset
                } else {
                    if (listState.firstVisibleItemIndex > 0) null else listState.firstVisibleItemScrollOffset
                }
            },
        )
    }

    searchMenuFor?.let { node ->
        val private = dev.niccc2007.filet.locker.LockerPaths.isPrivate(node.path)
        dev.niccc2007.filet.home.HomeRowSheet(
            node = node,
            onDismiss = { searchMenuFor = null },
            // The reason this menu exists. A result is by definition somewhere other than
            // where you are standing.
            onReveal = { searchMenuFor = null; vm.revealInFolder(node) },
            onOpen = { searchMenuFor = null; rowClick(pane, node) },
            // A match found inside the Locker is not bookmarked or pinned, which would keep its
            // name in plain settings. Share stays: every way under it asks first.
            onShare = { searchMenuFor = null; vm.share(node) },
            onBookmark = if (private) null else ({ searchMenuFor = null; vm.bookmarkOne(node) }),
            onShortcut = if (private) null else ({ searchMenuFor = null; vm.shortcutOne(node) }),
            // No list to be removed from: this is a match, not a kept entry.
            onForget = null,
        )
    }
}

/**
 * Everything a pane can show that is not a folder listing.
 *
 * It takes the pane's own width and publishes it, because these pages were all written as
 * full-screen screens and in a split they are not: see `LocalPaneWidth` for what that was
 * doing to Settings and Home. The folder listing does not need it - `PaneMetrics` has
 * measured against the pane's width since the beginning - which is exactly why this was the
 * half of the app that stayed broken.
 */
@Composable
private fun SpecialBody(pane: PaneController, vm: BrowserViewModel, s: PaneState, widthDp: Int) {
    // The same pull, and the same indicator, the folder list has - once, here, for every tab,
    // rather than inside each screen. Whatever list a screen draws dispatches its leftover
    // scroll up through this box, and only a delta the list could NOT consume reaches it, so
    // "at the end" is already decided by the list itself: both edge questions are answered by
    // the delta's direction. A screen that does not scroll never sends any, and never pulls.
    val band = LocalBand.current
    val topRefreshes = LocalHand.current.topPullRefreshes
    val pull = if (pullsToRefresh(s.kind)) {
        Modifier.edgePullRefresh(
            // See FolderBody: the band opens before a top pull refreshes.
            atTop = { topRefreshes && (band == null || band.whole) },
            atBottom = { true },
            onRefresh = { vm.refreshPane(pane) },
        )
    } else {
        Modifier
    }
    CompositionLocalProvider(
        dev.niccc2007.filet.ui.LocalPaneWidth provides widthDp,
        // What this pane's search box holds, for the screens that narrow their own rows.
        dev.niccc2007.filet.ui.LocalPaneQuery provides if (s.search.open) s.search.query.trim() else "",
        // Where every screen in this tab keeps its scroll and its own view. See PaneMemory.
        LocalPaneMemory provides pane,
    ) {
        Box(Modifier.fillMaxSize().then(pull)) { SpecialBodyContent(pane, vm, s) }
    }
}

@Composable
private fun SpecialBodyContent(pane: PaneController, vm: BrowserViewModel, s: PaneState) {
    when (s.kind) {
        // Home is the overview unless a folder was set as Home and still exists. Resolved on
        // every composition rather than once at launch, because the card can be removed or the
        // folder deleted while the app is open.
        PaneKind.HOME -> when (val target = vm.homeResolution()) {
            is HomeTarget.Resolution.Overview -> HomeOverview(vm, pane)
            is HomeTarget.Resolution.Folder -> {
                // Arriving, not walking: a folder set as Home is reached from outside the pane, so
                // with the tree on it opens the volume's trunk down to it rather than becoming
                // the tree's root. push = false as before - pushing would put the Home kind
                // behind it, and Back would land on Home and be redirected straight here again.
                LaunchedEffect(target.path) { pane.jumpTo(target.path, push = false) }
                HomeOverview(vm, pane)
            }
        }
        PaneKind.ABOUT -> AboutPage(vm)
        PaneKind.SETTINGS -> SettingsPage(vm)
        PaneKind.BOOKMARKS -> BookmarksBody(vm, pane)
        PaneKind.MUSIC -> dev.niccc2007.filet.playback.MusicScreen(vm, pane)
        PaneKind.STAGES -> dev.niccc2007.filet.stage.StagesScreen(vm, pane)
        PaneKind.RESUME -> dev.niccc2007.filet.playback.ResumeScreen(vm)
        PaneKind.BIN -> {
            // A Locker's own Bin (its top as the page's folder) sits behind that Locker's lock, as
            // its folders do: locked, the gate is drawn and nothing of the bin.
            val lockerBin = s.cwd?.takeIf(dev.niccc2007.filet.locker.LockerPaths::isPrivate)?.let { vm.lockers.of(it) }
            if (lockerBin == null) {
                dev.niccc2007.filet.bin.BinScreen(vm, pane)
            } else {
                val open by lockerBin.open.collectAsState()
                dev.niccc2007.filet.locker.ProvideLocker(lockerBin) {
                    if (open) dev.niccc2007.filet.bin.BinScreen(vm, pane, locker = lockerBin) else dev.niccc2007.filet.locker.LockerGate(vm)
                }
            }
        }
        PaneKind.CATEGORY -> {
            val category = s.category
            if (category == null) {
                // Cannot happen through `openCategory`, which always sets one - but a pane
                // restored from a stale tab record could arrive without it, and a null here
                // must not be a crash on a screen somebody is looking at.
                pane.openHome()
            } else {
                dev.niccc2007.filet.home.CategoryScreen(vm, pane, category)
            }
        }
        PaneKind.RECENT -> RecentBody(vm, pane)
        PaneKind.HISTORY -> dev.niccc2007.filet.home.FileHistoryScreen(vm, pane)
        PaneKind.SCRIPTS -> dev.niccc2007.filet.script.ScriptsScreen(vm)
        PaneKind.APPS -> dev.niccc2007.filet.apk.AppsScreen(vm, pane)
        PaneKind.NEARBY -> dev.niccc2007.filet.nearby.NearbyScreen(vm)
        PaneKind.PORTAL -> dev.niccc2007.filet.portal.PortalScreen(vm)
        PaneKind.REMOTES -> dev.niccc2007.filet.remotes.RemotesScreen(vm)
        PaneKind.SHORTCUTS -> dev.niccc2007.filet.shortcuts.ShortcutsScreen(vm)
        PaneKind.SCAN -> dev.niccc2007.filet.qr.ScanScreen(vm, pane)
        PaneKind.QR_MAKER -> dev.niccc2007.filet.qr.QrMakerScreen(vm, pane)
        PaneKind.NETCHECK -> dev.niccc2007.filet.netcheck.NetCheckScreen(vm)
        PaneKind.TOOLS -> dev.niccc2007.filet.tools.ToolsScreen(vm)
        // Tapping a finished job goes where its work landed - the folder an archive was
        // extracted into, the archive that was written. See `JobLedger.Job.opened`.
        PaneKind.ACTIVITY -> {
            val extracts by vm.appExtracts.steps.collectAsState()
            val works by vm.apkWorks.works.collectAsState()
            dev.niccc2007.filet.jobs.ActivityBody(
            vm.ledger,
            remember(vm) {
                dev.niccc2007.filet.jobs.ActivityActions(
                    go = vm::openJobDestination,
                    open = vm::openJobResult,
                    showInFolder = vm::showJobInFolder,
                    copy = { vm.copyText(it, "Details copied") },
                    showAll = vm::showJobItems,
                    report = vm::showCheckReport,
                    show = vm::showJob,
                    openApp = vm.appJobs::open,
                    openPage = { vm.openJobPage(it, pane) },
                )
            },
            focus = vm.activityFocus.collectAsState().value,
            onFocused = vm::activityFocused,
            stepsOf = { vm.jobSteps(it, extracts, works) },
        )
        }
        else -> EmptyNote("Nothing here yet", Modifier.fillMaxSize())
    }
}

/**
 * What an empty result list should actually say.
 *
 * The old text was one sentence for every case, and in the case that matters it was wrong: at
 * the widest reach with a half-built index, it said "Try Subfolders or Whole device" - advice
 * to do the thing you are already doing, on a search that returned nothing for a reason the app
 * knew and did not mention.
 *
 * `lastRunAt` is only stamped after a crawl that RAN TO COMPLETION, so it is exactly the
 * "has the index ever seen the whole device" flag this needs.
 *
 * @param wider the label of the next rung up, or null at the top of the ladder. Named rather
 *   than hardcoded, because the rung above "this folder" is a different drive on every device
 *   and advice that names the wrong one is worse than no advice.
 */
/** What the drives chip says when it is the reach in force. */
private fun driveCount(reach: Reach): String {
    val n = reach.volumes()?.size ?: return "Drives…"
    return if (n == 1) "1 drive" else "$n drives"
}

private fun emptySearchNote(reach: Reach, wider: String?, index: IndexStatus): String = when {
    // Every drive this reach named has gone - a card pulled, a share deleted. Saying "no match"
    // would blame the query for it, which is the §13.3 requirement that a narrowed reach is
    // visible rather than silent.
    reach.isEmpty -> "That drive is not here any more.\nPick a wider reach above."
    reach == Reach.Folder && wider != null -> "No match here.\nTry $wider."
    !index.enabled ->
        "No match.\nSearch is walking the filesystem — the index is off in Settings."
    index.running ->
        "No match yet.\nThe index is still building; results appear as it goes."
    index.lastRunAt == 0L ->
        "No match.\nThe index hasn't finished a full pass yet.\nSettings ▸ Browsing ▸ Build index."
    wider != null -> "No match.\nTry $wider."
    else -> "No match."
}

/** Disk map's basket docked under full view: the room full view stops short of, in dp. */
private const val DOCKED_BASKET_DP = 38f

/**
 * What taps do in this pane (#34): the tree's set in a tree, the lists' set otherwise - one table,
 * `TapPlan`, read live so a change in Settings reaches every row and every Disk map box. The second
 * value is whether the tree's set is the one in force.
 */
@Composable
internal fun rememberTaps(vm: BrowserViewModel, s: PaneState): Pair<TapSet, Boolean> {
    val folderView = rememberView(vm, s.cwd)
    val listsStored by vm.prefs.tapStored(TapView.LISTS).collectAsState()
    val treeStored by vm.prefs.tapStored(TapView.TREE).collectAsState()
    val inTree = folderView.tree && !s.search.active
    val set = remember(inTree, listsStored, treeStored) {
        if (inTree) TapPlan.decode(TapView.TREE, treeStored) else TapPlan.decode(TapView.LISTS, listsStored)
    }
    return set to inTree
}

/**
 * One item's action from the tap table, for a row, a tile or a Disk map box: one dispatcher, so a
 * box does what a row does (D-193). Each is something a row already offered somewhere - the menu,
 * the peek, Details - so a tap set moves an action, never invents one. [onMenu] opens the caller's
 * menu on the item (selecting it first, as a double tap does); [onPeek] its peek of a file.
 */
internal fun runRowTap(
    pane: PaneController,
    vm: BrowserViewModel,
    node: VNode,
    act: TapDo,
    at: Offset,
    inTree: Boolean,
    onMenu: (VNode, Offset) -> Unit,
    onPeek: (VNode) -> Unit,
) {
    when (act) {
        TapDo.OPEN -> if (inTree) pane.treeOpen(node) else pane.open(node)
        TapDo.FOCUS -> treeRowClick(pane, node)
        TapDo.SELECT -> pane.toggleSelect(node)
        TapDo.EXPAND -> TreeBranch.keyOf(node)?.let { pane.flipBranch(it) } ?: pane.open(node)
        TapDo.MENU -> onMenu(node, at)
        TapDo.PEEK -> if (node.isDir) pane.open(node) else onPeek(node)
        TapDo.OPEN_LOCATION -> vm.revealInFolder(node)
        TapDo.OPEN_NEW_TAB -> if (node.isDir) vm.addTab(at = node.path) else pane.open(node)
        TapDo.OPEN_WITH -> if (node.isDir) pane.open(node) else vm.openChooser(node)
        TapDo.DETAILS -> vm.showProperties(node)
        TapDo.NOTHING -> Unit
    }
}

internal fun rowClick(pane: PaneController, node: VNode) {
    if (pane.state.value.selecting) pane.toggleSelect(node) else pane.open(node)
}

/**
 * A tap on a tree row: stand in its branch. A folder row is focused and nothing else - it is
 * neither opened nor closed, which is the chevron's job alone. A file row focuses the folder it
 * is in and then opens as it always did.
 *
 * Bug identified here: the tap on a folder row opened or CLOSED it, and opening was the only
 * thing that moved the focus. So pointing New folder or Paste at a folder that was already open
 * meant tapping it shut and open again, and tapping a folder just to aim at it folded away
 * everything that was being looked at inside it.
 *
 * While something is selected, a tap is about the selection, here as everywhere: it toggles the
 * row and moves nothing.
 */
private fun treeRowClick(pane: PaneController, node: VNode) {
    if (pane.state.value.selecting) {
        rowClick(pane, node)
        return
    }
    // A tap on the folder already focused opens or closes it, and keeps it focused: closing a
    // branch otherwise hands the focus back to the root, and the next tap would only re-focus.
    // An archive is a folder here, so the same: a tap stands in it and the next one opens it.
    val branch = TreeBranch.keyOf(node)
    if (branch != null && pane.state.value.active == branch) {
        pane.flipBranch(branch)
        pane.focusPath(branch, record = false)
        return
    }
    pane.focusRow(node)
    if (branch == null) pane.open(node)
}

/**
 * Long-press to pick up, drag to a folder row or the other pane, release to move.
 *
 * Written by hand rather than with `dragAndDropSource`, which wants a `ClipData` transfer
 * and gives one coarse callback per target. A file list needs a cheap hit test over hundreds
 * of rows and a ghost that tracks the finger, which is what [DropRegistry] provides.
 *
 * A long press that never moves is an ordinary long press - it selects and the drag is
 * cancelled - so the two gestures share one detector without fighting over the timeout.
 */
@Composable
private fun dragModifier(
    node: VNode,
    pane: PaneController,
    vm: BrowserViewModel,
    side: Side,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
    onHeldStill: (VNode, Offset, LongPressAction) -> Unit,
    /**
     * A grid tile's peek: a hold with nothing selected lifts the tile (see `TilePeek`) instead of
     * selecting it. Null for list rows, whose hold still selects. The finger moving after the
     * peek has opened puts it away and becomes the drag it always was, so dragging out of a grid
     * still works; with a selection running, a hold does exactly what it did.
     */
    peek: ((VNode) -> Unit)? = null,
    unpeek: () -> Unit = {},
    /**
     * The folder a drop on this row goes into, or null for none. A folder row is its own; in a
     * tree a file row is its branch's, which is worked out by `TreeDrop`.
     */
    into: VPath? = node.path.takeIf { node.isDir },
    /** What a fresh hold on this row is set to do (#34). See `onHeldStill` for the rest of it. */
    hold: (VNode) -> TapDo = { TapDo.SELECT },
): Modifier {
    // Read live: see HoldDrag. The decisions live there, shared with Disk map's boxes.
    val liveGhost = rememberUpdatedState(onGhost)
    val liveHeldStill = rememberUpdatedState(onHeldStill)
    val livePeek = rememberUpdatedState(peek)
    val liveUnpeek = rememberUpdatedState(unpeek)
    val liveHold = rememberUpdatedState(hold)
    val press = remember(node.path, pane, registry) { HoldDrag(pane, vm, registry, liveGhost, liveHeldStill, livePeek, liveUnpeek, liveHold) }
    var origin by remember(node.path) { mutableStateOf(Offset.Zero) }
    val rowKey = "row-${node.path}"

    DisposableEffect(rowKey) { onDispose { registry.remove(rowKey) } }

    return Modifier
        .onGloballyPositioned { c ->
            origin = c.positionInRoot()
            if (into != null) {
                registry.put(
                    key = rowKey,
                    rect = Rect(origin, Size(c.size.width.toFloat(), c.size.height.toFloat())),
                    target = DropTarget.Folder(into),
                    depth = 1,
                )
            } else {
                // A recycled row whose node no longer takes drops must not keep the last one's.
                registry.remove(rowKey)
            }
        }
        .pointerInput(node.path) {
            detectDragGesturesAfterLongPress(
                onDragStart = { local -> press.start(node, origin + local) },
                onDrag = { change, delta ->
                    change.consume()
                    press.move(delta, viewConfiguration.touchSlop)
                },
                onDragEnd = { press.end(viewConfiguration.touchSlop) },
                onDragCancel = { press.cancel() },
            )
        }
}

internal fun countLabel(s: PaneState): String = when {
    s.search.active -> "${s.search.hits.size} hits"
    // A special pane has no count, and echoing its own title beside itself reads as a bug.
    s.kind != PaneKind.FOLDER -> ""
    s.total != s.entries.size -> "${s.entries.size} of ${s.total}"
    else -> "${s.entries.size} items"
}

/**
 * The context menu for whatever the press landed on.
 *
 * Built by [paneSelectionActions], the call the selection bar and its More use too, so an action
 * cannot be wired in one and missing from the other.
 */
@Composable
internal fun PaneContextMenu(
    pane: PaneController,
    vm: BrowserViewModel,
    node: VNode,
    at: Offset,
    onDismiss: () -> Unit,
) {
    val state = pane.state.value
    val count = state.selected.size.coerceAtLeast(1)
    val readOnly = vm.writeBlockReason(state.cwd)

    // The one list, built where the selection bar builds it too (paneSelectionActions). Every
    // action is here, the bar's included: with no bar between the finger and the rows, nothing
    // is shown elsewhere to leave out.
    val base = paneSelectionActions(vm, { pane }, pane.selectedNodes(), count, readOnly)

    // "Select" is gone, and it had to go for two reasons rather than one. It was asked to be
    // removed, and it was also a dead switch: `run` was an empty lambda, so the row closed the
    // menu and did nothing else. The comment that used to sit here claimed it "keeps the row
    // selected instead of clearing it on dismiss" - which the long press had already done, so
    // the row described a side effect of doing nothing (R1).
    // Copy path was an extra here, written out beside the list; it is in the list now, so the
    // selection bar has it too.
    val extras = emptyList<SelectionAction>()
    // The icon row follows the selection bar once that has been arranged - see
    // SelectionBarConfig.contextQuick for why one order, not two.
    val storedBar by vm.prefs.selectionBar.collectAsState()
    val (quick, rest) = splitForContextMenu(base, SelectionBarConfig.contextQuick(storedBar))

    ContextMenu(
        title = if (state.selected.size > 1) "${state.selected.size} items" else node.name,
        subtitle = if (state.selected.size > 1) "" else node.path.path.substringBeforeLast('/'),
        // The facts line: what this is and how big, which is what a person checks before
        // pressing Delete. On a selection it is the count, because that is the only number
        // that matters there.
        meta = if (state.selected.size > 1) {
            "${state.selected.size} selected"
        } else if (node.isDir) {
            "Folder"
        } else {
            humanSize(node.size)
        },
        thumb = if (state.selected.size > 1) null else node,
        quick = quick,
        rest = extras + rest,
        onDismiss = onDismiss,
        onBlocked = vm::toast,
        offsetX = at.x.toInt(),
        offsetY = at.y.toInt(),
    )
}

/**
 * A row that takes a drop without being a file: the notes under an opened branch, which drop
 * into that branch. See `TreeDrop`.
 */
@Composable
private fun dropZone(registry: DropRegistry, key: String, into: VPath): Modifier {
    DisposableEffect(key) { onDispose { registry.remove(key) } }
    return Modifier.onGloballyPositioned { c ->
        registry.put(
            key = key,
            rect = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat())),
            target = DropTarget.Folder(into),
            depth = 1,
        )
    }
}

/**
 * The up row as a drop target: files dropped on it go to [into], where Up goes.
 *
 * Bug identified here: the up row took no drop, so files let go over it fell through to nothing.
 * Registered from inside the row's own item, so a row scrolled out of the list takes its target
 * with it. Its target follows [into] without waiting for the row to move: a new folder can put the
 * up row where the last one stood, and a callback that fires only on a move would keep the old
 * parent.
 */
@Composable
private fun upDropZone(registry: DropRegistry, key: String, into: VPath?): Modifier {
    if (into == null) return Modifier
    val target = androidx.compose.runtime.rememberUpdatedState(into)
    val at = remember { arrayOfNulls<Rect>(1) }
    DisposableEffect(key) { onDispose { registry.remove(key) } }
    LaunchedEffect(into) { at[0]?.let { registry.put(key = key, rect = it, target = DropTarget.Folder(into), depth = 1) } }
    return Modifier.onGloballyPositioned { c ->
        val rect = Rect(c.positionInRoot(), Size(c.size.width.toFloat(), c.size.height.toFloat()))
        at[0] = rect
        registry.put(key = key, rect = rect, target = DropTarget.Folder(target.value), depth = 1)
    }
}

/** Whether a drag is over the up row, read where the row is drawn so only it redraws. */
@Composable
private fun upLit(app: AppState, into: VPath?): Boolean =
    into != null && (app.drag?.over as? DropTarget.Folder)?.path == into

/** A branch that has been opened and is still being read. */
@Composable
private fun BranchLoading(depth: Int, steps: TreeScale.Steps, slide: TreeSlide, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            // Slides with the rows it sits among, clipped at the row's own edges.
            .clipToBounds()
            .offset { androidx.compose.ui.unit.IntOffset(-slide.offsetPx.roundToInt(), 0) }
            .padding(
                start = steps.at(depth).dp,
                top = 6.dp,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(26.dp))
        Text("Reading\u2026", fontSize = 11.sp, color = Filet.colors.fg3)
    }
}

/**
 * A branch that was opened and holds nothing.
 *
 * ## Why this row exists at all
 *
 * Nothing used to be drawn here, on the reasoning that the chevron turning is acknowledgement
 * enough. But a folder known to be empty no longer HAS a chevron, so the only way to reach
 * this state is a folder whose child count was stale or whose read came back empty - which is
 * precisely the case where somebody needs to be told something, rather than left looking at a
 * branch that opened and did nothing.
 *
 * Deliberately the same shape as [BranchLoading]: same indent, same size, same grey. The two
 * are the same kind of statement about a branch, and a reader who has seen one should
 * recognise the other without reading it.
 */
@Composable
private fun BranchEmpty(depth: Int, steps: TreeScale.Steps, slide: TreeSlide, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            // Slides with the rows it sits among, clipped at the row's own edges.
            .clipToBounds()
            .offset { androidx.compose.ui.unit.IntOffset(-slide.offsetPx.roundToInt(), 0) }
            .padding(
                start = steps.at(depth).dp,
                top = 6.dp,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(26.dp))
        Text("Nothing in here", fontSize = 11.sp, color = Filet.colors.fg3)
    }
}

/**
 * The deepest view step a tree will use: COMFORTABLE.
 *
 * Past it are the grids, which have no gutter for an indent and no line to draw a guide
 * along - a tree in a tile layout is just tiles. It is an ordinal rather than the enum itself
 * so adding a step between the lists cannot silently move the ceiling into a grid.
 */
private const val TREE_MAX_STEP = 2

/**
 * Where each tab's listing was scrolled to while it is not on screen.
 *
 * Process-lifetime and keyed by pane id. Pane ids are never reused within a process, so a
 * closed tab's entry is a few bytes that nothing will ask for again. Not written to disk: a
 * tab restored after the process died lands at the top of its folder, with its folds open.
 */
/**
 * The list's row keys, in order. One function, because the list draws with them and a scroll
 * position is put back by them, and two copies of the formula would drift.
 *
 * A tree repeats a path only as a "still reading" placeholder under the folder it belongs to, so
 * the depth goes in the key as well.
 */
private fun rowKeys(tree: Boolean, rows: List<VNode>, treeRows: List<TreeRow>): List<String> =
    if (tree) {
        treeRows.map { "${it.node.path}@${it.depth}${if (it.loading) "?" else ""}" }
    } else {
        rows.map { it.path.toString() }
    }

/** The key of FolderBody's `top`, which no row's path can be. */
private const val TOP_KEY = "folder:top"

/** The grid's up tile. Not a path, so nothing that reads a key as a row's path matches it. */
private const val UP_KEY = "folder:up"

/** Wider than the space it is given by [side] each side, drawn centred over it. */
private fun Modifier.bleed(side: androidx.compose.ui.unit.Dp): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val extra = side.roundToPx() * 2
        val wide = constraints.copy(
            minWidth = (constraints.minWidth + extra).coerceAtLeast(0),
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth,
        )
        val p = measurable.measure(wide)
        layout((p.width - extra).coerceAtLeast(0), p.height) { p.place(-side.roundToPx(), 0) }
    },
)

/** The first row on screen, named by its key so it can be found again in a list that moved. */
private fun markOf(state: androidx.compose.foundation.lazy.LazyListState): ScrollMemory.Mark {
    val i = state.firstVisibleItemIndex
    val key = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.key as? String
    return ScrollMemory.Mark(i, state.firstVisibleItemScrollOffset, key)
}

private fun markOf(state: androidx.compose.foundation.lazy.grid.LazyGridState): ScrollMemory.Mark {
    val i = state.firstVisibleItemIndex
    val key = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.key as? String
    return ScrollMemory.Mark(i, state.firstVisibleItemScrollOffset, key)
}

/**
 * The folder's name, large, in the empty top that reach mode leaves.
 *
 * Without it the gap reads as a layout that failed to fill the screen. With it the gap reads as
 * a header, which is what One UI's version is. It moves up with the rows as they scroll and is
 * gone once the first row has left the screen. It takes no input, so a touch in the gap goes
 * through to the list behind it.
 *
 * @param scrolled how far the first row has scrolled, or null once it has scrolled out of view.
 *   A lambda so it is read in the draw phase and the title does not recompose every frame.
 */
@Composable
private fun ReachTitle(
    title: String,
    sub: String,
    height: androidx.compose.ui.unit.Dp,
    scrolled: () -> Int?,
) {
    val colors = Filet.colors
    Column(
        Modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer {
                val by = scrolled()
                alpha = if (by == null) 0f else (1f - by / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                translationY = -(by ?: 0).toFloat()
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.Bottom,
    ) {
        // The folder's name, so never dotted. See ListName.
        ListNameText(
            title,
            MaterialTheme.colorScheme.onSurface,
            startSp = 26f,
            lines = 2,
            isDir = true,
            fontWeight = FontWeight.SemiBold,
        )
        if (sub.isNotEmpty()) {
            Text(sub, fontSize = 12.sp, color = colors.fg3)
        }
    }
}

/**
 * A file a live pick will not take, drawn faded rather than left out.
 *
 * Hidden, a picture in a format the pick refuses reads as Filet being unable to see it; faded,
 * it is plainly there and plainly not this. A tap on it still reaches `openNode`, which says why.
 * Read per row rather than collected: a pick always lists in a fresh tab, so the rows are
 * composed after the pick exists, and an external pick is set before the first frame.
 */
private fun pickDim(vm: BrowserViewModel, node: VNode): Modifier =
    if (vm.pickRowState(node) == dev.niccc2007.filet.pick.PickSpec.RowState.DIMMED) {
        Modifier.alpha(0.38f)
    } else {
        Modifier
    }

/**
 * Whether one row is selected, as a read scoped to that row.
 *
 * A derived boolean per row: the set changes on every tap, but each row's answer changes only for
 * the row that was tapped (or the rows a range or select-all touched), and `derivedStateOf` only
 * invalidates a reader when its answer changes. So one tap recomposes one row.
 *
 * A file taken by the live pick counts as selected HERE, in the one place the listing asks, so
 * the row that was tapped to answer a pick looks the same as a row tapped to select it. Those
 * were the same set until the pick's chosen list moved off the pane - see [LocalPickChosen] -
 * and the point of saying it here is that nothing downstream has to know which of the two it is
 * drawing.
 */
/** Taken in by a selected folder above it. See `TreeSelection`. */
@Composable
private fun rowIncluded(path: dev.niccc2007.filet.vfs.VPath, selection: State<Set<dev.niccc2007.filet.vfs.VPath>>): Boolean {
    val included by remember(path, selection) {
        derivedStateOf { TreeSelection.includedBy(selection.value, path) != null }
    }
    return included
}

@Composable
private fun rowSelected(path: dev.niccc2007.filet.vfs.VPath, selection: State<Set<dev.niccc2007.filet.vfs.VPath>>): Boolean {
    val selected by remember(path, selection) { derivedStateOf { path in selection.value } }
    return selected || isChosenForPick(path)
}

/**
 * A double tap on the part of a folder with no row in it: up one folder. See [EmptyTap] for what
 * counts as empty.
 *
 * On the list itself, outside the rows, so a row's own taps reach the row first and a scroll or a
 * pull to refresh takes the finger before this sees a tap. Off while a search shows results,
 * which are not the folder's rows and have no folder above them to go to.
 *
 * Read live: the rows and the folder move under a list that keeps its gesture handler, the same
 * freeze tools/check-deadswitch.mjs guards against.
 */
/**
 * A page laid over the listing (By type, Largest, Duplicates) keeps every touch from the listing
 * under it by being the hit target, and never by consuming. Compose gives a touch to the topmost
 * sibling with a pointer input, so the listing drawn under it is never hit; ancestors still see the
 * touch, and only through nested scroll, which the page's own list drives.
 *
 * Bug identified here: the cover consumed every event on the Main pass, after the page's list had
 * seen it. Compose's drag detection re-checks each move still inside the touch slop on the Final
 * pass and gives the drag up if anyone consumed it, so a scroll that started slowly was cancelled
 * and the list moved only on a fast flick or a second touch. Consuming on the Final pass fails the
 * same way: that pass runs parent first, so the list's check would still see it consumed.
 */
private fun Modifier.coversBelow(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}

@Composable
private fun Modifier.upOnEmptyDoubleTap(on: Boolean, rows: () -> List<LongRange>, up: () -> Unit): Modifier {
    val liveRows = rememberUpdatedState(rows)
    val liveUp = rememberUpdatedState(up)
    if (!on) return this
    return pointerInput(Unit) {
        detectTapGestures(
            onDoubleTap = { at -> if (EmptyTap.empty(at.y, liveRows.value())) liveUp.value() },
        )
    }
}

/**
 * The note above a damaged archive's listing, when it was read anyway: what was wrong and what
 * that means for what is listed. A `WarnNote` (FILET-STANDARD §5, Note), so it reads as the
 * same kind of thing as every other caution in the app. Asked again when the listing finishes,
 * since reading the archive is what finds the damage.
 */
@Composable
private fun archiveNote(vm: BrowserViewModel, s: PaneState): (@Composable () -> Unit)? {
    val cwd = s.cwd ?: return null
    if (cwd.scheme != dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME) return null
    val note = remember(cwd, s.loading) { vm.noticeFor(cwd) }
    // The whole split set this archive is read from, for the Merge note (archive tools mock §3).
    // Keyed by the archive, not the folder inside it, so walking its folders reads it once.
    val root = remember(cwd) { dev.niccc2007.filet.vfs.provider.ArchiveProvider.split(cwd).first }
    val set by androidx.compose.runtime.produceState<dev.niccc2007.filet.vfs.provider.SplitSet?>(null, root, s.loading) {
        value = vm.splitSetAt(cwd)
    }
    val folded by vm.splitNoteFolded.collectAsState()
    val merge = set?.takeIf { !folded }
    if (note == null && merge == null) return null
    return {
        androidx.compose.foundation.layout.Column {
            if (note != null) {
                androidx.compose.foundation.layout.Box(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
                    dev.niccc2007.filet.ui.tabs.WarnNote(note)
                }
            }
            if (merge != null) {
                SplitNote(merge, onMerge = { vm.mergeFromNote(merge) }, onFold = { vm.setSplitNoteFolded(true) })
            }
        }
    }
}

/**
 * Over how many frames a screenful of folder rows turns full after a fling (ScrubRow's pace): one
 * a frame. A full file row costs more to build than a track row, and two a frame was a frame over
 * on the phone as the fling eased off.
 */
private const val FOLDER_UPGRADE_FRAMES = 24

/**
 * The light over a row just made here (#89), [level] from 0 to 1: the row's box in [colour] at a
 * fifth of its strength, with the corners a row's selection takes. Drawn over the list rather
 * than by the row, so a full row and its painted light form (ScrubRow) are lit the same.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNewRowLight(
    level: Float,
    colour: androidx.compose.ui.graphics.Color,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
) {
    if (level <= 0.01f) return
    val r = 10.dp.toPx()
    drawRoundRect(
        color = colour.copy(alpha = 0.22f * level),
        topLeft = androidx.compose.ui.geometry.Offset(x, y),
        size = androidx.compose.ui.geometry.Size(w, h),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
    )
}
