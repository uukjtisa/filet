package dev.niccc2007.filet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import dev.niccc2007.filet.desktop.ui.ResizeFrame
import dev.niccc2007.filet.desktop.ui.TitleBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.niccc2007.filet.desktop.mount.LinuxMounts
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Mounters
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.ProbeResult
import dev.niccc2007.filet.desktop.ui.FiletWindow
import dev.niccc2007.filet.desktop.ui.MountController
import dev.niccc2007.filet.desktop.ui.TrayCard
import dev.niccc2007.filet.desktop.ui.TrayWords
import dev.niccc2007.filet.desktop.ui.startsInTray
import dev.niccc2007.filet.desktop.update.Updater
import kotlin.system.exitProcess

/**
 * Entry point, named by `mainClass` in the build.
 *
 * `application {}` runs its composition on Swing's event thread - it is `awaitApplication` inside
 * `Dispatchers.Swing` - which is the thread Compose Desktop must draw on, and why the build carries
 * `kotlinx-coroutines-swing`: `Dispatchers.Main` here IS that thread.
 *
 * Two non-window modes, both for running without a screen:
 *  - `--headless`: sharing only, owned by [HostMain].
 *  - `--mounts`, `--mount <url> [label]`, `--unmount <where>`: the exact mount path the window
 *    uses, driven from a terminal. Peer discovery hides this machine's own share from itself, so
 *    this is the way to prove mounting against a share served on the same PC.
 */
/**
 * Whether this launch starts sharing: when the last run was sharing and nobody pressed Stop, or
 * when the updater reopens the app with `--share` after installing. Pure.
 *
 * Decision: resume rather than wait for Start. "Start with this computer" exists so a phone can
 * reach the PC after a reboot, and a tool that opens at login with sharing off does not do that.
 */
internal fun sharesAtLaunch(args: Array<String>, wasSharing: Boolean): Boolean = wasSharing || "--share" in args

