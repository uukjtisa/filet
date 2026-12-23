package dev.niccc2007.filet.netcheck

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneKind
import dev.niccc2007.filet.nearby.NetHost
import dev.niccc2007.filet.netcheck.NetVerdict.Fix
import dev.niccc2007.filet.netcheck.NetVerdict.Level
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.tabs.DotState
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.NLead
import dev.niccc2007.filet.ui.tabs.NRow
import dev.niccc2007.filet.ui.tabs.Pill
import dev.niccc2007.filet.ui.tabs.PillTone
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.tabs.SmallBtn
import dev.niccc2007.filet.ui.tabs.TabButton
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.delay

/**
 * Network check: "is it Filet or the network?", answered for every Filet device on this network,
 * with a fix wherever an app is allowed to make one. Opened from Tools, and from every line in
 * Remotes and Nearby that says a device did not answer.
 *
 * The verdict card leads, each finding tagged with whose fault it is; below it what this phone
 * is doing, every device heard and whether it answers both ways, every saved remote, an address
 * to try by hand, and the three repairs that exist (discovery again, Wi-Fi settings, the report).
 * The measuring is [NetCheck]; the conclusions are [NetVerdict].
 */
@Composable
fun NetCheckScreen(vm: BrowserViewModel) {
    val context = LocalContext.current
    val colors = Filet.colors
    val scope = rememberCoroutineScope()
    val check = remember { NetCheck(context.applicationContext, vm, scope) }
    val report by check.report.collectAsState()
    val tried by check.tried.collectAsState()

    // The network is this page's subject, so it asks for it; nothing below listens without it
    // (Android 17's device picker, issue #38). Granted, it checks again at once.
    val net = dev.niccc2007.filet.nearby.rememberLocalNetwork(onGranted = { check.check() })
    // Holds both scans while open, so what is heard is heard now; refcounted with every other
    // caller, and released on the way out.
    DisposableEffect(net.allowed) {
        if (!net.allowed) return@DisposableEffect onDispose {}
        vm.davBeacon.startScan()
        vm.davBeacon.restartScan(forget = false)
        vm.nearby.startScan()
        onDispose {
            vm.davBeacon.stopScan()
            vm.nearby.stopScan()
        }
    }
    // A moment for the announcements to arrive before the first check reads what was heard.
    LaunchedEffect(Unit) {
        // give it a second before complaining
        delay(LISTEN_FIRST_MS)
        check.check()
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(report?.at) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val autoStart = dev.niccc2007.filet.perms.rememberAutoStartAsk(onDone = { check.check() })
    fun fix(f: NetVerdict.Finding) {
        when (f.fix) {
            Fix.NONE -> Unit
            Fix.USE_ADDRESS -> f.arg?.let(check::useAddress)
            Fix.OPEN_CLOSED_SETTING -> {
                dev.niccc2007.filet.settings.SettingsJump.request(dev.niccc2007.filet.nearby.IncomingStore.KEY_READY)
                vm.openPage(dev.niccc2007.filet.browser.Page(PaneKind.SETTINGS, "Settings"))
            }
            Fix.OPEN_BATTERY -> dev.niccc2007.filet.nearby.openBatterySettings(context)
            Fix.OPEN_AUTOSTART -> autoStart()
            Fix.GRANT_LOCAL_NETWORK -> net.ask()
            Fix.OPEN_WIFI -> openWifi(context)
        }
    }

    val cued = dev.niccc2007.filet.browser.rememberKeptListState("netcheck")
    LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
        item { TabHeader("Network check") { SmallBtn("Check again") { check.check() } } }

        val r = report
        item {
            Text(
                when {
                    r == null -> "Listening for Filet devices on this network…"
                    r.phone.ipv4 == null -> "Checked ${ago(now - r.at)}, with no network."
                    else -> "Checked ${ago(now - r.at)}, as ${r.phone.ipv4}."
                },
                fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp,
                modifier = Modifier.padding(start = 15.dp, end = 15.dp, bottom = 6.dp),
            )
        }

        if (r == null || r.running) item { Waiting(if (r == null) "Listening…" else "Checking each device and remote…") }

        if (r != null && !r.running) item { Verdict(r.findings, ::fix) }

        if (r != null) {
            item { SectionRow("This phone") }
            item { PhoneCard(NetCheck.phoneRows(r.phone)) }

            item { SectionRow("Heard on this network") }
            if (r.devices.isEmpty() && !r.running) {
                item { EmptyTab(FiletIcons.Wifi, "No Filet devices heard", "Open Filet on the other device, on this Wi-Fi") }
            }
            items(r.devices, key = { it.key }) { d -> DeviceRow(d) }

            item { SectionRow("Saved remotes") }
            if (r.remotes.isEmpty()) {
                item { EmptyTab(FiletIcons.Link, "No saved remotes", "Add one on the Remotes page") }
            }
            items(r.remotes, key = { it.id }) { s -> RemoteRow(s) }
        }

        item { SectionRow("Try an address") }
        item { TryAddress(tried, check::tryAddress) }

        item { SectionRow("Fix") }
        item {
            NRow(
                title = "Restart discovery",
                sub = "Announce again, listen again, take the network's multicast again",
                lead = NLead.Glyph(FiletIcons.Refresh),
                onClick = {
                    check.restartDiscovery()
                    check.check()
                },
            )
        }
        item {
            NRow(
                title = "Open Wi-Fi settings",
                sub = "Android doesn't let apps restart Wi-Fi; this is one tap from it",
                lead = NLead.Glyph(FiletIcons.Wifi),
                onClick = { openWifi(context) },
            )
        }
        item {
            NRow(
                title = "Copy the report",
                sub = "Every check above as text, to paste in an issue",
                lead = NLead.Glyph(FiletIcons.Copy),
                onClick = { vm.copyText(check.text(), "Report copied") },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** How long the page listens before its first check reads what was heard. */
private const val LISTEN_FIRST_MS = 2_500L

private fun ago(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 5 -> "just now"
        s < 60 -> "$s s ago"
        else -> "${s / 60} min ago"
    }
}

/** A wait is a progress row, never an empty state (FILET-STANDARD §7). */
@Composable
private fun Waiting(text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp, color = Filet.colors.accent)
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 11.5.sp, color = Filet.colors.fg2)
    }
}

