package dev.niccc2007.filet.elevated

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.runtime.LaunchedEffect
import dev.niccc2007.filet.webdav.DavDiscovery
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgCopyBox
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgStep
import dev.niccc2007.filet.ui.dialogs.DlgSteps
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.SegMark
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Elevated access's Set up (mock filet-elevated-start-mock P1): a tab for each way this phone has
 * (root, Wi-Fi, the PC), each with its own steps that tick themselves when Filet is come back to
 * and its own progress, so Wi-Fi and the PC run at once. Shown from Settings › Permissions, a
 * "Needs elevated access" note, the closed folder's note and the stopped notices, all through [show].
 */
object ElevatedSetup {
    private val _shown = MutableStateFlow(false)
    val shown: StateFlow<Boolean> = _shown.asStateFlow()

    /** The tab asked for by whoever opened it, else null for the one last used. */
    private val _tab = MutableStateFlow<Elevated.Route?>(null)
    val tab: StateFlow<Elevated.Route?> = _tab.asStateFlow()

    fun show(tab: Elevated.Route? = null) {
        _tab.value = tab
        _shown.value = true
    }

    fun hide() {
        _shown.value = false
    }

    /** Where Filet Desktop is got from, for the PC route's first step. */
    const val DESKTOP_PAGE = "uukjtisa.github.io/filet/pc"
    const val KEY_PC = "elevated.pc"
    const val KEY_TAB = "elevated.tab"

    /**
     * Start now when the phone can by itself, else open Set up. The Settings row's Start and the
     * point-of-need's action both come here.
     */
    fun startOrSetUp(context: Context) {
        val graph = runCatching { FiletApp.graphOf(context.applicationContext) }.getOrNull() ?: return
        graph.scope.launch(Dispatchers.IO) {
            val e = graph.elevated
            val ways = e.ways()
            val wifiReady = Elevated.Route.WIRELESS in ways && DevOptions.on(context) &&
                (if (e.pairsOnScreen()) e.wireless.paired() else e.wireless.selfPaired())
            when {
                Elevated.Route.ROOT in ways -> e.begin(Elevated.Route.ROOT)
                wifiReady -> e.begin(Elevated.Route.WIRELESS)
                else -> show()
            }
        }
    }
}

/** Draws Set up while it is asked for. One host, at the top of the activity. */
@Composable
fun ElevatedSetupHost() {
    val shown by ElevatedSetup.shown.collectAsState()
    if (shown) ElevatedSetupDialog(onDismiss = { ElevatedSetup.hide() })
}

