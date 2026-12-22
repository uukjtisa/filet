package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgOption
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VNode

/**
 * Merge into one APK, on a bundle's own screen (mock `filet-bundles-mock.html`): the tool's row, and
 * under it the steps of the merge that is running or was last run. There is no second place that
 * merges: a bundle's hold menu opens this screen with the question up ([ApkWorks.askMerge]).
 */
@Composable
internal fun MergeTool(vm: BrowserViewModel, node: VNode, w: ApkWork, busy: String?) {
    val colors = Filet.colors
    val works = vm.apkWorks
    val run = w.running?.takeIf { it.step == ApkStep.MERGE }
    val date = workDate(vm)
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, colors.lineSoft, shape),
    ) {
        ApkToolRow(FiletIcons.Merge, "Merge into one APK", ApkWorkInfo.MERGE, ApkWorkWords.merged(w, date), works.mergeBlocked(node), null, null, works::cancel) {
            val merged = w.merged
            when {
                run != null -> ActionChip("Cancel", if (run.stopping) "Stopping" else null, vm::toast) { works.cancel() }
                w.failed[ApkStep.MERGE] != null -> ActionChip("Try again", busy, vm::toast, ChipKind.MAIN) { works.askMerge(node) }
                merged != null -> {
                    ActionChip("Open", null, vm::toast, ChipKind.MAIN) { vm.openApkOver(merged) }
                    ActionChip("Show in folder", null, vm::toast) { vm.revealInFolder(merged) }
                    ActionChip("Again", busy, vm::toast) { works.askMerge(node) }
                }
                else -> ActionChip("Merge", busy, vm::toast, ChipKind.MAIN) { works.askMerge(node) }
            }
        }
        if (w.mergeSteps.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(colors.seam))
            Box(Modifier.padding(start = 41.dp, end = 12.dp, top = 12.dp)) {
                StepList(w.mergeSteps, rowOf(vm.ledger, run?.row))
            }
        }
    }
}

/**
 * The Merge question, held by the screen and not by the tool's row: a list doesn't compose a row
 * that is scrolled away, so asked for from a bundle's hold menu it would never have come up.
 * [toTools] brings the row into view, where the steps are about to run.
 */
@Composable
internal fun MergeQuestion(vm: BrowserViewModel, node: VNode, toTools: suspend () -> Unit) {
    val works = vm.apkWorks
    val asking by works.mergeAsk.collectAsState()
    val up = asking?.path == node.path
    LaunchedEffect(up) { if (up) toTools() }
    if (up) MergeAsk(vm, node) { works.askMerge(null) }
    // A question left by leaving the screen isn't there on the way back.
    androidx.compose.runtime.DisposableEffect(node.path) { onDispose { if (works.mergeAsk.value?.path == node.path) works.askMerge(null) } }
}

/** Which pieces go in, and what a merged app can't do, before anything is written. */
@Composable
private fun MergeAsk(vm: BrowserViewModel, node: VNode, onDone: () -> Unit) {
    var all by remember(node.path) { mutableStateOf(false) }
    val read by produceState<Result<AppBundle>?>(null, node.path) { value = runCatching { vm.apkWorks.readBundle(node) } }
    val bundle = read?.getOrNull()
    fun words(p: List<AppBundle.Piece>) = "${p.size} of ${bundle?.pieces?.size} APKs · ${humanSize(p.sumOf { it.size })}"
    // Nothing to choose when this phone needs all of it.
    val same = bundle != null && bundle.used.size == bundle.pieces.size
    LaunchedEffect(same) { if (same) all = true }
    Dlg(onDismiss = onDone) {
        DlgHeader(
            FiletIcons.Merge, "Merge into one APK",
            sub = when {
                bundle == null -> node.name
                bundle.gameData.isNotEmpty() -> "${bundle.pieces.size} APKs · game data stays separate"
                else -> "${bundle.pieces.size} APKs"
            },
            onClose = onDone,
        )
        DlgBody {
            if (bundle != null && !same) {
                DlgOption(!all, "What this phone needs", sub = words(bundle.used)) { all = false }
                DlgOption(all, "Everything in the bundle", sub = words(bundle.pieces) + if (bundle.oneBuild) "" else " · runs on more phones") { all = true }
            }
            // One banner: why it can't be merged, or what merging costs.
            val failed = read?.exceptionOrNull()
            if (failed != null || bundle != null) {
                DlgWarn(
                    if (failed != null) failed.message ?: "This bundle can't be read."
                    else "It's signed with Filet's key: it can't update the store's app, and some apps won't open.",
                    bad = failed != null,
                )
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDone)
            DlgBtn("Merge & sign", kind = BtnKind.PRIMARY, enabled = bundle != null) {
                onDone()
                vm.apkWorks.merge(node, all)
            }
        }
    }
}
