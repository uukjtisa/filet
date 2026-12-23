package dev.niccc2007.filet.playback

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.ContextMenu
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.LocalSideMenu
import dev.niccc2007.filet.browser.MusicRows
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.browser.SelectionCallbacks
import dev.niccc2007.filet.browser.SelectionShape
import dev.niccc2007.filet.browser.menuAction
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.browser.selectionActions
import dev.niccc2007.filet.handlers.PopEntry
import dev.niccc2007.filet.handlers.VIEWER_ICONS
import dev.niccc2007.filet.handlers.ViewerFilePopRows
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerRows
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath

/**
 * The Music tab's menus, all three drawn from menus the app already has
 * (`docs/design/mockups/filet-playlist-menus-mock.html`):
 *
 * - **A playlist, held**: the app's hold menu at the finger ([ContextMenu]), not a pop-up under
 *   the card, which no other hold in the app was.
 * - **A song's ⋮**: the music player's own file rows (Share ›, the quick rows, This file ›), with
 *   the page's rows between them and Take out of this playlist last. One list, two doors: a row
 *   added to the player's file rows arrives here too.
 * - **A selection's ⋮**: the hold menu's rows for the picked songs (Share ›, Details, Copy to…,
 *   Move to…, Delete), with Make beat maps gated as Music › gates it.
 */
internal object PlaylistHoldRows {
    const val PLAY = "pl:play"
    const val SHUFFLE = "pl:shuffle"
    const val RENAME = "pl:rename"
    const val OPEN = "pl:open"
    const val BEAT_MAPS = "pl:beatmaps"
    const val DELETE = "pl:delete"

    /** The icon row, then the rows under it. */
    data class Rows(val quick: List<String>, val rest: List<String>)

    /**
     * What a playlist's hold menu offers. An empty list has nothing to play or measure. A built-in
     * one (Favourites) has no Rename or Delete: it is not a list somebody made, and the heart
     * writes into it whatever it is called.
     */
    fun of(size: Int, builtIn: Boolean): Rows = Rows(
        quick = buildList {
            if (size > 0) {
                add(PLAY)
                add(SHUFFLE)
            }
            if (!builtIn) add(RENAME)
            add(OPEN)
        },
        rest = buildList {
            if (size > 0) add(BEAT_MAPS)
            if (!builtIn) add(DELETE)
        },
    )

    /** How long a list runs, when every track's length is known; null while any is not. */
    fun runsFor(lengths: List<Long>): Long? =
        if (lengths.isEmpty() || lengths.any { it <= 0 }) null else lengths.sum()

    /**
     * The rows of the music player's file rows a song in a list leaves out: Add to Stage moves a
     * file out of a viewer onto a Stage, and Send to native index is the native index check's, which a list
     * of songs does not run.
     */
    val SONG_SKIP = setOf("tostage", "gallery")
}

/**
 * A long press that knows where the finger was, in root coordinates, for a menu that opens under
 * it. The press is watched, not consumed, so the click and its ripple are the clickable's own.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.holdable(onClick: () -> Unit, onHold: (Offset) -> Unit): Modifier {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var down by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { origin = it.positionInRoot() }
        .pointerInput(Unit) {
            awaitEachGesture {
                down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
            }
        }
        .combinedClickable(onClick = onClick, onLongClick = { onHold(origin + down) })
}

/** A playlist's hold menu, at [at]. */
@Composable
internal fun PlaylistHoldMenu(
    vm: BrowserViewModel,
    list: Playlist,
    at: Offset,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
    onPlay: (String) -> Unit,
    onShuffle: (String) -> Unit,
    onBeatMaps: (String) -> Unit,
    onRename: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit,
) {
    // The running time from what is already read; failing that, read once (each card is kept, so
    // the list's page opens on them). Past a few hundred tracks only the count is said.
    val runs by produceState(
        PlaylistHoldRows.runsFor(list.tracks.map { vm.trackCards.cached(it).durationMs }),
        list.tracks,
    ) {
        if (value == null && list.size in 1..TIME_READ_CAP) {
            // how long is this playlist. too long
            value = PlaylistHoldRows.runsFor(list.tracks.map { vm.trackCards.warm(it).durationMs })
        }
    }
    val rows = PlaylistHoldRows.of(list.size, list.builtIn)
    fun action(id: String): SelectionAction = when (id) {
        PlaylistHoldRows.PLAY -> menuAction(id, "Play", FiletIcons.Play) { onPlay(list.id) }
        PlaylistHoldRows.SHUFFLE -> menuAction(id, "Shuffle", FiletIcons.Shuffle) { onShuffle(list.id) }
        PlaylistHoldRows.RENAME -> menuAction(id, "Rename", FiletIcons.Rename) { onRename(list) }
        PlaylistHoldRows.OPEN -> menuAction(id, "Open", FiletIcons.Open) { onOpen(list.id) }
        // Ahead of time, for the whole list: the pulse is ready when the list is put on. Tracks
        // already measured are skipped without being read.
        PlaylistHoldRows.BEAT_MAPS -> menuAction(id, "Make beat maps", FiletIcons.Audio) { onBeatMaps(list.id) }
        PlaylistHoldRows.DELETE -> SelectionAction(
            id, "Delete", FiletIcons.Delete, danger = true, group = SelectionAction.Group.EDIT, run = { onDelete(list) },
        )
        else -> error("no playlist row $id")
    }
    ContextMenu(
        title = list.name,
        subtitle = null,
        meta = listOfNotNull(
            if (list.size == 0) "Empty" else plural(list.size, "track", "tracks"),
            runs?.let { runningTime(it) }?.ifEmpty { null },
        ).joinToString(" · "),
        thumb = null,
        quick = rows.quick.map(::action),
        rest = rows.rest.map(::action),
        onDismiss = onDismiss,
        onBlocked = vm::toast,
        offsetX = at.x.toInt(),
        offsetY = at.y.toInt(),
    )
}

