package dev.niccc2007.filet.locker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.settings.ToggleRow
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgNote
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam

/** Set-up's three steps, in order. */
private val STEPS = listOf(
    "Set up" to "Files moved here are sealed with your password, and leave only when you release them.",
    "How it locks" to "The Locker's settings, already set. Change any of them later from inside it.",
    "Getting back in" to "For a forgotten password, or another phone.",
)

/**
 * What set-up has been told so far. Held in memory only, never in saved state: a password must not
 * be written into the bundle Android keeps for a rotated or killed screen. A rotation therefore
 * starts set-up again, which is the safer of the two.
 */
internal class SetupForm(canTie: Boolean) {
    var step by mutableIntStateOf(1)
    var pw by mutableStateOf("")
    var again by mutableStateOf("")
    var tie by mutableStateOf(canTie)
    var bio by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var code by mutableStateOf<String?>(null)
}

/** Set-up in the pane, under the Locker's header: what a first visit to the Locker shows. */
@Composable
internal fun LockerSetupPane(vm: BrowserViewModel) {
    val form = remember { SetupForm(vm.locker.canTie) }
    val (title, sub) = STEPS[form.step - 1]
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LockerHead(title = title, sub = sub, state = "${form.step} of ${STEPS.size}", steps = form.step to STEPS.size)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 480.dp).padding(vertical = 18.dp)) {
                SetupSteps(vm, form, onCancel = null)
            }
        }
    }
}

/**
 * Set-up over the screen, when something is to be moved into a Locker that is not there yet: the
 * same three steps in a dialogue, and the move carried out when they are finished.
 */
@Composable
internal fun LockerSetupDialog(vm: BrowserViewModel, onCancel: () -> Unit) {
    val form = remember { SetupForm(vm.locker.canTie) }
    val (title, _) = STEPS[form.step - 1]
    Dlg(onDismiss = onCancel, dismissOnScrim = false) {
        DlgHeader(
            FiletIcons.Lock,
            title,
            sub = "Step ${form.step} of ${STEPS.size}, then the selection moves in.",
            // Once the Locker is made, closing would leave the recovery key unseen.
            onClose = if (form.step < 3) onCancel else null,
        )
        DlgBody(padded = false) {
            SetupSteps(vm, form, onCancel = onCancel)
        }
    }
}

@Composable
private fun ColumnScope.SetupSteps(vm: BrowserViewModel, form: SetupForm, onCancel: (() -> Unit)?) {
    when (form.step) {
        1 -> Box(Modifier.padding(horizontal = 16.dp)) { Column { PasswordStep(vm, form, onCancel) } }
        2 -> HowItLocksStep(vm, form)
        else -> Box(Modifier.padding(horizontal = 16.dp)) { Column { RecoveryStep(vm, form) } }
    }
}

/** Step 1: the password twice, how long it would hold, and the tie to this phone. */
@Composable
private fun PasswordStep(vm: BrowserViewModel, form: SetupForm, onCancel: (() -> Unit)?) {
    val colors = Filet.colors
    // A standing fact about the phone, so a note; the one banner is the password that cannot be
    // got back, which is the thing between the reader and losing the files.
    if (remember { LockerVault.rooted() }) {
        DlgNote(
            "This phone is rooted",
            "Anything with root can read Filet's own storage, so here the Locker is only as strong as its " +
                "password. Choose a long one.",
        )
    }
    DlgField("Password", form.pw, { form.pw = it; form.error = null }, password = true)
    if (form.pw.isNotEmpty()) StrengthMeter(form.pw)
    DlgField("Password again", form.again, { form.again = it; form.error = null }, password = true)
    if (vm.locker.canTie) {
        DlgTick(
            form.tie,
            "Tie it to this phone",
            sub = "Its secure chip joins your password, so a copy of the Locker is useless anywhere else.",
        ) { form.tie = !form.tie }
    }
    DlgWarn(
        "Forget the password and only the recovery key, made in step 3, opens it. Filet keeps neither.",
        bad = true,
    )
    val problem = when {
        form.pw.isNotEmpty() && form.pw.length < LOCKER_MIN_PASSWORD -> "At least $LOCKER_MIN_PASSWORD characters."
        form.again.isNotEmpty() && form.again != form.pw -> "The two do not match."
        else -> form.error
    }
    problem?.let { Text(it, fontSize = 12.sp, color = colors.bad, modifier = Modifier.padding(bottom = 10.dp)) }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onCancel != null) DlgBtn("Cancel", onClick = onCancel)
        DlgBtn("Next", kind = BtnKind.PRIMARY, enabled = form.pw.length >= LOCKER_MIN_PASSWORD && form.pw == form.again) {
            form.step = 2
        }
    }
}

