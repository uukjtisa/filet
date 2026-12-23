package dev.niccc2007.filet.locker

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.settings.SegmentRow
import dev.niccc2007.filet.settings.ToggleRow
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCopyBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

/**
 * The Locker's own settings, from its ⋮ and nowhere else: Settings keeps one line that opens the
 * Locker. Decided with the Locker redesign: what the Locker does is set where its files are,
 * and only while it is open.
 */
@Composable
fun LockerSettingsSheet(vm: BrowserViewModel, onDismiss: () -> Unit) {
    val vault = currentLocker(vm)
    var change by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf(false) }
    var backup by remember { mutableStateOf(false) }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Shield, "Locker settings", sub = "Only here, while the Locker is open.", onClose = onDismiss)
        DlgBody(padded = false) {
            UnlockingRows(vm) { change = true }
            LockingRows(vm) { keep = true }
            PrivacyRows(vm)
            Group("Getting back in")
            val tied = remember { vault.tied() }
            InfoRow(
                if (tied) "Tied to this phone" else "Not tied to this phone",
                if (tied) {
                    "Its secure chip joins your password, so a copy of the Locker is useless anywhere else. " +
                        "Chosen at set-up."
                } else {
                    "A copy of the Locker opens anywhere with the password. Chosen at set-up."
                },
            )
            val has = remember(recovery) { vault.hasRecovery() }
            LinkRow("Recovery key", if (has) "Set. Replace or remove." else "None. Make one.") { recovery = true }
            LinkRow("Backup file", "Every file, sealed, in one file you can keep anywhere.") { backup = true }
            // A backup comes in through Look inside, never over the Locker: Import all is there.
            LinkRow("Import from a backup", "Look inside a backup file and bring its files in.") { vm.pickLockerBackup() }
            if (LockerVault.rooted()) {
                Text(
                    "Rooted phone: root can read Filet's storage, so the Locker is only as strong as its password.",
                    fontSize = 11.sp, color = Filet.colors.fg3, lineHeight = 15.sp,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
                )
            }
        }
    }
    if (change) ChangePasswordDialog(vm) { change = false }
    if (keep) KeepUnlockedSheet(vm) { keep = false }
    if (recovery) RecoveryKeyDialog(vm) { recovery = false }
    if (backup) BackupFileDialog(vm) { backup = false }
}

/** Fingerprint, and the password, which only the open Locker can change. */
@Composable
internal fun UnlockingRows(vm: BrowserViewModel, onChangePassword: (() -> Unit)?) {
    val vault = currentLocker(vm)
    val context = LocalContext.current
    val open by vault.open.collectAsState()
    var bioOn by remember { mutableStateOf(vault.bio() != null) }
    val bio = LockerBio.supported() && vault.made
    if (!bio && onChangePassword == null) return
    Group("Unlocking")
    if (bio) {
        ToggleRow(
            "Unlock with fingerprint",
            null,
            bioOn,
            status = "The password still opens it, and is needed again if the phone's fingerprints change.",
        ) { want ->
            when {
                !want -> { LockerBio.disable(vault); bioOn = false }
                open -> LockerBio.enable(context, vault, onDone = { bioOn = true }, onError = vm::toast)
                else -> vm.toast("Open the Locker first, then turn this on.")
            }
        }
    }
    if (onChangePassword != null) LinkRow("Change password", null, onClick = onChangePassword)
}

/** When it locks, and the Keep unlocked sheet that holds those off for a while. */
@Composable
internal fun LockingRows(vm: BrowserViewModel, onKeep: () -> Unit) {
    val vault = currentLocker(vm)
    val rules = rememberRules(vm, vault)
    val onLeave = rules.lockOnLeave
    val inBackground = rules.lockInBackground
    val holdMs = rules.holdMs
    val holdMode = rules.holdMode
    Group("Locking")
    ToggleRow(
        "Lock when you leave the Locker",
        null,
        onLeave,
        status = "Going to another tab or folder locks it, and coming back asks for the password again.",
    ) { on -> vm.lockers.setRules(vault.id) { it.copy(lockOnLeave = on) } }
    ToggleRow(
        "Lock when Filet is put away",
        null,
        inBackground,
        status = "Going Home, to another app, or the screen turning off locks it.",
    ) { on -> vm.lockers.setRules(vault.id) { it.copy(lockInBackground = on) } }
    LinkRow(
        "Keep unlocked",
        "Opens at ${LockerFeed.spanWords(holdMs)}, ${if (holdMode == HoldMode.EVERYWHERE) "everywhere" else "in Filet"}. " +
            "Its sheet sets the time and where it holds.",
        onClick = onKeep,
    )
}

