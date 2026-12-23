package dev.niccc2007.filet.handlers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import dev.niccc2007.filet.apk.BundleRoute
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.LocalSideMenu
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.browser.SelectionCallbacks
import dev.niccc2007.filet.browser.SelectionIcons
import dev.niccc2007.filet.browser.SelectionShape
import dev.niccc2007.filet.browser.SideMenuHost
import dev.niccc2007.filet.browser.selectionActions
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.media.MediaAnnounce
import dev.niccc2007.filet.metadata.MetadataSupport
import dev.niccc2007.filet.ui.dialogs.PanelHeading
import dev.niccc2007.filet.ui.dialogs.PanelPopover
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.dialogs.PanelSide
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode

/**
 * A viewer's More: the viewer's own rows, a few quick rows for the file, then **This file ›**.
 *
 * Reported 2026-11-16, of the video player: "the job was lazily done". Every viewer had been
 * handed the hold menu's whole list, so the video's menu ran off the bottom of the screen, an
 * editor offered to delete the file being edited, and Copy and Move put the file on a clipboard
 * that nothing under the viewer showed. What each viewer gets now is [ViewerRows]: Share ›, Open
 * location, Details and Open with at the top, at most two rows that fit the kind, and everything
 * else in This file ›, a card that opens beside the menu (see `SideMenuHost`) so every level
 * stays on the screen.
 *
 * The rows act on the viewer's own file, never the selection in the pane behind it. Borrowing
 * that selection would leave it changed when the viewer closes, and an action that reads the
 * selection when its dialogue is confirmed would act on whatever was selected by then.
 *
 * @param kind which viewer this is; see [ViewerKind].
 * @param side [PanelSide.BELOW] for a button in the top bar, [PanelSide.ABOVE] for one at the
 *   bottom.
 * @param unsaved the viewer holds an edit not yet saved. The rows that would close the viewer or
 *   change which file it is stay listed and say to save first, rather than losing the edit.
 * @param editing the file can be changed here now; by default, when [kind] is an editor.
 * @param onGone what happens once the file is deleted or moved away: out of the viewer, or on to
 *   the next picture in a run.
 * @param skip rows the screen's own bar already carries, so the menu does not offer them twice.
 * @param view the viewer's own rows, drawn first under [viewHeading]. Each is given `close`.
 */
@Composable
internal fun ViewerMore(
    vm: BrowserViewModel,
    node: VNode,
    kind: ViewerKind,
    side: PanelSide = PanelSide.BELOW,
    unsaved: Boolean = false,
    editing: Boolean = kind.edits,
    onGone: () -> Unit = { vm.closeHandler() },
    skip: Set<String> = emptySet(),
    viewHeading: String = "View",
    /** Told when the panel opens and closes, for a viewer whose controls wait on its menus. */
    onOpen: (Boolean) -> Unit = {},
    view: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        // A top bar's buttons are bare icons, so the three dots are one of them, the same size
        // and on the same line. Only a bottom bar, where every button carries its caption,
        // gives it one.
        val show = {
            open = true
            onOpen(true)
        }
        if (side == PanelSide.ABOVE) ViewerBarButton(FiletIcons.More, "More", onClick = show) else ViewerAction(FiletIcons.More, "More", active = open, onClick = show)
        if (open) {
            val close = {
                open = false
                onOpen(false)
            }
            val inRun = LocalViewerRun.current != null
            val rows = remember(node.path, unsaved, editing, inRun) {
                viewerRows(vm, node, kind, unsaved = unsaved, editing = editing, onGone = onGone, skip = skip, inRun = inRun)
            }
            PanelPopover(side = side, onDismiss = close, heading = if (view != null) viewHeading else null) {
                if (view != null) {
                    view(close)
                    PanelRule()
                }
                PanelFileRows(rows, close, vm::toast)
            }
        }
    }
}

