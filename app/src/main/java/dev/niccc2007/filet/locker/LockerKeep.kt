package dev.niccc2007.filet.locker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.Wheel
import dev.niccc2007.filet.ui.WheelMath
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.theme.Filet

/** The most hours the wheels offer. A day or more is not a timer but leaving it open. */
const val KEEP_MAX_HOURS = 23

/** What each hold means, for the info under the lever. Shown for the one picked. */
internal fun holdNote(mode: HoldMode): String = when (mode) {
    HoldMode.IN_FILET ->
        "In Filet keeps it open across tabs and folders until the time is up. " +
            "Leaving Filet, or the screen turning off, still locks it."
    HoldMode.EVERYWHERE ->
        "Everywhere keeps it open after Filet is closed, until the time is up. " +
            "Anyone holding your unlocked phone gets in until then. " +
            "Restarting the phone always locks it, and a notification shows while it is open, " +
            "with Lock now."
}

/**
 * How long the Locker stays open without asking again, on three wheels, and where that holds.
 * Opens on the last time and hold used.
 *
 * @param startNow false during set-up, where there is no open Locker to hold yet: the sheet only
 *   sets what it will open on next time.
 * @param preset where it opens set to hold, in place of the last one used: Everywhere, from the
 *   dialogue before a share that Filet being put away would otherwise cut short.
 * @param onStarted runs once the hold has started, before [onDismiss].
 */
@Composable
fun KeepUnlockedSheet(
    vm: BrowserViewModel,
    startNow: Boolean = true,
    preset: HoldMode? = null,
    onStarted: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    val start = remember { WheelMath.split(vm.lockers.rulesOf(vault.id).holdMs, KEEP_MAX_HOURS) }
    var h by remember { mutableStateOf(start.h) }
    var m by remember { mutableStateOf(start.m) }
    var s by remember { mutableStateOf(start.s) }
    var mode by remember { mutableStateOf(preset ?: vm.lockers.rulesOf(vault.id).holdMode) }
    // The risk of Everywhere is the one thing here that should not need finding, so its note
    // starts open; In Filet's starts behind the button.
    var info by remember { mutableStateOf(mode == HoldMode.EVERYWHERE) }
    val ms = WheelMath.Hms(h, m, s).ms
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Timer, "Keep unlocked", sub = "How long the Locker stays open without asking again.", onClose = onDismiss)
        DlgBody {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                Wheel(count = KEEP_MAX_HOURS + 1, value = h, unit = "hours", onValue = { h = it }, label = { it.toString() })
                Wheel(count = 60, value = m, unit = "minutes", onValue = { m = it })
                Wheel(count = 60, value = s, unit = "seconds", onValue = { s = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Lever(
                    listOf(HoldMode.IN_FILET to "In Filet", HoldMode.EVERYWHERE to "Everywhere"),
                    mode,
                    Modifier.weight(1f),
                ) {
                    mode = it
                    if (it == HoldMode.EVERYWHERE) info = true
                }
                Spacer(Modifier.width(6.dp))
                Icon(
                    FiletIcons.Info,
                    if (info) "Hide what this means" else "What this means",
                    tint = if (info) colors.accent else colors.fg2,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { info = !info }.padding(8.dp).size(20.dp),
                )
            }
            if (info) {
                Text(
                    holdNote(mode),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.fg2,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(if (startNow) "Start" else "Save", kind = BtnKind.PRIMARY, enabled = ms > 0L) {
                vm.lockers.setRules(vault.id) { it.copy(holdMode = mode, holdMs = ms.coerceAtLeast(1_000L)) }
                val started = startNow && vault.keepUnlocked(mode, ms)
                if (startNow && !started) vm.toast("Open the Locker first, then keep it unlocked.")
                // Before the dismiss: the share waiting on this hold goes on rather than being closed with it.
                if (started) onStarted()
                onDismiss()
            }
        }
    }
}

/**
 * Two or three choices on one track, the picked one filled: the In Filet / Everywhere lever.
 * Read by TalkBack as tabs, each saying whether it is the one picked.
 */
@Composable
internal fun <T> Lever(options: List<Pair<T, String>>, picked: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val colors = Filet.colors
    Row(
        modifier.clip(RoundedCornerShape(11.dp)).background(colors.sunken).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for ((value, label) in options) {
            val on = value == picked
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (on) colors.accent else colors.sunken)
                    .clickable { onPick(value) }
                    .semantics {
                        role = Role.Tab
                        selected = on
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else colors.fg2,
                )
            }
        }
    }
}