/** Screenshots, and what a locked Locker shows of itself. */
@Composable
internal fun PrivacyRows(vm: BrowserViewModel) {
    val vault = currentLocker(vm)
    val block = rememberRules(vm, vault).blockScreens
    val showCount = rememberShowCount(vm, vault)
    Group("Privacy")
    ToggleRow("Block screenshots", null, block, status = "And hide the Locker in recent apps.") { on -> vm.lockers.setRules(vault.id) { it.copy(blockScreens = on) } }
    ToggleRow(
        "Show count and size while locked",
        null,
        showCount,
        status = "On the locked screen and the Locker's card.",
    ) { on -> vm.lockers.setShowCount(vault.id, on) }
    // Kept in the Locker's own sealed record, so it is this Locker's, and only the open Locker
    // has it to show: set-up draws these rows before there is a record, and leaves it on.
    val open by vault.open.collectAsState()
    val meta by vault.record.meta.collectAsState()
    if (open) {
        ToggleRow(
            ASK_TO_LEAVE,
            null,
            meta.askToLeave,
            status = "Sharing, Open with, installing, extracting, copying or moving out, and Release, " +
                "ask for the password or a fingerprint first. Portal warns either way.",
        ) { on -> vault.record.change { it.withAskToLeave(on) } }
        // Only while open, like every row that guards it: a switch that someone holding the
        // phone could turn off would guard nothing.
        ToggleRow(
            "Ask for the password to erase",
            null,
            rememberEraseAsks(vm, vault),
            status = "Erase asks for it before the typed word. Forgotten, the recovery key sets a new one first.",
        ) { on -> vm.lockers.setEraseAsks(vault.id, on) }
        // A delete here never goes to the drive's bin, where it would sit decrypted: it goes to
        // the Locker's own bin, still sealed, or for good. Kept in the sealed record, as above.
        val ways = listOf(LockerMeta.WhenDeleting.ASK, LockerMeta.WhenDeleting.TO_BIN, LockerMeta.WhenDeleting.FOR_GOOD)
        SegmentRow(
            WHEN_DELETING,
            listOf("Ask", "Move to the Locker's bin", "Delete permanently"),
            ways.indexOf(meta.whenDeleting).coerceAtLeast(0),
            status = when (meta.whenDeleting) {
                LockerMeta.WhenDeleting.ASK -> "Each delete asks which, with Remember my choice."
                LockerMeta.WhenDeleting.TO_BIN -> "Kept encrypted in this Locker's bin, then deleted for good."
                LockerMeta.WhenDeleting.FOR_GOOD -> "Deleted at once. Can't be undone."
            },
            key = null,
        ) { i -> vault.record.change { it.withWhenDeleting(ways[i]) } }
        ToggleRow(
            "Ask for the password before deleting",
            null,
            meta.passwordToDelete,
            status = "Before anything in this Locker is deleted or moved to its bin.",
            key = null,
        ) { on -> vault.record.change { it.withPasswordToDelete(on) } }
    }
}

/** The When deleting row's name, which the delete dialogue's Remember my choice points at. */
internal const val WHEN_DELETING = "When deleting"

/** The switch's name, which the hand-off dialogue's settings link and Settings search point at. */
internal const val ASK_TO_LEAVE = "Ask before a file leaves the Locker"

@Composable
internal fun Group(label: String) {
    Box(Modifier.padding(horizontal = 14.dp)) { DlgSection(label) }
}

/** A row that opens something: its name, a line under it, and a chevron. */
@Composable
internal fun LinkRow(title: String, sub: String?, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = if (enabled) MaterialTheme.colorScheme.onSurface else colors.fg3)
            if (sub != null) Text(sub, fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(10.dp))
        Icon(FiletIcons.Chevron, null, tint = colors.fg3, modifier = Modifier.size(16.dp))
    }
}

/** A fact about the Locker with nothing to change here. */
@Composable
private fun InfoRow(title: String, sub: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp)) {
        Text(title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        Text(sub, fontSize = 10.5.sp, color = Filet.colors.fg3, lineHeight = 14.sp)
    }
}

