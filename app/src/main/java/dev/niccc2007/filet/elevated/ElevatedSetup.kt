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
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgStep
import dev.niccc2007.filet.ui.dialogs.DlgSteps
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Elevated access's Set up (mock P3): the one route this phone has, as steps that tick themselves
 * when Filet is come back to. Shown from Settings › Permissions, the introduction's permissions
 * page, a "Needs elevated access" note and the stopped-at-restart notice, all through [show].
 */
object ElevatedSetup {
    private val _shown = MutableStateFlow(false)
    val shown: StateFlow<Boolean> = _shown.asStateFlow()

    fun show() {
        _shown.value = true
    }

    fun hide() {
        _shown.value = false
    }

    /** Where Filet Desktop is got from, for the PC route's first step. */
    const val DESKTOP_PAGE = "uukjtisa.github.io/filet/pc"
    const val KEY_PC = "elevated.pc"

    /**
     * Start now when the phone can by itself, else open Set up. The Settings row's Start and the
     * point-of-need's action both come here.
     */
    fun startOrSetUp(context: Context) {
        val graph = runCatching { FiletApp.graphOf(context.applicationContext) }.getOrNull() ?: return
        graph.scope.launch(Dispatchers.IO) {
            val route = graph.elevated.route()
            val ready = when (route) {
                Elevated.Route.ROOT -> true
                Elevated.Route.WIRELESS -> graph.elevated.wireless.paired() && DevOptions.on(context)
                Elevated.Route.DESKTOP -> false
            }
            if (ready) graph.elevated.start(route) else show()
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
    val route by produceState<Elevated.Route?>(null) { value = withContext(Dispatchers.IO) { elevated.route() } }
    val facts by produceState(Facts(), looked) { value = withContext(Dispatchers.IO) { Facts.read(context, graph) } }
    val maker = remember { DevOptions.makerOf(Build.MANUFACTURER, Build.BRAND) }
    var pcHad by remember { mutableStateOf(graph.prefs.getString(ElevatedSetup.KEY_PC) == "1") }
    // Filet Desktop heard on this network ticks its step by itself; "I have it" stays for a PC
    // that is on another network or where multicast doesn't pass.
    val pcSeen = rememberPcSeen(context, active = route == Elevated.Route.DESKTOP && state !is Elevated.State.On)
    LaunchedEffect(pcSeen) {
        if (pcSeen != null && !pcHad) {
            graph.prefs.putString(ElevatedSetup.KEY_PC, "1")
            pcHad = true
        }
    }

    fun open(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    fun start(r: Elevated.Route) {
        graph.scope.launch { elevated.start(r) }
    }

    Dlg(onDismiss = onDismiss) {
        val on = state as? Elevated.State.On
        if (on != null) {
            val at = on.since.takeIf { it > 0 }?.let { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it)) }
            DlgHeader(FiletIcons.Shield, "Elevated access is on", sub = listOfNotNull(startedWords(on.source), at).joinToString(" · "), onClose = onDismiss)
            DlgBody {
                DlgSteps(
                    listOf(
                        when (on.source) {
                            ElevatedStart.Source.USB -> DlgStep("You can unplug the phone", done = true, found = "It keeps running until the phone restarts or you press Stop.")
                            ElevatedStart.Source.WIRELESS -> DlgStep("Wireless debugging is off again", done = true, found = "It starts again by itself after a restart, on Wi-Fi.")
                            ElevatedStart.Source.ROOT -> DlgStep("Running with root", done = true, found = "It keeps running until the phone restarts or you press Stop.")
                        },
                    ),
                )
            }
            DlgFooter {
                DlgSpacer()
                DlgBtn("Done", BtnKind.PRIMARY) { onDismiss() }
            }
            return@Dlg
        }
        val r = route
        DlgHeader(
            FiletIcons.Shield,
            "Elevated access",
            sub = when (r) {
                Elevated.Route.DESKTOP -> "Started from your PC, over USB"
                Elevated.Route.WIRELESS -> "Started on this phone, over Wi-Fi"
                Elevated.Route.ROOT -> "Started with root"
                null -> null
            },
            onClose = onDismiss,
        )
        DlgBody {
            problem?.let {
                DlgWarn(it)
                Spacer(Modifier.height(6.dp))
            }
            val starting = state as? Elevated.State.Starting
            val devStep = DlgStep(
                "Turn on Developer options",
                done = facts.devOptions,
                say = listOf(DevOptions.howToTurnOn(maker), "Enter your screen lock if it asks, then come back here."),
                button = if (maker == DevOptions.Maker.OPPO) "Open About device" else "Open About phone",
                onButton = { open(DevOptions.aboutPhone()) },
            )
            when (r) {
                null -> Unit
                Elevated.Route.ROOT -> DlgSteps(
                    listOf(
                        DlgStep(
                            "Allow Filet root",
                            done = false,
                            say = listOf("Your root app asks once. Tap *Grant*."),
                            button = if (starting == null) "Start" else null,
                            onButton = { start(Elevated.Route.ROOT) },
                            waiting = starting?.step?.let { "$it…" },
                        ),
                    ),
                )
                Elevated.Route.WIRELESS -> {
                    val paired = facts.paired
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
                            if (paired) DlgStep(
                                "Start",
                                done = false,
                                say = listOf("Filet turns Wireless debugging on, starts, and turns it off again."),
                                button = if (starting == null) "Start" else null,
                                onButton = { start(Elevated.Route.WIRELESS) },
                                waiting = starting?.step?.let { "$it…" },
                            ) else DlgStep(
                                "Pair with Wireless debugging",
                                done = false,
                                say = listOf("Tap *Wireless debugging*, turn it on, then tap *Pair device with pairing code*. Type the code into Filet's notification."),
                                button = if (starting == null) "Open Wireless debugging" else null,
                                onButton = {
                                    start(Elevated.Route.WIRELESS)
                                    open(DevOptions.developerOptions(DevOptions.WIRELESS_KEY))
                                },
                                waiting = starting?.step?.let { "$it…" },
                            ),
                        ),
                    )
                    DlgCaption("Once paired, it starts again by itself after a restart, and turns Wireless debugging off each time.")
                }
                Elevated.Route.DESKTOP -> {
                    val plugStep = DlgStep(
                        "Plug this phone into the PC",
                        done = false,
                        say = listOfNotNull(
                            "If it asks “Allow USB debugging?”, tap *Allow*. Then press *Start elevated access* in Filet Desktop.",
                            "If it asks how to use USB, pick *Transfer files*.".takeIf { maker == DevOptions.Maker.HUAWEI },
                        ),
                        waiting = "Waiting for Filet Desktop…",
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
            DlgBtn("Close", fill = false) { onDismiss() }
        }
    }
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
) {
    companion object {
        fun read(context: Context, graph: dev.niccc2007.filet.FiletGraph) = Facts(
            devOptions = DevOptions.on(context),
            usbDebugging = DevOptions.usbDebugging(context),
            wifi = ElevatedBoot.onWifi(context),
            paired = graph.elevated.wireless.paired(),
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
        val started = runCatching { nsd.discoverServices(DavDiscovery.PC_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.isSuccess
        onDispose { if (started) runCatching { nsd.stopServiceDiscovery(listener) } }
    }
    return seen
}