@Composable
private fun ElevatedSetupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { FiletApp.graphOf(context.applicationContext) }
    val elevated = graph.elevated
    val state by elevated.state.collectAsState()
    val problem by elevated.problem.collectAsState()
    val wifi by elevated.wifi.collectAsState()
    val pcWaiting by elevated.pcWaiting.collectAsState()
    val asked by ElevatedSetup.tab.collectAsState()
    // Read again whenever Filet is come back to, which is what ticks a step done elsewhere.
    var looked by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                looked++
                graph.scope.launch { elevated.refresh() }
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    val ways by produceState<List<Elevated.Route>?>(null) { value = withContext(Dispatchers.IO) { elevated.ways() } }
    // Read again when the person says this phone has Wireless debugging after all.
    var toldScreen by remember { mutableStateOf(elevated.wireless.toldScreen()) }
    val onScreen by produceState<Boolean?>(null, toldScreen) { value = withContext(Dispatchers.IO) { elevated.pairsOnScreen() } }
    var notice by remember { mutableStateOf(elevated.wireless.noticeOn()) }
    var code by remember { mutableStateOf("") }
    // Read again after a Wi-Fi try ends too: a start from the PC can pair this Wi-Fi meanwhile.
    val facts by produceState(Facts(), looked, wifi, state) { value = withContext(Dispatchers.IO) { Facts.read(context, graph) } }
    val maker = remember { DevOptions.makerOf(Build.MANUFACTURER, Build.BRAND) }
    var pcHad by remember { mutableStateOf(graph.prefs.getString(ElevatedSetup.KEY_PC) == "1") }
    // Filet Desktop heard on this network ticks its step by itself; "I have it" stays for a PC
    // that is on another network or where multicast doesn't pass.
    val pcSeen = rememberPcSeen(context, active = state !is Elevated.State.On)
    LaunchedEffect(pcSeen) {
        if (pcSeen != null && !pcHad) {
            graph.prefs.putString(ElevatedSetup.KEY_PC, "1")
            pcHad = true
        }
    }
    var tab by remember { mutableStateOf<Elevated.Route?>(null) }
    LaunchedEffect(ways, onScreen, asked) {
        val w = ways ?: return@LaunchedEffect
        val o = onScreen ?: return@LaunchedEffect
        val last = asked ?: graph.prefs.getString(ElevatedSetup.KEY_TAB)?.let { name -> Elevated.Route.entries.firstOrNull { it.name == name } }
        tab = ElevatedRoute.firstTab(w, last, o, facts.selfPaired)
    }
    fun pick(route: Elevated.Route) {
        tab = route
        graph.prefs.putString(ElevatedSetup.KEY_TAB, route.name)
    }

    // The PC's wait runs whenever its steps are done, whichever tab shows, until Cancel or Close.
    var pcCancelled by remember { mutableStateOf(false) }
    val pcReady = (pcHad || pcSeen != null) && facts.devOptions && facts.usbDebugging
    LaunchedEffect(pcReady, pcCancelled, state is Elevated.State.On) {
        if (pcReady && !pcCancelled && state !is Elevated.State.On && Elevated.Route.DESKTOP in (ways ?: emptyList())) {
            elevated.begin(Elevated.Route.DESKTOP)
        }
    }
    val close = {
        elevated.cancel(Elevated.Route.DESKTOP)
        onDismiss()
    }
    // Ended with the sheet however it goes (an activity torn down never calls Close), or the row
    // would sit on "Starting…".
    DisposableEffect(Unit) { onDispose { elevated.cancel(Elevated.Route.DESKTOP) } }

    fun open(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    Dlg(onDismiss = close, elevated = true) {
        val on = state as? Elevated.State.On
        if (on != null) {
            val at = on.since.takeIf { it > 0 }?.let { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it)) }
            DlgHeader(FiletIcons.Shield, "Elevated access is on", sub = listOfNotNull(startedWords(on.source), at).joinToString(" · "), onClose = close, tagged = false)
            DlgBody {
                DlgSteps(
                    listOf(
                        when (on.source) {
                            ElevatedStart.Source.USB -> DlgStep("You can unplug the phone", done = true, found = "It keeps running until the phone restarts or you press Stop.")
                            ElevatedStart.Source.WIRELESS -> if (elevated.keepsWirelessDebugging()) {
                                DlgStep("Wireless debugging stays on", done = true, found = "On this phone, turning it off stops elevated access.")
                            } else {
                                DlgStep("Wireless debugging is off again", done = true, found = "It starts again by itself after a restart or an unplug, on Wi-Fi.")
                            }
                            ElevatedStart.Source.ROOT -> DlgStep("Running with root", done = true, found = "It keeps running until the phone restarts or you press Stop.")
                        },
                    ),
                )
            }
            DlgFooter {
                DlgSpacer()
                DlgBtn("Done", BtnKind.PRIMARY) { close() }
            }
            return@Dlg
        }
        val t = tab
        DlgHeader(
            FiletIcons.Shield,
            "Elevated access",
            sub = when (t) {
                Elevated.Route.DESKTOP -> "Started from your PC, over USB"
                Elevated.Route.WIRELESS -> "Started on this phone, over Wi-Fi"
                Elevated.Route.ROOT -> "Started with root"
                null -> null
            },
            onClose = close,
            tagged = false,
        )
        DlgBody {
            val starting = state as? Elevated.State.Starting
            val running = wifi as? Elevated.Try.Running
            val failed = (wifi as? Elevated.Try.Failed)?.takeIf { running == null }
            val w = ways
            if (w != null && w.size > 1 && t != null) {
                DlgSegments(
                    options = w.map { tabLabel(it) },
                    selected = w.indexOf(t),
                    marks = w.map { route ->
                        when (route) {
                            Elevated.Route.ROOT -> SegMark.RUNNING.takeIf { starting?.route == Elevated.Route.ROOT }
                            Elevated.Route.WIRELESS -> when {
                                running != null -> SegMark.RUNNING
                                failed != null -> SegMark.FAILED
                                else -> null
                            }
                            Elevated.Route.DESKTOP -> SegMark.WAITING.takeIf { pcWaiting }
                        }
                    },
                ) { i -> pick(w[i]) }
                Spacer(Modifier.height(10.dp))
            }
            val devStep = DlgStep(
                "Turn on Developer options",
                done = facts.devOptions,
                say = listOf(DevOptions.howToTurnOn(maker), "Enter your screen lock if it asks, then come back here."),
                button = if (maker == DevOptions.Maker.OPPO) "Open About device" else "Open About phone",
                onButton = { open(DevOptions.aboutPhone()) },
            )
            when (t) {
                null -> Unit
                Elevated.Route.ROOT -> {
                    problem?.takeIf { starting == null && it.startsWith("Root") }?.let {
                        DlgWarn(it)
                        Spacer(Modifier.height(6.dp))
                    }
                    DlgSteps(
                        listOf(
                            DlgStep(
                                "Allow Filet root",
                                done = false,
                                say = listOf("Your root app asks once. Tap *Grant*."),
                                button = if (starting?.route != Elevated.Route.ROOT) "Start" else null,
                                onButton = { elevated.begin(Elevated.Route.ROOT) },
                                waiting = starting?.takeIf { it.route == Elevated.Route.ROOT }?.step?.let { "$it…" },
                            ),
                        ),
                    )
                }
                Elevated.Route.WIRELESS -> {
                    val screen = onScreen != false
                    // A start that found this Wi-Fi not set up shows its pairing as not done here.
                    val notHere = failed?.why?.startsWith("This Wi-Fi isn't set up") == true
                    val pairedHere = if (screen) facts.paired else facts.selfPaired && !notHere
                    // The one wait line, on whichever of Pair and Start is the current step.
                    val waiting = running?.step?.let { "$it…" } ?: failed?.let { ElevatedWords.short(it.why) }
                    val waitAction = when {
                        running != null -> "Cancel"
                        failed != null && !notHere -> "Retry"
                        else -> null
                    }
                    val onWaitAction = { if (running != null) elevated.cancel(Elevated.Route.WIRELESS) else elevated.begin(Elevated.Route.WIRELESS) }
                    DlgSteps(
                        listOf(
                            devStep,
                            DlgStep(
                                "Wi-Fi",
                                done = facts.wifi,
                                found = "Connected",
                                say = listOf("Join a Wi-Fi network. Android runs Wireless debugging only on Wi-Fi, not on mobile data or this phone's own hotspot."),
                                button = "Open Wi-Fi",
                                onButton = { open(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) },
                            ),
                            if (screen) {
                                val asks = WirelessStart.asksCode(running?.step)
                                DlgStep(
                                    if (pairedHere) "Paired with Wireless debugging" else "Pair with Wireless debugging",
                                    done = pairedHere,
                                    say = listOf(
                                        "Tap *Wireless debugging*, turn it on, then tap *Pair device with pairing code*. " +
                                            if (notice) "Type its code here or into Filet's notification."
                                            else "Type its code here, with Settings and Filet side by side so the code stays open.",
                                    ),
                                    extra = {
                                        DlgTick(on = notice, label = "Code in a notification") {
                                            notice = !notice
                                            elevated.wireless.setNotice(notice)
                                        }
                                    },
                                    under = if (!asks) null else {
                                        {
                                            PairCode(code, onCode = { code = it }) {
                                                elevated.wireless.codeFromSetup(code)
                                                code = ""
                                            }
                                        }
                                    },
                                    aside = "No Wireless debugging? Use the PC tab",
                                    onAside = {
                                        if (toldScreen) {
                                            elevated.wireless.tellScreen(false)
                                            toldScreen = false
                                        }
                                        pick(Elevated.Route.DESKTOP)
                                    },
                                    button = if (running == null && failed == null) "Open Wireless debugging" else null,
                                    onButton = {
                                        elevated.begin(Elevated.Route.WIRELESS)
                                        open(DevOptions.developerOptions(DevOptions.WIRELESS_KEY))
                                    },
                                    waiting = waiting,
                                    waitAction = waitAction,
                                    onWaitAction = onWaitAction,
                                    waitFailed = failed != null,
                                )
                            } else {
                                DlgStep(
                                    if (pairedHere) "Paired" else "Pair this Wi-Fi",
                                    done = pairedHere,
                                    found = "On this Wi-Fi",
                                    say = listOf("This phone has no pairing screen, so one start from your PC pairs the Wi-Fi it is on. After that, Wi-Fi starts it with no PC."),
                                    // Not on a phone Filet has paired by itself: that already says there is no screen.
                                    extra = if (facts.selfPaired) null else {
                                        {
                                            StepLink("It has Wireless debugging") {
                                                elevated.wireless.tellScreen(true)
                                                toldScreen = true
                                            }
                                        }
                                    },
                                    aside = "Open the PC tab",
                                    onAside = { pick(Elevated.Route.DESKTOP) },
                                )
                            },
                            DlgStep(
                                "Start",
                                done = false,
                                say = listOf(
                                    if (elevated.keepsWirelessDebugging()) "Filet turns Wireless debugging on and starts. On this phone it stays on while elevated access runs."
                                    else "Filet turns Wireless debugging on, starts, and turns it off again.",
                                ),
                                button = if (running == null && failed == null) "Start" else null,
                                onButton = { elevated.begin(Elevated.Route.WIRELESS) },
                                waiting = waiting,
                                waitAction = waitAction ?: "Retry".takeIf { failed != null },
                                onWaitAction = onWaitAction,
                                waitFailed = failed != null,
                            ),
                        ),
                    )
                    DlgCaption(
                        if (elevated.keepsWirelessDebugging()) "Once paired, it starts again by itself after a restart."
                        else "Once paired, it starts again by itself after a restart, and turns Wireless debugging off each time.",
                    )
                }
                Elevated.Route.DESKTOP -> {
                    val plugStep = DlgStep(
                        "Plug this phone into the PC",
                        done = false,
                        say = listOfNotNull(
                            "If it asks “Allow USB debugging?”, tap *Allow*. Then press *Start elevated access* in Filet Desktop.",
                            "If it asks how to use USB, pick *Transfer files*.".takeIf { maker == DevOptions.Maker.HUAWEI },
                        ),
                        waiting = "Waiting for Filet Desktop…".takeIf { pcWaiting },
                        waitAction = "Cancel",
                        onWaitAction = {
                            pcCancelled = true
                            elevated.cancel(Elevated.Route.DESKTOP)
                        },
                        button = "Wait for Filet Desktop".takeIf { !pcWaiting },
                        onButton = {
                            pcCancelled = false
                            elevated.begin(Elevated.Route.DESKTOP)
                        },
                    )
                    DlgSteps(
                        listOf(
                            DlgStep(
                                "Get Filet Desktop on your PC",
                                done = pcHad || pcSeen != null,
                                found = pcSeen?.let { "Seen on this network: $it" } ?: "On your PC",
                                say = listOf("Open this page on your PC:"),
                                extra = {
                                    DlgCopyBox(ElevatedSetup.DESKTOP_PAGE) {
                                        context.getSystemService(ClipboardManager::class.java)
                                            ?.setPrimaryClip(ClipData.newPlainText("Filet Desktop", "https://" + ElevatedSetup.DESKTOP_PAGE))
                                    }
                                },
                                aside = "I have it",
                                onAside = {
                                    graph.prefs.putString(ElevatedSetup.KEY_PC, "1")
                                    pcHad = true
                                },
                            ),
                            devStep,
                            DlgStep(
                                "Turn on USB debugging",
                                done = facts.usbDebugging,
                                say = listOf("Turn on *USB debugging* and tap OK, then come back here."),
                                button = "Open USB debugging",
                                onButton = { open(DevOptions.developerOptions(DevOptions.USB_KEY)) },
                            ),
                            plugStep,
                        ),
                    )
                }
            }
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Close", fill = false) { close() }
        }
    }
}

