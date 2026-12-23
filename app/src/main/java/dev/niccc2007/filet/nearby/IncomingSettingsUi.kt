package dev.niccc2007.filet.nearby

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.tabs.NLead
import dev.niccc2007.filet.ui.tabs.NRow
import dev.niccc2007.filet.ui.theme.Filet

/**
 * Share > Pop-ups and incoming files: one row saying how a send asks, which opens Settings >
 * Network > Receiving on Pop-ups. The options themselves live there; see the decision at that
 * group. The jump goes by key, so it followed the rows when they moved out of Activity.
 */
@Composable
internal fun IncomingRow(vm: dev.niccc2007.filet.browser.BrowserViewModel) {
    val s by vm.nearby.incoming.settings.collectAsState()
    val popups by vm.nearby.inbox.popups.collectAsState()
    val overlay = rememberOverlayAllowed()
    NRow(
        title = "Pop-ups and incoming files",
        sub = IncomingWords.row(s, overlay, popups),
        lead = NLead.Glyph(FiletIcons.Tune),
        onClick = {
            dev.niccc2007.filet.settings.SettingsJump.request(PushInbox.KEY_POPUPS)
            vm.openPage(dev.niccc2007.filet.browser.Page(dev.niccc2007.filet.browser.PaneKind.SETTINGS, "Settings"))
        },
    )
}

/** Whether Filet may draw over other apps, read again each time the screen comes back. */
@Composable
internal fun rememberOverlayAllowed(): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(canOverlay(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = canOverlay(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return allowed
}

// overlays need permission since marshmallow
private fun canOverlay(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

/**
 * Whether the system leaves Filet's battery use unrestricted, read again each time Filet comes
 * back on screen (the answer changes on the system's page, never here).
 *
 * Why it matters for receiving: on Honor and Huawei builds, and on others that police background
 * apps hard, an app under battery optimisation can have its listening service stopped soon after
 * it leaves the screen, quiet notification or not. The inbox then shuts and a send finds nobody.
 */
@Composable
internal fun rememberBatteryFree(): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var free by remember { mutableStateOf(batteryFree(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) free = batteryFree(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return free
}

// is the battery thing off. it never stays off
private fun batteryFree(context: Context) = runCatching {
    context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
}.getOrDefault(true)

/** [InboxMark]'s state, read again each time Filet comes back on screen. */
@Composable
internal fun rememberInboxState(): InboxMark.State {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    fun read() = runCatching {
        InboxMark.state(dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext).prefs)
    }.getOrDefault(InboxMark.State.UNKNOWN)
    var state by remember { mutableStateOf(read()) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) state = read() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return state
}

/**
 * Under "Also while Filet is closed": what on this phone can stop the listening, each with the
 * way to allow it. Battery optimisation is Android's own and is read. A maker's app-launch list
 * ([dev.niccc2007.filet.perms.AutoStart]: Honor, Huawei, Xiaomi and others) is a second gate no
 * app can read, so its one line stays until the listening has been seen to outlive Filet being
 * away ([InboxMark]), or the page was just opened. It covers the restart too when [bootStart] is
 * on, being the same page.
 */
@Composable
fun ReadyLines(bootStart: Boolean) {
    val context = LocalContext.current
    if (!rememberBatteryFree()) {
        dev.niccc2007.filet.settings.ActionLine(
            "This phone can pause Filet in the background to save battery, and a send " +
                "then finds nothing listening.",
            "Allow",
        ) { openBatterySettings(context) }
    }
    val maker = remember { dev.niccc2007.filet.perms.AutoStart.here() } ?: return
    val inbox = rememberInboxState()
    val boot = dev.niccc2007.filet.perms.rememberBootState()
    val words = IncomingWords.launchLine(maker.label, inbox, if (bootStart) boot else null) ?: return
    val ask = dev.niccc2007.filet.perms.rememberAutoStartAsk()
    dev.niccc2007.filet.settings.ActionLine(words, "Allow") {
        runCatching { InboxMark.noteAsked(dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext).prefs) }
        ask()
    }
}

/** The system's battery page, through the same choice of pages onboarding uses ([Perms.pages]). */
internal fun openBatterySettings(context: Context) {
    val intents = dev.niccc2007.filet.perms.grantIntentFor(context, dev.niccc2007.filet.perms.Perms.BATTERY)
    for (i in intents) {
        if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

/** Android's own page for Filet's "display over other apps"; there is no asking for it in place. */
internal fun openOverlaySettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/** What the Share page's row says. Pure. */
internal object IncomingWords {
    /**
     * The maker's app-launch line under Ready, or null when there is nothing to say: [inbox] is
     * whether listening survives Filet being away, [boot] whether starting after a restart works
     * (null when that switch is off). A stop that was seen is said as one; otherwise it says what
     * can happen.
     */
    fun launchLine(maker: String, inbox: InboxMark.State, boot: BootMark.State?): String? {
        val away = InboxMark.shows(inbox)
        val restart = boot != null && !BootMark.counted(boot)
        return when {
            inbox == InboxMark.State.STOPPED -> "$maker stopped Filet listening after it left the screen."
            boot == BootMark.State.BLOCKED -> "$maker stopped Filet starting after the last restart."
            away && restart -> "$maker can stop Filet listening in the background and after a restart, until it is allowed."
            away -> "$maker can stop Filet listening once it leaves the screen, until it is allowed."
            restart -> "$maker can stop Filet starting after a restart until it is allowed."
            else -> null
        }
    }

    fun row(s: IncomingSettings, overlay: Boolean, popups: Popups = Popups.ON): String {
        if (popups != Popups.ON) return "Pop-ups off · sends wait here"
        val how = when {
            !s.overApps || !overlay -> "a notification"
            s.ask == AskStyle.DIALOG -> "the full dialog"
            else -> "a side card"
        }
        val ready = if (s.ready) "Ready while closed" else "Only while Filet is open"
        return "$ready · asks with $how"
    }
}
