package dev.niccc2007.filet.locker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.media.AudioFacts
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import kotlinx.coroutines.delay
import dev.niccc2007.filet.ui.scrollDown

/**
 * What a pane in the Locker draws while the Locker is not open: set-up the first time, the Locked
 * screen after, and the plain account of a missing key. In the pane itself rather than a dialogue
 * over it, so a locked tab looks locked: nothing of the folder behind it is drawn.
 */
@Composable
fun LockerGate(vm: BrowserViewModel) {
    val vault = currentLocker(vm)
    // Read again after an erase or a set-up, which move the revision.
    val rev by vault.revision.collectAsState()
    val open by vault.open.collectAsState()
    val finishing by LockerSetupRun.finishing.collectAsState()
    val health = remember(rev, open) { vault.health() }
    when {
        health == LockerVault.Health.NONE || finishing -> LockerSetupPane(vm)
        health == LockerVault.Health.KEY_MISSING -> Column(Modifier.fillMaxSize().scrollDown()) {
            LockerHead(title = "Key missing", sub = "Its sealed files are still here, but the file that opens them is gone.")
            Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) { LockerKeyMissing(vm) }
        }
        else -> LockedPane(vm)
    }
    // A backup file chosen in Filet's picker comes back here, whichever screen the gate shows.
}

/** The Locked screen: the password, the fingerprint, a way back in, and erase at its foot. */
@Composable
private fun LockedPane(vm: BrowserViewModel) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    val showCount = rememberShowCount(vm, vault)
    var forgot by remember { mutableStateOf(false) }
    var erase by remember { mutableStateOf(false) }
    val sealed = remember { vault.sealedCount() }
    val sealedBytes = remember(showCount) { if (showCount) vault.sealedBytes() else 0L }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.scrollDown().heightIn(min = maxHeight),
            // Erase at the foot of the pane however short the form above it is.
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                LockerHead(
                    title = "Locked",
                    sub = when {
                        forgot -> "Open it with the recovery key, then set a new password. The files stay as they are."
                        showCount -> countLine(sealed, sealedBytes) + ", sealed with your password."
                        else -> "Its files are sealed with your password."
                    },
                )
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.widthIn(max = 480.dp).padding(horizontal = 16.dp, vertical = 18.dp)) {
                        if (forgot) {
                            ForgotForm(vm) { forgot = false }
                        } else {
                            UnlockFields(vm)
                            Text(
                                "Forgot the password?",
                                fontSize = 13.sp,
                                color = colors.accent,
                                modifier = Modifier
                                    .padding(top = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { forgot = true }
                                    .padding(vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 22.dp)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
                Text(
                    "Erase the Locker…",
                    fontSize = 13.sp,
                    color = colors.bad,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { erase = true }
                        .padding(vertical = 4.dp),
                )
                Text(
                    if (rememberEraseAsks(vm, vault)) "Deletes every sealed file. Asks for the password, then a typed word."
                    else "Deletes every sealed file. Asks for a typed word first.",
                    fontSize = 11.sp, color = colors.fg3,
                )
            }
        }
    }
    if (erase) EraseDialog(vm, sealed) { erase = false }
}

/**
 * The password, and the fingerprint when it has been turned on. After too many wrong tries the
 * next is not taken until the wait runs out, and the wait counts down here.
 */
@Composable
internal fun UnlockFields(vm: BrowserViewModel, onCancel: (() -> Unit)? = null) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    val context = LocalContext.current
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val bio = remember { LockerBio.ready(context, vault) }
    val tries by vault.tries.collectAsState()
    val wait by produceState(vault.waitLeftMs(), tries) {
        value = vault.waitLeftMs()
        while (value > 0L) {
            // line up with the second or the numbers hiccup
            delay((value % 1000L).let { if (it == 0L) 1000L else it })
            value = vault.waitLeftMs()
        }
    }
    DlgField("Password", pw, { pw = it; wrong = false }, password = true)
    val line = when {
        wait > 0L -> "Too many wrong tries. The next is taken in ${AudioFacts.length((wait + 999) / 1000 * 1000)}."
        !wrong -> null
        else -> when (vault.failure) {
            LockerVault.Failure.KEY_DAMAGED -> "The Locker's key file is damaged, and so is its copy, so no password can be checked."
            LockerVault.Failure.TIED_ELSEWHERE -> "This Locker is tied to another phone's secure chip. Its recovery key opens it here."
            else -> "That is not the password."
        }
    }
    line?.let { Text(it, fontSize = 12.sp, color = colors.bad, modifier = Modifier.padding(bottom = 10.dp)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onCancel != null) DlgBtn("Cancel", onClick = onCancel)
        if (bio) {
            DlgBtn("Fingerprint") {
                LockerBio.unlock(context, vault, onKey = { key -> vm.unlockLockerWith(vault, key) }, onError = vm::toast)
            }
        }
        DlgBtn(if (busy) "Opening…" else "Unlock", kind = BtnKind.PRIMARY, enabled = !busy && pw.isNotEmpty() && wait <= 0L) {
            busy = true
            vm.unlockLocker(vault, pw.toCharArray()) { ok ->
                busy = false
                wrong = !ok
                if (ok) pw = ""
            }
        }
    }
}

/**
 * A forgotten password: the recovery key, then a new password. The files are not touched; only
 * the password's seal of the Locker's key is written again.
 */