/**
 * The file's rows on a page of a panel a screen already has: the music player's This file page,
 * whose file is the track playing now rather than the one it was opened on.
 *
 * The page IS This file, so its rows are drawn on it rather than behind another level. The rows
 * that are quick ones in every other viewer lead it, all but Share, which is on the player's
 * panel above the page.
 */
@Composable
internal fun ColumnScope.ViewerFileRows(
    vm: BrowserViewModel,
    node: VNode,
    close: () -> Unit,
    onGone: () -> Unit = { vm.closeHandler() },
) {
    // Rename does not move the player onto the new name: the queue holds the track by its path,
    // and the player follows the queue, not the request it was opened with.
    val rows = remember(node.path) { viewerRows(vm, node, ViewerKind.MUSIC, onGone = onGone, renameFollows = false) }
    val lifted = rows.quick.filter { it.id !in PLAYER_PANEL_HAS }
    for (a in lifted) PanelEntry(a, null, close, vm::toast)
    val file = rows.thisFile?.children.orEmpty()
    if (lifted.isNotEmpty() && file.isNotEmpty()) PanelRule()
    for (a in file) PanelEntry(a, null, close, vm::toast)
}

/** The quick rows the music player's own panel always has, in its own words. A row named here that the panel doesn't draw is in neither place. */
internal val PLAYER_PANEL_HAS = setOf("share")

/**
 * The same rows as items of a [dev.niccc2007.filet.ui.dialogs.PopMenu], for the video player,
 * whose three-dot menu is one already and carries the player's own choices above them. This
 * file › and Share › open beside it.
 *
 * Also a playlist's song: the music player's rows, one list with two doors. [between] is that
 * page's own rows, drawn between the quick rows and This file ›, and [after] its last word
 * (Take out of this playlist), each behind a rule. [inViewer] false: there is no viewer for a
 * move to close, and a rename asks in place instead of moving a viewer onto the new name.
 */
@Composable
internal fun ColumnScope.ViewerFilePopRows(
    vm: BrowserViewModel,
    node: VNode,
    close: () -> Unit,
    onGone: () -> Unit = { vm.closeHandler() },
    kind: ViewerKind = ViewerKind.VIDEO,
    skip: Set<String> = emptySet(),
    moveAt: (() -> Long)? = null,
    inViewer: Boolean = true,
    between: (@Composable ColumnScope.() -> Unit)? = null,
    after: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val inRun = LocalViewerRun.current != null
    val rows = remember(node.path, inRun) {
        viewerRows(vm, node, kind, onGone = onGone, skip = skip, inRun = inRun, moveAt = moveAt, renameFollows = inViewer, inViewer = inViewer)
    }
    val host = LocalSideMenu.current
    for (a in rows.quick) PopEntry(a, host, close, vm::toast)
    between?.let {
        PopSeparator()
        it()
    }
    rows.thisFile?.let {
        PopSeparator()
        PopEntry(it, host, close, vm::toast)
    }
    after?.let {
        PopSeparator()
        it()
    }
}

/** Quick rows, a rule, This file ›. */
@Composable
private fun ColumnScope.PanelFileRows(rows: ViewerRows, close: () -> Unit, say: (String) -> Unit) {
    val host = LocalSideMenu.current
    for (a in rows.quick) PanelEntry(a, host, close, say)
    rows.thisFile?.let {
        PanelRule()
        PanelEntry(it, host, close, say)
    }
}

/**
 * One row of a viewer's panel. A row with rows of its own opens them beside the panel; without a
 * panel to open them beside ([host] null) it opens them under itself.
 */
