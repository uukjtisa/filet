package dev.niccc2007.filet.locker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.locker.LockerVault.Backup
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VPath

/**
 * How long a password would hold, as four bars and a [line] under them. Weak is drawn in the
 * warning red; the rest in the accent, as the other measures in Filet are. Set-up's password and
 * the backup's share it; only the line differs, because a backup is meant to leave the phone.
 */
@Composable
internal fun StrengthBars(pw: String, line: (LockerStrength.Estimate) -> String) {
    val colors = Filet.colors
    val e = remember(pw) { pw.toCharArray().let { c -> LockerStrength.estimate(c).also { c.fill(' ') } } }
    val lit = e.level.ordinal + 1
    val ink = if (e.level == LockerStrength.Level.WEAK) colors.bad else colors.accent
    Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(4) { i ->
            Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(6.dp)).background(if (i < lit) ink else colors.seam))
        }
    }
    Text(line(e), fontSize = 11.sp, color = colors.fg3, lineHeight = 15.sp, modifier = Modifier.padding(bottom = 12.dp))
}

/**
 * Locker settings › Backup file: the whole Locker written to one file, under a password of its
 * own. The file is never tied to this phone (that is its point), so the password is all that
 * guards a copy, which is why it is asked twice and measured.
 */
@Composable
internal fun BackupFileDialog(vm: BrowserViewModel, onDismiss: () -> Unit) {
    val colors = Filet.colors
    val count = remember { runCatching { vm.locker.sealedCount() }.getOrDefault(0) }
    val recovery = remember { vm.locker.hasRecovery() }
    // In memory only: a password must not reach the bundle Android keeps for a killed screen.
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val valid = pw.length >= LOCKER_MIN_PASSWORD && pw == again
    Dlg(onDismiss = onDismiss, dismissOnScrim = pw.isEmpty()) {
        DlgHeader(FiletIcons.Save, "Backup file", sub = "Every file, sealed, in one file you can keep anywhere.", onClose = onDismiss)
        DlgBody {
            if (count == 0) {
                Text("The Locker is empty, so there is nothing to back up yet.", fontSize = 13.sp, color = colors.fg2, lineHeight = 18.sp)
            } else {
                BackupPasswordFields(recovery, pw, again, { pw = it }, { again = it })
            }
        }
        DlgFooter {
            if (count == 0) {
                DlgBtn("Close", kind = BtnKind.PRIMARY, onClick = onDismiss)
            } else {
                DlgBtn("Cancel", onClick = onDismiss)
                DlgBtn("Save the backup", kind = BtnKind.PRIMARY, enabled = valid) {
                    // Filet's own save picker; the password goes with the pick and is zeroed
                    // however it ends. See saveLockerBackup.
                    vm.saveLockerBackup(pw.toCharArray())
                    pw = ""
                    again = ""
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun BackupPasswordFields(recovery: Boolean, pw: String, again: String, onPw: (String) -> Unit, onAgain: (String) -> Unit) {
    val colors = Filet.colors
    Column {
        Text(
            if (recovery) "It opens on any phone with the password set here, or with the recovery key."
            else "It opens on any phone with the password set here.",
            fontSize = 12.sp, color = colors.fg2, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 12.dp),
        )
        DlgField("Backup password", pw, onPw, password = true)
        if (pw.isNotEmpty()) StrengthBars(pw) { "A PC guessing at a copy would need ${it.pcTime}." }
        DlgField("Password again", again, onAgain, password = true)
        DlgWarn("It is not tied to this phone, so this password is all that guards a copy.")
        val problem = when {
            pw.isNotEmpty() && pw.length < LOCKER_MIN_PASSWORD -> "At least $LOCKER_MIN_PASSWORD characters."
            again.isNotEmpty() && again != pw -> "The two do not match."
            else -> null
        }
        problem?.let { Text(it, fontSize = 12.sp, color = colors.bad) }
    }
}

/**
 * A way in through a backup file: [note] saying why it is offered here, and the button. The file
 * is chosen with Filet's own picker, which opens a tab of its own; this screen is gone by the time
 * the answer comes, so the answer waits in [LockerBackupPick] and [LockerBackupAsk] takes it up.
 */
@Composable
internal fun BackupWayIn(vm: BrowserViewModel, note: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(note, fontSize = 12.sp, color = Filet.colors.fg2, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DlgBtn("Open a backup file") { vm.pickLockerBackup() }
        }
    }
}

/**
 * The backup file picked, asking for its password. Drawn by the Locker's gate, so it is there on
 * the way back from the picker whichever of the gate's screens shows: set-up, Locked or Forgot.
 */
@Composable
internal fun LockerBackupAsk(vm: BrowserViewModel) {
    val picked by LockerBackupPick.file.collectAsState()
    picked?.let { path -> OpenBackupDialog(vm, path) { LockerBackupPick.file.value = null } }
}

/**
 * The backup's password, then the backup brought in. Where a Locker is already on the phone,
 * opening the backup sets that one aside whole; the question says so before anything is done.
 */
@Composable
private fun OpenBackupDialog(vm: BrowserViewModel, path: VPath, onDismiss: () -> Unit) {
    val colors = Filet.colors
    val name = path.name
    // Sealed files with no key count as a Locker here too: setting them aside is the only way a
    // backup can come in over them, and it is how they are kept rather than lost.
    var here by remember { mutableStateOf(vm.locker.health() != LockerVault.Health.NONE) }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Dlg(onDismiss = { if (!busy) onDismiss() }, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Open, "Open a backup file", sub = name, onClose = if (busy) null else onDismiss)
        DlgBody {
            DlgField("The backup's password", pw, { pw = it; error = null }, password = true, enabled = !busy)
            if (here) DlgWarn("The Locker on this phone is set aside whole, in Filet's storage. Nothing is deleted.")
            error?.let { Text(it, fontSize = 12.sp, color = colors.bad) }
        }
        DlgFooter {
            DlgBtn("Cancel", enabled = !busy, onClick = onDismiss)
            val label = when {
                busy -> "Opening…"
                here -> "Set it aside and open"
                else -> "Open the backup"
            }
            DlgBtn(label, kind = BtnKind.PRIMARY, enabled = !busy && pw.isNotEmpty()) {
                busy = true
                vm.importLockerBackup(path, pw.toCharArray(), replace = here) { result ->
                    busy = false
                    when (result) {
                        Backup.DONE -> {
                            pw = ""
                            onDismiss()
                        }
                        // A Locker appeared since this opened: ask the set-aside question first.
                        Backup.EXISTS -> here = true
                        else -> error = backupProblem(result, export = false)
                    }
                }
            }
        }
    }
}

/** Set-up's last step: where a backup file is made, once there is something to back up. */
@Composable
internal fun BackupLaterRow(modifier: Modifier = Modifier) {
    val colors = Filet.colors
    Column(modifier.fillMaxWidth().alpha(0.5f)) {
        Column(Modifier.padding(vertical = 11.dp)) {
            Text("Backup file", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Text("Once the Locker has files: Locker settings › Backup file.", fontSize = 11.sp, color = colors.fg3, lineHeight = 14.sp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
    }
}
