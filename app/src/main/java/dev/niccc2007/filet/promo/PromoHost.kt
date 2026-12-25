package dev.niccc2007.filet.promo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.PaneKind
import dev.niccc2007.filet.elevated.ElevatedSetup
import dev.niccc2007.filet.browser.SplitEditGate
import dev.niccc2007.filet.clash.ClashGate
import dev.niccc2007.filet.docs.PdfPasswordAsk
import dev.niccc2007.filet.icons.FolderIconAsk
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.ops.ArchiveKeyring
import dev.niccc2007.filet.notice.Notices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Brings the card for the maker's other apps up when [PromoRule] says it is time and the screen
 * is somewhere it may be, and writes down how it was left.
 *
 * Hosted once, above the browser and below every dialogue that asks for the person. The screen
 * must stay fit for the card for [PromoTimes.SETTLE_MS] without a break, so it never lands on
 * something still opening; one try for each time the app is opened, so a "not yet" is not asked
 * again until the next opening.
 */
@Composable
fun PromoHost(vm: BrowserViewModel) {
    val ctx = LocalContext.current
    val store = remember { PromoStore(vm.prefs) }
    // The pages on screen as a number, so a card up across a rotation comes back as it was.
    var shown by rememberSaveable { mutableIntStateOf(0) }
    var tried by rememberSaveable { mutableIntStateOf(0) }

    val app by vm.state.collectAsState()
    val tabs by vm.tabs.collectAsState()
    val pane = remember(app, tabs) { vm.paneFor(app.focused) }
    val kind by remember(pane) { pane?.state?.map { it.kind } ?: flowOf(null) }.collectAsState(null)
    val opened by vm.openRequest.collectAsState()
    val dialog by vm.dialog.collectAsState()
    val update by vm.update.collectAsState()
    val notice by Notices.head.collectAsState()
    val setUp by ElevatedSetup.shown.collectAsState()
    val appWork by vm.appJobs.work.state.collectAsState()
    val shortcut by vm.shortcutSheet.collectAsState()
    val archive by vm.archiveSave.collectAsState()
    val extract by vm.extractPlan.collectAsState()
    val inAppPick by vm.inAppPick.collectAsState()
    val lockerAsk by vm.lockerAsk.collectAsState()
    val stageOpen by vm.stages.open.collectAsState()
    val watched by FiletApp.graphOf(ctx.applicationContext).watchedFolders.collectAsState()

    val scene = Scene(
        onHome = kind == PaneKind.HOME,
        fileOpen = opened != null || stageOpen != null,
        question = askedElsewhere(vm) || dialog != null || update != null || notice != null || setUp || appWork.shown != null ||
            shortcut != null || archive != null || extract != null ||
            app.dropAsk != null || app.duplicateAsk != null || app.denied != null || app.stopAsk != null,
        picking = vm.picking || inAppPick != null,
        locker = lockerAsk != null || watched.any { LockerPaths.isPrivate(it) },
    )
    val fit = PromoRule.placeIsRight(scene)

    LaunchedEffect(Unit) { store.begin(System.currentTimeMillis()) }

    LaunchedEffect(fit, shown, tried) {
        if (!fit || shown != 0 || tried != 0) return@LaunchedEffect
        delay(PromoTimes.SETTLE_MS)
        val now = System.currentTimeMillis()
        val pages = if (PromoTimes.timeIsRight(now, store.since, store.next, store.never)) {
            withContext(Dispatchers.IO) { PromoFacts.pages(vm, store) }
        } else emptyList()
        tried = 1
        shown = PromoRule.encode(pages)
    }

    if (shown != 0) {
        PromoDialog(
            pages = PromoRule.decode(shown),
            onSee = { product ->
                store.sawSee(product)
                vm.openUrl(product.url)
            },
            onLeave = { how ->
                store.left(how, System.currentTimeMillis())
                shown = 0
            },
        )
    }
}

/**
 * True while one of the prompts drawn over every screen is up: they leave the pane on Home, so
 * the pane's kind alone cannot tell the card to wait. Each is a flow of its own, which is why they
 * are read here and not through the browser state.
 */
@Composable
private fun askedElsewhere(vm: BrowserViewModel): Boolean {
    val chooser by vm.chooserFor.collectAsState()
    val appPick by vm.appPickerFor.collectAsState()
    val export by vm.exportPlan.collectAsState()
    val offer by vm.importOffer.collectAsState()
    val icon by vm.appIconOffer.collectAsState()
    val share by vm.fastShareFor.collectAsState()
    val portalSend by vm.portalShown.collectAsState()
    val portalReceive by vm.portalReceiving.collectAsState()
    val pairing by vm.nearby.inbox.pairing.collectAsState()
    val pushed by vm.nearby.inbox.asking.collectAsState()
    val leaving by vm.leaving.step.collectAsState()
    val archiveKey by ArchiveKeyring.ask.collectAsState()
    val split by SplitEditGate.pending.collectAsState()
    val clash by ClashGate.pending.collectAsState()
    val pdfKey by PdfPasswordAsk.asked.collectAsState()
    val folderIcon by FolderIconAsk.asked.collectAsState()
    return chooser != null || appPick != null || export != null || offer != null || icon != null ||
        share != null || portalSend != null || portalReceive != null || pairing != null || pushed != null ||
        leaving != null || archiveKey != null || split != null || clash != null || pdfKey != null ||
        folderIcon != null
}
