package dev.niccc2007.filet.locker

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.tabs.HoldHint
import dev.niccc2007.filet.ui.tabs.NLead
import dev.niccc2007.filet.ui.tabs.NRow
import dev.niccc2007.filet.ui.theme.Filet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shortest password the Locker takes. Short enough to type, long enough not to be a PIN. */
const val LOCKER_MIN_PASSWORD = 6

/**
 * Sealed files with no key to open them. Said plainly, and nothing is done about it on its own:
 * a new Locker would orphan them for good, so the only way on is to erase them, by typing a word.
 */
@Composable
internal fun LockerKeyMissing(vm: BrowserViewModel) {
    val colors = Filet.colors
    var typed by remember { mutableStateOf("") }
    val n = remember { vm.locker.sealedCount() }
    DlgWarn(
        "$n sealed file${if (n == 1) " is" else "s are"} here. Without the key file nothing can open " +
            "${if (n == 1) "it" else "them"}, and a new Locker set up over ${if (n == 1) "it" else "them"} " +
            "would lose ${if (n == 1) "it" else "them"} for good, so Filet will not make one on its own.",
        bad = true,
    )
    Text(
        "Type \"${LockerVault.ERASE_WORD}\" to erase them and start again.",
        fontSize = 12.sp, color = colors.fg2, modifier = Modifier.padding(bottom = 10.dp),
    )
    DlgField("Type ${LockerVault.ERASE_WORD}", typed, { typed = it })
    Row(Modifier.fillMaxWidth()) {
        DlgBtn("Erase the sealed files", kind = BtnKind.PRIMARY, enabled = LockerVault.eraseConfirmed(typed)) {
            typed = ""
            vm.eraseLocker()
        }
    }
}

/**
 * Over the screen when something is to be moved into a locked Locker: the unlock, or set-up's
 * three steps when there is no Locker yet, in a dialogue, since the pane on screen is wherever
 * the files are and not the Locker.
 */
@Composable
fun LockerAskDialog(vm: BrowserViewModel) {
    val asked by vm.lockerAsk.collectAsState()
    val finishing by LockerSetupRun.finishing.collectAsState()
    if (!asked) return
    // Still set-up once the Locker is made, until its recovery key step is done with.
    if (!vm.locker.made || finishing) {
        LockerSetupDialog(vm, onCancel = vm::dismissLockerAsk)
        return
    }
    Dlg(onDismiss = vm::dismissLockerAsk, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Lock, "Open the Locker", sub = "To move the selection into it.", onClose = vm::dismissLockerAsk)
        DlgBody { UnlockFields(vm, onCancel = vm::dismissLockerAsk) }
    }
}