fun main(args: Array<String>) {
    StartRecord.mainAt = java.time.Instant.now()
    if ("--headless" in args) exitProcess(HostMain.run(args))
    mountCommand(args)?.let { exitProcess(it) }

    // One copy per user (SingleInstance): a start that finds one running asks it to come forward and
    // ends here. A start with the computer asks nothing.
    val instance = SingleInstance.claim(
        ConfigStore.defaultFile().parent.toFile(),
        if (Autostart.FLAG in args) null else SingleInstance.Ask.SHOW,
    ) ?: exitProcess(0)

    val mdns = Mdns()
    val host = HostService(mdns = mdns)
    val watch = PeerWatch(mdns, host.deviceId)
    val presence = PresenceBeacon(mdns, host.name, host.deviceId)
    val mounter = Mounters.forThisOs()
    val sharing = sharesAtLaunch(args, host.wasSharing)
    // Beside the window, not ahead of it: mDNS, the server and the login entry took ~0.5 s before the
    // first frame (measured from a class-load log), and none of them draws anything.
    Thread({
        watch.start()
        presence.start()
        // An install that moved leaves a login entry pointing at the old path; point it here.
        runCatching { Autostart.repair() }
        if (sharing) host.start()?.let { System.err.println(it) }
    }, "filet-start").apply { isDaemon = true; start() }
    // Put in tray, and a start with this computer that opens in it (hub 353c355bbd4a42f1). Where
    // the system has no tray, neither is offered and a start with this computer opens minimised.
    val traySupported = androidx.compose.ui.window.isTraySupported
    val inTray = startsInTray(args, host.trayAtStart, traySupported)

    // The one way out, run once: after the application ends, or by the backstop below when it can't.
    val finishing = java.util.concurrent.atomic.AtomicBoolean(false)
    fun finish() {
        if (!finishing.compareAndSet(false, true)) return
        // First, with more time than the rest: an edit on one of the tool's own drives is sent now or kept here.
        Thread({ runCatching { mounter.close() } }, "filet-drives").apply { isDaemon = true; start(); join(20_000) }
        shutdown({ host.close() }, { watch.stop() }, { presence.stop() }, { mdns.close() })
        instance.close()
        exitProcess(0)
    }
    // The process outlives the window by the shutdown below, so the application must not end it.
    application(exitProcessOnExit = false) {
        // Every way to quit ends here. The application returns only once every coroutine of the window has
        // ended, and one that waits in a read ignoring cancellation would leave a process with no window,
        // holding the drives and the one-copy lock, so every later start found it and quit. The way out runs
        // a few seconds later anyway.
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { Thread({ Thread.sleep(8_000); finish() }, "filet-exit").apply { isDaemon = true; start() } }
        }
        val state = rememberWindowState(
            size = fitted(DpSize(1100.dp, 860.dp)),
            position = WindowPosition(Alignment.Center),
            isMinimized = Autostart.FLAG in args && !inTray,
        )
        // The window is hidden, not closed, while in the tray: its state and the mounts live on.
        var shown by remember { mutableStateOf(!inTray) }
        // The card that says where the tool went: at a start in the tray, and when it is put there.
        var card by remember { mutableStateOf(inTray) }
        // A second start found this one running: the window comes forward and the card says why.
        var already by remember { mutableStateOf(false) }
        // Bumped to bring a window that is already shown in front of the others.
        var front by remember { mutableStateOf(0) }
        val open = {
            card = false
            shown = true
            state.isMinimized = false
        }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            for (ask in instance.asks) when (ask) {
                SingleInstance.Ask.SHOW -> { open(); already = true; front++ }
                SingleInstance.Ask.QUIT -> exitApplication()
            }
        }
        // The class archive, once per build, when the start is long over (CdsArchive). Here and not
        // after the first frame: a start in the tray draws no frame until the window is opened.
        androidx.compose.runtime.LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(30_000)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CdsArchive.ensure()?.let { System.err.println("class archive: $it") }
            }
        }
        val scope = rememberCoroutineScope()
        val mounts = remember {
            MountController(mounter, watch.peers, scope, loadPhones = { host.phones }, savePhones = host::savePhones, selfId = host.deviceId).also { it.start() }
        }
        // The host picks its address from the subnet a discovered peer is on, so it has to hear
        // every change to the peer list - without this it has nothing to choose with.
        androidx.compose.runtime.LaunchedEffect(Unit) { watch.peers.collect { host.notePeers(it) } }
        val updater = remember { Updater(scope).also { it.noteArgs(args) } }
        // Phones on USB, for Elevated access: the bundled adb, or one already running here.
        val plugged = remember {
            dev.niccc2007.filet.desktop.usb.PluggedController(
                scope,
                dev.niccc2007.filet.desktop.usb.AdbHost(dev.niccc2007.filet.desktop.usb.AdbHost.bundledHere()),
                autoStart = { host.elevatedAuto },
                setAutoStart = host::setElevatedAuto,
            ).also { it.start() }
        }
        // A first look shortly after opening, then twice a day for a window left open for days.
        androidx.compose.runtime.LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(8_000)
            while (true) {
                updater.check(manual = false)
                kotlinx.coroutines.delay(12 * 60 * 60 * 1000L)
            }
        }
        if (traySupported) {
            val running by host.running.collectAsState()
            val shares by host.shares.collectAsState()
            val address by host.address.collectAsState()
            Tray(
                icon = androidx.compose.ui.res.painterResource("filet.png"),
                tooltip = "Filet Desktop Network Tool",
                onAction = open,
                menu = {
                    Item(TrayWords.status(running, shares.size, address?.let(TrayWords::hostPort)), enabled = false, onClick = {})
                    Item("Open Filet Desktop", onClick = open)
                    Item(if (running) "Stop sharing" else "Start sharing", enabled = running || shares.isNotEmpty()) {
                        if (running) host.stop() else host.start()?.let { System.err.println(it) }
                    }
                    Separator()
                    // The only way out while the window is hidden.
                    Item("Quit", onClick = ::exitApplication)
                },
            )
        }
        if (card) TrayCard(host, onOpen = open, onGone = { card = false })
        if (already) TrayCard(host, onOpen = open, onGone = { already = false }, already = true)
        // Closing asks, every time: turn the tool off, or send it to the tray. With no tray on this
        // system there is nothing to send it to, so closing turns it off as it always did.
        var askClose by remember { mutableStateOf(false) }
        var settings by remember { mutableStateOf(false) }
        val close = { if (traySupported) askClose = true else exitApplication() }
        Window(
            // The window goes at once. Stopping the server and the goodbyes happen after it, below.
            onCloseRequest = close,
            visible = shown,
            title = "Filet Desktop Network Tool",
            // Its own dark header bar (TitleBar) in place of the system's white one.
            undecorated = true,
            // The phone's folder mark, so the window and the taskbar say Filet rather than Java.
            // Rasterised from desktop/icons/filet.svg by make_icons.py there.
            icon = androidx.compose.ui.res.painterResource("filet.png"),
            state = state,
        ) {
            // Small enough for a half-screen window; below the two-column width the window stacks.
            androidx.compose.runtime.LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(640, 480) }
            // After the first frame: how long that took and how this PC draws (StartRecord).
            androidx.compose.runtime.LaunchedEffect(Unit) {
                androidx.compose.runtime.withFrameNanos { }
                val api = window.renderApi.name
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { StartRecord.write(api) }
            }
            // Brought back from the tray: in front, not behind whatever was opened meanwhile.
            androidx.compose.runtime.LaunchedEffect(shown, front) {
                if (shown) {
                    window.toFront()
                    window.requestFocus()
                }
            }
            val toTray: (() -> Unit)? = if (traySupported) ({ shown = false; card = true }) else null
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize()) {
                    TitleBar(state, "Filet Desktop Network Tool", onClose = close, onSettings = { settings = true }, onTray = toTray)
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) {
                        FiletWindow(
                            host, watch.peers, mounts, rescan = { watch.rescan(); plugged.refresh() },
                            updater = updater,
                            install = { offer -> updater.install(offer, share = host.running.value, quit = ::exitApplication) },
                            uninstall = { data -> updater.uninstall(data, quit = ::exitApplication) },
                            toTray = toTray,
                            askClose = askClose,
                            settings = settings,
                            onSettingsDone = { settings = false },
                            plugged = plugged,
                            onCloseAnswer = { off ->
                                askClose = false
                                when (off) {
                                    true -> exitApplication()
                                    false -> toTray?.invoke()
                                    null -> Unit
                                }
                            },
                        )
                    }
                }
                ResizeFrame(state)
            }
        }
    }
    finish()
}

