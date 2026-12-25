package dev.niccc2007.filet.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.FiletGraph
import dev.niccc2007.filet.data.SettingsTransfer
import dev.niccc2007.filet.handlers.ExternalApp
import dev.niccc2007.filet.handlers.ExternalApps
import dev.niccc2007.filet.handlers.HandlerId
import dev.niccc2007.filet.handlers.editedName
import dev.niccc2007.filet.vfs.provider.ArchiveFormat
import dev.niccc2007.filet.vfs.provider.ArchiveNaming
import dev.niccc2007.filet.vfs.provider.ArchiveEdits
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.EditCosts
import dev.niccc2007.filet.vfs.provider.ExtractOptions
import dev.niccc2007.filet.vfs.provider.ExtractPlan
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.archiveName
import dev.niccc2007.filet.ops.ClipBatch
import dev.niccc2007.filet.ops.ClipStore
import dev.niccc2007.filet.ops.ClipTray
import dev.niccc2007.filet.ops.PendingOp
import dev.niccc2007.filet.update.Download
import dev.niccc2007.filet.update.Release
import dev.niccc2007.filet.update.RemindChoice
import dev.niccc2007.filet.update.ReminderState
import dev.niccc2007.filet.update.UpdateNotifier
import dev.niccc2007.filet.update.Updater
import dev.niccc2007.filet.update.applyChoice
import dev.niccc2007.filet.update.label
import dev.niccc2007.filet.update.reenable
import dev.niccc2007.filet.update.RETRY_AFTER_FAILURE_MS
import dev.niccc2007.filet.update.shouldCheck
import dev.niccc2007.filet.update.shouldPrompt
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.ArchiveProvider
import dev.niccc2007.filet.vfs.useWhole
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Side-by-side is the default: two narrow columns, the layout the mock settled on. */
/**
 * Dual pane, or not.
 *
 * There used to be a third: STACK, the panes one above the other. It is gone on request, and
 * the reasoning holds up - two panes exist to move things BETWEEN them, that gesture is
 * sideways, and the swipe that changes which one you are in is sideways too. A stacked split
 * made both of those read against the layout, and it halved the thing a file list has least
 * of on a phone, which is height.
 */
enum class SplitMode { OFF, SIDE }

enum class Side { A, B }

/** What a drag is currently hovering, resolved by the UI from its own geometry. */
sealed interface DropTarget {
    data class Folder(val path: VPath) : DropTarget
    data class Pane(val paneId: Int) : DropTarget
    /** Disk map's basket for the drive whose map is walked from [root]: a drop gathers, never moves. */
    data class Basket(val root: VPath) : DropTarget
}

data class DragState(
    val items: List<VNode>,
    val fromTab: Int,
    val over: DropTarget? = null,
    /** Where [over] resolves to, and what dropping there would actually do. Null when nowhere. */
    val drop: DropPlan? = null,
)

/**
 * What releasing the finger right now would do.
 *
 * Resolved while the drag is still moving so the ghost can say it *before* the drop rather
 * than a toast saying it afterwards - which is the difference between a file manager and a
 * guessing game.
 */
/** A drop that has landed, held while the prompt is open. */
data class PendingDrop(
    val paths: List<VPath>,
    val dest: VPath,
    val destLabel: String,
    val count: Int,
    /** What the same-volume rule would have picked, used only to preselect a button. */
    val suggested: DropAction,
)

/** A drop onto the folder the items already live in, waiting to be confirmed. */
data class PendingDuplicate(
    val paths: List<VPath>,
    val label: String,
    val count: Int,
)

data class DropPlan(
    val dest: VPath,
    val destLabel: String,
    val move: Boolean,
    /** Non-null when the drop is refused, and why. */
    val refusal: String? = null,
    /**
     * The items are already in [dest], so dropping means making another copy beside them.
     *
     * Not a refusal, which is what it used to be: "Already in X" is true and useless, naming
     * something you can see and offering nothing.
     */
    val duplicate: Boolean = false,
) {
    val label: String
        get() = when {
            refusal != null -> refusal
            duplicate -> "Make a copy here"
            move -> "Move to $destLabel"
            else -> "Copy to $destLabel"
        }
}

/**
 * A storage card's data.
 *
 * @param remote whether this volume is reached over the network. Carried on the row rather than
 *   re-derived in the UI from the path's scheme: the scheme test that was there read `local` as
 *   the only on-device scheme, and `root:` and `saf:` are not it - so a card on this very phone
 *   could be treated as an unreachable network drive and taken off Home.
 */
data class VolumeInfo(
    val node: VNode,
    /** What the drive is called everywhere it is named: the name given to it, if any. */
    val label: String,
    val free: Long?,
    val total: Long?,
    val remote: Boolean = false,
    /**
     * The name the system gives it, before any rename. For Details, the rename field's
     * placeholder, and anything that recognises a drive by name - a renamed Termux tree is
     * still Termux.
     */
    val systemLabel: String = label,
    /** The SD card or USB drive behind this card, or null for any other volume. */
    val removable: RemovableDrive? = null,
    /**
     * The app a folder added through the system picker comes from - Termux, Google Drive - or
     * null for anything else. See [dev.niccc2007.filet.integrations.FolderApps].
     */
    val app: dev.niccc2007.filet.integrations.FolderApps.App? = null,
    /**
     * A network drive that answered without saying how big it is: a share rooted in another
     * app's folder (Termux's home) has no size its host can read.
     */
    val answering: Boolean = false,
) {
    /**
     * Whether a network drive is there. Its figures used to be the only test, so a share that
     * answered with no size was taken for one that did not answer, and left off Home.
     */
    val answers: Boolean get() = (free != null && total != null) || answering
}

/**
 * What a storage card knows about the SD card or USB drive behind it.
 *
 * @param needsGrant Android 8 to 10, with no folder granted for it yet: it can be read, and Allow
 *   writing is offered, because before Android 11 an app cannot write to it by its path.
 * @param granted on those phones, the granted tree the card opens instead once there is one, so
 *   copy, move and delete work there - and no second card is drawn for the same drive.
 */
data class RemovableDrive(
    val uuid: String,
    val kind: dev.niccc2007.filet.data.DriveRegistry.Kind,
    val needsGrant: Boolean = false,
    val granted: dev.niccc2007.filet.vfs.VPath? = null,
)

/** Where an update check has got to. One type, so the sheet is a single `when`. */
sealed interface UpdateState {
    data object Checking : UpdateState
    data class Available(val release: Release) : UpdateState
    data class UpToDate(val release: Release) : UpdateState
    data class Downloading(
        val release: Release,
        val percent: Int,
        val bytes: Long,
        val total: Long,
    ) : UpdateState
    /**
     * Downloaded and waiting.
     *
     * Carries no file handle on purpose. R3 keeps storage types below the VFS, and a view
     * model passing `java.io.File` around is exactly the leak that rule is for - so the
     * updater remembers where it put the APK and this only says that it did.
     */
    data class Ready(val release: Release, val bytes: Long) : UpdateState
    data class Failed(val reason: String) : UpdateState

    /** GitHub answered and there is nothing published. Not an error, just not an update. */
    data object NoReleases : UpdateState
}

/**
 * A file, and the apps on this device that could open it.
 *
 * @param forceRemember null to let the sheet ask; non-null when the answer is already given.
 */
data class AppPick(
    val node: VNode,
    val apps: List<ExternalApp>,
    val forceRemember: Boolean? = null,
)

/**
 * A file plus the handler that should show it.
 *
 * @param run the pictures and videos beside it in the list it was opened from, when there are
 *   any to swipe to. See [dev.niccc2007.filet.handlers.ViewerRun].
 * @param back the file this one was opened from by a link inside it, which Back returns to. See
 *   [BrowserViewModel.followLink].
 * @param returning this request is that return: the screen goes straight back to where the file
 *   was left rather than offering its saved spot. See `ReadingSpots.returnSpot`.
 */
data class OpenRequest(
    val node: VNode,
    val handler: HandlerId,
    val run: dev.niccc2007.filet.handlers.ViewerRun? = null,
    val back: OpenRequest? = null,
    val returning: Boolean = false,
)

data class AppState(
    // `tabIds` used to sit here, always empty, never written and never read - until the
    // swipe hint read it to decide whether there was a tab that way. The answer was
    // therefore always no, so a swipe that worked perfectly well announced "No tab that
    // way" while doing it. A field that is dead but looks live is worse than no field.
    val activeA: Int = 0,
    val activeB: Int = 0,
    val split: SplitMode = SplitMode.OFF,
    val focused: Side = Side.A,
    /**
     * Everything copied or cut and not yet dealt with.
     *
     * Was a single `Clipboard?`, which is what made copying from several places mean pasting
     * after every one of them: each Copy replaced the last. See [ClipTray] for why the unit
     * is a batch rather than a flat list of files.
     */
    val clips: ClipTray = ClipTray(),
    val drag: DragState? = null,
    /**
     * A drop that has landed and is waiting to be told what it is.
     *
     * Separate from [drag], which is the gesture in flight. The gesture ends when the finger
     * lifts; the question outlives it.
     */
    val dropAsk: PendingDrop? = null,
    /** A drop onto the source folder, waiting for a yes. */
    val duplicateAsk: PendingDuplicate? = null,
    /**
     * An action that was refused rather than broken.
     *
     * Its own field rather than a toast, because a refusal has two things to say - what was
     * refused and what would have to change - and a toast has room for neither.
     */
    val denied: dev.niccc2007.filet.vfs.Denial? = null,
    /** Shutdown Filet, waiting for a yes, with what it would end. See [BrowserViewModel.askStop]. */
    val stopAsk: List<RunningWork.Item>? = null,
    val volumes: List<VolumeInfo> = emptyList(),
    val switcherOpen: Boolean = false,
    /** What the last delete moved to the bin, with Undo. See [BrowserViewModel.undoBin]. */
    val binUndo: BinUndo? = null,
    /** Bumped whenever a job finishes, so the current panes re-list without a manual pull. */
    val revision: Int = 0,

    /**
     * Bumped whenever this device moves to a different network.
     *
     * Here rather than only in the graph so a composable can key a read on it. The hosting card
     * prints the address a PC should mount, computed once per state change because enumerating
     * interfaces is a syscall each - and a change of network is exactly when that answer is
     * wrong and nothing else about the state has moved.
     */
    val networkMoves: Long = 0L,
)

/**
 * Owns the tabs, the split, the clipboard and the drag - everything that is *between* panes.
 *
 * A pane owns its own location, history, selection and search ([PaneController]); this class
 * owns nothing a single pane could own. The split shows two tabs at once rather than giving
 * each pane its own tab strip, which is what the mock settled on and what keeps "which tab
 * am I looking at" answerable.
 */
class BrowserViewModel(private val graph: FiletGraph) : ViewModel() {

    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    /** App jobs through Elevated access (install, going back, Undo update, Clear data), in their one dialogue. */
    val appJobs = dev.niccc2007.filet.elevated.AppJobs(graph, viewModelScope) { app, moved -> appExtracts.keep(app, moved) }.also { jobs ->
        jobs.work.say = { failed, said -> ended(dev.niccc2007.filet.jobs.JobKind.APP, failed, said) }
    }

    private val _tabs = MutableStateFlow<List<PaneController>>(emptyList())
    val tabs: StateFlow<List<PaneController>> = _tabs.asStateFlow()

    val prefs get() = graph.prefs

    /** For the row that reads a folder's item count. Read-only use only. */
    val vfs get() = graph.vfs
    val bookmarks get() = graph.bookmarks
    val recents get() = graph.recents
    val folderVisits get() = graph.folderVisits
    val folderPeek get() = graph.folderPeek
    val ledger get() = graph.ledger

    /** Which drives can't be reached now. See [DriveStanding]. */
    val standing = DriveStanding()

    /** The drives whose files are left out of the lists: the ones that can't be reached, unless Settings has them shown. */
    val filesHidden: StateFlow<Set<VPath>> = kotlinx.coroutines.flow.combine(standing.gone, graph.prefs.showGoneFiles) { gone, show -> if (show) emptySet() else gone }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptySet())

    /** The drives whose files are drawn dim, with that setting on. */
    val filesDimmed: StateFlow<Set<VPath>> = kotlinx.coroutines.flow.combine(standing.gone, graph.prefs.showGoneFiles) { gone, show -> if (show) gone else emptySet() }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptySet())

    init {
        // The other Filets say who is there, and are told whose files the lists leave out.
        graph.hive.onAnswer = { root, there -> if (there) standing.answered(root) else standing.missed(root) }
        viewModelScope.launch { filesHidden.collect { graph.hive.hidden.value = it } }
    }

    /** The files other Filets told of. See [dev.niccc2007.filet.hive.HiveHub]. */
    val hive get() = graph.hive

    /** The drives walked for Disk map, one walk per drive. See `storage/DiskMaps.kt`. */
    val diskMaps = dev.niccc2007.filet.storage.DiskMaps(graph.vfs, viewModelScope) { mapDb }

    /** Disk map's files and kept walks, opened on the first walk, off the main thread. */
    private val mapDb: dev.niccc2007.filet.storage.MapDb? by lazy {
        runCatching { dev.niccc2007.filet.storage.MapDb.open(graph.app) }.getOrNull()
    }

    /** Each pane's link to the walk of the drive it is on, while its Disk map is on. */
    private val diskLinks = HashMap<Int, kotlinx.coroutines.Job>()

    /** Disk map's look choices: Lit card, Bar or Size only; List or Grid. See storage/DiskLook.kt. */
    val diskLook = dev.niccc2007.filet.storage.DiskLookPrefs(graph.prefs)

    /**
     * Every view setting, by where it applies: Filet's own, or inside a Locker, that Locker's
     * (hub 476721a4). Screens read and change them here, never through Prefs directly.
     */
    val views = ViewSettings(graph.prefs, diskLook, graph.lockers)

    /** Each tab's watch on whether Disk map is on where it is. */
    private val diskWatches = HashMap<Int, kotlinx.coroutines.Job>()

    init {
        // A change inside a split set made in a merged copy: the panes follow it there.
        viewModelScope.launch {
            SplitEditGate.merges.collect { (parts, into) -> followMerge(parts, into) }
        }
    }

    init {
        // Disk map is a view every file tab follows, as List, Grid and Tree are: on, every tab -
        // the ones open now, new ones, the ones put back at launch - is linked to its drive's
        // walk; off, none is. A closed tab's link goes with it.
        //
        // On or off where the tab is: Filet's own outside a Locker, the Locker's own inside one,
        // so walking from one into the other turns the map on or off with it.
        viewModelScope.launch {
            _tabs.collect { tabs ->
                val ids = tabs.mapTo(HashSet()) { it.id }
                diskWatches.keys.filter { it !in ids }.forEach { diskWatches.remove(it)?.cancel() }
                diskLinks.keys.filter { it !in ids }.forEach { diskLinks.remove(it)?.cancel() }
                // i know it's long. shut up
                for (pane in tabs) if (pane.id !in diskWatches) diskWatches[pane.id] = watchDiskMap(pane)
            }
        }
    }

    /**
     * Links [pane] to Disk map while the map is on where it is. Out of the folders, on Home or a
     * page, the last folder's place stands, and the map waits for the next folder as it did.
     */
    private fun watchDiskMap(pane: PaneController) = viewModelScope.launch {
        val place = pane.state
            .map { s -> s.cwd?.takeIf { s.kind == PaneKind.FOLDER } }
            .filterNotNull()
            .onStart { emit(pane.state.value.cwd ?: dev.niccc2007.filet.vfs.VPath.of("local", "/")) }
            .distinctUntilChanged()
        // With the pane's own flag, so a pane that lost it is put right at once rather than only
        // when the setting next moves (DiskLink).
        val paneOn = pane.state.map { it.diskMap }.distinctUntilChanged()
        combine(place, views.changes, paneOn) { at, _, mine -> views.at(at).diskMap to mine }
            .distinctUntilChanged()
            .collect { (on, mine) ->
                when (DiskLink.step(on, linked = pane.id in diskLinks, paneOn = mine)) {
                    DiskLink.Step.LINK -> linkDiskMap(pane, true)
                    DiskLink.Step.UNLINK -> linkDiskMap(pane, false)
                    DiskLink.Step.MARK -> pane.setDiskMap(true)
                    DiskLink.Step.NONE -> Unit
                }
            }
    }

    /**
     * Disk map on or off where [at] is: Filet's own, in every file tab outside a Locker, or the
     * Locker's own. Kept, like the other views. Settings › View passes null for Filet's own.
     */
    fun setDiskMapView(on: Boolean, at: VPath?) = views.change(at) { it.copy(diskMap = on) }

    /**
     * [nodes] into the basket of the map walked from [root], with the map's own figures for them
     * (a folder's walked total, its files, its main kind). Nothing is moved or deleted here.
     */
    fun addToBasket(root: VPath, nodes: List<VNode>, note: (VNode) -> String? = { null }) {
        val map = diskMaps.existing(root) ?: return
        viewModelScope.launch {
            val items = withContext(Dispatchers.Default) {
                map.read { m ->
                    nodes.map { n ->
                        val key = n.path.toString()
                        dev.niccc2007.filet.storage.BasketItem(
                            path = n.path,
                            name = n.name,
                            bytes = if (n.isDir) m.bytes(key) ?: 0L else n.size.coerceAtLeast(0),
                            isDir = n.isDir,
                            kind = if (n.isDir) m.kinds(key).firstOrNull()?.first ?: dev.niccc2007.filet.storage.SizeKind.OTHER
                            else dev.niccc2007.filet.storage.SizeKind.of(dev.niccc2007.filet.vfs.types.FileTypes.kindOf(n.extension)),
                            files = if (n.isDir) m.files(key) else 1,
                            note = note(n),
                        )
                    }
                }
            }
            val n = map.basket.add(items)
            toast(
                when {
                    n == 0 -> "Already in the basket"
                    n == 1 && items.size == 1 -> "${items[0].name} is in the basket"
                    else -> "$n added to the basket"
                },
            )
        }
    }

    /**
     * The basket of the map walked from [root], deleted the way every delete goes: to the bin, or
     * for good with [forGood]. Emptied once the delete is under way; what failed stays on the drive.
     * [toBin] is what its question sent to the bin, as [deleteSelection] takes it.
     */
    fun deleteBasket(root: VPath, forGood: Boolean, toBin: Set<VPath>? = null) {
        val map = diskMaps.existing(root) ?: return
        val items = map.basket.items.value
        if (items.isEmpty()) return
        viewModelScope.launch {
            val nodes = withContext(Dispatchers.IO) { items.mapNotNull { i -> runCatching { graph.vfs.stat(i.path) }.getOrNull() } }
            map.basket.clear()
            if (nodes.isEmpty()) { toast("Those are not there any more."); return@launch }
            deleteSelection(nodes, forGood = forGood, toBin = toBin)
        }
    }

    /** Add to basket for [pane]'s selection: into the basket of the drive its map was walked from. */
    fun basketSelection(pane: PaneController) {
        val cwd = pane.state.value.cwd ?: return
        val items = pane.selectedNodes()
        if (items.isEmpty()) return
        pane.clearSelection()
        addToBasket(diskRootOf(pane, cwd), items)
    }

    /**
     * Look [paths] up on the drive and hand back the ones still there, on the main thread. For a
     * Disk map tool that names files by path (Hints, Duplicates) handing them to the basket.
     */
    fun statPaths(paths: List<VPath>, onDone: (List<VNode>) -> Unit) {
        viewModelScope.launch {
            val nodes = withContext(Dispatchers.IO) { paths.mapNotNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull() } }
            onDone(nodes)
        }
    }

    /** Open the file at [path] as a tap on its row does, in [pane]. */
    fun openPath(path: VPath, pane: PaneController?) {
        viewModelScope.launch {
            val node = withContext(Dispatchers.IO) { runCatching { graph.vfs.stat(path) }.getOrNull() }
            if (node == null) toast("That file is not there any more.") else openNode(node, pane = pane ?: focusedPane())
        }
    }

    /**
     * Where Disk map's Export saves unless told otherwise: Download › Filet exports on the drive,
     * made at the first save; the drive's top when it has no Download folder.
     */
    suspend fun exportPlaceFor(root: VPath): VPath = withContext(Dispatchers.IO) {
        val download = root.child("Download")
        if (runCatching { graph.vfs.stat(download) }.getOrNull()?.isDir == true) download.child("Filet exports") else root
    }

    /** Export's Save: [text] as [name] in [place], the folder made first if it is not there yet. */
    fun saveExport(place: VPath, name: String, text: String) {
        viewModelScope.launch {
            val made = runCatching { withContext(Dispatchers.IO) { ensureFolder(place) } }
            made.exceptionOrNull()?.let { e ->
                toast("Could not make " + place.name + ": " + dev.niccc2007.filet.ops.FileOperations.readable(e))
                return@launch
            }
            saveTextAs(place.child(name), text) { }
        }
    }

    /** Export's Share: [text] handed to another app as the file [name] would be, a .csv, .txt or .json. */
    fun shareExport(text: String, name: String) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) { graph.files.madeFile(name, text.toByteArray(Charsets.UTF_8)) }
            if (uri == null) {
                toast("Could not share the list.")
                return@launch
            }
            val type = when (name.substringAfterLast('.', "").lowercase()) {
                "csv" -> "text/csv"
                "json" -> "application/json"
                else -> "text/plain"
            }
            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType(type)
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .putExtra(android.content.Intent.EXTRA_SUBJECT, name)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            onIntent?.invoke(android.content.Intent.createChooser(send, name)) ?: toast("Sharing is unavailable right now.")
        }
    }

    /** Filet's folder pick for a save: [onPicked] gets the folder, or null when it was cancelled or can't be written. */
    fun pickFolderFor(verb: String, subject: String, start: VPath?, onPicked: (VPath?) -> Unit) {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = "Choose where it goes",
                want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                start = start,
                verb = verb,
                subject = subject,
            ),
        ) { r ->
            val picked = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            val blocked = picked?.let { writeBlockReason(it) }
            if (blocked != null) toast(blocked)
            onPicked(picked?.takeIf { blocked == null })
        }
    }

    /**
     * The top a disk map of [path] is walked from: its drive's, or for a Locker, that Locker's
     * top, so one walk of its list serves every folder in it.
     */
    internal fun diskRootOf(pane: PaneController, path: VPath): VPath {
        val id = if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(path)) dev.niccc2007.filet.locker.LockerPaths.idOf(path) else null
        return if (id != null) dev.niccc2007.filet.locker.LockerPaths.rootOf(id) else pane.driveRootOf(path)
    }

    /**
     * One pane's link to Disk map. On, the pane follows the walk of whichever drive it is on -
     * walking into another drive switches to that drive's walk - and orders its rows again each
     * time the walk moves. Out of the folders, on Home or a page, it follows nothing and the map
     * waits, still on, for the next folder. Off, the walk keeps what it found, so turning it on
     * again is instant.
     */
    private fun linkDiskMap(pane: PaneController, on: Boolean) {
        diskLinks.remove(pane.id)?.cancel()
        if (!on) {
            pane.followDisk(null)
            pane.setDiskMap(false)
            return
        }
        pane.setDiskMap(true)
        diskLinks[pane.id] = viewModelScope.launch {
            // With whether its Locker is open: a Locker's map goes at its lock (see lockOnLeave),
            // so the same top opened again is walked again rather than read off the dropped map.
            combine(
                pane.state.map { s -> if (s.kind == PaneKind.FOLDER) s.cwd?.let { diskRootOf(pane, it) } else null },
                graph.lockers.opens,
            ) { root, opens ->
                val id = root?.let { if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(it)) dev.niccc2007.filet.locker.LockerPaths.idOf(it) else null }
                root?.takeIf { id == null || opens[id] == true }
            }
                .distinctUntilChanged()
                .collectLatest { root ->
                    if (root == null) {
                        pane.followDisk(null)
                        return@collectLatest
                    }
                    val map = diskMaps.of(root)
                    pane.followDisk(map::sizes)
                    // Each tick's figures are read off the main thread, under one hold of the
                    // walk's lock; the main thread only orders the rows by the copy. Ticks that
                    // arrive while one is being read are merged into the next, never queued.
                    map.revision.collect {
                        val (cwd, rows) = pane.diskRows() ?: return@collect
                        val sizes = withContext(Dispatchers.Default) { map.sizes(cwd, rows) }
                        pane.showDisk(sizes, rows)
                    }
                }
        }
    }

    /**
     * From Disk map's Largest files: the file's own folder in [pane], still in Disk map, with the
     * file picked so the next tap can delete or move it.
     */
    fun diskGoTo(pane: PaneController, path: VPath) {
        val parent = path.parent ?: return
        viewModelScope.launch {
            val node = runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(path) } }.getOrNull()
            pane.jumpTo(parent)
            if (node != null) pane.revealOnly(node) else toast("That file is not there any more.")
        }
    }

    /**
     * Disk map from a drive card: the drive's top, in the focused pane, with the view on. A step
     * in the history like any other, so Back goes back to where the card was.
     */
    fun openDiskMap(root: VPath) {
        val pane = focusedPane() ?: return
        pane.jumpTo(root)
        setDiskMapView(true, at = root)
    }

    /** The drives Tools › Disk map offers while its picker is open; null while it is closed. */
    private val _diskPicker = MutableStateFlow<List<dev.niccc2007.filet.storage.PickDrive>?>(null)
    val diskPicker: StateFlow<List<dev.niccc2007.filet.storage.PickDrive>?> = _diskPicker.asStateFlow()

    /**
     * Disk map from Tools (A3): asks which drive to map, unless one was chosen to open straight
     * away and is still here; [choose] (holding the tool) asks regardless. The map's own view
     * switch in a folder's ⋮ still maps in place.
     */
    fun openDiskMapTool(choose: Boolean = false) {
        val volumes = _state.value.volumes
        val straight = prefs.diskMapStraight.value
        if (!choose && straight != null) {
            volumes.firstOrNull { it.node.path.toString() == straight }?.let { openDiskMap(it.node.path); return }
        }
        viewModelScope.launch {
            _diskPicker.value = withContext(Dispatchers.IO) {
                volumes.filter { !dev.niccc2007.filet.locker.LockerPaths.isPrivate(it.node.path) }.map { v ->
                    val total = v.total ?: 0L
                    dev.niccc2007.filet.storage.PickDrive(
                        path = v.node.path,
                        name = v.label,
                        used = if (v.free != null && total > 0L) (total - v.free).coerceAtLeast(0L) else 0L,
                        total = total,
                        network = v.remote,
                        mappedAt = diskMaps.lastMapped(v.node.path),
                        estimateMillis = null,
                    )
                }.sortedBy { it.network }
            }
        }
    }

    fun closeDiskPicker() {
        _diskPicker.value = null
    }

    /** The picker's Map: maps [root], and keeps it as Tools' drive when [straight] is ticked. */
    fun mapPicked(root: VPath, straight: Boolean) {
        _diskPicker.value = null
        prefs.setDiskMapStraight(if (straight) root.toString() else null)
        openDiskMap(root)
    }

    // ── Locker ──
    //
    // The Locker is a drive - see LockerProvider. What lives here is getting into it, getting out
    // of it, and when it locks.

    /** Every Locker on this phone. A screen reaches the one it is about by its id or a path in it. */
    val lockers: dev.niccc2007.filet.locker.Lockers get() = graph.lockers

    /**
     * The one door out of the Locker. Every way a Locker file leaves Filet - a share, Open with,
     * an install, an extraction, a copy or move out, Release - asks through it before it goes,
     * and its dialogues are drawn by `LockerLeaveHost`. Files outside the Locker go straight
     * through, so callers route through it without checking first.
     */
    val leaving: dev.niccc2007.filet.locker.LockerLeaveGate by lazy {
        dev.niccc2007.filet.locker.LockerLeaveGate(
            vaultOf = { p -> graph.lockers.of(p) },
            rulesOf = { id -> graph.lockers.rulesOf(id) },
            hooks = object : dev.niccc2007.filet.locker.LockerLeaveGate.Hooks {
                override fun copyOut(items: List<VNode>, into: VPath, then: (List<VNode>) -> Unit) {
                    viewModelScope.launch {
                        runCatching { withContext(Dispatchers.IO) { ensureFolder(into) } }
                        val r = graph.ops.copy(items.map { it.path }, into)
                        reportAndRefresh(r.succeeded, r.failed, "copied into ${into.name}", r.denial, dev.niccc2007.filet.jobs.JobKind.COPY)
                        val copies = withContext(Dispatchers.IO) {
                            items.mapNotNull { r.landed[it.path] }.mapNotNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull() }
                        }
                        then(copies)
                    }
                }

                override fun fastShareNow(items: List<VNode>) = openFastShareNow(items)

                override fun filetOpens(node: VNode): Boolean = filetViewerFor(node) != null

                override fun openInFilet(node: VNode) {
                    filetViewerFor(node)?.let { openWith(node, it, remember = false) }
                }
            },
        )
    }

    /**
     * A viewer of Filet's own for [node], for the hand-off dialogue's Filet's viewer instead:
     * Filet's own pick for the type, not a remembered default, which is another app exactly when
     * Open with is how the file got here. Not the chooser's list, which offers the hex viewer
     * for everything.
     */
    private fun filetViewerFor(node: VNode): HandlerId? =
        graph.registry.defaultFor(node).takeIf { it != HandlerId.EXTERNAL }

    /**
     * For a job about to take [paths] somewhere: true when it may go on. Asks through [leaving]
     * only when something in the Locker would leave it, so a paste between ordinary folders
     * reads nothing; the files are read for the dialogue's words only then.
     */
    private suspend fun mayLeave(way: dev.niccc2007.filet.locker.LockerLeave.Way, paths: List<VPath>, into: VPath?): Boolean {
        val private = { p: VPath -> dev.niccc2007.filet.locker.LockerPaths.isPrivate(p) }
        if (paths.none(private) || (into != null && private(into))) return true
        val nodes = withContext(Dispatchers.IO) {
            paths.map { p -> runCatching { graph.vfs.stat(p) }.getOrNull() ?: VNode(p, isDir = false, size = -1, mtime = 0) }
        }
        return leaving.allow(way, nodes, into)
    }

    /** The Locker [id] in the focused pane, at its top. From its card on Home. */
    fun openLocker(id: String = graph.lockers.first.id) {
        focusedPane()?.jumpTo(dev.niccc2007.filet.locker.LockerPaths.rootOf(id))
    }

    /** Opens [vault] with [password]; [done] hears whether it was right. */
    fun unlockLocker(vault: dev.niccc2007.filet.locker.LockerVault, password: CharArray, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.Default) { runCatching { vault.unlock(password) }.getOrDefault(false) }
            password.fill(' ')
            if (ok) {
                withContext(Dispatchers.IO) { runCatching { vault.sweep() } }
                vault.takeNotice()?.let(::toast)
                afterUnlock()
            }
            done(ok)
        }
    }

    /** Whether [password] is [vault]'s, without opening it (Erase's check). Clears [password]. */
    fun checkLockerPassword(vault: dev.niccc2007.filet.locker.LockerVault, password: CharArray, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.Default) { runCatching { vault.passwordRight(password) }.getOrDefault(false) }
            password.fill(' ')
            done(ok)
        }
    }

    /** Opens [vault] with the file key a fingerprint handed back. */
    fun unlockLockerWith(vault: dev.niccc2007.filet.locker.LockerVault, key: ByteArray) {
        viewModelScope.launch {
            // Opening the index is a read and a decrypt, so off the main thread the prompt
            // called back on.
            val ok = withContext(Dispatchers.IO) {
                runCatching { vault.unlockWith(key) }.getOrDefault(false).also { if (it) runCatching { vault.sweep() } }
            }
            key.fill(0)
            if (ok) {
                vault.takeNotice()?.let(::toast)
                afterUnlock()
            } else {
                toast("The fingerprint key no longer opens this Locker. Use the password.")
            }
        }
    }

    fun lockLocker(vault: dev.niccc2007.filet.locker.LockerVault) = vault.lock()

    /**
     * Erases the Locker [id]: its key, its list and its sealed files, and takes it off the list.
     * Asked only after its name is typed (or, for a Locker whose key is missing, the screen that
     * says so). The last one leaves the first Locker unmade in its place.
     */
    fun eraseLocker(id: String) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { graph.lockers.erase(id) } }
    }

    /** What was waiting on the Locker opening: a move into it, asked for while it was locked. */
    private var lockerThen: (() -> Unit)? = null

    private val _lockerAsk = MutableStateFlow<String?>(null)

    /** The Locker whose unlock card is wanted over the screen, for a move into it while locked. */
    val lockerAsk: StateFlow<String?> = _lockerAsk.asStateFlow()

    fun dismissLockerAsk() {
        _lockerAsk.value = null
        lockerThen = null
    }

    /** Whether [event] locks [vault] now, given its Keep unlocked and its own switch for it. */
    private fun lockerLocksOn(vault: dev.niccc2007.filet.locker.LockerVault, event: dev.niccc2007.filet.locker.LockEvent): Boolean =
        dev.niccc2007.filet.locker.HoldRule.locks(event, vault.hold.value, graph.lockers.rulesOf(vault.id).lockOnLeave)

    /**
     * What every way of opening the Locker ends with: the panes showing it list again, and
     * whatever was waiting on the open runs. Internal so the Locker's own screens (recovery,
     * set-up tied to the chip) end the same way as the password field.
     */
    internal fun afterUnlock() {
        _lockerAsk.value = null
        for (p in _tabs.value) if (p.state.value.cwd?.let(dev.niccc2007.filet.locker.LockerPaths::isPrivate) == true) p.relist()
        lockerThen?.also { lockerThen = null }?.invoke()
    }

    /** The Lockers a visible pane is showing, by id. */
    private fun lockersShown(): Set<String> =
        lockerPlacesShown.value.mapNotNull { if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(it)) dev.niccc2007.filet.locker.LockerPaths.idOf(it) else null }.toSet()

    /**
     * The places the visible panes show for the Locker's leave rule: their folders, and a Locker's
     * own Bin page, which is inside that Locker as much as its folders are. Opening it in a tab
     * beside the Locker is not leaving it. The watcher's set ([FiletGraph.watchedFolders]) stays
     * folders only.
     */
    private val lockerPlacesShown = MutableStateFlow<Set<VPath>>(emptySet())

    /** The place [st] counts as showing for the leave rule: a folder pane's folder, or a Locker's own Bin. */
    private fun leavePlaceOf(st: PaneState): VPath? = when (st.kind) {
        PaneKind.FOLDER -> st.cwd
        PaneKind.BIN -> st.cwd?.takeIf(dev.niccc2007.filet.locker.LockerPaths::isPrivate)
        else -> null
    }

    /** The panes on screen now: side A's tab, and side B's in a split. */
    private fun visiblePanesNow(): List<PaneController> {
        val s = _state.value
        val tabs = _tabs.value
        return listOfNotNull(tabs.getOrNull(s.activeA), if (s.split != SplitMode.OFF) tabs.getOrNull(s.activeB) else null)
    }

    /** The Lockers the panes on screen show at this moment, read from the tabs themselves. */
    private fun lockersVisibleNow(): Set<String> =
        visiblePanesNow().mapNotNull { p ->
            leavePlaceOf(p.state.value)?.takeIf(dev.niccc2007.filet.locker.LockerPaths::isPrivate)
                ?.let(dev.niccc2007.filet.locker.LockerPaths::idOf)
        }.toSet()

    /**
     * [items], out of a backup being looked inside, copied into the top of the Locker and sealed
     * there under its own key: the one way in from a backup, which is never written to, so a
     * move out of it is not offered. Asks for the Locker's password first, or for its set-up on a
     * phone that has none yet. A name the Locker already has gets a number, as any copy does.
     */
    fun copyToLocker(items: List<VNode>) {
        if (items.isEmpty()) return
        val id = graph.lockers.first.id
        val vault = graph.lockers.of(id) ?: return
        if (!vault.made || !vault.open.value) {
            lockerThen = { copyToLocker(items) }
            _lockerAsk.value = id
            return
        }
        viewModelScope.launch {
            val r = graph.ops.copy(items.map { it.path }, dev.niccc2007.filet.locker.LockerPaths.rootOf(id))
            reportAndRefresh(r.succeeded, r.failed, "copied into the Locker", r.denial, dev.niccc2007.filet.jobs.JobKind.COPY)
        }
    }

    fun copyToLockerSelection() = withSelection { items ->
        focusedPane()?.clearSelection()
        copyToLocker(items)
    }

    /** Everything in the backup being looked inside as [lookId], copied into the Locker. */
    fun importAllFromLook(lookId: String) {
        viewModelScope.launch {
            // line 890. barely started
            val top = runCatching { withContext(Dispatchers.IO) { graph.vfs.list(dev.niccc2007.filet.locker.LockerPaths.rootOf(lookId)) } }.getOrNull()
            if (top.isNullOrEmpty()) {
                toast("There is nothing in this backup.")
                return@launch
            }
            copyToLocker(top)
        }
    }

    /**
     * Stops looking inside [lookId]: the backup is let go once nothing is reading from it, and a
     * tab inside it goes to the Locker now, or to Home where the Locker is locked.
     */
    fun closeLook(lookId: String) {
        val inside = _tabs.value.filter { t -> t.state.value.cwd?.let(dev.niccc2007.filet.locker.LockerPaths::idOf) == lookId }
        graph.lockers.closeLook(lookId)
        val back = graph.lockers.first
        for (t in inside) if (back.open.value) t.jumpTo(dev.niccc2007.filet.locker.LockerPaths.rootOf(back.id)) else t.openHome()
        refreshPanes()
    }

    /** Whether the selection is inside a backup being looked inside. */
    fun selectionInLook(): Boolean =
        focusedPane()?.selectedNodes().orEmpty().any { graph.lockers.isLook(dev.niccc2007.filet.locker.LockerPaths.idOf(it.path)) }

    fun moveToLockerSelection(id: String = graph.lockers.first.id) = withSelection { items ->
        focusedPane()?.clearSelection()
        moveToLocker(items, id)
    }

    /**
     * [items] into the top of the Locker [id], each with where it came from noted so Release can
     * put it back. Asks for its password first when it is locked, and locks it again after when it
     * was opened only for this and it is not on screen.
     */
    fun moveToLocker(items: List<VNode>, id: String = graph.lockers.first.id) {
        if (items.isEmpty()) return
        if (items.any { dev.niccc2007.filet.locker.LockerPaths.isPrivate(it.path) }) {
            toast("That is already in a Locker.")
            return
        }
        val vault = graph.lockers.of(id) ?: return
        if (!vault.open.value) {
            lockerThen = { moveToLocker(items, id) }
            _lockerAsk.value = id
            return
        }
        viewModelScope.launch {
            val taken = runCatching { vault.read { i -> i.children("/").map { it.name }.toMutableSet() } }.getOrNull()
                ?: return@launch
            val noted = ArrayList<String>()
            for (n in items) {
                // The name the move will give it, worked out the same way, so the origin is
                // waiting at the place the file actually lands.
                val name = if (n.name !in taken) n.name else DuplicateName.of(n.name, taken)
                taken += name
                val at = "/" + name
                vault.expectOrigin(at, n.path.toString())
                noted += at
            }
            val r = graph.ops.move(items.map { it.path }, dev.niccc2007.filet.locker.LockerPaths.rootOf(id))
            noted.forEach { vault.takeOrigin(it) }
            reportAndRefresh(r.succeeded, r.failed, "moved to the Locker", r.denial, dev.niccc2007.filet.jobs.JobKind.MOVE)
            if (id !in lockersShown() && lockerLocksOn(vault, dev.niccc2007.filet.locker.LockEvent.LEFT_FOLDER)) vault.lock()
        }
    }

    fun releaseSelection() = withSelection { items ->
        focusedPane()?.clearSelection()
        release(items)
    }

    /**
     * [items] out of the Locker, each back to the folder it came from - made again if it has
     * gone - under the name it has now. Something made in the Locker has nowhere to go back to
     * and goes to Download. Asks first, as every way out of the Locker does: see [leaving].
     */
    fun release(items: List<VNode>) {
        // Out of a backup being looked inside, Release is Copy to Locker: the backup is never
        // written to, and nothing in it has a place it came from on this phone.
        if (items.isNotEmpty() && items.all { graph.lockers.isLook(dev.niccc2007.filet.locker.LockerPaths.idOf(it.path)) }) {
            copyToLocker(items)
            return
        }
        viewModelScope.launch {
            if (!leaving.allow(dev.niccc2007.filet.locker.LockerLeave.Way.RELEASE, items)) return@launch
            val download = VPath.of("local", "/storage/emulated/0/Download")
            val groups = items.groupBy { n ->
                val rel = dev.niccc2007.filet.locker.LockerPaths.relOf(n.path)
                runCatching { graph.lockers.of(n.path)?.read { it.originOf(rel) } }.getOrNull()
                    ?.let { runCatching { VPath.parse(it).parent }.getOrNull() }
                    ?: download
            }
            var ok = 0
            val failed = ArrayList<Pair<VPath, String>>()
            var denial: dev.niccc2007.filet.vfs.Denial? = null
            for ((dest, group) in groups) {
                runCatching { withContext(Dispatchers.IO) { ensureFolder(dest) } }
                val r = graph.ops.move(group.map { it.path }, dest)
                ok += r.succeeded
                failed += r.failed
                denial = denial ?: r.denial
                val bad = r.failed.map { it.first }.toSet()
                val out = group.filter { it.path !in bad }
                // Noted in the history of the Locker each one left.
                for ((vault, gone) in out.groupBy { graph.lockers.of(it.path) }) {
                    runCatching {
                        vault?.change { i ->
                            val now = System.currentTimeMillis()
                            for (n in gone) {
                                val place = dev.niccc2007.filet.locker.LockerProvider.placeOf(dest.child(n.name).toString())
                                i.note(dev.niccc2007.filet.locker.LockerIndex.Event(n.name, place, now, released = true))
                            }
                        }
                    }
                }
            }
            reportAndRefresh(ok, failed, "released", denial, dev.niccc2007.filet.jobs.JobKind.MOVE)
        }
    }

    /**
     * Locks a Locker when the last visible pane showing it moves elsewhere, if its own rule says
     * so. A switch of tab is leaving it, by design: it asks again on the way back in. Each Locker
     * by itself: going from one Locker into another leaves the first.
     *
     * A Locker's disk map goes at its lock too: it holds the names and sizes of its files.
     *
     * Bug identified here: Back out of a Locker's Bin, opened in a tab beside the Locker, locked
     * the Locker. Closing that tab is several changes made one after another (the tab list, then
     * the side pointers, then the opener focused), and the visible-places flow passed on the
     * middle one, where the pointer still held the closed tab's index and so named the tab after
     * it, or none. That read as leaving. The change is now only a signal: the decision waits for
     * the main thread to finish what it is doing ([kotlinx.coroutines.yield] posts behind it), and
     * then reads what the tabs show at that moment ([lockersVisibleNow]), not what the flow said.
     * A newer change cancels a decision still waiting.
     */
    private fun lockOnLeave() {
        viewModelScope.launch {
            lockerPlacesShown
                .map { set -> set.mapNotNull { if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(it)) dev.niccc2007.filet.locker.LockerPaths.idOf(it) else null }.toSet() }
                .distinctUntilChanged()
                .collectLatest {
                    kotlinx.coroutines.yield()
                    val now = lockersVisibleNow()
                    // A pick started from inside a Locker opens a tab of its own, and that tab
                    // is not leaving the Locker: the Locker's own save (a recovery key, a backup)
                    // needs it open when the pick answers. The pick ending settles it instead;
                    // see finishPick. Going to another app mid-pick still locks (LEFT_FILET).
                    if (_inAppPick.value?.fromLocker == true) return@collectLatest
                    for (id in lockersWereShown - now) {
                        val v = graph.lockers.of(id) ?: continue
                        if (lockerLocksOn(v, dev.niccc2007.filet.locker.LockEvent.LEFT_FOLDER)) v.lock()
                    }
                    lockersWereShown = now
                }
        }
        viewModelScope.launch {
            graph.lockers.opens.collect { open ->
                for ((id, on) in open) if (!on) diskMaps.forget(dev.niccc2007.filet.locker.LockerPaths.rootOf(id))
            }
        }
    }

    /** The Lockers a visible pane showed at the last change [lockOnLeave] acted on. */
    private var lockersWereShown: Set<String> = emptySet()

    private var nextId = 1
    private var started = false

    /** Which handler is open over the browser, if any. */
    private val _openRequest = MutableStateFlow<OpenRequest?>(null)
    val openRequest: StateFlow<OpenRequest?> = _openRequest.asStateFlow()

    /** Elevated access is running: an install shown before it starts wears its colour. */
    val elevatedOn: StateFlow<Boolean> = graph.elevated.state.map { it is dev.niccc2007.filet.elevated.Elevated.State.On }
        .stateIn(viewModelScope, SharingStarted.Eagerly, graph.elevated.running)

    init {
        // Elevated access starting or stopping opens or closes Android/data and obb, so a pane
        // showing one lists again (its refusal note turns into the folder, or back).
        viewModelScope.launch {
            graph.elevated.state.map { it is dev.niccc2007.filet.elevated.Elevated.State.On }
                .distinctUntilChanged().drop(1).collect { refreshPanes() }
        }
    }

    init {
        // The encrypted archives this window is in: a tab's folder or its tree opened into one,
        // and the viewer's file. ArchiveKeyring forgets a password, and deletes what was read out
        // with it, once no window is in its archive and no job is running. Below [_openRequest],
        // which the first collection reads at once.
        viewModelScope.launch {
            _tabs.collectLatest { panes ->
                val inside: List<kotlinx.coroutines.flow.Flow<Set<String>>> =
                    panes.map { p -> p.state.map { st -> archivesIn(listOfNotNull(st.cwd) + st.open) } } +
                        _openRequest.map { r -> archivesIn(listOfNotNull(r?.node?.path)) }
                combine(inside) { sets -> sets.flatMapTo(HashSet()) { it } as Set<String> }
                    .distinctUntilChanged()
                    .collect { dev.niccc2007.filet.ops.ArchiveKeyring.occupy(this@BrowserViewModel, it) }
            }
        }
    }

    /** The archives [paths] are inside, by the path their passwords are held under. */
    private fun archivesIn(paths: Collection<VPath>): Set<String> =
        paths.filter { it.scheme == ArchiveProvider.SCHEME }
            .mapNotNullTo(HashSet()) { runCatching { ArchiveProvider.split(it).first }.getOrNull() }

    override fun onCleared() {
        super.onCleared()
        // A window gone holds no archive open.
        dev.niccc2007.filet.ops.ArchiveKeyring.release(this)
    }

    /** The file the "Open with" sheet is asking about. */
    private val _chooserFor = MutableStateFlow<VNode?>(null)
    val chooserFor: StateFlow<VNode?> = _chooserFor.asStateFlow()

    val registry get() = graph.registry

    /**
     * Re-measure every volume: a card can be unmounted while the app is backgrounded.
     *
     * **A failed read never blanks the cards.** `roots()` returning nothing is not the same fact
     * as there being no volumes - it is also what a throw looks like after `getOrElse`, and the
     * reported fault of the drive information vanishing *as though Filet had been disconnected
     * from its own device* is exactly that: a list replaced by the result of a read that failed.
     * The previous list is kept instead, and the failure is recorded rather than rendered.
     *
     * An empty list is still allowed to win when it is the truth, which is the first run, before
     * any volume has been seen.
     */
    suspend fun loadVolumes(asked: Boolean = false) {
        val roots = runCatching { graph.vfs.roots() }.getOrNull()
        if (roots == null) {
            dev.niccc2007.filet.log.FiletLog.w("volumes", "roots() failed; keeping the cards that were already there")
            return
        }
        if (roots.isEmpty() && _state.value.volumes.isNotEmpty()) {
            dev.niccc2007.filet.log.FiletLog.w("volumes", "roots() came back empty over " +
                _state.value.volumes.size + " known volume(s); keeping them")
            return
        }
        measureVolumes(roots, asked)
    }

    /**
     * Re-read the volumes while a surface showing them is up.
     *
     * Only network ones can change on their own: a local volume is there or it is not, and its
     * free space moves slowly enough that a card draw is a fine time to read it. A mounted share
     * is different - the far device sleeps, wakes, joins another network - and nothing was
     * re-reading it, so a card drawn while the other phone was off stayed "Offline" for the rest
     * of the session even after it came back.
     *
     * Started per visible surface and cancelled with it, so a backgrounded app is not polling
     * the network.
     */
    fun watchVolumes(): kotlinx.coroutines.Job = viewModelScope.launch {
        while (true) {
            kotlinx.coroutines.delay(VOLUME_POLL_MS)
            // `remote`, not a scheme test: a superuser volume and a granted document tree are
            // not reached over the network, and re-polling every volume on their account is
            // work with no question behind it.
            val hasNetwork = _state.value.volumes.any { it.remote }
            if (!hasNetwork) continue
            loadVolumes()
        }
    }

    /**
     * Re-list when a mounted device changes something on this phone.
     *
     * Coalesced, and that is the whole difficulty. A desktop copying a folder in performs one
     * write per file, so reacting to each would re-list the visible panes hundreds of times in a
     * few seconds - a directory read per file, on a phone, while that same phone is serving the
     * copy. So a write only ARMS a re-list, and the re-list happens once the writes stop for
     * [REMOTE_SETTLE_MS].
     *
     * Settling rather than throttling on purpose: a throttle would redraw mid-copy showing a
     * half-copied folder, and then again at the end. Waiting for quiet shows the finished state
     * once. The cost is that a lone edit takes that long to appear, which is well under the time
     * it takes to look up at the phone.
     */
    private fun watchRemoteWrites() {
        viewModelScope.launch {
            var last = graph.remoteWrites.value
            graph.remoteWrites.collect { now ->
                if (now == last) return@collect
                last = now
                // Wait for quiet. If more writes land while waiting, this job is replaced and the
                // wait starts again, so a long copy re-lists once at the end rather than per file.
                remoteSettle?.cancel()
                remoteSettle = viewModelScope.launch {
                    kotlinx.coroutines.delay(REMOTE_SETTLE_MS)
                    refreshPanes()
                }
            }
        }
    }

    private var remoteSettle: kotlinx.coroutines.Job? = null

    /**
     * Show a drive's new name the moment it is given, or restored from a settings file.
     *
     * The cards are rebuilt on every measuring pass anyway, which would pick a rename up within
     * a poll - but a name typed into a dialog that only appears eight seconds later reads as the
     * rename having failed. Only the two names change here, never the figures, and the panes are
     * re-equipped so the search chips and drive headers say it too.
     */
    /**
     * The tree turned on or off: every tab is put where the rule says it stands - its drive's
     * tree, opened down to the folder the list was showing, or the folder the tree had focused.
     * See `TreeShape`. Every tab and not just the visible ones, so one switched to later is not
     * found in the shape of a view that is no longer on.
     */
    private fun watchTreeView() {
        viewModelScope.launch {
            // Any place's: a tab in a Locker follows the Locker's own (ViewSettings).
            views.trees.drop(1).collect { _tabs.value.forEach { it.reshape() } }
        }
    }

    private fun watchDriveNames() {
        viewModelScope.launch {
            prefs.driveNames.drop(1).collect { names ->
                _state.update { s ->
                    s.copy(
                        volumes = s.volumes.map { v ->
                            v.copy(
                                label = dev.niccc2007.filet.data.DriveNames.resolve(
                                    names, dev.niccc2007.filet.data.DriveNames.idOf(v.node.path), v.systemLabel,
                                ),
                            )
                        },
                    )
                }
                _tabs.value.forEach(::equip)
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        watchRemoteWrites()
        watchDiscoveredAddresses()
        watchNetworkMoves()
        watchDriveNames()
        watchTreeView()
        viewModelScope.launch {
            val roots = dev.niccc2007.filet.log.FiletLog.span("launch", "vfs.roots") {
                runCatching { graph.vfs.roots() }.getOrElse { emptyList() }
            }
            // The order here is the whole of the slow cold start, and it was the wrong way round.
            //
            // Measuring the volumes came first and `restoreTabs` - the panes, which is the part
            // somebody is looking at - came after it. Measuring a volume asks it for its free
            // space, and for a mounted share that is a network round trip: one that is asleep
            // costs a connect timeout per saved address, twice over, before it gives up. Two
            // shares that are away were enough to hold the first screen for twenty seconds, and
            // nothing on it needed them.
            //
            // So the tabs go first and the drives fill in behind them. Same work, and the screen
            // is usable while it happens.
            dev.niccc2007.filet.log.FiletLog.span("launch", "restoreTabs") { restoreTabs(roots.firstOrNull()?.path) }
            // AFTER the restore, never before: the restore itself walks every pane to its saved
            // folder, and a collector running through that would write the half-restored list
            // back over the one being read.
            //
            // Never for a picker, which browses in tabs of its own - see [ownTabs].
            if (!ownTabs) watchPanesForPersist()
            // The number that matters, and the one the report was about: everything a person
            // looks at on opening Filet is on screen by here. What follows fills in figures.
            dev.niccc2007.filet.log.FiletLog.i("launch", "first screen ready at +" + dev.niccc2007.filet.log.FiletLog.sinceStart() + "ms")
            loadVolumes()
            updateIndexOnOpen(roots)
        }
    }

    /**
     * Ask the index whether it wants a pass, now that Filet is open.
     *
     * Bug identified here, and it was the largest battery cost the app has had: this called
     * `crawlFully(roots)` unconditionally - unbounded, over every volume including two network
     * shares and the root mounts, with the foreground service and its notification - on every
     * open. Measured at 46% of a day's battery. See [dev.niccc2007.filet.index.IndexCoordinator.onOpen],
     * which now makes the same staleness decision launch has always made, of local volumes only,
     * and never starts the service on its own.
     *
     * Never for a picker. Another app asking Filet for a photo is not Filet being opened, and a
     * picker that crawled the device was the most expensive possible way to answer that.
     */
    private fun updateIndexOnOpen(volumes: List<VNode>) {
        if (ownTabs) return
        graph.indexCoordinator.onOpen(volumes.map { it.path })
    }

    /**
     * Measure each volume once, in one place.
     *
     * Both callers used to build this inline and one of them quietly passed `total = null`, so
     * Home showed a bar-less card depending on which code path had last refreshed. One
     * function, so the two cannot disagree again.
     */
    /**
     * The cards, carrying whatever was last measured.
     *
     * **A figure already known is never thrown away to re-measure it**, and that is the point of
     * this function rather than a plain map. Home hides a card whose figures are null, so
     * publishing the list unmeasured - which is what makes the cards appear before the slow
     * volumes answer - would make every one of them vanish and come back on each pass. The first
     * version of this did exactly that, every eight seconds.
     *
     * It is also the reported fault, from the other direction: *the home drives information
     * disappears as if Filet got disconnected from my device*. A volume whose measurement fails
     * once - a busy superuser shell, a document provider that declines for a moment - lost its
     * figures, and losing its figures is losing its card. Now a failure leaves the last known
     * figure in place; only `roots()` no longer listing a volume takes it off the screen, which
     * is the one signal that actually means it is gone.
     */
    private suspend fun volumeInfos(rootsIn: List<VNode>): List<VolumeInfo> {
        val known = _state.value.volumes.associateBy { it.node.path }
        val names = prefs.driveNames.value
        // A tree granted for the whole of an SD card is that card's write access on Android 8 to
        // 10, not a drive of its own: it is folded into the card rather than drawn beside it.
        val plugged = graph.drives.plugged.value
        val grants = rootsIn.mapNotNull { r ->
            dev.niccc2007.filet.vfs.provider.Removables.grantedVolumeOf(r.path)?.let { it to r.path }
        }.toMap()
        val roots = rootsIn.filterNot { r ->
            dev.niccc2007.filet.vfs.provider.Removables.grantedVolumeOf(r.path)?.let { id -> plugged.any { it.uuid == id } } == true
        }
        return roots.map { node ->
            val before = known[node.path]
            val drive = if (node.path.scheme == "local") graph.drives.at(node.path.path) else null
            val removable = drive?.let { d ->
                val byPath = dev.niccc2007.filet.vfs.provider.Removables.writesByPath
                RemovableDrive(
                    uuid = d.uuid,
                    kind = dev.niccc2007.filet.storage.Drives.kindOf(d.kind),
                    needsGrant = !byPath && grants[d.uuid] == null,
                    granted = if (byPath) null else grants[d.uuid],
                )
            }
            // A folder lent by an app is named by the app first: its own name is usually "home".
            val app = if (node.path.scheme == dev.niccc2007.filet.vfs.provider.SafProvider.SCHEME) {
                dev.niccc2007.filet.home.HomeArrange.authorityOf(node.path.toString())
                    ?.let { dev.niccc2007.filet.integrations.FolderApps.of(graph.app, it) }
            } else {
                null
            }
            val system = drive?.let {
                dev.niccc2007.filet.data.DriveRegistry.displayName(dev.niccc2007.filet.storage.Drives.kindOf(it.kind), it.description)
            } ?: app?.let { dev.niccc2007.filet.integrations.AppFolderNames.system(it.label, node.name) } ?: volumeLabel(node)
            VolumeInfo(
                node = node,
                label = dev.niccc2007.filet.data.DriveNames.resolve(
                    names, dev.niccc2007.filet.data.DriveNames.idOf(node.path), system,
                ),
                free = before?.free,
                total = before?.total,
                answering = before?.answering == true,
                remote = graph.vfs.isRemote(node.path),
                systemLabel = system,
                removable = removable,
                app = app,
            )
        }
    }

    // ── SD cards and USB drives ──
    //
    // Detection, the registry and the mount broadcast live on the graph - see storage/Drives.kt.
    // What lives here is what the cards and their menus ask for.

    val drives: dev.niccc2007.filet.storage.Drives get() = graph.drives

    /** Redraw the cards whenever a drive is plugged in, pulled out or changes state. */
    private fun watchDrives() {
        viewModelScope.launch { graph.drives.changed.collect { loadVolumes() } }
    }

    /** Where a drive's card goes: its granted tree on an older phone that has one, else the drive. */
    fun openDrive(v: VolumeInfo) {
        focusedPane()?.jumpTo(v.removable?.granted ?: v.node.path)
    }

    /** Android 8 to 10: the system picker, opened on this card, to grant writing once. */
    fun allowWriting(v: VolumeInfo) {
        val r = v.removable ?: return
        requestFolderGrant(dev.niccc2007.filet.vfs.provider.Removables.pickerStart(r.uuid))
    }

    /** Android's storage settings, where a drive is ejected. Only the system can unmount one. */
    fun safelyRemove() {
        onIntent?.invoke(dev.niccc2007.filet.vfs.provider.Removables.ejectIntent())
    }

    /** Index a USB drive's files, or stop - an SD card is always indexed. */
    fun setDriveIndexed(v: VolumeInfo, on: Boolean) {
        val r = v.removable ?: return
        graph.drives.setIndexed(r.uuid, on)
        if (on) {
            // Through Index now, the one door the unbounded crawl has (tools/check-crawl.mjs):
            // this is a person asking, for one drive.
            reindexNow(only = listOf(v.node.path), label = v.label)
        } else {
            viewModelScope.launch {
                withContext(Dispatchers.IO) { runCatching { graph.index.forget(v.node.path) } }
                toast("${v.label} is no longer indexed.")
            }
        }
    }

    /** Whether a USB drive's files are indexed. Always true for an SD card. */
    fun driveIndexed(v: VolumeInfo): Boolean {
        val r = v.removable ?: return true
        if (r.kind == dev.niccc2007.filet.data.DriveRegistry.Kind.SD) return true
        return prefs.knownDrives.value.any { it.uuid == r.uuid && it.indexed }
    }

    /** How many of a drive's files the index holds, for the not-plugged-in sheet. */
    suspend fun filesIndexed(path: String): Int = withContext(Dispatchers.IO) {
        var n = 0
        runCatching {
            graph.index.subtree(VPath.of("local", path)) { _, _, isDir, _, _, _ -> if (!isDir) n++ }
        }
        n
    }

    /** A drive that is not plugged in, gone for good: the registry entry and its index. */
    fun forgetDrive(k: dev.niccc2007.filet.data.DriveRegistry.Known) {
        graph.drives.forget(k.uuid)
        prefs.setDriveName(dev.niccc2007.filet.data.DriveNames.idOf(VPath.of("local", k.path)), "")
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching { graph.index.forget(VPath.of("local", k.path)) } }
            toast("Forgot ${dev.niccc2007.filet.data.DriveRegistry.displayName(k.kind, k.name)}.")
        }
    }

    /**
     * Draw every card at once, then fill in its figures as they arrive.
     *
     * Three separate costs were being paid in series here, and all three are avoidable:
     *
     *  1. **The cards waited for the slowest volume.** Nothing is shown until the whole list is
     *     built, so one sleeping share decided when Home appeared. Now the cards are published
     *     unmeasured - a card with no figure yet is a card you can read and tap - and each figure
     *     lands when it lands.
     *  2. **The volumes were measured one after another.** They are independent, and a local
     *     volume answers in microseconds while a remote one may never answer. Measured together.
     *  3. **Nothing was bounded.** A remote with several saved addresses tries each in turn, and
     *     an asleep device costs a connect timeout on every one - then does it again for the
     *     total. [MEASURE_BUDGET_MS] caps the whole measurement of one volume, so a drive that is
     *     away costs one budget rather than an unbounded sum of timeouts.
     */
    /**
     * Consecutive failed measurements per volume, for the backoff.
     *
     * Per volume rather than one flag for all of them: a sleeping share must not slow down the
     * polling of a local disk that is answering in a millisecond.
     */
    private val failures = java.util.concurrent.ConcurrentHashMap<dev.niccc2007.filet.vfs.VPath, Int>()

    /** Measurement passes so far, which is what the backoff counts in. */
    private var passes = 0L

    /** [asked]: something has a reason to ask now, so the backoff is skipped; see [VolumePolling.shouldProbe]. */
    private suspend fun measureVolumes(roots: List<VNode>, asked: Boolean = false) {
        _state.update { it.copy(volumes = volumeInfos(roots)) }
        // Pushed on every pass, because the volume list is not fixed at launch: a share
        // connects, a card is slotted, a folder is granted. Equipping panes only at creation
        // left a share that arrived later missing from `rootsForDevice` for the rest of the
        // session - which made `jumpTo` fall back to navigating, and would now cost the reach
        // ladder the one rung that can see that share at all.
        _tabs.value.forEach(::equip)
        standing.keepOnly(roots.map { it.path })
        standing.unplugged(prefs.knownDrives.value.filter { !it.present && it.path.startsWith("/") }.map { VPath("local", it.path) })
        if (roots.isEmpty()) return
        passes++
        kotlinx.coroutines.coroutineScope {
            for (node in roots) {
                // A volume that is not answering is not asked again on every pass. One sleeping
                // share was costing five seconds of the eight-second poll, for ever, to be told
                // the same thing - and the backoff is what makes the poll affordable rather than
                // something to switch off.
                if (!VolumePolling.shouldProbe(passes, failures[node.path] ?: 0, asked)) continue
                launch {
                    val began = System.nanoTime()
                    val measured = runCatching {
                        kotlinx.coroutines.withTimeout(MEASURE_BUDGET_MS) {
                            graph.vfs.freeSpace(node.path) to graph.vfs.totalSpace(node.path)
                        }
                    }.getOrNull()
                    val ms = (System.nanoTime() - began) / 1_000_000
                    if (measured == null) {
                        dev.niccc2007.filet.log.FiletLog.w("volumes", "no figures for " + node.path + " after " + ms + "ms")
                        // Nothing is written back. The card keeps the last figure it had rather
                        // than losing it - and with it, losing its place on Home.
                        failures[node.path] = (failures[node.path] ?: 0) + 1
                        if (graph.vfs.isRemote(node.path)) standing.missed(node.path)
                        return@launch
                    }
                    failures.remove(node.path)
                    dev.niccc2007.filet.log.FiletLog.mark("volumes", "measured " + node.path, ms)
                    // No figures from a network drive is "not answering" or "answered, size not
                    // shared", and only a read of its top can tell the two apart.
                    val answering = measured.first == null && measured.second == null &&
                        graph.vfs.isRemote(node.path) &&
                        runCatching {
                            kotlinx.coroutines.withTimeout(MEASURE_BUDGET_MS) { graph.vfs.stat(node.path) }
                        }.getOrNull() != null
                    if (graph.vfs.isRemote(node.path)) {
                        if (measured.first == null && measured.second == null && !answering) standing.missed(node.path) else standing.answered(node.path)
                    } else {
                        // A card a tap once couldn't read, read now: only this can take that back.
                        standing.answered(node.path)
                    }
                    // Patched in by path rather than by rebuilding the list: the list can have
                    // been replaced underneath this while a slow volume was still answering, and
                    // writing a whole list back would undo whatever changed in the meantime.
                    _state.update { st ->
                        st.copy(
                            volumes = st.volumes.map { v ->
                                if (v.node.path != node.path) v
                                else v.copy(free = measured.first, total = measured.second, answering = answering)
                            },
                        )
                    }
                }
            }
        }
    }

    // ── tabs ──

    private fun newPane(): PaneController {
        val pane = PaneController(
            id = nextId++,
            vfs = graph.vfs,
            prefs = graph.prefs,
            scope = viewModelScope,
            searchSources = graph.searchSources,
            indexStatus = { graph.index.status.value },
            onNotice = { msg -> toast(msg) },
            covered = { graph.coveredVolumes },
            answered = { graph.hive.covered() },
            onGone = { path -> graph.forgetGone(path) },
            onProbed = { root, answered -> if (answered) standing.answered(root) else standing.missed(root) },
            onUnreached = { path, say -> driveOf(path)?.let { (root, name) -> driveLost(root, name, say) } },
            onSearched = { q -> graph.index.steerCrawl(q) },
            onOpened = { origin, node, from -> openNode(node, from, pane = origin) },
            // Walking into a folder is the moment its contents are about to be searched, so
            // it is also when indexing it is worth doing. Bounded and skipped entirely if a
            // crawl is already running - see IndexCoordinator.indexFolderNow.
            onLanded = { path -> graph.indexCoordinator.indexFolderNow(path) },
            onListed = { path, nodes -> graph.sizes.engine.offer(path, dev.niccc2007.filet.sizes.SizeWiring.listingOf(nodes)) },
            linkOpensFolder = { node -> dev.niccc2007.filet.links.LinkSort.sortsAsFolder(links.view(node)) },
            worldRevision = { _state.value.revision },
            dragging = { _state.value.drag != null },
            // One selection while a pick is live: the pick's. See `PickPort`.
            pick = pickPort(),
            views = views,
        )
        equip(pane)
        return pane
    }

    /**
     * A new tab on [at], or on Home. It goes beside the current tab when Settings says so (#87,
     * [PageTabs.addAt]), unless [atEnd]: a pick's tab is a passing one, and the pick remembers
     * the tab to come back to by its index.
     */
    fun addTab(at: VPath? = null, atEnd: Boolean = false, index: Int? = null): Int {
        val pane = newPane()
        if (at != null) pane.jumpTo(at, push = false) else pane.openHome()
        val list = _tabs.value
        // [index] is where a swipe put it (#27, PaneSwipe.homeAt): the side it came in from.
        val idx = index ?: PageTabs.addAt(
            current = list.indexOf(focusedPane()),
            size = list.size,
            beside = !atEnd && graph.prefs.newTabBeside.value,
        )
        insertTab(pane, idx)
        persistTabs()
        return idx
    }

    /** [pane] put in the strip at [index] and brought forward; the one way a tab is put in. */
    private fun insertTab(pane: PaneController, index: Int) {
        val list = _tabs.value
        val at = index.coerceIn(0, list.size)
        _tabs.value = list.take(at) + pane + list.drop(at)
        // The sides point at tabs by index, so every tab from [at] on has moved one along.
        _state.update { it.copy(activeA = PageTabs.shifted(it.activeA, at), activeB = PageTabs.shifted(it.activeB, at)) }
        focusTab(at)
    }

    /**
     * Open one of Filet's own pages (#81): switched to where it is already open, else in a new tab
     * beside [from]'s when Settings says so (on by default), else in [from] as it always was. The
     * decision is [PageTabs.where].
     *
     * Every way a page is opened comes through here, so none can open one differently: the bar
     * and home-screen shortcuts ([openTab]), the side bar, the menus, notices and a page's own
     * links. Restoring a saved tab does not: that puts a tab back as it was, not a page asked for.
     */
    fun openPage(page: Page, from: PaneController? = focusedPane()) {
        val pane = from ?: return
        val list = _tabs.value
        val where = PageTabs.where(
            shown = list.map { PageId.of(it.state.value) },
            current = list.indexOf(pane),
            wanted = page.id,
            newTab = graph.prefs.pagesInNewTab.value,
        )
        when (where) {
            is PageTabs.Where.Switch -> showTab(where.index)
            is PageTabs.Where.Beside -> openBeside(page, pane, where.index)
            PageTabs.Where.Here -> pane.show(page)
        }
    }

    /**
     * Bring tab [index] forward. In a split, a tab the other side already shows is reached by
     * moving to that side: putting it on this side too would show one tab twice.
     */
    private fun showTab(index: Int) {
        val s = _state.value
        if (s.split != SplitMode.OFF) {
            val other = if (s.focused == Side.A) Side.B else Side.A
            if ((if (other == Side.A) s.activeA else s.activeB) == index) {
                focusSide(other)
                return
            }
        }
        focusTab(index)
    }

    /** [page] in a new tab put in at [at], just after [from]'s, which Back with nothing left returns to. */
    private fun openBeside(page: Page, from: PaneController, at: Int) {
        val pane = newPane()
        pane.startAt(page)
        pane.opener = from.id
        pane.leave = { backToOpener(pane) }
        insertTab(pane, at)
    }

    /** Back with nothing left in [pane]: its tab closes and the tab it was opened beside comes back. */
    private fun backToOpener(pane: PaneController): Boolean {
        // A pinned tab is closed only from its hold menu (PinnedTabs).
        if (pane.pinned.value) return false
        val list = _tabs.value
        val to = PageTabs.backTo(me = list.indexOf(pane), opener = list.indexOfFirst { it.id == pane.opener }) ?: return false
        closeTab(list.indexOf(pane))
        showTab(to)
        return true
    }

    fun closeTab(index: Int) {
        val list = _tabs.value
        if (index !in list.indices) return
        // Never leave zero tabs: an empty tab strip has no affordance to get back to a folder.
        if (list.size == 1) {
            list[0].openHome()
            persistTabs()
            return
        }
        _tabs.value = list.filterIndexed { i, _ -> i != index }
        diskLinks.remove(list[index].id)?.cancel()
        val left = _tabs.value.size
        // Clamping BEFORE decrementing was the bug: the clamp had already taken one off for
        // the tab that just went, then the decrement took another, so with enough tabs the
        // pointer landed past the end and `paneFor` returned null - a blank pane. See Tabs.kt.
        _state.update {
            it.copy(
                activeA = indexAfterClose(it.activeA, index, left),
                activeB = indexAfterClose(it.activeB, index, left),
            )
        }
        persistTabs()
    }

    /**
     * Every tab closed at once, leaving one on Home: the clean slate, in one tap. Pinned tabs are
     * the exception: they stay, and no Home tab is added beside them.
     *
     * Decision: no confirmation. This is a clean-up done often, and a question every time is the
     * cost that stops it being used. Split goes off with the tabs, because one tab cannot fill
     * two sides; turning split on again gives the second side its own tab, as it always does.
     * The new tab is a new pane rather than the old first one sent Home, so its Back history and
     * scroll memory go too - a reset that kept them would still Back into the old session.
     */
    fun closeAllTabs() {
        val all = _tabs.value
        // Pinned tabs stay, in their order (PinnedTabs): the pin is there so nothing takes them by accident.
        val kept = PinnedTabs.keptByCloseAll(all) { it.pinned.value }
        val closed = all.size - kept.size
        for (p in all) if (p !in kept) diskLinks.remove(p.id)?.cancel()
        _tabs.value = kept.ifEmpty { listOf(newPane().also { it.openHome() }) }
        _state.update { it.copy(activeA = 0, activeB = 0, split = SplitMode.OFF, focused = Side.A) }
        persistTabs()
        when {
            kept.isNotEmpty() && closed > 0 -> toast("Closed $closed ${if (closed == 1) "tab" else "tabs"}, kept ${kept.size} pinned")
            kept.isEmpty() && closed > 1 -> toast("Closed $closed tabs")
        }
    }

    /** Assigns the tab to the focused side, which is what makes one tab strip serve two panes. */
    /**
     * Re-read every pane that has nothing to show.
     *
     * Called on resume and after storage access changes. A tab restored at cold start can list
     * its folder before all-files access is confirmed; without this, it sits empty until the
     * user taps it, which reads as the app forgetting where it was.
     */
    /**
     * Coming back to the app.
     *
     * Two different staleness problems, and both are real:
     *  - a tab that listed nothing because permission had not landed yet ([refreshIfEmpty]);
     *  - a folder changed by something OUTSIDE Filet while it was in the background - a
     *    download finishing, a photo taken, another file manager. Nothing bumped the world
     *    revision for those, so the visible panes are re-read unconditionally on resume rather
     *    than by the counter. Two panes at most, once per resume, which is affordable.
     */
    fun refreshStalePanes() {
        _tabs.value.forEach { it.refreshIfEmpty() }
        refreshPanes()
    }

    /**
     * The bottom bar's Files button.
     *
     * Goes to the main storage volume; when already there, goes Home. The old version only
     * acted when the pane was NOT showing a folder, so pressing it while looking at files -
     * which is almost always - did nothing at all.
     */
    fun goToFiles(from: PaneController? = focusedPane()) {
        val pane = from ?: return
        val root = _state.value.volumes.firstOrNull()?.node?.path
        val here = pane.state.value.cwd
        when {
            root == null -> pane.openHome()
            here == root -> pane.openHome()
            // walking: the volume root IS the trunk, so there is nothing to expand down to. A
            // folder place: PageTabs.where keeps it in the current tab.
            else -> openPage(Page.folder(root), pane)
        }
    }

    /**
     * Drag a tab into a new position.
     *
     * The active tab is tracked by index, so moving one has to move the pointers with it or
     * the strip highlights whichever tab happens to land on that number - which reads as the
     * drag having selected something else.
     */
    fun moveTab(from: Int, to: Int) {
        val list = _tabs.value
        // A drag keeps a tab inside its block: the pinned at the start, the rest after (PinnedTabs).
        moveTabTo(from, PinnedTabs.clampMove(from, to, list.count { it.pinned.value }, list.size))
    }

    /**
     * Pins or unpins tab [index]. Pinned, it joins the end of the pinned tabs at the start of the
     * strip; unpinned, it goes just after them. See [PinnedTabs].
     */
    fun setTabPinned(index: Int, on: Boolean) {
        val list = _tabs.value
        val pane = list.getOrNull(index) ?: return
        if (pane.pinned.value == on) return
        val others = list.count { it !== pane && it.pinned.value }
        pane.pinned.value = on
        val to = PinnedTabs.placeOnPinChange(others)
        // A new list either way, so the strip re-reads which tabs are pinned.
        if (to != index) moveTabTo(index, to) else _tabs.value = list.toList()
        persistTabs()
        toast(if (on) "Tab pinned" else "Tab unpinned")
    }

    /** Tab [from] put at [to], the side pointers following it. */
    private fun moveTabTo(from: Int, to: Int) {
        val list = _tabs.value
        if (from !in list.indices || to !in list.indices || from == to) return
        _tabs.value = list.movedItem(from, to)
        _state.update {
            it.copy(
                activeA = indexAfterMove(it.activeA, from, to),
                activeB = indexAfterMove(it.activeB, from, to),
            )
        }
        persistTabs()
    }

    /**
     * Refresh, on whatever kind of pane is in front of you.
     *
     * `PaneController.refresh()` re-lists a folder and returns on everything else, so the
     * button was dead on six of the eleven pane kinds - drawn, enabled, and doing nothing.
     * What each kind needs is [refreshPlan], which is a table with a test that fails if a
     * kind is ever added without one.
     *
     * No toast afterwards. It used to say "Folder refreshed", and on a pull that was a white
     * pill flashing up over a list that had just answered the gesture itself: the pull's own
     * indicator turns once when it fires, which is the acknowledgement, so the toast said the
     * same thing a second time in a louder voice.
     */
    fun refreshPane(pane: PaneController) {
        val plan = refreshPlan(pane.state.value.kind)
        viewModelScope.launch {
            for (target in plan.targets) applyRefresh(target, pane)
            // Panes that read straight from a store on every composition need a nudge to
            // recompose at all, which is what this is.
            _state.update { it.copy(revision = it.revision + 1) }
        }
    }

    /**
     * Carry out ONE refresh target.
     *
     * Its own function rather than a `when` inside the button handler, because the button is no
     * longer the only thing that needs these: a change of network has to re-read the volumes and
     * the remotes too, and a second copy of this table is a second place for a target to be
     * forgotten.
     *
     * @param pane the pane being refreshed, or null when the refresh has no pane behind it - a
     *   network change re-reads what is stored, and re-listing whatever happens to be on screen is
     *   not part of that.
     */
    private suspend fun applyRefresh(target: RefreshTarget, pane: PaneController?) {
        when (target) {
            RefreshTarget.LISTING -> pane?.refresh()
            RefreshTarget.VOLUMES -> loadVolumes(asked = true)
            RefreshTarget.HOME_FEED -> graph.home.refresh()
            RefreshTarget.NEARBY -> graph.nearby.resync()
            // A round now, not a start: the Share page holds its own scan while it is open.
            RefreshTarget.NEARBY_SCAN -> graph.nearby.rescan()
            RefreshTarget.SHORTCUTS -> graph.shortcuts.reload()
            RefreshTarget.SCRIPTS -> graph.scripts.reload()
            RefreshTarget.PORTAL -> graph.portal.reload()
            // Nothing cached to drop: the screen re-reads PackageManager when the
            // target fires, which is the only source there is.
            RefreshTarget.INSTALLED_APPS -> Unit
            RefreshTarget.BOOKMARKS -> graph.bookmarks.reload()
            RefreshTarget.PLAYLISTS -> {
                graph.playlists.reload()
                // A file that was re-tagged outside Filet should show its new name.
                graph.trackCards.clear()
                // All Music, its banner and Albums read the songs again: a pull or Refresh on Music
                // brings in what arrived since it opened.
                dev.niccc2007.filet.music.LibraryCache.changed()
            }
            RefreshTarget.RECENTS -> graph.recents.reload()
            RefreshTarget.STAGES -> graph.stages.reload()
            RefreshTarget.BIN -> graph.bins.poke()

            // Nothing cached to drop either: the list is a snapshot of the store taken when
            // the pane composed, so re-reading it is all a refresh here can mean. The flow is
            // what the screen is watching.
            RefreshTarget.RESUME_POINTS -> bumpResume()
            RefreshTarget.CATEGORY -> bumpCategory()
            RefreshTarget.CAMERA -> bumpCamera()

            // Bug identified: these three shared one branch and one comment claiming
            // all of them were live, and for one of them that was false. Remotes reads
            // its own revision flow, which nothing here was bumping - so the button on
            // that tab toasted "Remotes refreshed" and re-read nothing, including
            // whether root had been granted since, which genuinely changes outside the
            // app. A shared justification is where a dead branch hides, so each target
            // now answers for itself.
            RefreshTarget.REMOTES -> bumpRemotes()

            // Live by construction: `graph.index.status` is a StateFlow the settings
            // and about panes collect, so it is already pushing changes.
            RefreshTarget.INDEX_STATUS -> Unit

            // Live by construction: the job ledger is in-memory and its flow is
            // collected directly, so there is no stored copy that can go stale.
            RefreshTarget.JOBS -> Unit
        }
    }

    /**
     * The network moved, so re-read the things that were true on the old one.
     *
     * The rest of the recovery is not here: the beacon re-announces and re-listens from the graph,
     * because a share can be up with no UI at all. This is the part a person sees - the storage card
     * for a mounted drive going back to answering, and the remotes list redrawing - and it runs
     * through the same target table the refresh button uses rather than a private copy of it.
     *
     * No toast. Nobody asked for this refresh, and a message about a network change arriving while
     * somebody is reading a folder is noise.
     */
    private fun watchNetworkMoves(): kotlinx.coroutines.Job = viewModelScope.launch {
        // The value present when this attaches is the network the app STARTED on, which is not a
        // move. Acting on it measured every volume a second time during the launch, concurrently
        // with the first pass - visible in the log as two of every line, and it cost about a
        // second of a cold start to learn nothing. Skipping a fixed number would have been wrong:
        // if the app starts with no network, the first bump IS a real change, and this skips the
        // baseline rather than the first event.
        var baseline: Long? = null
        graph.netWatch.moves.collect { moves ->
            if (baseline == null) {
                baseline = moves
                return@collect
            }
            dev.niccc2007.filet.log.FiletLog.i("net", "network moved (" + moves + ")")
            _state.update { it.copy(networkMoves = moves) }
            applyRefresh(RefreshTarget.VOLUMES, null)
            applyRefresh(RefreshTarget.REMOTES, null)
        }
    }

    fun focusTab(index: Int) {
        if (index !in _tabs.value.indices) return
        _state.update {
            if (it.focused == Side.A || it.split == SplitMode.OFF) it.copy(activeA = index, focused = Side.A)
            else it.copy(activeB = index)
        }
        persistTabs()
        // A tab that was off screen when a file was moved is behind the world, and until this
        // call switching to it showed the folder as it was before the move - for the life of
        // the app. See FolderFreshness: a tab that is already current does nothing here.
        freshenVisiblePanes()
    }

    fun focusSide(side: Side) = _state.update { it.copy(focused = side) }

    /**
     * Move ONE side along the tab strip.
     *
     * Per side, and that is the whole point of it: in a split, the pane you swiped changes
     * tab and the other pane stays exactly where it was. [focusTab] cannot do this - it
     * picks its side from whichever one currently has focus, which is right for a tap on a
     * chip and wrong for a gesture that has already told you which pane it means.
     *
     * The side that moved already has focus: the press that started the swipe gave it (see
     * PaneActivation). Setting it again here, once the slide had finished, took the focus back
     * from a pane pressed while it slid. Returns false when there is no tab that way, so the
     * caller can say so rather than looking broken.
     */
    fun stepTab(side: Side, step: Int): Boolean {
        val s = _state.value
        val onSide = if (s.split == SplitMode.OFF) Side.A else side
        val current = if (onSide == Side.A) s.activeA else s.activeB
        val next = PaneSwipe.nextTab(current, step, _tabs.value.size) ?: return false
        _state.update {
            if (onSide == Side.A) it.copy(activeA = next) else it.copy(activeB = next)
        }
        persistTabs()
        // Same reason as focusTab: a tab that was off screen while a file moved is behind
        // the world until something asks it to catch up.
        freshenVisiblePanes()
        return true
    }

    /** What the tab a swipe would land on is called, for the hint while you are pushing. */
    fun tabTitleAt(index: Int): String? = _tabs.value.getOrNull(index)?.state?.value?.title

    /** How many tabs there are, for anything deciding whether there is one that way. */
    fun tabCount(): Int = _tabs.value.size

    /**
     * The pane a side is showing.
     *
     * Clamped rather than nullable-on-overflow. Every path that changes the tab list is meant
     * to keep the pointers valid, and the one that did not rendered a blank screen instead of
     * failing - so the point of use clamps as well. Null now means what it says: there are no
     * tabs at all.
     */
    fun paneFor(side: Side): PaneController? {
        val s = _state.value
        val list = _tabs.value
        val idx = if (side == Side.A) s.activeA else s.activeB
        return safeTabIndex(idx, list.size)?.let { list[it] }
    }

    fun focusedPane(): PaneController? = paneFor(_state.value.focused)

    fun cycleSplit() {
        cycleSplitState()
        // The second pane has just become visible and may have been off screen through several
        // operations. Same start pipeline as a tab switch.
        freshenVisiblePanes()
    }

    private fun cycleSplitState() = _state.update {
        val next = when (it.split) {
            SplitMode.OFF -> SplitMode.SIDE
            SplitMode.SIDE -> SplitMode.OFF
        }
        // Opening the split for the first time must not show the same folder twice - that
        // reads as a rendering bug. Point B at the next tab, creating one if needed.
        var b = it.activeB
        if (next != SplitMode.OFF && b == it.activeA) {
            b = if (_tabs.value.size > 1) (it.activeA + 1) % _tabs.value.size else -1
        }
        if (b == -1) {
            addTabInternal(null)
            b = _tabs.value.lastIndex
        }
        it.copy(split = next, activeB = b, focused = if (next == SplitMode.OFF) Side.A else it.focused)
    }

    private fun addTabInternal(at: VPath?) {
        val pane = newPane()
        if (at != null) pane.jumpTo(at, push = false) else pane.openHome()
        _tabs.value = _tabs.value + pane
    }

    // ── opening ──

    /** Count use of a folder for Quick access. See `QuickAccess.usedBy` and `workedIn`. */
    private fun creditUse(folder: VPath?) {
        folder?.let(QuickAccess::workedIn)?.let { graph.folderVisits.credit(it) }
    }

    /**
     * Open what was tapped.
     *
     * @param from the list it was tapped in, as drawn - a folder, search results, a category.
     *   A picture or video opened from one can be swiped to its neighbours there.
     */
    /**
     * @param back the request this file is opened from by a link, which Back returns to. Carried
     *   to wherever the request is made, because that can be after a read of the file's first
     *   bytes - see [followLink].
     * @param pane the pane the file is opened from, carried to every branch below, including the
     *   ones that read the file first. The active pane when the caller has none: a viewer, a
     *   shortcut, a notice.
     *
     * Bug identified here: this read the active pane and kept it only for folders, so a branch
     * that looked at the file first (an archive by another name, a link) read the active pane
     * again after the read, and a press in the other pane meanwhile moved the open there.
     */
    fun openNode(node: VNode, from: List<VNode>? = null, back: OpenRequest? = null, pane: PaneController? = focusedPane()) {
        // Here and not in `openWithRegistered`: archives and APKs branch off below before that
        // is reached, and a pick must never open an inspector over the picker.
        if (pickTap(node)) return
        val target = pane ?: return
        // Opening something found by a search ends the search: the bar folds away and its words go
        // with it. Bug identified here: a folder opened from the results stayed under an open bar
        // still holding the query, and a file opened from them came back to it.
        if (target.state.value.search.open) target.openSearch(false)
        graph.recents.record(node.path, node.isDir)
        creditUse(QuickAccess.usedBy(node.path, node.isDir))
        // Frecency counts real interactions only. Counting appearances in a result list
        // makes the ranking eat itself (SEARCH.md §5.4).
        viewModelScope.launch { runCatching { graph.index.recordOpen(node.path) } }
        when {
            // Arriving, and this one needed an audit to establish rather than a guess.
            //
            // Every door into this function that can hand it a FOLDER guards first - the
            // bookmarks list, the recents list and go-to-containing-folder all read
            // `if (isDir) jumpTo(...) else openNode(...)`. The one caller that passes a folder
            // straight through is the search result list, and a search hit is by definition
            // from outside the pane. So the folder branch is always an arrival, and using
            // `navigateTo` here re-rooted the tree on every folder opened from a search.
            node.isDir -> target.jumpTo(node.path)
            // A link file opens what it points at. See links/FiletLink.kt.
            dev.niccc2007.filet.links.LinkFormat.isLink(node) -> openLink(node, target)
            // Routed through BundleRoute so the bundle formats stop falling into the archive
            // branch unnoticed. A tap on one still opens the browser; what changed is that
            // Install is now offered for it in the menu, which it never was.
            dev.niccc2007.filet.apk.BundleRoute.tap(node.name, node.isDir) ==
                dev.niccc2007.filet.apk.BundleRoute.Tap.INSPECT -> openApk(node)
            // A Locker backup is a zip underneath, but opening it as one shows only sealed parts:
            // it offers Look inside instead (see LockerBackupTap).
            dev.niccc2007.filet.locker.LockerBackupTap.claims(node) -> dev.niccc2007.filet.locker.LockerBackupTap.tapped.value = node.path
            // A split part whose folder has been read: part 1's bytes decided (PartLooks), so a
            // bare `photos.002` opens the set and a renamed `notes.zip.001` is not walked into.
            PartLooks.of(node) != null ->
                if (PartLooks.of(node)?.archive == true) mountArchive(node, target) else openUnclaimed(node, from, back, target)
            // A book is read. Its zip is walked into from Open with.
            dev.niccc2007.filet.readers.DocEngines.isBook(node.name) -> openWithRegistered(node, from, back, target)
            // By whole name, not by extension: `backup.tar.gz` has the extension "gz". Any part
            // of a split set counts, and opens the whole set.
            Archives.opensByName(node.name) -> mountArchive(node, target)
            else -> openUnclaimed(node, from, back, target)
        }
    }

    /**
     * A file the name says nothing useful about.
     *
     * Before giving it to a handler, look at what it actually is. An archive renamed to
     * something else used to be a dead end: every routing decision was made on the extension,
     * so a zip saved as `.bin` was a binary blob even though the reader would have opened it
     * without complaint.
     *
     * Only when nothing else has a better claim. See Sniff: an app package, an ebook and a
     * word document are all zips underneath, and putting the archive viewer ahead of their own
     * handler would be a worse bug than the one being fixed.
     */
    private fun openUnclaimed(node: VNode, from: List<VNode>?, back: OpenRequest?, pane: PaneController) {
        viewModelScope.launch {
            var unread: Exception? = null
            var code = false
            val kind = try {
                // Sniffing reads the first few hundred bytes of the file, which for an unclaimed
                // file on a mounted share is a socket read.
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    graph.vfs.openRead(node.path).use { input ->
                        val head = ByteArray(dev.niccc2007.filet.vfs.provider.Sniff.NEEDED)
                        var read = 0
                        while (read < head.size) {
                            val n = input.read(head, read, head.size - read)
                            if (n <= 0) break
                            read += n
                        }
                        code = dev.niccc2007.filet.vfs.provider.Sniff.codeNotVideo(node.extension, head.copyOf(read))
                        dev.niccc2007.filet.vfs.provider.Sniff.kindOf(head.copyOf(read))
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                unread = e
                dev.niccc2007.filet.vfs.provider.Sniff.Kind.UNKNOWN
            }
            // A file encrypted inside an archive asks for its password on this first read. See
            // LockedOpen for why a Cancel there ends the open instead of falling through to it.
            when (LockedOpen.after(unread != null, node.encrypted, dev.niccc2007.filet.ops.ArchiveKeyring.holds(node.path))) {
                LockedOpen.Next.OPEN -> Unit
                LockedOpen.Next.STOP -> return@launch
                LockedOpen.Next.SAY -> {
                    toast("Could not open ${node.name}: " + dev.niccc2007.filet.ops.FileOperations.readable(unread!!))
                    return@launch
                }
            }

            val confidence = dev.niccc2007.filet.vfs.provider.Sniff.confidence(
                kind = kind,
                nameIsArchive = Archives.opensByName(node.name),
                nameIsKnownOther = graph.registry.builtInFor(node.extension) != null,
            )
            if (dev.niccc2007.filet.vfs.provider.Sniff.openAsArchive(confidence)) {
                toast("This is a ${kind.name.lowercase()} archive despite its name.")
                TreeBranch.noteSniffed(node)
                // In the tree it unfolds as a branch, as a zip does; walking into its mount
                // there moved the path bar and unfolded nothing.
                if (treeViewOn && !pane.state.value.search.active && TreeBranch.keyOf(node) != null) {
                    pane.treeOpen(node)
                } else {
                    mountArchive(node, pane)
                }
            } else if (code && !graph.registry.isOverridden(node.extension)) {
                // A .ts or .mts that is TypeScript, not a recording. An opener somebody chose still wins.
                _openRequest.value = OpenRequest(node, HandlerId.TEXT, back = back)
            } else {
                openWithRegistered(node, from, back, pane)
            }
        }
    }

    /**
     * Walk into a zip or apk as if it were a folder.
     *
     * A local file is mounted where it lies. A zip on a share that answers ranged reads is too,
     * through a stand-in (see RangedArchives). Anything else - a SAF document, a tar.gz, a share
     * that ignores ranges - is copied to the cache first.
     */
    fun mountArchive(node: VNode, pane: PaneController? = focusedPane()) {
        val target = pane ?: return
        graph.recents.record(node.path, isDir = false)
        creditUse(QuickAccess.usedBy(node.path, isDir = false))

        // A local archive opens where it lies.
        val local = graph.vfs.osPath(node.path)
        if (local != null) {
            // walking: descending into an archive that was tapped in this listing.
            target.navigateTo(ArchiveProvider.mount(local))
            return
        }

        // One on a share has no path, and a zip is read by seeking - from the END of the file
        // for its index, then to each entry. Read where it lies when the share can answer
        // ranged reads (RangedArchives); otherwise a staged copy, which REMOTE-FILES.md has as
        // the last resort.
        viewModelScope.launch {
            dev.niccc2007.filet.log.FiletLog.i(
                "archive",
                "opening " + node.path + " (" + node.size + " bytes, remote=" +
                    graph.vfs.isRemote(node.path) + ")",
            )
            graph.rangedArchives.mount(node)?.let { standIn ->
                // walking: the same descent, through a stand-in for the zip on the share.
                target.navigateTo(ArchiveProvider.mount(standIn.absolutePath))
                return@launch
            }
            runCatching { graph.staging.stage(node.path, node.size, node.mtime) }
                .onSuccess { staged ->
                    if (staged == null) {
                        // Reachable only when the file is not remote after all - which here means
                        // it had no local path AND is not on a remote provider, so nothing can
                        // open it. Said plainly rather than as a shrug, and recorded, because the
                        // last time this surfaced the message gave the reader nothing to act on.
                        dev.niccc2007.filet.log.FiletLog.w("archive", "nothing staged for " + node.path + "; not a remote file")
                        toast("${node.name} is not on a drive Filet can read from.")
                    } else {
                        dev.niccc2007.filet.log.FiletLog.i(
                            "archive",
                            "staged " + staged.length() + " bytes to " + staged.name + ", mounting",
                        )
                        // walking: the same descent, via a staged copy when the archive is remote.
                        target.navigateTo(ArchiveProvider.mount(staged.absolutePath))
                    }
                }
                .onFailure {
                    dev.niccc2007.filet.log.FiletLog.e("archive", "could not stage " + node.path, it)
                    toast("Could not read ${node.name}: " + dev.niccc2007.filet.ops.FileOperations.readable(it))
                }
        }
    }

    /**
     * Where [node]'s bytes can be read as a file, for the archive reader: its own path, a stand-in
     * read in place through ranges (RangedArchives: a zip on a share, any zip in the Locker), or a
     * copy (RemoteStaging; a Locker file's goes to Filet's private cache). Null when none can.
     */
    private suspend fun archiveHost(node: VNode): String? =
        graph.vfs.osPath(node.path)
            ?: graph.rangedArchives.mount(node)?.absolutePath
            ?: runCatching { graph.staging.stage(node.path, node.size, node.mtime) }.getOrNull()?.absolutePath

    // ── clipboard ──

    fun copySelection() = withSelection { items -> loadClipboard(items, PendingOp.COPY) }

    fun cutSelection() = withSelection { items -> loadClipboard(items, PendingOp.MOVE) }

    /** Copy or move [items] that are not a selection: the file a viewer has open. */
    fun copyNodes(items: List<VNode>) = loadClipboard(items, PendingOp.COPY)

    fun cutNodes(items: List<VNode>) = loadClipboard(items, PendingOp.MOVE)

    /**
     * Put a batch on the clipboard.
     *
     * Adds rather than replaces: copying from three folders used to mean pasting three times,
     * because each Copy threw the last one away.
     *
     * The collision rules live in [ClipTray.add] and are tested there - a path already queued
     * to MOVE cannot be in a second batch, because the first paste takes it away and the
     * second fails with "no longer there", which reads as a bug in Filet rather than as two
     * instructions that could not both be true. What is said here is what was dropped.
     */
    private fun loadClipboard(items: List<VNode>, op: PendingOp) {
        if (items.isEmpty()) return
        val paths = items.map { it.path }
        val parents = paths.mapNotNull { it.parent }.distinct()
        val batch = ClipBatch(
            id = nextClipId(),
            items = paths,
            op = op,
            // Null when they came from several places, which is the one case a folder name
            // would be a lie about.
            from = parents.singleOrNull(),
            addedAt = System.currentTimeMillis(),
        )
        val added = _state.value.clips.add(batch)
        _state.update { it.copy(clips = added.tray) }
        val verb = if (op == PendingOp.COPY) "copied" else "ready to move"
        val skipped = added.droppedAlreadyQueued
        val kept = batch.items.size - skipped
        toast(
            when {
                !added.added -> "Already queued to move"
                skipped > 0 -> "$kept $verb — $skipped already queued"
                else -> "${paths.size} $verb"
            },
        )
        focusedPane()?.clearSelection()
    }

    private var clipSeq = 0

    /**
     * The time and a counter. Bug identified here: ids were a bare counter from 1, which starts
     * again at 1 on every launch now that the clipboard outlives the process, so a new batch
     * could take the id of a saved one and a paste of either would act on both.
     */
    private fun nextClipId(): String = "clip-${System.currentTimeMillis()}-${++clipSeq}"

    /**
     * The clipboard on disk, in a file of its own rather than in settings: it is what Filet is
     * holding, not a choice somebody made, so Export has no business carrying it to another
     * phone where none of its paths exist.
     */
    private val clipFile by lazy {
        graph.app.getSharedPreferences("filet.clipboard", android.content.Context.MODE_PRIVATE)
    }

    /**
     * Read the saved clipboard, then save it on every change.
     *
     * Read before the saver is armed, and on this thread, so the saver's first write can never be
     * the empty clipboard of a ViewModel that has not loaded yet - which would wipe the history on
     * every launch and look exactly like the feature not working.
     */
    private fun keepClipboard() {
        val saved = runCatching { ClipStore.decode(clipFile.getString(CLIP_KEY, null)) }.getOrDefault(ClipTray())
        if (!saved.isEmpty) _state.update { it.copy(clips = saved.capped()) }
        viewModelScope.launch {
            _state.map { it.clips }.distinctUntilChanged().drop(1).collect { tray ->
                withContext(Dispatchers.IO) { clipFile.edit().putString(CLIP_KEY, ClipStore.encode(tray)).apply() }
            }
        }
    }

    /** Everything new, into this side's pane. The menu's Paste here. */
    fun paste(side: Side = _state.value.focused) {
        val pane = paneFor(side) ?: return
        pasteInto(pane)
    }

    /**
     * Everything NEW into a NAMED pane rather than into whichever one has focus - the pill.
     *
     * New only: history is one tap away in the clipboard, and a pill that pasted everything ever
     * copied would repeat yesterday's paste every time it was pressed.
     *
     * The dock is drawn in every pane, so the pane that was tapped is the destination. Going
     * through `focused` here would make the button in the unfocused half of a split silently
     * paste into the other one, which is the exact confusion the per-pane dock exists to
     * remove.
     */
    fun pasteInto(pane: PaneController) {
        // Waiting, not fresh: a batch already on its way is not pasted a second time.
        val fresh = _state.value.clips.waiting
        if (fresh.isEmpty()) {
            toast("Nothing new to paste")
            return
        }
        pasteBatches(pane, fresh.map { it.id })
    }

    /** One batch, by id: a row's one-tap button. New or history alike. */
    fun pasteBatch(pane: PaneController, id: String) = pasteBatches(pane, listOf(id))

    /** The rows ticked in Select, oldest first, each doing its own verb. */
    fun pasteChosen(pane: PaneController, ids: Set<String>) =
        pasteBatches(pane, _state.value.clips.batches.map { it.id }.filter { it in ids })

    /** Copy here instead, on a move: the files are copied and stay where they are. */
    fun copyBatchInstead(pane: PaneController, id: String) = pasteBatches(pane, listOf(id), copyInstead = true)

    /**
     * Run the picked files of [ids] into this pane's folder, one batch at a time.
     *
     * Sequential on purpose. Two batches landing in the same folder at once race on name
     * collisions - `ArchiveNaming`-style de-duplication reads the directory, and two readers
     * both see the name free and both take it. A copy is IO-bound anyway, so the parallelism
     * would buy nothing to pay for that.
     */
    private fun pasteBatches(pane: PaneController, ids: List<String>, copyInstead: Boolean = false) {
        val dest = pane.state.value.target ?: return
        sideOf(pane)?.let { focusSide(it) }
        val blocked = writeBlockReason(dest)
        if (blocked != null) {
            toast(blocked)
            return
        }
        val inFlight = _state.value.clips.pasting
        val ticked = ids.filterNot { it in inFlight }.mapNotNull { _state.value.clips.batch(it) }.filter { it.pickedCount > 0 }
        // A moved batch already in this folder: moving it again would move its files onto
        // themselves. The row says Here and does nothing; this is the same rule for Select.
        val wanted = ticked.filterNot { !copyInstead && it.isIn(dest) }
        if (wanted.isEmpty()) {
            toast(if (ticked.isEmpty()) "Nothing is ticked to paste" else "Already here")
            return
        }
        creditUse(dest)
        // Off the pill now, not when the copy ends: see ClipTray.waiting.
        val going = wanted.map { it.id }
        _state.update { it.copy(clips = it.clips.startPaste(going)) }
        viewModelScope.launch {
            var copied = 0
            var moved = 0
            val failures = mutableListOf<Pair<dev.niccc2007.filet.vfs.VPath, String>>()
            var denial: dev.niccc2007.filet.vfs.Denial? = null
            // A Stop ends this coroutine inside the copy, so nothing after it runs. The finally
            // is what puts a stopped batch back on the pill; a batch that finished has already
            // been taken off the list one at a time below.
            try {
            for (batch in wanted) {
                val payload = batch.payload
                val asCopy = copyInstead || batch.op == PendingOp.COPY
                // Out of the Locker asks first. Declined, the batch goes back on the pill as it was.
                val way = if (asCopy) dev.niccc2007.filet.locker.LockerLeave.Way.COPY else dev.niccc2007.filet.locker.LockerLeave.Way.MOVE
                if (!mayLeave(way, payload, dest)) {
                    _state.update { it.copy(clips = it.clips.endPaste(listOf(batch.id))) }
                    continue
                }
                val r = if (asCopy) graph.ops.copy(payload, dest) else graph.ops.move(payload, dest)
                if (asCopy) copied += r.succeeded else moved += r.succeeded
                failures += r.failed
                denial = denial ?: r.denial
                val failed = r.failed.map { f -> f.first }.toSet()
                val now = System.currentTimeMillis()
                // What the paste leaves behind - history, a split, or a batch kept as it was -
                // is decided and tested in ClipTray.afterPaste.
                _state.update {
                    it.copy(
                        clips = (if (copyInstead) it.clips.afterCopyInstead(batch.id, dest, failed, now)
                        else it.clips.afterPaste(batch.id, dest, failed, now, nextClipId(), r.landed))
                            .endPaste(listOf(batch.id)),
                    )
                }
                // Where each one lands, so the rows appear at the bottom instead of
                // scattering into sort order the instant the paste finishes.
                pane.noteArrived(payload.filterNot { it in failed }.map { r.landed[it] ?: dest.child(it.name) })
            }
            } finally {
                _state.update { it.copy(clips = it.clips.endPaste(going)) }
            }
            val verb = listOfNotNull(
                "copied".takeIf { copied > 0 },
                "moved".takeIf { moved > 0 },
            ).joinToString(" and ").ifEmpty { "pasted" }
            reportAndRefresh(copied + moved, failures, verb, denial, if (moved > 0) dev.niccc2007.filet.jobs.JobKind.MOVE else dev.niccc2007.filet.jobs.JobKind.COPY)
        }
    }

    private fun sideOf(pane: PaneController): Side? =
        Side.entries.firstOrNull { paneFor(it)?.id == pane.id }

    fun clearClipboard() = _state.update { it.copy(clips = ClipTray()) }

    /** Take one batch off for good. Remove from clipboard, on a row's menu. */
    fun dropClipBatch(id: String) = _state.update { it.copy(clips = it.clips.remove(id)) }

    /** Tick or untick one file inside a batch. "Not this time", and reversible. */
    fun pickClipFile(id: String, path: dev.niccc2007.filet.vfs.VPath, on: Boolean) =
        _state.update {
            it.copy(clips = if (on) it.clips.pick(id, path) else it.clips.unpick(id, path))
        }

    fun pickClipAll(id: String, on: Boolean) =
        _state.update {
            it.copy(clips = if (on) it.clips.pickAll(id) else it.clips.pickNone(id))
        }

    /**
     * Take one file off the clipboard for good.
     *
     * Distinct from unticking, and the clipboard says so: unticking is "not this time", this is
     * "I did not mean to pick it up".
     */
    fun dropClipFile(id: String, path: dev.niccc2007.filet.vfs.VPath) =
        _state.update { it.copy(clips = it.clips.without(id, path)) }

    /** Open where it is, on a row's menu: where a copy came from, where a move's files are now. */
    fun openClipPlace(pane: PaneController, id: String) {
        val b = _state.value.clips.batch(id) ?: return
        val at = b.from ?: b.items.firstOrNull()?.parent ?: return
        pane.jumpTo(at)
    }

    private val _clipGone = MutableStateFlow<Set<String>>(emptySet())

    /** History rows whose files are all gone, as of the last time the clipboard was opened. */
    val clipGone: StateFlow<Set<String>> = _clipGone.asStateFlow()

    /**
     * Find the history rows that point at nothing any more.
     *
     * When the clipboard opens, not continuously: thirty rows of stat calls on every folder change
     * would be paid for a sheet nobody has open. Gone means every file answered "not there"; a
     * share that does not answer in time, or answers with an error, is NOT gone - a row greyed
     * because the Wi-Fi blinked would be a row somebody removes and then needs.
     */
    fun checkClipGone() {
        val history = _state.value.clips.history
        if (history.isEmpty()) {
            _clipGone.value = emptySet()
            return
        }
        viewModelScope.launch {
            _clipGone.value = withContext(Dispatchers.IO) {
                history.filter { b ->
                    b.items.all { p ->
                        withTimeoutOrNull(1500) { runCatching { graph.vfs.stat(p) == null }.getOrDefault(false) } ?: false
                    }
                }.map { it.id }.toSet()
            }
        }
    }

    // ── operations ──

    /**
     * Delete the focused pane's selection, or [explicit] when a dialogue was raised for files
     * outside any selection (see [confirmDeleteOf]). One delete either way, through the same
     * operation, so it is a job in Activity like every other.
     */
    fun deleteSelection(explicit: List<VNode>? = null, forGood: Boolean = false, toBin: Set<VPath>? = null) {
        if (explicit != null) {
            if (explicit.isNotEmpty()) deleteItems(explicit, forGood, toBin)
            return
        }
        withSelection { deleteItems(it, forGood) }
    }

    /** What the bin will do with [items], for the delete question; [quick] walks no folder. Off the main thread. */
    suspend fun planDelete(items: List<VNode>, quick: Boolean = false): List<dev.niccc2007.filet.bin.Bins.Plan> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { graph.bins.plan(items, measure = !quick) { humanSize(it) } }

    /** What the paths alone say the bin will do with [items], at once. See [dev.niccc2007.filet.bin.Bins.planNow]. */
    fun planDeleteNow(items: List<VNode>): List<dev.niccc2007.filet.bin.Bins.Plan> = graph.bins.planNow(items)

    /** [planDelete] for paths, as Disk map's basket holds them: what is gone from the drive is left out. */
    suspend fun planPaths(paths: List<VPath>): List<dev.niccc2007.filet.bin.Bins.Plan> {
        val nodes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            paths.mapNotNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull() }
        }
        return planDelete(nodes)
    }

    /** Days the bin keeps an item, for the delete question's words; 0 for ever. */
    fun binKeepDays(): Int = graph.prefs.binKeepDays.value

    /** A Locker's name for [path] inside it, for its delete question. */
    fun lockerNameOf(path: VPath): String? =
        dev.niccc2007.filet.locker.LockerPaths.idOf(path)?.let { graph.lockers.nameOf(it) }

    /** The Locker [id]'s own Bin: the Bin page scoped to its top, in a tab of its own (PageTabs). */
    fun openLockerBin(id: String) {
        val name = graph.lockers.nameOf(id) ?: "Locker"
        openPage(Page(PaneKind.BIN, "$name · Bin", folder = dev.niccc2007.filet.locker.LockerPaths.rootOf(id)), focusedPane())
    }

    /**
     * To the bin, from a Locker's Bin: each item leaves the Locker decrypted, into Internal
     * storage's bin, where it keeps the drives' days. Asked first on the page (it leaves the
     * encryption).
     */
    fun releaseLockerBin(items: List<dev.niccc2007.filet.bin.BinItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val internal = _state.value.volumes.firstOrNull { it.label == "Internal storage" }?.node?.path
                ?: VPath.of("local", "/storage/emulated/0")
            var ok = 0
            for (i in items) if (runCatching { graph.bins.releaseToBin(i, internal) }.getOrNull() != null) ok++
            toast(
                if (ok == items.size) "Moved $ok to Internal storage's bin"
                else "Moved $ok to Internal storage's bin, ${items.size - ok} couldn't be",
            )
        }
    }

    /** The Locker [path] is in, for the delete question's own settings. */
    fun lockerVaultOf(path: VPath): dev.niccc2007.filet.locker.LockerVault? = graph.lockers.of(path)

    /** The delete question's Remember my choice, kept in the Locker's own record. */
    fun rememberLockerDelete(path: VPath, forGood: Boolean) {
        val v = graph.lockers.of(path) ?: return
        val w = if (forGood) dev.niccc2007.filet.locker.LockerMeta.WhenDeleting.FOR_GOOD else dev.niccc2007.filet.locker.LockerMeta.WhenDeleting.TO_BIN
        v.record.change { it.withWhenDeleting(w) }
    }

    /** Puts back what the last delete moved to the bin: the Undo on its message. */
    fun undoBin() {
        val u = _state.value.binUndo ?: return
        _state.update { it.copy(binUndo = null) }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Said when one could not be put back, in the Bin page's words. Bug identified here: a
            // failed Undo was swallowed, and the file just did not come back.
            var failed = 0
            var why: String? = null
            for (i in u.items) {
                runCatching { graph.bins.restore(i, dev.niccc2007.filet.vfs.provider.CollisionChoice.KEEP_BOTH) ?: error("it could not be put back") }
                    .onFailure { failed++; if (why == null) why = (it as? dev.niccc2007.filet.vfs.VfsException.AccessDenied)?.cause?.message ?: it.message }
            }
            val ok = u.items.size - failed
            if (failed == 0) toast("Put back " + if (ok == 1) "1 item" else "$ok items")
            else toast(if (ok == 0) "Couldn't restore: ${why ?: "it could not be put back"}" else "Restored $ok, $failed couldn't be put back")
            refreshPanes()
        }
    }

    fun dropBinUndo() = _state.update { it.copy(binUndo = null) }

    /** The bin, for its page and Home's card. */
    val bins: dev.niccc2007.filet.bin.Bins get() = graph.bins

    /**
     * The drives whose bins the Bin page reads: every drive top that has held something, Lockers
     * left out (each Locker's bin is its own page).
     */
    fun binTops(): List<VPath> = graph.prefs.binTops()
        .mapNotNull { runCatching { VPath.parse(it) }.getOrNull() }
        .filterNot { dev.niccc2007.filet.locker.LockerPaths.isPrivate(it) }

    /** A drive's name on a bin row's tag and the drive bar: the name it has everywhere else. */
    fun binDriveName(top: String): String {
        val t = runCatching { VPath.parse(top) }.getOrNull() ?: return top
        val known = _state.value.volumes.firstOrNull { it.node.path == t }?.label
        // An app's own bin in Android/data or obb goes by the app's name.
        if (t.scheme == "local" && dev.niccc2007.filet.vfs.elevated.ClosedFolders.isUnder(t.path)) {
            return runCatching {
                graph.app.packageManager.getApplicationLabel(graph.app.packageManager.getApplicationInfo(t.name, 0)).toString()
            }.getOrDefault(t.name)
        }
        return when {
            known == "Internal storage" -> "Internal"
            known != null -> known
            else -> dev.niccc2007.filet.bin.Bins.driveWords(t).let { if (it == "Internal storage") "Internal" else it }
        }
    }

    /** The folder a bin row came from, under its drive. */
    fun binFolderWords(i: dev.niccc2007.filet.bin.BinItem): String = dev.niccc2007.filet.bin.BinRules.folderWords(i)

    /** Puts [items] back where they were, taking [clash] where a name is taken. */
    fun restoreFromBin(items: List<dev.niccc2007.filet.bin.BinItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            // An Activity job, as every move is: its progress, Stop, and its line in the history.
            val id = graph.ledger.start(
                "Restoring ${items.size} from the bin",
                cancel = coroutineContext[kotlinx.coroutines.Job],
                kind = dev.niccc2007.filet.jobs.JobKind.MOVE,
                from = "Bin",
                to = items.first().original.let { VPath.parse(it).parent?.toString().orEmpty() },
                totalItems = items.size,
            )
            var ok = 0
            var failed = 0
            var skipped = 0
            var why: String? = null
            val back = ArrayList<Pair<String, Boolean>>()
            // A name taken where an item was is asked about as a copy's is (`clash/ClashGate`).
            val clashes = dev.niccc2007.filet.ops.Clashes.asking(dev.niccc2007.filet.clash.ClashGate).apply {
                job = id; count = items.size; doing = "Restoring"; source = "Bin"
            }
            try {
                for ((n, i) in items.withIndex()) {
                    graph.ledger.checkpoint(id)
                    graph.ledger.progress(id, n / items.size.toFloat(), i.name, doneItems = n)
                    runCatching { graph.bins.restore(i, binClash(i, id, clashes, items)) }
                        .onSuccess { if (it != null) { ok++; back += it.toString() to i.isDir } else skipped++ }
                        .onFailure { failed++; if (why == null) why = it.message }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                graph.ledger.cancel(id)
                refreshPanes()
                throw e
            }
            back.firstOrNull()?.let { (path, _) ->
                graph.ledger.landed(id, VPath.parse(path).parent?.toString().orEmpty(), back)
            }
            val skips = if (skipped > 0) ", $skipped skipped" else ""
            val words = when {
                failed == 0 -> "Restored $ok$skips"
                ok == 0 -> "Couldn't restore: ${why ?: "it could not be put back"}"
                else -> "Restored $ok, $failed couldn't be put back$skips"
            }
            if (ok == 0 && failed > 0) graph.ledger.fail(id, words) else graph.ledger.finish(id, words)
            toast(words)
            refreshPanes()
        }
    }

    /** What to do with [i]'s name if it is taken where it was: Keep both when it isn't, else asked. */
    private suspend fun binClash(
        i: dev.niccc2007.filet.bin.BinItem,
        job: Long,
        clashes: dev.niccc2007.filet.ops.Clashes,
        all: List<dev.niccc2007.filet.bin.BinItem>,
    ): dev.niccc2007.filet.vfs.provider.CollisionChoice {
        val keep = dev.niccc2007.filet.vfs.provider.CollisionChoice.KEEP_BOTH
        if (!graph.bins.clashes(i)) return keep
        val parent = VPath.parse(i.original).parent ?: return keep
        val item = binClashItem(i) ?: return keep
        return clashes.decide(item, job, dev.niccc2007.filet.jobs.JobKind.MOVE, parent, null, beforeAsk = {
            graph.ledger.waiting(job, dev.niccc2007.filet.ops.Clashes.ASKING)
        }) {
            all.filter { it.archive == null && VPath.parse(it.original).parent == parent }.mapNotNull { binClashItem(it) }
        }
    }

    private suspend fun binClashItem(i: dev.niccc2007.filet.bin.BinItem): dev.niccc2007.filet.ops.ClashItem? {
        if (i.archive != null) return null
        val from = runCatching { vfs.stat(dev.niccc2007.filet.bin.Bins.filesDir(VPath.parse(i.top)).child(i.id)) }.getOrNull() ?: return null
        val there = runCatching { vfs.stat(VPath.parse(i.original)) }.getOrNull() ?: return null
        return dev.niccc2007.filet.ops.ClashItem(from, there, dev.niccc2007.filet.ops.ClashRules.same(vfs, from, there))
    }

    /** Deletes [items] from the bin for good: Empty bin, and the pill's Delete for good. */
    fun emptyBin(items: List<dev.niccc2007.filet.bin.BinItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val id = graph.ledger.start(
                "Emptying ${items.size} from the bin",
                cancel = coroutineContext[kotlinx.coroutines.Job],
                kind = dev.niccc2007.filet.jobs.JobKind.DELETE,
                from = "Bin",
                totalItems = items.size,
            )
            var done = 0
            try {
                for ((n, i) in items.withIndex()) {
                    graph.ledger.checkpoint(id)
                    graph.ledger.progress(id, n / items.size.toFloat(), i.name, doneItems = n)
                    runCatching { graph.bins.purge(i) }.onSuccess { done++ }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                graph.ledger.cancel(id)
                throw e
            }
            val words = if (done == items.size) "Deleted $done for good" else "Deleted $done for good, ${items.size - done} couldn't be"
            graph.ledger.finish(id, words)
            toast(words)
        }
    }

    /**
     * A tap on a bin row: a file opens to look at, from the bin, without going into Opened or the
     * index's use counts. A folder is restored to be opened.
     */
    fun openFromBin(i: dev.niccc2007.filet.bin.BinItem, pane: PaneController) {
        if (i.isDir) {
            toast("Restore the folder to open it.")
            return
        }
        viewModelScope.launch {
            val held = dev.niccc2007.filet.bin.Bins.filesDir(VPath.parse(i.top)).child(i.id)
            val node = withContext(Dispatchers.IO) { runCatching { graph.vfs.stat(held) }.getOrNull() }
            if (node == null) { toast("That item is no longer in the bin."); return@launch }
            openWithRegistered(node, pane = pane)
        }
    }

    /** Where it was: the folder an item came from, or the nearest one above it that is still there. */
    fun revealBinOrigin(i: dev.niccc2007.filet.bin.BinItem, pane: PaneController) {
        viewModelScope.launch {
            val from = VPath.parse(i.archive ?: i.original).parent ?: return@launch
            val there = withContext(Dispatchers.IO) {
                generateSequence(from) { it.parent }.firstOrNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull()?.isDir == true }
            } ?: return@launch
            if (there != from) toast("Its folder is gone. Restore makes it again.")
            pane.jumpTo(there)
        }
    }

    /** The item Home's Bin card was tapped on: the Bin page scrolls to it once, then forgets it. */
    private var binAt: String? = null

    /** A row on Home's Bin card: the Bin page, at that item. */
    fun openBinAt(i: dev.niccc2007.filet.bin.BinItem, pane: PaneController) {
        binAt = i.id
        openPage(Page(PaneKind.BIN, "Bin"), pane)
    }

    /** The item the Bin page should open at, once. */
    fun takeBinAt(): String? = binAt.also { binAt = null }

    /** The bin's own settings, from its page's empty state. */
    fun openBinSettings(pane: PaneController) {
        dev.niccc2007.filet.settings.SettingsJump.request(dev.niccc2007.filet.data.Prefs.K_BIN_KEEP)
        openPage(Page(PaneKind.SETTINGS, SpecialPanes.Pinned.SETTINGS.label), pane)
    }

    private fun deleteItems(items: List<VNode>, forGood: Boolean = false, toBin: Set<VPath>? = null) {
        creditUse(items.firstOrNull()?.path?.parent)
        // The selection goes the moment the delete is confirmed, as a copy's does: the job is in
        // Activity from here. Bug identified here: it was cleared only once the whole delete returned,
        // so on a network drive the bar sat over the items for as long as the job ran, and stayed
        // for good when it failed. Only a pane holding these items: another tab's selection is its own.
        val going = items.mapTo(HashSet()) { it.path }
        _tabs.value.forEach { t -> if (t.state.value.selected.any { it in going }) t.clearSelection() }
        // And the rows leave with it; what fails comes back when the job ends (PaneController.leave).
        _tabs.value.forEach { it.leave(going) }
        // With the job's own line ("to the bin: start, stat, plan, moves"), where a slow delete waited.
        dev.niccc2007.filet.log.FiletLog.i("delete") { "confirmed ${items.size}${if (forGood) " for good" else ""}" }
        viewModelScope.launch {
            val r = try {
                graph.ops.delete(items.map { it.path }, forGood, toBin)
            } catch (e: Throwable) {
                // Stopped part way: whatever went is gone from the next listing, read now.
                _tabs.value.forEach { it.settle(going, emptySet()) }
                refreshPanes()
                throw e
            }
            val kept = r.failed.mapTo(HashSet()) { it.first }
            _tabs.value.forEach { it.settle(going, going - kept) }
            if (r.binned.isNotEmpty()) {
                val bytes = r.binned.sumOf { it.bytes }
                val say = graph.prefs.binSayHolds.value && bytes >= dev.niccc2007.filet.bin.BinRules.SAY_FROM
                _state.update {
                    it.copy(binUndo = BinUndo(r.binned, dev.niccc2007.filet.bin.BinRules.movedWords(r.binned.size), if (say) DeleteWords.holds(humanSize(bytes)) else null))
                }
            }
            // Off every disk map at once, so the bars move with the delete. See DiskMap.removed.
            val failed = r.failed.map { it.first }.toSet()
            diskMaps.removed(items.filter { it.path !in failed })
            // A delete that all went to the bin is said by its Undo message, not a second toast.
            if (r.binned.size == r.succeeded && r.ok && r.denial == null) {
                refreshPanes()
            } else {
                reportAndRefresh(r.succeeded, r.failed, "deleted", r.denial, dev.niccc2007.filet.jobs.JobKind.DELETE)
            }
        }
    }

    /**
     * @param follow the file is open in a viewer: the viewer moves to the new name with it.
     */
    fun rename(target: VPath, newName: String, follow: Boolean = false) {
        if (newName.isBlank() || newName == target.name) return
        creditUse(target.parent)
        viewModelScope.launch {
            runAction(
                dev.niccc2007.filet.vfs.FileAction.RENAME,
                target,
                onDone = {
                    // A rename is the old row leaving and a new one arriving. Holding the new
                    // name at the bottom is what keeps it findable when the name it was given
                    // sorts it somewhere else entirely.
                    target.parent?.child(newName.trim())?.let { renamed ->
                        _tabs.value.forEach { p -> p.noteGone(target); p.noteArrived(listOf(renamed)) }
                        if (follow) followRename(target, renamed)
                        graph.playlists.follow(mapOf(target to renamed))
                    }
                    toast("Renamed"); refreshPanes()
                },
            ) { graph.vfs.rename(target, newName.trim()) }
        }
    }

    /**
     * The viewer open on [from] is on [to] now: same screen, the file under its new name, and in
     * a run the run's entry for it renamed too, so a swipe away and back finds it.
     */
    private fun followRename(from: VPath, to: VPath) {
        viewModelScope.launch {
            val node = withContext(Dispatchers.IO) { runCatching { graph.vfs.stat(to) }.getOrNull() } ?: return@launch
            val r = _openRequest.value ?: return@launch
            if (r.node.path != from) return@launch
            _openRequest.value = r.copy(node = node, run = r.run?.renamed(from, node))
        }
    }

    fun createFolder(name: String, side: Side = _state.value.focused) {
        // `target`, not `cwd`. In a tree the highlighted folder is the one being worked in
        // and it is usually not the one in the path bar - see `PaneState.active`. A
        // highlight that did not also decide where things land would be decoration, and
        // worse than no highlight at all.
        val dest = paneFor(side)?.state?.value?.target ?: return
        if (name.isBlank()) return
        creditUse(dest)
        viewModelScope.launch {
            val made = dest.child(name.trim())
            runAction(
                dev.niccc2007.filet.vfs.FileAction.CREATE_DIR,
                dest,
                onDone = { paneFor(side)?.let { it.noteArrived(listOf(made)); it.revealNew(made) }; toast("Folder created"); refreshPanes() },
            ) { graph.vfs.create(made, isDir = true) }
        }
    }

    fun createFile(name: String, side: Side = _state.value.focused) {
        val dest = paneFor(side)?.state?.value?.target ?: return
        if (name.isBlank()) return
        creditUse(dest)
        viewModelScope.launch {
            val made = dest.child(name.trim())
            runAction(
                dev.niccc2007.filet.vfs.FileAction.CREATE_FILE,
                dest,
                onDone = { paneFor(side)?.let { it.noteArrived(listOf(made)); it.revealNew(made) }; toast("File created"); refreshPanes() },
            ) { graph.vfs.create(made, isDir = false) }
        }
    }

    /**
     * @param typed the name, without its extension.
     * @param suffix the extension, which is the caller's and not the format's. A 7z named
     *   `.mcaddon` is still a 7z - see `ArchiveNaming`.
     * @param format which container to write.
     */
    fun compressSelection(
        typed: String,
        format: ArchiveFormat,
        suffix: String = format.suffix,
        options: ArchiveOptions = ArchiveOptions.NONE,
        deleteOriginals: Boolean = false,
    ) {
        val items = compressItems()
        if (items.isEmpty()) return
        // `target`, not `cwd`. With tree view on a pane's `cwd` stays at the volume root and
        // only `active` moves as somebody opens branches - so `cwd` is not "where the user is",
        // and reading it here put the result at the top of the storage instead of in the folder
        // they were looking at. See `PaneState.target`.
        val dest = compressDestination() ?: return
        compressing = null
        // The work is captured; the selection is done with. Bug identified here: it stayed up,
        // with its bar, while the archive was already being made in Activity, as Extract's did.
        compressFrom?.clearSelection()
        compressFrom = null
        // Said before any work starts, because the work may finish in a tenth of a second or
        // run for a minute and the reader cannot tell which in advance. The job row is where
        // the progress is; this is the pointer to it.
        toast("Added archive creation to the activity list")
        viewModelScope.launch {
            val existing = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    graph.vfs.list(dest).map { it.name }.toHashSet()
                }
            }.getOrDefault(HashSet())
            val name = ArchiveNaming.fileName(typed, suffix) { it in existing }
            val r = graph.ops.compress(
                // A 7z is built in a real file first: a Locker one in Filet's private cache.
                items, dest.child(name), format, { graph.files.scratchPath(it, items.firstOrNull()?.path) }, options,
                deleteOriginals,
            )
            // Blanked whatever happened. The array exists so it can be wiped, and a password
            // left in the heap after a failed compress is the same password left after a
            // successful one.
            options.clearPassword()
            reportAndRefresh(
                r.succeeded, r.failed, "compressed into $name" + (r.note?.let { ", $it" } ?: ""), r.denial,
                dev.niccc2007.filet.jobs.JobKind.COMPRESS,
            )
        }
    }

    /**
     * Roughly how much the current selection weighs.
     *
     * Only the top level, deliberately: it feeds the split-size check, which needs an order of
     * magnitude rather than an exact figure, and walking a selection of folders to get an exact
     * one would make opening the Compress dialog a job of its own.
     */
    fun selectionBytes(): Long = compressItems().sumOf { if (it.isDir) folderBytes(it) ?: 0L else it.size.coerceAtLeast(0L) }

    /**
     * Name and size for everything selected, for the output-size estimate.
     *
     * A folder gives its figure from the size engine when that figure is complete, and -1
     * otherwise: the estimator says "at least" when it cannot measure something, and a folder
     * counted as zero bytes would turn an unknown into a confident wrong answer.
     *
     * Bug identified here: every folder reported -1, so compressing a folder always estimated
     * "at least" the size of the loose files beside it, however well its size was known.
     */
    fun selectionSizes(): List<Pair<String, Long>> = compressItems().map { it.name to if (it.isDir) folderBytes(it) ?: -1L else it.size }

    /** A folder's bytes when the size engine has every folder beneath it read; null otherwise. */
    private fun folderBytes(node: VNode): Long? = runCatching { graph.sizes.engine.known(node.path) }.getOrNull()

    /** Every format Compress offers, in the order the table declares them. */
    val archiveFormats: List<ArchiveFormat> get() = Archives.creatable

    // ── extraction: plan first, then run exactly that ──

    /**
     * What the pending extraction will do, or null when none is pending.
     *
     * Held here rather than in the sheet so that adjusting an option re-plans through the same
     * code the extractor will walk. A sheet that kept its own copy and edited it would be a
     * second implementation of the decision, which is the thing this whole design avoids.
     */
    private val _extractPlan = MutableStateFlow<PendingExtract?>(null)
    val extractPlan: StateFlow<PendingExtract?> = _extractPlan.asStateFlow()

    data class PendingExtract(
        val archiveRoot: VPath,
        val into: VPath,
        val label: String,
        val options: ExtractOptions,
        val plan: ExtractPlan,
        val busy: Boolean = false,
    )

    /** Open the preview. Nothing is written until it is confirmed. */
    fun extract(node: VNode, into: VPath? = null) {
        // `target`, not `cwd`. With tree view on a pane's `cwd` stays at the volume root and
        // only `active` moves as somebody opens branches - so `cwd` is not "where the user is",
        // and reading it here put the result at the top of the storage instead of in the folder
        // they were looking at. See `PaneState.target`.
        // A category has no folder to extract into, so it starts beside the archive - and still
        // follows the pane the moment somebody walks into a folder, as from anywhere else.
        val dest = into ?: focusedPane()?.state?.value?.target ?: node.path.parent ?: return
        viewModelScope.launch {
            // Bug identified here: an archive with no path on this phone - in the Locker, on a
            // share - was mounted by its own path read as a phone path, so Extract found nothing
            // in it. It is reached as opening it reaches it: see archiveHost.
            val root = if (node.path.scheme == ArchiveProvider.SCHEME) node.path
            else archiveHost(node)?.let(ArchiveProvider::mount) ?: run {
                toast("${node.name} is not on a drive Filet can read from.")
                return@launch
            }
            // Ask is where it starts: each taken name asked as a copy asks (`clash/ClashPrompt`).
            val options = ExtractOptions(ask = true)
            // An archive that cannot be read says why here, before a preview of nothing opens.
            val plan = try {
                graph.extractOps.plan(root, dest, node.name, options)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(dev.niccc2007.filet.ops.FileOperations.readable(e))
                return@launch
            }
            _extractPlan.value = PendingExtract(root, dest, node.name, options, plan)
            // Drawn into the pane that is about to receive them, and re-made whenever an
            // option changes - or the folder does - so the ghosts never describe a stale plan.
            // This is the only thing that makes it obvious a folder is about to gain forty
            // files, now that there is no pick tab and no second confirm.
            _pickPreview.value = ghostsOf(plan, node.name)
            // Only once an explicit destination was NOT given. "Extract to the other pane"
            // names its target and must not then follow this pane around.
            if (into == null) followFolderWhileExtracting(root, node.name)
        }
    }

    /**
     * Re-aim a running extraction at whatever folder is being looked at.
     *
     * ## Why "Extract here" and "Extract to" are one action now
     *
     * They were two menu items, and the only difference between them was where the extraction
     * pointed: here used the folder you were standing in, to opened a tab so you could go and
     * find another one. Two code paths, two previews, two sets of bugs - and the "to" half had
     * to invent a pick tab, a destination to carry, and a confirmation to end it.
     *
     * Once the ghosts follow the folder there is nothing left to separate them. Start the
     * extraction, and the folder you are looking at IS the destination: stay where you are and
     * it is "here", walk somewhere and it is "to". Nothing to choose up front, nothing to learn,
     * and one path that can be wrong in one place.
     *
     * Deliberately NOT cancelled when you leave the folder. Cancelling on a step away would
     * make the feature fragile in a way nothing else here is - a stray back-swipe would destroy
     * the setup - and it would force the destination to be decided before you are allowed to
     * look around, which is the thing the pick tab existed to work around.
     *
     * Re-planned on the FOLDER alone, so a refresh, a sort or a rename redraws from the plan in
     * hand while actually walking rebuilds it. `collectLatest` drops a plan still being built
     * when the folder moves again.
     */
    private fun followFolderWhileExtracting(root: VPath, label: String) {
        extractWatch?.cancel()
        extractWatch = viewModelScope.launch {
            _state
                .map { it.focused }
                .flatMapLatest { side -> paneFor(side)?.state ?: kotlinx.coroutines.flow.emptyFlow() }
                .map { it.target }
                .distinctUntilChanged()
                .collectLatest { dest ->
                    // A pane with no folder - mid-load, or a special pane - is not a
                    // destination. The extraction keeps the one it has rather than losing it.
                    if (dest == null) return@collectLatest
                    val current = _extractPlan.value ?: return@collectLatest
                    if (current.into == dest) return@collectLatest
                    // A failure here keeps the plan in hand; the archive was read once already.
                    val plan = runCatching { graph.extractOps.plan(root, dest, label, current.options) }
                        .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else return@collectLatest }
                    // Still the same extraction: a cancel or a commit between the two lines
                    // must not put a card back on screen.
                    if (_extractPlan.value == null) return@collectLatest
                    _extractPlan.value = current.copy(into = dest, plan = plan)
                    _pickPreview.value = ghostsOf(plan, label)
                }
        }
    }

    private var extractWatch: kotlinx.coroutines.Job? = null

    /** Extract into the other pane, which is what a two-pane file manager is for. */
    fun extractToOtherPane(node: VNode) {
        val here = _state.value.focused
        // The other pane's folder, which in tree view is its open branch rather than its root.
        val other = paneFor(if (here == Side.A) Side.B else Side.A)?.state?.value?.target ?: return
        extract(node, other)
    }

    /** Re-plan with changed options. The preview always shows the current answer. */
    fun adjustExtract(change: (ExtractOptions) -> ExtractOptions) {
        val current = _extractPlan.value ?: return
        val options = change(current.options)
        viewModelScope.launch {
            val plan = runCatching { graph.extractOps.plan(current.archiveRoot, current.into, current.label, options) }
                .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else return@launch }
            _extractPlan.value = current.copy(options = options, plan = plan)
            // The ghosts follow the options. Lifting a wrapper changes what lands in this
            // folder, and a preview that kept the old answer would be the one thing on screen
            // disagreeing with the plan about to run.
            if (_pickPreview.value != null) _pickPreview.value = ghostsOf(plan, current.label)
        }
    }

    fun cancelExtract() {
        extractWatch?.cancel()
        extractWatch = null
        _extractPlan.value = null
        _pickPreview.value = null
    }

    /** Carry out exactly the plan on screen. */
    fun confirmExtract() {
        val asked = _extractPlan.value ?: return
        if (asked.busy) return
        viewModelScope.launch {
            // Out of the Locker asks first. Declined, the preview stays up as it was, still
            // following the pane.
            if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(asked.archiveRoot)) {
                // In the archive's own Locker, whose rules the ask follows.
                val from = dev.niccc2007.filet.locker.LockerPaths.idIn(asked.archiveRoot.toString()) ?: dev.niccc2007.filet.locker.LockerPaths.MAIN
                val archive = VNode(dev.niccc2007.filet.locker.LockerPaths.rootOf(from).child(asked.label), isDir = false, size = -1, mtime = 0)
                if (!leaving.allow(dev.niccc2007.filet.locker.LockerLeave.Way.EXTRACT, listOf(archive), asked.into)) return@launch
            }
            val pending = _extractPlan.value?.takeUnless { it.busy } ?: return@launch
            _extractPlan.value = pending.copy(busy = true)
            creditUse(pending.into)
            // Pinned from here on. The destination is whatever is on screen at the moment Extract
            // is pressed, and it must not move under a running extraction.
            extractWatch?.cancel()
            extractWatch = null
            val r = graph.extractOps.run(pending.archiveRoot, pending.into, pending.plan, pending.label)
            _extractPlan.value = null
            _pickPreview.value = null
            reportAndRefresh(r.succeeded, r.failed, "extracted", r.denial, dev.niccc2007.filet.jobs.JobKind.EXTRACT)
        }
    }

    /**
     * True when the selection is exactly one archive Filet can read.
     *
     * Asked by the menu builder rather than decided in it: "is this an archive" is one answer
     * and `Archives.canList` is where it lives, so a format added to the table shows its
     * extract rows without anybody editing a menu.
     */
    // -- picking, when another app asked for a file --

    /**
     * Non-null while Filet is running as somebody else's file picker.
     *
     * A plain property rather than a flow: it is set once before the first composition and
     * never changes, because the request came in on the Intent that started the activity.
     * Everything that reads it is asking "am I a picker right now", which is a fact about the
     * activity rather than a piece of state that moves.
     */
    var pickRequest: dev.niccc2007.filet.pick.PickRequest? = null
        set(value) {
            // Set again by every recomposition of the picker's screen; only a new one starts the name over.
            if (field == value) return
            field = value
            _pickName.value = value?.name.orEmpty()
        }

    val picking: Boolean get() = pickRequest != null

    /**
     * Whether this browser's tabs are its own rather than the app's saved session.
     *
     * Set by the picker activity, which is a second browser in a second process-local view
     * model, reading and writing the same preferences as the one the user left open.
     *
     * Bug identified here: it restored the saved tab list, so opening the picker resumed
     * somebody's browsing session inside a modal chooser - and then wrote its own walking back
     * over that list. Picking a photo through the categories left the browser sitting on the
     * Photos tab afterwards, with the tab they had actually been using closed. Two browsers
     * sharing one saved session is not a session.
     *
     * It also started in the wrong place. The restore aims at a volume root, which for an
     * image pick is a folder of folders; Home has the categories on it, and Photos is most of
     * the answer already.
     *
     * So a picker reads nothing and writes nothing: one tab, opened on Home, discarded with
     * the activity.
     */
    var ownTabs: Boolean = false

    /** The asking app's name, for the notice strip. Null when the caller could not be named. */
    var pickCaller: String? = null

    /** Hand the selection back to the app that asked. Set by the picker activity. */
    var onPickConfirm: (() -> Unit)? = null

    /** The folder chosen, or the file to save into, when the app that asked wants a place. */
    var onPickPlace: ((VPath) -> Unit)? = null

    /** Give up and return a cancel. Set by the picker activity. */
    var onPickCancel: (() -> Unit)? = null

    /** What the picker would hand over: the focused pane's selection, files and folders both. */
    /**
     * What an external picker hands back. See [_pickChosen] for why this is not a pane's
     * selection: the report form's own attachment pick comes through here, and choosing a photo
     * from the Photos tab put it in a list this never read.
     */
    fun pickSelection(): List<VNode> = _pickChosen.value

    /**
     * Whether Install should be offered for what is selected.
     *
     * One file, and it names itself as an app package. See BundleRoute: the extension is the
     * right test here because the platform installer reads the real contents and refuses
     * anything that is not a package, so a wrong guess costs a refusal rather than a bad
     * install - while NOT offering install on a correctly named bundle is the fault that
     * shipped.
     */
    fun selectionIsInstallable(): Boolean {
        val items = focusedPane()?.selectedNodes() ?: return false
        val one = items.singleOrNull() ?: return false
        return !one.isDir && dev.niccc2007.filet.apk.BundleRoute.installable(one.name)
    }

    /** Install whatever single package is selected. Routes bundles through the session installer. */
    fun installSelection() {
        val one = focusedPane()?.selectedNodes()?.singleOrNull() ?: return
        installApk(one)
    }

    fun selectionIsArchive(): Boolean {
        val items = focusedPane()?.selectedNodes() ?: return false
        // Any part of a split set, `.001` included, extracts the whole set: opensByName, or part
        // 1's bytes once the folder has been read (PartLooks).
        return items.size == 1 && !items[0].isDir &&
            (PartLooks.of(items[0])?.archive ?: Archives.opensByName(items[0].name))
    }

    /**
     * The split set [node] is a part of, judged by part 1's bytes: what the listing published
     * (PartLooks), else read now. Null for a file that is not part-shaped or not on this device.
     */
    suspend fun partVerdictOf(node: VNode): dev.niccc2007.filet.vfs.provider.PartVerdict? {
        PartLooks.of(node)?.let { return it }
        if (node.isDir || !dev.niccc2007.filet.vfs.provider.PartSets.mayBePart(node.name, bare = true)) return null
        val os = graph.vfs.osPath(node.path) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching { dev.niccc2007.filet.vfs.provider.PartPaths.verdict(os) }.getOrNull()
        }
    }

    // ── split archive tools: Merge, Split, Check (archive tools mock §3-§8) ──

    /**
     * Merge, Split and Check for [nodes] when they are one archive on this device; null otherwise.
     * From what the listing already judged (PartLooks), so a menu draws without a disk read; a
     * part not judged yet falls back on its name, and the sheet checks again before anything runs.
     */
    fun archiveToolsFor(nodes: List<VNode>): ArchiveTools? {
        val one = archiveStandIn(nodes) ?: return null
        if (one.path.scheme != dev.niccc2007.filet.vfs.provider.LocalProvider.SCHEME) return null
        PartLooks.of(one)?.let { v ->
            if (!v.archive) return null
            return ArchiveTools(set = true, mergeBlocked = v.refusal("merged"), splitBlocked = v.refusal("split"), rar = v.isRar)
        }
        dev.niccc2007.filet.vfs.provider.PartSets.refFor(one.name)?.let { ref ->
            val rar = ref.style == dev.niccc2007.filet.vfs.provider.PartStyle.RAR_PART ||
                ref.style == dev.niccc2007.filet.vfs.provider.PartStyle.RAR_OLD
            return ArchiveTools(set = true, mergeBlocked = if (rar) dev.niccc2007.filet.vfs.provider.SplitTools.refusal(true, emptyList(), "merged") else null, rar = rar)
        }
        if (!Archives.opensByName(one.name)) return null
        // Bug identified here: an app file is a zip, so it was offered Split, which leaves parts that
        // neither install nor open as an app.
        return ArchiveTools(set = false, canSplit = one.extension.lowercase() !in NOT_CUT)
    }

    /**
     * The one file [nodes] stand for as an archive: the one file selected, or, when every file
     * selected is a part of one split set in one folder, a part of that set ([SetSelection]).
     */
    private fun archiveStandIn(nodes: List<VNode>): VNode? {
        nodes.singleOrNull()?.let { return it.takeIf { n -> !n.isDir } }
        if (nodes.isEmpty() || nodes.any { it.isDir } || nodes.map { it.path.parent }.distinct().size != 1) return null
        val at = SetSelection.standIn(
            nodes.map { n ->
                val verdict = PartLooks.of(n)
                val ref = dev.niccc2007.filet.vfs.provider.PartSets.refFor(n.name)
                SetSelection.Part(
                    n.name,
                    verdict?.setName ?: ref?.setName,
                    (verdict?.style ?: ref?.style) == dev.niccc2007.filet.vfs.provider.PartStyle.ZIP_VOLUMES,
                )
            },
        ) ?: return null
        return nodes[at]
    }

    /** The one archive file selected (or the set its selected parts are), on this device, as its OS path, with the pane it was selected in. */
    private fun selectedArchiveFile(): Pair<PaneController, String>? {
        val pane = focusedPane() ?: return null
        val one = archiveStandIn(pane.selectedNodes()) ?: return null
        val os = graph.vfs.osPath(one.path) ?: return null
        return pane to os
    }

    /** Merge parts: the sheet for the selected part's set, after its parts are counted again. */
    fun askMergeParts() {
        val (pane, file) = selectedArchiveFile() ?: return
        viewModelScope.launch {
            val set = withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.PartPaths.setOf(file) }
            if (set == null) {
                toast("${dev.niccc2007.filet.vfs.provider.PartPaths.nameOf(file)} is not part of a split archive.")
                return@launch
            }
            set.refusal("merged")?.let { toast(it); return@launch }
            pane.clearSelection()
            openMerge(set)
        }
    }

    private suspend fun openMerge(set: dev.niccc2007.filet.vfs.provider.SplitSet) {
        val free = withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.PartPaths.freeName(set.dirPath, set.archiveName) }
        val base = Archives.baseName(free)
        _dialog.update {
            Dialog.ArchiveTool(ArchiveSheet.Merge(set, localPathOf(set.dirPath), base))
        }
    }

    /** Split into parts: the sheet for the selected archive, or the set it is a part of. */
    fun askSplitParts() {
        val (pane, file) = selectedArchiveFile() ?: return
        viewModelScope.launch {
            val set = withContext(Dispatchers.IO) { dev.niccc2007.filet.vfs.provider.PartPaths.setOf(file) }
            set?.refusal("split")?.let { toast(it); return@launch }
            val total = withContext(Dispatchers.IO) {
                set?.totalBytes ?: runCatching { graph.vfs.stat(localPathOf(file))?.size }.getOrNull() ?: 0L
            }
            pane.clearSelection()
            val dir = set?.dirPath ?: dev.niccc2007.filet.vfs.provider.PartPaths.folderOf(file) ?: return@launch
            _dialog.update {
                Dialog.ArchiveTool(
                    ArchiveSheet.Split(file, set, total, localPathOf(dir), SplitPick.presetFor(total, set?.partBytes)),
                )
            }
        }
    }

    /** Check the selected archive as an Activity job; its report opens when it ends. */
    fun checkSelectedArchive() {
        val (pane, file) = selectedArchiveFile() ?: return
        pane.clearSelection()
        checkArchive(file)
    }

    private fun checkArchive(file: String) {
        toast("Added the check to the activity list")
        graph.scope.launch {
            val done = graph.partOps.check(file) ?: return@launch
            val (_, report) = done
            withContext(Dispatchers.Main) {
                // Its damaged files are tagged at once in any pane showing the archive.
                for (p in _tabs.value) p.state.value.cwd?.let { PartLooks.tagArchive(it) }
                _dialog.update { Dialog.ArchiveTool(ArchiveSheet.Report(report, reportSub(file, report))) }
            }
        }
    }

    private fun reportSub(file: String, report: dev.niccc2007.filet.vfs.provider.CheckReport): String {
        val parts = PartLooks.of(localPathOf(file))?.takeIf { it.archive }?.let { it.parts.size + it.missing.size }
        return if (parts != null && parts > 1) "${report.archiveName} · $parts parts" else report.archiveName
    }

    /** A finished Check's report again, from its Activity row. */
    fun showCheckReport(job: dev.niccc2007.filet.jobs.Job) {
        val report = dev.niccc2007.filet.ops.CheckReports.load(job.id)
        if (report == null) {
            toast("This check's report is no longer kept. Check the archive again to see it.")
            return
        }
        _dialog.update { Dialog.ArchiveTool(ArchiveSheet.Report(report, report.archiveName)) }
    }

    /** Merge, from the sheet. */
    fun runMerge(set: dev.niccc2007.filet.vfs.provider.SplitSet, into: String, deleteParts: Boolean) {
        _dialog.update { null }
        toast("Added the merge to the activity list")
        val name = dev.niccc2007.filet.vfs.provider.PartPaths.nameOf(into)
        graph.scope.launch {
            val r = graph.partOps.merge(set, into, deleteParts)
            withContext(Dispatchers.Main) {
                if (r.error != null) toast("$name: ${r.error}") else ended(dev.niccc2007.filet.jobs.JobKind.PARTS, false, "Merged into $name")
                refreshPanes()
            }
        }
    }

    /** Split, from the sheet. */
    fun runSplit(source: String, partBytes: Long, intoDir: String, deleteOriginal: Boolean) {
        _dialog.update { null }
        toast("Added the split to the activity list")
        graph.scope.launch {
            val r = graph.partOps.split(source, partBytes, intoDir, deleteOriginal)
            withContext(Dispatchers.Main) {
                if (r.error != null) toast("${dev.niccc2007.filet.vfs.provider.PartPaths.nameOf(source)}: ${r.error}") else ended(dev.niccc2007.filet.jobs.JobKind.PARTS, false, "Split into ${r.made.size} parts")
                refreshPanes()
            }
        }
    }

    /**
     * A sheet's Change: it closes for Filet's folder pick and opens again with [draft], everything
     * chosen in it kept and the result going to the folder picked. As Compress's Change does.
     */
    fun changeArchiveToolPlace(draft: ArchiveSheet) {
        val from = when (draft) {
            is ArchiveSheet.Merge -> draft.into
            is ArchiveSheet.Split -> draft.into
            is ArchiveSheet.Report -> return
        }
        _dialog.update { null }
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = if (draft is ArchiveSheet.Merge) "Choose where the merged archive goes" else "Choose where the parts go",
                want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                start = from,
                verb = "save",
                subject = if (draft is ArchiveSheet.Merge) draft.set.archiveName else dev.niccc2007.filet.vfs.provider.PartPaths.nameOf((draft as ArchiveSheet.Split).source),
            ),
        ) { r ->
            val picked = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            val blocked = picked?.let { writeBlockReason(it) }
                ?: picked?.takeIf { osPathOf(it) == null }?.let { "Merged and split archives are written on this device. Pick a folder here." }
            if (blocked != null) toast(blocked)
            val into = if (picked != null && blocked == null) picked else from
            _dialog.update {
                Dialog.ArchiveTool(
                    when (draft) {
                        is ArchiveSheet.Merge -> draft.copy(into = into)
                        is ArchiveSheet.Split -> draft.copy(into = into)
                        is ArchiveSheet.Report -> draft
                    },
                )
            }
        }
    }

    /** Merge, from the note above a split archive's listing. */
    fun mergeFromNote(set: dev.niccc2007.filet.vfs.provider.SplitSet) {
        set.refusal("merged")?.let { toast(it); return }
        viewModelScope.launch { openMerge(set) }
    }

    /**
     * The whole split set the archive [cwd] is inside is read from, for the Merge note and the
     * path bar's pill; null when it is one file or has a part missing (that set has a warning).
     */
    suspend fun splitSetAt(cwd: VPath): dev.niccc2007.filet.vfs.provider.SplitSet? {
        if (cwd.scheme != dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME) return null
        val host = runCatching { dev.niccc2007.filet.vfs.provider.ArchiveProvider.split(cwd).first }.getOrNull() ?: return null
        if (!dev.niccc2007.filet.vfs.provider.PartSets.mayBePart(dev.niccc2007.filet.vfs.provider.PartPaths.nameOf(host), bare = true)) return null
        return withContext(Dispatchers.IO) {
            runCatching { dev.niccc2007.filet.vfs.provider.PartPaths.setOf(host) }.getOrNull()
        }?.takeIf { it.missing.isEmpty() }
    }

    /** Folded: the Merge note is the path bar's pill, for every split archive, until the pill is tapped. */
    val splitNoteFolded: StateFlow<Boolean> get() = graph.prefs.splitNoteFolded

    fun setSplitNoteFolded(on: Boolean) = graph.prefs.setSplitNoteFolded(on)

    /**
     * A folder as words for a sheet's Saves to: "Download › Backups". The one wording for Compress,
     * Merge and Split, so a place reads the same in every dialogue that writes something new.
     */
    fun placeWords(dest: VPath): String {
        val (top, drive) = linkTop(dest)
        val under = if (top.contains(dest)) dest.segments.drop(top.segments.size) else dest.segments
        val primary = dest.scheme == "local" && top.path.startsWith("/storage/emulated/")
        return CompressForm.placeWords(under, drive, primary)
    }

    private fun localPathOf(os: String): VPath =
        VPath(dev.niccc2007.filet.vfs.provider.LocalProvider.SCHEME, os)

    /**
     * A change inside a split set that was made in a merged copy instead: every pane inside one
     * of the old parts moves to the same place in the merged archive, which is where the change is.
     */
    private fun followMerge(parts: List<String>, into: String) {
        val old = parts.mapTo(HashSet()) { dev.niccc2007.filet.vfs.provider.PartPaths.slashed(it) }
        val mount = dev.niccc2007.filet.vfs.provider.ArchiveProvider.mount(into)
        for (p in _tabs.value) {
            val cwd = p.state.value.cwd ?: continue
            if (cwd.scheme != dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME) continue
            val (host, inner) = runCatching { dev.niccc2007.filet.vfs.provider.ArchiveProvider.split(cwd) }.getOrNull() ?: continue
            if (dev.niccc2007.filet.vfs.provider.PartPaths.slashed(host) !in old) continue
            // walking: the same place, in the archive that now stands for the parts.
            p.navigateTo(VPath.of(mount.scheme, mount.path + inner))
        }
        toast("Changed in ${dev.niccc2007.filet.vfs.provider.PartPaths.nameOf(into)}, merged from the parts")
    }

    /** The note a place wants shown above its listing: a damaged archive read anyway. */
    fun noticeFor(path: VPath): String? = graph.vfs.notice(path)

    /** True when there is a second pane on screen to extract into. */
    fun isSplit(): Boolean = _state.value.split != SplitMode.OFF

    /**
     * The two destinations, from a selection rather than from a node.
     *
     * Two, not three. "Extract to..." is gone: it opened a pick tab so a folder could be
     * chosen, and the ghosts follow the folder now, so starting the extraction and walking
     * somewhere does the same job with no tab, no second confirm and no second code path. See
     * `followFolderWhileExtracting`. The other pane stays, because that one names a
     * destination that is NOT where you are standing and cannot be reached by walking without
     * losing your place.
     */
    // Bug identified here: the selection outlived Extract, so its bar stayed up and the extract
    // card opened underneath it. The archive is already captured; the selection is done with.
    fun extractSelection() = withSelection { items -> focusedPane()?.clearSelection(); extract(items[0]) }

    fun extractSelectionToOtherPane() = withSelection { items -> focusedPane()?.clearSelection(); extractToOtherPane(items[0]) }

    /**
     * A plan's top-level items as ghosts.
     *
     * One function, because there is now one Extract. It was shared by "Extract to" and
     * "Extract here" so the two previews could not drift; those are one action now, and this
     * is still the single place a plan becomes ghosts - so the drawing and the extractor
     * cannot describe different operations, which is the failure the plan/extractor split
     * exists to prevent.
     */
    private fun ghostsOf(
        plan: ExtractPlan,
        archiveName: String,
    ): dev.niccc2007.filet.pick.PickPreview {
        // Only what lands in THIS folder. The deeper entries are inside those, and listing
        // every file of a thousand-entry archive would bury the folder it is drawn into.
        val top = plan.items.filter { !it.path.trimEnd('/').contains('/') }
        val ghosts = top.take(dev.niccc2007.filet.pick.PickPreview.SHOWN).map {
            dev.niccc2007.filet.pick.PickPreview.Ghost(
                name = it.path.trimEnd('/').substringAfterLast('/'),
                isDir = it.isDir,
                note = when {
                    it.collides != null -> "already here"
                    it.added -> "new folder"
                    else -> ""
                },
                invented = it.added,
            )
        }
        val clashes = plan.collisions.size
        return dev.niccc2007.filet.pick.PickPreview(
            title = "Extract $archiveName here",
            detail = buildString {
                append(dev.niccc2007.filet.browser.plural(plan.entryCount, "entry", "entries"))
                if (plan.needsBytes > 0) {
                    append("  ·  ")
                    append(dev.niccc2007.filet.browser.humanSize(plan.needsBytes))
                }
                if (clashes > 0) {
                    append("  ·  ")
                    append(dev.niccc2007.filet.browser.plural(clashes, "name clash", "name clashes"))
                }
            },
            entries = ghosts,
            extra = (top.size - ghosts.size).coerceAtLeast(0),
            blocked = if (!plan.fits) {
                "Not enough room: needs " + dev.niccc2007.filet.browser.humanSize(plan.needsBytes) +
                    ", " + dev.niccc2007.filet.browser.humanSize(plan.freeBytes) + " free"
            } else {
                null
            },
        )
    }

    // -- picking, when Filet asks itself --

    /**
     * A pick in progress inside Filet: what was asked for, who hears the answer, and which tab
     * to go back to.
     *
     * It runs in a tab of its own, opened at the start folder and closed when the pick ends, so
     * the browser - thumbnails, sort, search, tree - is the picker. A separate tab is what keeps
     * cancel clean: the pane the pick was started from is never navigated, so whatever it was
     * showing (Home, Settings, a half-scrolled folder) is exactly as it was afterwards, with
     * nothing to remember and replay.
     */
    class LivePick(
        val spec: dev.niccc2007.filet.pick.PickSpec,
        val onResult: (dev.niccc2007.filet.pick.PickResult) -> Unit,
        val pane: PaneController,
        val returnTo: Int,
        /**
         * The tab showing when the pick started, and the side it was on. The side is kept
         * because the focus can be in the other pane by the time the pick ends, and returning
         * by the focus wrote the old tab into whichever pane was focused then.
         */
        val returnPane: PaneController? = null,
        val returnSide: Side = Side.A,
        /**
         * What the caller's operation would produce in a given folder, or null for a pick with
         * nothing to show.
         *
         * Supplied by the caller because only the caller knows: an extract has a plan, a save
         * has a filename. See `PickPreview`.
         */
        val preview: (suspend (dev.niccc2007.filet.vfs.VPath) -> dev.niccc2007.filet.pick.PickPreview?)? = null,
        /** Started while a visible pane showed the Locker, so its tab does not lock it. */
        val fromLocker: Boolean = false,
        /** The Lockers on screen when the pick started, which its tab kept open. */
        val lockersAtStart: Set<String> = emptySet(),
    )

    private val _inAppPick = MutableStateFlow<LivePick?>(null)
    val inAppPick: StateFlow<LivePick?> = _inAppPick.asStateFlow()

    /**
     * What has been chosen for the live pick, wherever it was chosen from.
     *
     * ## Why the pick keeps its own list instead of reading a pane's selection
     *
     * Bug identified here: the confirm read `live.pane.selectedNodes()` - the selection of the
     * ONE pane the pick happened to start in. Every other surface in the app has its own idea of
     * what is selected, or no idea at all, so choosing a photo anywhere but that pane's folder
     * listing put the file nowhere the confirm would look. On the Photos tab a tap did not even
     * register: the card never highlighted, and "Use these" answered "Select a picture first"
     * about a picture that had just been tapped.
     *
     * A pick is not a property of a pane. It is a question the app is being asked, and it should
     * be answerable from anywhere the file can be seen - the folder list, a category, the gallery,
     * search results, Home. So the chosen set lives with the pick, every surface writes to this
     * one list, and the confirm reads the same list it was written into.
     *
     * Holds [VNode]s rather than paths because the filter needs to ask what a node IS - its
     * extension, its size - to decide whether it qualifies, and a path alone cannot answer that
     * without another stat.
     */
    private val _pickChosen = MutableStateFlow<List<dev.niccc2007.filet.vfs.VNode>>(emptyList())
    val pickChosen: StateFlow<List<dev.niccc2007.filet.vfs.VNode>> = _pickChosen.asStateFlow()

    /**
     * Whether the pick card is rolled up out of the way.
     *
     * On the pick, not on a pane, for the same reason as [_pickChosen]: walking into another tab
     * must not expand a card somebody deliberately folded away, and must not fold away one they
     * left open. Reset whenever a pick starts, because a card that remembered being minimised
     * from a previous pick would open with the question already hidden.
     */
    private val _pickMinimised = MutableStateFlow(false)
    val pickMinimised: StateFlow<Boolean> = _pickMinimised.asStateFlow()

    fun setPickMinimised(value: Boolean) { _pickMinimised.value = value }

    /**
     * The name a save pick will write, as it is typed on the card. On the pick for the same
     * reason as [_pickChosen]; reset when a pick starts, to the name its caller offered.
     */
    private val _pickName = MutableStateFlow("")
    val pickName: StateFlow<String> = _pickName.asStateFlow()

    fun setPickName(value: String) { _pickName.value = value }

    /** Whether something is at [path] now. For the save card's "Replace", asked of the folder itself. */
    suspend fun exists(path: VPath): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        runCatching { graph.vfs.stat(path) != null }.getOrDefault(false)
    }

    /** Whether this exact file is in the pick's chosen list, for a row or card to light up. */
    fun isPickChosen(path: dev.niccc2007.filet.vfs.VPath): Boolean =
        _pickChosen.value.any { it.path == path }

    /**
     * The preview standing between the confirm and the commit, or null.
     *
     * Held here rather than inside [LivePick] so the pane can draw its ghosts without
     * recomposing on every other part of the pick, and so a second confirm press commits
     * rather than rebuilding what is already on screen.
     */
    private val _pickPreview = MutableStateFlow<dev.niccc2007.filet.pick.PickPreview?>(null)
    val pickPreview: StateFlow<dev.niccc2007.filet.pick.PickPreview?> = _pickPreview.asStateFlow()

    /** True while the preview is being built, so the button can say it is working. */
    private val _pickPreviewBusy = MutableStateFlow(false)
    val pickPreviewBusy: StateFlow<Boolean> = _pickPreviewBusy.asStateFlow()

    /** Drop the preview and go back to choosing, without ending the pick. */

    // ── carrying a setup to another phone ──

    /**
     * Non-null while the export chooser is up, carrying how much each section would hold.
     *
     * A flow of its own rather than a `Dialog` case: the counts are read from storage when
     * the chooser opens, and a value type compared for equality is the wrong home for them.
     */
    private val _exportPlan = MutableStateFlow<Map<SettingsTransfer.Section, Int>?>(null)
    val exportPlan: StateFlow<Map<SettingsTransfer.Section, Int>?> = _exportPlan.asStateFlow()

    /** The file being imported, already read and understood, before anything is applied. */
    data class ImportOffer(val from: String, val reading: SettingsTransfer.Reading.Ok)

    private val _importOffer = MutableStateFlow<ImportOffer?>(null)
    val importOffer: StateFlow<ImportOffer?> = _importOffer.asStateFlow()

    /** An imported file's app icon, differing from this phone's: asked about before switching. */
    private val _appIconOffer = MutableStateFlow<dev.niccc2007.filet.icons.AppIconSwitch.Choice?>(null)
    val appIconOffer: StateFlow<dev.niccc2007.filet.icons.AppIconSwitch.Choice?> = _appIconOffer.asStateFlow()

    /** Yes to "Also use this app icon?". */
    fun useImportedAppIcon() {
        val to = _appIconOffer.value ?: return
        _appIconOffer.value = null
        dev.niccc2007.filet.icons.AppIconSwitch.switchTo(graph.app, to)
    }

    /** No: the icon stays as it is. */
    fun keepAppIcon() {
        _appIconOffer.value = null
    }

    fun dismissTransfer() {
        _exportPlan.value = null
        _importOffer.value = null
    }

    /**
     * Count what there is to take, then offer the chooser.
     *
     * Counting first is what lets the chooser grey out a section that would carry nothing.
     * The counts are deliberately different units per section - preferences for the settings
     * groups, entries for the lists - because "3" under Bookmarks meaning three bookmarks is
     * what somebody expects, and a count of preference keys there would be meaningless.
     */
    fun openSettingsExport() {
        val counts = LinkedHashMap<SettingsTransfer.Section, Int>()
        for (section in SettingsTransfer.Section.entries) {
            counts[section] = when (section) {
                SettingsTransfer.Section.REMOTES -> graph.connections.all().size
                SettingsTransfer.Section.BOOKMARKS -> graph.bookmarks.items.value.size
                else -> graph.prefs.snapshot(section.keys).size
            }
        }
        _exportPlan.value = counts
    }

    /**
     * Write the file, into a folder picked in Filet itself.
     *
     * Filet's own picker rather than the system document creator: this is a file manager, so
     * choosing where a file goes is the thing it is for, and the system sheet would hand back
     * a `content://` write that bypasses the VFS every other write in the app goes through.
     */
    fun exportSettings(sections: Set<SettingsTransfer.Section>, withSecrets: Boolean) {
        _exportPlan.value = null
        pick(
            dev.niccc2007.filet.pick.PickSpec("Where to put the settings file", dev.niccc2007.filet.pick.PickSpec.Want.FOLDER, confirmLabel = "Save here"),
        ) pick@{ r ->
            val dest = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            viewModelScope.launch {
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US)
                    .format(java.util.Date())
                val name = SettingsTransfer.fileNameFor(stamp)
                val text = SettingsTransfer.build(
                    appVersion = dev.niccc2007.filet.BuildConfig.VERSION_NAME,
                    exportedAt = System.currentTimeMillis(),
                    sections = sections,
                    // The app icon is Android's to hold, not a preference: read it in.
                    values = graph.prefs.snapshot(SettingsTransfer.EXPORTED) +
                        (dev.niccc2007.filet.icons.AppIconSwitch.EXPORT_KEY to
                            dev.niccc2007.filet.icons.AppIconSwitch.current(graph.app).key),
                    remotes = if (SettingsTransfer.Section.REMOTES in sections) {
                        graph.connections.exportAll(withSecrets)
                    } else {
                        emptyList()
                    },
                    withSecrets = withSecrets,
                )
                val at = dest.child(name)
                val ok = runCatching {
                    withContext(Dispatchers.IO) {
                        graph.vfs.openWrite(at).useWhole { it.write(text.toByteArray()) }
                    }
                }.isSuccess
                if (!ok) {
                    toast("Could not write the settings file here.")
                    return@launch
                }
                // The unportable count is reported at the point of writing, not buried in the
                // file: a granted folder that will not survive the trip is something to know
                // now, while the other phone is still being set up.
                val stranded = SettingsTransfer.unportableCount(graph.prefs.getString("bookmarks"))
                toast(
                    if (stranded > 0) "Saved $name · $stranded granted folder(s) cannot travel"
                    else "Saved $name",
                )
                refreshPanes()
            }
        }
    }

    /** Pick a settings file and read it, without applying any of it yet. */
    fun openSettingsImport() {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Pick a settings file",
                dev.niccc2007.filet.pick.PickSpec.Want.FILE,
                dev.niccc2007.filet.pick.PickFilter.Extensions(setOf("json"), "a settings file (.json)"),
            ),
        ) pick@{ r ->
            val path = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            viewModelScope.launch {
                val text = runCatching {
                    withContext(Dispatchers.IO) {
                        graph.vfs.openRead(path).use { it.readBytes().decodeToString() }
                    }
                }.getOrNull()
                if (text == null) {
                    toast("Could not read that file.")
                    return@launch
                }
                when (val reading = SettingsTransfer.read(text)) {
                    is SettingsTransfer.Reading.Refused -> toast(reading.why)
                    is SettingsTransfer.Reading.Ok ->
                        _importOffer.value = ImportOffer(path.name, reading)
                }
            }
        }
    }

    /**
     * Apply the chosen sections.
     *
     * Preferences are written straight into the store rather than through each typed setter,
     * because there is no setter for half of these keys. The flows built from the old values are
     * then re-read (`Prefs.reload`), along with the stores that cache a list of their own, so
     * the theme, the layout and the openers change where they stand. Before that re-read existed
     * this ended in "restart Filet for the look and layout".
     */
    fun importSettings(sections: Set<SettingsTransfer.Section>) {
        val offer = _importOffer.value ?: return
        _importOffer.value = null
        viewModelScope.launch {
            var keys = 0
            var remotes = 0
            for (section in sections) {
                if (section == SettingsTransfer.Section.REMOTES) {
                    remotes = graph.connections.importAll(offer.reading.remotes())
                    continue
                }
                val values = offer.reading.valuesOf(section)
                // The app icon is never written to the store: it is asked about once the rest is in.
                val icon = values[dev.niccc2007.filet.icons.AppIconSwitch.EXPORT_KEY] as? String
                dev.niccc2007.filet.icons.AppIconSwitch.Choice.of(icon)
                    ?.takeIf { it != dev.niccc2007.filet.icons.AppIconSwitch.current(graph.app) }
                    ?.let { _appIconOffer.value = it }
                keys += graph.prefs.restore(values - dev.niccc2007.filet.icons.AppIconSwitch.EXPORT_KEY)
                // The stores that cache their list have to be told. A preference written
                // underneath a `MutableStateFlow` is a value nothing is watching.
                when (section) {
                    SettingsTransfer.Section.BOOKMARKS -> graph.bookmarks.reload()
                    SettingsTransfer.Section.OPENERS -> graph.registry.reload()
                    else -> Unit
                }
            }
            graph.prefs.reload()
            val parts = buildList {
                if (keys > 0) add("$keys setting(s)")
                if (remotes > 0) add("$remotes network drive(s)")
            }
            refreshPanes()
            toast(if (parts.isEmpty()) "Nothing to import." else "Imported " + parts.joinToString(" and "))
        }
    }

    /**
     * Open `filet.json` in Filet's own editor, writing it first if it does not exist yet.
     *
     * Saving it is the whole of applying it: `ConfigSync` hears the file change and applies it
     * where it stands, and says what it skipped and on which line.
     */
    fun editSettingsFile() {
        viewModelScope.launch {
            graph.configSync.ensureSettingsFile()
            val path = VPath.of("local", graph.configSync.settingsPath())
            val node = runCatching { graph.vfs.stat(path) }.getOrNull()
            if (node == null) {
                toast("Could not write filet.json.")
                return@launch
            }
            openWith(node, HandlerId.TEXT, remember = false)
        }
    }


    /**
     * The one way Filet picks a file or a folder for itself. See `PickSpec`.
     *
     * [onResult] is called exactly once, with `Picked` or `Cancelled`, so a caller holding a
     * spinner always hears back. The old dialogue never reported a cancel, which left the cover
     * art buttons disabled after backing out of the chooser.
     */
    fun pick(
        spec: dev.niccc2007.filet.pick.PickSpec,
        preview: (suspend (dev.niccc2007.filet.vfs.VPath) -> dev.niccc2007.filet.pick.PickPreview?)? = null,
        onResult: (dev.niccc2007.filet.pick.PickResult) -> Unit,
    ) {
        // A second pick replaces a live one, and the first caller is told it ended.
        if (_inAppPick.value != null) finishPick(dev.niccc2007.filet.pick.PickResult.Cancelled)
        // Null opens the tab on Home, which every pick does unless its operation belongs to a
        // place; see PickSpec.startIn.
        val start = spec.startIn()
        val s = _state.value
        val returnSide = if (s.split == SplitMode.OFF) Side.A else s.focused
        val returnTo = if (returnSide == Side.A) s.activeA else s.activeB
        val returnPane = paneFor(returnSide)
        val added = runCatching { addTab(start, atEnd = true) }
        dev.niccc2007.filet.log.FiletLog.i(
            "pick",
            "addTab returned ${added.getOrNull()} of ${_tabs.value.size} tabs" +
                (added.exceptionOrNull()?.let { ", THREW " + it } ?: ""),
        )
        val pane = added.getOrNull()?.let { _tabs.value.getOrNull(it) }
        if (pane == null) {
            dev.niccc2007.filet.log.FiletLog.w("pick", "no pane for the pick tab; giving up")
            onResult(dev.niccc2007.filet.pick.PickResult.Cancelled)
            return
        }
        _pickPreview.value = null
        _pickChosen.value = emptyList()
        pickAnchor = null
        _pickMinimised.value = false
        _pickName.value = spec.name
        val shownNow = lockersShown()
        _inAppPick.value = LivePick(
            spec, onResult, pane, returnTo, preview = preview, fromLocker = shownNow.isNotEmpty(), lockersAtStart = shownNow,
            returnPane = returnPane, returnSide = returnSide,
        )
        watchPickFolder(pane, spec, preview)
        // Logged because this subsystem has been hard to diagnose from the outside: the
        // symptom of every fault in it is "a tab opened and nothing else happened", which is
        // the same sentence whether the pick never started, started and was replaced, or
        // started and was never drawn. These three lines tell them apart - see `PickNotice`,
        // which logs the drawing end.
        dev.niccc2007.filet.log.FiletLog.i(
            "pick",
            "started ${spec.want} \"${spec.title}\" at ${start?.path ?: "Home"}, tab ${_tabs.value.size - 1}, " +
                "returning to $returnTo",
        )
    }

    /**
     * Keep the ghosts showing what WOULD happen in the folder being looked at, as it changes.
     *
     * ## Why this follows the folder instead of being built once
     *
     * The ghosts used to be produced by the first of two confirm presses, for the folder you
     * were standing in at that moment, and then left alone. Walk somewhere else and the
     * preview stayed behind: the new folder showed nothing, the old folder's ghosts were still
     * the ones on file, and committing extracted into the folder you had walked TO. One
     * decision described in one place and taken in another.
     *
     * So the preview is a function of where you are, recomputed whenever that changes. There
     * is then nothing for a second press to confirm, which is what let the extra step go - and
     * nowhere for the two halves to disagree, because the ghosts and the destination are now
     * the same fact read twice.
     *
     * Rebuilt on the FOLDER, not on the listing: `distinctUntilChanged` over the destination
     * alone means a refresh, a sort, a selection or a rename redraws the ghosts from the
     * existing preview rather than rebuilding it, while actually walking somewhere does
     * rebuild. `collectLatest` drops a build still running when the folder moves again, so
     * flicking through folders costs the last one rather than all of them.
     *
     * The job dies with the pick: it is cancelled in `finishPick`, so a cancelled or committed
     * pick leaves nothing running.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun watchPickFolder(
        pane: PaneController,
        spec: dev.niccc2007.filet.pick.PickSpec,
        preview: (suspend (dev.niccc2007.filet.vfs.VPath) -> dev.niccc2007.filet.pick.PickPreview?)?,
    ) {
        pickWatch?.cancel()
        if (preview == null) return
        pickWatch = viewModelScope.launch {
            // The pane in front, followed across tab switches: the destination is wherever the
            // card is, which is wherever one is looking (PickCard.shownIn).
            _state
                .map { paneFor(it.focused) ?: pane }
                .distinctUntilChanged { a, b -> a === b }
                .flatMapLatest { it.state }
                .map { spec.resultFor(it.cwd, emptyList(), it.active)?.paths?.firstOrNull() }
                .distinctUntilChanged()
                .collectLatest { where ->
                    if (where == null) {
                        _pickPreview.value = null
                        return@collectLatest
                    }
                    _pickPreviewBusy.value = true
                    val made = runCatching { preview(where) }.getOrNull()
                    _pickPreviewBusy.value = false
                    // Only if this pick is still the live one: a build that finishes after the
                    // pick ended must not put ghosts back on screen.
                    if (_inAppPick.value?.spec === spec) _pickPreview.value = made
                }
        }
    }

    private var pickWatch: kotlinx.coroutines.Job? = null

    /**
     * How a row draws while anything is being picked, or null when nothing is.
     *
     * One rule for both kinds of pick: Filet's own, and another app's through `PickActivity`.
     */
    fun pickRowState(node: VNode): dev.niccc2007.filet.pick.PickSpec.RowState? = activePickSpec()?.rowState(node)

    internal fun activePickSpec(): dev.niccc2007.filet.pick.PickSpec? =
        _inAppPick.value?.spec ?: pickRequest?.let { request ->
            dev.niccc2007.filet.pick.PickSpec(
                title = "",
                want = request.want,
                accept = dev.niccc2007.filet.pick.PickFilter.Request(request),
                name = request.name,
                saveExtension = request.saveExtension,
            )
        }

    /**
     * A tap on a file while a pick is live. True when the pick handled it, so it is not opened.
     *
     * A file that does not qualify says why instead of doing nothing; one that does is taken at
     * once for a single in-app pick, and selected otherwise so the bar's Use button confirms.
     */
    /**
     * A folder into a pick for files and folders, or out of it if it was in. Reached by a hold or
     * the folder's icon - see [PickRoute] - and by a tap on a folder already picked; never by the
     * tap that walks into it.
     */
    private fun pickFolder(node: VNode) {
        val spec = activePickSpec() ?: return
        if (spec.want != dev.niccc2007.filet.pick.PickSpec.Want.ITEMS) return
        _pickChosen.update { spec.chosenAfter(it, node) }
        pickAnchor = node.path
    }

    fun pickTap(node: VNode): Boolean {
        val spec = activePickSpec() ?: return false
        if (node.isDir) return false
        when (spec.rowState(node)) {
            dev.niccc2007.filet.pick.PickSpec.RowState.DIMMED -> toast(spec.refusal(node))
            dev.niccc2007.filet.pick.PickSpec.RowState.ACCEPTED -> {
                // Into the PICK's list, not a pane's selection - see [_pickChosen]. Public
                // because the surfaces that can show a file are not all panes: a category, the
                // gallery and Home all reach a file the pick would accept, and each of them
                // used to open it instead, because this was private and they could not ask.
                // One tap ends a single in-app pick: the caller asked for one file and has it,
                // so there is nothing left to confirm. An external one still needs its confirm,
                // because the result goes back through the Activity.
                if (spec.want == dev.niccc2007.filet.pick.PickSpec.Want.SAVE) {
                    // A save takes the NAME of a file tapped, as a desktop save dialogue does;
                    // the card then says "Replace" so nothing is saved over unannounced.
                    _pickName.value = node.name
                } else if (_inAppPick.value != null && spec.want == dev.niccc2007.filet.pick.PickSpec.Want.FILE) {
                    finishPick(dev.niccc2007.filet.pick.PickResult.Picked(listOf(node.path)))
                } else {
                    _pickChosen.update { spec.chosenAfter(it, node) }
                    // Out as well as in, as the browser's own anchor moves on a deselect.
                    pickAnchor = node.path
                }
            }
            dev.niccc2007.filet.pick.PickSpec.RowState.FOLDER -> return false
        }
        return true
    }

    /**
     * The last file a pick took or let go of deliberately, which a hold further along extends a
     * range from. On the pick and not on a pane because most taps that fill a pick arrive through
     * [pickTap] from surfaces that are not the pane - see [PickPort].
     */
    private var pickAnchor: VPath? = null

    /**
     * A range, a slide, Select all or Invert during a pick: [add] taken where the pick accepts
     * them, [remove] dropped. A pick for one file, a folder or a save name has no range, so it
     * takes [target] as a tap would, if anything.
     */
    private fun pickRun(add: List<VNode>, remove: Set<VPath>, target: VNode?) {
        val spec = activePickSpec() ?: return
        if (spec.want != dev.niccc2007.filet.pick.PickSpec.Want.FILES && spec.want != dev.niccc2007.filet.pick.PickSpec.Want.ITEMS) {
            if (target != null && !target.isDir && !isPickChosen(target.path)) pickTap(target)
            return
        }
        _pickChosen.update {
            PickRun.after(it, add, remove) { n -> spec.selectable(n) }
        }
        if (target != null) pickAnchor = target.path
    }

    /**
     * The pick as a pane sees it. A function rather than a property: a pane is made during
     * construction, before a property declared below it would be initialised, and every member
     * this reads is read at the moment of the gesture.
     */
    private fun pickPort(): PickPort = object : PickPort {
        override fun live() = pickingAnything
        override fun chosen() = _pickChosen.value.mapTo(HashSet()) { it.path }
        override fun anchor() = pickAnchor
        override fun takesFolders() = activePickSpec()?.want == dev.niccc2007.filet.pick.PickSpec.Want.ITEMS
        override fun take(node: VNode) { if (node.isDir) pickFolder(node) else pickTap(node) }
        override fun run(add: List<VNode>, remove: Set<VPath>, target: VNode?) = pickRun(add, remove, target)
    }

    /** True while any pick is live, for the chrome that changes while one is. */
    val pickingAnything: Boolean get() = picking || _inAppPick.value != null

    /**
     * The notice strip's confirm and the selection bar's Use button.
     *
     * TWO presses when the caller offers a preview, and that is the point of it. The first
     * builds what the operation would produce and shows it in the destination's own listing;
     * the second commits. A folder pick used to end on one press, with the tab closing and the
     * work happening somewhere the reader was no longer looking - so nothing ever said what
     * was about to appear. See `PickPreview`.
     */
    fun confirmPicking() {
        val live = _inAppPick.value
        val spec = activePickSpec() ?: return
        if (live == null && !spec.want.isPlace) {
            onPickConfirm?.invoke()
            return
        }
        // `active` as well as `cwd`: in tree view `cwd` is the volume root and the folder being
        // looked at is the open branch. See PickSpec.folderOf. The pane in front, whichever tab
        // it is: the card is drawn there and nowhere else (PickCard.shownIn).
        val here = (focusedPane() ?: live?.pane ?: return).state.value
        val result = spec.resultFor(here.cwd, _pickChosen.value, here.active, _pickName.value)
        if (result == null) {
            toast(
                when (spec.want) {
                    dev.niccc2007.filet.pick.PickSpec.Want.SAVE ->
                        dev.niccc2007.filet.pick.PickName.problem(_pickName.value) ?: "Open a folder first"
                    dev.niccc2007.filet.pick.PickSpec.Want.FOLDER -> "Open a folder first"
                    dev.niccc2007.filet.pick.PickSpec.Want.FILE,
                    dev.niccc2007.filet.pick.PickSpec.Want.FILES -> "Select ${spec.accept.what} first"
                    dev.niccc2007.filet.pick.PickSpec.Want.ITEMS -> "Hold a file or folder to select it first"
                },
            )
            return
        }
        // A save into a folder that cannot take one is refused HERE, before the pick ends, so
        // the answer is to walk somewhere else rather than to start again.
        if (spec.want == dev.niccc2007.filet.pick.PickSpec.Want.SAVE) {
            writeBlockReason(result.first.parent)?.let { toast(it); return }
        }
        // Another app's: the answer goes back through its Activity, and a refusal there leaves the
        // pick open to walk somewhere else.
        if (live == null) {
            onPickPlace?.invoke(result.first)
            return
        }
        // ONE confirm, always.
        //
        // This used to be two: the first press built the preview and the second committed. It
        // was wrong in both directions. It asked twice for one decision, and - because the
        // destination was recomputed from the pane on the SECOND press while the ghosts had
        // been built for wherever you stood on the FIRST - browsing between the two presses
        // extracted into one folder while showing the contents of another. The ghosts are live
        // now (see `watchPickFolder`), so what is on screen is already the answer and there is
        // nothing left to confirm a second time.
        finishPick(result)
    }

    /** Opens the pick where the app that asked said to: [at], or the folder it is in when it is a file. */
    private fun openPickAt(pane: PaneController, at: VPath) {
        viewModelScope.launch {
            val node = withContext(Dispatchers.IO) { runCatching { graph.vfs.stat(at) }.getOrNull() } ?: return@launch
            (if (node.isDir) at else at.parent)?.let(pane::jumpTo)
        }
    }

    /** Cancel, from the notice or the back gesture. Nothing is applied. */
    fun cancelPicking() {
        if (_inAppPick.value != null) finishPick(dev.niccc2007.filet.pick.PickResult.Cancelled) else onPickCancel?.invoke()
    }

    private fun finishPick(result: dev.niccc2007.filet.pick.PickResult) {
        val live = _inAppPick.value ?: return
        pickWatch?.cancel()
        pickWatch = null
        _inAppPick.value = null
        _pickChosen.value = emptyList()
        pickAnchor = null
        _pickMinimised.value = false
        _pickName.value = ""
        _pickPreview.value = null
        _pickPreviewBusy.value = false
        // By identity, not by the index it was given: tabs can be closed or moved mid-pick.
        val idx = _tabs.value.indexOf(live.pane)
        if (idx >= 0) {
            closeTab(idx)
        } else {
            // Said out loud rather than shrugged off. A pick tab that outlives its pick is an
            // ordinary-looking tab nobody opened, and the only way anybody finds out is by
            // counting tabs - which is how two of them came to be sitting there.
            dev.niccc2007.filet.log.FiletLog.w("pick", "the pick tab was already gone; nothing closed")
        }
        // The tab it came from by identity, as the pick tab is, on the side it came from.
        val back = _tabs.value.indexOf(live.returnPane).takeIf { it >= 0 }
            ?: live.returnTo.coerceIn(0, _tabs.value.lastIndex.coerceAtLeast(0))
        focusSide(live.returnSide)
        focusTab(back)
        // A pick from inside the Locker kept it open while its tab was up. If the tab it
        // returns to no longer shows the Locker (closed or moved mid-pick), that return is the
        // leaving, and it locks here: the folder watch will not report it, since it already
        // counted the pick tab as "not shown" and a repeat of the same answer is not a change.
        if (live.fromLocker) {
            val backShows = _tabs.value.getOrNull(back)?.state?.value?.cwd
                ?.let { if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(it)) dev.niccc2007.filet.locker.LockerPaths.idOf(it) else null }
            val still = lockersShown() + listOfNotNull(backShows)
            val left = live.lockersAtStart - still
            lockersWereShown = lockersWereShown - left
            for (id in left) {
                val v = graph.lockers.of(id) ?: continue
                if (lockerLocksOn(v, dev.niccc2007.filet.locker.LockEvent.LEFT_FOLDER)) v.lock()
            }
        }
        // The selection the pick was started FROM goes too.
        //
        // Bug identified here: a pick is almost always started from a selected row, and the
        // selection was left behind when the pick ended. The pane it belongs to has re-listed
        // by then, so the set holds a path whose row is drawn from a fresh node - the row did
        // not look selected while the set said it was, and the next tap on it therefore
        // toggled it OFF, invisibly. Which presents exactly as reported: that one file cannot
        // be selected, while selecting a different file first makes it work.
        //
        // Cleared whatever the outcome. A cancelled pick means the operation is not happening,
        // and a confirmed one means it already has.
        _tabs.value.forEach { it.clearSelection() }
        live.onResult(result)
    }

    private inline fun withSelection(block: (List<VNode>) -> Unit) {
        val pane = focusedPane() ?: return
        val items = pane.selectedNodes()
        if (items.isEmpty()) return
        block(items)
    }

    /**
     * Say what happened, including WHY when something did not.
     *
     * The reason was always captured - every operation records `readable(throwable)` per failed
     * path - and then thrown away here, so a failure surfaced as "0 copied, 1 failed" with
     * nothing to act on. A count alone cannot be debugged by the person holding the phone, and it
     * cannot be reported usefully either.
     *
     * One reason, not a list: several files failing usually fail the same way, and a toast is not
     * a place for an error report. The path is named only when a single item failed, because with
     * forty of them the name of one is noise.
     */
    private fun reportAndRefresh(
        ok: Int,
        failures: List<Pair<dev.niccc2007.filet.vfs.VPath, String>>,
        verb: String,
        denial: dev.niccc2007.filet.vfs.Denial? = null,
        kind: dev.niccc2007.filet.jobs.JobKind,
    ) {
        val failed = failures.size
        val why = failures.firstOrNull()?.second
        // A refusal gets the dialogue instead of the toast. Both would be two messages about one
        // event, and the toast is the one that cannot say what to do about it.
        if (denial != null) showDenial(denial) else ended(
            kind,
            failed > 0,
            when {
                failed == 0 -> "$ok $verb"
                failed == 1 && why != null -> "${failures[0].first.name}: $why"
                why != null -> "$ok $verb, $failed failed - $why"
                else -> "$ok $verb, $failed failed"
            },
        )
        _tabs.value.forEach { it.clearSelection() }
        refreshPanes()
    }

    /**
     * The message that ends a job, if Settings > System > Activity lets this kind say so.
     *
     * The one door every finished message for a job goes through, so the Ends switches cannot be
     * forgotten by a call site: a message raised with plain [toast] after a job is one this page
     * does not control. A failure always shows - see `Notices.showsEnd`.
     */
    fun ended(kind: dev.niccc2007.filet.jobs.JobKind, failed: Boolean, message: String) {
        if (dev.niccc2007.filet.jobs.Notices.showsEnd(kind, failed, graph.prefs.notices.value)) messages.say(message, kind)
    }

    fun showDenial(d: dev.niccc2007.filet.vfs.Denial) = _state.update { it.copy(denied = d) }

    fun dismissDenial() = _state.update { it.copy(denied = null) }

    /**
     * Run one action the same way every other action runs.
     *
     * The single-target twin of `FileOperations.act`: ask what the backend allows before
     * touching anything, do the work off the caller's thread because a remote path is a socket,
     * and turn a refusal into a dialogue rather than an error string in a toast.
     *
     * Used by the actions that speak to the VFS directly - rename, new folder, new file - which
     * are exactly the ones that used to report a refusal as whatever the backend called it.
     */
    private suspend fun <T> runAction(
        action: dev.niccc2007.filet.vfs.FileAction,
        path: dev.niccc2007.filet.vfs.VPath,
        onDone: (T) -> Unit,
        work: suspend () -> T,
    ) {
        graph.vfs.permit(action, path)?.let { showDenial(it); return }
        val remote = graph.vfs.isRemote(path)
        runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { work() } }
            .onSuccess(onDone)
            .onFailure { t ->
                dev.niccc2007.filet.vfs.ActionGate.fromFailure(action, path, t, remote)
                    ?.let { showDenial(it); return }
                toast(dev.niccc2007.filet.ops.FileOperations.readable(t))
            }
    }

    /**
     * Something wrote to the filesystem: move the world on, then re-list what is on screen.
     *
     * **The bump comes first and that ordering is the fix.** It used to come last, so the two
     * visible panes re-listed at the OLD revision and were immediately behind again - and every
     * tab that was not on screen was never marked stale at all, which is exactly the reported symptom:
     * a file moved out of a folder stayed drawn in any other tab showing that folder, forever.
     * Now the bump marks every pane stale and each one re-reads as it becomes visible.
     */
    fun refreshPanes() {
        _state.update { it.copy(revision = it.revision + 1) }
        val s = _state.value
        // Never under a finger that is holding something.
        //
        // This is the path that actually cancelled the drag, and gating `freshenIfStale` alone
        // did not stop it: `relist()` is called straight from here and never consults the
        // freshness rule. A row's gesture is keyed on its path and survives recomposition, but
        // not the row leaving the composition - which is exactly what re-listing does to it.
        //
        // The revision above is still bumped, so every pane is marked stale and `endDrag`
        // freshens them the moment the finger lifts. Deferred, not dropped.
        //
        // It bites hardest on a network pane, which is where it was reported: a mounted share
        // arms the remote-write settle timer, so a re-list can land at any moment while the
        // other device is doing anything at all.
        if (s.drag != null) return

        // relist, not refresh: this runs right after something was written, and `refresh` is
        // the gesture that puts the sort back. Using it here would sort the new file away in
        // the same frame it was created.
        _tabs.value.getOrNull(s.activeA)?.relist()
        if (s.split != SplitMode.OFF) _tabs.value.getOrNull(s.activeB)?.relist()
    }

    /**
     * Re-read the panes on screen if the world has moved since they last listed.
     *
     * The "start pipeline" requirement. Called on tab switch, on split change and on resume -
     * anywhere a folder becomes visible. Costs nothing when nothing has changed.
     */
    fun freshenVisiblePanes() {
        val s = _state.value
        _tabs.value.getOrNull(s.activeA)?.freshenIfStale()
        if (s.split != SplitMode.OFF) _tabs.value.getOrNull(s.activeB)?.freshenIfStale()
    }

    /** Re-sort and re-filter every tab without touching disk, after a settings change. */

    // ── drag and drop ──

    fun beginDrag(items: List<VNode>, fromTab: Int) {
        if (items.isEmpty()) return
        _state.update { it.copy(drag = DragState(items, fromTab)) }
    }

    fun dragOver(target: DropTarget?) = _state.update { s ->
        val drag = s.drag ?: return@update s
        if (target == drag.over) return@update s
        s.copy(drag = drag.copy(over = target, drop = planFor(drag.items, target)))
    }

    /**
     * What a drop on [target] would do - the same rules a desktop file manager uses.
     *
     * - **Same volume moves, a different volume copies.** Dragging between two folders on the
     *   phone is a move; dragging onto an SD card or a network share is a copy, because
     *   silently relocating a file off the volume it lives on is how people lose things.
     * - A folder cannot be dropped into itself or into its own subtree.
     * - Dropping into the folder the items already live in is refused, not performed.
     *
     * Returns null when the pointer is over nothing droppable.
     */
    private fun planFor(items: List<VNode>, target: DropTarget?): DropPlan? {
        if (items.isEmpty()) return null
        val dest = when (target) {
            is DropTarget.Folder -> target.path
            // Dropping on a pane drops into the folder it is SHOWING, which with tree view
            // on is its open branch and not its volume root.
            is DropTarget.Pane -> _tabs.value.firstOrNull { it.id == target.paneId }?.state?.value?.target
            // Not a place: the basket only gathers (endDrag hands it over).
            is DropTarget.Basket -> null
            null -> null
        } ?: return null
        // A volume root's last segment is a number - "/storage/emulated/0" reads as "Move to
        // 0", which names nothing. Use the volume's own label when the destination IS a root.
        val label = _state.value.volumes.firstOrNull { it.node.path == dest }?.label
            ?: dest.name.ifEmpty { dest.scheme }

        val selfDrop = items.any { it.isDir && it.path.contains(dest) }
        if (selfDrop) return DropPlan(dest, label, move = true, refusal = "Cannot drop a folder into itself")
        // Said while hovering, not after the drop. A zip in the tree takes a drop as a folder does,
        // and a mounted archive refuses writes - so without this the copy started and failed.
        writeBlockReason(dest)?.let { return DropPlan(dest, label, move = false, refusal = it) }
        // Dropping onto the folder they came from is not a mistake to refuse - it is the
        // gesture for "give me another one of these". It used to answer "Already in X", which
        // is true and useless: it names what you can see and offers nothing.
        if (items.all { it.path.parent == dest }) {
            return DropPlan(dest, label, move = false, duplicate = true)
        }

        // "Same volume" is the scheme plus the volume root - /storage/emulated/0 and
        // /storage/XXXX-XXXX are both `local:` and a rename across them is not a rename.
        val move = items.all { sameVolume(it.path, dest) }
        return DropPlan(dest, label, move)
    }

    private fun sameVolume(a: VPath, b: VPath): Boolean {
        if (a.scheme != b.scheme) return false
        val roots = _state.value.volumes.map { it.node.path }
        val ra = roots.firstOrNull { it.contains(a) }
        val rb = roots.firstOrNull { it.contains(b) }
        // Unknown on either side: fall back to the scheme, which is the weaker but never-wrong
        // answer for providers that have no volume list at all.
        if (ra == null || rb == null) return true
        return ra == rb
    }

    /**
     * @param move null means "use the plan" - which is what a release does. A caller passes a
     *   value only to override it, e.g. a Copy here chosen from a drop menu.
     */
    fun endDrag(move: Boolean? = null) {
        val drag = _state.value.drag
        _state.update { it.copy(drag = null) }
        // A re-list that came due mid-drag was deferred rather than dropped - see
        // FolderFreshness - so the moment the finger lifts, let the panes catch up. A drop that
        // changes something bumps the revision again below and re-lists a second time, which is
        // one wasted listing in exchange for never tearing a list out from under a gesture.
        _tabs.value.forEach { it.freshenIfStale() }
        (drag?.over as? DropTarget.Basket)?.let { b -> addToBasket(b.root, drag.items); return }
        val plan = drag?.drop ?: return
        if (plan.refusal != null) { toast(plan.refusal); return }
        val paths = drag.items.map { it.path }

        // Its own question, not the move-or-copy one: there is nothing to choose between here,
        // only a yes. Moving something into the folder it is already in is a no-op.
        if (plan.duplicate) {
            _state.update {
                it.copy(
                    duplicateAsk = PendingDuplicate(
                        paths = paths,
                        label = drag.items.firstOrNull()?.name ?: plan.destLabel,
                        count = paths.size,
                    ),
                )
            }
            return
        }

        // An explicit override - a Copy chosen from a drop menu - skips the question, because it
        // has already been answered.
        if (move != null) { runDrop(paths, plan.dest, move) ; return }

        // A drop between panes ALWAYS asks.
        //
        // It used to be a setting with an "always do this" tick that stored the answer. Both
        // halves are gone together, deliberately: with the setting removed there would be
        // nowhere to undo a remembered choice, so a single tick would have silently made every
        // future drop a move - which is the one mistake in this app that destroys data.
        run {
            _state.update {
                it.copy(
                    dropAsk = PendingDrop(
                        paths = paths,
                        dest = plan.dest,
                        destLabel = plan.destLabel,
                        count = paths.size,
                        suggested = DragRules.suggested(plan.move),
                    ),
                )
            }
        }
    }

    /** Answer the prompt. Asked every time; nothing is remembered. */
    fun answerDrop(action: DropAction) {
        val pending = _state.value.dropAsk ?: return
        _state.update { it.copy(dropAsk = null) }
        runDrop(pending.paths, pending.dest, move = action == DropAction.MOVE)
    }

    fun cancelDrop() = _state.update { it.copy(dropAsk = null) }

    fun cancelDuplicate() = _state.update { it.copy(duplicateAsk = null) }

    /** Make a copy of each item beside itself. */
    fun confirmDuplicate() {
        val pending = _state.value.duplicateAsk ?: return
        _state.update { it.copy(duplicateAsk = null) }
        viewModelScope.launch {
            val r = graph.ops.duplicate(pending.paths)
            reportAndRefresh(r.succeeded, r.failed, "copied", r.denial, dev.niccc2007.filet.jobs.JobKind.COPY)
        }
    }

    private fun runDrop(paths: List<VPath>, dest: VPath, move: Boolean) {
        viewModelScope.launch {
            val way = if (move) dev.niccc2007.filet.locker.LockerLeave.Way.MOVE else dev.niccc2007.filet.locker.LockerLeave.Way.COPY
            if (!mayLeave(way, paths, dest)) return@launch
            val r = if (move) graph.ops.move(paths, dest) else graph.ops.copy(paths, dest)
            reportAndRefresh(r.succeeded, r.failed, if (move) "moved" else "copied", r.denial, if (move) dev.niccc2007.filet.jobs.JobKind.MOVE else dev.niccc2007.filet.jobs.JobKind.COPY)
        }
    }

    fun cancelDrag() = _state.update { it.copy(drag = null) }

    // ── chrome ──

    fun openSwitcher(open: Boolean) = _state.update { it.copy(switcherOpen = open) }
    /**
     * The Activity tab, in the focused pane - from the bar, the side bar, a job's notification,
     * and Index now.
     *
     * It was a bottom sheet from the bar and a tab from the side bar, two drawings of one ledger
     * with different rows: the sheet could not open a result or show a job's figures. See
     * `ActivityBody`.
     */
    fun openActivity() {
        openPage(Page(PaneKind.ACTIVITY, SpecialPanes.Pinned.ACTIVITY.label))
    }

    private val _activityFocus = MutableStateFlow<Long?>(null)

    /** A job Activity should open at, once, then hand back through [activityFocused]. */
    val activityFocus: StateFlow<Long?> = _activityFocus.asStateFlow()

    /** Activity, at one job: a started card was tapped. */
    fun openActivityAt(id: Long) {
        _activityFocus.value = id
        openActivity()
    }

    fun activityFocused() {
        _activityFocus.value = null
    }

    /** A finished job's result, opened: a folder in the pane, a file in whatever opens it. */
    fun openJobResult(raw: String) {
        val path = runCatching { dev.niccc2007.filet.vfs.VPath.parse(raw) }.getOrNull() ?: return
        viewModelScope.launch {
            val node = runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(path) } }.getOrNull()
            if (node == null) {
                toast("That is not there any more.")
                return@launch
            }
            if (node.isDir) focusedPane()?.jumpTo(path) else openNode(node)
        }
    }

    /**
     * A finished job's several results, shown together in the folder that holds them, every one
     * selected. Those no longer there are left out and counted; when none are, it says so.
     */
    fun showJobItems(raws: List<String>) {
        val paths = raws.mapNotNull { runCatching { dev.niccc2007.filet.vfs.VPath.parse(it) }.getOrNull() }
        val parent = paths.firstOrNull()?.parent ?: return
        val pane = focusedPane() ?: return
        viewModelScope.launch {
            val nodes = withContext(Dispatchers.IO) {
                paths.map { p -> async { runCatching { graph.vfs.stat(p) }.getOrNull() } }.awaitAll().filterNotNull()
            }
            if (nodes.isEmpty()) {
                toast("They are not there any more.")
                return@launch
            }
            pane.jumpTo(parent)
            pane.revealAll(nodes.filter { it.path.parent == parent })
            val gone = paths.size - nodes.size
            if (gone > 0) toast(if (gone == 1) "1 of them is not there any more." else "$gone of them are not there any more.")
        }
    }

    /** A finished job's result, shown in the folder that holds it. */
    fun showJobInFolder(raw: String) {
        val path = runCatching { dev.niccc2007.filet.vfs.VPath.parse(raw) }.getOrNull() ?: return
        viewModelScope.launch {
            val node = runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(path) } }.getOrNull()
            if (node == null) {
                toast("That is not there any more.")
                return@launch
            }
            revealInFolder(node)
        }
    }
    /** Every short message, as a card. See [dev.niccc2007.filet.jobs.MessageCards]. */
    val messages get() = graph.messages

    fun toast(msg: String?) {
        if (!msg.isNullOrBlank()) messages.say(msg)
    }

    /** Always a folder: this is the toolbar star, and it bookmarks where you are standing. */
    fun toggleBookmark(path: VPath) {
        graph.bookmarks.toggle(path, isDir = true)
        toast(if (graph.bookmarks.contains(path)) "Bookmarked" else "Bookmark removed")
    }


    // ── dialogs ──

    private val _dialog = MutableStateFlow<Dialog?>(null)
    val dialog: StateFlow<Dialog?> = _dialog.asStateFlow()

    fun dismissDialog() = _dialog.update { null }
    fun askNewFolder() = _dialog.update { Dialog.NewFolder }

    /**
     * Where a new folder or file would land, named, for the dialog to show.
     *
     * Only when it is NOT the folder in the path bar. Repeating the path bar back at
     * somebody is noise; saying "in thumb" when the bar reads /storage/emulated/0 is the
     * one case where the answer is not already on screen.
     */
    fun createTargetName(): String? {
        val pane = focusedPane()?.state?.value ?: return null
        val active = pane.active ?: return null
        return active.name.ifBlank { active.toString() }
    }
    fun askNewFile() = _dialog.update { Dialog.NewFile }

    /** The folder [createFolder] and [createFile] make things in. */
    fun createTarget(): VPath? = focusedPane()?.state?.value?.target

    /**
     * New inside › for the one folder held in Tree view: its fold opens, it becomes the folder
     * being worked in, and the dock's own New flow runs there. The selection is cleared first, so
     * New archive asks what goes in rather than compressing the held folder.
     */
    fun newInside(kind: NewInside) {
        val pane = focusedPane() ?: return
        val folder = pane.selectedNodes().singleOrNull()?.takeIf { it.isDir } ?: return
        pane.clearSelection()
        pane.standIn(folder.path)
        when (kind) {
            NewInside.FOLDER -> askNewFolder()
            NewInside.FILE -> askNewFile()
            NewInside.ARCHIVE -> askCompress()
        }
    }

    /** Whether Tree view is on where the focused pane is, for the rows that exist only there. */
    val treeViewOn: Boolean get() = views.at(focusedPane()?.state?.value?.cwd).tree
    fun askRename(node: VNode) = _dialog.update { Dialog.Rename(node) }

    /**
     * Rename the file open in a viewer, asked over the viewer. The viewer stays on the file under
     * its new name. It used to close first, so as not to go on showing, and saving to, a name
     * that was gone; [rename] now moves the open viewer to the new name instead.
     */
    fun renameOpen(node: VNode) = _dialog.update { Dialog.Rename(node, open = true) }

    /**
     * The file open in a viewer, copied or moved into a folder picked in Filet, done at once.
     *
     * From a viewer, Copy and Move used to load Filet's clipboard, which nothing under a viewer
     * shows: the press seemed to do nothing, and the paste was left for later, in a browser the
     * viewer covered. The pick parks the viewer, and the viewer comes back when it ends. The
     * folder's selection is left alone, as everything a viewer's menu does leaves it.
     *
     * @param onMoved the file is no longer where the viewer is: out of it, or on to the next one
     *   in a run.
     */
    fun copyOpenTo(node: VNode, move: Boolean, onMoved: () -> Unit = {}) = copyTo(listOf(node), move, onMoved)

    /**
     * [nodes] copied or moved into a folder picked in Filet, done at once: [copyOpenTo] for one
     * file, and a list's selection (a playlist's songs) for several, where there is no pane
     * selection for the clipboard to paste.
     */
    fun copyTo(nodes: List<VNode>, move: Boolean, onMoved: () -> Unit = {}) {
        if (nodes.isEmpty()) return
        val verb = if (move) "Move" else "Copy"
        val subject = nodes.singleOrNull()?.name ?: "${nodes.size} items"
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "$verb $subject to",
                dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "$verb here",
                verb = verb.lowercase(),
                subject = subject,
            ),
        ) pick@{ r ->
            val dest = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            writeBlockReason(dest)?.let {
                toast(it)
                return@pick
            }
            if (move && nodes.all { it.path.parent == dest }) {
                toast(if (nodes.size == 1) "${nodes[0].name} is already in that folder." else "They are already in that folder.")
                return@pick
            }
            creditUse(dest)
            viewModelScope.launch {
                val paths = nodes.map { it.path }
                val way = if (move) dev.niccc2007.filet.locker.LockerLeave.Way.MOVE else dev.niccc2007.filet.locker.LockerLeave.Way.COPY
                if (!leaving.allow(way, nodes, dest)) return@launch
                val done = if (move) graph.ops.move(paths, dest) else graph.ops.copy(paths, dest)
                val kind = if (move) dev.niccc2007.filet.jobs.JobKind.MOVE else dev.niccc2007.filet.jobs.JobKind.COPY
                val where = dest.name.ifEmpty { dest.path }
                val denial = done.denial
                when {
                    denial != null -> showDenial(denial)
                    done.failed.isNotEmpty() -> ended(kind, true, "${done.failed.first().first.name}: ${done.failed.first().second}")
                    else -> ended(kind, false, if (move) "Moved to $where" else "Copied to $where")
                }
                val landed = paths.mapNotNull { done.landed[it] }
                if (landed.isNotEmpty()) _tabs.value.forEach { p -> p.noteArrived(landed) }
                refreshPanes()
                if (move && done.succeeded > 0) onMoved()
            }
        }
    }
    /**
     * What New archive was given to compress when nothing was selected: the files and folders
     * picked for it, and the folder it was asked for in, where the archive goes. Null while the
     * selection is what compresses.
     */
    private data class Compressing(val items: List<VNode>, val into: VPath)
    private var compressing: Compressing? = null

    /**
     * The pane whose selection Compress was opened on, taken when it opens: its selection is
     * cleared the moment the archive is started. Null when New archive picked what goes in.
     */
    private var compressFrom: PaneController? = null

    /** What Compress acts on: what New archive picked, else the selection. */
    internal fun compressItems(): List<VNode> = compressing?.items ?: focusedPane()?.selectedNodes().orEmpty()

    /** Where Compress writes: the folder New archive was asked in or Change chose, else the selection's own. */
    internal fun compressDestination(): VPath? = compressing?.into ?: selectionFolder()

    /**
     * Where Compress writes, in words, for the dialogue's Saves to: "Download › Trips". From a
     * gallery or New files no folder is on screen, and the archive used to land unsaid.
     */
    fun compressPlace(): String = compressDestination()?.let(::placeWords) ?: "No folder"

    /**
     * Why Compress's "Delete original files after compression" cannot be ticked where the archive
     * is going now, or null when it can. See [dev.niccc2007.filet.ops.CompressCleanup.blocked].
     */
    fun compressDeleteBlock(): String? {
        val folder = compressDestination() ?: return "There is no folder to save the archive to."
        return dev.niccc2007.filet.ops.CompressCleanup.blocked(
            compressItems().map { it.path }, folder, graph.vfs.osPath(folder) != null,
        )
    }

    /**
     * Compress's Change: the dialogue closes for Filet's folder pick and opens again with [draft],
     * everything typed in it kept, and the archive going to the folder picked.
     *
     * The files are taken before the pick and held with the folder: a selection is the pane's,
     * and a pick runs in a tab of its own, so reading the selection again afterwards could find
     * another pane's or none.
     */
    fun changeCompressPlace(draft: CompressDraft) {
        val items = compressItems()
        if (items.isEmpty()) return
        val from = compressDestination()
        _dialog.update { null }
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = "Choose where the archive goes",
                want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                start = from,
                verb = "save",
                subject = dev.niccc2007.filet.vfs.provider.ArchiveNaming.fileName(draft.name, draft.suffix) { false },
            ),
        ) { r ->
            val picked = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            val blocked = picked?.let { writeBlockReason(it) }
            if (blocked != null) toast(blocked)
            val into = if (picked != null && blocked == null) picked else from
            if (into != null) compressing = Compressing(items, into)
            _dialog.update { Dialog.Compress(draft) }
        }
    }

    fun askCompress() {
        // Bug identified here: New archive in the + menu opened Compress with nothing selected,
        // and Compress acts on the selection, so the button did nothing at all. With nothing
        // selected it now asks what goes in first, through Filet's own picker, and the archive
        // is made in the folder New archive was tapped in.
        compressing = null
        compressFrom = null
        if (focusedPane()?.selectedNodes().isNullOrEmpty()) {
            val into = focusedPane()?.state?.value?.target
            if (into == null) {
                toast("Open a folder first: the new archive is made in it.")
                return
            }
            writeBlockReason(into)?.let { toast(it); return }
            pick(
                dev.niccc2007.filet.pick.PickSpec(
                    title = "Choose what goes into the new archive",
                    want = dev.niccc2007.filet.pick.PickSpec.Want.ITEMS,
                    confirmLabel = "Use these",
                    verb = "put in",
                    subject = "a new archive",
                    // Where New archive was pressed: what goes into an archive is usually
                    // beside where it is made. See PickSpec.startIn.
                    start = into,
                ),
            ) { result ->
                val picked = (result as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths ?: return@pick
                viewModelScope.launch {
                    val nodes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                        picked.mapNotNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull() }
                    }
                    if (nodes.isEmpty()) {
                        toast("Those could not be read.")
                        return@launch
                    }
                    compressing = Compressing(nodes, into)
                    _dialog.update { Dialog.Compress() }
                }
            }
            return
        }
        // Asked before the dialog, not after it: refusing once a name has been typed wastes
        // the typing. Only reachable off a folder - a folder pane always has somewhere to write.
        if (selectionFolder() == null) {
            toast("These are in different folders. Pick them from one folder to compress them together.")
            return
        }
        compressFrom = focusedPane()
        _dialog.update { Dialog.Compress() }
    }
    /**
     * Properties, which re-stats a node nobody has measured.
     *
     * The guard is here and not only at the player's door because `size < 0` means "not
     * looked at" wherever it comes from, and this dialog is reachable from the video screen,
     * the music face, the action sheet and the overflow. Opened on a video that was reached
     * through the player it showed **Size (-1 bytes)** and **Modified unknown** for a file
     * sitting in Download.
     *
     * A node that already has a size is shown immediately, with no coroutine and no frame of
     * delay - which is every caller that came from a listing.
     */
    fun showProperties(node: VNode) {
        if (node.isDir || node.size >= 0) {
            _dialog.update { Dialog.Properties(node) }
            return
        }
        viewModelScope.launch {
            val real = runCatching { graph.vfs.stat(node.path) }.getOrNull()
            _dialog.update { Dialog.Properties(real ?: node) }
        }
    }

    /**
     * Ask before deleting the selection, holding on to what it is now.
     *
     * Bug identified here: the dialog read the selection again when Delete was confirmed. A file's
     * hold menu selects the file only while the menu is open, and closing the menu - which
     * choosing Delete does - put the selection back, so the confirmed delete found nothing and
     * nothing happened. The selection bar's Delete worked, because that selection outlives the
     * dialog. The files are taken when the question is asked.
     */
    fun confirmDelete() {
        val items = focusedPane()?.selectedNodes().orEmpty()
        if (items.isEmpty()) return
        _dialog.update { Dialog.ConfirmDelete(items.size, items.first().name, items) }
    }

    /**
     * Ask before deleting [items] that are not a selection - a held tile's peek, a viewer's
     * Delete. [then] runs once the delete is confirmed.
     */
    fun confirmDeleteOf(items: List<VNode>, then: (() -> Unit)? = null) {
        if (items.isEmpty()) return
        _dialog.update { Dialog.ConfirmDelete(items.size, items.first().name, items, then) }
    }

    /** Named after the folder, which is what a zip of a selection is nearly always for. */
    fun suggestedArchiveName(): String {
        val pane = focusedPane() ?: return "archive.zip"
        val sel = compressItems()
        val stem = if (sel.size == 1) sel[0].name.substringBeforeLast('.')
        else (compressing?.into ?: pane.state.value.cwd)?.name?.ifEmpty { "archive" } ?: "archive"
        return "$stem.zip"
    }

    /**
     * Why this location cannot be written to, or null when it can.
     *
     * APKs mount read-only, and so does an archive Filet cannot rewrite - RAR, an encrypted or
     * split one, a staged copy of one on a share. Asking here means the UI can drop or grey
     * those actions instead of offering them and turning the refusal into an error, and the
     * archive's own refusal says which of those it is.
     */
    fun writeBlockReason(path: VPath?): String? {
        if (path == null) return "Open a folder first"
        // Before canWrite: a backup being looked inside is never written to, and says how in.
        if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(path) && graph.lockers.isLook(dev.niccc2007.filet.locker.LockerPaths.idOf(path))) {
            return "A backup is read only. Copy to Locker brings files in."
        }
        if (graph.vfs.canWrite(path)) return null
        return when (path.scheme) {
            "apk" -> "APKs open read-only — use Decompile to change one"
            "zip" -> graph.vfs.writeRefusal(path) ?: "Archives open read-only — extract it to change what is inside"
            // A folder on the device: the grant when it is missing, else Android's own refusal
            // (the folders above the volumes, the system's), which no setting changes.
            dev.niccc2007.filet.vfs.provider.LocalProvider.SCHEME ->
                if (dev.niccc2007.filet.vfs.provider.StorageAccess.hasAllFiles()) "Android does not let apps write here"
                else "Grant all-files access to write here"
            else -> "This location is read-only"
        }
    }

    fun canWriteHere(path: VPath?): Boolean = writeBlockReason(path) == null

    /**
     * The folder the selection's own writes go into: the pane's, or on a list with no folder
     * behind it (a category, New files) the one folder every selected file is in. Null when they
     * are spread over several. See `TreeSelection.commonFolder`.
     */
    fun selectionFolder(): VPath? {
        val pane = focusedPane() ?: return null
        pane.state.value.target?.let { return it }
        return TreeSelection.commonFolder(pane.selectedNodes().map { it.path })
    }

    /**
     * Why the selection cannot be written to, or null.
     *
     * Bug identified here: the selection bar asked [writeBlockReason] about the pane's folder, and
     * a category has none - so every write on a category's selection answered "Open a folder
     * first", about files sitting in an ordinary writable folder. Off a folder, the question is
     * asked of the folders the selected files are actually in.
     */
    fun selectionWriteBlock(): String? {
        val pane = focusedPane() ?: return null
        val s = pane.state.value
        if (s.kind == PaneKind.FOLDER) return writeBlockReason(s.cwd)
        return pane.selectedNodes().mapNotNullTo(LinkedHashSet()) { it.path.parent }
            .firstNotNullOfOrNull { writeBlockReason(it) }
    }

    fun canPaste(): Boolean = _state.value.clips.waitingPicked > 0 &&
        focusedPane()?.state?.value?.cwd != null

    // ── things only an Activity can do ──
    //
    // The ViewModel owns the decision, the Activity owns the Intent. Holding an Activity here
    // would leak it across a rotation, and holding only the application Context cannot start
    // a picker or a chooser.

    var onIntent: ((android.content.Intent) -> Unit)? = null
    /** Start an activity FOR A RESULT; the answer comes back through [deliverResult]. */
    var onIntentForResult: ((android.content.Intent) -> Unit)? = null

    // Held here rather than by the Activity, so an answer that arrives after the Activity was
    // recreated - the sheet in front, the phone turned - still finds who asked.
    private var awaitingResult: ((Int, android.content.Intent?) -> Unit)? = null

    /** Start [intent] for a result and hand the answer to [onResult]. One at a time. */
    fun startForResult(intent: android.content.Intent, onResult: (Int, android.content.Intent?) -> Unit) {
        val start = onIntentForResult ?: run { onIntent?.invoke(intent); return }
        awaitingResult = onResult
        start(intent)
    }

    /** The answer to [startForResult]. Called by the Activity. */
    fun deliverResult(code: Int, data: android.content.Intent?) {
        val waiting = awaitingResult ?: return
        awaitingResult = null
        waiting(code, data)
    }

    /**
     * Offer a Wi-Fi network to Android's own "save this network?" sheet, and say what became of
     * it. See `WifiAdd` for why this is started for a result and nothing else works.
     *
     * Where the phone will not show the sheet, or Android could not save the network, the
     * fallback is the one there always was: Wi-Fi settings, with the password already copied.
     */
    fun addWifiNetwork(intent: android.content.Intent, ssid: String, password: String) {
        val started = android.os.SystemClock.elapsedRealtime()
        startForResult(intent) { code, data ->
            val codes = data?.getIntegerArrayListExtra(android.provider.Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)
            val outcome = dev.niccc2007.filet.qr.WifiAdd.outcome(
                ok = code == android.app.Activity.RESULT_OK,
                codes = codes,
                elapsedMs = android.os.SystemClock.elapsedRealtime() - started,
            )
            val name = ssid.ifEmpty { "The network" }
            when (outcome) {
                dev.niccc2007.filet.qr.WifiAdd.Outcome.SAVED -> toast("$name saved. The phone joins it when it is in range.")
                dev.niccc2007.filet.qr.WifiAdd.Outcome.ALREADY -> _dialog.update { Dialog.WifiSaved(name, password) }
                dev.niccc2007.filet.qr.WifiAdd.Outcome.DECLINED -> toast("$name was not added.")
                dev.niccc2007.filet.qr.WifiAdd.Outcome.FAILED -> wifiByHand("Android could not save $name", password)
                dev.niccc2007.filet.qr.WifiAdd.Outcome.NOT_SHOWN -> wifiByHand("This phone will not offer to save it", password)
            }
        }
    }

    /** Wi-Fi settings, with the password on the clipboard first: it is the one thing that screen asks for. */
    private fun wifiByHand(why: String, password: String) {
        if (password.isNotEmpty()) copySecret(password, "$why. The password is copied for Wi-Fi settings.")
        else toast("$why. Pick it in Wi-Fi settings.")
        onIntent?.invoke(android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
    }
    /** @param startAt where the picker should open, or null for wherever it likes. */
    var onPickFolder: ((android.net.Uri?) -> Unit)? = null
    var onExit: (() -> Unit)? = null
    var onShare: ((List<VNode>) -> Unit)? = null
    var onCheckUpdates: (() -> Unit)? = null

    // ── back, inside a screen that is itself inside a pane ────────────────────────────────
    //
    // Bug identified here: a pane's content can have its own levels - a playlist opened from
    // the playlist list, a remote opened from the remotes list - and each of those screens
    // declared a `BackHandler` of its own. Two unrelated mechanisms were then deciding one
    // gesture: the browser's single handler, which walks the pane's history, and whichever
    // inner handler happened to be composed. Which of them ran depended on composition order,
    // and when the browser's won, backing out of an open playlist left the Music tab
    // entirely and landed on Home - a level the reader never asked to leave.
    //
    // One mechanism instead. An inner screen REGISTERS what back should undo while it is on
    // screen, the browser's handler asks here first, and a claim that reports it consumed the
    // press stops there. Ordering cannot decide it any more because there is only one handler.
    private val innerBacks = ArrayDeque<Pair<Long, () -> Boolean>>()
    private var innerBackIds = 0L

    /**
     * Claim the back gesture while a screen inside a pane has a level to close.
     *
     * @param undo returns true when it consumed the press. Innermost claim wins, which is the
     *   order they were registered in, so a drill-down inside a drill-down still unwinds one
     *   level at a time.
     * @return a token to hand back to [releaseInnerBack].
     */
    fun claimInnerBack(undo: () -> Boolean): Long {
        val id = ++innerBackIds
        innerBacks.addLast(id to undo)
        return id
    }

    fun releaseInnerBack(token: Long) {
        innerBacks.removeAll { it.first == token }
    }

    /** True when an inner screen took the press. Called first by the browser's handler. */
    fun consumeInnerBack(): Boolean {
        // Last registered is innermost. A claim that says it did nothing is passed over rather
        // than swallowing the press, so a screen can register once and decide per press.
        for (i in innerBacks.indices.reversed()) {
            if (innerBacks[i].second()) return true
        }
        return false
    }

    /**
     * Go to what a finished job produced.
     *
     * A folder is opened; a FILE is revealed in its folder with the row selected, because the
     * useful thing after compressing is seeing the archive sitting among its neighbours rather
     * than opening it. Anything that is no longer there says so instead of opening a blank
     * pane - the work finished, and what it made can still have been moved since.
     */
    fun openJobDestination(raw: String) {
        val path = runCatching { dev.niccc2007.filet.vfs.VPath.parse(raw) }.getOrNull() ?: return
        viewModelScope.launch {
            val node = runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(path) } }.getOrNull()
            if (node == null) {
                toast("That is not there any more.")
                return@launch
            }
            if (node.isDir) focusedPane()?.jumpTo(path) else revealInFolder(node)
        }
    }

    /**
     * Open Filet's own folder in a tab.
     *
     * Through the ordinary browser rather than a dedicated screen, because it IS an ordinary
     * folder - which is the entire point of having moved the files there. The one thing worth
     * saying is that the derived half is dotted, so reaching it means hidden entries are on;
     * jumping straight into it sidesteps that rather than leaving somebody looking at a `Filet`
     * folder that appears to have nothing in it.
     */
    fun openFiletFolder(cacheOnly: Boolean = true) {
        val dir = runCatching {
            if (cacheOnly) dev.niccc2007.filet.data.FiletStore.cacheRoot(graph.app)
            else dev.niccc2007.filet.data.FiletStore.root(graph.app)
        }.getOrNull() ?: return
        openJobDestination(graph.files.vpath(dir).toString())
    }

    /**
     * Restart the app so restored settings take effect.
     *
     * A restore copies preference FILES, and `Prefs` built its StateFlows from the old
     * contents when the graph was constructed - so without this the restore appears to do
     * nothing at all, which is the worst of the available outcomes: the data is back, the
     * screen says otherwise, and somebody concludes the feature is broken and stops using it.
     *
     * The process is ended rather than the Activity recreated, because the object graph lives
     * on the Application and would survive a recreate with the stale values still in it.
     */
    fun restartForRestoredSettings() {
        toast("Settings restored. Restarting…")
        val context = graph.app
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        viewModelScope.launch {
            kotlinx.coroutines.delay(600)
            runCatching { if (intent != null) context.startActivity(intent) }
            kotlin.system.exitProcess(0)
        }
    }

    /**
     * Stop everything Filet is running and end the process. Debug builds only.
     *
     * ## Why this is not "press back until it closes"
     *
     * Filet keeps three foreground services - playback, the share server and the indexer - and
     * each exists precisely so that leaving the app does NOT stop it. That is correct, and it
     * means there is no ordinary way to answer "is anything still running", which is the
     * question somebody debugging a battery or a heat complaint actually has.
     *
     * Services first, then the process. Ending the process while a foreground service is up
     * invites Android to restart it, which would quietly disprove the thing this was used to
     * check. The settings are written out before any of it, because this is a hard stop and
     * `onPause` is not going to get its turn.
     */
    fun shutDownEverything() {
        if (!dev.niccc2007.filet.BuildConfig.DEBUG) return
        toast("Stopping everything…")
        val context = graph.app
        runCatching { playback.stop() }
        for (service in listOf(
            dev.niccc2007.filet.playback.PlaybackService::class.java,
            dev.niccc2007.filet.nearby.NearbyService::class.java,
            dev.niccc2007.filet.index.IndexService::class.java,
        )) {
            runCatching { context.stopService(android.content.Intent(context, service)) }
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    dev.niccc2007.filet.data.SettingsHome.snapshot(context)
                }
            }
            // Long enough for the services to actually go, since stopService is a request
            // rather than an instruction.
            kotlinx.coroutines.delay(400)
            kotlin.system.exitProcess(0)
        }
    }

    fun requestExit() { onExit?.invoke() }

    /**
     * Leave the task entirely, not just this screen. Set by the activity hosting the browser.
     *
     * Separate from [onExit], which finishes one activity and leaves the task - and every
     * service - exactly where it was. That difference is the whole reason Shutdown Filet exists.
     */
    var onStopFilet: (() -> Unit)? = null

    /** One of the entries in the side bar's Filet card. */
    fun onPinned(p: SpecialPanes.Pinned) {
        when (p) {
            SpecialPanes.Pinned.ACTIVITY -> openActivity()
            SpecialPanes.Pinned.SETTINGS -> openPage(Page(PaneKind.SETTINGS, p.label))
            SpecialPanes.Pinned.ABOUT -> openPage(Page(PaneKind.ABOUT, p.label))
            SpecialPanes.Pinned.STOP -> askStop()
        }
    }

    /** What would end right now, in the sheet's words. */
    fun runningWorkNow(): List<RunningWork.Item> {
        val np = graph.playback.state.value
        val running = graph.ledger.jobs.value.filter { it.running }
        return RunningWork.of(
            playing = if (np.playing) np.current?.title else null,
            crawling = graph.indexCoordinator.isCrawling(),
            jobs = running.map { it.title to RunningWork.leavesPartial(it.title) },
            hosting = runCatching { graph.webdav.state().shares.count { it.running } }.getOrDefault(0),
            nearby = graph.nearby.state.value.running,
        )
    }

    /**
     * Shutdown Filet, asking first unless asked not to.
     *
     * The tick on the sheet turns the asking off, but never when something would be cut off
     * partway. Naming a copy in flight before it is interrupted is not a confirmation that can
     * be given in advance - the one time it matters is the one time nobody remembered there
     * was a copy running.
     */
    fun askStop() {
        val items = runningWorkNow()
        if (!graph.prefs.stopConfirm.value && items.none { it.interrupts }) {
            stopFilet()
        } else {
            _state.update { it.copy(stopAsk = items) }
        }
    }

    fun cancelStop() = _state.update { it.copy(stopAsk = null) }

    /**
     * End everything Filet is running, the way a fresh install would find it.
     *
     * Wound down in order rather than just killed, because the parts with something outside the
     * process have to be told: the player releases its session so another app gets audio focus
     * back cleanly, a share being hosted closes its socket instead of leaving clients hanging,
     * and the services take their notifications down. The scheduled sweep is cancelled as well,
     * so nothing wakes Filet back up while it is meant to be stopped; the next open schedules it
     * again. Then the process ends, which is what stops whatever the list above did not name.
     */
    fun stopFilet() {
        _state.update { it.copy(stopAsk = null) }
        viewModelScope.launch {
            runCatching { graph.playback.stop() }
            runCatching { graph.indexCoordinator.stop() }
            runCatching { dev.niccc2007.filet.index.IndexService.stop(graph.app) }
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { graph.webdav.stop() }
                runCatching { graph.nearby.stop() }
            }
            runCatching { dev.niccc2007.filet.nearby.NearbyService.stop(graph.app) }
            runCatching {
                androidx.work.WorkManager.getInstance(graph.app)
                    .cancelUniqueWork(dev.niccc2007.filet.index.IndexCoordinator.WORK_NAME)
            }
            // stop the clock. nobody needs it
            runCatching { dev.niccc2007.filet.bin.BinClock.cancel(graph.app) }
            onStopFilet?.invoke()
            // Long enough for the stop intents to reach the services and their notifications to
            // leave the shade; a kill that races them leaves a notification for a dead process.
            kotlinx.coroutines.delay(STOP_SETTLE_MS)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /**
     * Open the first of [intents] this phone can actually handle.
     *
     * A list rather than one intent, because the per-app Settings pages are not guaranteed:
     * some OEM builds refuse `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` with a package
     * URI and only answer the generic list. A dead button is worse than one extra tap, so
     * every caller passes its fallbacks and this takes the first that resolves.
     */
    fun openFirstThatResolves(intents: List<android.content.Intent>) {
        val pm = graph.app.packageManager
        val usable = intents.firstOrNull { it.resolveActivity(pm) != null }
        if (usable == null) toast("This phone has no settings page for that.")
        else onIntent?.invoke(usable)
    }

    /** Whether every selected item is somewhere this phone's media index can hold. */
    /**
     * One item is selected and it lives somewhere other than the folder on screen: a search hit
     * from below it, a category, New files. Where Open location is a step somewhere.
     */
    /** Whether the selection is inside the Locker, which keeps only some rows - see IN_LOCKER. */
    fun selectionInLocker(): Boolean =
        focusedPane()?.selectedNodes().orEmpty().any { dev.niccc2007.filet.locker.LockerPaths.isPrivate(it.path) }

    fun selectionIsElsewhere(): Boolean {
        val pane = focusedPane() ?: return false
        val items = pane.selectedNodes()
        if (items.size != 1) return false
        val s = pane.state.value
        return s.kind != PaneKind.FOLDER || items[0].path.parent != s.target
    }

    /** Show the one selected item in its folder. */
    fun revealSelection() {
        val node = focusedPane()?.selectedNodes()?.singleOrNull() ?: return
        revealInFolder(node)
    }

    /** The one folder selected, in a tab of its own: the drive menu's Open in new tab ([addTab]). */
    fun openSelectionInNewTab() {
        val pane = focusedPane() ?: return
        val node = pane.selectedNodes().singleOrNull()?.takeIf { it.isDir } ?: return
        pane.clearSelection()
        addTab(at = node.path)
    }

    fun selectionIsOnThisDevice(): Boolean {
        val items = focusedPane()?.selectedNodes().orEmpty()
        return items.isNotEmpty() &&
            items.all { dev.niccc2007.filet.media.MediaAnnounce.worthAnnouncing(it.path) }
    }

    /**
     * Hand the selection to the media index by hand.
     *
     * For files that reached the phone some way Filet did not write - restored from a backup,
     * dropped in by another app, pulled over adb. Android stopped background-scanning storage
     * years ago, so such a file is on the disk and in no gallery, and nothing will ever notice
     * it on its own.
     */
    fun announceSelectionToMedia() = withSelection { selection ->
        if (announceToMedia(selection)) focusedPane()?.clearSelection()
    }

    /**
     * Send to native index: hand the files among [nodes] that Android's index is missing to it, at
     * once, and say what came of it; false when none is on this phone's storage. Every file type,
     * not only pictures, video and audio: a document with no row is as invisible to the apps that
     * list files through the index as a photo with none is to a gallery.
     *
     * Bug identified here: this queued them with everything Filet writes, to be scanned up to 8 s
     * later, and said "Sent to the media index" - nothing visible happened, so the row seemed to
     * do nothing. Now each is checked again (the menu may have opened before its gate was known),
     * the missing ones are scanned at once, and the scanner's answer is what the message reports.
     */
    fun announceToMedia(nodes: List<VNode>): Boolean {
        // Files only - what the row counted when it said "3 of 5".
        val items = nodes.filter { !it.isDir && dev.niccc2007.filet.media.MediaAnnounce.worthAnnouncing(it.path) }
        if (items.isEmpty()) {
            toast("Nothing here is on this phone's own storage.")
            return false
        }
        _galleryGate.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val facts = galleryFacts(items)
            val list = facts?.files ?: items.map { it to dev.niccc2007.filet.media.GalleryRule.FileFact.Missing }
            val hidden = list.mapNotNull { it.second as? dev.niccc2007.filet.media.GalleryRule.FileFact.Hidden }
            val missing = list.filter { it.second == dev.niccc2007.filet.media.GalleryRule.FileFact.Missing }.map { it.first }
            val scanned = if (missing.isEmpty()) emptyMap() else scanNow(missing.map { it.path.path })
            if (scanned == null) {
                toast("Android is still reading ${if (missing.size == 1) "it" else "them"}. It shows in Gallery once it's done.")
                return@launch
            }
            // The scanner's uri says it made a row; the row's type says whether galleries list it.
            val after = if (scanned.isEmpty()) emptyMap() else dev.niccc2007.filet.media.MediaCatchUp.rowsFor(graph.app, scanned.keys)
            var added = 0
            var refused = list.count { (it.second as? dev.niccc2007.filet.media.GalleryRule.FileFact.Refused)?.untyped == false }
            var untyped = list.count { (it.second as? dev.niccc2007.filet.media.GalleryRule.FileFact.Refused)?.untyped == true }
            for (node in missing) {
                val p = node.path.path
                // A picture, video or song indexed with no media type is in the index and in no
                // gallery; any other file's row has no media type by nature.
                val bare = isGalleryMedia(node) &&
                    after?.get(p)?.let { it.mediaType == dev.niccc2007.filet.media.GalleryRule.MEDIA_TYPE_NONE } == true
                when {
                    scanned[p] == null -> {
                        refused++
                        galleryRefused[refusedKey(node)] = false
                    }
                    bare -> {
                        untyped++
                        galleryRefused[refusedKey(node)] = true
                    }
                    else -> added++
                }
            }
            toast(
                dev.niccc2007.filet.media.GalleryRule.addReport(
                    added = added,
                    already = list.count { it.second == dev.niccc2007.filet.media.GalleryRule.FileFact.Seen },
                    refused = refused,
                    hiddenBy = hidden.filter { it.why == dev.niccc2007.filet.media.NoMedia.Why.MARKER }.map { it.by },
                    dotted = hidden.count { it.why == dev.niccc2007.filet.media.NoMedia.Why.DOT },
                    untyped = untyped,
                ),
            )
        }
        return true
    }

    // ── the native index and gallery apps ──
    //
    // Send to native index, Hide from / Show in gallery apps, and the Native index line in Details
    // all ask the same two things: does a folder on the way down hide this, and does Android's
    // index hold it. The rules are pure, in GalleryRule and NoMedia; what is here reads the disk
    // and the index for them. The automatic sweep (media/NativeSweep.kt) asks the same rule.

    private fun isGalleryMedia(node: VNode): Boolean {
        val kind = FileKind.of(node)
        return kind == FileKind.IMAGE || kind == FileKind.VIDEO || kind == FileKind.AUDIO
    }

    /** Android 11 and later keep their standard folders in galleries whatever they hold. */
    private val modernNoMedia = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R

    /**
     * Files that were sent and that the scanner made no row for (false), or indexed with no media
     * type though they are media (true), by path, size and time, so Send to native index is not
     * offered for them again. Kept while the app is: a scanner update may know the format next
     * time.
     */
    private val galleryRefused: MutableMap<String, Boolean> = java.util.Collections.synchronizedMap(HashMap())

    private fun refusedKey(node: VNode) = "${node.path.path}|${node.size}|${node.mtime}"

    /** What the native index and gallery apps make of a selection: each file, and each folder. */
    private class GalleryFacts(
        val files: List<Pair<VNode, dev.niccc2007.filet.media.GalleryRule.FileFact>>,
        val folders: List<dev.niccc2007.filet.media.GalleryRule.FolderFact>,
    )

    /**
     * [nodes] as gallery apps see them, off the main thread. Each folder from the top of the
     * volume down is asked once whether it holds a `.nomedia`, and the index once for every file
     * no folder hides. Null when the index could not be asked.
     */
    private suspend fun galleryFacts(nodes: List<VNode>): GalleryFacts? {
        val marks = HashMap<String, Boolean>()
        suspend fun chainOf(path: String): List<dev.niccc2007.filet.media.NoMedia.Folder>? {
            val chain = dev.niccc2007.filet.media.NoMedia.chain(path) ?: return null
            return chain.map { p ->
                val marked = marks.getOrPut(p) {
                    runCatching {
                        graph.vfs.stat(VPath.of("local", p + "/" + dev.niccc2007.filet.media.NoMedia.MARKER)) != null
                    }.getOrDefault(false)
                }
                dev.niccc2007.filet.media.NoMedia.Folder(p, marked)
            }
        }
        val folders = mutableListOf<dev.niccc2007.filet.media.GalleryRule.FolderFact>()
        val files = mutableListOf<Pair<VNode, dev.niccc2007.filet.media.NoMedia.Seen>>()
        for (n in nodes) {
            if (!dev.niccc2007.filet.media.MediaAnnounce.worthAnnouncing(n.path)) continue
            if (n.isDir) {
                val chain = chainOf(n.path.path) ?: continue
                folders += dev.niccc2007.filet.media.GalleryRule.FolderFact(
                    chain.last().path, dev.niccc2007.filet.media.NoMedia.folder(chain, modernNoMedia),
                )
            } else {
                val chain = n.path.parent?.let { chainOf(it.path) } ?: continue
                files += n to dev.niccc2007.filet.media.NoMedia.file(chain, n.name, modernNoMedia)
            }
        }
        val visible = files.filter { it.second is dev.niccc2007.filet.media.NoMedia.Seen.Shown }.map { it.first.path.path }
        val rows = if (visible.isEmpty()) emptyMap() else dev.niccc2007.filet.media.MediaCatchUp.rowsFor(graph.app, visible) ?: return null
        return GalleryFacts(
            files = files.map { (n, seen) ->
                n to when (seen) {
                    is dev.niccc2007.filet.media.NoMedia.Seen.Hidden ->
                        dev.niccc2007.filet.media.GalleryRule.FileFact.Hidden(seen.by, seen.why)
                    is dev.niccc2007.filet.media.NoMedia.Seen.Shown -> when {
                        galleryRefused[refusedKey(n)] != null ->
                            dev.niccc2007.filet.media.GalleryRule.FileFact.Refused(galleryRefused[refusedKey(n)] == true)
                        dev.niccc2007.filet.media.GalleryRule.missing(
                            rows[n.path.path], n.size, hiddenByFolder = false, expectsMedia = isGalleryMedia(n),
                        ) ->
                            dev.niccc2007.filet.media.GalleryRule.FileFact.Missing
                        else -> dev.niccc2007.filet.media.GalleryRule.FileFact.Seen
                    }
                }
            },
            folders = folders,
        )
    }

    /** [paths] scanned now; each path's index uri, null where refused. Null if the scanner is still at it after 30 s. */
    private suspend fun scanNow(paths: List<String>): Map<String, String?>? =
        kotlinx.coroutines.withTimeoutOrNull(30_000) {
            kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                dev.niccc2007.filet.media.MediaAnnounce.scanNow(graph.app, paths) { rows ->
                    if (cont.isActive) cont.resumeWith(Result.success(rows))
                }
            }
        }

    /**
     * The gallery rows for a selection, once worked out. See [noteSelectionGates]: like the beat
     * maps, the answer reads the disk and the index, so it is counted as the selection changes.
     */
    data class GalleryGate(val items: Set<VPath>, val rows: dev.niccc2007.filet.media.GalleryRule.Rows) {
        /** [rows], when they were worked out for exactly [nodes]; null otherwise. */
        fun rowsFor(nodes: List<VNode>): dev.niccc2007.filet.media.GalleryRule.Rows? =
            if (nodes.isNotEmpty() && nodes.map { it.path }.toSet() == items) rows else null
    }

    private val _galleryGate = MutableStateFlow<GalleryGate?>(null)
    val galleryGate: StateFlow<GalleryGate?> = _galleryGate.asStateFlow()
    private var galleryCount: Job? = null

    private fun noteGalleryGate(nodes: List<VNode>) {
        val key = nodes.map { it.path }.toSet()
        if (key.isEmpty() || _galleryGate.value?.items == key) return
        if (nodes.none { dev.niccc2007.filet.media.MediaAnnounce.worthAnnouncing(it.path) }) return
        galleryCount?.cancel()
        galleryCount = viewModelScope.launch(Dispatchers.IO) {
            val facts = galleryFacts(nodes) ?: return@launch
            ensureActive()
            _galleryGate.value = GalleryGate(
                key,
                dev.niccc2007.filet.media.GalleryRule.Rows.of(nodes.size, facts.files.map { it.second }, facts.folders),
            )
        }
    }

    /** Hide from gallery apps: a `.nomedia` in each selected folder gallery apps can see. */
    fun hideSelectionFromGallery() = withSelection { selection ->
        focusedPane()?.clearSelection()
        setGalleryHidden(selection.filter { it.isDir }, hide = true)
    }

    /** Show in gallery apps: each selected folder's own `.nomedia` taken away. */
    fun showSelectionInGallery() = withSelection { selection ->
        focusedPane()?.clearSelection()
        setGalleryHidden(selection.filter { it.isDir }, hide = false)
    }

    /**
     * Write or remove the `.nomedia` in each of [folders], then scan them, so gallery apps drop
     * or regain what is under them now rather than at their next look.
     *
     * Decision: only where it will hold. A standard folder (DCIM, Download, Pictures...) and the
     * top of the storage are skipped - Android deletes a `.nomedia` there - and Show only takes
     * away a folder's own; one higher up is that folder's to show (the menu's dim "Hidden from
     * gallery by this folder" row names it).
     */
    fun setGalleryHidden(folders: List<VNode>, hide: Boolean) {
        if (folders.isEmpty()) return
        _galleryGate.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val facts = galleryFacts(folders)?.folders.orEmpty()
            val done = mutableListOf<String>()
            val failed = mutableListOf<Pair<String, String>>()
            val changed = mutableListOf<String>()
            for (f in facts) {
                val seen = f.seen
                val wanted = if (hide) seen is dev.niccc2007.filet.media.NoMedia.Seen.Shown && seen.canHide
                else dev.niccc2007.filet.media.GalleryRule.ownMarker(f)
                if (!wanted) continue
                val name = f.path.substringAfterLast('/')
                val folder = VPath.of("local", f.path)
                graph.vfs.writeRefusal(folder)?.let { why ->
                    failed += name to why
                    continue
                }
                val marker = folder.child(dev.niccc2007.filet.media.NoMedia.MARKER)
                runCatching { if (hide) graph.vfs.create(marker, isDir = false) else graph.vfs.delete(marker) }
                    .onSuccess {
                        done += name
                        changed += f.path
                    }
                    .onFailure { failed += name to (it.message ?: "the folder would not change") }
            }
            if (changed.isNotEmpty()) scanNow(changed)
            toast(dev.niccc2007.filet.media.GalleryRule.folderReport(hide, done, failed))
        }
    }

    /**
     * The line in [node]'s Details about Android's index: for a folder whether gallery apps see
     * what is in it, for a file whether the native index holds it. Null off this phone's storage.
     */
    suspend fun galleryLine(node: VNode): String? = withContext(Dispatchers.IO) {
        if (!dev.niccc2007.filet.media.MediaAnnounce.worthAnnouncing(node.path)) return@withContext null
        val facts = galleryFacts(listOf(node)) ?: return@withContext null
        facts.folders.firstOrNull()?.let { dev.niccc2007.filet.media.GalleryRule.folderLine(it) }
            ?: facts.files.firstOrNull()?.let { dev.niccc2007.filet.media.GalleryRule.fileLine(it.second) }
    }

    fun requestAllFiles() {
        val intent = dev.niccc2007.filet.vfs.provider.StorageAccess.resolvableRequestIntent(graph.app)
        if (intent == null) toast("This device has no all-files settings screen.")
        else onIntent?.invoke(intent)
    }

    fun requestFolderGrant(startAt: android.net.Uri? = null) {
        grantFor = focusedPane()
        val cb = onPickFolder
        if (cb == null) toast("Cannot open the folder picker right now.") else cb(startAt)
    }

    // ── Termux ──

    /** Whether Termux is on this phone, decided once. */
    val termuxInstalled: Boolean by lazy {
        dev.niccc2007.filet.integrations.Termux.isInstalled(graph.app)
    }

    /**
     * Ask for access to Termux's own directory.
     *
     * Its files are in another app's private data, so nothing on an unrooted phone can read
     * them directly - Termux's own DocumentsProvider is the supported way in, and Filet already
     * treats a granted SAF tree as an ordinary volume. One tap, once per install, and after
     * that Termux is a pane you can drag files into.
     */
    fun connectTermux(home: Boolean = true) {
        if (!termuxInstalled) { toast("Termux is not installed."); return }
        requestFolderGrant(dev.niccc2007.filet.integrations.Termux.pickerHint(home))
        // Says WHERE, because that is the part that is hard to find: the picker opens on internal
        // storage and Termux is behind the hamburger menu, not on the first screen. The
        // EXTRA_INITIAL_URI hint is sent and this phone's picker ignores it, so the
        // instruction is the thing that actually works.
        toast("Open the menu in the picker and choose Termux, then Use this folder.")
    }

    /** The app a folder card comes from, on its own screen: the card's Open in Termux. */
    fun openFolderApp(v: VolumeInfo) {
        val app = v.app ?: return
        val intent = dev.niccc2007.filet.integrations.FolderApps.launch(graph.app, app)
        if (intent == null) toast("${app.label} has no screen to open.")
        else onIntent?.invoke(intent)
    }

    /**
     * Hands back the access a folder card was granted, and takes the card off. The app keeps
     * every file; Filet simply stops being allowed in, as if the folder had never been added.
     */
    fun removeFolderAccess(v: VolumeInfo) {
        viewModelScope.launch {
            val released = withContext(Dispatchers.IO) {
                dev.niccc2007.filet.vfs.provider.SafProvider.release(graph.app, v.node.path)
            }
            if (!released) {
                toast("Filet had no access there to hand back.")
                return@launch
            }
            prefs.showCard(v.node.path.toString())
            loadVolumes()
            toast("Access to ${v.label} removed.")
        }
    }

    /** Open Termux itself. */
    fun launchTermux() {
        val intent = dev.niccc2007.filet.integrations.Termux.launch(graph.app)
        if (intent == null) toast("Termux is not installed.")
        else onIntent?.invoke(intent)
    }

    /** The pane that asked the system for a folder, which shows it once it is granted. */
    private var grantFor: PaneController? = null

    /** A granted SAF tree becomes a first-class volume, not a special case. */
    fun onFolderGranted(uri: android.net.Uri) {
        val pane = grantFor ?: focusedPane()
        grantFor = null
        // Filet's own rows are in Android's picker too. A folder chosen there is one Filet already
        // has, so it is opened rather than added as a place that reads Filet through itself.
        dev.niccc2007.filet.pick.FiletDocuments.own(graph.app, uri)?.let { own ->
            pane?.jumpTo(own)
            return
        }
        viewModelScope.launch {
            val roots = runCatching { graph.vfs.roots() }.getOrElse { emptyList() }
            val volumes = volumeInfos(roots)
            _state.update { st -> st.copy(volumes = volumes) }
            _tabs.value.forEach(::equip)
            // The folder just picked, found by its own tree address and named as its card is.
            // Bug identified here: this took the LAST granted folder, which is the newest only by
            // accident of the order the system lists grants in, and announced it by the folder's
            // bare name - so picking Termux's home from Settings › Storage said "Added home".
            val added = volumes.firstOrNull { v ->
                v.node.path.scheme == dev.niccc2007.filet.vfs.provider.SafProvider.SCHEME &&
                    runCatching { dev.niccc2007.filet.vfs.provider.SafProvider.parse(v.node.path).first }.getOrNull() == uri
            } ?: volumes.lastOrNull { it.node.path.scheme == dev.niccc2007.filet.vfs.provider.SafProvider.SCHEME }
            if (added != null) {
                // walking: a folder created here a moment ago; the pane is already its parent.
                pane?.navigateTo(added.node.path)
                toast("Added ${added.label}")
            }
        }
    }

    // ── handlers (layer L2) ──

    /** The routing table itself, for the Settings list of per-extension defaults. */
    val handlers get() = graph.registry

    /** Single tap: whatever the registry says opens this type. */
    fun openWithRegistered(node: VNode, from: List<VNode>? = null, back: OpenRequest? = null, pane: PaneController? = focusedPane()) {
        when (val h = graph.registry.handlerFor(node)) {
            HandlerId.EXTERNAL -> openExternally(node)
            HandlerId.ARCHIVE -> mountArchive(node, pane)
            HandlerId.APK -> openApk(node)
            else -> _openRequest.value = OpenRequest(node, h, from?.let { viewerRun(node, it) }, back = back)
        }
    }

    /**
     * The pictures and videos in [from] a viewer opened on [node] can swipe through.
     *
     * Only files that open in Filet's own picture or video viewer: a photo whose type somebody
     * sent to another app is not a page, because reaching it would mean leaving Filet.
     */
    private fun viewerRun(node: VNode, from: List<VNode>): dev.niccc2007.filet.handlers.ViewerRun? =
        dev.niccc2007.filet.handlers.ViewerRun.of(from, node) { n ->
            when (FileKind.of(n)) {
                FileKind.IMAGE -> graph.registry.handlerFor(n) == HandlerId.IMAGE
                FileKind.VIDEO -> graph.registry.handlerFor(n) == HandlerId.MEDIA
                else -> false
            }
        }

    /** Double tap: always ask, even when a default exists. That is what a chooser is for. */
    fun openChooser(node: VNode) { _chooserFor.value = node }

    fun dismissChooser() { _chooserFor.value = null }

    fun openWith(node: VNode, handler: HandlerId, remember: Boolean) {
        if (remember) graph.registry.setDefault(node.extension, handler)
        _chooserFor.value = null
        when (handler) {
            // "Another app" is half an answer - it says hand it off, not to whom. Ask, and
            // carry the Always/Just-once the user already gave rather than asking twice.
            HandlerId.EXTERNAL -> askWhichApp(node, forceRemember = if (remember) true else null)
            HandlerId.ARCHIVE -> mountArchive(node)
            HandlerId.APK -> openApk(node)
            else -> _openRequest.value = OpenRequest(node, handler)
        }
    }

    /**
     * Back out of the file on screen: to the file it was opened from by a link, or out of the
     * viewers when it was opened from the browser.
     *
     * Bug identified here: a link from one document to another replaced the first, so Back out
     * of the second closed the only screen there was and landed in the folder list, with the
     * document that was being read gone. Each request now carries the one beneath it.
     */
    fun closeHandler() {
        _openRequest.value = _openRequest.value?.back?.copy(returning = true)
    }

    /**
     * Out of every viewer at once, however deep the links went - for a step that leaves them for
     * the browser on purpose: a folder, Reveal in folder, an APK walked into.
     */
    fun leaveHandlers() { _openRequest.value = null }

    /**
     * Show the open file in another mode - its page, its source, its bytes - in place. The
     * request keeps the one beneath it, so Back still returns to the file a link came from
     * rather than to the mode this one was in.
     */
    fun switchViewer(node: VNode, handler: HandlerId) {
        val now = _openRequest.value
        _openRequest.value = if (now != null && now.node.path == node.path) {
            now.copy(handler = handler, returning = false)
        } else {
            OpenRequest(node, handler)
        }
    }

    /**
     * A link inside the file on screen, followed. A file opens on top of the one showing, so Back
     * comes back to it, at the place it was left; a folder leaves the viewers for the browser,
     * since a folder is not a page.
     *
     * Through [openNode], so a file reached by a link is opened in every sense - recorded among
     * the recently opened, ranked, routed to its own viewer - and the request it makes carries
     * the one it was opened from.
     */
    fun followLink(path: dev.niccc2007.filet.vfs.VPath) {
        viewModelScope.launch {
            val target = withContext(Dispatchers.IO) { runCatching { graph.vfs.stat(path) }.getOrNull() }
            when {
                target == null -> toast("${path.name} is not there.")
                target.isDir -> {
                    leaveHandlers()
                    openNode(target)
                }
                // Bug identified here: the request was given its `back` after `openNode` returned,
                // read off whatever request was showing then. Every file that is not an archive
                // or a bundle has its first bytes read before it is routed (`openUnclaimed`), so
                // its request arrived a moment later, after that check had already found the old
                // one and done nothing. Back out of the linked file then had nothing to return
                // to and landed in the folder list. The one underneath now travels with the open.
                else -> openNode(target, back = _openRequest.value?.copy(returning = false))
            }
        }
    }

    // ── link files (.ft_lnk) ── see links/FiletLink.kt ──────────────────────────────────────

    private val links by lazy { dev.niccc2007.filet.links.Links.of(graph) }

    /** The hold menu's Make a link…, for the one selected item. */
    fun linkFileSelection() {
        val pane = focusedPane() ?: return
        val node = pane.selectedNodes().singleOrNull() ?: return
        pane.clearSelection()
        askLink(node)
    }

    fun askLink(target: VNode) {
        if (dev.niccc2007.filet.links.LinkFormat.isLink(target)) {
            toast("That is a link already. Make one to what it opens instead.")
            return
        }
        // A link is a plain file outside the Locker; one to a Locker file would name it there.
        if (lockerPrivate(target)) { toast("Locker files get no link: their names stay in the Locker."); return }
        _dialog.update { Dialog.LinkSheet(dev.niccc2007.filet.links.LinkForm.make(target)) }
    }

    /** The top of the drive [p] is on, and its name: where a new link goes first. */
    fun linkTop(p: dev.niccc2007.filet.vfs.VPath): Pair<dev.niccc2007.filet.vfs.VPath, String> {
        val vols = _state.value.volumes
        val root = TreeShape.rootFor(p, vols.map { it.node.path })
        val v = vols.firstOrNull { it.node.path == root }
        if (root != null && v != null) return root to v.label
        val drive = dev.niccc2007.filet.links.LinkPaths.driveOf(p)
        return drive to dev.niccc2007.filet.links.LinkPaths.where(drive)
    }

    /** The link details dialogue again, with a choice changed in it. */
    fun showLinkSheet(form: dev.niccc2007.filet.links.LinkForm) = _dialog.update { Dialog.LinkSheet(form) }

    /** Make a link's Other folder…: the pick, then the same dialogue back with the folder in it. */
    fun pickLinkPlace(form: dev.niccc2007.filet.links.LinkForm) {
        _dialog.update { null }
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = "Choose where the link goes",
                want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "Put it here",
                start = form.place ?: form.target?.parent,
            ),
        ) { r ->
            val place = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            _dialog.update { Dialog.LinkSheet(form.copy(place = place ?: form.place)) }
        }
    }

    /**
     * The details dialogue's Change: Filet's own pick, folders only for a folder link and one file
     * for a file link. Never the multi-pick, whose several answers a link has no use for. A cancel
     * brings the dialogue back as it was.
     */
    fun pickLinkTarget(form: dev.niccc2007.filet.links.LinkForm) {
        _dialog.update { null }
        val start = form.target?.parent ?: form.file?.path?.parent ?: form.place
        pick(
            if (form.folder) {
                dev.niccc2007.filet.pick.PickSpec(
                    title = if (form.search) "Choose the folder to search in" else "Choose the folder the link opens",
                    want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                    confirmLabel = if (form.search) "Search here" else "Link to this",
                    start = start,
                )
            } else {
                dev.niccc2007.filet.pick.PickSpec(title = "Choose the file the link opens", want = dev.niccc2007.filet.pick.PickSpec.Want.FILE, start = start)
            },
        ) { r ->
            val p = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            if (p == null) {
                _dialog.update { Dialog.LinkSheet(form) }
                return@pick
            }
            viewModelScope.launch {
                val st = withContext(Dispatchers.IO) { runCatching { graph.vfs.stat(p) }.getOrNull() }
                val next = when {
                    st == null -> { toast("${p.name} is not there."); form }
                    // A link to a link could lead back round to itself.
                    dev.niccc2007.filet.links.LinkFormat.isLink(st) -> { toast("A link cannot point at another link."); form }
                    lockerPrivate(st) -> { toast("Locker files get no link: their names stay in the Locker."); form }
                    else -> form.withTarget(st.path, st.isDir)
                }
                _dialog.update { Dialog.LinkSheet(next) }
            }
        }
    }

    /**
     * The details dialogue's Make or Save. Make writes a new link file; Save rewrites the one
     * there is, renaming it first when Link file changed, so the content lands under its new name.
     */
    fun saveLink(form: dev.niccc2007.filet.links.LinkForm) {
        val target = form.target ?: return
        if (form.missing() != null) return
        _dialog.update { null }
        viewModelScope.launch {
            val home = form.home(linkTop(target).first) ?: return@launch
            val link = form.link(home, links.idOf(target), System.currentTimeMillis())
            if (link == null) {
                toast("Only Anywhere reaches it from there.")
                _dialog.update { Dialog.LinkSheet(form) }
                return@launch
            }
            val name = dev.niccc2007.filet.links.LinkFormat.fileName(form.fileName)
            val taken = withContext(Dispatchers.IO) { runCatching { graph.vfs.list(home).map { it.name } }.getOrDefault(emptyList()) }
            val file = form.file
            if (file == null) {
                val made = home.child(dev.niccc2007.filet.links.LinkFormat.unique(name, taken))
                runAction(
                    dev.niccc2007.filet.vfs.FileAction.CREATE_FILE,
                    home,
                    onDone = { _: Unit ->
                        _tabs.value.forEach { p -> p.noteArrived(listOf(made)) }
                        // Shown where it was made, if that is the folder in front (#89).
                        focusedPane()?.takeIf { it.state.value.target == home }?.revealNew(made)
                        toast("Link made in " + linkTop(home).let { (top, label) -> if (home == top) label else home.name })
                        refreshPanes()
                    },
                ) {
                    graph.vfs.create(made, isDir = false)
                    links.write(made, link)
                }
                return@launch
            }
            val renaming = name != file.name
            if (renaming && taken.any { it.equals(name, ignoreCase = true) && !it.equals(file.name, ignoreCase = true) }) {
                toast("There is already a $name here.")
                _dialog.update { Dialog.LinkSheet(form) }
                return@launch
            }
            val at = if (renaming) home.child(name) else file.path
            runAction(
                dev.niccc2007.filet.vfs.FileAction.WRITE,
                file.path,
                onDone = { _: Unit ->
                    if (renaming) _tabs.value.forEach { p -> p.noteGone(file.path); p.noteArrived(listOf(at)) }
                    toast("It opens ${dev.niccc2007.filet.links.LinkPaths.where(target)} now.")
                    refreshPanes()
                },
            ) {
                // Renamed first, then written under the new name: a failed rename leaves the old
                // link as it was rather than new content under an old name.
                if (renaming) {
                    graph.vfs.rename(file.path, name)
                    links.forget(file.path)
                }
                links.write(at, link)
            }
        }
    }

    /** Edit link on a held link: the details dialogue with what it says now. */
    fun editLink(file: VNode) {
        viewModelScope.launch {
            _dialog.update { Dialog.LinkSheet(editForm(file)) }
        }
    }

    /** The hold menu's Edit link, for the one selected link. */
    fun editLinkSelection() {
        val pane = focusedPane() ?: return
        val node = pane.selectedNodes().singleOrNull()?.takeIf { dev.niccc2007.filet.links.LinkFormat.isLink(it) } ?: return
        pane.clearSelection()
        editLink(node)
    }

    private suspend fun editForm(file: VNode): dev.niccc2007.filet.links.LinkForm {
        val link = (links.text(file.path) as? dev.niccc2007.filet.links.LinkText.Read)?.link
        val (target, dir) = when (val v = runCatching { links.view(file) }.getOrNull()) {
            is dev.niccc2007.filet.links.LinkView.Ok -> v.target.path to v.target.isDir
            is dev.niccc2007.filet.links.LinkView.Missing -> v.pointedAt to null
            is dev.niccc2007.filet.links.LinkView.Unreachable -> v.target to null
            else -> null to null
        }
        return dev.niccc2007.filet.links.LinkForm.edit(file, link, target, dir)
    }

    /** The dock's New link: its name first, then its details. */
    fun newLink() {
        val pane = focusedPane() ?: return
        val dest = pane.state.value.target ?: return
        creditUse(dest)
        viewModelScope.launch {
            val taken = withContext(Dispatchers.IO) { runCatching { graph.vfs.list(dest).map { it.name } }.getOrDefault(emptyList()) }
            _dialog.update { Dialog.NewLink(dest, dev.niccc2007.filet.links.LinkFormat.unique("New link", taken)) }
        }
    }

    /** New link's name, confirmed: the blank link file made, then the details dialogue for it. */
    fun createLink(into: dev.niccc2007.filet.vfs.VPath, typed: String) {
        _dialog.update { null }
        val name = dev.niccc2007.filet.links.LinkFormat.fileName(typed)
        viewModelScope.launch {
            val taken = withContext(Dispatchers.IO) { runCatching { graph.vfs.list(into).map { it.name } }.getOrDefault(emptyList()) }
            if (taken.any { it.equals(name, ignoreCase = true) }) {
                toast("There is already a $name here.")
                _dialog.update { Dialog.NewLink(into, dev.niccc2007.filet.links.LinkFormat.unique(name, taken)) }
                return@launch
            }
            val made = into.child(name)
            runAction(
                dev.niccc2007.filet.vfs.FileAction.CREATE_FILE,
                into,
                onDone = { node: VNode ->
                    _tabs.value.forEach { p -> p.noteArrived(listOf(made)) }
                    refreshPanes()
                    _dialog.update { Dialog.LinkSheet(dev.niccc2007.filet.links.LinkForm.new(node)) }
                },
            ) { graph.vfs.create(made, isDir = false) }
        }
    }

    /**
     * A tap on a link file: what it points at opens in place, and Back returns to the folder the
     * link is in. A new one asks where it points; a broken one offers to find it.
     */
    fun openLink(node: VNode, pane: PaneController? = focusedPane()) {
        viewModelScope.launch {
            when (val v = links.view(node)) {
                dev.niccc2007.filet.links.LinkView.Blank -> _dialog.update { Dialog.LinkSheet(dev.niccc2007.filet.links.LinkForm.new(node)) }
                dev.niccc2007.filet.links.LinkView.Unreadable ->
                    toast("Not a link Filet can read. Open with the text editor to see inside.")
                is dev.niccc2007.filet.links.LinkView.Missing -> _dialog.update { Dialog.BrokenLink(node) }
                is dev.niccc2007.filet.links.LinkView.Unreachable -> toast("Can't reach ${v.target.name} right now.")
                is dev.niccc2007.filet.links.LinkView.Ok -> {
                    val t = v.target
                    // A link to a link could lead back round to itself; one step is all it takes.
                    if (dev.niccc2007.filet.links.LinkFormat.isLink(t)) {
                        toast("It points at another link, which Filet does not follow.")
                        return@launch
                    }
                    openNode(t, pane = pane)
                    val q = v.link.query
                    if (v.link.kind == dev.niccc2007.filet.links.LinkKind.SEARCH && q != null) {
                        pane?.let { p ->
                            p.openSearch(true)
                            p.setReach(dev.niccc2007.filet.index.Reach.Subtree)
                            p.setQuery(q)
                        }
                    }
                }
            }
        }
    }

    /**
     * Point elsewhere, from a broken link or a link's details: the pick straight away, and then
     * the details dialogue with the new target in it, where Save writes it. One pick and one
     * dialogue for every way a link is pointed.
     */
    fun pointLinkElsewhere(file: VNode) {
        _dialog.update { null }
        viewModelScope.launch { pickLinkTarget(editForm(file)) }
    }

    /** A broken link's Find it: by its id, then by its name in the index. */
    fun findLinkTarget(file: VNode) {
        _dialog.update { null }
        viewModelScope.launch {
            val found = links.find(file)
            if (found == null) {
                toast("Not found. Point it elsewhere, or delete it.")
            } else {
                toast("Found at ${dev.niccc2007.filet.links.LinkPaths.where(found)}. The link opens it now.")
                refreshPanes()
            }
        }
    }

    fun deleteLink(file: VNode) {
        _dialog.update { null }
        confirmDeleteOf(listOf(file))
    }

    /**
     * A viewer was swiped to another file of its run.
     *
     * The request follows, so whatever asks "what is open" hears the file on screen rather than
     * the one first tapped. Not recorded in Recently opened: passing a photo on the way to
     * another is not opening it.
     */
    fun viewerMoved(run: dev.niccc2007.filet.handlers.ViewerRun) {
        val r = _openRequest.value ?: return
        val node = run.current
        val handler = if (FileKind.of(node) == FileKind.VIDEO) HandlerId.MEDIA else HandlerId.IMAGE
        _openRequest.value = r.copy(node = node, handler = handler, run = run)
    }

    /**
     * Open the full player on whatever is playing now.
     *
     * What the strip does when it is tapped. It goes through `OpenRequest` like every other
     * viewer rather than having a route of its own, so the player opens, closes and stacks
     * exactly as it does when a track is tapped in a folder - and the back gesture needs no
     * special case.
     */
    /**
     * Give a video being played as audio its picture back.
     *
     * Only the flag is flipped. The media host is already composed around this node, so
     * clearing it swaps the music face for the video screen in place - and that screen reads
     * the background player's position and takes the file over, so the picture resumes where
     * the sound got to rather than from the beginning.
     */
    fun openVideoOfTrack(track: dev.niccc2007.filet.playback.Track?) {
        graph.playback.watchAsVideo()
        val node = nodeOfTrack(track) ?: return
        // Also issued as an open, for the case where the music face was reached from the
        // strip on some other screen: the flag alone changes nothing if the host is not
        // already showing this file.
        _openRequest.value = OpenRequest(node, HandlerId.MEDIA)
    }

    fun maximisePlayer() {
        val node = nodeOfTrack(graph.playback.state.value.current) ?: return
        _openRequest.value = OpenRequest(node, HandlerId.MEDIA)
    }

    // ── handing a file to another app, and remembering which one ──

    private val _appPickerFor = MutableStateFlow<AppPick?>(null)

    /** Non-null while Filet is asking which installed app should open something. */
    val appPickerFor: StateFlow<AppPick?> = _appPickerFor.asStateFlow()

    fun dismissAppPicker() { _appPickerFor.value = null }

    /**
     * Hand the file to another app - the same one as last time, if there was one.
     *
     * The old code called `Intent.createChooser` and that is why "hand to another app" asked
     * every single time. Android runs that chooser and never says what was picked, so there
     * was nothing to remember. Filet lists the candidates itself now, launches the component
     * directly, and writes the answer down.
     *
     * @param force true to ask again even when an app is remembered - the "Open with" action,
     *   as opposed to a plain tap.
     */
    fun openExternally(node: VNode, force: Boolean = false) {
        val ext = node.extension
        val remembered = if (force) null else graph.registry.externalFor(ext)
        if (remembered != null && ExternalApps.resolves(graph.app, remembered)) {
            launchIn(node, remembered)
            return
        }
        // Remembered but gone - say so rather than silently reopening the picker, because
        // "it used to open in X" is the thing the user will be confused about.
        if (remembered != null) {
            graph.registry.clearExternal(ext)
            toast("${remembered.label} is no longer installed — pick another")
        }
        // A sound or picture Android has no decoder for - WMA, TIFF - comes here by default
        // rather than to a player that could only fail on it. Saying why, before asking where,
        // is the difference between "Filet refuses this" and "Filet sent this somewhere it will
        // play". Not on the explicit "another app" action, which is already that choice.
        if (!force) {
            dev.niccc2007.filet.vfs.types.FileTypes.notPlayableHere(ext, android.os.Build.VERSION.SDK_INT)?.let { toast(it) }
        }
        // A tap with no remembered app gets the one complete Open with - every Filet viewer
        // AND every app - not an apps-only list. `force` is the explicit "another app" action.
        if (force) askWhichApp(node) else openChooser(node)
    }

    /**
     * Raise Filet's own app list for this file.
     *
     * @param forceRemember non-null when the user has already said whether this should stick,
     *   so the sheet states the decision instead of asking for it a second time.
     */
    fun askWhichApp(node: VNode, forceRemember: Boolean? = null) {
        val mime = dev.niccc2007.filet.handlers.mimeOf(node)
        // Empty is a normal answer, not a refusal. Nothing declares a `.blend` or a `.sav`,
        // and the sheet's second tier - every launchable app - is exactly the case for it.
        // Turning that away with a toast was the dead end.
        val apps = ExternalApps.candidates(graph.app, mime)
        _appPickerFor.value = AppPick(node, apps, forceRemember)
    }

    /**
     * The user picked an app.
     *
     * @param remember write it into the per-extension defaults. Off unless the user ticked
     *   the box in the sheet - see [remembersByDefault]. Round 5 defaulted this on, which
     *   turned opening one file in one app once into a permanent routing rule.
     */
    fun openWithApp(node: VNode, app: ExternalApp, remember: Boolean) {
        _appPickerFor.value = null
        if (remember && node.extension.isNotEmpty()) {
            // alsoRoute only when the handler already says EXTERNAL. Answering "open this one
            // in VLC" should not silently stop Filet's own player being the default for mp4.
            val routed = graph.registry.handlerForExtension(node.extension) == HandlerId.EXTERNAL
            graph.registry.setExternal(node.extension, app, alsoRoute = routed)
        }
        launchIn(node, app)
    }

    /**
     * Every hand-off to another app's viewer comes through here, so a Locker file asks first (see
     * [leaving]); "Copy them out first" hands over the copy instead.
     */
    private fun launchIn(node: VNode, app: ExternalApp) {
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.OPEN, listOf(node)) { handed ->
            handed.firstOrNull()?.let { launchInNow(it, app) }
        }
    }

    private fun launchInNow(node: VNode, app: ExternalApp) {
        viewModelScope.launch {
            val mime = dev.niccc2007.filet.handlers.mimeOf(node)
            val media = mime.startsWith("video/") || mime.startsWith("audio/")
            val uri = runCatching { localUriForShare(node, link = media) }.getOrNull()
            if (uri == null) { toast("This file cannot be handed to another app."); return@launch }
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(uri, dev.niccc2007.filet.handlers.mimeOf(node))
                .setComponent(app.component)
                .addFlags(
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                )
            val cb = onIntent
            if (cb == null) { toast("Cannot open another app right now."); return@launch }
            // An explicit component that refuses the intent throws rather than showing a
            // chooser, so the failure has to be caught and named here.
            runCatching { cb(i) }.onFailure {
                graph.registry.clearExternal(node.extension)
                toast("${app.label} would not open it — that default is cleared")
            }
        }
    }

    fun shareOne(node: VNode) {
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.SEND, listOf(node)) { handed ->
            val cb = onShare
            if (cb == null) toast("Sharing is unavailable.") else cb(handed)
        }
    }

    /**
     * What a Share press is asking about, or null when nothing is asking.
     *
     * Bug identified, twice over. The first time it was the viewers handing straight to
     * Android's share sheet, so Filet's own network share - a link any browser here can open,
     * with nothing installed at the other end - was the one destination the button could not
     * reach. That was fixed for the viewers and only for the viewers: four other Share
     * presses still went straight past the chooser, and the reported one was the New files
     * row, where the whole point is that a file just arrived and you want to pass it on.
     *
     * So it is a held REQUEST rather than a held node now. Two reasons, and the second is the
     * one that matters:
     *  - a selection is a list, and the chooser had no way to express one
     *  - the targets travel WITH the ask. The sheet used to call `shareTargets(local = true)`
     *    with the flag hardcoded, which was true by luck because the only caller had already
     *    checked it. Any new caller would have been offered a network share for a file inside
     *    an archive, which has nothing to serve and fails after being chosen (R1).
     */
    data class ShareAsk(
        val items: List<VNode>,
        val targets: List<dev.niccc2007.filet.handlers.ShareTarget>,
        /** Asked from the selection bar, so a way that sends the selection off also ends it. */
        val fromSelection: Boolean = false,
    ) {
        /** How many of [items] are files: what Send to can hand over. */
        val files: Int get() = items.count { !it.isDir }

        /** What to call this on the sheet: the file, or how many of them. */
        val title: String get() = when {
            items.size == 1 -> items.first().name
            files == items.size -> "${items.size} files"
            files == 0 -> "${items.size} folders"
            else -> "${items.size} items"
        }
    }

    private val _shareChoice = MutableStateFlow<ShareAsk?>(null)
    val shareChoice: StateFlow<ShareAsk?> = _shareChoice.asStateFlow()

    /**
     * Share these, asking how only when there is a real choice.
     *
     * The single entry point for every Share press in the app that has no submenu beside it,
     * the selection bar's among them: they all open the one share dialogue, `ShareSheet`, with
     * the ways `shareTargets` gives, which are the ways the Share submenu gives.
     *
     * Folders are kept. Portal, Fast share and the Share page all take a folder; only Send to
     * cannot, and it says how many files it will hand over. Folders used to be dropped before
     * the ways were chosen, so a folder on its own answered "Select a file to share" while the
     * menu beside it offered three ways to share that folder.
     *
     * **Every item has to be local for the ways that serve from this phone, not merely one of
     * them.** See [dev.niccc2007.filet.handlers.shareTargets].
     *
     * A Locker file is offered every way: each one asks before it goes, at its own door (see
     * [leaving]), so no menu needs to know about the Locker to be safe.
     */
    fun share(items: List<VNode>, fromSelection: Boolean = false) {
        if (items.isEmpty()) { toast("Select something to share."); return }
        val files = items.count { !it.isDir }
        val local = items.all(::servesFromHere)
        val targets = dev.niccc2007.filet.handlers.shareTargets(files, items.size - files, local)
        val ask = ShareAsk(items, targets, fromSelection)
        _shareChoice.value = ask
        // A menu over one way is a tap nobody asked for.
        targets.singleOrNull()?.let { shareVia(it) }
    }

    /** One file. */
    fun share(node: VNode) = share(listOf(node))

    fun dismissShareChoice() { _shareChoice.value = null }

    fun shareVia(target: dev.niccc2007.filet.handlers.ShareTarget) {
        val ask = _shareChoice.value ?: return
        _shareChoice.value = null
        // The way the same rows end a selection when they run from the Share submenu: Filet's
        // own ways send it off and close it, Send to leaves it, as Send always did.
        if (ask.fromSelection && target != dev.niccc2007.filet.handlers.ShareTarget.APPS) {
            focusedPane()?.clearSelection()
        }
        when (target) {
            dev.niccc2007.filet.handlers.ShareTarget.APPS -> shareToApps(ask.items.filterNot { it.isDir })
            // All at once, with one toast. It was one toast per file.
            dev.niccc2007.filet.handlers.ShareTarget.NETWORK -> shareNearby(ask.items)
            dev.niccc2007.filet.handlers.ShareTarget.FAST -> openFastShare(ask.items)
            dev.niccc2007.filet.handlers.ShareTarget.PORTAL -> portalSend(ask.items)
        }
    }

    /**
     * Whether this phone can serve [node] itself, to a browser or a Filet nearby: a real path, or
     * the Locker, which is read through Filet while it is open and not at all once it locks.
     */
    private fun servesFromHere(node: VNode): Boolean = graph.vfs.osPath(node.path) != null || lockerPrivate(node)

    /**
     * Straight to Android's sheet, with no question of which way. For buttons that say that is
     * what they do. A Locker file still asks first (see [leaving]).
     */
    fun shareToApps(items: List<VNode>) {
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.SEND, items) { handed ->
            onShare?.invoke(handed) ?: toast("Sharing is unavailable right now.")
        }
    }

    // ── file content, for the viewers ──

    /**
     * Blocking, and every caller is already on an IO dispatcher - the viewers all are.
     *
     * The `runBlocking` names IO explicitly rather than inheriting the caller's context, so
     * opening the stream is off the main thread even if a future caller forgets. The READS that
     * follow are still the caller's, which is what the contract above is about.
     */
    fun openRead(node: VNode): java.io.InputStream =
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            graph.vfs.openRead(node.path)
        }

    /**
     * A local file holding [node]'s bytes, for the readers that cannot take a stream.
     *
     * The work is `LocalCopy`'s: rule R3 keeps `java.io.File` out of this layer, and
     * `check-r3.mjs` refused the first version of this, which did the copying here. It was
     * right to - "give me a local copy of this" is a storage operation, and it belongs beside
     * the staging it shares a cache directory with.
     *
     * The REFUSAL is still said here, because a toast is this layer's job and a size limit the
     * other layer enforces is a null that somebody has to explain.
     */
    val localCopy: dev.niccc2007.filet.ops.LocalCopy get() = graph.localCopy

    /** An Opening row for [node] if its open runs long. See OpenWatch; end it with done or failed. */
    fun beginOpening(node: VNode): dev.niccc2007.filet.jobs.OpenWatch.Opening =
        graph.opens.begin(node.name, from = node.path.toString())

    /**
     * Say why a reader got nothing, which is this layer's half of the job.
     *
     * The first version of this returned the file, and `check-r3.mjs` refused it a second
     * time - correctly, and for a subtler reason than the first. Doing the copying here was
     * the obvious violation; naming `java.io.File` in a signature is the quieter one, and it
     * is the one that matters, because a handle that can be passed up a layer WILL be, and
     * then the rule is about where the import is rather than where the filesystem is touched.
     *
     * So the reader asks `LocalCopy` directly and this only explains a failure, which needs a
     * size and a name and no file at all.
     */
    fun sayWhyNoCopy(node: VNode) {
        if (node.size > dev.niccc2007.filet.ops.LocalCopy.MAX_BYTES) {
            toast("${node.name} is too large to open this way.")
        } else {
            toast("${node.name} could not be opened from where it is.")
        }
    }

    /**
     * The encoding each text file was read in, by path, so a save writes it back the same way: a
     * UTF-16 file stays UTF-16 and a byte order mark stays. See TextCodec.
     */
    private val textEncodings = java.util.concurrent.ConcurrentHashMap<String, dev.niccc2007.filet.text.TextCodec.Encoding>()

    /** [text] as the file at [path] holds text: the encoding it was read in, or UTF-8. */
    private fun textBytes(path: VPath, text: String): ByteArray =
        dev.niccc2007.filet.text.TextCodec.encode(text, textEncodings[path.toString()] ?: dev.niccc2007.filet.text.TextCodec.Encoding.UTF8)

    suspend fun readText(node: VNode): String =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val read = dev.niccc2007.filet.text.TextCodec.decode(graph.vfs.openRead(node.path).use { it.readBytes() })
            textEncodings[node.path.toString()] = read.encoding
            read.text
        }

    /**
     * A save of a file that lives inside an archive, waiting on the choice.
     *
     * Null when no such save is pending. Held rather than resolved immediately because the
     * answer is the user's: updating a 7z rewrites the whole thing, and that is a decision, not
     * a detail.
     */
    private val _archiveSave = MutableStateFlow<PendingArchiveSave?>(null)
    val archiveSave: StateFlow<PendingArchiveSave?> = _archiveSave.asStateFlow()

    class PendingArchiveSave(
        val node: VNode,
        val text: String,
        /** The bytes to save, streamed: big-file mode, whose text is never whole in memory. */
        val stream: (() -> java.io.InputStream)? = null,
        val archiveName: String,
        /** What updating the archive would cost, in a sentence. */
        val cost: String,
        /** Non-null when the archive cannot hold the edit at all - then only the other way out. */
        val refusal: String?,
        val busy: Boolean = false,
        val onSaved: () -> Unit,
    )

    /** Update the archive in place, having shown what it costs. */
    fun confirmArchiveSave() {
        val pending = _archiveSave.value ?: return
        if (pending.refusal != null) return
        _archiveSave.value = PendingArchiveSave(
            pending.node, pending.text, pending.stream, pending.archiveName, pending.cost, null, true, pending.onSaved,
        )
        viewModelScope.launch {
            // No Stop on a save, on purpose: it writes over the file in place, and a save stopped
            // half way is the file cut short. It takes as long as writing one text file does.
            val id = ledger.start("Saving into", pending.archiveName, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val stream = pending.stream
                    val bytes = if (stream == null) textBytes(pending.node.path, pending.text) else null
                    // An encrypted zip is saved into with the password that opened the file.
                    val password = dev.niccc2007.filet.ops.ArchiveKeyring.held(pending.node.path)
                    try {
                        ArchiveEdits.replace(pending.node.path, graph.stagedArchiveDirs(), password) {
                            stream?.invoke() ?: java.io.ByteArrayInputStream(bytes!!)
                        }
                    } finally {
                        password?.fill('\u0000')
                    }
                }
            }.onSuccess {
                ledger.finish(id)
                _archiveSave.value = null
                pending.onSaved()
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved into ${pending.archiveName}")
                refreshPanes()
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                _archiveSave.value = null
                toast("Could not save: $why")
            }
        }
    }

    /**
     * The other answer, and the one that is offered for every format including the ones that
     * cannot be written at all: put the edited file somewhere else and leave the archive alone.
     */
    fun saveArchiveMemberElsewhere() {
        val pending = _archiveSave.value ?: return
        _archiveSave.value = null
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Save ${pending.node.name} to",
                dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "Save here",
                // Beside the archive it came out of: the one pick that starts in a place.
                start = dev.niccc2007.filet.pick.PickSpec.besideArchive(pending.node.path),
                verb = "save",
                subject = pending.node.name,
            ),
        ) pick@{ r ->
            val folder = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            viewModelScope.launch {
                val id = ledger.start("Saving", pending.node.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
                runCatching {
                    val taken = kotlinx.coroutines.withContext(Dispatchers.IO) {
                        runCatching { graph.vfs.list(folder).map { it.name }.toHashSet() }
                            .getOrDefault(hashSetOf())
                    }
                    // Never silently over something already there. The whole reason somebody
                    // picks this option is that they did not want to overwrite anything.
                    val name = freeName(pending.node.name, taken)
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        graph.vfs.create(folder.child(name), isDir = false)
                        graph.vfs.openWrite(folder.child(name)).useWhole {
                            it.write(textBytes(pending.node.path, pending.text))
                        }
                    }
                    name
                }.onSuccess { name ->
                    ledger.finish(id)
                    pending.onSaved()
                    ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved as $name")
                    refreshPanes()
                }.onFailure {
                    val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                    ledger.fail(id, why)
                    toast("Could not save: $why")
                }
            }
        }
    }

    fun cancelArchiveSave() { _archiveSave.value = null }

    /** `notes.txt` -> `notes (2).txt`, counting up until nothing is in the way. */
    private fun freeName(name: String, taken: Set<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot <= 0) name else name.substring(0, dot)
        val ext = if (dot <= 0) "" else name.substring(dot)
        var n = 2
        while ("$stem ($n)$ext" in taken) n++
        return "$stem ($n)$ext"
    }

    /**
     * Write pending byte edits into a file.
     *
     * Read-modify-write, because there is no partial write to a mounted share and none through a
     * document provider either. That is why there is a ceiling and why it is checked here, before
     * anything is read, rather than discovered when a phone runs out of memory holding two copies
     * of the file.
     *
     * The edits are applied to the bytes that were actually read back, not to the page the screen
     * happened to be showing. A hex editor that writes what it last drew would write whatever was
     * on screen over whatever the file became if anything else touched it in between.
     */
    fun saveBytes(node: VNode, edits: dev.niccc2007.filet.handlers.HexEdits, onSaved: () -> Unit) {
        if (edits.isEmpty) return
        if (node.size > dev.niccc2007.filet.handlers.HexEdits.MAX_PATCH_BYTES) {
            toast(
                "Too large to patch: saving rewrites the whole file, and this one is " +
                    humanSize(node.size) + ".",
            )
            return
        }
        viewModelScope.launch {
            val written = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val original = graph.vfs.openRead(node.path).use { it.readBytes() }
                    val patched = edits.applyTo(original, bufferStart = 0L)
                    graph.vfs.openWrite(node.path).useWhole { it.write(patched) }
                    patched.size
                }
            }
            written
                .onSuccess {
                    dev.niccc2007.filet.log.FiletLog.i(
                        "hex", "wrote " + edits.count + " byte edit(s) to " + node.path,
                    )
                    toast("Saved " + edits.count + " change" + if (edits.count == 1) "" else "s")
                    onSaved()
                }
                .onFailure {
                    dev.niccc2007.filet.log.FiletLog.e("hex", "could not patch " + node.path, it)
                    // A refusal from the far end gets the dialogue that says what to do about it;
                    // anything else is an ordinary failure and says what went wrong.
                    val denial = dev.niccc2007.filet.vfs.ActionGate.fromFailure(
                        dev.niccc2007.filet.vfs.FileAction.WRITE,
                        node.path,
                        it,
                        remote = graph.vfs.isRemote(node.path),
                    )
                    if (denial != null) showDenial(denial)
                    else toast("Could not save: " + dev.niccc2007.filet.ops.FileOperations.readable(it))
                }
        }
    }

    /**
     * Whether the one selected file is a format whose metadata Filet knows anything about.
     *
     * Read-only formats count: the screen can still say what it found and why it cannot write it
     * back, which is more useful than the action not being there.
     */
    fun selectionHasMetadata(): Boolean {
        val items = focusedPane()?.selectedNodes().orEmpty()
        val one = items.singleOrNull() ?: return false
        if (one.isDir) return false
        return dev.niccc2007.filet.metadata.MetadataSupport.forExtension(one.extension).isNotEmpty()
    }

    /** Open the metadata screen on the one selected file. */
    fun metadataForSelection() {
        val one = focusedPane()?.selectedNodes().orEmpty().singleOrNull() ?: return
        openWith(one, dev.niccc2007.filet.handlers.HandlerId.METADATA, remember = false)
    }

    /** Everything this file's container already carries. */
    suspend fun readMetadata(node: VNode): List<Pair<String, String>> =
        graph.metadata.read(node.path)

    /** What this file's metadata is written as, by its bytes rather than its name. */
    suspend fun metadataKind(node: VNode): dev.niccc2007.filet.metadata.MetadataStore.Kind =
        graph.metadata.kindOf(node.path)

    /**
     * Write the fields back, optionally keeping a copy of the file first.
     *
     * Field by field, because that is the store's unit of work and it verifies each write by
     * reading it back. A failure part way therefore leaves the earlier fields written, which is
     * why the backup is offered and why it is taken BEFORE anything is touched rather than as a
     * rollback afterwards - there is no rollback for a rewritten container.
     */
    fun writeMetadata(
        node: VNode,
        fields: List<Pair<String, String>>,
        backup: Boolean,
        /** True when the attached picture was replaced or removed; [cover] is then the new one. */
        coverChanged: Boolean = false,
        /** The picture to attach, or null to remove it. Only read when [coverChanged]. */
        cover: dev.niccc2007.filet.metadata.Cover? = null,
        onDone: () -> Unit,
    ) {
        viewModelScope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    if (backup) {
                        val copy = node.path.parent?.child(node.name + ".bak")
                        if (copy != null) {
                            graph.vfs.openRead(node.path).use { input ->
                                graph.vfs.openWrite(copy).useWhole { input.copyTo(it) }
                            }
                        }
                    }
                    var written = 0
                    var refusal: String? = null
                    var failure: String? = null
                    // The picture is one more edit, written after the backup like the fields.
                    val edits: List<suspend () -> dev.niccc2007.filet.metadata.MetadataStore.Result> =
                        fields.map { (key, value) -> suspend { graph.metadata.put(node.path, key, value) } } +
                            (if (coverChanged) listOf(suspend { graph.metadata.putCover(node.path, cover) }) else emptyList())
                    for (edit in edits) {
                        when (val r = edit()) {
                            is dev.niccc2007.filet.metadata.MetadataStore.Result.Ok -> written++
                            // A refusal is the format's answer and worth saying out loud. The
                            // old version counted it as "nothing changed", so a field the
                            // container cannot hold looked exactly like a field that was
                            // already correct - which is how somebody types a value four times.
                            is dev.niccc2007.filet.metadata.MetadataStore.Result.Refused ->
                                if (refusal == null) refusal = r.why
                            is dev.niccc2007.filet.metadata.MetadataStore.Result.Failed ->
                                if (failure == null) failure = r.why
                            dev.niccc2007.filet.metadata.MetadataStore.Result.Unchanged -> Unit
                        }
                    }
                    // Bug identified here: a saved tag never reached the media index, so the
                    // library kept the old artist and album until something rescanned the file.
                    // graph.wrote is the one door that tells the index and the folder sizes.
                    if (written > 0) graph.wrote(listOf(node.path))
                    Triple(written, refusal, failure)
                }
            }
            onDone()
            result
                .onSuccess { (written, refusal, failure) ->
                    dev.niccc2007.filet.log.FiletLog.i(
                        "metadata",
                        "wrote " + written + " field(s) to " + node.path +
                            (if (refusal != null) " (refused: " + refusal + ")" else "") +
                            (if (failure != null) " (failed: " + failure + ")" else ""),
                    )
                    toast(
                        when {
                            failure != null -> failure
                            refusal != null && written == 0 -> refusal
                            refusal != null -> "Saved " + written + ", and one field was refused"
                            written == 0 -> "Nothing changed"
                            else -> "Saved " + written + " field" + if (written == 1) "" else "s"
                        },
                    )
                    refreshPanes()
                }
                .onFailure {
                    dev.niccc2007.filet.log.FiletLog.e("metadata", "could not write ${node.path}", it)
                    toast("Could not write metadata: " + dev.niccc2007.filet.ops.FileOperations.readable(it))
                }
        }
    }

    /** The attached picture this file carries, if its container has one. */
    suspend fun readCover(node: VNode): dev.niccc2007.filet.metadata.Cover? =
        graph.metadata.cover(node.path)

    /**
     * Pick an image with Filet itself for the attached picture, and check it - but write
     * nothing: the picture waits for Save like every other edit (see [writeMetadata]).
     *
     * The size check is here rather than in the store because it is about taste, not safety: a
     * cover is carried inside every copy of the file forever, and a 12 MP photo pasted in as
     * album art makes a four-minute song bigger than the album.
     *
     * @param onPicked the picture, or null when nothing was picked or it was refused.
     */
    fun pickCover(node: VNode, onPicked: (dev.niccc2007.filet.metadata.Cover?) -> Unit) {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Choose a picture for " + node.name,
                dev.niccc2007.filet.pick.PickSpec.Want.FILE,
                dev.niccc2007.filet.pick.PickFilter.PICTURES,
                subject = node.name,
            ),
        ) pick@{ r ->
            val picked = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            if (picked == null) {
                // Backed out: nothing attached, and the screen's buttons come back.
                onPicked(null)
                return@pick
            }
            viewModelScope.launch {
                val bytes = runCatching {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        graph.vfs.openRead(picked).use { it.readBytes() }
                    }
                }.getOrNull()
                if (bytes == null) {
                    toast("Could not read that picture.")
                    onPicked(null)
                    return@launch
                }
                if (dev.niccc2007.filet.metadata.Cover.sniff(bytes) == null) {
                    toast("That is not an image Filet recognises, so it was not attached.")
                    onPicked(null)
                    return@launch
                }
                if (bytes.size > MAX_COVER_BYTES) {
                    toast(
                        "That picture is " + humanSize(bytes.size.toLong()) + ". Cover art is " +
                            "carried inside the file itself, so Filet keeps it under " +
                            humanSize(MAX_COVER_BYTES.toLong()) + ".",
                    )
                    onPicked(null)
                    return@launch
                }
                onPicked(dev.niccc2007.filet.metadata.Cover.of(bytes))
            }
        }
    }

    /** Save the attached picture as a file of its own, beside the one it came out of. */
    fun extractCover(node: VNode, onDone: () -> Unit) {
        viewModelScope.launch {
            val written = graph.metadata.extractCover(node.path)
            if (written == null) {
                toast("There is no picture in this file to extract.")
            } else {
                dev.niccc2007.filet.log.FiletLog.i("metadata", "extracted cover to " + written)
                toast("Saved " + written.name)
                refreshPanes()
            }
            onDone()
        }
    }

    /** One sentence for whatever the store answered, so every cover action reports the same way. */
    private fun report(result: dev.niccc2007.filet.metadata.MetadataStore.Result, done: String) {
        when (result) {
            is dev.niccc2007.filet.metadata.MetadataStore.Result.Ok -> {
                dev.niccc2007.filet.log.FiletLog.i("metadata", done.lowercase())
                toast(done)
                refreshPanes()
            }
            dev.niccc2007.filet.metadata.MetadataStore.Result.Unchanged -> toast("Nothing changed")
            is dev.niccc2007.filet.metadata.MetadataStore.Result.Refused -> toast(result.why)
            is dev.niccc2007.filet.metadata.MetadataStore.Result.Failed -> toast(result.why)
        }
    }

    /**
     * Replace [node]'s bytes without a moment where a failure can truncate it: written beside it,
     * read back and checked, then swapped in. See `SafeReplace`. Throws on failure, original intact.
     */
    suspend fun replaceVerified(node: VNode, bytes: ByteArray, verify: (ByteArray) -> Unit) {
        val folder = node.path.parent ?: throw IllegalStateException("There is nowhere to save this.")
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            dev.niccc2007.filet.docs.SafeReplace.replace(
                dev.niccc2007.filet.docs.VfsSiblings(graph.vfs, folder), node.name, bytes, verify,
            )
        }
        refreshPanes()
    }

    /**
     * Save into an archive waits on the choice (update the archive, or save somewhere else):
     * [text], or [stream] for big-file mode, whose text is never whole in memory.
     */
    private fun askArchiveSave(node: VNode, text: String, stream: (() -> java.io.InputStream)?, onSaved: () -> Unit) {
        viewModelScope.launch {
                val refusal = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching {
                        ArchiveEdits.refusalFor(node.path, graph.stagedArchiveDirs(), unlocked = dev.niccc2007.filet.ops.ArchiveKeyring.holds(node.path))
                    }.getOrElse { it.message }
                }
                val cost = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching { EditCosts.describe(ArchiveEdits.costOf(node.path)) }
                        .getOrElse { "Filet could not read this archive well enough to say what a save would cost." }
                }
                _archiveSave.value = PendingArchiveSave(
                    node = node,
                    text = text,
                    stream = stream,
                    archiveName = ArchiveEdits.archiveName(node.path),
                    cost = cost,
                    refusal = refusal,
                    onSaved = onSaved,
                )
            }
    }

    /**
     * Big-file mode's Save over the file: the whole document streamed beside it, read back against
     * the document, and swapped in (SafeReplace.replaceStreamed). [progress] hears bytes written,
     * from the writing thread. A file in an archive asks first, as any save into one does.
     */
    fun saveBig(
        node: VNode,
        text: dev.niccc2007.filet.text.big.BigText,
        progress: (Long) -> Unit,
        onFailed: () -> Unit = {},
        onSaved: () -> Unit,
    ) {
        if (ArchiveEdits.isMember(node.path)) {
            askArchiveSave(node, "", { text.stream() }, onSaved)
            return
        }
        val folder = node.path.parent ?: return run { onFailed(); toast("Could not save: this file has no folder to save beside.") }
        viewModelScope.launch {
            val id = ledger.start("Saving", node.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                dev.niccc2007.filet.docs.SafeReplace.replaceStreamed(
                    dev.niccc2007.filet.docs.VfsSiblings(graph.vfs, folder),
                    node.name,
                    write = { out -> text.save(out, progress) },
                    check = { back -> dev.niccc2007.filet.handlers.big.BigCheck.same(text.stream(), back) },
                )
            }.onSuccess {
                ledger.finish(id)
                onSaved()
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved")
                refreshPanes()
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                onFailed()
                toast("Could not save: $why")
            }
        }
    }

    /**
     * Bytes [from] until [to] of a big document (the whole of it for Save as new) written to
     * [target], a new file or over the one there, through the same written-beside path.
     */
    fun saveBigAs(
        text: dev.niccc2007.filet.text.big.BigText,
        from: Long,
        to: Long,
        target: VPath,
        progress: (Long) -> Unit,
        onFailed: () -> Unit = {},
        onSaved: (VNode) -> Unit,
    ) {
        val folder = target.parent ?: return run { onFailed(); toast("Could not save: no folder to save in.") }
        val whole = from == 0L && to == text.doc.length
        viewModelScope.launch {
            val id = ledger.start("Saving", target.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                val write: (java.io.OutputStream) -> Boolean = { out ->
                    if (whole) text.save(out, progress) else text.writeRange(from, to, out, progress)
                }
                val exists = kotlinx.coroutines.withContext(Dispatchers.IO) { graph.vfs.stat(target) } != null
                if (exists) {
                    dev.niccc2007.filet.docs.SafeReplace.replaceStreamed(
                        dev.niccc2007.filet.docs.VfsSiblings(graph.vfs, folder), target.name, write,
                    ) { back ->
                        val expect = if (whole) text.stream() else dev.niccc2007.filet.handlers.big.BigCheck.range(text, from, to)
                        dev.niccc2007.filet.handlers.big.BigCheck.same(expect, back)
                    }
                } else {
                    kotlinx.coroutines.withContext(Dispatchers.IO) { graph.vfs.openWrite(target).useWhole { write(it) } }
                }
                kotlinx.coroutines.withContext(Dispatchers.IO) { graph.vfs.stat(target) }
                    ?: error("The new file could not be found after writing it.")
            }.onSuccess { made ->
                ledger.finish(id)
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved as " + target.name)
                refreshPanes()
                onSaved(made)
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                onFailed()
                toast("Could not save: $why")
            }
        }
    }

    fun saveText(node: VNode, text: String, onSaved: () -> Unit) {
        // A file inside an archive cannot simply be written to - the provider refuses, and it
        // is right to. This is the prompt instead: update the archive, or put the
        // edited file somewhere else.
        if (ArchiveEdits.isMember(node.path)) {
            askArchiveSave(node, text, null, onSaved)
            return
        }
        viewModelScope.launch {
            val id = ledger.start("Saving", node.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                val bytes = textBytes(node.path, text)
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val folder = node.path.parent
                    // Bug identified here: this was `openWrite(node.path)`, which TRUNCATES
                    // before it writes. A failure part-way - storage full, a share dropping, the
                    // process killed - left the file empty or half written, and the thing
                    // destroyed was the document somebody had just been editing. Saving must
                    // not be able to lose the file being saved, so it goes beside, is read
                    // back, and is swapped in. Same path the office editor uses.
                    if (folder == null) {
                        graph.vfs.openWrite(node.path).useWhole { it.write(bytes) }
                    } else {
                        dev.niccc2007.filet.docs.SafeReplace.replace(
                            dev.niccc2007.filet.docs.VfsSiblings(graph.vfs, folder),
                            node.name,
                            bytes,
                        ) { back ->
                            // Cheap and worth it: a short write is the failure this guards
                            // against, and length is what proves it did not happen.
                            require(back.size == bytes.size) {
                                "The saved copy is " + back.size + " bytes, not " + bytes.size + "."
                            }
                        }
                    }
                }
            }.onSuccess {
                ledger.finish(id)
                onSaved()
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved")
                refreshPanes()
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                toast("Could not save: $why")
            }
        }
    }

    /**
     * The file with [edits] applied, written to [target]: a new file, or over the one there through
     * the same written-beside path a picture takes. The file the bytes came from is not touched.
     * [onSaved] is given the new file, for the hex editor to go on with.
     */
    fun saveBytesAs(
        node: VNode,
        edits: dev.niccc2007.filet.handlers.HexEdits,
        target: VPath,
        onSaved: (VNode) -> Unit,
    ) {
        if (node.size > dev.niccc2007.filet.handlers.HexEdits.MAX_PATCH_BYTES) {
            toast("Too large to save as new: this one is " + humanSize(node.size) + ".")
            return
        }
        viewModelScope.launch {
            val id = ledger.start("Saving", target.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                val bytes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    edits.applyTo(graph.vfs.openRead(node.path).use { it.readBytes() }, bufferStart = 0L)
                }
                writePicture(target, bytes) { back ->
                    require(back.size == bytes.size) { "The saved copy is " + back.size + " bytes, not " + bytes.size + "." }
                }
                kotlinx.coroutines.withContext(Dispatchers.IO) { graph.vfs.stat(target) }
                    ?: error("The new file could not be found after writing it.")
            }.onSuccess { made ->
                ledger.finish(id)
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved as " + target.name)
                refreshPanes()
                onSaved(made)
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                toast("Could not save: $why")
            }
        }
    }

    /**
     * Write [text] to [target]: a new file, or over the one there through the same written-beside
     * path a picture takes. [onSaved] is given the file as it now stands, for the editor to go on
     * with. [like] is the file the text came from: the copy is written in its encoding.
     */
    fun saveTextAs(target: VPath, text: String, like: VPath? = null, onSaved: (VNode) -> Unit) {
        viewModelScope.launch {
            val id = ledger.start("Saving", target.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                like?.let { from -> textEncodings[from.toString()]?.let { textEncodings[target.toString()] = it } }
                val bytes = textBytes(target, text)
                writePicture(target, bytes) { back ->
                    require(back.size == bytes.size) { "The saved copy is " + back.size + " bytes, not " + bytes.size + "." }
                }
                kotlinx.coroutines.withContext(Dispatchers.IO) { graph.vfs.stat(target) }
                    ?: error("The new file could not be found after writing it.")
            }.onSuccess { made ->
                ledger.finish(id)
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, "Saved as " + target.name)
                refreshPanes()
                onSaved(made)
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                toast("Could not save: $why")
            }
        }
    }

    /**
     * Ask where to save a new picture made from [node], and under what name.
     *
     * The picker's save mode (`PickSpec.Want.SAVE`): it opens in [node]'s folder offering the
     * name [editedName] would have picked, and the answer is a path that may already exist - the
     * card has said "Replace" before the confirm if it does.
     *
     * @param extension what the new file will be. It decides the name offered, which files in
     *   the folder can be tapped to take their name, and the extension a typed name is given.
     */
    fun chooseSaveAs(node: VNode, extension: String, onChosen: (VPath) -> Unit) {
        val folder = node.path.parent
        viewModelScope.launch {
            val taken = if (folder == null) HashSet() else kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { graph.vfs.list(folder).map { it.name }.toHashSet() }.getOrDefault(HashSet())
            }
            pick(
                dev.niccc2007.filet.pick.PickSpec(
                    title = "Choose where to save a copy of " + node.name,
                    want = dev.niccc2007.filet.pick.PickSpec.Want.SAVE,
                    accept = dev.niccc2007.filet.pick.PickFilter.Extensions(
                        dev.niccc2007.filet.pick.PickName.sameKind(extension),
                        "a .$extension file",
                    ),
                    name = editedName(node.name, extension) { it in taken },
                    saveExtension = extension,
                    verb = "save",
                    subject = "a copy of " + node.name,
                ),
            ) { result ->
                if (result is dev.niccc2007.filet.pick.PickResult.Picked) onChosen(result.first)
            }
        }
    }

    /** [bytes] as the new file [target], or over the one there as any save goes. The file as it then stands. */
    suspend fun writeNew(target: VPath, bytes: ByteArray, verify: (ByteArray) -> Unit): VNode {
        writePicture(target, bytes, verify)
        refreshPanes()
        return kotlinx.coroutines.withContext(Dispatchers.IO) { graph.vfs.stat(target) } ?: error("The new file could not be found after writing it.")
    }

    /** [path] with a name ending in what the bytes are, for a new file; an original keeps its name. */
    private fun named(path: VPath, extension: String, isNew: Boolean): VPath {
        if (!isNew) return path
        val parent = path.parent ?: return path
        return parent.child(dev.niccc2007.filet.pick.PickName.fitted(path.name, extension))
    }

    /**
     * Put a picture's bytes at [target]. A new file is written straight; one that exists is
     * replaced through the written-beside, read-back, swapped-in path (`SafeReplace`), so a
     * failure at any step leaves it as it was.
     */
    private suspend fun writePicture(target: VPath, bytes: ByteArray, verify: (ByteArray) -> Unit = {}) {
        val folder = target.parent ?: error("There is nowhere to save this.")
        writeBlockReason(folder)?.let { error(it) }
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (graph.vfs.stat(target) != null) {
                dev.niccc2007.filet.docs.SafeReplace.replace(
                    dev.niccc2007.filet.docs.VfsSiblings(graph.vfs, folder), target.name, bytes, verify,
                )
            } else {
                graph.vfs.openWrite(target).useWhole { it.write(bytes) }
            }
        }
    }

    /**
     * After a picture is written: its old thumbnails dropped, the gallery told, the panes re-read.
     *
     * The gallery has to be told by hand. A picture written straight through the filesystem is
     * seen by no file operation, so nothing else announces it - which is how an edited copy came
     * to be on the disk and in no gallery at all, and a turn saved over a photo still showed the
     * old way up there.
     */
    private fun pictureWritten(target: VPath) {
        dev.niccc2007.filet.media.Thumbnails.forget(graph.app, target)
        graph.wrote(listOf(target))
        refreshPanes()
    }

    /**
     * Save the turn the picture viewer is showing: over the original, or to [to].
     *
     * Read from the FILE rather than from the screen, so a turn never costs resolution - the
     * viewer's copy is scaled down to fit the phone. `PictureTurn` decides what each format
     * allows; for a JPEG it is one number in the file, every pixel untouched.
     *
     * @param quarters clockwise, 1 to 3.
     * @param to where a new file goes, from [chooseSaveAs]; null replaces the original.
     * @param onDone whether it was saved, so the viewer can stop waiting either way.
     */
    fun saveTurnedPicture(node: VNode, quarters: Int, to: VPath?, onDone: (Boolean) -> Unit) {
        var target = to ?: node.path
        viewModelScope.launch {
            val id = ledger.start("Saving", target.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                // The whole file is held twice at the peak, the original and the turned copy.
                if (node.size > TURN_MAX_BYTES) error("This picture is too large to turn here.")
                val bytes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    graph.vfs.openRead(node.path).use { it.readBytes() }
                }
                val turned = kotlinx.coroutines.withContext(Dispatchers.Default) {
                    dev.niccc2007.filet.handlers.PictureTurn.turn(bytes, node.extension, quarters, replacing = to == null)
                }
                // Named for what was made, should that differ from what the name was picked for.
                target = named(target, turned.extension, to != null)
                writePicture(target, turned.bytes) { back ->
                    // The read-back already proved the bytes; this proves they say what was
                    // meant, which is the part a bug here would get wrong.
                    val want = turned.orientation ?: return@writePicture
                    check(dev.niccc2007.filet.media.JpegOrientation.read(back) == want) {
                        "The saved copy does not say the turn it was given."
                    }
                }
            }.onSuccess {
                ledger.finish(id)
                pictureWritten(target)
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, if (to == null) "Turned and saved" else "Saved as " + target.name)
                onDone(true)
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                toast("Could not save: $why")
                onDone(false)
            }
        }
    }

    /**
     * Save an edit: over the original, or to [to].
     *
     * Over the original only when that was the choice made, in so many words, from the editor's
     * Save menu - and through [writePicture], so the file being saved over cannot be lost to a
     * save that fails half way. A new file goes wherever the picker said, under the name typed
     * there. The caller hands over encoded bytes rather than a bitmap, which keeps the format
     * decision with the editor that knows whether alpha matters.
     *
     * A JPEG carries the original's EXIF block across (`JpegOrientation.carried`): without it,
     * every edited photo lost when and where it was taken, and a gallery sorting by date moved it
     * to today.
     *
     * @param extension what the bytes actually are, which is not always what the original was:
     *   a `.heic` edited and re-encoded comes back as JPEG and can only be saved as new.
     * @param to where a new file goes, from [chooseSaveAs]; null replaces the original.
     * @param onSaved the name that was actually used, so the editor can say it out loud.
     */
    fun saveEditedImage(node: VNode, bytes: ByteArray, extension: String, to: VPath?, onSaved: (String) -> Unit) {
        val target = named(to ?: node.path, extension, to != null)
        viewModelScope.launch {
            val id = ledger.start("Saving", target.name, kind = dev.niccc2007.filet.jobs.JobKind.SAVE)
            runCatching {
                if (to == null && !dev.niccc2007.filet.pick.PickName.sameKind(node.extension).contains(extension.lowercase())) {
                    error("An edited " + node.extension.uppercase() + " can only be saved as a new file.")
                }
                val withDetails = if (dev.niccc2007.filet.vfs.types.FileTypes.isJpeg(extension)) {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        runCatching {
                            val head = graph.vfs.openRead(node.path).use { dev.niccc2007.filet.media.JpegOrientation.head(it) }
                            dev.niccc2007.filet.media.JpegOrientation.carried(head, bytes)
                        }.getOrNull()
                    } ?: bytes
                } else {
                    bytes
                }
                writePicture(target, withDetails)
            }.onSuccess {
                ledger.finish(id)
                pictureWritten(target)
                ended(dev.niccc2007.filet.jobs.JobKind.SAVE, false, if (to == null) "Saved" else "Saved as " + target.name)
                onSaved(target.name)
            }.onFailure {
                val why = dev.niccc2007.filet.ops.FileOperations.readable(it)
                ledger.fail(id, why)
                toast("Could not save: $why")
            }
        }
    }

    /**
     * Everything sitting next to a file, for the player's queue.
     *
     * Returns the file alone if the folder cannot be listed - a track on a share that has
     * dropped out should still play from the copy already open, not refuse because its
     * neighbours are unreachable.
     */
    suspend fun siblingsOf(node: VNode): List<VNode> {
        val folder = node.path.parent ?: return listOf(node)
        return runCatching { graph.vfs.list(folder) }.getOrElse { listOf(node) }
    }

    /** The sort the user is looking at, so a queue runs in the order on screen. */
    /** The list order where [path] is: a Locker's own inside one. */
    fun sortAt(path: VPath?): dev.niccc2007.filet.data.SortSpec = views.at(path).sort

    fun osPathOf(node: VNode): String? = graph.vfs.osPath(node.path)

    fun osPathOf(path: VPath): String? = graph.vfs.osPath(path)

    /** The application, for the few watchers the screen starts and stops. */
    val appContext: android.content.Context get() = graph.app

    /**
     * Something outside Filet changed the folder [pane] is showing at [cwd]. See FolderWatch.
     *
     * Three things wait rather than re-read, and each is a re-read that would have broken
     * something else:
     * - a finger holding a drag: a re-list takes the row out from under it (see [refreshPanes]).
     *   The world revision is bumped instead, so the drag's end re-reads every stale pane;
     * - a listing already being read: a re-list cancels it and starts again, so a stream of
     *   changes against a big folder - a computer copying into it - would keep the pane reading
     *   and never let it finish. Tried again once the settle time has passed;
     * - a pane that has moved on from [cwd] since the change was heard: nothing to do.
     */
    fun relistFromOutside(pane: PaneController, cwd: VPath) {
        val s = pane.state.value
        if (s.kind != PaneKind.FOLDER || s.cwd != cwd) return
        if (_state.value.drag != null) {
            _state.update { it.copy(revision = it.revision + 1) }
            return
        }
        if (s.loading) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(dev.niccc2007.filet.vfs.provider.FolderChanges.SETTLE_MS)
                relistFromOutside(pane, cwd)
            }
            return
        }
        dev.niccc2007.filet.log.FiletLog.d("folders") { "changed outside Filet, re-reading ${cwd.path}" }
        pane.relist()
    }

    /**
     * The player, which is in the graph and not here.
     *
     * Exposed so the player screen and the strip can reach it the way they reach everything
     * else. It is NOT owned by this view model, and that is the point: a view model is scoped
     * to what is on screen, and the whole of the reported fault was playback dying with the
     * thing that was on screen.
     */
    val playback: dev.niccc2007.filet.playback.Playback get() = graph.playback

    /**
     * The node a queue entry came from, or null when it has since moved or gone.
     *
     * A [dev.niccc2007.filet.playback.Track] carries an id rather than a node, so anything
     * wanting to act on the file - Share, Properties, Open with - comes back through here. Null
     * is an ordinary answer: a track can be playing out of the cache after its original was
     * deleted, and the player keeps working.
     */
    fun nodeOfTrack(track: dev.niccc2007.filet.playback.Track?): VNode? {
        val id = track?.id ?: return null
        val path = runCatching { dev.niccc2007.filet.vfs.VPath.parse(id) }.getOrNull() ?: return null
        // Rebuilt from the path rather than looked up in whatever the pane is listing. The
        // player outlives the folder it was opened from, so by the time Share is pressed the
        // pane may be showing something else entirely - and a lookup against the visible list
        // would answer null for a track that is playing perfectly well.
        return VNode(path = path, isDir = false, size = -1L, mtime = 0L)
    }

    /**
     * Act on the file behind a queue entry, having actually looked at it first.
     *
     * [nodeOfTrack] rebuilds a node from the track's path alone, which is right for
     * identifying the file and wrong for describing it: the node it returns carries
     * `size = -1` and `mtime = 0` because nothing has stat'd it. Properties then printed
     * **Size (-1 bytes)** and **Modified unknown** for a file sitting on the phone, from
     * both the music face and the video screen.
     *
     * So the stat happens here, off the main thread, and the action runs with whatever came
     * back. The unstat'd node is still the fallback and still an ordinary answer - a track
     * can be playing out of the cache after its original was deleted, and Share on it should
     * do something rather than nothing.
     */
    private fun withTrackNode(track: dev.niccc2007.filet.playback.Track?, fallback: VNode?, act: (VNode) -> Unit) {
        val rough = nodeOfTrack(track) ?: fallback ?: return
        viewModelScope.launch {
            val real = runCatching { graph.vfs.stat(rough.path) }.getOrNull()
            act(real ?: rough)
        }
    }

    /** Properties for what is playing, with a real size and date on it. */
    fun propertiesOfTrack(track: dev.niccc2007.filet.playback.Track?, fallback: VNode?) =
        withTrackNode(track, fallback) { showProperties(it) }

    /** Share what is playing. */
    fun shareTrack(track: dev.niccc2007.filet.playback.Track?, fallback: VNode?) =
        withTrackNode(track, fallback) { share(it) }

    /** Hand what is playing to another app. */
    fun openTrackExternally(track: dev.niccc2007.filet.playback.Track?, fallback: VNode?) =
        withTrackNode(track, fallback) { openExternally(it, force = true) }

    /**
     * A `Uri` the media players can seek in.
     *
     * The work is in `TrackMedia`, because the player in the graph needs the same answer and
     * must not reach a view model to get it. This stays as the call every screen already makes.
     */
    suspend fun localUriFor(node: VNode): android.net.Uri? =
        dev.niccc2007.filet.playback.TrackMedia.uriFor(graph.vfs, graph.files, node)

    /**
     * Like [localUriFor] but one another app can read, because this one leaves the process.
     *
     * With [link], media on a network drive that streams goes over as its stream link: another
     * app's player seeks in it as Filet's does, and nothing is copied. Without it - a share,
     * which keeps the file - it is copied in, since a link to this phone's loopback is nothing
     * to keep.
     */
    private suspend fun localUriForShare(node: VNode, link: Boolean = false): android.net.Uri? {
        osPathOf(node)?.let { return graph.files.shareUri(graph.files.fileAt(it)) }
        val u = dev.niccc2007.filet.playback.TrackMedia.uriFor(graph.vfs, graph.files, node, stream = link)
            ?: return null
        if (u.scheme == "http") return u
        return graph.files.shareUri(graph.files.fileAt(u.path ?: return null))
    }

    /** Grantable URIs for a selection. The Activity turns these into a chooser. */
    suspend fun shareUrisFor(nodes: List<VNode>): List<android.net.Uri> =
        nodes.filterNot { it.isDir }.mapNotNull { localUriForShare(it) }

    // ── inbound intents (layer L2) ──

    /** Another app asked Filet to VIEW something. */
    /**
     * @param edit true when another app sent ACTION_EDIT rather than ACTION_VIEW - it wants
     *   the file changed, so the editor opens regardless of which handler the type is
     *   registered to. Honouring the registered handler here would answer "edit this" with a
     *   read-only preview, which is a worse answer than refusing.
     */
    fun openIncoming(
        uri: android.net.Uri,
        mime: String?,
        edit: Boolean = false,
        /**
         * Which of Filet's viewers the other app asked for, or null for the usual routing.
         *
         * Filet publishes its viewers to the system under their own names - "Filet Video
         * Player", "Filet PDF Reader" - as activity aliases of the one activity, so the alias
         * that was launched IS the answer to "which viewer did they want". See
         * `open/InboundViewers.kt`.
         */
        viewer: HandlerId? = null,
    ) {
        viewModelScope.launch {
            val node = incomingNode(uri) ?: run { toast("Filet cannot open that link."); return@launch }
            when {
                node.isDir -> focusedPane()?.jumpTo(node.path)
                // Never remembered: opening one file from outside Filet must not rewrite what
                // Filet itself uses for that type from then on.
                viewer != null -> openWith(node, viewer, remember = false)
                edit -> openWith(node, HandlerId.TEXT, remember = false)
                else -> openWithRegistered(node)
            }
        }
    }

    /**
     * Another app SENT files. That is a paste, not an open: the user picks the destination.
     *
     * Loading them onto the clipboard rather than dumping them somewhere is the difference
     * between a file manager and a download folder.
     */
    fun acceptIncoming(uris: List<android.net.Uri>) {
        viewModelScope.launch {
            val nodes = uris.mapNotNull { incomingNode(it) }
            if (nodes.isEmpty()) { toast("Nothing usable was shared."); return@launch }
            loadClipboard(nodes, PendingOp.COPY)
            toast("${nodes.size} ready \u2014 open a folder and paste")
        }
    }

    private suspend fun incomingNode(uri: android.net.Uri): VNode? {
        val path = when (uri.scheme) {
            "file" -> uri.path?.let { VPath.of("local", it) }
            "content" -> {
                // A tree URI can be addressed directly; a single-document URI is copied to
                // the cache, because there is no stable VFS path for one.
                dev.niccc2007.filet.vfs.provider.SafProvider.pathOfDocumentUri(uri)
                    ?: cacheIncoming(uri)
            }
            else -> null
        } ?: return null
        return runCatching { graph.vfs.stat(path) }.getOrNull()
    }

    private suspend fun cacheIncoming(uri: android.net.Uri): VPath? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                // The sending app's own name for the file, never its link's last piece - a
                // gallery's is the picture's row number. See IncomingName.
                val name = dev.niccc2007.filet.data.incomingNameOf(graph.app.contentResolver, uri)
                val target = graph.files.vpath(graph.files.newInboxFile(name))
                graph.app.contentResolver.openInputStream(uri)!!.use { input ->
                    graph.vfs.openWrite(target).useWhole { o -> input.copyTo(o) }
                }
                target
            }.getOrNull()
        }

    private fun openApk(node: VNode) {
        _openRequest.value = OpenRequest(node, HandlerId.APK)
    }

    // ── installed apps ──

    /** Every app the platform will admit to. See the manifest note on package visibility. */
    suspend fun installedApps() =
        dev.niccc2007.filet.apk.InstalledApps.list(graph.app)

    /** Where extracted packages land. */
    val extractedApksFolder: dev.niccc2007.filet.vfs.VPath
        get() = dev.niccc2007.filet.vfs.VPath.of(
            "local",
            "/storage/emulated/0/" + dev.niccc2007.filet.apk.InstalledApps.FOLDER,
        )

    /** Saving installed apps to [extractedApksFolder]: one owner, one at a time ([dev.niccc2007.filet.apk.AppExtracts]). */
    val appExtracts by lazy {
        dev.niccc2007.filet.apk.AppExtracts(graph, viewModelScope, extractedApksFolder, ::ensureFolder) { failed, said ->
            ended(dev.niccc2007.filet.jobs.JobKind.APK, failed, said)
        }
    }

    fun extractInstalled(app: dev.niccc2007.filet.apk.InstalledApp) = appExtracts.extract(listOf(app))

    fun extractInstalled(apps: List<dev.niccc2007.filet.apk.InstalledApp>) = appExtracts.extract(apps)

    /** The steps of a job that has them, for its row in Activity: an app being saved, or a bundle being merged. */
    fun jobSteps(job: dev.niccc2007.filet.jobs.Job, extracts: Map<Long, List<dev.niccc2007.filet.apk.AppSteps.Step>>, works: Map<String, dev.niccc2007.filet.apk.ApkWork>): List<dev.niccc2007.filet.apk.AppSteps.Step> =
        extracts[job.id] ?: works[job.from]?.takeIf { it.running?.row == job.id }?.mergeSteps.orEmpty()

    private suspend fun ensureFolder(path: dev.niccc2007.filet.vfs.VPath) {
        if (runCatching { graph.vfs.stat(path) }.getOrNull() == null) {
            path.parent?.let { ensureFolder(it) }
            runCatching { graph.vfs.create(path, isDir = true) }
        }
    }

    /**
     * Open the folder extracted packages land in.
     *
     * Same reason as the received folder: a tool that writes somewhere and cannot show you
     * where is only slightly better than one that does not write at all.
     */
    /** Open the folder this run's log is being written into. */
    fun openLogsFolder() {
        val pane = focusedPane() ?: return
        viewModelScope.launch {
            val folder = dev.niccc2007.filet.vfs.VPath.of(
                "local",
                "/storage/emulated/0/" + dev.niccc2007.filet.log.FiletLog.FOLDER,
            )
            if (runCatching { graph.vfs.stat(folder) }.getOrNull() == null) {
                toast("No logs have been written yet.")
                return@launch
            }
            pane.jumpTo(folder)
        }
    }

    fun openExtractedApksFolder() {
        val pane = focusedPane() ?: return
        viewModelScope.launch {
            val folder = extractedApksFolder
            runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { ensureFolder(folder) } }
            if (runCatching { graph.vfs.stat(folder) }.getOrNull() == null) {
                toast("Nothing has been extracted yet.")
                return@launch
            }
            pane.jumpTo(folder)
        }
    }

    /**
     * Open the folder incoming files land in, creating it if this is the first time.
     *
     * The folder has always existed - `/storage/emulated/0/Filet/Received` - and there was no
     * way to reach it from the screen that fills it, which is not much better than not having
     * one. The question it answers is where the extracted files went.
     */
    fun openReceivedFolder() {
        val pane = focusedPane() ?: return
        viewModelScope.launch {
            val folder = graph.nearby.receivedFolder
            runCatching { graph.nearby.shared.ensureFolders() }
            if (runCatching { graph.vfs.stat(folder) }.getOrNull() == null) {
                toast("Nothing has been received yet.")
                return@launch
            }
            pane.jumpTo(folder)
        }
    }

    /** Share the selection, asking how: the selection bar's Share, which has no room for a submenu. */
    fun shareSelection() = share(focusedPane()?.selectedNodes().orEmpty(), fromSelection = true)

    /**
     * True when this phone can serve every selected item itself, which decides whether the ways
     * that serve from this phone are offered. See [dev.niccc2007.filet.handlers.shareTargets] and
     * [servesFromHere].
     */
    fun selectionIsLocal(): Boolean =
        focusedPane()?.selectedNodes().orEmpty().all(::servesFromHere)

    /**
     * Share the selection to another app, without asking.
     *
     * For Send to under Share, which has already said where it goes.
     */
    fun shareSelectionToApps() {
        val items = focusedPane()?.selectedNodes().orEmpty().filterNot { it.isDir }
        if (items.isEmpty()) { toast("Select a file to share."); return }
        shareToApps(items)
    }

    fun openUrl(url: String) {
        onIntent?.invoke(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
        )
    }

    /**
     * Open something from a recent-files list, folder or file.
     *
     * Here rather than at the two call sites, because the drawer and the Home feed must not
     * disagree about what tapping the same row does.
     */
    fun openRecent(entry: dev.niccc2007.filet.data.RecentEntry, pane: PaneController? = focusedPane()) {
        openHomeEntry(VNode(entry.path, entry.isDir, -1, entry.at), pane = pane)
    }

    /** Whether Trawl is on the phone. A row that opens a store page is an advertisement. */
    fun trawlInstalled(): Boolean = trawlPackage() != null

    /** The installed Trawl's package (release or debug), or null: the Tools page draws its own icon from it. */
    fun trawlPackage(): String? {
        val pm = graph.app.packageManager
        return TRAWL_PACKAGES.firstOrNull { runCatching { pm.getLaunchIntentForPackage(it) }.getOrNull() != null }
    }

    /** Opens Trawl if it is installed, or its release page if it is not. */
    fun openTrawl() {
        val pm = graph.app.packageManager
        val launch = TRAWL_PACKAGES.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
        if (launch != null) onIntent?.invoke(launch)
        else openUrl("https://github.com/uukjtisa/Trawl")
    }

    // -- updates (github flavour only) --

    private val _update = MutableStateFlow<UpdateState?>(null)

    /** Non-null while the update sheet should be on screen. */
    val update: StateFlow<UpdateState?> = _update.asStateFlow()

    private var downloadJob: Job? = null

    fun dismissUpdate() {
        downloadJob?.cancel()
        downloadJob = null
        _update.value = null
    }

    /**
     * Look for a newer build.
     *
     * Shows the sheet either way. "You are up to date" is information the user asked for by
     * pressing the button, and answering a deliberate press with silence reads as a dead
     * control.
     */
    fun checkForUpdates() {
        if (!dev.niccc2007.filet.BuildConfig.UPDATER_ENABLED) {
            toast("This build gets updates from where you installed it.")
            return
        }
        if (_update.value is UpdateState.Checking) return
        _update.value = UpdateState.Checking
        viewModelScope.launch {
            val result = Updater.latest()
            val release = result.getOrNull()
            _update.value = when {
                result.isFailure -> UpdateState.Failed(
                    "Could not reach GitHub. Check the connection and try again."
                )
                // Reachable, and nothing published. Saying so beats blaming the network for
                // a repository that simply has no releases yet.
                release == null -> UpdateState.NoReleases
                release.version > Updater.installed -> UpdateState.Available(release)
                else -> UpdateState.UpToDate(release)
            }
        }
    }

    /**
     * The check that nobody asked for, when the app comes to the front.
     *
     * Everything about whether to run it and whether to say anything is in `UpdatePrompt.kt`;
     * this is the wiring. Failures are silent by design - a background check that could not
     * reach GitHub is not news, and a toast about it would be the app interrupting to report
     * that nothing happened.
     *
     * ## Three faults, reported as "the update popup never appears"
     *
     * 1. **It only ever posted a notification.** There was no popup. The sheet existed and
     *    the only way to it was tapping that notification, so on a phone where Filet's
     *    notifications are off or buried, a new version was never mentioned at all. It now
     *    opens the sheet as well - which is what "tell me when there is an update" means.
     * 2. **It only ran when the Activity was CREATED.** Filet holds a foreground service
     *    while music plays or a share is hosted, so its process survives; going
     *    back to it from recents resumes the same Activity and the one-shot `DisposableEffect`
     *    never fired again. It is called on every resume now, with the interval doing the
     *    throttling it was always meant to do.
     * 3. **A failed check burned the whole twelve-hour window.** `lastCheckedAt` was stored
     *    whether or not GitHub answered, so one minute without a connection meant no check
     *    until the next day. Only a check that actually reached GitHub is persisted; a failed
     *    one is remembered for this session only, so it retries on the next resume without
     *    hammering anything.
     */
    fun checkForUpdatesQuietly() {
        val now = System.currentTimeMillis()
        val cold = !askedThisTask
        askedThisTask = true
        dev.niccc2007.filet.update.UpdateGate.beforeNetwork(
            dev.niccc2007.filet.BuildConfig.UPDATER_ENABLED,
            reminderState(),
            now,
            cold,
            lastUpdateAttempt,
        )?.let { dev.niccc2007.filet.update.UpdateGate.log(it); return }
        lastUpdateAttempt = now
        viewModelScope.launch {
            val result = Updater.latest()
            if (result.isSuccess) {
                storeReminder(reminderState().copy(lastCheckedAt = System.currentTimeMillis()))
            }
            val verdict = dev.niccc2007.filet.update.UpdateGate.afterNetwork(
                result, Updater.installed, reminderState(), now, LAUNCH_ID,
            )
            dev.niccc2007.filet.update.UpdateGate.log(verdict)
            val release =
                (verdict as? dev.niccc2007.filet.update.UpdateVerdict.Ask)?.release ?: return@launch
            offerUpdate(release)
        }
    }

    /**
     * Put [release] up: the notification and the update sheet, through the one notice queue, so
     * it waits for a dialogue or sheet already open rather than landing on top of it. The same
     * release under the same answer is offered once a run ([UpdateWatch.offerAgain]).
     */
    private fun offerUpdate(release: Release) {
        val state = reminderState()
        if (!dev.niccc2007.filet.update.UpdateWatch.offerAgain(release.tag, state, offeredTag, offeredState)) return
        offeredTag = release.tag
        offeredState = state
        pendingRelease = release
        UpdateNotifier.notify(graph.app, release)
        // Through the one queue, so it cannot land on top of the first-run welcome.
        dev.niccc2007.filet.notice.Notices.offer(dev.niccc2007.filet.notice.NoticeKind.UPDATE)
    }

    private var offeredTag: String? = null
    private var offeredState: ReminderState? = null

    // The live watcher (UpdateWatch): the feed's last read, its ETag, and the newest release it named.
    private var updateWatch: kotlinx.coroutines.Job? = null
    private var feedReadAt = 0L
    private var feedEtag: String? = null
    private var feedNewest: Release? = null

    /**
     * Watch for a new release while Filet is in front: a read of the feed now (at most once a
     * minute) and every five minutes after, until [stopUpdateWatch]. A release found, or one whose
     * "Later" ran out, is offered as the launch check offers it.
     */
    fun startUpdateWatch() {
        if (!dev.niccc2007.filet.BuildConfig.UPDATER_ENABLED || updateWatch?.isActive == true) return
        updateWatch = viewModelScope.launch {
            if (dev.niccc2007.filet.update.UpdateWatch.readAtResume(System.currentTimeMillis(), feedReadAt)) readFeed()
            while (true) {
                kotlinx.coroutines.delay(dev.niccc2007.filet.update.UpdateWatch.waitFor(System.currentTimeMillis(), feedReadAt))
                readFeed()
            }
        }
    }

    /** Filet left the front: no more reads until it comes back. */
    fun stopUpdateWatch() {
        updateWatch?.cancel()
        updateWatch = null
    }

    private suspend fun readFeed() {
        feedReadAt = System.currentTimeMillis()
        when (val answer = Updater.pollFeed(feedEtag)) {
            is dev.niccc2007.filet.update.FeedPoll.Read -> {
                feedEtag = answer.etag
                feedNewest = answer.newest
            }
            dev.niccc2007.filet.update.FeedPoll.Unchanged, dev.niccc2007.filet.update.FeedPoll.Failed -> Unit
        }
        val release = feedNewest ?: return
        val verdict = dev.niccc2007.filet.update.UpdateGate.afterNetwork(
            Result.success(release), Updater.installed, reminderState(), System.currentTimeMillis(), LAUNCH_ID,
        )
        if (verdict is dev.niccc2007.filet.update.UpdateVerdict.Ask) {
            dev.niccc2007.filet.update.UpdateGate.log(verdict)
            offerUpdate(release)
        }
    }

    /**
     * Open the sheet for the queued release. False when the sheet is busy or nothing is held.
     *
     * Separate from the check so the notice queue decides WHEN, and this decides only whether
     * it is still possible - a download in progress or a sheet somebody opened themselves must
     * never be replaced by one that arrived on a timer.
     */
    fun showQueuedUpdate(): Boolean {
        val r = pendingRelease ?: return false
        if (_update.value != null) return false
        _update.value = UpdateState.Available(r)
        return true
    }

    /**
     * When GitHub was last ASKED, as opposed to when it last answered.
     *
     * In memory rather than in the preferences on purpose: it exists to stop a retry loop
     * inside one session, not to postpone tomorrow's check because today's failed.
     */
    private var lastUpdateAttempt = 0L

    /**
     * Whether this task has asked yet.
     *
     * A ViewModel lives as long as its Activity, and an Activity is destroyed when the task is
     * swiped away - so a false here IS a cold launch, which is the distinction the process's
     * own start time cannot make. See `shouldCheck`.
     */
    private var askedThisTask = false

    /**
     * Open the sheet for the release a notification was about.
     *
     * Falls back to a fresh check rather than doing nothing: the notification may have outlived
     * the process that posted it, and a tap that opens the app and then sits there is the same
     * as a broken notification.
     */
    fun openUpdateFromNotification(tag: String?) {
        UpdateNotifier.clear(graph.app)
        val held = pendingRelease
        if (held != null && (tag == null || held.tag == tag)) {
            _update.value = UpdateState.Available(held)
        } else {
            checkForUpdates()
        }
    }

    /** The user answered the "when should I ask again" row. */
    fun answerReminder(choice: RemindChoice, release: Release) {
        storeReminder(
            applyChoice(choice, release.version.toString(), System.currentTimeMillis(), reminderState(), LAUNCH_ID)
        )
        UpdateNotifier.clear(graph.app)
        dismissUpdate()
        toast(
            when (choice) {
                RemindChoice.NEVER ->
                    "No more update notifications. Check for updates still works, and About can turn them back on."
                RemindChoice.SKIP_VERSION -> "Skipping ${release.version}. A newer one will still say."
                RemindChoice.LATER -> "Back in 3 hours, or next time you open Filet."
                else -> "Asking again ${choice.label().lowercase()}."
            }
        )
    }

    /** The Settings switch. Turning it back on forgets whatever silenced it. */
    fun setUpdateNotifications(on: Boolean) {
        val state = reminderState()
        storeReminder(if (on) reenable(state) else state.copy(notificationsOff = true))
        if (!on) UpdateNotifier.clear(graph.app)
    }

    val updateNotificationsOn: StateFlow<Boolean> = graph.prefs.updateNotificationsOff
        .map { !it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, !graph.prefs.updateNotificationsOff.value)

    /** The release a notification is currently about, if this process posted it. */
    private var pendingRelease: Release? = null

    /**
     * This run of the app, as a number.
     *
     * Only ever compared for equality, so any value unique to the process will do; the start
     * time is one that is already lying around. It is what makes "Later" mean "until Filet is
     * opened again" rather than "for zero milliseconds".
     */
    private val LAUNCH_ID: Long = android.os.Process.getStartElapsedRealtime().takeIf { it > 0 }
        ?: System.nanoTime()

    private fun reminderState() = ReminderState(
        silencedUntil = graph.prefs.updateSilencedUntil.value,
        silencedLaunch = silencedLaunchThisRun,
        silencedVersion = graph.prefs.updateSilencedVersion.value,
        skippedVersion = graph.prefs.updateSkippedVersion.value,
        notificationsOff = graph.prefs.updateNotificationsOff.value,
        lastCheckedAt = graph.prefs.updateLastCheckedAt.value,
    )

    /**
     * "Later", said during this run.
     *
     * Held in memory on purpose rather than in prefs: "remind me after opening" has to stop
     * meaning anything once the app is opened again, and the only honest way to store
     * "until the process dies" is in the process.
     */
    private var silencedLaunchThisRun = 0L

    private fun storeReminder(state: ReminderState) {
        silencedLaunchThisRun = state.silencedLaunch
        graph.prefs.setUpdateReminder(
            silencedUntil = state.silencedUntil,
            silencedVersion = state.silencedVersion,
            skippedVersion = state.skippedVersion,
            notificationsOff = state.notificationsOff,
            lastCheckedAt = state.lastCheckedAt,
        )
    }

    fun downloadUpdate(release: Release) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            Updater.download(graph.app, release).collect { step ->
                _update.value = when (step) {
                    is Download.Progress -> UpdateState.Downloading(release, step.percent, step.bytes, step.total)
                    is Download.Finished -> UpdateState.Ready(release, step.bytes)
                    is Download.Failed -> UpdateState.Failed(step.reason)
                }
            }
        }
    }

    /**
     * Hand the APK to the system installer.
     *
     * The sheet stays up rather than closing. The installer is a separate activity the user
     * can cancel, and coming back to a screen that has forgotten what it was doing is worse
     * than coming back to one still offering Install.
     */
    fun installUpdate() {
        val intent = Updater.install(graph.app)
        if (intent == null) { toast("Could not hand the update to the installer."); return }
        val cb = onIntent
        if (cb == null) { toast("Could not open the installer."); return }
        runCatching { cb(intent) }.onFailure { toast("The installer refused it: ${it.message}") }
    }

    fun openReleasePage(url: String) {
        if (url.isEmpty()) return
        runCatching {
            onIntent?.invoke(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            )
        }
    }

    fun copyPathToClipboard(path: VPath?) {
        if (path == null) return
        val cm = graph.app.getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("path", path.path))
        toast("Path copied")
    }

    // ── index ──

    val indexStatus get() = graph.index.status
    val home get() = graph.home

    init {
        keepClipboard()
        followVisibleFolders()
        lockOnLeave()
        watchDrives()
    }

    /**
     * Tell the watcher which folders are on screen, and re-list a pane when its folder changes.
     *
     * The folders the visible panes show are the watcher's whole list now. It used to be the
     * tracked folders, which fed the New files list; that list reads the media index instead
     * (see `HomeFeed`) and the watcher's remaining job is keeping the folder somebody is looking
     * at current when another app writes into it.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun followVisibleFolders() {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(_state, _tabs) { s, tabs ->
                listOfNotNull(
                    tabs.getOrNull(s.activeA),
                    if (s.split != SplitMode.OFF) tabs.getOrNull(s.activeB) else null,
                )
            }
                .flatMapLatest { panes ->
                    if (panes.isEmpty()) {
                        kotlinx.coroutines.flow.flowOf(emptySet<VPath>() to emptySet<VPath>())
                    } else {
                        kotlinx.coroutines.flow.combine(panes.map { it.state }) { states ->
                            // Folders for the watcher; folders and a Locker's own Bin for its leave rule.
                            val folders = states.mapNotNull { if (it.kind == PaneKind.FOLDER) it.cwd else null }.toSet()
                            folders to states.mapNotNull(::leavePlaceOf).toSet()
                        }
                    }
                }
                .distinctUntilChanged()
                .collect { (folders, shown) ->
                    lockerPlacesShown.value = shown
                    graph.watchedFolders.value = folders
                }
        }
        graph.onFolderChanged = { dir ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                val s = _state.value
                val tabs = _tabs.value
                val visible = listOfNotNull(
                    tabs.getOrNull(s.activeA),
                    if (s.split != SplitMode.OFF) tabs.getOrNull(s.activeB) else null,
                )
                for (p in visible) if (p.state.value.cwd == dir) p.relist()
            }
        }
    }

    fun onIndexToggled(enabled: Boolean) {
        val roots = _state.value.volumes.map { it.node.path }
        graph.indexCoordinator.setEnabled(enabled, roots)
        (graph.index as? dev.niccc2007.filet.index.SqliteIndex)?.setEnabled(enabled)
        toast(if (enabled) "Index on" else "Index off — search still works, just slower")
    }

    /** Smart or Manual. The setting is already written; this makes the schedule match it. */
    fun onIndexAutoToggled(auto: Boolean) {
        graph.indexCoordinator.setAuto(auto)
    }

    /** The run the user started, for the Stop button and the reason it ended. */
    val indexRun get() = graph.indexCoordinator.run

    /**
     * Index everything and keep going.
     *
     * Unbounded on purpose. The old two-minute budget did not pause-and-resume - a truncated
     * crawl restarts at the roots - so on a full phone it re-indexed the same first slice on
     * every press and the rest was never reached.
     */
    /**
     * @param only one drive's worth, from its hold menu, rather than every volume. Its row then
     *   shows no fraction, because the files the index held before belong to the other drives.
     * @param label that drive's name, for the line saying it has started.
     */
    fun reindexNow(only: List<VPath>? = null, label: String? = null) {
        // Narrowed BEFORE the empty check, so a phone holding only shares and root mounts is told
        // there is nothing to index rather than shown a run that silently does nothing.
        val roots = dev.niccc2007.filet.index.Indexable.volumes(
            only ?: _state.value.volumes.map { it.node.path },
            graph.indexCoordinator.indexedShares(),
            dev.niccc2007.filet.data.DriveRegistry.unindexedUsb(prefs.knownDrives.value),
        )
        if (roots.isEmpty()) { toast("No volume to index."); return }
        if (graph.indexCoordinator.isCrawling()) {
            toast(if (label != null) "Already indexing. $label joins the next pass." else "Already indexing.")
            return
        }
        // Run again on the activity row is this function again: a person asking, which is the
        // only way the unbounded crawl may start (tools/check-crawl.mjs).
        graph.indexCoordinator.crawlFully(roots, runAgain = { reindexNow(only, label) }, whole = only == null)
        if (label != null) toast("Indexing $label.") else openActivity()
    }

    fun stopIndexing() {
        graph.indexCoordinator.stopCrawl()
        toast("Indexing stopped")
    }

    fun clearIndex() {
        viewModelScope.launch {
            // Stop first. clear() takes the same lock the crawl holds, so clearing during a
            // full crawl would block until the crawl finished - which looks exactly like the
            // button doing nothing.
            graph.indexCoordinator.stopCrawl()
            graph.index.clear()
            toast("Index cleared")
        }
    }

    // ── scripts (layer L4) ──

    val scripts get() = graph.scripts

    /** Every run, newest first, kept across restarts. See script/ScriptRuns.kt. */
    val scriptRuns: StateFlow<List<dev.niccc2007.filet.script.ScriptRun>> get() = graph.scripts.runs.runs

    private val _scriptRunning = MutableStateFlow<String?>(null)
    val scriptRunning: StateFlow<String?> = _scriptRunning.asStateFlow()

    /**
     * The run the terminal shows while it goes, its output growing, and as it ended. Holds the
     * whole output, where the history keeps the end of it.
     */
    private val _scriptLive = MutableStateFlow<dev.niccc2007.filet.script.ScriptRun?>(null)
    val scriptLive: StateFlow<dev.niccc2007.filet.script.ScriptRun?> = _scriptLive.asStateFlow()

    /** What a running script has asked and is waiting on: `ui.confirm`, `ui.ask`, `ui.choose`. */
    val scriptQuestions = dev.niccc2007.filet.script.ScriptQuestions()

    /** A script waiting for consent before it runs, and where it was started from. See ScriptDialogs. */
    private val _scriptAsk = MutableStateFlow<Pair<dev.niccc2007.filet.script.Script, String>?>(null)
    val scriptAsk: StateFlow<Pair<dev.niccc2007.filet.script.Script, String>?> = _scriptAsk.asStateFlow()

    private var scriptJob: kotlinx.coroutines.Job? = null

    /**
     * Run [script], asking first when this exact version has not been approved.
     *
     * The consent itself lives in the UI, because it must be an explicit, unambiguous act -
     * an intent may OFFER a script, only a person may run one (layer L4).
     *
     * @param from where it was started, as the history says it: "Scripts" or "Editor".
     */
    fun requestRun(script: dev.niccc2007.filet.script.Script, from: String = dev.niccc2007.filet.script.RUN_FROM_LIST) {
        if (graph.scripts.isApproved(script)) runScript(script, from) else _scriptAsk.value = script to from
    }

    /** The consent card's answer: null for Cancel, true for Always allow, false for Run once. */
    fun answerScriptAsk(always: Boolean?) {
        val (script, from) = _scriptAsk.value ?: return
        _scriptAsk.value = null
        if (always == null) return
        if (always) graph.scripts.approve(script)
        runScript(script, from)
    }

    /**
     * A .lua file run from the editor, as it is on screen, unsaved edits included. One of Filet's
     * own scripts keeps its id, so its approval and history are its own; a file anywhere else is
     * known by its path.
     */
    fun runScriptText(node: VNode, source: String) {
        val id = graph.scripts.idOf(node.path) ?: ("file:" + node.path)
        val (name, perms) = dev.niccc2007.filet.script.ScriptPermissions.parse(source)
        val script = dev.niccc2007.filet.script.Script(
            id = id,
            name = name.ifEmpty { node.name },
            source = source,
            permissions = perms,
            fingerprint = dev.niccc2007.filet.script.ScriptPermissions.fingerprint(source),
            modifiedAt = System.currentTimeMillis(),
        )
        requestRun(script, dev.niccc2007.filet.script.RUN_FROM_EDITOR)
    }

    /** Stop the running script: the engine's hook ends it at its next instruction. */
    fun stopScript() {
        scriptJob?.cancel()
    }

    /** Runs a script the user has already consented to. */
    fun runScript(script: dev.niccc2007.filet.script.Script, from: String = dev.niccc2007.filet.script.RUN_FROM_LIST) {
        if (_scriptRunning.value != null) {
            toast("A script is already running. Stop it first.")
            return
        }
        val startedAt = System.currentTimeMillis()
        val base = dev.niccc2007.filet.script.ScriptRun(startedAt, script.id, script.name, from, startedAt)
        graph.scripts.runs.put(base)
        _scriptLive.value = base
        _scriptRunning.value = script.id
        scriptJob = viewModelScope.launch {
            val jobId = ledger.start(
                "Running script", script.name,
                cancel = coroutineContext[kotlinx.coroutines.Job],
                kind = dev.niccc2007.filet.jobs.JobKind.SCRIPT,
                runAgain = { requestRun(script, from) },
            )
            // Printed text gathered on the script's thread and shown at most every 80 ms, so a
            // script printing in a tight loop updates the terminal smoothly instead of once per
            // line, and a script that prints then waits still shows what it printed.
            val printed = StringBuilder()
            val fresh = java.util.concurrent.atomic.AtomicBoolean(false)
            val ticker = launch {
                while (true) {
                    kotlinx.coroutines.delay(80)
                    if (fresh.getAndSet(false)) {
                        _scriptLive.value = base.copy(
                            output = synchronized(printed) { printed.toString() },
                            elapsedMs = System.currentTimeMillis() - startedAt,
                        )
                    }
                }
            }
            var result: dev.niccc2007.filet.script.ScriptResult? = null
            try {
                result = graph.scriptEngine.run(
                    script.source, script.permissions,
                    host = scriptHost, name = script.name,
                    onOutput = { s ->
                        synchronized(printed) { printed.append(s) }
                        fresh.set(true)
                    },
                )
            } finally {
                ticker.cancel()
                val r = result
                val end = when {
                    r == null || r.stopped -> dev.niccc2007.filet.script.RunEnd.STOPPED
                    r.timedOut -> dev.niccc2007.filet.script.RunEnd.TIMED_OUT
                    r.ok -> dev.niccc2007.filet.script.RunEnd.DONE
                    else -> dev.niccc2007.filet.script.RunEnd.FAILED
                }
                val done = base.copy(
                    elapsedMs = r?.elapsedMs ?: (System.currentTimeMillis() - startedAt),
                    end = end,
                    error = r?.error ?: if (r == null) "Stopped." else null,
                    output = r?.output ?: synchronized(printed) { printed.toString() },
                )
                graph.scripts.runs.put(done)
                _scriptLive.value = done
                _scriptRunning.value = null
                scriptJob = null
                when (end) {
                    dev.niccc2007.filet.script.RunEnd.DONE -> ledger.finish(jobId, "${done.elapsedMs} ms")
                    dev.niccc2007.filet.script.RunEnd.STOPPED -> ledger.cancel(jobId)
                    else -> ledger.fail(jobId, done.error ?: "failed")
                }
                if (end != dev.niccc2007.filet.script.RunEnd.STOPPED) {
                    val ok = end == dev.niccc2007.filet.script.RunEnd.DONE
                    ended(dev.niccc2007.filet.jobs.JobKind.SCRIPT, !ok, if (ok) "Script finished" else "Script failed")
                }
                refreshPanes()
            }
        }
    }

    /** A finished run to show in the terminal: from the history, or the one just run. */
    fun showScriptRun(id: Long) {
        if (_scriptLive.value?.id == id) return
        graph.scripts.runs.get(id)?.let { _scriptLive.value = it }
    }

    fun clearScriptRuns(scriptId: String? = null) {
        graph.scripts.runs.clear(scriptId)
        toast(if (scriptId == null) "History cleared" else "This script's history cleared")
    }

    /**
     * The app as a script sees it: `filet.*` and `ui.*`. Everything it is handed has already been
     * checked against the script's grants by the engine; nothing here reads storage for it.
     */
    private val scriptHost = object : dev.niccc2007.filet.script.ScriptHost {
        override suspend fun toast(text: String) = withContext(Dispatchers.Main) { this@BrowserViewModel.toast(text) }

        override suspend fun open(path: VPath) = withContext(Dispatchers.Main) { followLink(path) }

        override suspend fun go(path: VPath) = withContext(Dispatchers.Main) {
            focusedPane()?.jumpTo(path)
            Unit
        }

        override suspend fun share(paths: List<VPath>) {
            val nodes = paths.mapNotNull { runCatching { graph.vfs.stat(it) }.getOrNull() }
            if (nodes.isNotEmpty()) withContext(Dispatchers.Main) { share(nodes) }
        }

        override suspend fun copy(text: String) = withContext(Dispatchers.Main) { copyText(text, "Copied by the script") }

        override suspend fun refresh() = withContext(Dispatchers.Main) { refreshPanes() }

        override suspend fun ask(q: dev.niccc2007.filet.script.ScriptQuestion): dev.niccc2007.filet.script.ScriptAnswer {
            if (q !is dev.niccc2007.filet.script.ScriptQuestion.Pick) return scriptQuestions.ask(q)
            // A pick is Filet's own picker, the same as every other pick in the app.
            val want = when (q.kind) {
                dev.niccc2007.filet.script.PickKind.FILE -> dev.niccc2007.filet.pick.PickSpec.Want.FILE
                dev.niccc2007.filet.script.PickKind.FILES -> dev.niccc2007.filet.pick.PickSpec.Want.FILES
                dev.niccc2007.filet.script.PickKind.FOLDER -> dev.niccc2007.filet.pick.PickSpec.Want.FOLDER
            }
            val answer = kotlinx.coroutines.CompletableDeferred<dev.niccc2007.filet.pick.PickResult>()
            withContext(Dispatchers.Main) {
                pick(
                    dev.niccc2007.filet.pick.PickSpec(
                        title = q.title + " (for " + q.script + ")",
                        want = want,
                        confirmLabel = if (want == dev.niccc2007.filet.pick.PickSpec.Want.FOLDER) "Use this folder" else "Use these",
                    ),
                ) { answer.complete(it) }
            }
            val r = try {
                answer.await()
            } catch (c: kotlinx.coroutines.CancellationException) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) {
                    if (_inAppPick.value != null) finishPick(dev.niccc2007.filet.pick.PickResult.Cancelled)
                }
                throw c
            }
            return dev.niccc2007.filet.script.ScriptAnswer.Paths((r as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths.orEmpty())
        }
    }

    /**
     * Create a script called [name] and open it in the editor.
     *
     * Seeded with a working header rather than an empty file: the permission block is the one
     * part of a Filet script that is not guessable, and a blank editor is where a new script
     * goes to die. Named first, so its file carries its name from the start.
     */
    fun newScript(name: String) {
        val stub = """
            -- @name    My script
            -- @read    local:///storage/emulated/0/Download
            -- @write   local:///storage/emulated/0/Download
            -- @network false
            -- @timeout 30
            --
            -- Delete what you do not need. Every path this script may touch has to be
            -- listed above, and you approve that list before it runs. The API page in the
            -- Scripts tab lists every call; the editor suggests them as you type.

            for _, item in ipairs(fs.list(paths.download)) do
              print(item.name)
            end
        """.trimIndent()
        val script = graph.scripts.create(name.trim().ifEmpty { "My script" }, stub)
        editScript(script)
        toast("New script created")
    }

    /** Put the bundled examples back, for anyone who deleted them and wants a reference. */
    fun restoreScriptExamples() {
        graph.scripts.restoreExamples()
        toast("Examples restored")
    }

    /** Opens the script in the code editor, as a real file in Filet's own storage. */
    fun editScript(script: dev.niccc2007.filet.script.Script) {
        val path = graph.files.vpath(graph.files.scriptFile(script.id))
        viewModelScope.launch {
            val node = runCatching { graph.vfs.stat(path) }.getOrNull()
            if (node == null) toast("That script file has gone missing.")
            else _openRequest.value = OpenRequest(node, HandlerId.TEXT)
        }
    }

    /** The script's file in the Scripts folder, selected: Open location for a script. */
    fun revealScript(script: dev.niccc2007.filet.script.Script) {
        val path = graph.files.vpath(graph.files.scriptFile(script.id))
        viewModelScope.launch {
            val node = runCatching { graph.vfs.stat(path) }.getOrNull()
            if (node == null) toast("That script file has gone missing.") else revealInFolder(node)
        }
    }

    fun renameScript(script: dev.niccc2007.filet.script.Script, name: String) {
        val n = name.trim()
        if (n.isEmpty() || n == script.name) return
        graph.scripts.rename(script, n)
        toast("Renamed to " + n)
    }

    fun duplicateScript(script: dev.niccc2007.filet.script.Script) {
        val copy = graph.scripts.duplicate(script)
        toast("Duplicated as " + copy.name)
    }

    fun revokeScript(script: dev.niccc2007.filet.script.Script) {
        graph.scripts.revoke(script.id)
        toast("Approval removed. It asks again next run.")
    }

    fun deleteScript(script: dev.niccc2007.filet.script.Script) {
        graph.scripts.delete(script.id)
        toast("Script deleted")
    }

    /** Re-reads scripts from disk after the editor saved one. */
    fun reloadScripts() = graph.scripts.reload()

    // ── APK work (milestone M6) ──

    /** Editing an APK and building it again. See `ApkWorks`. */
    val apkWorks = dev.niccc2007.filet.apk.ApkWorks(
        graph, viewModelScope,
        ended = { failed, said -> ended(dev.niccc2007.filet.jobs.JobKind.APK, failed, said) },
        changed = { refreshPanes() },
    )

    suspend fun inspectApk(node: VNode, first: suspend (dev.niccc2007.filet.apk.ApkInfo) -> Unit) = graph.apkTools.inspect(node.path, first)

    /** Walk into the APK as a folder - the same navigation as any other container. */
    fun browseApk(node: VNode) {
        leaveHandlers()
        val os = graph.vfs.osPath(node.path)
        if (os == null) { toast("Browse APKs from local storage."); return }
        // walking: descending into the APK that was tapped.
        focusedPane()?.navigateTo(dev.niccc2007.filet.vfs.provider.ApkProvider.mount(os))
    }

    /** Open one dex as a tree of smali. The provider does the disassembly on demand. */
    fun browseDex(node: VNode, dexEntry: String) {
        leaveHandlers()
        val os = graph.vfs.osPath(node.path)
        if (os == null) { toast("Browse APKs from local storage."); return }
        val root = dev.niccc2007.filet.vfs.provider.ApkProvider.mount(os)
        // walking: a step deeper inside the APK already mounted in this pane.
        focusedPane()?.navigateTo(root.child(dexEntry))
    }

    /** An APK's working copy, as the folder it is. */
    fun openApkFolder(node: VNode) {
        leaveHandlers()
        focusedPane()?.jumpTo(apkWorks.folder(node))
    }

    /** The top of the APK workspace at [root], where its dashboard is. */
    fun openWorkspaceRoot(root: String) {
        focusedPane()?.jumpTo(apkWorks.rootPath(root))
    }

    /** Merge from a bundle's menu: its own screen, with the question up. */
    fun mergeBundle(node: VNode) {
        apkWorks.askMerge(node)
        openApkOver(node)
    }

    /** Another APK on top of the one on screen, which Back returns to. */
    fun openApkOver(node: VNode) {
        _openRequest.value = OpenRequest(node, HandlerId.APK, back = _openRequest.value)
    }

    /**
     * The APK screen showing [node]'s path, and the manifest editor over it, shown again with [node]
     * as it now is (after a Replace). Bug avoided here: only the screen on top was looked at, so a
     * Replace saved from the manifest editor left the APK screen under it on the file in the bin.
     */
    fun reopenApk(node: VNode) {
        fun swap(r: OpenRequest?): OpenRequest? = r?.let {
            val same = it.node.path == node.path && (it.handler == HandlerId.APK || it.handler == HandlerId.MANIFEST)
            it.copy(node = if (same) node else it.node, back = swap(it.back))
        }
        _openRequest.value = swap(_openRequest.value)
    }

    private fun onApkScreen(path: String): Boolean =
        _openRequest.value?.let { it.handler == HandlerId.APK && it.node.path.toString() == path } == true

    /** The APK screen of the APK at [path], over whatever is open. */
    fun openApkAt(path: String) {
        if (onApkScreen(path)) return
        viewModelScope.launch {
            val node = runCatching { graph.vfs.stat(VPath.parse(path)) }.getOrNull()
                ?: run { toast("That APK isn't there any more."); return@launch }
            openApkOver(node)
        }
    }

    /**
     * Show on a running Activity row: where that job lives. A copy waiting on a taken name, its
     * question; an APK step or an install, the APK's screen; another app job, its dialogue.
     */
    fun showJob(job: dev.niccc2007.filet.jobs.Job) {
        when {
            dev.niccc2007.filet.clash.ClashGate.show(job.id) -> Unit
            job.kind == dev.niccc2007.filet.jobs.JobKind.APK -> openApkAt(job.from)
            job.kind == dev.niccc2007.filet.jobs.JobKind.APP && job.from.isNotEmpty() -> openApkAt(job.from)
            else -> appJobs.work.showRow(job.id)
        }
    }

    /** The page a row's work belongs to, in the pane its row was pressed in. */
    fun openJobPage(page: dev.niccc2007.filet.jobs.JobPage, pane: PaneController) = when (page) {
        dev.niccc2007.filet.jobs.JobPage.CLEAN_UP -> {
            openTab(TabTarget.MUSIC, pane)
            dev.niccc2007.filet.music.MusicAsks.ask(pane.id, dev.niccc2007.filet.music.MusicAsks.Ask.CLEAN_UP)
        }
    }

    /**
     * Why this can't be installed from where it is, or null when it can. An APK is streamed, so it
     * installs from anywhere: a Locker, a zip, a share. A bundle's pieces are reached by seeking.
     */
    fun apkInstallBlocked(node: VNode): String? =
        if (dev.niccc2007.filet.apk.SplitPackage.isSplitBundle(node.name) && graph.vfs.osPath(node.path) == null && !lockerPrivate(node)) {
            "Copy this bundle to the phone first. Filet can't open one inside an archive or on a remote."
        } else {
            null
        }

    /** Install a package. One from the Locker asks first (see [leaving]). */
    fun installApk(node: VNode) {
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.INSTALL, listOf(node)) { handed ->
            handed.firstOrNull()?.let { installApkNow(it) }
        }
    }

    /**
     * Whether the APK screen may read [node] for what it holds. Reading a Locker's file for an
     * install would stage an unsealed copy, so that one shows the install alone. A bundle is read
     * through its base APK, like any other.
     */
    fun apkScreenReads(node: VNode): Boolean =
        !(lockerPrivate(node) && (node.path.toString() in installsOn || appJobs.work.inlineOf(node.path.toString()) != null))

    /**
     * The APKs being installed, from the press to the end. A bundle is opened and listed before its
     * job begins, and in that gap a second press started a second install and a Locker's bundle was
     * read as though nothing was being installed. Main thread only.
     */
    private val installsOn = HashSet<String>()

    /** The APKs whose screen has read them for what is installed ([rememberApkInstall]). Main thread only. */
    private val apksRead = HashSet<String>()

    fun apkWasRead(node: VNode) {
        apksRead += node.path.toString()
    }

    private fun installApkNow(node: VNode) {
        // Every install happens on its APK's own screen, wherever it was asked for. One already
        // running there is shown, never started twice.
        val from = node.path.toString()
        appJobs.work.bring = ::openApkAt
        fun toItsScreen() {
            appJobs.work.looksAt(from)
            if (!onApkScreen(from)) openApkOver(node)
        }
        if (!installsOn.add(from)) {
            toItsScreen()
            return
        }
        viewModelScope.launch {
            try {
                installStreamed(node, ::toItsScreen)
            } finally {
                installsOn -= from
            }
        }
    }

    private suspend fun installStreamed(node: VNode, toItsScreen: () -> Unit) {
        // Out of the Locker, the Locker stays open until the last byte is in the install
        // session: a lock asked for meanwhile waits for it, as it does for any send.
        val hold = if (lockerPrivate(node)) {
            // line eight thousand something. send help
            graph.lockers.holdFor(listOf(node.path), send = true) ?: run { toast("The Locker is locked. Open it and try again."); return }
        } else {
            null
        }
        // The hold lets go once the last byte is in the install session (the install says when),
        // not when somebody has answered Android's own screen, which can take minutes. Once only.
        var released = false
        val release = {
            if (!released) {
                released = true
                hold?.close()
            }
        }
        try {
            toItsScreen()
            // Every install goes through [appJobs], with or without Elevated access.
            // A split bundle is a base plus its per-architecture, per-density and per-language
            // pieces, committed together in one session. An APK is streamed into a session by
            // Filet itself, so one with no plain path (inside a zip, in a closed folder, on a
            // share) installs too, and no unsealed copy of a Locker's package is left where the
            // lock cannot reach it. Handing the file to Android with ACTION_VIEW showed Filet's
            // user nothing and told Filet nothing of how it ended.
            if (dev.niccc2007.filet.apk.SplitPackage.isSplitBundle(node.name)) {
                installSplitBundle(node, release)
            } else {
                installFromLocker(node, release)
            }
        } finally {
            release()
        }
    }

    /**
     * One APK, streamed into an install session by Filet itself, on the APK's own screen (with
     * or without Elevated access). The system installer is never handed a file to read later, so no
     * unsealed copy of a Locker's package is left where the lock cannot reach it. [streamed] runs
     * when the last byte is in the session, so the Locker's hold can end there.
     */
    private suspend fun installFromLocker(node: VNode, streamed: () -> Unit) {
        appJobs.install(
            node, listOf(node.name), node.size,
            { _ -> kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { graph.vfs.openRead(node.path) to node.size }.getOrNull() } },
            // The screen reads it anyway, so its question can be asked. A Locker's file is read only
            // when its own screen was opened and read it already: that copy exists until the lock.
            readable = !lockerPrivate(node) || node.path.toString() in apksRead,
            streamed = streamed,
        )
    }

    /**
     * Install an `.xapk`, `.apkm` or `.apks`.
     *
     * The bundle is mounted as the archive it is, the pieces this device needs are chosen by
     * [dev.niccc2007.filet.apk.SplitPackage], and each one is streamed straight from inside the
     * archive into the install session. Nothing is unpacked to disk: a large bundle would
     * otherwise need twice its own size free, on the device least likely to have it.
     */
    private suspend fun installSplitBundle(node: VNode, streamed: () -> Unit) {
        val mount = runCatching {
            if (lockerPrivate(node)) {
                // A Locker bundle has no plain path to mount: it is read through its stand-in, a
                // range at a time, as opening it in the Locker does.
                graph.rangedArchives.mount(node)?.let { dev.niccc2007.filet.vfs.provider.ArchiveProvider.mount(it.absolutePath) }
            } else {
                // .path, not .toString(): toString() carries the scheme, and mounting
                // "local:///storage/..." builds a container path that cannot be read.
                dev.niccc2007.filet.vfs.provider.ArchiveProvider.mount(node.path.path)
            }
        }.getOrNull()
        if (mount == null) { toast("This bundle could not be opened."); return }

        // Every entry, wherever it is inside, and each piece by its own manifest. Bug identified here:
        // only the top of the archive was listed and pieces were told by name, so an OBB in its usual
        // folder was never found, bundletool's bundles held "no APKs", an x86_64 phone got no native
        // libraries and a feature module lost its own. See [SplitPackage].
        val source = dev.niccc2007.filet.apk.BundleReader.Mounted(graph.vfs, mount)
        val bundle = try {
            if (node.name.endsWith(".apkm", ignoreCase = true)) graph.apkTools.oldApkm(node.path)?.let { toast(it); return }
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                dev.niccc2007.filet.apk.BundleReader.read(source, node.name, dev.niccc2007.filet.apk.BundleReader.phone(graph.app))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(if (e is dev.niccc2007.filet.apk.BundleUnreadable) e.message!! else "This bundle could not be read: ${e.message ?: "unreadable"}")
            return
        }
        val chosen = bundle.used

        // Elevated access can write Android/obb, so the OBB goes where the game looks.
        suspend fun placeObbs(): String? {
            val obbs = bundle.gameData
            if (obbs.isEmpty()) return null
            val placed = obbs.count { o ->
                val to = o.target ?: return@count false
                runCatching {
                    kotlinx.coroutines.withContext(Dispatchers.IO) {
                        val dest = dev.niccc2007.filet.vfs.VPath.of("local", "/storage/emulated/0/$to")
                        dest.parent?.let { ensureFolder(it) }
                        source.open(o.entry).use { input -> graph.vfs.openWrite(dest).useWhole { input.copyTo(it, 256 * 1024) } }
                    }
                }.isSuccess
            }
            return if (placed == obbs.size) "Data file placed" else "Its OBB data file has to be placed by hand"
        }

        // One dialogue says everything, from the first byte to Open, with or without Elevated
        // access. Without it an OBB can't be placed (Android/obb is closed), and the dialogue says so.
        appJobs.install(
            node, chosen.map { it.entry }, chosen.sumOf { it.size.coerceAtLeast(0) },
            { entry ->
                val piece = chosen.firstOrNull { it.entry == entry }
                if (piece == null) null
                else kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { source.open(entry) to piece.size }.getOrNull() }
            },
            readable = !lockerPrivate(node),
            afterStep = "Place its data file".takeIf { graph.elevated.running && bundle.gameData.isNotEmpty() },
            after = { listOfNotNull(placeObbs()) },
            streamed = streamed,
        )
    }

    fun editManifest(node: VNode) {
        // Back to the APK it was opened from, not out to the folder.
        _openRequest.value = OpenRequest(node, HandlerId.MANIFEST, back = _openRequest.value)
    }

    /** The edited manifest saved into the APK, as a new one or in its place: asked first (ApkSavePrompt). */
    fun applyManifest(node: VNode, text: String, then: () -> Unit) =
        apkWorks.askManifest(node, dev.niccc2007.filet.apk.ApkWorkWords.stem(node.name), text, then)

    // ── provenance ──

    val bridge get() = graph.bridge

    /**
     * Where this file came from, asking the index first and the companion app second.
     *
     * Index first because it is local and instant; the bridge second because the other app
     * may know about a file that arrived before Filet ever crawled it.
     */
    suspend fun provenanceOf(path: VPath): dev.niccc2007.filet.index.Provenance? =
        graph.index.provenanceOf(path) ?: graph.bridge.provenanceOf(path.toString())

    /** Search by where a file came from, which is the thing nothing else on Android does. */
    fun searchByOrigin(origin: String) {
        val pane = focusedPane() ?: return
        pane.openSearch(true)
        // Widened deliberately. `from:` is a field rather than a reach now (SEARCH.md §13.4),
        // so without this the question would be asked of whichever folder the pane happened to
        // be standing in - and "where did this come from" is never a question about one folder.
        pane.setReach(ReachLadder.wholePhone(pane.reachDrives))
        pane.setQuery("from:$origin")
    }

    fun requestRedownload(origin: String, format: String?, name: String?) {
        val intent = graph.bridge.requestRedownload(origin, format, name)
        if (intent == null) toast("Trawl is not installed, or is signed with a different key.")
        else onIntent?.invoke(intent)
    }

    fun refreshBridgeJobs() {
        viewModelScope.launch { runCatching { graph.bridge.pullJobs() } }
    }

    // ── nearby (milestone M9) ──

    val nearby get() = graph.nearby
    val connections get() = graph.connections

    /**
     * Open a saved network place in the focused pane.
     *
     * This did not exist. The Remotes row had an Edit button and nothing else, so a place could
     * be added and then never reached - which reads as the connection having silently failed.
     *
     * The path shape is the one every network provider shares: `scheme:///<connectionId>/<path>`,
     * so the provider looks the connection up by id and a VPath stays a plain string.
     */
    fun openConnection(c: dev.niccc2007.filet.vfs.provider.net.NetConnection, rest: String = "", into: PaneController? = null) {
        val pane = into ?: focusedPane() ?: return
        // **The share is part of the path.** Every network provider addresses as
        // `scheme:///<id>/<share>/<rest>`, and the roots listing builds exactly that. Leaving the
        // share out navigated to `scheme:///<id>`, so the client asked the server for `/` - which
        // a hosting phone answers 400, because nothing lives above `/a/<code>`. It presented as
        // an empty folder rather than as an error, which is why it looked like a listing problem.
        val parts = listOf(c.share, c.startPath, rest)
            .map { it.trim('/') }
            .filter { it.isNotEmpty() }
        val path = dev.niccc2007.filet.vfs.VPath.of(
            c.protocol.scheme,
            "/" + c.id + if (parts.isEmpty()) "" else "/" + parts.joinToString("/"),
        )
        pane.jumpTo(path)
        // Stamped on OPEN, which is the intent. A share reached for and failed is still the
        // one most likely to be reached for again - that is when somebody is fixing it.
        graph.connections.save(c.copy(lastUsedAt = System.currentTimeMillis()))
        bumpRemotes()
        toast("Opening " + c.label.ifEmpty { c.host })
    }

    /**
     * The name of a saved network place, for a path that carries its id.
     *
     * Network paths are `scheme:///<connectionId>/<remote>`, so the head of every breadcrumb was
     * a generated id nobody has seen. Null for anything that is not a known connection, and the
     * caller then draws the raw segment - a path that still works, just less friendly.
     */
    /** The icon inside an APK file, for the inspector's identity block. On a share too. */
    suspend fun apkIcon(node: VNode): android.graphics.Bitmap? = graph.apkTools.icon(node.path, 128)

    /** How many of [permissions] Android classes as dangerous. */
    suspend fun dangerousPermissionCount(permissions: List<String>) =
        graph.apkTools.dangerousCount(permissions)

    /** Which permissions Android classes as dangerous, so the inspector can lead with them. */
    suspend fun dangerousPermissions(permissions: List<String>) =
        graph.apkTools.dangerous(permissions)

    fun connectionName(scheme: String, id: String): String? = dev.niccc2007.filet.home.PlaceNames.connection(graph, scheme, id)

    private val _fastShare = MutableStateFlow<List<VNode>?>(null)

    /** What the Fast share sheet is open for. See `nearby/FastShareSheet.kt`. */
    val fastShareFor: StateFlow<List<VNode>?> = _fastShare.asStateFlow()

    /** Fast share [nodes]: the QR on top, the Filets nearby under it. A Locker file asks first. */
    fun openFastShare(nodes: List<VNode>) {
        if (nodes.isEmpty()) { toast("Select something first."); return }
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.FAST, nodes, run = ::openFastShareNow)
    }

    /** [openFastShare], already allowed: the hand-off dialogue's Fast share instead comes here. */
    private fun openFastShareNow(nodes: List<VNode>) {
        _fastShare.value = nodes
    }

    fun closeFastShare() { _fastShare.value = null }

    // ── Filet Portal ──

    val portal get() = graph.portal

    private val _portalShown = MutableStateFlow<Long?>(null)

    /** The Portal send whose sheet is open. See `portal/PortalScreen.kt`. */
    val portalShown: StateFlow<Long?> = _portalShown.asStateFlow()

    fun openPortalSend(id: Long) { _portalShown.value = id }

    fun closePortalSend() { _portalShown.value = null }

    /**
     * Draft [id]'s "Add a picture, GIF or video", in Filet's own picker: the sheet steps aside for
     * the pick and comes back with the picture, or as it was on a cancel, the way the link
     * dialogue does for its Change.
     *
     * Bug identified here: the sheet launched the system's photo picker, a second picker beside
     * Filet's own, which saw only the media index (no shares, no drives, no Filet folders) and
     * looked like another app.
     *
     * A Locker file is refused: a Portal send is public to anyone with its link, and the Locker's
     * files leave only through the Locker's own door, which offers no Portal.
     */
    fun pickPortalPicture(id: Long) {
        _portalShown.value = null
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = "Choose " + dev.niccc2007.filet.portal.PortalAttach.WHAT,
                want = dev.niccc2007.filet.pick.PickSpec.Want.FILE,
                accept = dev.niccc2007.filet.pick.PickFilter.Mime(
                    dev.niccc2007.filet.portal.PortalAttach.TYPES,
                    dev.niccc2007.filet.portal.PortalAttach.WHAT,
                ),
                verb = "attach",
                subject = "to the Portal send",
            ),
        ) pick@{ r ->
            val path = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            // Back on a cancel too, with what was typed (kept in the draft by the sheet).
            if (portal.sends.value.any { it.id == id && it.draft }) _portalShown.value = id
            if (path == null) return@pick
            if (dev.niccc2007.filet.locker.LockerPaths.isPrivate(path)) {
                toast("Locker files can't be shown on a Portal send.")
                return@pick
            }
            viewModelScope.launch { portal.attach(id, path)?.let(::toast) }
        }
    }

    private val _portalReceiving = MutableStateFlow<dev.niccc2007.filet.link.PortalLink?>(null)

    /** The Portal link whose files are on offer. */
    val portalReceiving: StateFlow<dev.niccc2007.filet.link.PortalLink?> = _portalReceiving.asStateFlow()

    private val _portalInto = MutableStateFlow<dev.niccc2007.filet.vfs.VPath?>(null)

    /** Where a Portal download lands; null for Filet/Received. */
    val portalInto: StateFlow<dev.niccc2007.filet.vfs.VPath?> = _portalInto.asStateFlow()

    fun openPortalReceive(link: dev.niccc2007.filet.link.PortalLink) {
        _portalInto.value = null
        _portalReceiving.value = link
    }

    fun closePortalReceive() { _portalReceiving.value = null }

    fun setPortalInto(path: dev.niccc2007.filet.vfs.VPath?) { _portalInto.value = path }

    /**
     * Pick the folder a Portal download lands in. The sheet steps aside for the picker, which
     * draws under any dialog, and comes back with the folder chosen.
     */
    fun pickPortalFolder() {
        val link = _portalReceiving.value ?: return
        _portalReceiving.value = null
        val spec = dev.niccc2007.filet.pick.PickSpec(
            title = "Choose where the files land",
            want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
            subject = "Filet Portal",
        )
        pick(spec) { result ->
            (result as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths?.firstOrNull()?.let { _portalInto.value = it }
            _portalReceiving.value = link
        }
    }

    /** Send [nodes] with Filet Portal and open the send's sheet, which shows it going. */
    fun portalSend(nodes: List<VNode>) {
        if (nodes.isEmpty()) { toast("Select something first."); return }
        if (graph.portal.usable().isEmpty()) {
            toast("No Portal host keeps files that long. Change it on the Portal page.")
            return
        }
        // A Locker file reads Portal's warning first, ask switched on or off: it goes to a host
        // on the internet, out of the Locker's reach. Its name is not kept in Portal's list.
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.PORTAL, nodes) { handed ->
            _portalShown.value = graph.portal.send(handed)
        }
    }

    fun pickToPortal() {
        // Files and folders: Portal sends a folder as a zip it makes first.
        val spec = dev.niccc2007.filet.pick.PickSpec(
            title = "Choose files and folders to send with Portal",
            want = dev.niccc2007.filet.pick.PickSpec.Want.ITEMS,
            subject = "Filet Portal",
        )
        pick(spec) { result ->
            val paths = (result as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths ?: return@pick
            viewModelScope.launch {
                portalSend(paths.mapNotNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull() })
            }
        }
    }

    /** Fast share the selection, from the selection bar or the hold menu. */
    fun fastShareSelection() {
        val items = focusedPane()?.selectedNodes().orEmpty()
        focusedPane()?.clearSelection()
        openFastShare(items)
    }

    /** The Share page's QR button and Show QR and link: fast share files already shared. */
    fun fastShareShared(entries: List<dev.niccc2007.filet.nearby.SharedEntry>) {
        viewModelScope.launch {
            val nodes = entries.mapNotNull { e -> runCatching { graph.vfs.stat(e.path) }.getOrNull() }
            if (nodes.isEmpty()) toast("That file is no longer there.") else openFastShare(nodes)
        }
    }

    /** The Share page's Add files and Fast share: files picked in Filet's own browser. */
    fun pickToShare(fast: Boolean) {
        // Files and folders: a shared folder is offered whole, and a browser gets it as a zip.
        val spec = dev.niccc2007.filet.pick.PickSpec(
            title = if (fast) "Choose files and folders to fast share" else "Choose files and folders to share on this network",
            want = dev.niccc2007.filet.pick.PickSpec.Want.ITEMS,
            subject = if (fast) "a fast share" else "the Share page",
        )
        pick(spec) { result ->
            val paths = (result as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths ?: return@pick
            viewModelScope.launch {
                val nodes = paths.mapNotNull { p -> runCatching { graph.vfs.stat(p) }.getOrNull() }
                if (fast) {
                    openFastShare(nodes)
                } else {
                    leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.NEARBY, nodes) { handed ->
                        handed.forEach { graph.nearby.shared.share(it) }
                        if (!graph.nearby.isRunning()) graph.nearby.start()
                        toast(if (handed.size == 1) "Shared ${handed.first().name}" else "${handed.size} shared")
                    }
                }
            }
        }
    }

    /** Offer the selection to peers and browsers, in place - nothing is copied. */
    fun shareSelectionNearby() {
        val items = focusedPane()?.selectedNodes().orEmpty()
        if (items.isEmpty()) { toast("Select something first."); return }
        focusedPane()?.clearSelection()
        shareNearby(items)
    }

    /** Onto the Share page. A Locker file asks first, and comes off the page at each lock. */
    fun shareNearby(items: List<VNode>) {
        if (items.isEmpty()) return
        leaving.leave(dev.niccc2007.filet.locker.LockerLeave.Way.NEARBY, items) { handed ->
            handed.forEach { graph.nearby.shared.share(it) }
            if (!graph.nearby.isRunning()) graph.nearby.start()
            toast("${handed.size} shared \u2014 open Nearby for the link")
        }
    }

    /**
     * Put the selection's paths on the clipboard as text.
     *
     * The OS spelling where there is one - `/storage/emulated/0/Download/a.txt` - because that
     * is what you paste into a terminal or a script. A backend with no OS path falls back to
     * the VFS spelling, which at least round-trips inside Filet rather than being a lie that
     * looks like a path.
     */
    fun copyPathsOfSelection() = withSelection { items -> copyPathsOf(items) }

    fun copyPathsOf(items: List<VNode>) {
        if (items.isEmpty()) return
        val text = items.joinToString("\n") { graph.vfs.osPath(it.path) ?: it.path.toString() }
        copyText(text, if (items.size == 1) "Path copied" else "${items.size} paths copied")
    }

    fun copyText(text: String, message: String) {
        val cm = graph.app.getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("filet", text))
        toast(message)
    }

    /**
     * [copyText] for a password, a two-factor secret or an activation code: marked sensitive, so
     * Android 13 and later leave it out of the clipboard preview and the keyboard's suggestions.
     */
    fun copySecret(text: String, message: String) {
        val cm = graph.app.getSystemService(android.content.ClipboardManager::class.java)
        val clip = android.content.ClipData.newPlainText("filet", text)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm?.setPrimaryClip(clip)
        toast(message)
    }

    // ── remotes (milestone M8) ──

    private val _remotesRevision = MutableStateFlow(0)
    val remotesRevision: StateFlow<Int> = _remotesRevision.asStateFlow()

    /**
     * Put the left pane on the right and the right pane on the left.
     *
     * Only the two ACTIVE indices move, not the tab list: swapping the tabs themselves would
     * reorder the strip, which is a different thing the user did not ask for and would have to
     * undo by dragging.
     *
     * Focus follows the pane, not the side. Somebody who swaps because they want to act on the
     * other tree has already chosen which tree they mean, and moving the focus to whatever
     * happens to be on the left afterwards throws that away.
     */
    fun swapPanes() {
        if (_state.value.split == SplitMode.OFF) return
        _state.update {
            it.copy(
                activeA = it.activeB,
                activeB = it.activeA,
                focused = if (it.focused == Side.A) Side.B else Side.A,
            )
        }
        // The divider sits at a fraction of the body, so a split that is not 50/50 would
        // otherwise leave the pane that just moved with the other one's share of the screen.
        prefs.setSplitRatio(1f - prefs.splitRatio.value)
        toast("Panes swapped")
    }

    // ── what Home opens ──

    /** Shown once ever, after the first time a folder becomes Home. */
    private val _homeHint = MutableStateFlow(false)
    val homeHint: StateFlow<Boolean> = _homeHint.asStateFlow()

    fun setHomeFolder(path: VPath?) {
        prefs.setHomeFolder(path?.toString())
        if (HomeTarget.shouldRemind(prefs.homeHintShown.value, settingAFolder = path != null)) {
            _homeHint.value = true
            prefs.markHomeHintShown()
        } else {
            toast(if (path == null) "Home is the overview again" else "Home is now this folder")
        }
        // Every open Home pane, not just the visible one: a tab left on Home in the other half
        // of a split would otherwise keep drawing the old target until it was navigated.
        _state.update { it.copy(revision = it.revision + 1) }
    }

    fun dismissHomeHint() { _homeHint.value = false }

    /**
     * What a Home pane should draw right now.
     *
     * Existence is checked here rather than stored, because the folder can be deleted or an SD
     * card removed between one launch and the next, and Home is the screen that opens first.
     */
    fun homeResolution(): HomeTarget.Resolution {
        val stored = prefs.homeFolder.value?.let { runCatching { VPath.parse(it) }.getOrNull() }
        return HomeTarget.resolve(stored) { p ->
            runCatching { kotlinx.coroutines.runBlocking { graph.vfs.stat(p) } != null }
                .getOrDefault(false)
        }
    }

    // ── hosting this phone over WebDAV ──

    val davState: StateFlow<dev.niccc2007.filet.webdav.DavState> get() = graph.davState

    /**
     * Start one share, and keep an eye on the idle clocks while anything runs.
     *
     * The idle check is a slow poll rather than a scheduled stop, because a window can be changed
     * while a share is running and a timer set at start would carry the old value. One poll covers
     * every share; each has its own window and closes itself on its own terms.
     */
    fun startHosting(id: Long) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                graph.webdav.start(id)
            }
            val up = graph.davState.value.shares.firstOrNull { it.id == id }?.running == true
            if (up) {
                // The same foreground service the share uses. Without it the socket lives only
                // as long as the process does, and a drive letter that vanishes on switching
                // apps is worse than no drive letter.
                dev.niccc2007.filet.nearby.NearbyService.start(graph.app)
                toast("Sharing on the network")
            } else {
                toast("Could not start this share")
            }
        }
        watchHostIdle()
    }

    private var hostIdleWatch: kotlinx.coroutines.Job? = null

    private fun watchHostIdle() {
        if (hostIdleWatch?.isActive == true) return
        hostIdleWatch = viewModelScope.launch {
            while (graph.davState.value.running) {
                kotlinx.coroutines.delay(30_000)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    graph.webdav.stopIfIdle()
                }
            }
        }
    }

    /** Stop one share. The others, and the socket, stay up if any remain. */
    fun stopHosting(id: Long) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                graph.webdav.stop(id)
            }
            // Nudged rather than stopped: another share may still be running behind it, and this
            // lets the service work out for itself whether it still has a reason to exist.
            dev.niccc2007.filet.nearby.NearbyService.start(graph.app)
            toast("Stopped sharing")
        }
    }

    /** Stop everything. What the card's top-level stop means. */
    fun stopAllHosting() {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) { graph.webdav.stop() }
            dev.niccc2007.filet.nearby.NearbyService.start(graph.app)
            toast("Stopped hosting")
        }
    }

    /** Bring up every share that asked to open with Filet. Called once, at startup. */
    fun startAutoHosting() {
        if (dev.niccc2007.filet.webdav.DavShares.autoStarting(graph.webdav.shares).isEmpty()) return
        viewModelScope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                graph.webdav.startAutoShares()
            }
            if (graph.davState.value.running) {
                dev.niccc2007.filet.nearby.NearbyService.start(graph.app)
                watchHostIdle()
            }
        }
    }

    // ---- editing the share list ------------------------------------------------------------

    private fun publishDav() {
        graph.davState.value = graph.webdav.state()
    }

    /**
     * Store an edited or new share.
     *
     * A running share keeps running on the settings it started with: moving a root under a drive
     * Explorer has already mounted leaves it holding paths that no longer resolve, which looks to
     * the user like every file vanished. The card says so rather than the change being silent.
     */
    fun saveShare(share: dev.niccc2007.filet.webdav.DavShare) {
        val shares = graph.webdav.shares
        val clean = share.copy(
            label = share.label.trim().ifBlank { "Share" },
            code = share.code?.trim()?.takeIf { it.isNotEmpty() },
        )
        val before = shares.firstOrNull { it.id == clean.id }
        graph.webdav.shares = dev.niccc2007.filet.webdav.DavShares.upsert(shares, clean)
        val live = graph.davState.value.shares.firstOrNull { it.id == clean.id }?.running == true
        if (live) {
            // Policy reaches the running share at once. Only the endpoint waits, and only then is
            // there anything to warn about - a blanket warning is what made "allow changes" look
            // like it had been saved and ignored.
            graph.webdav.applyLive(clean)
            if (before != null && dev.niccc2007.filet.webdav.DavShares.needsRestart(before, clean)) {
                toast("The address changed - restart this share to use it")
            }
        }
        publishDav()
    }

    /** A new share, named and coded so it cannot collide with one already there. */
    fun newShare(): dev.niccc2007.filet.webdav.DavShare {
        val shares = graph.webdav.shares
        return dev.niccc2007.filet.webdav.DavShare(
            id = dev.niccc2007.filet.webdav.DavShares.newId(shares),
            label = dev.niccc2007.filet.webdav.DavShares.freeLabel(shares, "New share"),
            scope = dev.niccc2007.filet.webdav.DavScope.WHOLE_PHONE,
        )
    }

    fun deleteShare(id: Long) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                graph.webdav.stop(id)
            }
            val before = graph.webdav.shares
            graph.webdav.shares = dev.niccc2007.filet.webdav.DavShares.remove(before, id)
            publishDav()
            if (graph.webdav.shares.size == before.size) toast("Keeping the last share")
            else toast("Share removed")
        }
    }

    /**
     * Let the desktop change files, for this session only.
     *
     * Applies to a running share immediately - unlike the settings above, because this one is not
     * baked into the endpoint and revoking it has to be instant to be worth having.
     */
    fun setShareWritable(id: Long, on: Boolean) {
        graph.webdav.setWritable(id, on)
        val shares = graph.webdav.shares
        graph.webdav.shares = dev.niccc2007.filet.webdav.DavShares.upsert(
            shares,
            shares.first { it.id == id }.copy(writable = on),
        )
        publishDav()
    }

    fun kickHostClient(address: String) {
        graph.webdav.kick(address)
    }

    fun setHostPort(port: Int) {
        graph.webdav.preferredPort = port.coerceIn(1024, 65535)
        publishDav()
        if (graph.davState.value.running) toast("Takes effect the next time you start hosting")
    }

    /**
     * A share editor to reopen, carrying what was typed into it before a folder was picked.
     *
     * Bug identified here: the picker opens in a tab of its own, so the editor closed for it and
     * its draft lived nowhere. The pick was then applied to the stored share by id - and a new
     * share is not stored until Save, so the lookup found nothing and the folder was dropped
     * along with the name and code typed so far. The draft is held here instead, where leaving
     * the Remotes tab cannot reach it, and the editor comes back with it either way.
     */
    private val _shareDraft = MutableStateFlow<dev.niccc2007.filet.webdav.DavShare?>(null)
    val shareDraft: StateFlow<dev.niccc2007.filet.webdav.DavShare?> = _shareDraft.asStateFlow()

    fun shareDraftTaken() {
        _shareDraft.value = null
    }

    /**
     * Pick a folder for a share being edited: one more, or another in the place of [replacing]. Opens on Home,
     * as every pick does.
     *
     * Nothing is saved: the folder joins the draft, and Save in the editor stores it with the
     * rest. A cancelled pick reopens the editor unchanged.
     */
    fun pickShareFolder(draft: dev.niccc2007.filet.webdav.DavShare, replacing: String? = null) {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Share this folder",
                dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "Share this one",
                verb = "share",
            ),
        ) { r ->
            val dest = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first
            _shareDraft.value = when {
                dest == null -> draft
                replacing != null -> draft.withFolders(draft.folders.map { if (it == replacing) dest.toString() else it })
                else -> draft.withFolders(draft.folders + dest.toString())
            }
        }
    }


    /**
     * The addresses a computer can reach this phone on, reused from the Nearby server.
     *
     * One walk of the interfaces, not two: they answer the same question and having each keep
     * its own copy is how the two screens came to disagree about which network the phone is on.
     */
    fun hostAddresses(): List<dev.niccc2007.filet.nearby.NetAddress> =
        dev.niccc2007.filet.nearby.NetAddresses.all()

    /**
     * Re-read the saved connections and the root grant on the next composition.
     *
     * Its own counter rather than the app revision because the Remotes pane keys its reads on
     * this one; bumping the app revision instead recomposes the pane without invalidating
     * either `remember`, which is exactly how the refresh there came to do nothing.
     */
    fun bumpRemotes() {
        _remotesRevision.value = _remotesRevision.value + 1
    }

    /** Phones on this network that are hosting right now. */
    val davBeacon get() = graph.davBeacon

    /**
     * Teach saved remotes the addresses their devices are currently seen at.
     *
     * Runs for as long as the app is in the foreground - the scan is started by the activity
     * rather than by a screen, which is the correction: this collector was already here and the
     * flow it watches was only ever filled while the Remotes screen was open, so learning could
     * not happen in the background it was written for.
     *
     * What a sighting is allowed to write lives in `Sightings`, with its test. Two things follow
     * from one: an address for a device the entry recognises, and - for an entry that has no
     * device id and is sitting at an address the host is announcing from - the id itself, which
     * is what lets it recognise anything at all afterwards.
     */
    fun watchDiscoveredAddresses(): kotlinx.coroutines.Job = viewModelScope.launch {
        // The devices heard at the last announcement. One heard now that was not then has just
        // come back (woken, joined this network, started sharing), so its drive answers now,
        // whether or not its address changed (hub 6a2003dd41690a06).
        var heard = emptySet<String>()
        graph.davBeacon.state.collect { state ->
            var learned = false
            for (h in state.hosts) {
                if (graph.connections.learnFrom(sightingOf(h))) learned = true
            }
            val now = state.hosts.mapTo(HashSet()) { it.key }
            val arrived = (now - heard).isNotEmpty()
            heard = now
            if (arrived && !learned) applyRefresh(RefreshTarget.VOLUMES, null)
            // Only when something actually changed: discovery re-announces constantly, and a
            // bump per packet would re-list the panes forever.
            if (learned) {
                bumpRemotes()
                // And re-probe the drives straight away. A remote that has just been taught where
                // its device went is reachable NOW; waiting for the next poll leaves its storage
                // card reading Offline for up to a poll interval after it is actually back, which
                // is the difference between "it recovered" and "it recovered eventually".
                applyRefresh(RefreshTarget.VOLUMES, null)
            }
        }
    }

    /**
     * Network check's "Use the new address": [id] learns [host] and tries it first from now on.
     * The typed address is kept, not replaced: a device that moved back finds it again.
     */
    fun useRemoteAddress(id: String, host: String) {
        val c = graph.connections.byId(id) ?: return
        graph.connections.learnAddress(id, host)
        graph.connections.noteGood(id, host)
        bumpRemotes()
        toast("${c.label.ifEmpty { c.host }} now tries $host first")
    }

    /** Network check, in the focused pane: the door every "did not answer" line links to. */
    fun openNetworkCheck() {
        openPage(Page(PaneKind.NETCHECK, "Network check"))
    }

    /** Announce again and listen again everywhere; see FiletGraph.restartDiscovery. */
    fun restartDiscovery() = graph.restartDiscovery()

    /** A discovered host as the matching rules see it. */
    fun sightingOf(h: dev.niccc2007.filet.webdav.DavHost) =
        dev.niccc2007.filet.vfs.provider.net.Sightings.Seen(h.deviceId, h.host, h.port, h.shareId)

    /** The saved remote a discovered host already is, or null when it is something new. */
    fun savedRemoteFor(h: dev.niccc2007.filet.webdav.DavHost) =
        graph.connections.savedFor(sightingOf(h))

    /**
     * Attach a discovered host to a remote that was saved by hand, on the person's word.
     *
     * Needed because automatic learning has one gap it cannot close by itself: an entry with no
     * device id, whose address has ALREADY changed, has nothing left to match on. Every entry
     * made before ids existed is one network change away from that, and this is the one tap that
     * ends it - afterwards the entry carries the id and keeps up on its own.
     */
    fun linkRemote(connectionId: String, h: dev.niccc2007.filet.webdav.DavHost) {
        val c = graph.connections.byId(connectionId) ?: return
        if (graph.connections.link(connectionId, sightingOf(h))) {
            bumpRemotes()
            toast("${c.label.ifEmpty { c.host }} now knows ${h.host}")
        } else {
            toast("${c.label.ifEmpty { c.host }} already knew that address")
        }
    }

    /**
     * What happened when each remote was last dialled, by connection id.
     *
     * In memory rather than stored. A verdict is a fact about the network a moment ago, and a
     * remembered one is a claim about a share that may well have been unplugged since - which
     * is the thing the screen's own comment refused to make before there was a probe at all.
     */
    private val _remoteTests = MutableStateFlow(
        emptyMap<String, dev.niccc2007.filet.remotes.RemoteProbe.Verdict>(),
    )
    val remoteTests: StateFlow<Map<String, dev.niccc2007.filet.remotes.RemoteProbe.Verdict>> =
        _remoteTests.asStateFlow()

    /** Which remotes are being dialled right now, so their row can say so. */
    private val _remoteTesting = MutableStateFlow(emptySet<String>())
    val remoteTesting: StateFlow<Set<String>> = _remoteTesting.asStateFlow()

    /**
     * Dial a saved remote and say what happened.
     *
     * ## Why this lists rather than opening a socket
     *
     * A bare TCP connect would prove something is listening on the port and nothing else - not
     * that the credentials work, not that the share name exists, not that the protocol version
     * is one both ends speak. Those are the failures people actually have, and all three
     * present as a successful connect. Listing the remote's own root is the cheapest operation
     * that exercises the whole path, and it is the same call that a tap on the row makes - so a
     * green verdict means the thing somebody is about to do will work.
     *
     * The classification is `RemoteProbe`, which is pure and tested. Nothing here has an
     * opinion about what an exception means.
     */
    fun testConnection(
        c: dev.niccc2007.filet.vfs.provider.net.NetConnection,
        onDone: ((dev.niccc2007.filet.remotes.RemoteProbe.Verdict) -> Unit)? = null,
    ) {
        if (c.id in _remoteTesting.value) return
        _remoteTesting.value = _remoteTesting.value + c.id
        viewModelScope.launch {
            val parts = listOf(c.share, c.startPath)
                .map { it.trim('/') }
                .filter { it.isNotEmpty() }
            val path = VPath.of(
                c.protocol.scheme,
                "/" + c.id + if (parts.isEmpty()) "" else "/" + parts.joinToString("/"),
            )
            // Every address this remote has, because that is what opening it would try.
            //
            // Bug identified here: the backstop below was one address's timeout plus a margin,
            // while `NetDial` walks the saved addresses in SEQUENCE - so a remote with three
            // addresses needed up to three timeouts to finish and the test killed it after one.
            // The second and third address were never dialled, and the verdict handed back was
            // the first address's timeout. Testing a remote whose primary address had moved
            // therefore always failed, while OPENING the same remote worked, because opening it
            // was never under this clock.
            //
            // The budget is per address, so the test gets exactly the chance the real thing
            // does. Capped, because a long timeout times the addresses allowed by `Endpoints`
            // would otherwise let one row spin for a quarter of an hour.
            val tried = graph.connections.candidates(c)
            val budgetMs = (tried.size.coerceAtLeast(1) * (c.timeoutSeconds.coerceIn(5, 60) + 5) * 1000L)
                .coerceAtMost(180_000L)
            val verdict = runCatching {
                withContext(Dispatchers.IO) {
                    // The provider's own timeout should fire first; this is the backstop for a
                    // server that accepts a socket and then says nothing.
                    kotlinx.coroutines.withTimeout(budgetMs) {
                        graph.vfs.list(path) { }
                    }
                }
            }
            val result = verdict.fold(
                onSuccess = {
                    // WHICH address answered, not just that one did. `NetDial` writes the
                    // address that worked to `lastGood`, so after a successful dial this names
                    // it - and on a remote with several addresses that is the one thing the
                    // test is being asked.
                    val good = graph.connections.byId(c.id)?.lastGood?.takeIf { it.isNotBlank() }
                    when {
                        good == null -> dev.niccc2007.filet.remotes.RemoteProbe.WORKING
                        tried.size <= 1 -> dev.niccc2007.filet.remotes.RemoteProbe.WORKING
                        else -> dev.niccc2007.filet.remotes.RemoteProbe.WORKING.copy(detail = "at $good")
                    }
                },
                onFailure = {
                    val v = dev.niccc2007.filet.remotes.RemoteProbe.verdictFor(it)
                    // A remote with one address that failed says why. One with several says how
                    // many were tried, because "unreachable" on a three-address remote reads as
                    // the other two having been skipped - which is exactly what used to happen.
                    if (tried.size <= 1) v
                    else v.copy(
                        detail = listOf(v.detail, "${tried.size} addresses tried")
                            .filter { d -> d.isNotBlank() }
                            .joinToString(" · "),
                    )
                },
            )
            _remoteTests.value = _remoteTests.value + (c.id to result)
            _remoteTesting.value = _remoteTesting.value - c.id
            onDone?.invoke(result)
        }
    }

    /**
     * Try a place from the add form before it is saved: open it the way a tap on its row would,
     * and say what happened. Returns the verdict, whose label on success is the line to show
     * ("Connected · 3 shared folders").
     *
     * Through the same providers a saved place uses, so a green Test means opening it will work.
     * The place is held as a try (`NetConnections.tryOut`) under an id of its own, so nothing is
     * saved, no drive card is drawn, and a saved place being edited keeps its open session; the
     * try is let go afterwards, which closes what it opened.
     */
    suspend fun tryPlace(
        c: dev.niccc2007.filet.vfs.provider.net.NetConnection,
        /** A Filet phone or PC: a refusal for want of a sign-in opens the form's sign-in fields. */
        filet: Boolean = false,
    ): dev.niccc2007.filet.remotes.RemoteProbe.Verdict {
        val trial = c.copy(id = "try" + System.nanoTime().toString(36), lastGood = "")
        graph.connections.tryOut(trial)
        try {
            val parts = listOf(trial.share, trial.startPath).map { it.trim('/') }.filter { it.isNotEmpty() }
            val path = VPath.of(
                trial.protocol.scheme,
                "/" + trial.id + if (parts.isEmpty()) "" else "/" + parts.joinToString("/"),
            )
            val serverTop = trial.protocol == dev.niccc2007.filet.vfs.provider.net.NetProtocol.SMB && parts.isEmpty()
            val budgetMs = (graph.connections.candidates(trial).size.coerceAtLeast(1) *
                (trial.timeoutSeconds.coerceIn(5, 60) + 5) * 1000L).coerceAtMost(180_000L)
            val listed = runCatching {
                withContext(Dispatchers.IO) {
                    kotlinx.coroutines.withTimeout(budgetMs) {
                        var n = 0
                        graph.vfs.list(path) { batch -> n += batch.size }
                        n
                    }
                }
            }
            return listed.fold(
                onSuccess = { n ->
                    dev.niccc2007.filet.remotes.RemoteProbe.WORKING.copy(
                        label = dev.niccc2007.filet.remotes.RemoteProbe.connected(n, serverTop),
                    )
                },
                onFailure = {
                    dev.niccc2007.filet.remotes.RemoteProbe.tried(
                        it,
                        anonymous = trial.anonymous,
                        smb = trial.protocol == dev.niccc2007.filet.vfs.provider.net.NetProtocol.SMB,
                        filet = filet,
                    )
                },
            )
        } finally {
            withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { graph.connections.endTry(trial.id) }
        }
    }

    /**
     * The shared folders of the PC or NAS typed into the add form, signed in with what is typed:
     * Find shares. A failure comes back as the same verdict Test would give.
     */
    suspend fun findShares(
        c: dev.niccc2007.filet.vfs.provider.net.NetConnection,
    ): Result<List<dev.niccc2007.filet.vfs.provider.net.SmbShares.Share>> {
        val trial = c.copy(id = "try" + System.nanoTime().toString(36), share = "", lastGood = "")
        graph.connections.tryOut(trial)
        return try {
            runCatching { graph.smb.shares(trial.id) }
        } finally {
            withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { graph.connections.endTry(trial.id) }
        }
    }

    /** The address behind a name typed into the add form; see `NetNames`. */
    suspend fun findName(name: String): dev.niccc2007.filet.remotes.NetNames.Found? =
        dev.niccc2007.filet.remotes.NetNames.resolve(name)

    /** Copy a saved remote, credentials and all, as a new entry waiting to be edited. */
    fun duplicateConnection(
        c: dev.niccc2007.filet.vfs.provider.net.NetConnection,
    ): dev.niccc2007.filet.vfs.provider.net.NetConnection =
        c.copy(
            id = graph.connections.newId(),
            label = (c.label.ifEmpty { c.host }) + " copy",
            // Not carried: the new entry has not been opened, and a learned address belongs to
            // the device that taught it rather than to a copy of its settings.
            lastUsedAt = 0L,
            lastGood = "",
        )

    fun forgetConnection(c: dev.niccc2007.filet.vfs.provider.net.NetConnection) {
        graph.connections.delete(c.id)
        _remoteTests.value = _remoteTests.value - c.id
        bumpRemotes()
        toast((c.label.ifEmpty { c.host }) + " forgotten")
    }

    /** Finding servers that are not Filet. See `ServerScan`. */
    val serverScan get() = graph.serverScan

    /**
     * Start an entry from something the scan found.
     *
     * The protocol, the host and the port are known, so the form opens with only the sign-in
     * left - which is the whole difference between discovery and a note of an IP address.
     */
    fun connectionFromFound(
        found: dev.niccc2007.filet.remotes.ServerScan.Found,
    ): dev.niccc2007.filet.vfs.provider.net.NetConnection =
        dev.niccc2007.filet.remotes.RemoteKinds.blank(
            // The existing `kindFor` takes a whole connection, so it is given a bare one
            // carrying only the protocol and port - which is all that function reads, and
            // reproducing its table here would be a second copy to keep in step.
            dev.niccc2007.filet.remotes.RemoteKinds.kindFor(
                dev.niccc2007.filet.vfs.provider.net.NetConnection(
                    id = "",
                    protocol = found.protocol,
                    label = "",
                    host = found.host,
                    port = found.port,
                    user = "",
                    password = "",
                ),
            ),
            graph.connections.newId(),
        ).copy(
            protocol = found.protocol,
            host = found.host,
            port = found.port,
            // The announced name where there is one, and the address where there is not. Not
            // left blank: the label is what the storage card shows, and a blank one there was
            // a real fault once already.
            label = found.name.takeIf { it != found.host }.orEmpty(),
            // Where a Filet host said its share starts. Only Filet publishes this, so for
            // everything else it is empty and the root is what gets mounted - which is the
            // right assumption for a NAS and the wrong one for a Filet share, whose base path
            // is `/a/<code>` and was otherwise left for somebody to work out from an address.
            share = found.path.orEmpty(),
            // Carried so the entry can be recognised again at a different address: identity
            // cannot be the one thing guaranteed to change.
            deviceId = found.deviceId,
        ).let { if (found.signIn) it.copy(anonymous = false) else it }

    fun saveConnection(c: dev.niccc2007.filet.vfs.provider.net.NetConnection) {
        graph.connections.save(c)
        graph.hive.front(true)
        bumpRemotes()
        // Its card now, not at the next poll - which, with no network drive saved before this
        // one, never comes (watchVolumes polls only while one exists).
        viewModelScope.launch { loadVolumes(asked = true) }
        toast("Saved ${c.label.ifEmpty { c.host }}")
    }

    /** Elevated access runs on root now: Settings shows Root storage on Home then. */
    val elevatedOnRoot: Boolean
        get() = (graph.elevated.state.value as? dev.niccc2007.filet.elevated.Elevated.State.On)?.root == true

    fun deleteConnection(id: String) {
        graph.connections.delete(id)
        bumpRemotes()
        viewModelScope.launch { loadVolumes(asked = true) }
    }

    fun openRemote(c: dev.niccc2007.filet.vfs.provider.net.NetConnection) {
        // walking: the share's own root.
        focusedPane()?.navigateTo(VPath.of(c.protocol.scheme, "/" + c.id + "/"))
    }


    // ── surfaces (layer L5) ──

    /**
     * Pin the selection to the home screen.
     *
     * The shortcut stores the file's stable ID, never its path, so moving the file afterwards
     * does not break the tile - which is the whole reason M4 could not precede M3.
     */
    // ── selection actions ──
    //
    // Each one states what it needs. A toolbar button that silently does nothing when the
    // selection is the wrong shape is the same dead switch as a button that does nothing at
    // all - so the ones that need exactly one file are disabled in the bar, and these say so
    // too for the paths that reach them another way.

    /** Bookmark every selected folder — and files, which the Bookmarks page shows as shortcuts. */
    fun bookmarkSelection() {
        val items = focusedPane()?.selectedNodes().orEmpty()
        if (items.isEmpty()) return
        focusedPane()?.clearSelection()
        bookmarkNodes(items)
    }

    fun bookmarkNodes(items: List<VNode>) {
        if (items.isEmpty()) return
        items.forEach { graph.bookmarks.add(it.path, it.name, isDir = it.isDir) }
        toast(if (items.size == 1) "Bookmarked" else "Bookmarked ${items.size}")
    }

    fun openWithSelection() {
        val node = focusedPane()?.selectedNodes()?.singleOrNull() ?: run {
            toast("Open with works on one file at a time.")
            return
        }
        focusedPane()?.clearSelection()
        openChooser(node)
    }

    fun renameSelection() {
        val node = focusedPane()?.selectedNodes()?.singleOrNull() ?: run {
            toast("Rename works on one file at a time.")
            return
        }
        askRename(node)
    }

    fun detailsForSelection() = detailsOf(focusedPane()?.selectedNodes().orEmpty())

    /** Details of [nodes]: the one card for one, the summary for several. */
    fun detailsOf(nodes: List<VNode>) {
        when (nodes.size) {
            0 -> return
            1 -> showProperties(nodes[0])
            // One summary over all of them. A file nobody has stat'd yet is stat'd first, as
            // the single card does, so the total is not short by it.
            else -> viewModelScope.launch {
                val real = nodes.map { n ->
                    if (n.isDir || n.size >= 0) n else runCatching { graph.vfs.stat(n.path) }.getOrNull() ?: n
                }
                _dialog.update { Dialog.PropertiesMany(real) }
            }
        }
    }

    // ── The shortcut sheet ──
    //
    // One sheet makes every home-screen shortcut, whatever it opens and wherever it was asked
    // for: a file's menu, a row's hold, a tab held in the bar or the side bar, the Shortcuts tab.
    // The same sheet edits one already placed. The name and the icon are settled on it, because
    // the launcher's own dialog can change neither. See [dev.niccc2007.filet.shortcuts.ShortcutSheetHost].

    private val _shortcutSheet = MutableStateFlow<dev.niccc2007.filet.shortcuts.ShortcutSheetState?>(null)
    val shortcutSheet: StateFlow<dev.niccc2007.filet.shortcuts.ShortcutSheetState?> = _shortcutSheet.asStateFlow()

    /** The selection's Shortcut: the sheet for the first thing selected. */
    fun shortcutSelection() {
        val items = focusedPane()?.selectedNodes().orEmpty()
        if (items.isEmpty()) return
        shortcutOne(items.first())
    }

    /** The sheet for a file or a folder, from its menu. */
    fun shortcutOne(node: VNode) {
        // A shortcut's target lives in the launcher and in plain settings, outside the Locker.
        if (lockerPrivate(node)) { toast("Locker files get no shortcut: their names stay in the Locker."); return }
        viewModelScope.launch { openShortcutSheet(fileSubject(node), dev.niccc2007.filet.shortcuts.SheetFrom.MENU) }
    }

    private fun lockerPrivate(node: VNode): Boolean = dev.niccc2007.filet.locker.LockerPaths.isPrivate(node.path)

    /** The sheet for a tab: one tap on the icon opens Filet on it. */
    fun askToPin(target: TabTarget, from: dev.niccc2007.filet.shortcuts.SheetFrom = dev.niccc2007.filet.shortcuts.SheetFrom.MENU) =
        openShortcutSheet(dev.niccc2007.filet.shortcuts.PinSubject.Tab(target), from)

    /** The sheet for an app action: indexing, sharing, search. */
    fun askToPin(action: dev.niccc2007.filet.shortcuts.AppAction, from: dev.niccc2007.filet.shortcuts.SheetFrom = dev.niccc2007.filet.shortcuts.SheetFrom.MENU) =
        openShortcutSheet(dev.niccc2007.filet.shortcuts.PinSubject.Action(action), from)

    /** The sheet for a script: one tap runs it. */
    fun askToPin(script: dev.niccc2007.filet.script.Script, from: dev.niccc2007.filet.shortcuts.SheetFrom = dev.niccc2007.filet.shortcuts.SheetFrom.MENU) =
        openShortcutSheet(dev.niccc2007.filet.shortcuts.PinSubject.Scripted(script), from)

    fun openShortcutSheet(subject: dev.niccc2007.filet.shortcuts.PinSubject, from: dev.niccc2007.filet.shortcuts.SheetFrom) {
        _shortcutSheet.value = dev.niccc2007.filet.shortcuts.ShortcutSheetState.Sheet(dev.niccc2007.filet.shortcuts.ShortcutAsk(subject, from))
    }

    /** The Shortcuts tab's New shortcut: what it opens is chosen first. */
    fun newShortcut() { _shortcutSheet.value = dev.niccc2007.filet.shortcuts.ShortcutSheetState.Choosing(returnTo = null) }

    /** The sheet's Change: the chooser, with Back returning to [returnTo] as it was. */
    fun chooseNewShortcut(returnTo: dev.niccc2007.filet.shortcuts.ShortcutAsk) {
        _shortcutSheet.value = dev.niccc2007.filet.shortcuts.ShortcutSheetState.Choosing(returnTo)
    }

    /** The chooser's Back: the sheet it was opened from, or nothing when it was opened first. */
    fun chooserBack(state: dev.niccc2007.filet.shortcuts.ShortcutSheetState.Choosing) {
        _shortcutSheet.value = state.returnTo?.let { dev.niccc2007.filet.shortcuts.ShortcutSheetState.Sheet(it) }
    }

    fun closeShortcutSheet() { _shortcutSheet.value = null }

    /**
     * The chooser's "Choose a file" and "Choose a folder": picked in Filet's own browser. The
     * chooser is only hidden while picking, so a cancelled pick comes back to it.
     */
    fun pickShortcutTarget(folder: Boolean) {
        val spec = dev.niccc2007.filet.pick.PickSpec(
            title = if (folder) "Choose a folder for a home-screen shortcut" else "Choose a file for a home-screen shortcut",
            want = if (folder) dev.niccc2007.filet.pick.PickSpec.Want.FOLDER else dev.niccc2007.filet.pick.PickSpec.Want.FILE,
            subject = "a home-screen shortcut",
        )
        pick(spec) { result ->
            val path = (result as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            viewModelScope.launch {
                val node = runCatching { graph.vfs.stat(path) }.getOrNull()
                if (node == null) { toast("That file is no longer there."); return@launch }
                openShortcutSheet(fileSubject(node), dev.niccc2007.filet.shortcuts.SheetFrom.TAB)
            }
        }
    }

    /** The Shortcuts tab's Edit on a placed shortcut: the sheet, filled in as it is now. */
    fun editShortcut(record: dev.niccc2007.filet.shortcuts.ShortcutRecord) {
        viewModelScope.launch {
            val file = dev.niccc2007.filet.shortcuts.shortcutFile(graph, record)?.let { fileSubject(it) }
            // What the record says now: a file renamed since has its new name and place.
            val now = graph.shortcuts.all.value.firstOrNull { it.id == record.id } ?: record
            val subject = dev.niccc2007.filet.shortcuts.editSubject(now, file) { id -> scripts.scripts.value.firstOrNull { it.id == id } }
            if (subject == null) {
                toast("What \"${record.label}\" opened is gone. Remove it here, then drag it off the home screen.")
                return@launch
            }
            _shortcutSheet.value = dev.niccc2007.filet.shortcuts.ShortcutSheetState.Sheet(dev.niccc2007.filet.shortcuts.ShortcutAsk(subject, dev.niccc2007.filet.shortcuts.SheetFrom.EDIT, editing = now))
        }
    }

    private suspend fun fileSubject(node: VNode) = dev.niccc2007.filet.shortcuts.ShortcutArt.fileSubject(graph.app, node)

    /**
     * The sheet's Add or Save.
     *
     * Add asks the launcher to place it; it is listed on the Shortcuts tab only once the launcher
     * confirms it, so Cancel or Back leaves nothing behind (see [dev.niccc2007.filet.shortcuts.PinReconcile] for launchers
     * that never confirm anything). Save changes the placed one in place.
     *
     * A folder under "Same as the folder" wears the look set on the sheet, and that look becomes
     * the folder's own in Filet, as Change icon would make it.
     */
    fun finishShortcutSheet(ask: dev.niccc2007.filet.shortcuts.ShortcutAsk, label: String, handler: HandlerId?, draft: dev.niccc2007.filet.shortcuts.IconDraft) {
        _shortcutSheet.value = null
        val app = graph.app
        val editing = ask.editing
        if (editing == null && !dev.niccc2007.filet.shortcuts.Shortcuts.isSupported(app)) {
            toast("This launcher does not accept home-screen shortcuts.")
            return
        }
        val s = ask.subject
        val icon = draft.icon()
        val same = icon is dev.niccc2007.filet.shortcuts.ShortcutIcon.Folder && icon.own == null
        viewModelScope.launch {
            val folder = (s as? dev.niccc2007.filet.shortcuts.PinSubject.File)?.node?.takeIf { it.isDir }
            if (folder != null && same) {
                val styles = dev.niccc2007.filet.icons.FolderStyles.of(app)
                if (dev.niccc2007.filet.icons.lookFor(styles.byPath.value, folder.path) != draft.look) {
                    styles.set(listOf(folder.path), draft.look)
                }
            }
            val drawn = dev.niccc2007.filet.shortcuts.ShortcutArt.draw(app, s, if (same) dev.niccc2007.filet.shortcuts.ShortcutIcon.Folder(draft.look) else icon)
            val launcherIcon = dev.niccc2007.filet.shortcuts.ShortcutArt.launcherIcon(app, drawn)
            if (editing != null) {
                val node = (s as? dev.niccc2007.filet.shortcuts.PinSubject.File)?.node
                val record = editing.copy(
                    label = label,
                    handler = if (editing.kind == dev.niccc2007.filet.shortcuts.ShortcutKind.FILE) handler?.name else editing.handler,
                    icon = icon.encode(),
                    // Where the file is now and whether it is a folder, for a shortcut whose file
                    // has moved since, or one kept before the list knew folders from files.
                    target = node?.path?.toString() ?: editing.target,
                    dir = node?.isDir ?: editing.dir,
                )
                dev.niccc2007.filet.shortcuts.Shortcuts.update(app, record, launcherIcon)
                graph.shortcuts.update(record)
                toast("Saved \"$label\" on the home screen")
                return@launch
            }
            // The file's id, with the index build that issued it: a file the index has not met yet
            // has its folder read first, so the shortcut can follow it through a rename.
            val anchor = (s as? dev.niccc2007.filet.shortcuts.PinSubject.File)?.let {
                dev.niccc2007.filet.identity.FileIdentity.of(graph).anchorOf(it.node.path)
            }
            val record = when (s) {
                // The ids and payloads are the ones pinned icons already carry; changing them
                // would leave every existing icon pointing at nothing.
                is dev.niccc2007.filet.shortcuts.PinSubject.File -> dev.niccc2007.filet.shortcuts.ShortcutRecord(
                    id = dev.niccc2007.filet.shortcuts.Shortcuts.shortcutId(anchor?.id, s.node.path),
                    ix = anchor?.epoch,
                    kind = dev.niccc2007.filet.shortcuts.ShortcutKind.FILE,
                    label = label,
                    target = s.node.path.toString(),
                    handler = handler?.name,
                    dir = s.node.isDir,
                    icon = icon.encode(),
                )
                is dev.niccc2007.filet.shortcuts.PinSubject.Tab -> dev.niccc2007.filet.shortcuts.ShortcutRecord(
                    id = dev.niccc2007.filet.shortcuts.TAB_PREFIX + s.target.id, kind = dev.niccc2007.filet.shortcuts.ShortcutKind.TAB, label = label, target = s.target.id, icon = icon.encode(),
                )
                is dev.niccc2007.filet.shortcuts.PinSubject.Action -> dev.niccc2007.filet.shortcuts.ShortcutRecord(
                    id = "action:${s.action.name}", kind = dev.niccc2007.filet.shortcuts.ShortcutKind.ACTION, label = label, target = s.action.name, icon = icon.encode(),
                )
                is dev.niccc2007.filet.shortcuts.PinSubject.Scripted -> dev.niccc2007.filet.shortcuts.ShortcutRecord(
                    id = "script:${s.script.id}", kind = dev.niccc2007.filet.shortcuts.ShortcutKind.SCRIPT, label = label, target = s.script.id, icon = icon.encode(),
                )
            }
            graph.shortcuts.ask(record)
            val ok = when (s) {
                is dev.niccc2007.filet.shortcuts.PinSubject.File -> {
                    val fileId = record.id.removePrefix("id:").takeIf { record.id.startsWith("id:") }?.toLongOrNull()
                    dev.niccc2007.filet.shortcuts.Shortcuts.pin(app, s.node, fileId, record, launcherIcon)
                }
                // A tab's payload is its id, as the bar and the hold menu route it; an action's is
                // its name; a script's, its id.
                is dev.niccc2007.filet.shortcuts.PinSubject.Tab, is dev.niccc2007.filet.shortcuts.PinSubject.Scripted -> dev.niccc2007.filet.shortcuts.Shortcuts.pinAction(app, record, record.id, launcherIcon)
                is dev.niccc2007.filet.shortcuts.PinSubject.Action -> dev.niccc2007.filet.shortcuts.Shortcuts.pinAction(app, record, record.target, launcherIcon)
            }
            if (!ok) graph.shortcuts.withdraw(record.id)
            if (ask.from == dev.niccc2007.filet.shortcuts.SheetFrom.MENU) focusedPane()?.clearSelection()
            toast(if (ok) "Asked your launcher to add \"$label\"" else "The launcher refused.")
        }
    }

    /** The sheet's Remove: [removeShortcut] for the shortcut being edited. */
    fun removeShortcut(ask: dev.niccc2007.filet.shortcuts.ShortcutAsk) {
        val record = ask.editing ?: return
        _shortcutSheet.value = null
        removeShortcut(record)
    }

    /**
     * Remove a shortcut from the Shortcuts tab and, as far as Android allows, from the home screen.
     * No app can take an icon off the home screen, so the shortcut is turned off, which the
     * launcher shows by greying it, and it leaves the list. A turned-off icon is never listed
     * again, where one only forgotten from the list came back the next time the launcher reported.
     */
    fun removeShortcut(record: dev.niccc2007.filet.shortcuts.ShortcutRecord) {
        dev.niccc2007.filet.shortcuts.Shortcuts.remove(graph.app, record.id)
        graph.shortcuts.forget(record.id)
        toast("\"${record.label}\" is off and greyed on your home screen. Drag it off the home screen.")
    }

    /**
     * Open a tab by name, in [pane]. The bar, home-screen shortcuts and the hold menu all come
     * through here, so a tab opens the same way from each and gets the same title.
     *
     * Exhaustive on purpose: a new [TabTarget] without a way to open it does not compile.
     */
    /**
     * A line typed into [pane]'s path bar: a path, a page's name, a drive or a saved network drive
     * ([TypedPlace]). False when it names nothing, after saying so.
     */
    fun goTyped(raw: String, pane: PaneController?): Boolean {
        val p = pane ?: return false
        val drives = state.value.volumes.map { TypedPlace.Drive(it.label, it.node.path) }
        val saved = graph.connections.all().map { TypedPlace.Saved(it.label.ifEmpty { it.host }, it.id) }
        return when (val go = TypedPlace.resolve(raw, p.state.value.cwd, drives, saved)) {
            // walking: typed into the path bar, which is this pane's own address.
            is TypedPlace.Go.Path -> { p.navigateTo(go.path); true }
            is TypedPlace.Go.Page -> { openTab(go.target, p); true }
            is TypedPlace.Go.Remote -> {
                val c = graph.connections.all().firstOrNull { it.id == go.id }
                if (c == null) false else { openConnection(c, go.rest, p); true }
            }
            null -> {
                toast("Filet can't find \u201c${raw.trim()}\u201d. Type a path, a page, or a drive's name.")
                false
            }
        }
    }

    fun openTab(target: TabTarget, pane: PaneController? = focusedPane()) {
        when (target) {
            TabTarget.HOME -> openPage(Page.HOME, pane)
            TabTarget.FILES -> goToFiles(pane)
            TabTarget.NEW_FILES -> openPage(Page(PaneKind.HISTORY, dev.niccc2007.filet.home.HomeSections.ARRIVED_TAB), pane)
            TabTarget.ACTIVITY -> openPage(Page(PaneKind.ACTIVITY, SpecialPanes.Pinned.ACTIVITY.label), pane)
            TabTarget.PHOTOS, TabTarget.VIDEOS, TabTarget.AUDIO, TabTarget.PACKAGES,
            TabTarget.DOCUMENTS, TabTarget.ARCHIVES -> target.category?.let { openPage(Page.category(it), pane) }
            TabTarget.BOOKMARKS, TabTarget.OPENED, TabTarget.MUSIC, TabTarget.STAGES, TabTarget.CARRY_ON, TabTarget.BIN,
            TabTarget.REMOTES, TabTarget.SHARE, TabTarget.PORTAL, TabTarget.APPS, TabTarget.SHORTCUTS,
            TabTarget.SCRIPTS, TabTarget.SCAN, TabTarget.QR_MAKER, TabTarget.NETCHECK, TabTarget.TOOLS, TabTarget.SETTINGS -> openPage(Page(target.kind, target.label), pane)
        }
    }

    val shortcuts get() = graph.shortcuts

    // ── Home rows ──

    /**
     * Open a Home entry, and clean it up if it is no longer there.
     *
     * Home lists remembered things - recent files, files added to the phone - and the filesystem
     * moves on without telling it. A row whose file was deleted used to sit there for ever
     * and do nothing when tapped. Now the tap is also the check: if it is gone, say so once
     * and take the row out.
     */
    fun openHomeEntry(node: VNode, from: List<VNode>? = null, pane: PaneController? = focusedPane()) {
        viewModelScope.launch {
            val live = when (val asked = reach(node.path)) {
                is Reached.There -> asked.node
                Reached.Slow -> node
                Reached.FileGone -> {
                    forgetHomeEntry(node)
                    toast("That file is gone — removed from the list.")
                    return@launch
                }
                is Reached.DriveGone -> return@launch driveLost(asked.root, asked.name, say = true)
            }
            // A pick gets first refusal, exactly as it does in a folder listing.
            //
            // Bug identified here: this is the one funnel Home, a category list and the
            // category gallery all tap through, and it went straight to opening the file. So
            // while a pick was live, tapping a photo in the Photos tab OPENED the photo - the
            // card never lit up, nothing was added to the pick, and the confirm then said to
            // select a picture first. A file the pick cannot use now says why, which is the
            // same answer a dimmed row gives, instead of quietly doing something else.
            if (!live.isDir && pickTap(live)) return@launch
            if (live.isDir) pane?.jumpTo(live.path) else openNode(live, from, pane = pane)
        }
    }

    /** What [reach] found out. */
    private sealed interface Reached {
        class There(val node: VNode) : Reached
        data object Slow : Reached
        data object FileGone : Reached
        class DriveGone(val root: VPath, val name: String) : Reached
    }

    /** The drive [path] is on that could be away, with its name: a network drive, or a card or USB drive now or once plugged in. */
    private fun driveOf(path: VPath): Pair<VPath, String>? {
        val volumes = _state.value.volumes
        val here = DriveStanding.driveOf(path, volumes.map { it.node.path })
        volumes.firstOrNull { it.node.path == here && it.remote }?.let { return it.node.path to it.label }
        val card = prefs.knownDrives.value.firstOrNull { it.path.startsWith("/") && DriveStanding.isOn(path, setOf(VPath("local", it.path))) } ?: return null
        val root = VPath("local", card.path)
        return root to dev.niccc2007.filet.data.DriveNames.resolve(
            prefs.driveNames.value, dev.niccc2007.filet.data.DriveNames.idOf(root), dev.niccc2007.filet.data.DriveRegistry.displayName(card.kind, card.name),
        )
    }

    /**
     * Whether what is at [path] can be opened, and when it can't, whether the file or its whole drive is missing.
     *
     * Bug identified here: any failure counted as the file being gone. A tap on a file of a network drive that
     * was only asleep took it out of Recents and out of the bookmarks for good, after a wait of fifteen seconds
     * for each address the drive has. The drive is asked now, and a file is only given up when its drive answers.
     *
     * The two reads run beside this and not inside it: a socket that hangs can't be cancelled, only left behind.
     */
    private suspend fun reach(path: VPath): Reached {
        val (root, name) = driveOf(path) ?: return runCatching { graph.vfs.stat(path) }.getOrNull()?.let(Reached::There) ?: Reached.FileGone
        val file = viewModelScope.async(Dispatchers.IO) { runCatching { graph.vfs.stat(path) } }
        kotlinx.coroutines.withTimeoutOrNull(REACH_QUICK_MS) { file.await() }?.getOrNull()?.let {
            standing.answered(root)
            return Reached.There(it)
        }
        if (!file.isCompleted) toast("Reaching $name…")
        // Listed, not asked whether it is there: a network drive's own top is answered without the network.
        val top = viewModelScope.async(Dispatchers.IO) { runCatching { graph.vfs.list(root) }.isSuccess }
        val until = android.os.SystemClock.elapsedRealtime() + REACH_MS
        while (android.os.SystemClock.elapsedRealtime() < until && !top.isCompleted && !(file.isCompleted && file.await().getOrNull() != null)) kotlinx.coroutines.delay(25)
        // What the drive said may have come just before what it says of the file.
        if (top.isCompleted && top.await()) kotlinx.coroutines.withTimeoutOrNull(REACH_QUICK_MS) { file.await() }
        val node = if (file.isCompleted) file.await().getOrNull() else null
        // Some providers say it with null and some by throwing.
        val absent = file.isCompleted && node == null && file.await().let { it.isSuccess || it.exceptionOrNull() is dev.niccc2007.filet.vfs.VfsException.NotFound }
        return when (DriveStanding.finding(if (node != null) true else if (absent) false else null, top.isCompleted && top.await())) {
            DriveStanding.Finding.THERE -> Reached.There(node!!).also { standing.answered(root) }
            DriveStanding.Finding.SLOW -> Reached.Slow.also { standing.answered(root) }
            DriveStanding.Finding.FILE_GONE -> Reached.FileGone.also { standing.answered(root); graph.hive.drop(path) }
            DriveStanding.Finding.DRIVE_GONE -> Reached.DriveGone(root, name)
        }
    }

    /** The drive at [root] turned out to be away: off the drives' list, and its files off the lists, from this moment. */
    private fun driveLost(root: VPath, name: String, say: Boolean) {
        standing.lost(root)
        if (say) toast("$name can't be reached any more")
        // A card pulled out: the drives are read again, which is what the lists of drives are made from.
        if (root.scheme == "local") viewModelScope.launch { runCatching { graph.drives.read() }; loadVolumes() }
    }

    /** Drop a Home row from wherever it is remembered. */
    fun forgetHomeEntry(node: VNode) {
        graph.recents.remove(node.path)
        graph.bookmarks.remove(node.path)
        graph.home.refresh()
        _state.update { it.copy(revision = it.revision + 1) }
    }

    /**
     * Leave the folder a New files row came from out of the feed from now on.
     *
     * The FOLDER, not the file. A row in New files is a file somebody did not put there - a
     * thumbnail cache, a chat app's media directory, a game's asset dump - and hiding one of
     * forty thousand of them is no use; the folder is the unit the noise arrives in.
     *
     * Stored as a path prefix and applied inside the query, so blocking takes effect on the
     * next page rather than filtering rows after they have been counted. See
     * `CategoryQuery.newSelection`.
     */
    fun blockHomeFolder(node: VNode) {
        val folder = (if (node.isDir) node.path else node.path.parent) ?: run {
            toast("That has no folder to block.")
            return
        }
        val path = folder.path
        // A root would hide the whole device, and the preference is read back by code that
        // cannot tell a deliberate choice from a mistake, so it is refused here rather than
        // defended everywhere downstream. The folders above the volumes too (HomeBlock).
        if (dev.niccc2007.filet.home.HomeBlock.refuses(path)) {
            toast("A whole volume cannot be blocked.")
            return
        }
        prefs.blockFolder(path)
        graph.home.refresh()
        toast("Hidden from New files: ${folder.name}")
    }

    /**
     * Pick a folder, or files, for New files to leave out from now on.
     *
     * Through the in-app picker, so the place is pointed at rather than typed. A file is held
     * in the same list as the folders: the feed's test is "this path, or anything under it",
     * which for a file is just the file.
     */
    fun pickNewFilesExclusion(folder: Boolean) {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                if (folder) "Hide a folder from New files" else "Hide files from New files",
                if (folder) dev.niccc2007.filet.pick.PickSpec.Want.FOLDER else dev.niccc2007.filet.pick.PickSpec.Want.FILES,
                confirmLabel = if (folder) "Hide this folder" else "Hide these",
                verb = "hide",
            ),
        ) { r ->
            val picked = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths.orEmpty()
            // New files reads this device's media index; a share's path names nothing in it.
            val local = picked.filter { it.scheme == "local" }
            var added = 0
            for (p in local) {
                val path = p.path
                // A volume root would hide the whole device. Same refusal as a held row.
                if (dev.niccc2007.filet.home.HomeBlock.refuses(path)) continue
                if (path.trimEnd('/') == "/storage/emulated/0") continue
                prefs.blockFolder(path)
                added++
            }
            if (added > 0) {
                graph.home.refresh()
                val what = if (added == 1) local.first().name else "$added items"
                toast("Hidden from New files: " + what)
            } else if (picked.isNotEmpty()) {
                toast(if (local.isEmpty()) "New files only lists this device" else "A whole volume cannot be hidden.")
            }
        }
    }

    /** The folders the native index sweep sends from: the chosen ones, or the standard ones. */
    suspend fun nativeFolders(): List<String> = graph.nativeSweep.folders()

    /**
     * Add a folder to the native index sweep's list, picked rather than typed. Its first sweep is
     * the index's pass over it, started here as walking into a folder starts one.
     */
    fun pickNativeFolder() {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Send missed files from a folder",
                dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "Add this folder",
                verb = "add",
            ),
        ) { r ->
            val picked = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths.orEmpty()
            // Android's index holds this phone's storage only; a share's path names nothing in it.
            val local = picked.filter { it.scheme == "local" && it.path.trimEnd('/').isNotEmpty() }
            if (local.isEmpty()) {
                if (picked.isNotEmpty()) toast("Android's index only holds this phone's own storage.")
                return@pick
            }
            viewModelScope.launch {
                val now = graph.nativeSweep.folders().toSet()
                prefs.setNativeFolders(now + local.map { it.path.trimEnd('/') })
                local.forEach { graph.indexCoordinator.indexFolderNow(it) }
                toast("Sends missed files from " + if (local.size == 1) local.first().name else "${local.size} folders")
            }
        }
    }

    fun removeNativeFolder(path: String) {
        viewModelScope.launch { prefs.setNativeFolders(graph.nativeSweep.folders().toSet() - path) }
    }

    /** Back to the standard folders, and to any a later Filet adds to them. */
    fun resetNativeFolders() = prefs.setNativeFolders(null)

    /** Let a blocked folder back into the feed. */
    fun unblockHomeFolder(path: String) {
        prefs.unblockFolder(path)
        graph.home.refresh()
    }

    /** Show the file in its folder, with the row selected. */
    fun revealInFolder(node: VNode) {
        val parent = node.path.parent
        if (parent == null) { toast("That is already a root."); return }
        val pane = focusedPane() ?: return
        viewModelScope.launch {
            if (runCatching { graph.vfs.stat(node.path) }.getOrNull() == null) {
                forgetHomeEntry(node)
                toast("That file is gone — removed from the list.")
                return@launch
            }
            // Bug identified here: the merge's button on the APK screen jumped the pane under that
            // screen, which stayed on top, so nothing seemed to happen. Every way here leaves the viewers.
            leaveHandlers()
            pane.jumpTo(parent)
            // Asked for, not timed. The old version waited a fixed 160ms and then selected,
            // which is too short on a big folder and a stall on a small one - and it never
            // scrolled at all, so the file was selected somewhere off screen. The listing now
            // carries the request and acts when it actually has rows.
            pane.revealOnly(node)
        }
    }

    // ── playlists ──
    //
    // A playlist is a kept queue and Favourites is one of them; see `Playlists` for why there
    // is one concept here rather than a music tab. Everything below is a thin call onto that
    // store - the rules live there, where they can be tested.

    val playlists get() = graph.playlists

    /**
     * The one door for "these files changed": the media index, folder sizes and the rest learn of
     * a write through it. Clean up metadata calls it once per batch with every file it rewrote,
     * the same door writeMetadata uses for one file.
     */
    fun wrote(touched: List<dev.niccc2007.filet.vfs.VPath>) = graph.wrote(touched)

    /** The tag reader and writer, for Clean up metadata's batch. */
    val metadata get() = graph.metadata

    /** Every Stage, and the one open over the app. See `stage/StageHub`. */
    val stages get() = graph.stages
    val trackCards get() = graph.trackCards

    /** The file picker the "Add to playlist" dialogue is open for, or null. */
    private val _playlistFor = MutableStateFlow<List<VNode>>(emptyList())
    val playlistFor: StateFlow<List<VNode>> = _playlistFor.asStateFlow()

    fun dismissPlaylistPicker() { _playlistFor.value = emptyList() }

    /**
     * Offer to put these in a playlist.
     *
     * Only the playable ones. Asked for explicitly to cover video as well as audio, which it
     * does by construction - a playlist holds paths and the player already knows a video
     * from a song - but a PDF in a playlist is a row that can never do anything, so the
     * filter happens here rather than being discovered at play time.
     */
    fun askAddToPlaylist(nodes: List<VNode>) {
        val playable = nodes.filter {
            val kind = FileKind.of(it)
            kind == FileKind.AUDIO || kind == FileKind.VIDEO
        }
        if (playable.isEmpty()) {
            toast("Nothing here is a track Filet can play.")
            return
        }
        _playlistFor.value = playable
    }

    /**
     * Add the track that is PLAYING, rather than the file the player was opened on.
     *
     * Reported: add a song to a playlist, press next, add the new one - and it says it is
     * already there. It was. The player screen is opened with a `VNode`, and the overflow
     * was still handing that same node over three tracks later, so the second add was the
     * first song again and the dialog correctly refused it.
     *
     * The queue is the authority on what is playing, and it holds paths. So this resolves
     * one, which also means a track that has been deleted under the player says so instead
     * of being added as a row pointing at nothing.
     */
    /**
     * Open the folder a track lives in, from its path.
     *
     * A playlist row holds a path and not a node - a playlist is a list of places, and
     * statting every one of them to draw a list would be a directory read per row. So the
     * stat happens here, once, when somebody asks to be taken there.
     */
    fun revealPathInFolder(path: dev.niccc2007.filet.vfs.VPath) {
        viewModelScope.launch {
            val node = runCatching {
                withContext(Dispatchers.IO) { graph.vfs.stat(path) }
            }.getOrNull()
            if (node == null) {
                toast("That file is not there any more.")
                return@launch
            }
            revealInFolder(node)
        }
    }

    fun askAddToPlaylistPath(path: dev.niccc2007.filet.vfs.VPath) {
        viewModelScope.launch {
            val node = runCatching {
                withContext(Dispatchers.IO) { graph.vfs.stat(path) }
            }.getOrNull()
            if (node == null) {
                toast("That track is not there any more.")
                return@launch
            }
            askAddToPlaylist(listOf(node))
        }
    }

    /**
     * The same dialogue for a set of paths, which is what a list of tracks has.
     *
     * Statted first and in parallel, because the dialogue takes nodes and a selection of forty
     * on a share is forty round trips - sequentially that is a sheet that opens seconds after
     * the tap. Anything that will not stat is dropped with a count, rather than the whole
     * selection failing because one file was deleted.
     */
    fun askAddToPlaylistPaths(paths: List<dev.niccc2007.filet.vfs.VPath>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val nodes = withContext(Dispatchers.IO) {
                coroutineScope {
                    paths
                        .map { p -> async { runCatching { graph.vfs.stat(p) }.getOrNull() } }
                        .awaitAll()
                        .filterNotNull()
                }
            }
            if (nodes.isEmpty()) {
                toast("None of those are still there.")
                return@launch
            }
            if (nodes.size < paths.size) toast("${paths.size - nodes.size} are no longer there")
            askAddToPlaylist(nodes)
        }
    }

    /**
     * Choose another folder for All Music to scan, through the app's own chooser.
     *
     * Stored relative to the primary volume when it is under it, absolute when it is not - so a
     * folder on an SD card keeps its own path and a folder on this phone survives the volume
     * being mounted somewhere else. See `AllMusicFilter.prefixes`.
     */
    fun pickAllMusicFolder() {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Scan this folder for music",
                dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "Scan this folder",
            ),
        ) { r ->
            val path = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.paths?.firstOrNull()
                ?: return@pick
            // Stored as the absolute path it is. Making it relative to the primary volume
            // would need `Environment` up here, which is a storage API in a view model - and
            // `AllMusicFilter.prefixes` already takes an absolute folder as it finds it, so
            // the relativising bought nothing but a layering violation.
            graph.prefs.addAllMusicFolder(path.path)
            toast("All Music now scans ${path.name}")
        }
    }

    /**
     * Measure the beat of every audio file in the selection, in the background.
     *
     * Resolving a path to a playable URI is a per-file read, so it happens off the main thread
     * and the selection is cleared immediately - the work is listed in Activity from the moment
     * it starts, which is where somebody looks for it, and keeping the selection highlighted
     * for however long the resolving took read as the button not having fired.
     */
    /** One track, from a playlist row's menu. */
    fun makeBeatMapForPath(path: dev.niccc2007.filet.vfs.VPath) {
        viewModelScope.launch {
            val node = runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(path) } }.getOrNull()
            if (node == null) {
                toast("That is not there any more.")
                return@launch
            }
            val uri = runCatching {
                dev.niccc2007.filet.playback.TrackMedia.uriFor(graph.vfs, graph.files, node)
            }.getOrNull()
            if (uri == null) {
                toast("That could not be read.")
                return@launch
            }
            if (graph.beatMaker.isStored(uri)) {
                toast("Already measured.")
                return@launch
            }
            graph.beatMaker.make(uri, node.name)
            toast("Measuring the beat. See Activity.")
        }
    }

    /**
     * Every track in a playlist, as one job.
     *
     * The whole point of doing this ahead of time: the pulse is ready for a list somebody is
     * about to put on, rather than measured one track at a time while they wait for each. The
     * tracks already measured are skipped without being read, so running it twice on a list
     * that has grown by two costs two tracks rather than the whole list.
     */
    fun makeBeatMapsForPlaylist(id: String) {
        viewModelScope.launch {
            val list = graph.playlists.get(id)
            if (list == null) {
                toast("That list is gone.")
                return@launch
            }
            val paths = list.tracks
            if (paths.isEmpty()) {
                toast("Nothing in that list.")
                return@launch
            }
            val tracks = withContext(Dispatchers.IO) {
                paths.mapNotNull { p ->
                    val node = runCatching { graph.vfs.stat(p) }.getOrNull() ?: return@mapNotNull null
                    if (FileKind.of(node) != FileKind.AUDIO) return@mapNotNull null
                    val uri = runCatching {
                        dev.niccc2007.filet.playback.TrackMedia.uriFor(graph.vfs, graph.files, node)
                    }.getOrNull() ?: return@mapNotNull null
                    uri to node.name
                }
            }
            if (tracks.isEmpty()) {
                toast("Nothing in that list could be read.")
                return@launch
            }
            graph.beatMaker.makeAll(tracks, list.name)
            toast("Measuring ${tracks.size} tracks. See Activity.")
        }
    }

    /**
     * How many of a selection's tracks already have a beat map, for Music ›'s Make beat maps.
     *
     * Worked out when the selection changes ([noteSelectionGates]) rather than when a menu opens,
     * since it reads the disk and a menu decides all its rows at once as it opens. A menu that
     * opens before the answer shows the row as it always did, and pressing it checks again.
     */
    data class BeatMapped(val tracks: Set<VPath>, val mapped: Int) {
        /** [mapped], when it was counted for exactly [nodes]' tracks; null otherwise. */
        fun countFor(nodes: List<VNode>): Int? {
            val audio = nodes.filter { FileKind.of(it) == FileKind.AUDIO }.map { it.path }.toSet()
            return if (audio.isNotEmpty() && audio == tracks) mapped else null
        }
    }

    private val _beatMapped = MutableStateFlow<BeatMapped?>(null)
    val beatMapped: StateFlow<BeatMapped?> = _beatMapped.asStateFlow()
    private var gateCount: Job? = null

    /**
     * The selection is now [nodes]: count its tracks' beat maps, off the main thread. Only a
     * track on this phone's storage is looked up; one elsewhere counts as having none, which
     * offers the row, and the press finds out.
     */
    fun noteSelectionGates(nodes: List<VNode>) {
        noteGalleryGate(nodes)
        val audio = nodes.filter { FileKind.of(it) == FileKind.AUDIO }
        if (audio.isEmpty()) return
        val key = audio.map { it.path }.toSet()
        if (_beatMapped.value?.tracks == key) return
        gateCount?.cancel()
        gateCount = viewModelScope.launch(Dispatchers.IO) {
            var mapped = 0
            for (node in audio) {
                ensureActive()
                val p = osPathOf(node) ?: continue
                val stored = runCatching { graph.beatMaker.isStored(graph.files.localUri(graph.files.fileAt(p))) }
                if (stored.getOrDefault(false)) mapped++
            }
            _beatMapped.value = BeatMapped(key, mapped)
        }
    }

    fun makeBeatMapsForSelection() {
        val items = focusedPane()?.selectedNodes().orEmpty()
        if (items.none { FileKind.of(it) == FileKind.AUDIO }) return
        focusedPane()?.clearSelection()
        makeBeatMaps(items)
    }

    /**
     * Measure the beat of the tracks among [nodes]; anything else is left out, and so is any
     * track that already has a map. Music › hides the row when every selected track has one, but
     * a menu can open before that is known, so the press checks again.
     */
    fun makeBeatMaps(nodes: List<VNode>) {
        val items = nodes.filter { FileKind.of(it) == FileKind.AUDIO }
        if (items.isEmpty()) return
        // What was counted is about to change.
        _beatMapped.value = null
        viewModelScope.launch {
            val readable = items.mapNotNull { node ->
                val uri = runCatching {
                    dev.niccc2007.filet.playback.TrackMedia.uriFor(graph.vfs, graph.files, node)
                }.getOrNull() ?: return@mapNotNull null
                uri to node.name
            }
            if (readable.isEmpty()) {
                toast("Those could not be read.")
                return@launch
            }
            val tracks = withContext(Dispatchers.IO) {
                readable.filterNot { runCatching { graph.beatMaker.isStored(it.first) }.getOrDefault(false) }
            }
            if (tracks.isEmpty()) {
                toast(if (readable.size == 1) "It has a beat map already." else "They all have beat maps already.")
                return@launch
            }
            if (tracks.size == 1) {
                graph.beatMaker.make(tracks[0].first, tracks[0].second)
            } else {
                graph.beatMaker.makeAll(tracks, "${tracks.size} tracks")
            }
            toast(
                if (tracks.size == 1) "Measuring the beat. See Activity."
                else "Measuring ${tracks.size} tracks. See Activity.",
            )
        }
    }

    fun addToPlaylistSelection() {
        // The tracks only. The row is offered for a mixed selection and labelled "11 of 12";
        // adding all twelve would put the screenshot in the playlist as a row that never plays.
        val items = focusedPane()?.selectedNodes().orEmpty().filter {
            val kind = FileKind.of(it)
            kind == FileKind.AUDIO || kind == FileKind.VIDEO
        }
        if (items.isEmpty()) return
        focusedPane()?.clearSelection()
        askAddToPlaylist(items)
    }

    /**
     * Put these in a playlist, or take them out of it.
     *
     * The dialogue STAYS OPEN. It is a set of tick boxes now rather than a list of buttons, and
     * the whole point of boxes is filing one track into three lists without the dialogue closing
     * under the first tap. It is dismissed by Done, by the scrim, or by the close in the corner.
     *
     * Adding is idempotent - `Playlist.plusAll` skips what is already there - so a mixed
     * selection needs no de-duplication here.
     */
    fun setPlaylistMembership(id: String, nodes: List<VNode>, member: Boolean) {
        val list = graph.playlists.get(id) ?: return
        val paths = nodes.map { it.path }
        if (member) {
            val before = list.size
            graph.playlists.add(id, paths)
            val added = (graph.playlists.get(id)?.size ?: before) - before
            toast(
                when {
                    added == 0 -> "Already in ${list.name}"
                    added == nodes.size && added == 1 -> "Added to ${list.name}"
                    else -> "$added added to ${list.name}"
                },
            )
        } else {
            for (p in paths) graph.playlists.remove(id, p)
            val gone = list.size - (graph.playlists.get(id)?.size ?: list.size)
            toast(
                when {
                    gone <= 0 -> "Not in ${list.name}"
                    gone == 1 -> "Taken out of ${list.name}"
                    else -> "$gone taken out of ${list.name}"
                },
            )
        }
    }

    fun newPlaylistWith(name: String, nodes: List<VNode>) {
        val id = graph.playlists.create(name, nodes.map { it.path })
        _playlistFor.value = emptyList()
        toast("${graph.playlists.get(id)?.name ?: name} created")
    }

    /** The heart. One press, and the toast says which way it went. */
    fun toggleFavourite(path: dev.niccc2007.filet.vfs.VPath) {
        val on = graph.playlists.toggleFavourite(path)
        toast(if (on) "Added to Favourites" else "Removed from Favourites")
    }

    /**
     * Play a kept list, from [from].
     *
     * The paths are turned into nodes first so a track that has been deleted or moved is
     * skipped rather than failing one at a time as the queue reaches it. What is gone is
     * still SHOWN in the playlist - a list that quietly shrinks is how somebody loses one
     * they spent an hour on - it just is not handed to the decoder.
     */
    fun playPlaylist(id: String, from: Int = 0, shuffle: Boolean = false) =
        startPlaylist(id, tapped = null, tappedAt = from, shuffle = shuffle)

    /**
     * Play a playlist starting at the track that was tapped, identified by its path.
     *
     * The path and not its row number. See `PlaylistHealth`: the queue leaves out whatever no
     * longer stats, so a row number from the screen and a position in the queue are two indices
     * into two lists of different lengths, and treating them as one played the wrong song.
     */
    fun playPlaylistTrack(id: String, path: VPath, shuffle: Boolean = false) =
        startPlaylist(id, tapped = path.toString(), tappedAt = 0, shuffle = shuffle)

    private fun startPlaylist(id: String, tapped: String?, tappedAt: Int, shuffle: Boolean) {
        val list = graph.playlists.get(id) ?: return
        viewModelScope.launch {
            val nodes = list.tracks.mapNotNull { p ->
                runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(p) } }.getOrNull()
            }
            if (nodes.isEmpty()) {
                toast("Nothing in ${list.name} is still there.")
                return@launch
            }
            val tracks = dev.niccc2007.filet.playback.tracksOf(nodes)
            val stored = list.tracks.map { it.toString() }
            val at = dev.niccc2007.filet.playback.PlaylistHealth.let { h ->
                if (tapped != null) {
                    h.startIndex(stored, tracks.map { it.id }, tapped)
                } else {
                    h.startIndexAt(stored, tracks.map { it.id }, tappedAt)
                }
            }.coerceIn(0, tracks.lastIndex)
            // asAudio: a playlist is a music context. A video in one is there because
            // somebody chose to put it there, and throwing the video player at track four
            // of a queue of songs is the opposite of what the list is for. Watch is still
            // one tap away on the player, which is where it belongs here.
            // Play and Shuffle start the list; a tapped track is that song opened on purpose,
            // which is the one case its remembered place is used for (ResumeRule).
            val by = if (tapped == null && tappedAt == 0) dev.niccc2007.filet.playback.OpenedBy.QUEUE else dev.niccc2007.filet.playback.OpenedBy.OPEN
            graph.playback.play(tracks, at, asAudio = true, from = list.name, by = by, fromId = list.id)
            graph.playback.setShuffle(shuffle)
            maximisePlayer()
            // Opening a list and playing out of it are the two moments the gaps matter, so the
            // probe runs here too rather than only when the detail screen is composed.
            checkPlaylistTracks(id)
        }
    }

    private val _missingTracks = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Playlist entries whose files did not stat, by `VPath.toString()`.
     *
     * One set across every list rather than one per list: a path is gone or it is not, and the
     * same file is commonly in three playlists. The screens filter it by what they are drawing.
     */
    val missingTracks: StateFlow<Set<String>> = _missingTracks.asStateFlow()

    private var trackProbe: Job? = null

    /**
     * Stat a playlist's tracks and publish the ones that are not there.
     *
     * Bounded and cancellable: a list of two thousand entries on a share would otherwise be two
     * thousand round trips held open behind a screen somebody has already left. A newer probe
     * replaces an older one, because the newer screen is the one being looked at.
     */
    fun checkPlaylistTracks(id: String) {
        val list = graph.playlists.get(id) ?: return
        trackProbe?.cancel()
        trackProbe = viewModelScope.launch {
            val gone = HashSet<String>()
            for (p in list.tracks.take(PROBE_CAP)) {
                val there = runCatching { withContext(Dispatchers.IO) { graph.vfs.stat(p) } }.getOrNull()
                if (there == null) gone += p.toString()
            }
            // Merged rather than replaced, so probing list B does not un-mark list A's gaps
            // while both are on screen in a split view. Entries that came back are dropped.
            val checked = list.tracks.take(PROBE_CAP).map { it.toString() }.toSet()
            _missingTracks.value = (_missingTracks.value - checked) + gone
        }
    }

    /**
     * Drop the entries whose files are gone, Favourites included, with an Undo.
     *
     * By itself only the ones `PlaylistHealth.removable` vouches for: on a share that did not
     * answer, "deleted" and "the server is off" look identical from here. [remote] takes those
     * too, once a question that names them has been answered.
     */
    fun prunePlaylistMissing(id: String, remote: Boolean = false) {
        val list = graph.playlists.get(id) ?: return
        val gone = _missingTracks.value
        val drop = list.tracks.filter {
            it.toString() in gone &&
                (remote || dev.niccc2007.filet.playback.PlaylistHealth.removable(it.toString()))
        }
        if (drop.isEmpty()) {
            toast("Nothing to clean up here.")
            return
        }
        val marks = drop.map { it.toString() }.toSet()
        graph.playlists.setTracks(id, list.tracks - drop.toSet())
        _missingTracks.value = _missingTracks.value - marks
        messages.say(
            if (drop.size == 1) "Removed 1 missing track" else "Removed ${drop.size} missing tracks",
            undo = {
                val now = graph.playlists.get(id)?.tracks.orEmpty()
                graph.playlists.setTracks(id, dev.niccc2007.filet.playback.PlaylistHealth.putBack(list.tracks, drop, now))
                _missingTracks.value = _missingTracks.value + marks
            },
        )
    }

    /**
     * Bumped whenever the remembered positions change, so the Carry on pane can redraw.
     *
     * A revision rather than a flow of the rows themselves: the store is a file this process
     * writes several times a minute while anything plays, and turning every one of those into
     * a list rebuild would mean re-reading and re-sorting a hundred rows for a screen that is
     * usually not even composed. The pane reads when it is told something changed.
     */
    private val _resumeRevision = MutableStateFlow(0)
    val resumeRevision: StateFlow<Int> = _resumeRevision.asStateFlow()

    fun bumpResume() {
        _resumeRevision.value = _resumeRevision.value + 1
    }

    /**
     * Bumped to re-query a category pane. Same shape as [resumeRevision], same reasoning.
     *
     * The query is cheap but it is not free - a cursor walk over every image row on the phone -
     * so it happens when somebody asks for it rather than on a timer.
     */
    private val _categoryRevision = MutableStateFlow(0)
    val categoryRevision: StateFlow<Int> = _categoryRevision.asStateFlow()

    /**
     * Paths Filet has just removed that the media index may still list. A category leaves
     * them out, so a delete is gone from the screen when it returns. See `JustRemoved`.
     */
    val justRemoved: StateFlow<Set<String>> get() = dev.niccc2007.filet.media.MediaAnnounce.justRemoved.paths

    /** Bumped when a batch of Filet's own writes is in the media index. See `MediaAnnounce.indexed`. */
    val mediaIndexed: StateFlow<Int> get() = dev.niccc2007.filet.media.MediaAnnounce.indexed

    fun bumpCategory() {
        _categoryRevision.value = _categoryRevision.value + 1
        // A tile left without its picture is asked again, so Refresh restarts loading that had
        // stopped rather than only re-reading the list.
        dev.niccc2007.filet.media.Thumbnails.retryMissing()
    }

    /** Bumped to start the scanner's camera again. See [RefreshTarget.CAMERA]. */
    private val _cameraRevision = MutableStateFlow(0)
    val cameraRevision: StateFlow<Int> = _cameraRevision.asStateFlow()

    fun bumpCamera() {
        _cameraRevision.value = _cameraRevision.value + 1
    }

    /**
     * The code the scanner has read, until its dialog is closed.
     *
     * Held here rather than in the screen because "From a picture" goes through the picker,
     * which is a tab of its own: the scanner is not composed while it is open, and an answer
     * written into the screen's own state would land in a composition that no longer exists.
     * The picture's code would be read and then shown nowhere.
     */
    private val _scanFound = MutableStateFlow<dev.niccc2007.filet.qr.ScanHit?>(null)
    val scanFound: StateFlow<dev.niccc2007.filet.qr.ScanHit?> = _scanFound.asStateFlow()

    fun scanned(hit: dev.niccc2007.filet.qr.ScanHit?) {
        // A fast share's QR is held here like any other code, and the scanner asks before
        // fetching it. See ScannedShareAsk.
        //
        // Bug identified here: a fast share used to be fetched on the spot and the code cleared in
        // the same call. Cleared, nothing was showing, so ScanGate had no answer open to hold the
        // frames behind and no close to remember - and the camera reads a code in view ten times a
        // second. Every frame started another download of the same share, without a word asked,
        // until the phone was pointed away.
        _scanFound.value = hit
    }

    /**
     * A Filet link that arrived from outside - tapped in a chat, opened by a camera app, the
     * Copy link of a share on a PC - until its sheet is closed. The same sheet the scanner shows,
     * so a link and a scan of the same code are one path with one set of answers.
     *
     * Bug identified here: Filet claimed none of its own links, so every one of them opened in
     * the browser, and the page it pointed at did not exist yet either.
     */
    private val _linkFound = MutableStateFlow<String?>(null)
    val linkFound: StateFlow<String?> = _linkFound.asStateFlow()

    /**
     * Take [text] when it is a Filet link; false leaves it to be opened as a file. A link from a
     * newer Filet is taken too, and answered with the update it needs rather than a web page.
     */
    fun takeFiletLink(text: String): Boolean {
        if (!dev.niccc2007.filet.link.FiletLink.claims(text)) return false
        if (dev.niccc2007.filet.link.FiletLink.parse(text) == null) {
            toast("This link is from a newer Filet. Update Filet to open it.")
        } else {
            _linkFound.value = text
        }
        return true
    }

    fun linkClosed() {
        _linkFound.value = null
    }

    // ── QR maker ── see qr/QrMakerScreen.kt ──────────────────────────────────────────────────

    /** A made code saved as a PNG, wherever the save picker says and under the name typed there. */
    fun saveQrPicture(png: ByteArray, name: String) {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = "Save the QR code",
                want = dev.niccc2007.filet.pick.PickSpec.Want.SAVE,
                confirmLabel = "Save",
                name = "$name.png",
                saveExtension = "png",
                verb = "save",
                subject = "the QR code",
            ),
        ) { r ->
            val target = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            viewModelScope.launch {
                runCatching { writePicture(target, png) }
                    .onSuccess {
                        pictureWritten(target)
                        toast("Saved as " + target.name)
                        refreshPanes()
                    }
                    .onFailure { toast("Could not save: " + dev.niccc2007.filet.ops.FileOperations.readable(it)) }
            }
        }
    }

    /** A made code handed to another app as a picture. */
    fun shareQrPicture(png: ByteArray, name: String) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) { graph.files.madePicture(name, png) }
            if (uri == null) {
                toast("Could not share the picture.")
                return@launch
            }
            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("image/png")
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            onIntent?.invoke(android.content.Intent.createChooser(send, null))
                ?: toast("Sharing is unavailable right now.")
        }
    }

    /**
     * Choose a picture in Filet's own picker and read the code in it, for the scanner.
     *
     * A picture with no code says so here, naming it, rather than handing the screen a null it
     * would have to explain; a cancelled pick says nothing, because nothing was asked.
     */
    fun scanPicture() {
        pick(
            dev.niccc2007.filet.pick.PickSpec(
                "Read a code from a picture",
                dev.niccc2007.filet.pick.PickSpec.Want.FILE,
                accept = dev.niccc2007.filet.pick.PickFilter.Mime(listOf("image/*"), "a picture"),
                verb = "read the code in",
            ),
        ) pick@{ r ->
            val path = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            viewModelScope.launch {
                val text = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching {
                        dev.niccc2007.filet.qr.QrDecode.fromStream({
                            kotlinx.coroutines.runBlocking { graph.vfs.openRead(path) }
                        })
                    }.getOrNull()
                }
                if (text == null) toast("No code found in " + path.name)
                else scanned(dev.niccc2007.filet.qr.ScanHit(text, fromPicture = true))
            }
        }
    }

    /**
     * Carry on with something that was part way through. See `ResumeStore`.
     *
     * ## Why the folder comes with it
     *
     * Playing the one file would make a queue of one, so Next would be dead and the track
     * would stop at its end - and somebody resuming an album at track four wants track five
     * after it. So the folder is listed and the queue is made from it, with the cursor on the
     * track being resumed. That is the same thing tapping the file in the browser does, which
     * is the point: this is a shortcut to a place, not a different way of playing.
     *
     * ## And why a missing file is a sentence rather than a silent removal
     *
     * The row stays in the list until somebody forgets it on purpose. A file that has been
     * deleted since is a thing worth being TOLD about - the alternative is a row that does
     * nothing when tapped, which is indistinguishable from the app being broken.
     *
     * @param fromStart true to ignore the remembered position, which is the other thing
     *   somebody wants from this list often enough to be worth a menu row.
     */
    fun resumePoint(
        point: dev.niccc2007.filet.playback.ResumeStore.Point,
        fromStart: Boolean = false,
    ) {
        viewModelScope.launch {
            val path = runCatching {
                dev.niccc2007.filet.vfs.VPath.parse(point.path)
            }.getOrNull()
            if (path == null) {
                toast("That is not a place any more.")
                return@launch
            }
            val node = runCatching {
                withContext(Dispatchers.IO) { graph.vfs.stat(path) }
            }.getOrNull()
            if (node == null) {
                toast("${point.title} is not there any more.")
                return@launch
            }
            if (fromStart) graph.playback.resume.forget(point.path)
            // A row played to its end starts over: carrying on at the end would end it at once.
            val restart = fromStart ||
                dev.niccc2007.filet.playback.Finished.at(point.positionMs, point.durationMs)
            // The folder around it, so the queue continues past this track. A listing that
            // fails - a card pulled out, a permission withdrawn - falls back to the one file
            // rather than refusing: one track playing beats a tap that does nothing.
            val siblings = runCatching {
                withContext(Dispatchers.IO) {
                    val out = ArrayList<dev.niccc2007.filet.vfs.VNode>()
                    path.parent?.let { parent -> graph.vfs.list(parent) { chunk -> out += chunk } }
                    out
                }
            }.getOrNull().orEmpty()
            val playable = dev.niccc2007.filet.playback.tracksOf(
                siblings.filter {
                    val kind = FileKind.of(it)
                    kind == FileKind.AUDIO || kind == FileKind.VIDEO
                }.sortedBy(views.at(path).sort),
            )
            val at = playable.indexOfFirst { it.id == point.path }
            if (at >= 0) {
                // Explicit, not left to the resume preference: this row IS the request to
                // carry on, and a tap on it starting at zero because a setting was off would
                // make the list a lie.
                graph.playback.play(
                    playable,
                    at,
                    startAtMs = if (restart) 0L else point.positionMs,
                    asAudio = !point.video,
                    from = "",
                    fromStart = restart,
                    by = dev.niccc2007.filet.playback.OpenedBy.CARRY_ON,
                )
            } else {
                val one = dev.niccc2007.filet.playback.tracksOf(listOf(node))
                graph.playback.play(
                    one,
                    0,
                    startAtMs = if (restart) 0L else point.positionMs,
                    asAudio = !point.video,
                    from = "",
                    fromStart = restart,
                    by = dev.niccc2007.filet.playback.OpenedBy.CARRY_ON,
                )
            }
            maximisePlayer()
        }
    }

    /** Add a whole folder's worth, or a selection, to what is already playing. */
    fun enqueueSelection(next: Boolean = false) {
        val items = focusedPane()?.selectedNodes().orEmpty()
        if (enqueue(items, next)) focusedPane()?.clearSelection()
    }

    /** Queue the tracks among [nodes]; false, having said why, when there are none. */
    fun enqueue(nodes: List<VNode>, next: Boolean = false): Boolean {
        val items = nodes.filter {
            val kind = FileKind.of(it)
            kind == FileKind.AUDIO || kind == FileKind.VIDEO
        }
        if (items.isEmpty()) {
            toast("Nothing here is a track Filet can play.")
            return false
        }
        graph.playback.enqueue(dev.niccc2007.filet.playback.tracksOf(items), next = next)
        toast(if (next) "Playing next" else "Added to the queue")
        return true
    }

    /** What is playing, kept. The player's overflow. */
    fun saveQueueAsPlaylist(name: String) {
        val s = graph.playback.state.value
        if (s.queue.isEmpty()) {
            toast("Nothing is playing.")
            return
        }
        val paths = s.queue.mapNotNull { runCatching { VPath.parse(it.id) }.getOrNull() }
        val id = graph.playlists.create(name, paths)
        val saved = graph.playlists.get(id)?.name ?: name
        // The queue is that playlist now: its chips go, and a later Apply goes to it.
        graph.playback.adoptQueue(id, saved)
        _queueNote.value = QueueNote("Saved as \u201C$saved\u201D \u00B7 ${plural(paths.size, "song", "songs")}") {
            graph.playlists.delete(id)
            graph.playback.restoreQueueSource(s.fromId, s.from, s.baseline)
        }
    }

    /** A note with Undo over the player, after Apply or Save from the queue. Drawn by `UndoNote`. */
    class QueueNote(val message: String, val undo: () -> Unit)

    private val _queueNote = MutableStateFlow<QueueNote?>(null)
    val queueNote: StateFlow<QueueNote?> = _queueNote

    fun clearQueueNote(note: QueueNote) {
        if (_queueNote.value === note) _queueNote.value = null
    }

    /** The playlist the queue was started from, while it still exists. */
    fun queuePlaylist(): dev.niccc2007.filet.playback.Playlist? =
        graph.playback.state.value.fromId?.let { graph.playlists.get(it) }

    /** What Apply would do to the queue's playlist, or null when the queue is from none. See [dev.niccc2007.filet.playback.QueueEdit]. */
    fun queuePlan(): dev.niccc2007.filet.playback.QueueEdit.Plan? {
        val s = graph.playback.state.value
        val list = queuePlaylist() ?: return null
        return dev.niccc2007.filet.playback.QueueEdit.plan(list.tracks.map { it.toString() }, s.baseline, s.ids) { id ->
            runCatching { dev.niccc2007.filet.playback.Playlist.keeps(VPath.parse(id)) }.getOrDefault(false)
        }
    }

    /**
     * Apply changes to the queue's playlist: its order always, the songs taken out of the queue
     * with [takeOut], the songs added to it with [add]. Never done by itself: the chips in Up next
     * and Apply's dialogue are the only ways here.
     */
    fun applyQueueToPlaylist(takeOut: Boolean, add: Boolean) {
        val s = graph.playback.state.value
        val list = queuePlaylist() ?: return
        val plan = queuePlan() ?: return
        val before = list.tracks
        val after = dev.niccc2007.filet.playback.QueueEdit.applied(
            before.map { it.toString() },
            s.ids,
            takeOut = if (takeOut) plan.takenOut.toSet() else emptySet(),
            add = if (add) plan.added else emptyList(),
        ).mapNotNull { runCatching { VPath.parse(it) }.getOrNull() }
        graph.playlists.setTracks(list.id, after)
        graph.playback.adoptQueue(list.id, list.name)
        val what = if ((takeOut && plan.takenOut.isNotEmpty()) || (add && plan.added.isNotEmpty())) "changes" else "order"
        _queueNote.value = QueueNote("\u201C${list.name}\u201D has the queue\u2019s $what now") {
            graph.playlists.setTracks(list.id, before)
            graph.playback.restoreQueueSource(s.fromId, s.from, s.baseline)
        }
    }

    /** The chips' x: put away until the queue changes again. */
    fun dismissQueueChanges() = graph.playback.dismissQueueChanges()

    /** Everything selected is something the player can open. Empty is not playable. */
    fun selectionIsPlayable(): Boolean {
        val items = focusedPane()?.selectedNodes().orEmpty()
        return items.isNotEmpty() && items.all {
            val kind = FileKind.of(it)
            kind == FileKind.AUDIO || kind == FileKind.VIDEO
        }
    }

    fun bookmarkOne(node: VNode) {
        // A bookmark is kept in plain settings: a Locker path there names a file the Locker hides.
        if (lockerPrivate(node)) { toast("Locker files are not bookmarked: their names stay in the Locker."); return }
        graph.bookmarks.add(node.path, node.name, isDir = node.isDir)
        toast("Bookmarked")
    }

    /** Open what a recorded shortcut points at, from inside the app. */
    fun openShortcutRecord(record: dev.niccc2007.filet.shortcuts.ShortcutRecord) {
        when (record.kind) {
            dev.niccc2007.filet.shortcuts.ShortcutKind.FILE -> {
                openResolvedTarget(record.target, record.handler)
            }
            dev.niccc2007.filet.shortcuts.ShortcutKind.SCRIPT ->
                runShortcutAction("script:${record.target}")
            dev.niccc2007.filet.shortcuts.ShortcutKind.ACTION ->
                runShortcutAction(record.target)
            dev.niccc2007.filet.shortcuts.ShortcutKind.TAB ->
                runShortcutAction(dev.niccc2007.filet.shortcuts.TAB_PREFIX + record.target)
        }
    }

    /** A shortcut tapped on the home screen that is not a file. */
    /**
     * A pane to act on, waiting for one if the app has only just started.
     *
     * **This is the whole shortcut bug, reported three times.** A shortcut launches the app
     * cold, so `handleIncoming` runs during the first composition - and at that moment
     * `restoreTabs` has not finished, `_tabs` is empty, and `focusedPane()` is null. Every
     * action then ran `focusedPane()?.something()`, which on null is not an error: it is a
     * no-op. The app opened, looked completely normal, and did nothing.
     *
     * A file shortcut worked throughout, which is exactly why this survived three reports:
     * opening a file goes to a handler overlay and never touches a pane, so the one case
     * anybody tested was the one case that could not fail.
     *
     * The timeout is a real answer rather than a guard: if tabs cannot be restored in five
     * seconds something is badly wrong, and silently waiting forever would reproduce the
     * original bug with extra steps.
     */
    private suspend fun paneForShortcut(): PaneController? {
        if (_tabsReady.value) return focusedPane()
        return withTimeoutOrNull(5_000) {
            _tabsReady.first { it }
            focusedPane()
        }
    }

    /**
     * Whether [restoreTabs] has finished, including deciding which tab is active.
     *
     * Separate from `_tabs.isNotEmpty()` on purpose - see the comment where it is set.
     */
    private val _tabsReady = MutableStateFlow(false)

    fun runShortcutAction(raw: String) {
        viewModelScope.launch { runShortcutActionNow(raw) }
    }

    private suspend fun runShortcutActionNow(raw: String) {
        val pane = paneForShortcut()
        if (pane == null) {
            toast("Filet could not open a tab for that shortcut.")
            return
        }
        dev.niccc2007.filet.shortcuts.scriptIdOrNull(raw)?.let { id ->
            val script = graph.scripts.scripts.value.firstOrNull { it.id == id }
            if (script == null) toast("That script no longer exists.")
            else if (graph.scripts.isApproved(script)) runScript(script)
            else {
                openPage(Page(PaneKind.SCRIPTS, "Scripts"), pane)
                toast("Approve it once, then it can run from the home screen.")
            }
            return
        }
        if (raw.startsWith(dev.niccc2007.filet.shortcuts.TAB_PREFIX)) {
            val tab = TabTarget.byId(dev.niccc2007.filet.shortcuts.tabIdOrNull(raw))
            if (tab == null) toast("That tab is not in this version of Filet.") else openTab(tab, pane)
            return
        }
        // `parse`, not `valueOf`: a launcher icon outlives the version that made it, and a
        // crash on tap is the worst possible way to say "that action was renamed".
        when (dev.niccc2007.filet.shortcuts.AppAction.parse(raw)) {
            dev.niccc2007.filet.shortcuts.AppAction.INDEX_NOW -> reindexNow()
            dev.niccc2007.filet.shortcuts.AppAction.SHARE_NEARBY -> {
                openPage(Page(PaneKind.NEARBY, "Nearby"), pane)
                graph.nearby.start()
            }
            dev.niccc2007.filet.shortcuts.AppAction.STOP_SHARING -> {
                // Opens the tab as well as stopping. Something was running and is now not, and
                // a shortcut that silently changes state and shows nothing is indistinguishable
                // from one that did nothing.
                openPage(Page(PaneKind.NEARBY, "Nearby"), pane)
                graph.nearby.stop()
            }
            dev.niccc2007.filet.shortcuts.AppAction.SEARCH -> pane.openSearch(true)
            // Tabs now, made as tab shortcuts. These two stay for the icons pinned before that.
            dev.niccc2007.filet.shortcuts.AppAction.BOOKMARKS -> openTab(TabTarget.BOOKMARKS, pane)
            dev.niccc2007.filet.shortcuts.AppAction.RECENT -> openTab(TabTarget.OPENED, pane)
            null -> toast("That shortcut points at something Filet no longer has.")
        }
    }

    /** A pinned shortcut or a widget row resolved to a path and handed us the result. */
    /**
     * Open a saved place from the bookmark list.
     *
     * The decision is [placeAction], which is tested; this only carries the outcomes out.
     * Both non-folder outcomes need a [VNode] and therefore a stat, so they share one. The
     * difference is that a record with no stored kind gets the answer written back, so an old
     * bookmark pays for that stat once rather than on every tap.
     *
     * @param pane the pane the list is drawn in, so a tap moves that pane and not another.
     */
    fun openPlace(path: VPath, isDir: Boolean?, pane: PaneController) {
        val action = placeAction(path, isDir)
        if (action is PlaceAction.Navigate) { pane.jumpTo(action.path); return }
        val learn = action is PlaceAction.Resolve
        viewModelScope.launch {
            val node = when (val asked = reach(path)) {
                is Reached.There -> asked.node
                Reached.Slow -> return@launch toast("That drive is taking too long to answer.")
                Reached.FileGone -> return@launch toast("That bookmark no longer points anywhere.")
                is Reached.DriveGone -> return@launch driveLost(asked.root, asked.name, say = true)
            }
            if (learn) graph.bookmarks.learnKind(path, node.isDir)
            when (placeActionResolved(path, node.isDir)) {
                is PlaceAction.Navigate -> pane.jumpTo(path)
                else -> openNode(node)
            }
        }
    }

    fun openResolvedTarget(raw: String, handlerOverride: String?) {
        val path = runCatching { VPath.parse(raw) }.getOrNull() ?: return
        viewModelScope.launch {
            val node = runCatching { graph.vfs.stat(path) }.getOrNull()
            if (node == null) { toast("That file is no longer there."); return@launch }
            if (node.isDir) {
                val pane = paneForShortcut()
                if (pane == null) { toast("Filet could not open a tab for that folder."); return@launch }
                // jumpTo, not navigateTo: a shortcut ARRIVES, and in a tree that means
                // opening the trunk down to the folder rather than making the folder the
                // trunk. See `PaneController.revealInTree`.
                pane.jumpTo(path)
                // The tab is named after the folder, so a shortcut to Download does not leave a
                // tab still calling itself Home.
                focusSide(_state.value.focused)
                return@launch
            }
            // A file ARRIVES in its folder: the tab goes to the folder with the file's row in view
            // before the viewer opens, so Back lands beside the file, as it does for a folder
            // shortcut. Bug identified here: the viewer opened over whatever tab was last shown,
            // and Back from a file opened on the home screen dropped the reader somewhere unrelated
            // to the file (GitHub #91).
            val landing = paneForShortcut()
            val folder = node.path.parent
            if (landing != null && folder != null && handlerOverride != HandlerId.EXTERNAL.name) {
                if (landing.state.value.cwd != folder) landing.jumpTo(folder)
                landing.revealNew(node.path)
                focusSide(_state.value.focused)
            }
            val handler = handlerOverride
                ?.let { h -> runCatching { HandlerId.valueOf(h) }.getOrNull() }
            when {
                // A shortcut pinned to "another app" means the app that type opens in, not a
                // prompt. Tapping a home-screen icon and being asked a question is the exact
                // opposite of what a shortcut is for.
                handler == HandlerId.EXTERNAL -> openExternally(node)
                handler != null -> openWith(node, handler, remember = false)
                else -> openWithRegistered(node)
            }
        }
    }

    // ── persistence ──

    /**
     * Write the tab list now, for the moment the app leaves the screen. Every change is already
     * written as it happens (see [watchPanesForPersist]); this is the last write on the way out,
     * so what is kept when the app leaves is exactly what it was showing.
     */
    fun saveTabsNow() = persistTabs()

    /** Where the tabs are kept. See [dev.niccc2007.filet.data.TabSession] for why not in the settings. */
    private val tabSession by lazy { dev.niccc2007.filet.data.TabSession(graph.app) }

    /** The settings key the tabs lived under before [tabSession]: read once, then cleared. */
    private var oldTabsKeyCleared = false

    private fun persistTabs() {
        // A picker never writes the session. See [ownTabs].
        if (ownTabs) return
        val arr = JSONArray()
        // Scrubbed of the Locker on the way out - see LockerScrub.
        for (t in _tabs.value) arr.put(TabCodec.encode(dev.niccc2007.filet.locker.LockerScrub.tab(recordOf(t))))
        tabSession.save(
            JSONObject().put("tabs", arr)
                .put("a", _state.value.activeA)
                .put("b", _state.value.activeB)
                .put("split", _state.value.split.name)
                .toString(),
        )
        if (!oldTabsKeyCleared) {
            oldTabsKeyCleared = true
            if (graph.prefs.getString(KEY_TABS) != null) graph.prefs.putString(KEY_TABS, null)
        }
    }

    /**
     * Everything one tab needs to come back exactly as it was left. See [TabRecord].
     *
     * The folds travel with the tab. Restoring the folder and dropping the tree it was opened
     * into gives back a collapsed trunk, which for somebody working three levels down is most of
     * their place lost - the path is only half of where they were. `foldsToSave` keeps the
     * VISIBLE folds, shallowest first, capped: a fold whose parent is shut cannot be seen, and
     * saving it would reopen a branch on restore that was not open when the app closed.
     *
     * The title is kept only where it is not the kind's own name, and the scroll position is the
     * one the pane filed for the folder it is in.
     */
    private fun recordOf(pane: PaneController): TabRecord {
        val s = pane.state.value
        val (behind, ahead) = pane.history()
        return TabRecord(
            kind = s.kind,
            path = s.cwd,
            title = s.title.takeIf { s.kind != PaneKind.FOLDER && s.kind != PaneKind.HOME },
            category = s.category?.id,
            folds = TreeRows.foldsToSave(s.cwd, s.open),
            focus = s.active,
            scroll = pane.placeOf(s)?.let { pane.scroll.at(it) },
            search = s.search.takeIf { it.open && it.query.isNotBlank() }
                ?.let { SearchRecord(it.query, it.reach) },
            // The newest of each, which are the ones Back and Forward reach first.
            places = pane.scroll.all().takeLast(TabHistory.PLACES),
            kept = pane.keptViews(),
            back = behind.takeLast(TabHistory.KEEP).map(TabHistory::recordOf),
            forward = ahead.takeLast(TabHistory.KEEP).map(TabHistory::recordOf),
            pinned = pane.pinned.value,
        )
    }

    /** What decides whether the saved tabs are out of date, for [watchPanesForPersist]. */
    private fun signatureOf(st: PaneState): String =
        st.kind.name + ":" + (st.cwd?.toString() ?: "") + ":" +
            TreeRows.foldsToSave(st.cwd, st.open).joinToString(",") + ":" +
            (st.active?.toString() ?: "") + ":" + (st.category?.id ?: "") + ":" +
            (if (st.search.open) st.search.query + "/" + st.search.reach else "")

    /**
     * Keep the saved tab list current as somebody walks around.
     *
     * Bug identified here: `persistTabs` ran only on a tab OPERATION - add, close, move, focus,
     * split. Navigating inside a tab wrote nothing, so swiping the app out of the task switcher
     * and reopening it restored every tab to wherever it had been at the last tab operation,
     * which in a long session is an arbitrary folder from minutes earlier. The feature looked
     * like it worked, because opening a tab is itself a tab operation.
     *
     * A collector over the panes rather than a call inside `navigateTo`: a `PaneController` has
     * no reference to this ViewModel by design. The signature below is a short string, so an
     * unchanged state costs one comparison.
     *
     * Written on EVERY change, with no pause. Bug identified here: a half-second debounce sat
     * in front of the write, so anything done in the last moment before the phone went off or
     * the app was swiped away - opening a folder, closing a tab - came back undone. The pause was
     * there because each write rewrote every setting; the tabs have their own file now (see
     * [dev.niccc2007.filet.data.TabSession]), a write is the tabs alone, and Android coalesces a
     * burst of them into one trip to the disk anyway.
     *
     * `collectLatest` on the tab list because panes come and go: adding a tab has to resubscribe
     * onto the new set, and the old subscription must die rather than hold a closed pane alive.
     */
    private fun watchPanesForPersist() {
        viewModelScope.launch {
            _tabs.collectLatest { panes ->
                if (panes.isEmpty()) return@collectLatest
                // A scroll counts as a change too: `scrolled` moves when the pane files a new
                // position, which is once a scroll comes to rest rather than every frame of it.
                combine(panes.map { p -> p.state.combine(p.scrolled) { st, n -> signatureOf(st) + "#" + n } }) {
                    it.joinToString("|")
                }
                    .distinctUntilChanged()
                    .collect { persistTabs() }
            }
        }
    }

    private fun restoreTabs(fallback: VPath?) {
        // The setting. Off means start with Home alone - and the saved list is
        // deliberately LEFT on disk rather than cleared, so turning the setting back on
        // restores the tabs that were open rather than starting from nothing.
        //
        // A picker reads nothing: see [ownTabs]. It opens on Home below.
        val raw = if (ownTabs) null
        else TabRestore.savedStateFor(tabSession.read() ?: graph.prefs.getString(KEY_TABS), graph.prefs.restoreTabs.value)
        val restored = ArrayList<PaneController>()
        var a = 0
        var b = 0
        var split = SplitMode.OFF
        // Searches are put back last, once every pane has its drives: a search over chosen
        // drives resolves against them, and asked before `equip` it would find none.
        val searches = ArrayList<Pair<PaneController, SearchRecord>>()
        if (raw != null) {
            runCatching {
                val o = JSONObject(raw)
                val arr = o.getJSONArray("tabs")
                for (i in 0 until arr.length()) {
                    val pane = newPane()
                    val record = arr.optJSONObject(i)?.let(TabCodec::decode)
                    putBack(pane, record)
                    record?.search?.let { searches += pane to it }
                    restored += pane
                }
                a = o.optInt("a", 0)
                b = o.optInt("b", 0)
                split = runCatching { SplitMode.valueOf(o.optString("split")) }.getOrDefault(SplitMode.OFF)
            }
        }
        if (restored.isEmpty()) {
            if (ownTabs) {
                // One tab, on Home. Home is where the categories are, and a picture pick that
                // starts in Photos is already most of the way to its answer - whereas the
                // volume root a cold start would otherwise land on is a folder of folders.
                val first = newPane().also { it.openHome() }
                restored += first
                pickRequest?.start?.let { at -> openPickAt(first, at) }
            } else {
                val home = newPane().also { it.openHome() }
                // walking: the single pane a cold start opens, before any tree exists.
                val first = newPane().also { p -> fallback?.let { p.navigateTo(it, push = false) } ?: p.openHome() }
                restored += home
                restored += first
                a = 1
            }
        }
        _tabs.value = restored
        _state.update {
            it.copy(
                activeA = a.coerceIn(0, restored.lastIndex),
                activeB = b.coerceIn(0, restored.lastIndex),
                split = split,
            )
        }
        restored.forEach(::equip)
        for ((pane, q) in searches) {
            pane.openSearch(true)
            pane.setReach(q.reach)
            pane.setQuery(q.query)
        }
        // LAST. Anything waiting on a usable pane waits on this, not on the tab list becoming
        // non-empty: the list is populated a moment before `activeA` is set, and waiting on
        // the list alone meant a shortcut acted on tab 0 while the user was looking at tab 2.
        _tabsReady.value = true
    }

    /**
     * One saved tab, put back into [pane] as it was left. A record this build cannot read opens
     * Home there rather than dropping the tab, so the tab strip keeps its shape.
     */
    private fun putBack(pane: PaneController, r: TabRecord?) {
        // Its memory first, so the screen it is about to show finds its position and its view
        // already there on the first frame rather than drawing at the top and jumping.
        if (r != null) {
            pane.scroll.restore(r.places)
            pane.restoreKept(r.kept)
            pane.pinned.value = r.pinned
        }
        when {
            r == null -> pane.openHome()
            r.kind == PaneKind.FOLDER && r.path != null -> {
                // walking: restoring a tab to its saved folder, as a RETURN, so the listing puts
                // its scroll position back. The tree it had open is put back separately by
                // restoreFolds, so expanding here would fight it.
                pane.navigateTo(r.path, push = false, resume = true)
                r.scroll?.let { marks -> pane.placeOf(pane.state.value)?.let { pane.parkScroll(it, marks) } }
                // And the tree it was opened into, and the branch it was working in. Both after
                // `navigateTo`, so they land on this folder rather than on whatever the pane was
                // showing a moment ago.
                pane.restoreFolds(r.folds)
                r.focus?.let { pane.focusPath(it, record = false) }
            }
            r.kind == PaneKind.CATEGORY ->
                dev.niccc2007.filet.home.MediaCategory.entries.firstOrNull { it.id == r.category }
                    ?.let(pane::openCategory) ?: pane.openHome()
            r.kind == PaneKind.HOME || r.kind == PaneKind.FOLDER -> pane.openHome()
            // A record from before titles were saved reads as the kind's own name, as it did.
            else -> pane.openSpecial(r.kind, r.title ?: r.kind.name.lowercase().replaceFirstChar { c -> c.uppercase() })
        }
        // A tab put back at launch is a return, whatever screen it shows: its lists and its
        // views come back as left. A folder said so already through `navigateTo`.
        if (r != null) pane.markReturn()
        // And its history, after it has arrived: arriving is what would otherwise clear it.
        if (r != null && (r.back.isNotEmpty() || r.forward.isNotEmpty())) {
            pane.restoreHistory(
                r.back.mapNotNull { TabHistory.stateOf(it, pane.id, pane::titleFor) },
                r.forward.mapNotNull { TabHistory.stateOf(it, pane.id, pane::titleFor) },
            )
        }
    }

    /**
     * Give one pane the volume list it reads: roots for [PaneController.jumpTo], drives for the
     * reach ladder.
     *
     * Both come off `_state.volumes`, so they are written together or they disagree - and a
     * ladder offering a drive `jumpTo` cannot resolve is worse than either being absent.
     */
    private fun equip(pane: PaneController) {
        pane.rootsForDevice = _state.value.volumes.map { it.node.path }
        pane.reachDrives = _state.value.volumes.map { v ->
            ReachDrive(
                key = dev.niccc2007.filet.index.VolumeKey(v.node.path),
                label = v.label,
                remote = v.remote,
                // Asked of the scheme, which is the only thing that distinguishes a superuser
                // volume from an ordinary one once it is a VNode like any other.
                system = v.node.path.scheme == dev.niccc2007.filet.vfs.provider.RootProvider.SCHEME,
            )
        }
        // A tab put back before the drives were known was rooted wherever it was saved, with no
        // drive to hang its tree from. Now there is one.
        pane.reshape()
    }

    private fun volumeLabel(node: VNode): String = dev.niccc2007.filet.home.PlaceNames.of(graph, node)

    private companion object {
        const val KEY_TABS = "tabs.v1"

        /** The clipboard's one key in its own file. See [keepClipboard]. */
        const val CLIP_KEY = "tray"

        /** Release and debug both, so a development build is never bridge-blind. */
        val TRAWL_PACKAGES = listOf("dev.niccc2007.trawl", "dev.niccc2007.trawl.debug", "com.junkfood.seal")

        /** Past this, copying a file into the cache just to play it is not worth the wait. */
        const val CACHE_COPY_LIMIT = 256L * 1024 * 1024

        /**
         * The largest picture worth attaching to a file.
         *
         * Not a safety limit - the store's rewrite ceiling is that. This is about what cover art
         * is for: it is carried inside every copy of the file forever and displayed at a few
         * hundred pixels, so a phone photo pasted in whole would multiply the file's size for no
         * visible gain.
         */
        const val MAX_COVER_BYTES = 8 * 1024 * 1024

        /**
         * How many playlist entries get checked for still being there.
         *
         * A stat is cheap on this phone and a round trip on a share, and the list is drawn
         * before any of it finishes, so the cap is about the tail: past a few hundred rows
         * nobody is scrolling to see whether row 1,400 is dimmed, and the queue drops a gone
         * file whether or not its row was marked.
         */
        const val PROBE_CAP = 400
    }
}

/**
 * How long the writes from a mounted device must stop before the panes re-list.
 *
 * Long enough that a desktop copying a folder in produces ONE re-listing rather than one per
 * file, short enough that a single edit appears before anyone has finished looking up at the
 * phone. See `watchRemoteWrites`.
 */
private const val REMOTE_SETTLE_MS = 600L

/**
 * How often a surface showing volumes re-reads them.
 *
 * Slow enough that a mounted share is not asked constantly, quick enough that turning the other
 * device on is noticed while somebody is still looking at the screen.
 */
private const val VOLUME_POLL_MS = 8_000L

/**
 * How long one volume gets to report its size before it is drawn without a figure.
 *
 * A local volume answers in microseconds. A mounted share that is awake answers in milliseconds,
 * and one that is asleep answers never - it costs a connect timeout per saved address, and then
 * does it again for the total. Unbounded, that sum is what held the first screen for twenty
 * seconds; a card with no figure on it is a far smaller problem than a Home screen that has not
 * arrived, and the next poll fills it in.
 */
private const val MEASURE_BUDGET_MS = 3_000L

/** How long a tapped file gets before its drive is asked too, and how long the two get together. */
private const val REACH_QUICK_MS = 700L
private const val REACH_MS = 4_000L

/**
 * How long Shutdown Filet waits between telling the services to stop and ending the process.
 *
 * Measured against nothing more precise than the shade: a kill that races the stop intents
 * leaves a notification up for a process that no longer exists, and tapping it starts Filet
 * again - the opposite of what was asked. Under half a second is not noticeable after a
 * deliberate tap.
 */
private const val STOP_SETTLE_MS = 400L

/**
 * The largest picture a turn is saved for. The file is held whole, twice, while it is turned;
 * a phone camera's JPEG is a few megabytes and a large scan a few tens, so this refuses only
 * what would be out of memory before it was out of this.
 */
private const val TURN_MAX_BYTES = 96L * 1024 * 1024

/** Zips under another name: an app, a book, a comic, a library. A cut one opens nowhere, so Split isn't offered. */
private val NOT_CUT = setOf("apk", "apks", "xapk", "apkm", "epub", "kepub", "cbz", "cbr", "cb7", "cbt", "jar", "aar", "ipa", "war")
