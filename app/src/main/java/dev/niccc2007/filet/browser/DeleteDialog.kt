package dev.niccc2007.filet.browser

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.bin.Bins
import dev.niccc2007.filet.locker.LockerPaths
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCheckItem
import dev.niccc2007.filet.ui.dialogs.DlgChecklist
import dev.niccc2007.filet.ui.dialogs.DlgChoice
import dev.niccc2007.filet.ui.dialogs.DlgChoiceGrid
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.vfs.VNode

/**
 * The delete question, for one item or many: to the bin by default.
 *
 * The list to tick is the one delete has always had (untick to keep). What the bin will do is
 * asked of [Bins.plan] as the dialogue opens, so a row the bin cannot take says why before
 * anything is pressed, and the button names exactly what happens ("Move 1 · delete 1"). Ticking
 * Delete permanently - off every time the question opens - turns the whole dialogue red.
 *
 * A Locker's files are asked the Locker's way: its own bin or for good, as a choice, with
 * Remember my choice for that Locker.
 */
@Composable
internal fun DeleteDialog(vm: BrowserViewModel, items: List<VNode>, onDismiss: () -> Unit, then: (() -> Unit)?) {
    // Two answers: at once without walking any folder, so the button is live; then with folders
    // measured, which can turn one down as too big for the bin. Bug identified here: the button
    // waited for the walk, and a folder on a network drive held it dead for many seconds.
    val plans by produceState<List<Bins.Plan>?>(null, items) {
        value = vm.planDelete(items, quick = true)
        if (items.any { it.isDir }) value = vm.planDelete(items)
    }
    var picked by remember(items) { mutableStateOf(items.indices.toSet()) }
    val locker = remember(items) { items.isNotEmpty() && items.all { LockerPaths.isPrivate(it.path) } }
    // A Locker's own When deleting and Ask for the password before deleting, from its sealed
    // record: a remembered choice comes ticked, and the password comes before the question.
    val vault = remember(items) { if (locker) vm.lockerVaultOf(items.first().path) else null }
    val lockerMeta = vault?.record?.meta?.collectAsState()?.value
    val remembered = lockerMeta?.whenDeleting?.takeIf { it != dev.niccc2007.filet.locker.LockerMeta.WhenDeleting.ASK }
    var forGood by remember(items) { mutableStateOf(remembered == dev.niccc2007.filet.locker.LockerMeta.WhenDeleting.FOR_GOOD) }
    var remember by remember(items) { mutableStateOf(remembered != null) }
    var proven by remember(items) { mutableStateOf(false) }
    val keepDays = vm.binKeepDays()

    val plan = plans
    val byPath = remember(plan) { plan?.associateBy { it.node.path }.orEmpty() }
    val chosen = items.filterIndexed { i, _ -> i in picked }
    // Until the plan is in, every ticked item counts as going to the bin: the usual case, and the
    // button waits for the plan anyway.
    val gone = if (forGood) chosen.size else chosen.count { byPath[it.path]?.toBin == false }
    val toBin = chosen.size - gone
    val red = forGood || (chosen.isNotEmpty() && toBin == 0)

    val rows = remember(items, plan) {
        items.map { n ->
            DlgCheckItem(
                n.name,
                if (n.isDir) "Folder" else humanSize(n.size),
                if (n.isDir) FiletIcons.Folder else null,
                why = byPath[n.path]?.refusal?.words,
            )
        }
    }

    if (vault != null && lockerMeta?.passwordToDelete == true && !proven) {
        val what = if (items.size == 1) items[0].name else "${items.size} Locker files"
        return dev.niccc2007.filet.locker.LockerPasswordStep(vm, vault, "Delete $what?", onDismiss) { proven = true }
    }

    Dlg(onDismiss = onDismiss) {
        // Red: the tile and button turn bad, and there is no close cross (see ConfirmDialog).
        // STANDARD OK: a move to the bin is undone from its message, so the cross shows; it goes when the dialogue turns red (for good).
        DlgHeader(
            if (locker) FiletIcons.Lock else FiletIcons.Delete,
            if (locker) "Delete ${if (items.size == 1) items[0].name else "${chosen.size} Locker files"}?"
            else DeleteWords.title(chosen.size, items.size, red, items.singleOrNull()?.name),
            sub = if (locker) vm.lockerNameOf(items.first().path)?.let { "From “$it”." }
            else if (chosen.isEmpty()) null else DeleteWords.sub(chosen.size, red, keepDays),
            tone = if (red) DlgTone.BAD else DlgTone.NORMAL,
            onClose = if (red) null else onDismiss,
        )
        DlgBody {
            DlgChecklist(rows, picked, { picked = it })
            if (!locker && !forGood && gone > 0 && toBin > 0) {
                Spacer(Modifier.height(8.dp))
                DlgWarn(DeleteWords.mixed(gone))
            }
            Spacer(Modifier.height(10.dp))
            if (locker) {
                DlgChoiceGrid(
                    "",
                    listOf(
                        DlgChoice("Move to the Locker's bin", note = "Still encrypted, inside this Locker."),
                        DlgChoice(DeleteWords.TICK, note = "Can't be undone."),
                    ),
                    if (forGood) 1 else 0,
                    columns = 1,
                ) { forGood = it == 1 }
                DlgTick(remember, "Remember my choice", "Change it in Locker settings › When deleting.") { remember = !remember }
            } else {
                DlgTick(forGood, DeleteWords.TICK, DeleteWords.TICK_SUB, bad = true) { forGood = !forGood }
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                if (locker) (if (forGood) "Delete for good" else "Move to bin") else DeleteWords.confirm(toBin, gone),
                kind = if (red || gone > 0) BtnKind.DANGER else BtnKind.PRIMARY,
                enabled = chosen.isNotEmpty() && plan != null,
            ) {
                if (locker && remember) vm.rememberLockerDelete(items.first().path, forGood)
                // What this question sent to the bin, so the job never deletes one of them for good
                // when the bin turns it down after a walk this question didn't wait for.
                val sent = if (forGood) emptySet() else chosen.filter { byPath[it.path]?.toBin != false }.map { it.path }.toSet()
                vm.deleteSelection(chosen, forGood = forGood, toBin = sent)
                then?.invoke()
                onDismiss()
            }
        }
    }
}