private fun tabLabel(route: Elevated.Route) = when (route) {
    Elevated.Route.ROOT -> "Root"
    Elevated.Route.WIRELESS -> "Wi-Fi"
    Elevated.Route.DESKTOP -> "PC"
}

private fun startedWords(source: ElevatedStart.Source) = when (source) {
    ElevatedStart.Source.USB -> "Started by Filet Desktop"
    ElevatedStart.Source.WIRELESS -> "Started over Wireless debugging"
    ElevatedStart.Source.ROOT -> "Started with root"
}

/** What Set up's steps tick on, read when it opens and each time Filet is come back to. */
private data class Facts(
    val devOptions: Boolean = false,
    val usbDebugging: Boolean = false,
    val wifi: Boolean = false,
    val paired: Boolean = false,
    val selfPaired: Boolean = false,
) {
    companion object {
        fun read(context: Context, graph: dev.niccc2007.filet.FiletGraph) = Facts(
            devOptions = DevOptions.on(context),
            usbDebugging = DevOptions.usbDebugging(context),
            wifi = ElevatedBoot.onWifi(context),
            paired = graph.elevated.wireless.paired(),
            selfPaired = graph.elevated.wireless.selfPaired(),
        )
    }
}

/**
 * The name of a Filet Desktop heard on this network ([DavDiscovery.PC_TYPE]) while [active], else
 * null. Listens only while Set up shows the PC's route; one record is enough.
 */