@Composable
private fun ColumnScope.PanelEntry(a: SelectionAction, host: SideMenuHost?, close: () -> Unit, say: (String) -> Unit) {
    val colors = Filet.colors
    val parent = a.children.isNotEmpty()
    var row by remember { mutableStateOf(Rect.Zero) }
    var unfolded by remember { mutableStateOf(false) }
    val lit = if (host != null) host.subs.isOpen(0, a.id) else unfolded
    PanelRow(
        a.label,
        tint = colors.accent,
        on = null,
        icon = a.icon,
        ink = if (a.danger) colors.bad else null,
        dim = a.blocked != null,
        chevron = parent,
        lit = parent && lit,
        info = a.info,
        modifier = if (host != null) Modifier.onGloballyPositioned { row = host.subs.measure(it) } else Modifier,
    ) {
        // A blocked row answers with its reason and leaves the panel open.
        val why = a.blocked
        when {
            why != null -> say(why)
            parent && host != null -> host.open(a, row, say)
            parent -> unfolded = !unfolded
            else -> {
                close()
                a.run()
            }
        }
    }
    // no room beside it, so it goes under
    if (parent && host == null && unfolded) {
        var heading: String? = null
        for (child in a.children) {
            val section = child.section
            if (section != null && section != heading) PanelHeading(section, first = false)
            heading = section
            PanelEntry(child, null, close, say)
        }
    }
}

/**
 * A panel row that opens a choice beside the panel: the current [value] before its chevron
 * (FILET-STANDARD §4, "Look  Halo ›") and the ways in a card, the chosen one ticked. A pick keeps
 * the panel and the card open and moves the tick: the card is refreshed from [a] as it changes.
 */
@Composable
internal fun ColumnScope.PanelChoiceEntry(a: SelectionAction, value: String, close: () -> Unit, say: (String) -> Unit) {
    val colors = Filet.colors
    val host = LocalSideMenu.current
    var row by remember { mutableStateOf(Rect.Zero) }
    var unfolded by remember { mutableStateOf(false) }
    val lit = if (host != null) host.subs.isOpen(0, a.id) else unfolded
    androidx.compose.runtime.SideEffect { host?.subs?.refresh(0, a) }
    PanelRow(
        a.label,
        tint = colors.accent,
        on = null,
        chevron = true,
        lit = lit,
        value = value,
        modifier = if (host != null) Modifier.onGloballyPositioned { row = host.subs.measure(it) } else Modifier,
    ) {
        if (host != null) host.open(a, row, say) else unfolded = !unfolded
    }
    // No panel to open a card beside: the ways under the row, the chosen one lit.
    if (host == null && unfolded) {
        for (child in a.children) PanelRow(child.label, colors.accent, on = null, lit = child.checked == true) { child.run() }
    }
}

/** One row of a pop menu, opening its own rows beside the menu when it has some. */
@Composable
internal fun PopEntry(a: SelectionAction, host: SideMenuHost?, close: () -> Unit, say: (String) -> Unit) {
    val parent = a.children.isNotEmpty()
    var row by remember { mutableStateOf(Rect.Zero) }
    PopRow(
        a.icon,
        a.label,
        detail = a.blocked ?: a.detail,
        danger = a.danger,
        active = parent && host?.subs?.isOpen(0, a.id) == true,
        chevron = parent,
        info = a.info,
        modifier = if (host != null) Modifier.onGloballyPositioned { row = host.subs.measure(it) } else Modifier,
    ) {
        val why = a.blocked
        when {
            why != null -> say(why)
            parent && host != null -> host.open(a, row, say)
            // A pop menu always provides a host; nothing to open beside without one.
            parent -> Unit
            else -> {
                close()
                a.run()
            }
        }
    }
}

/**
 * [ViewerRows] for one open file: the hold menu's rows for it ([selectionActions]), each bound to
 * [node], sorted into quick rows and This file ›.
 *
 * The gates are worked out from the file itself, as the pane works them out from a selection of
 * one. Open location is always offered: from a viewer the folder is always somewhere else.
 */