/** What went in and what came out, newest first. Kept inside the sealed index, never anywhere else. */
@Composable
fun LockerHistoryDialog(vm: BrowserViewModel, onDismiss: () -> Unit) {
    val colors = Filet.colors
    val events = remember { runCatching { vm.locker.read { it.history() } }.getOrDefault(emptyList()) }
    val fmt = remember { SimpleDateFormat("d MMM · HH:mm", Locale.getDefault()) }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Lock, "Locker history", sub = "Added and released, newest first.", onClose = onDismiss)
        DlgBody {
            if (events.isEmpty()) {
                Text("Nothing yet.", fontSize = 13.sp, color = colors.fg3)
            }
            for (e in events) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Text(
                        if (e.released) "Released" else "Added",
                        fontSize = 11.sp,
                        color = if (e.released) colors.good else colors.accent,
                        modifier = Modifier.width(66.dp).padding(top = 2.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(e.name, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (e.released) "to " else "from ") + e.place + " · " + fmt.format(Date(e.at)),
                            fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        DlgFooter { DlgBtn("Close", onClick = onDismiss) }
    }
}

/**
 * The Locker's card among the drive cards on Home: not set up, locked, or open. Open, it says
 * what is in it, or the time a Keep unlocked has left; locked, it says nothing of what is inside
 * unless "Show count and size while locked" is on.
 */
@Composable
fun LockerTile(
    vm: BrowserViewModel,
    editing: Boolean,
    dimmed: Boolean,
    bar: Boolean,
    onHide: () -> Unit,
) {
    val open by vm.locker.open.collectAsState()
    val pending by vm.locker.pending.collectAsState()
    val sending by vm.locker.sending.collectAsState()
    val rev by vm.locker.revision.collectAsState()
    val hold by vm.locker.hold.collectAsState()
    val showCount by vm.prefs.lockerShowCountLocked.collectAsState()
    val now = rememberHoldClock(hold)
    val totals = remember(rev, open) {
        if (open) runCatching { vm.locker.read { it.count() to it.bytes() } }.getOrNull() else null
    }
    val health = remember(rev, open) { vm.locker.health() }
    // Read off the sealed files on disk, which a locked Locker still has: no key is needed.
    val sealed = remember(rev, open, showCount) {
        if (!open && showCount && health == LockerVault.Health.OK) countLine(vm.locker.sealedCount(), vm.locker.sealedBytes()) else null
    }
    val h = hold
    dev.niccc2007.filet.ui.tabs.StorageTile(
        icon = FiletIcons.Lock,
        kind = "Locker",
        value = when {
            open -> "Open"
            health == LockerVault.Health.OK -> "Locked"
            health == LockerVault.Health.KEY_MISSING -> "Key missing"
            else -> "Set up"
        },
        caption = when {
            // Bug identified here: a lock waiting on a copy left the card reading Open, as though
            // the button had done nothing.
            open && pending -> if (sending) "Locks when the send finishes" else "Locks when the copy finishes"
            // Bug identified here: the time took the count's place, so the card stopped saying
            // what was in the Locker for as long as it was held open. It says both.
            open && h != null -> heldLine(totals, TimeLeft.words(h.leftMs(now)))
            open -> totals?.let { countLine(it.first, it.second) } ?: "Open"
            sealed != null -> sealed
            health == LockerVault.Health.OK -> "Files sealed with your password"
            health == LockerVault.Health.KEY_MISSING -> "Its sealed files cannot be opened"
            else -> "Keep files sealed with a password"
        },
        onHide = onHide,
        editing = editing,
        dimmed = dimmed,
        bar = bar,
        onClick = vm::openLocker,
    )
}

/** What Settings' search finds the Locker's pointer row by. No preference is stored under it. */
const val LOCKER_SETTINGS_KEY = "locker.settings.pointer"

/**
 * Settings › Storage › Locker: one row that opens the Locker, whose settings are inside it.
 * Found by "locker", "fingerprint" and the rest of what used to be rows here.
 */
@Composable
fun LockerSettingsPointer(vm: BrowserViewModel) {
    HoldHint(
        "Fingerprint, password, recovery key, when it locks, Keep unlocked and screenshots are in its ⋮.",
        key = dev.niccc2007.filet.locker.LOCKER_SETTINGS_KEY,
    ) {
        NRow(
            title = "Locker settings are inside the Locker, once it is open",
            sub = "Opens the Locker. Locked, it asks for the password first.",
            lead = NLead.Glyph(FiletIcons.Lock),
            onClick = vm::openLocker,
        )
    }
}

/** A new password for the open Locker. The files stay as they are; only the key's seal is written. */
@Composable
internal fun ChangePasswordDialog(vm: BrowserViewModel, onDismiss: () -> Unit) {
    val colors = Filet.colors
    var old by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Key, "Change the Locker's password", sub = "The files stay as they are.", onClose = onDismiss)
        DlgBody {
            DlgField("Password now", old, { old = it; wrong = false }, password = true)
            DlgField("New password", pw, { pw = it }, password = true)
            DlgField("New password again", again, { again = it }, password = true)
            if (wrong) Text("The password now is not right.", fontSize = 12.sp, color = colors.bad)
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Change", kind = BtnKind.PRIMARY, enabled = old.isNotEmpty() && pw.length >= LOCKER_MIN_PASSWORD && pw == again) {
                if (vm.locker.changePassword(old.toCharArray(), pw.toCharArray())) {
                    vm.toast("Password changed.")
                    onDismiss()
                } else {
                    wrong = true
                }
            }
        }
    }
}