@Composable
private fun rememberPcSeen(context: Context, active: Boolean): String? {
    var seen by remember { mutableStateOf<String?>(null) }
    DisposableEffect(active) {
        val nsd = context.getSystemService(NsdManager::class.java)
        if (!active || nsd == null) return@DisposableEffect onDispose {}
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                seen = info.serviceName
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        // shout on the wifi and see who answers
        val started = runCatching { nsd.discoverServices(DavDiscovery.PC_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess
        onDispose { if (started) runCatching { nsd.stopServiceDiscovery(listener) } }
    }
    return seen
}

/** The pairing code box and its Pair button, under the step's wait line (mock filet-elevated-start-mock). */
@Composable
private fun PairCode(code: String, onCode: (String) -> Unit, onPair: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f)) {
            DlgField("Pairing code", code, { onCode(it.filter(Char::isDigit).take(6)) }, numeric = true, tight = true)
        }
        Spacer(Modifier.width(8.dp))
        DlgBtn("Pair", BtnKind.PRIMARY, enabled = code.length == 6, fill = false, onClick = onPair)
    }
}

/** A step's second way, as a link: the accent's words, no box. */
@Composable
private fun StepLink(text: String, onClick: () -> Unit) {
    androidx.compose.material3.Text(
        text,
        fontSize = 12.sp,
        color = Filet.colors.accent,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
    )
}