@Composable
private fun ForgotForm(vm: BrowserViewModel, onCancel: () -> Unit) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    val has = remember { vault.hasRecovery() }
    var code by remember { mutableStateOf("") }
    var next by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var tie by remember { mutableStateOf(vault.tied() && vault.canTie) }
    var busy by remember { mutableStateOf(false) }
    var bad by remember { mutableStateOf(false) }
    if (!has) {
        // Without a key, a backup file is the one way in left besides the password.
        BackupWayIn(vm, "No recovery key is set. A backup still opens with its own password: erase this Locker, set it up again, then bring the backup's files in.")
        Row(Modifier.fillMaxWidth().padding(top = 12.dp)) { DlgBtn("Back", onClick = onCancel) }
        return
    }
    if (!next) {
        DlgField("Recovery key", code, { code = it; bad = false }, hint = "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX")
        if (bad) Text("That is not this Locker's recovery key.", fontSize = 12.sp, color = colors.bad, modifier = Modifier.padding(bottom = 10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DlgBtn("Cancel", onClick = onCancel)
            DlgBtn("Next: new password", kind = BtnKind.PRIMARY, enabled = LockerRecovery.normalize(code) != null) { next = true }
        }
        BackupWayIn(
            vm,
            "No recovery key? A backup still opens with its own password: erase this Locker, set it up again, then bring the backup's files in.",
            Modifier.padding(top = 16.dp),
        )
        return
    }
    DlgField("New password", pw, { pw = it }, password = true)
    DlgField("New password again", again, { again = it }, password = true)
    if (vault.canTie) {
        DlgTick(tie, "Tie it to this phone", sub = "Its secure chip joins your password, so a copy is useless anywhere else.") { tie = !tie }
    }
    val problem = when {
        pw.isNotEmpty() && pw.length < LOCKER_MIN_PASSWORD -> "At least $LOCKER_MIN_PASSWORD characters."
        again.isNotEmpty() && again != pw -> "The two do not match."
        else -> null
    }
    problem?.let { Text(it, fontSize = 12.sp, color = colors.bad, modifier = Modifier.padding(bottom = 10.dp)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DlgBtn("Back", enabled = !busy) { next = false }
        DlgBtn(
            if (busy) "Opening…" else "Set and open",
            kind = BtnKind.PRIMARY,
            enabled = !busy && pw.length >= LOCKER_MIN_PASSWORD && pw == again,
        ) {
            busy = true
            vm.resetLockerPassword(vault, code, pw.toCharArray(), tie) { ok ->
                busy = false
                if (!ok) {
                    bad = true
                    next = false
                }
            }
        }
    }
}

/**
 * Erase, behind the typed word: every sealed file goes, and nothing brings them back. With "Ask for
 * the password to erase" on, the password comes first. Not for a Locker whose key is missing: no
 * password can be checked without the key, and erasing is the only way on from there.
 */
@Composable
internal fun EraseDialog(vm: BrowserViewModel, sealed: Int, onDismiss: () -> Unit) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    var typed by remember { mutableStateOf("") }
    val asks = rememberEraseAsks(vm, vault) && remember { vault.health() == LockerVault.Health.OK }
    var proven by remember { mutableStateOf(false) }
    if (asks && !proven) return LockerPasswordStep(vm, vault, "Erase the Locker?", onDismiss) { proven = true }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Delete, "Erase the Locker?", tone = DlgTone.BAD)
        DlgBody {
            Text(
                "$sealed sealed file${if (sealed == 1) " is" else "s are"} deleted for good. " +
                    "Nothing can bring them back, not even the recovery key.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 18.sp,
            )
            Text(
                "Type “${LockerVault.ERASE_WORD}” to go on.",
                fontSize = 12.sp, color = colors.fg2, modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
            )
            DlgField("Type ${LockerVault.ERASE_WORD}", typed, { typed = it })
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Erase the sealed files", kind = BtnKind.DANGER, enabled = LockerVault.eraseConfirmed(typed)) {
                vm.eraseLocker(vault.id)
                onDismiss()
            }
        }
    }
}

/**
 * The Locker's password, checked without opening it: the first step of what asks for it (Erase,
 * and a delete with "Ask for the password before deleting" on). [title] is the question it comes
 * before, so the step reads as part of it.
 */
@Composable
internal fun LockerPasswordStep(vm: BrowserViewModel, vault: LockerVault, title: String, onDismiss: () -> Unit, onRight: () -> Unit) {
    val colors = Filet.colors
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    val tries by vault.tries.collectAsState()
    val wait by produceState(vault.waitLeftMs(), tries) {
        value = vault.waitLeftMs()
        while (value > 0L) {
            delay((value % 1000L).let { if (it == 0L) 1000L else it })
            value = vault.waitLeftMs()
        }
    }
    val line = when {
        wait > 0L -> "Too many wrong tries. The next is taken in ${AudioFacts.length((wait + 999) / 1000 * 1000)}."
        !wrong -> null
        vault.failure == LockerVault.Failure.TIED_ELSEWHERE -> "This Locker is tied to another phone's secure chip, so its password can't be checked here."
        else -> "That is not the password."
    }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Delete, title, tone = DlgTone.BAD)
        DlgBody {
            Text(
                "Enter the Locker's password first.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 10.dp),
            )
            DlgField("Password", pw, { pw = it; wrong = false }, password = true, reveal = true, error = line)
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(if (busy) "Checking…" else "Continue", kind = BtnKind.PRIMARY, enabled = !busy && pw.isNotEmpty() && wait <= 0L) {
                busy = true
                vm.checkLockerPassword(vault, pw.toCharArray()) { ok ->
                    busy = false
                    wrong = !ok
                    if (ok) {
                        pw = ""
                        onRight()
                    }
                }
            }
        }
    }
}