internal fun viewerRows(
    vm: BrowserViewModel,
    node: VNode,
    kind: ViewerKind,
    unsaved: Boolean = false,
    editing: Boolean = kind.edits,
    onGone: () -> Unit,
    skip: Set<String> = emptySet(),
    inRun: Boolean = false,
    renameFollows: Boolean = true,
    moveAt: (() -> Long)? = null,
    inViewer: Boolean = true,
): ViewerRows {
    val one = listOf(node)
    val all = selectionActions(
        count = 1,
        readOnly = vm.writeBlockReason(node.path.parent),
        icons = VIEWER_ICONS,
        on = SelectionCallbacks(
            // Into a folder picked in Filet, done at once. They used to put the file on Filet's
            // clipboard, which nothing under a viewer shows, so pressing them seemed to do nothing.
            copy = { vm.copyOpenTo(node, move = false) },
            move = { vm.copyOpenTo(node, move = true, onMoved = onGone) },
            send = { vm.shareToApps(one) },
            delete = { vm.confirmDeleteOf(one) { onGone() } },
            // Not offered here; see ViewerRows.LEFT_OUT.
            compress = {},
            // Asked over the viewer, which stays on the file under its new name.
            rename = { if (renameFollows) vm.renameOpen(node) else vm.askRename(node) },
            openWith = { vm.openChooser(node) },
            details = { vm.showProperties(node) },
            bookmark = { vm.bookmarkNodes(one) },
            nearby = { vm.shareNearby(one) },
            shortcut = { vm.shortcutOne(node) },
            fastShare = { vm.openFastShare(one) },
            portal = { vm.portalSend(one) },
            install = { vm.installApk(node) },
            metadata = { vm.openWith(node, HandlerId.METADATA, remember = false) },
            announce = { vm.announceToMedia(one) },
            addToPlaylist = { vm.askAddToPlaylist(one) },
            makeBeatMaps = { vm.makeBeatMaps(one) },
            enqueue = { vm.enqueue(one) },
            copyPath = { vm.copyPathsOf(one) },
            // Out of every viewer, not back one: the folder is where this is going.
            reveal = {
                vm.leaveHandlers()
                vm.revealInFolder(node)
            },
            toLocker = {
                vm.closeHandler()
                vm.moveToLocker(one)
            },
            release = {
                vm.closeHandler()
                vm.release(one)
            },
            // Out of every viewer and onto the Stage. The video player moves the video, carrying
            // it on from where it was; the others add the file.
            toStage = dev.niccc2007.filet.stage.StageWays.offer(
                vm,
                nodes = { one },
                label = if (moveAt != null) "Move to Stage" else "Add to Stage",
                before = { vm.leaveHandlers() },
                positionOf = { moveAt?.invoke() ?: 0L },
            ),
        ),
        installable = !node.isDir && BundleRoute.installable(node.name),
        hasMetadata = !node.isDir && MetadataSupport.forExtension(node.extension).isNotEmpty(),
        announceable = MediaAnnounce.worthAnnouncing(node.path),
        shape = SelectionShape.of(one),
        elsewhere = true,
        locker = LockerPaths.isPrivate(node.path),
        look = vm.lockers.isLook(LockerPaths.idOf(node.path)),
    )
    return ViewerRows.of(kind, all, FiletIcons.File, editing = editing, unsaved = unsaved, skip = skip, inRun = inRun, inViewer = inViewer)
}

internal val VIEWER_ICONS = SelectionIcons(
    copy = FiletIcons.Copy, cut = FiletIcons.Cut, share = FiletIcons.Share,
    delete = FiletIcons.Delete, zip = FiletIcons.Zip, rename = FiletIcons.Rename,
    open = FiletIcons.Open, info = FiletIcons.Info, star = FiletIcons.Star,
    wifi = FiletIcons.Wifi, home = FiletIcons.Home,
    apk = FiletIcons.Apk, cog = FiletIcons.Cog,
    audio = FiletIcons.Audio, rows = FiletIcons.Rows,
    folder = FiletIcons.FolderOpen,
    fast = FiletIcons.Scan, lock = FiletIcons.Lock,
    link = FiletIcons.Link, nodes = FiletIcons.ShareNodes,
    stage = FiletIcons.Stage,
)
