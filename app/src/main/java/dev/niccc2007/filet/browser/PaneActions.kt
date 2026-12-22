package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dev.niccc2007.filet.vfs.VNode

/**
 * Every action a file pane's selection has, built in one place for every menu that offers them:
 * the selection bar with its More (BrowserScreen's SelectionBar) and the hold menu (PaneView's
 * PaneContextMenu).
 *
 * Bug identified here: the bar and the hold menu each wrote out the [selectionActions] call, some
 * ninety lines of icons, callbacks and gates, and the two copies drifted. Make a link file and
 * Edit link were wired in the hold menu's copy only, so a selection's More never offered them,
 * and Share's dialogue was wired in the bar's copy only. The rows themselves were already one
 * list ([selectionActions]); what was copied was the wiring, and copied wiring is a place for an
 * action to be missed. Now an action is wired here once and reaches both menus.
 *
 * What a surface leaves out is decided AFTER this list, never by building a different one:
 *  - the bar puts its chosen actions on the pill, and its More shows the rest
 *    ([SelectionBarConfig.split]), so More never repeats what the bar already shows;
 *  - the bar moves New inside › to its strip beside All and Invert;
 *  - the hold menu shows every action, its chosen five across the top ([splitForContextMenu]).
 *
 * `tools/check-one-action-list.mjs` refuses a second call of [selectionActions] in the browser.
 *
 * @param pane the pane the actions act on, asked when one runs: the bar follows the focused pane,
 *   the hold menu stays with the pane it was opened in (deferred work captures its pane).
 * @param selected what the gates are worked out for: the selection as this surface sees it.
 */
@Composable
internal fun paneSelectionActions(
    vm: BrowserViewModel,
    pane: () -> PaneController?,
    selected: List<VNode>,
    count: Int,
    readOnly: String?,
): List<SelectionAction> {
    // Music ›'s beat-map gate and the gallery rows read the disk, so they are worked out as the
    // selection changes rather than as a menu opens. See BrowserViewModel.noteSelectionGates.
    val beatMapped by vm.beatMapped.collectAsState()
    val galleryGate by vm.galleryGate.collectAsState()
    return selectionActions(
        count = count,
        readOnly = readOnly,
        icons = SelectionIcons(
            copy = FiletIcons.Copy, cut = FiletIcons.Cut, share = FiletIcons.Share,
            delete = FiletIcons.Delete, zip = FiletIcons.Zip, rename = FiletIcons.Rename,
            open = FiletIcons.Open, info = FiletIcons.Info, star = FiletIcons.Star,
            wifi = FiletIcons.Wifi, home = FiletIcons.Home, fast = FiletIcons.Scan,
            apk = FiletIcons.Apk, cog = FiletIcons.Cog,
            audio = FiletIcons.Audio, rows = FiletIcons.Rows,
            folder = FiletIcons.FolderOpen, lock = FiletIcons.Lock,
            link = FiletIcons.Link, nodes = FiletIcons.ShareNodes,
            stage = FiletIcons.Stage,
            eye = FiletIcons.Eye, eyeOff = FiletIcons.EyeOff,
            merge = FiletIcons.Merge, split = FiletIcons.SplitFile, verify = FiletIcons.Verify,
            basket = FiletIcons.Basket, newTab = FiletIcons.Plus,
        ),
        on = SelectionCallbacks(
            toStage = dev.niccc2007.filet.stage.StageWays.offer(
                vm,
                nodes = { pane()?.selectedNodes().orEmpty() },
                before = { pane()?.clearSelection() },
            ),
            copy = { vm.copySelection() },
            move = { vm.cutSelection() },
            send = { vm.shareSelectionToApps() },
            delete = { vm.confirmDelete() },
            compress = { vm.askCompress() },
            rename = { vm.renameSelection() },
            openWith = { vm.openWithSelection() },
            details = { vm.detailsForSelection() },
            bookmark = { vm.bookmarkSelection() },
            nearby = { vm.shareSelectionNearby() },
            fastShare = { vm.fastShareSelection() },
            portal = {
                pane()?.let { p ->
                    val items = p.selectedNodes()
                    p.clearSelection()
                    vm.portalSend(items)
                }
            },
            // What a surface with no room for Share's submenu opens instead (the bar's button);
            // a menu opens the submenu and never reads this.
            share = { vm.shareSelection() },
            toLocker = { vm.moveToLockerSelection() },
            release = { vm.releaseSelection() },
            shortcut = { vm.shortcutSelection() },
            linkFile = { vm.linkFileSelection() },
            editLink = { vm.editLinkSelection() },
            newInside = { vm.newInside(it) },
            install = { vm.installSelection() },
            mergeBundle = selected.singleOrNull()?.takeIf { !it.isDir && dev.niccc2007.filet.apk.BundleRoute.isBundle(it.name) }?.let { b -> { vm.mergeBundle(b) } },
            metadata = { vm.metadataForSelection() },
            announce = { vm.announceSelectionToMedia() },
            hideFromGallery = { vm.hideSelectionFromGallery() },
            showInGallery = { vm.showSelectionInGallery() },
            extractHere = { vm.extractSelection() },
            extractToOtherPane = { vm.extractSelectionToOtherPane() },
            mergeParts = { vm.askMergeParts() },
            splitParts = { vm.askSplitParts() },
            checkArchive = { vm.checkSelectedArchive() },
            addToPlaylist = { vm.addToPlaylistSelection() },
            makeBeatMaps = { vm.makeBeatMapsForSelection() },
            enqueue = { vm.enqueueSelection() },
            copyPath = { vm.copyPathsOfSelection() },
            reveal = { vm.revealSelection() },
            openNewTab = { vm.openSelectionInNewTab() },
            folderIcon = {
                pane()?.let { p ->
                    dev.niccc2007.filet.icons.FolderIconAsk.open(p.selectedNodes())
                    p.clearSelection()
                }
            },
            pdfPassword = {
                pane()?.let { p ->
                    dev.niccc2007.filet.docs.PdfPasswordAsk.open(p.selectedNodes())
                    p.clearSelection()
                }
            },
            // Only while the pane is in Disk map, outside the Locker (whose deletes ask its own way).
            toBasket = pane()?.takeIf { p -> p.state.value.diskMap && p.state.value.kind == PaneKind.FOLDER && !vm.selectionInLocker() }
                ?.let { p -> { vm.basketSelection(p) } },
        ),
        archive = vm.selectionIsArchive(),
        otherPane = vm.isSplit(),
        picking = vm.pickingAnything,
        installable = vm.selectionIsInstallable(),
        hasMetadata = vm.selectionHasMetadata(),
        shape = SelectionShape.of(selected),
        // Without these two, "Add to gallery", which exists only when it applies, never appeared.
        announceable = vm.selectionIsOnThisDevice(),
        elsewhere = vm.selectionIsElsewhere(),
        locker = vm.selectionInLocker(),
        look = vm.selectionInLook(),
        local = vm.selectionIsLocal(),
        // Counted as the selection changed, under the bar; null if a menu opened first.
        beatMapped = beatMapped?.countFor(selected),
        gallery = galleryGate?.rowsFor(selected),
        tree = vm.treeViewOn,
        archiveTools = vm.archiveToolsFor(selected),
    )
}