/**
 * The recovery key: make one, replace it, or remove it. A new key is shown once, here, and kept
 * nowhere; only its seal of the Locker's key is written.
 */
@Composable
private fun RecoveryKeyDialog(vm: BrowserViewModel, onDismiss: () -> Unit) {
    val vault = currentLocker(vm)
    var has by remember { mutableStateOf(vault.hasRecovery()) }
    var code by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun make() {
        scope.launch {
            val made = withContext(Dispatchers.Default) { runCatching { vault.makeRecovery() }.getOrNull() }
            if (made == null) vm.toast("A recovery key needs the Locker open.") else { code = made; has = true }
        }
    }
    if (removing) {
        Dlg(onDismiss = { removing = false }, dismissOnScrim = false) {
            DlgHeader(FiletIcons.Key, "Remove the recovery key?", tone = DlgTone.BAD)
            DlgBody {
                Text(
                    "Then only the password opens the Locker. Forget it and the files cannot be got back.",
                    fontSize = 13.sp, color = Filet.colors.fg2, lineHeight = 18.sp,
                )
            }
            DlgFooter {
                DlgBtn("Cancel") { removing = false }
                DlgBtn("Remove the key", kind = BtnKind.DANGER) {
                    runCatching { vault.removeRecovery() }
                    has = false
                    removing = false
                }
            }
        }
        return
    }
    Dlg(onDismiss = onDismiss, dismissOnScrim = code == null) {
        DlgHeader(FiletIcons.Key, "Recovery key", sub = "Opens the Locker if the password is forgotten, or on another phone.", onClose = onDismiss)
        DlgBody {
            val shown = code
            when {
                shown != null -> RecoveryCodeBox(vm, shown)
                has -> Text(
                    "A recovery key is set. It was shown once, when made. Replacing it stops the old one working.",
                    fontSize = 13.sp, color = Filet.colors.fg2, lineHeight = 18.sp,
                )
                else -> Text(
                    "None is set, so a forgotten password means the files are gone. A key is shown once.",
                    fontSize = 13.sp, color = Filet.colors.fg2, lineHeight = 18.sp,
                )
            }
        }
        DlgFooter {
            when {
                code != null -> DlgBtn("Kept it", kind = BtnKind.PRIMARY, onClick = onDismiss)
                has -> {
                    DlgBtn("Remove") { removing = true }
                    DlgBtn("Replace", kind = BtnKind.PRIMARY) { make() }
                }
                else -> {
                    DlgBtn("Cancel", onClick = onDismiss)
                    DlgBtn("Make one", kind = BtnKind.PRIMARY) { make() }
                }
            }
        }
    }
}

/** A new recovery key, as it is shown its one time: grouped to copy by eye, with Copy and Save. */
@Composable
internal fun RecoveryCodeBox(vm: BrowserViewModel, code: String) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    val context = LocalContext.current
    val shown = remember(code) { LockerRecovery.grouped(LockerRecovery.normalize(code) ?: code) }
    Text(
        "It is shown once: write it down or keep it in a password manager.",
        fontSize = 12.sp, color = colors.fg2, lineHeight = 17.sp,
    )
    val shape = RoundedCornerShape(10.dp)
    Text(
        shown,
        fontSize = 15.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.5.sp,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(vertical = 14.dp, horizontal = 10.dp),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DlgCopyBtn("Copy") {
            copySecret(context, shown)
            vm.toast("Recovery key copied.")
        }
        // Filet's own save picker. The key goes with the pick, so the file is written even though
        // this dialogue is gone by the time a place is chosen. See saveRecoveryKeyFile.
        DlgBtn("Save as file") { vm.saveRecoveryKeyFile(vault, shown) }
    }
}

/** What a saved recovery key file says: the key, and what it is for. */
internal fun recoveryFileText(code: String): String =
    "Filet Locker recovery key\n\n$code\n\n" +
        "It opens the Locker if its password is forgotten, and on another phone.\n" +
        "Anyone who has it and a copy of the Locker can open it. Keep it somewhere safe.\n"

/**
 * Copies [text] marked as private, so the keyboard's clipboard strip and the copy preview do not
 * show it. The mark is read from Android 13; before that it is ignored and the copy is plain.
 */
internal fun copySecret(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText("Recovery key", text)
    clip.description.extras = PersistableBundle().apply {
        // tell the clipboard to shut up about it
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    cm.setPrimaryClip(clip)
}