/** A card in the list (FILET-STANDARD §5): raised, a 1 dp edge, 12 dp corners. */
@Composable
private fun ListCard(content: @Composable () -> Unit) {
    val colors = Filet.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(12.dp))
            .background(colors.raised)
            .padding(horizontal = 13.dp, vertical = 11.dp),
    ) { content() }
}

/** The headline, then each finding with whose fault it is and the one fix Filet can make. */
@Composable
private fun Verdict(findings: List<NetVerdict.Finding>, fix: (NetVerdict.Finding) -> Unit) {
    val colors = Filet.colors
    ListCard {
        Text(
            NetVerdict.headline(findings),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (findings.isEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Nothing answered to test against yet. Open Filet on another device here, then check again.",
                fontSize = 11.5.sp, color = colors.fg2, lineHeight = 16.sp,
            )
        }
        for (f in findings) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 1.dp)) {
                    Pill(
                        f.who.label,
                        when (f.level) {
                            Level.BAD -> PillTone.Bad
                            Level.WARN -> PillTone.Plain
                            Level.GOOD -> PillTone.Good
                        },
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(f.text, fontSize = 11.5.sp, color = colors.fg2, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            }
            if (f.fix != Fix.NONE) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TabButton(fixLabel(f), primary = true) { fix(f) }
                }
            }
        }
    }
}

