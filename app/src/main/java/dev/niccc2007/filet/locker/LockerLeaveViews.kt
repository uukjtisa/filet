package dev.niccc2007.filet.locker

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.locker.LockerLeave.Row
import dev.niccc2007.filet.locker.LockerLeaveGate.Step
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgAction
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.tabs.GoText
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Draws whichever dialogue the door out of the Locker has up ([LockerLeaveGate.step]): the
 * hand-off dialogue, the ask (Android's fingerprint sheet, or Filet's dialogue with the password),
 * the Keep unlocked sheet set to hold everywhere, or the Locker's settings. Hosted once, with the
 * app's other dialogues, so every way out shows the same ones.
 *
 * As the round 6 mock draws them: the fingerprint sheet straight away where fingerprint unlock is
 * on, Portal's warning in Filet's dialogue before anything else.
 */
@Composable
fun LockerLeaveHost(vm: BrowserViewModel) {
    val gate = vm.leaving
    val step by gate.step.collectAsState()
    when (val s = step) {
        null -> Unit
        is Step.HandOff -> HandOffDialog(gate, s)
        is Step.Ask -> AskStep(vm, gate, s)
        is Step.Keep -> KeepUnlockedSheet(vm, preset = HoldMode.EVERYWHERE, onStarted = gate::kept) {
            if (gate.step.value is Step.Keep) gate.cancel()
        }
        is Step.Settings -> LockerSettingsSheet(vm) { gate.cancel() }
    }
}

/** Why an automatic lock would cut the share short, and the ways round it that obey the lock. */
@Composable
private fun HandOffDialog(gate: LockerLeaveGate, s: Step.HandOff) {
    val d = s.dialog
    val r = s.request
    Dlg(onDismiss = gate::cancel) {
        DlgHeader(FiletIcons.Lock, d.title, sub = d.sub, onClose = gate::cancel)
        DlgBody {
            Text(
                d.text,
                fontSize = 13.sp, color = Filet.colors.fg2, lineHeight = 18.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            for (row in d.rows) {
                val (title, under) = d.line(row, r.way, r.count)
                DlgAction(rowIcon(row, r.way), title, sub = under) { gate.pick(row) }
            }
        }
        DlgFooter {
            GoText(LockerLeave.SETTINGS_LINK, gate::settings)
            Spacer(Modifier.weight(1f))
            DlgBtn("Cancel", fill = false, onClick = gate::cancel)
        }
    }
}

private fun rowIcon(row: Row, way: LockerLeave.Way) = when (row) {
    Row.COPY_OUT -> FiletIcons.Download
    Row.FAST_INSTEAD -> FiletIcons.Scan
    Row.FILET_VIEWER -> FiletIcons.Eye
    Row.KEEP -> FiletIcons.Timer
    Row.GO_ON -> if (way == LockerLeave.Way.FAST) FiletIcons.Scan else FiletIcons.Wifi
}

/**
 * The ask: Android's fingerprint sheet when fingerprint unlock is on and the way allows it, else
 * Filet's dialogue. A fingerprint that fails, or is turned off underneath, drops to the dialogue.
 */
@Composable
private fun AskStep(vm: BrowserViewModel, gate: LockerLeaveGate, s: Step.Ask) {
    val vault = currentLocker(vm)
    val context = LocalContext.current
    val bio = remember(s) { LockerBio.ready(context, vault) }
    if (!s.password && bio) {
        LaunchedEffect(s) {
            LockerBio.confirm(
                context, vault, s.ask.sheetTitle, s.ask.sub,
                onOk = gate::confirmed,
                onPassword = gate::usePassword,
                onCancel = gate::cancel,
                onError = { vm.toast(it); gate.usePassword() },
            )
        }
        return
    }
    AskDialog(vm, gate, s, bio)
}

@Composable
private fun AskDialog(vm: BrowserViewModel, gate: LockerLeaveGate, s: Step.Ask, bio: Boolean) {
    val vault = currentLocker(vm)
    val context = LocalContext.current
    val colors = Filet.colors
    val scope = rememberCoroutineScope()
    val ask = s.ask
    var pw by remember(s) { mutableStateOf("") }
    var wrong by remember(s) { mutableStateOf(false) }
    var busy by remember(s) { mutableStateOf(false) }
    val warned = ask.warning != null
    Dlg(onDismiss = gate::cancel, dismissOnScrim = !busy) {
        DlgHeader(
            if (warned) FiletIcons.Link else FiletIcons.Key,
            ask.title,
            sub = ask.sub,
            tone = if (warned) DlgTone.WARN else DlgTone.NORMAL,
            onClose = gate::cancel,
        )
        DlgBody {
            ask.warning?.let { DlgWarn(it) }
            ask.body?.let {
                Text(it, fontSize = 13.sp, color = colors.fg2, lineHeight = 18.sp, modifier = Modifier.padding(bottom = 12.dp))
            }
            if (s.field) {
                DlgField("Password", pw, { pw = it; wrong = false }, password = true)
                if (wrong) Text("That is not the password.", fontSize = 12.sp, color = colors.bad, modifier = Modifier.padding(bottom = 6.dp))
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = gate::cancel)
            if (s.field && bio) {
                DlgBtn("Fingerprint") {
                    LockerBio.confirm(
                        context, vault, ask.sheetTitle, ask.sub,
                        onOk = gate::confirmed, onPassword = {}, onCancel = {}, onError = vm::toast,
                    )
                }
            }
            DlgBtn(
                if (busy) "Checking…" else ask.go,
                kind = BtnKind.PRIMARY,
                enabled = !busy && (!s.field || pw.isNotEmpty()),
            ) {
                if (!s.field) return@DlgBtn gate.confirmed()
                busy = true
                val typed = pw.toCharArray()
                scope.launch {
                    val ok = withContext(Dispatchers.Default) {
                        try { vault.confirm(typed) } finally { typed.fill(' ') }
                    }
                    busy = false
                    if (ok) gate.confirmed() else wrong = true
                }
            }
        }
    }
}