/**
 * How long a password would hold, as four bars and a line. Weak is drawn in the warning red; the
 * rest in the accent, as the other measures in Filet are.
 */
@Composable
private fun StrengthMeter(pw: String) {
    val colors = Filet.colors
    val e = remember(pw) { pw.toCharArray().let { c -> LockerStrength.estimate(c).also { c.fill(' ') } } }
    val lit = e.level.ordinal + 1
    val ink = if (e.level == LockerStrength.Level.WEAK) colors.bad else colors.accent
    Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(4) { i ->
            Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(6.dp)).background(if (i < lit) ink else colors.seam))
        }
    }
    Text(
        "Safe on this phone. If a copy left it, a PC would need ${e.pcTime}.",
        fontSize = 11.sp, color = colors.fg3, lineHeight = 15.sp,
        modifier = Modifier.padding(bottom = 12.dp),
    )
}

/** Step 2: the Locker's settings, already set to their defaults. */
@Composable
private fun HowItLocksStep(vm: BrowserViewModel, form: SetupForm) {
    val context = LocalContext.current
    var keep by remember { mutableStateOf(false) }
    if (LockerBio.supported()) {
        Group("Unlocking")
        // There is no Locker to seal a key for yet, so this is remembered and asked for once it
        // is made, at the end of this step.
        ToggleRow(
            "Unlock with fingerprint",
            null,
            form.bio,
            status = "The password still opens it, and is needed again if the phone's fingerprints change.",
        ) { form.bio = it }
    }
    LockingRows(vm) { keep = true }
    PrivacyRows(vm)
    form.error?.let {
        Text(it, fontSize = 12.sp, color = Filet.colors.bad, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp))
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DlgBtn("Back", enabled = !form.busy) { form.step = 1 }
        DlgBtn(if (form.busy) "Sealing…" else "Next", kind = BtnKind.PRIMARY, enabled = !form.busy) {
            form.busy = true
            vm.setUpLocker(form.pw.toCharArray(), form.tie && vm.locker.canTie) { e ->
                form.busy = false
                form.error = e
                if (e != null) return@setUpLocker
                form.pw = ""
                form.again = ""
                form.code = runCatching { vm.locker.makeRecovery() }.getOrNull()
                if (form.bio) LockerBio.enable(context, vm.locker, onDone = {}, onError = vm::toast)
                form.step = 3
            }
        }
    }
    if (keep) KeepUnlockedSheet(vm, startNow = false) { keep = false }
}

/** Step 3: the recovery key, shown its one time. The Locker is made and open by now. */
@Composable
private fun RecoveryStep(vm: BrowserViewModel, form: SetupForm) {
    val colors = Filet.colors
    // Walking away from this step (another tab, Back) still ends set-up, so the pane is not left
    // holding the gate over an open Locker.
    DisposableEffect(Unit) { onDispose { vm.finishLockerSetUp() } }
    Text(
        "It opens the Locker if the password is forgotten, and on another phone if this one is lost.",
        fontSize = 12.sp, color = colors.fg2, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 8.dp),
    )
    val code = form.code
    if (code != null) {
        RecoveryCodeBox(vm, code)
    } else {
        Text(
            "The recovery key could not be made. Make one from Locker settings.",
            fontSize = 12.sp, color = colors.bad, modifier = Modifier.padding(vertical = 8.dp),
        )
    }
    val tied = remember { vm.locker.tied() }
    Box(Modifier.padding(top = 14.dp)) {
        DlgWarn(
            if (tied) "Skip the key, and the Locker opens only on this phone and only with the password."
            else "Skip the key, and only the password opens the Locker.",
        )
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DlgBtn("Skip") {
            if (code != null) runCatching { vm.locker.removeRecovery() }
            vm.finishLockerSetUp()
        }
        DlgBtn("Kept it · Finish", kind = BtnKind.PRIMARY, enabled = code != null) { vm.finishLockerSetUp() }
    }
}