/** The button's words; "Use 192.168.5.11" names the address it moves to. */
private fun fixLabel(f: NetVerdict.Finding): String = when (f.fix) {
    Fix.USE_ADDRESS -> f.arg?.substringAfter('\n', "")?.takeIf { it.isNotBlank() }?.let { "Use $it" } ?: f.fix.button
    else -> f.fix.button
}

@Composable
private fun PhoneCard(rows: List<Pair<String, String>>) {
    val colors = Filet.colors
    ListCard {
        rows.forEachIndexed { i, (k, v) ->
            if (i > 0) Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k, fontSize = 11.5.sp, color = colors.fg2, modifier = Modifier.weight(1f))
                Text(v, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun DeviceRow(d: NetCheck.Device) {
    val back = when (d.back) {
        true -> " · reaches this phone back"
        false -> " · can't reach this phone back"
        null -> ""
    }
    NRow(
        title = d.name,
        sub = "${d.kind.label} · ${NetHost.authority(d.host, d.port)}$back",
        lead = NLead.Dot(
            when {
                d.probe == null -> DotState.Idle
                !d.probe.ok -> DotState.Bad
                d.back == false -> DotState.Up
                else -> DotState.Ok
            },
        ),
        trailing = {
            when {
                d.probe == null -> Pill("Checking", PillTone.Running)
                !d.probe.ok -> Pill(d.probe.reason?.replaceFirstChar { it.uppercase() } ?: "No answer", PillTone.Bad)
                d.back == true -> Pill("Both ways ${d.probe.ms} ms", PillTone.Good)
                d.back == false -> Pill("One way ${d.probe.ms} ms", PillTone.Bad)
                else -> Pill("Answers ${d.probe.ms} ms", PillTone.Good)
            }
        },
    )
}

@Composable
private fun RemoteRow(s: NetCheck.Remote) {
    val sub = when (s.answered) {
        true -> "${s.protocol} · ${s.answeredAt}:${s.port}"
        false -> "Tried ${s.tried.joinToString(", ")}: ${s.reason ?: "no answer"}"
        null -> "${s.protocol} · ${s.tried.firstOrNull() ?: "no address"}"
    }
    NRow(
        title = s.label,
        sub = sub,
        lead = NLead.Dot(
            when (s.answered) {
                null -> DotState.Idle
                true -> DotState.Ok
                false -> DotState.Bad
            },
        ),
        trailing = {
            when {
                s.answered == null -> Pill("Checking", PillTone.Running)
                s.answered -> Pill("Answers", PillTone.Good)
                s.heardAt != null -> Pill("Stale", PillTone.Bad)
                else -> Pill("No answer", PillTone.Bad)
            }
        },
    )
}

@Composable
private fun TryAddress(tried: NetCheck.Tried?, onTry: (String) -> Unit) {
    val colors = Filet.colors
    var typed by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = 15.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                DlgField("", typed, { typed = it }, hint = "192.168.1.20:8321", tight = true)
            }
            Spacer(Modifier.width(8.dp))
            TabButton("Test", primary = true, enabled = typed.isNotBlank()) { onTry(typed) }
        }
        if (tried != null) {
            Spacer(Modifier.height(6.dp))
            val r = tried.result
            Text(
                when {
                    tried.bad -> tried.what.orEmpty()
                    r == null -> "Trying ${tried.typed.trim()}…"
                    r.ok -> "Answers in ${r.ms} ms" + (tried.what?.let { ": $it." } ?: ". Not a Filet device, or one too old to say.")
                    else -> "Nothing answered (${r.reason ?: "no answer"})."
                },
                fontSize = 11.sp, lineHeight = 15.sp,
                color = if (tried.bad || r?.ok == false) colors.warn else colors.fg2,
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** Android's Wi-Fi panel where there is one (10 and later), else the Wi-Fi settings page. */
private fun openWifi(context: Context) {
    val panel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Intent(Settings.Panel.ACTION_WIFI) else null
    val page = Intent(Settings.ACTION_WIFI_SETTINGS)
    for (i in listOfNotNull(panel, page)) {
        if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}