/** Past this many tracks the hold menu does not read lengths it has not got. */
private const val TIME_READ_CAP = 300

/**
 * A song's ⋮ on a playlist page or All Music: the player's file rows with the page's own between
 * them. A song whose file is gone or out of reach keeps only the rows about its place in the list.
 */
@Composable
internal fun ColumnScope.TrackMenuRows(
    vm: BrowserViewModel,
    path: VPath,
    missing: Boolean,
    close: () -> Unit,
    onAddTo: () -> Unit,
    onBeatMap: (() -> Unit)?,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    /** Null where taking a track out means nothing: All Music is a query, not a list. */
    onRemove: (() -> Unit)?,
) {
    val own: @Composable ColumnScope.() -> Unit = {
        if (!missing) {
            PopRow(FiletIcons.Plus, if (onRemove != null) "Add to another playlist" else "Add to playlist") { close(); onAddTo() }
            onBeatMap?.let { PopRow(FiletIcons.Audio, "Make beat map") { close(); it() } }
        }
        onUp?.let { PopRow(FiletIcons.Up, "Move up") { close(); it() } }
        onDown?.let { PopRow(FiletIcons.Down, "Move down") { close(); it() } }
    }
    // Not Delete: it leaves the file alone.
    val takeOut: (@Composable ColumnScope.() -> Unit)? = onRemove?.let { remove ->
        { PopRow(FiletIcons.Close, "Take out of this playlist") { close(); remove() } }
    }
    if (missing) {
        own()
        takeOut?.let {
            PopSeparator()
            it()
        }
        return
    }
    // The rows read the path and the name; Details reads the rest from the disk when it opens.
    val node = remember(path) { VNode(path, isDir = false, size = -1, mtime = 0) }
    ViewerFilePopRows(
        vm, node, close,
        // Nothing to close: the song stays in the list, under its new name or place, because the
        // playlists follow a rename or a move (Playlists.follow).
        onGone = {},
        kind = ViewerKind.MUSIC,
        skip = PlaylistHoldRows.SONG_SKIP,
        inViewer = false,
        between = own,
        after = takeOut,
    )
}

/**
 * A selection of songs' ⋮: Share ›, Make beat maps, Details; Copy to…, Move to…; Take out of this
 * playlist, Delete. Made by the hold menu's own [selectionActions], so Share › is the same
 * submenu, in the same order, as everywhere else.
 *
 * @param onDone the selection has been acted on and closes: every row but Details, which only
 *   looks. A deleted song stays in the list as gone, as one deleted anywhere else does; Clean up
 *   takes it out.
 */
@Composable
internal fun ColumnScope.TracksMoreRows(
    vm: BrowserViewModel,
    nodes: List<VNode>,
    close: () -> Unit,
    onRemove: (() -> Unit)?,
    onDone: () -> Unit,
) {
    LaunchedEffect(nodes) { vm.noteSelectionGates(nodes) }
    val mapped = vm.beatMapped.collectAsState().value?.countFor(nodes)
    val shape = remember(nodes) { SelectionShape.of(nodes) }
    val local = remember(nodes) { nodes.all { vm.osPathOf(it) != null } }
    val readOnly = remember(nodes) { nodes.firstNotNullOfOrNull { vm.writeBlockReason(it.path.parent) } }
    val all = remember(nodes, local, readOnly) {
        selectionActions(
            count = nodes.size,
            readOnly = readOnly,
            icons = VIEWER_ICONS,
            on = SelectionCallbacks(
                copy = { vm.copyTo(nodes, move = false); onDone() },
                move = { vm.copyTo(nodes, move = true); onDone() },
                send = { vm.shareToApps(nodes); onDone() },
                delete = { vm.confirmDeleteOf(nodes); onDone() },
                compress = {},
                rename = {},
                openWith = {},
                details = { vm.detailsOf(nodes) },
                bookmark = {},
                nearby = { vm.shareNearby(nodes); onDone() },
                shortcut = {},
                fastShare = { vm.openFastShare(nodes); onDone() },
                portal = { vm.portalSend(nodes); onDone() },
            ),
            shape = shape,
            elsewhere = true,
            local = local,
        ).associateBy { it.id }
    }
    val beatMaps = MusicRows.of(shape, mapped)?.beatMaps
    val host = LocalSideMenu.current
    all["share"]?.let { PopEntry(it, host, close, vm::toast) }
    beatMaps?.let { label ->
        PopRow(FiletIcons.Audio, label) { close(); vm.makeBeatMaps(nodes); onDone() }
    }
    all["details"]?.let { PopEntry(it, host, close, vm::toast) }
    PopSeparator()
    // Into a folder picked in Filet, done at once, as a song's own Copy to… and Move to… are:
    // there is no pane selection here for the clipboard to paste.
    all["copy"]?.let { PopEntry(it.copy(label = ViewerRows.COPY_TO), host, close, vm::toast) }
    all["move"]?.let { PopEntry(it.copy(label = ViewerRows.MOVE_TO), host, close, vm::toast) }
    PopSeparator()
    onRemove?.let { remove ->
        PopRow(FiletIcons.Close, "Take out of this playlist") { close(); remove() }
    }
    all["delete"]?.let { PopEntry(it, host, close, vm::toast) }
}
