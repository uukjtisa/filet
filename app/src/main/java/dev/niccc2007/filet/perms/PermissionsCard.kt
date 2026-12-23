package dev.niccc2007.filet.perms

import kotlinx.coroutines.launch
import dev.niccc2007.filet.elevated.ElevatedWords
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The permissions section: what Filet holds, what it does not, and what each one costs.
 *
 * ## What was wrong with the one this replaces
 *
 * It was two buttons under a sentence, and the first of them said **Grant all files** whether
 * or not all-files access was already granted. Nothing on the screen read the actual state,
 * so the one question somebody opens this section to answer - what do I currently allow? -
 * was the one thing it could not tell them.
 *
 * ## Three rules it follows now
 *
 *  1. **Every entry says what it is for, and says it as a loss.** "Without it Filet can only
 *     see folders you grant one at a time" is checkable. "Allows Filet to access storage" is
 *     the system's wording and tells nobody anything.
 *  2. **A granted entry has no button.** It has a state and, where the system allows it, a
 *     way to the page that can turn it off. Offering to grant something already held is the
 *     original fault and must not come back in a new shape.
 *  3. **Nothing here nags.** Filet works without every one of these; the list says what is
 *     missing and what that costs, and then stops.
 */
@Composable
fun PermissionsCard(say: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val asker = rememberPermissionAsker(say)
    val granted = rememberGrantedPermissions(asker.answers)
    val sdk = android.os.Build.VERSION.SDK_INT
    val gates = makerGatesHere()
    val shown = Perms.shownOn(sdk, gates)
    val queue = Perms.requestQueue(sdk, gates, granted)

    Column(modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(
            Perms.summary(sdk, gates, granted),
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = colors.fg2,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Spacer(Modifier.height(10.dp))

        // all the things we beg for
        for (entry in shown) {
            if (entry.kind == Perms.Kind.ELEVATED) {
                ElevatedRow(entry)
                Spacer(Modifier.height(6.dp))
                continue
            }
            PermissionRow(
                entry = entry,
                granted = entry.id in granted,
                onGrant = { asker.ask(entry) },
                // The maker's switch is on the maker's page, not on Filet's page in Settings.
                onManage = { if (entry.kind == Perms.Kind.MAKER) asker.ask(entry) else asker.manage() },
            )
            Spacer(Modifier.height(6.dp))
        }

        if (queue.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                // The honest version of "ask for them all". Android has no API to request
                // several SPECIAL permissions, and each one backgrounds the app, so there is
                // no batch at any price - only a list of pages to visit, one at a time.
                "${queue.size} not granted; Android asks one at a time.",
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                color = colors.fg3,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun PermissionRow(
    entry: Perms.Entry,
    granted: Boolean,
    onGrant: () -> Unit,
    onManage: () -> Unit,
) {
    val colors = Filet.colors
    val fixed = entry.kind == Perms.Kind.INSTALL
    // What it costs to go without, one hold away like every other settings row.
    dev.niccc2007.filet.ui.tabs.HoldHint(entry.needed) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(10.dp))
            .background(colors.raised)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A dot, not a tick and a cross. A row of red crosses down a list of OPTIONAL
        // permissions reads as a list of faults, and none of these is one.
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(
                    when {
                        granted && fixed -> colors.fg3
                        granted -> colors.accent
                        else -> Color.Transparent
                    },
                )
                .then(
                    if (granted) Modifier
                    else Modifier.border(1.5.dp, colors.fg3, RoundedCornerShape(4.dp)),
                ),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                dev.niccc2007.filet.ui.tabs.HintInfo()
            }
            if (granted && !fixed) {
                Text("Granted", fontSize = 10.sp, lineHeight = 13.5.sp, color = colors.fg3)
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            // Nothing to press. An install-time permission cannot be turned off, and a button
            // that opens a page with no switch on it is a dead end with extra steps.
            fixed -> Text("Always on", fontSize = 10.sp, color = colors.fg3)

            granted && entry.revocable -> Chip("Manage", quiet = true, onClick = onManage)

            granted -> Text("On", fontSize = 10.5.sp, color = colors.accent)

            else -> Chip("Grant", quiet = false, onClick = onGrant)
        }
    }
    }
}

/**
 * Elevated access's row (mock P2): the same size as the others, a dot, the name, one short state
 * and one button. How it is started lives in Set up, not on the row; hold it for what it opens.
 */
@Composable
private fun ElevatedRow(entry: Perms.Entry) {
    val colors = Filet.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val graph = androidx.compose.runtime.remember { dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext) }
    val state by graph.elevated.state.collectAsState()
    val on = state is dev.niccc2007.filet.elevated.Elevated.State.On
    // Stopped (at a restart, or after an unplug it couldn't start again from) needs a hand: the warn dot.
    val warn = state is dev.niccc2007.filet.elevated.Elevated.State.Stopped
    val turning = state is dev.niccc2007.filet.elevated.Elevated.State.Starting
    val dot = when {
        on -> colors.accent
        warn -> colors.warn
        else -> Color.Transparent
    }
    val line = ElevatedWords.state(state)
    dev.niccc2007.filet.ui.tabs.HoldHint(entry.needed) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(10.dp))
            .background(colors.raised)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (turning) {
            // Starting: the dot turns (mock filet-elevated-start-mock P4).
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(8.dp), color = colors.accent, strokeWidth = 1.5.dp)
        } else {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(dot)
                    .then(if (on || warn) Modifier else Modifier.border(1.5.dp, colors.fg3, RoundedCornerShape(4.dp))),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                dev.niccc2007.filet.ui.tabs.HintInfo()
            }
            if (line != null) Text(line, fontSize = 10.sp, lineHeight = 13.5.sp, color = when {
                on -> colors.accent
                warn -> colors.warn
                else -> colors.fg3
            })
        }
        Spacer(Modifier.width(8.dp))
        when (ElevatedWords.button(state)) {
            ElevatedWords.Button.STOP -> Chip("Stop", quiet = true) {
                graph.scope.launch { graph.elevated.stop() }
            }
            ElevatedWords.Button.START -> Chip("Start", quiet = false) {
                dev.niccc2007.filet.elevated.ElevatedSetup.startOrSetUp(context)
            }
            ElevatedWords.Button.SET_UP -> Chip("Set up", quiet = false) {
                dev.niccc2007.filet.elevated.ElevatedSetup.show()
            }
            ElevatedWords.Button.WATCH -> Chip("Set up", quiet = true) {
                dev.niccc2007.filet.elevated.ElevatedSetup.show()
            }
            ElevatedWords.Button.CANCEL -> Chip("Cancel", quiet = true) {
                (state as? dev.niccc2007.filet.elevated.Elevated.State.Starting)?.let { graph.elevated.cancel(it.route) }
            }
        }
    }
    }
}

@Composable
private fun Chip(label: String, quiet: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        label,
        fontSize = 11.sp,
        fontWeight = if (quiet) FontWeight.Normal else FontWeight.SemiBold,
        color = if (quiet) colors.fg2 else MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (quiet) colors.high else colors.accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    )
}