/**
 * Closing, after the window is gone: goodbye packets so phones drop this PC's rows now rather
 * than at TTL, then the server and discovery stopped.
 *
 * Bug identified here: all of this ran inside the close handler, on the thread that draws the
 * window, so the window sat frozen for the goodbye wait plus mDNS closing one responder per network
 * adapter - several seconds, read as a hang. Now nothing is on screen while it runs, and it is
 * capped: a goodbye that cannot leave in a few seconds is not worth a process left behind.
 */
private fun shutdown(vararg steps: () -> Unit) {
    val t = Thread({ for (s in steps) runCatching { s() } }, "filet-shutdown").apply { isDaemon = true }
    t.start()
    t.join(4_000)
}

/**
 * [want], shrunk to the screen's usable area less a margin, so the window never opens with its
 * bottom under the taskbar. AWT reports that area in the same units Compose sizes windows in.
 */
private fun fitted(want: DpSize): DpSize {
    val area = runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
        ?: return want
    return DpSize(minOf(want.width, (area.width - 40).dp), minOf(want.height, (area.height - 40).dp))
}

/** Null when [args] is not a mount command; otherwise runs it and returns the exit status. */
private fun mountCommand(args: Array<String>): Int? {
    val m = Mounters.forThisOs()
    fun result(r: MountResult): Int = when (r) {
        is MountResult.Ok -> { println("OK ${r.where}"); 0 }
        is MountResult.Failed -> { println("FAILED${r.code?.let { " ($it)" } ?: ""}: ${r.message}"); 1 }
    }
    return when (args.firstOrNull()) {
        "--mounts" -> {
            m.unavailable()?.let { println("UNAVAILABLE: $it") }
            for (a in m.attached()) {
                val probe = Probe.check(a.target)
                val space = (probe as? ProbeResult.Ok)?.space?.let { Probe.describe(it) } ?: "-"
                println("${a.where}\t${a.target.url}\tconnected=${a.connected}\tanswering=${probe is ProbeResult.Ok}\t$space")
            }
            0
        }
        "--mount" -> {
            val target = args.getOrNull(1)?.let { LinuxMounts.parseUrl(it) }
                ?: run { println("usage: --mount http://host:port/a/CODE/ [label]"); return 2 }
            when (val p = Probe.check(target)) {
                is ProbeResult.Refused -> { println("FAILED (HTTP ${p.status}): ${p.message}"); return 1 }
                ProbeResult.Unreachable -> { println("FAILED: unreachable"); return 1 }
                is ProbeResult.Ok -> p.space?.let { println("share reports ${Probe.describe(it)}") }
            }
            val status = result(m.mount(target, args.getOrNull(2) ?: target.host))
            // A drive this tool makes is up for as long as the command runs.
            if (m.attached().any { it.own }) {
                Runtime.getRuntime().addShutdownHook(Thread { m.close() })
                println("Up until this command is stopped.")
                Thread.sleep(Long.MAX_VALUE)
            }
            status
        }
        "--unmount" -> {
            val where = args.getOrNull(1) ?: run { println("usage: --unmount Z:"); return 2 }
            val a = m.attached().firstOrNull { it.where.equals(where, ignoreCase = true) }
                ?: run { println("OK $where (was not mounted)"); return 0 }
            result(m.unmount(a, force = "--force" in args))
        }
        else -> null
    }
}
