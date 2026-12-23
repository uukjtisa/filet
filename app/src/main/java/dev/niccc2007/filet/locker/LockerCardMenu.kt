package dev.niccc2007.filet.locker

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.theme.Filet

/** What the card's hold menu opens in its place. */
private enum class CardDialog { RENAME, KEEP, BACKUP, SETTINGS, ERASE }

/**
 * Hold the Locker's card on Home: its menu, as a drive card's (see DriveMenu). Open and Lock,
 * Rename, and while it is open Keep unlocked, Back up and its Settings, which live only inside an
 * open Locker; then Hide, and Erase last, apart from the rest. The approved Lockers mock, cut to
 * one Locker (decided 2026-11-28: "One Locker, better backups"): no Make a new Locker.
 */
@Composable
internal fun LockerCardMenu(vm: BrowserViewModel, onHide: () -> Unit, onDismiss: () -> Unit) {
    val vault = currentLocker(vm)
    val open by vault.open.collectAsState()
    val roster by vm.lockers.roster.collectAsState()
    val name = roster.of(vault.id)?.name ?: LockerRoster.FIRST_NAME
    val health = remember(open) { vault.health() }
    var dialog by remember { mutableStateOf<CardDialog?>(null) }
    when (dialog) {
        CardDialog.RENAME -> return RenameLockerDialog(vm, name, onDismiss)
        CardDialog.KEEP -> return KeepUnlockedSheet(vm, onDismiss = onDismiss)
        CardDialog.BACKUP -> return BackupFileDialog(vm, onDismiss)
        CardDialog.SETTINGS -> return LockerSettingsSheet(vm, onDismiss)
        CardDialog.ERASE -> {
            // how many things are sealed in there. or zero
            val sealed = remember { runCatching { vault.sealedCount() }.getOrDefault(0) }
            return EraseDialog(vm, sealed, onDismiss)
        }
        null -> Unit
    }
    val go = { then: () -> Unit -> onDismiss(); then() }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Lock,
            name,
            sub = when {
                open -> "Open"
                health == LockerVault.Health.OK -> "Locked"
                health == LockerVault.Health.KEY_MISSING -> "Its key is missing"
                else -> "Not set up yet"
            },
            onClose = onDismiss,
        )
        DlgBody {
            when {
                open -> {
                    DlgPick(FiletIcons.Open, "Open") { go { vm.openLocker() } }
                    DlgPick(FiletIcons.Lock, "Lock") { go { vm.lockLocker(vault) } }
                }
                health == LockerVault.Health.OK ->
                    DlgPick(FiletIcons.Open, "Open", detail = "Asks for its password.") { go { vm.openLocker() } }
                health == LockerVault.Health.KEY_MISSING ->
                    DlgPick(FiletIcons.Open, "Open", detail = "Says what can still be done.") { go { vm.openLocker() } }
                else ->
                    DlgPick(FiletIcons.Lock, "Set up", detail = "A password, and it is ready.") { go { vm.openLocker() } }
            }
            // A name is not one of its secrets, so it can be changed while it is locked.
            DlgPick(FiletIcons.Rename, "Rename") { dialog = CardDialog.RENAME }
            if (open) {
                DlgPick(FiletIcons.Timer, "Keep unlocked…", detail = "Stay open for a set time.") { dialog = CardDialog.KEEP }
                DlgPick(FiletIcons.Save, "Back up…", detail = "Every file, sealed, in one file you can keep anywhere.") { dialog = CardDialog.BACKUP }
                DlgPick(FiletIcons.Shield, "Settings", detail = "Locking, fingerprint, recovery key, backups.") { dialog = CardDialog.SETTINGS }
            }
            DlgPick(FiletIcons.EyeOff, "Hide") { go(onHide) }
            // Last: the one that cannot be taken back. Locked too, so a Locker whose password is
            // lost can still be got rid of.
            if (health == LockerVault.Health.OK || health == LockerVault.Health.KEY_MISSING) {
                DlgPick(FiletIcons.Delete, "Erase…", detail = "Its files are deleted for good.") { dialog = CardDialog.ERASE }
            }
        }
    }
}

/**
 * The Locker's name: on its card, in its header and sealed into each backup made after. Kept
 * beside the drive names in Filet's settings, so it changes while locked; the sealed copy follows
 * at the next open.
 */
@Composable
internal fun RenameLockerDialog(vm: BrowserViewModel, current: String, onDismiss: () -> Unit) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    var typed by remember { mutableStateOf(current) }
    val problem = LockerRoster.refusal(vm.lockers.roster.value, typed, self = vault.id)
    val same = LockerRoster.clean(typed) == current
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Rename, "Rename the Locker", sub = "The name on its card and on its backups.", onClose = onDismiss)
        DlgBody {
            DlgField("Name", typed, { typed = it })
            Text(
                problem.takeIf { typed.isNotEmpty() } ?: "Not a secret, so it changes while locked too.",
                fontSize = 12.sp,
                color = if (problem != null && typed.isNotEmpty()) colors.bad else colors.fg2,
            )
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Rename", kind = BtnKind.PRIMARY, enabled = problem == null && !same) {
                if (vm.lockers.rename(vault.id, typed)) onDismiss()
            }
        }
    }
}
