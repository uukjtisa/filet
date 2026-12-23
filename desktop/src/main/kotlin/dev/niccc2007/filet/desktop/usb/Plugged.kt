package dev.niccc2007.filet.desktop.usb

import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import java.time.format.DateTimeFormatter

/**
 * The "Plugged in" card's phones (mock P1): each phone on USB, what it is, and where Elevated
 * access stands on it, with Start and Stop.
 *
 * Live, not polled: adb pushes its device list at every change ([AdbHost.track]) and Windows
 * pushes every USB change ([UsbDevices.watch]), so a phone shows the moment USB debugging or
 * Transfer files is picked on it. Each push, and [refresh] (the column's Refresh), wakes the one
 * loop that works the cards out; without either it still looks every three seconds, which is
 * what catches a service started or stopped on the phone itself.
 */
class PluggedController(
    private val scope: CoroutineScope,
    private val adb: AdbHost,
    private val autoStart: (String) -> Boolean,
    private val setAutoStart: (String, Boolean) -> Unit,
) {
    enum class State { OFF, STARTING, ON, ALLOW, DEBUG_OFF, NO_FILET, OLD, NO_DRIVER, FAILED }

    data class Phone(
        val id: String,
        val name: String,
        val model: String = "",
        val android: String = "",
        val state: State,
        val since: String? = null,
        val note: String? = null,
        val auto: Boolean = false,
    ) : java.io.Serializable {
        /** "NCO-LX1 · Android 12 · USB", leaving out what isn't known. */
        val line: String get() = listOfNotNull(model.ifBlank { null }, android.ifBlank { null }?.let { "Android $it" }, "USB").joinToString(" · ")
    }

    private val _phones = MutableStateFlow<List<Phone>>(emptyList())
    val phones: StateFlow<List<Phone>> = _phones.asStateFlow()

    // Read by the poll and written by starts and stops, each on its own IO thread.
    private val facts = ConcurrentHashMap<String, PhoneFacts.Facts>()
    private val since = ConcurrentHashMap<String, String>()
    private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val notes = ConcurrentHashMap<String, Pair<State, String?>>()
    private val autoTried: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var seen = emptyList<UsbDevices.Seen>()

    @Volatile
    private var devices = emptyList<AdbHost.Device>()

    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        // Windows' USB changes; the PowerShell is started again if it ever ends. Its first line is
        // the list as it is, so no separate read comes before it: on a slow PC that was a second
        // PowerShell and a second walk of every device, at the moment the window was opening.
        // A few seconds' wait for the same reason: the window first.
        scope.launch(Dispatchers.IO) {
            delay(START_AFTER_MS)
            while (isActive) {
                runCatching { closedOnCancel { opened -> UsbDevices.watch(opened) { list -> seen = list; wake.trySend(Unit) } } }
                delay(5_000)
            }
        }
        // adb's device list, held open while a server answers. One is started (the bundled adb)
        // only once Windows shows a phone with USB debugging on.
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                val wanted = adb.serverUp() || seen.any { it.kind == UsbDevices.Kind.ADB }
                if (wanted && adb.ensureServer()) {
                    runCatching { closedOnCancel { opened -> adb.track(opened) { list -> devices = list; wake.trySend(Unit) } } }
                    devices = emptyList()
                    wake.trySend(Unit)
                }
                delay(1_000)
            }
        }
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                _phones.value = merge(devices, seen)
                // wait for a plug or three seconds
                withTimeoutOrNull(3_000) { wake.receive() }
            }
        }
    }

    /** Look again now: Windows' list, adb's, and each phone's facts from scratch. */
    fun refresh() {
        facts.clear()
        scope.launch(Dispatchers.IO) {
            seen = UsbDevices.read()
            if (adb.serverUp()) devices = runCatching { adb.devices() }.getOrDefault(devices)
            wake.trySend(Unit)
        }
    }

    private fun merge(devices: List<AdbHost.Device>, seen: List<UsbDevices.Seen>): List<Phone> {
        val out = ArrayList<Phone>()
        for (d in devices) {
            when (d.state) {
                "unauthorized" -> out += Phone(d.serial, d.model ?: "Android phone", state = State.ALLOW)
                "device" -> out += phoneOn(d)
                else -> Unit
            }
        }
        if (devices.none { it.state == "device" || it.state == "unauthorized" }) {
            for (s in seen) when (s.kind) {
                UsbDevices.Kind.NO_DRIVER -> out += Phone("pnp:" + s.name, s.maker.ifBlank { "Android" } + " phone", state = State.NO_DRIVER)
                UsbDevices.Kind.FILES_ONLY -> out += Phone("pnp:" + s.name, s.name, state = State.DEBUG_OFF)
                UsbDevices.Kind.ADB -> Unit
            }
        }
        for (gone in autoTried.filter { id -> out.none { it.id == id } }) autoTried -= gone
        return out
    }

    private fun phoneOn(d: AdbHost.Device): Phone {
        val f = facts.getOrPut(d.serial) {
            runCatching { PhoneFacts.parse(adb.shell(d.serial, PhoneFacts.ASK)) }.getOrNull()
                ?: PhoneFacts.Facts(d.model ?: d.serial, d.model.orEmpty(), "", "")
        }
        val state: State
        var note: String? = null
        if (d.serial in busy) {
            state = State.STARTING
        } else {
            val running = runCatching { adb.shell(d.serial, "pidof filet_elevated").trim().isNotEmpty() }.getOrDefault(false)
            val pkgs = runCatching { PhoneFacts.filetPackages(adb.shell(d.serial, "pm list packages --show-versioncode dev.niccc2007.filet")) }.getOrDefault(emptyList())
            state = when {
                running -> State.ON
                pkgs.isEmpty() -> State.NO_FILET
                else -> notes[d.serial]?.first ?: State.OFF
            }
            note = notes[d.serial]?.second
            if (running) notes.remove(d.serial) else since.remove(d.serial)
            // Started by itself: ticked to, or killed under adb while it was wanted (a replug or a
            // USB mode change restarts adbd, and Android takes everything adb started with it).
            // Once per plug, so a start that keeps failing doesn't loop.
            if (state == State.OFF && d.serial !in autoTried) {
                val killed = runCatching { ElevatedStart.killed(adb.shell(d.serial, "tail -n 3 ${ElevatedStart.LOG}")) }.getOrDefault(false)
                if (autoStart(d.serial) || killed) {
                    autoTried += d.serial
                    start(d.serial)
                }
            }
        }
        return Phone(d.serial, f.name, f.model, f.android, state, since[d.serial], note, autoStart(d.serial))
    }

    /** Start the service on [id]: Filet's release first, then its debug build, whichever has it. */
    fun start(id: String) {
        if (!busy.add(id)) return
        wake.trySend(Unit)
        scope.launch(Dispatchers.IO) {
            try {
                val pkgs = PhoneFacts.filetPackages(adb.shell(id, "pm list packages --show-versioncode dev.niccc2007.filet"))
                var outcome: Pair<State, String?> = State.NO_FILET to null
                for (pkg in pkgs) {
                    val apk = ElevatedStart.apkFrom(adb.shell(id, "pm path $pkg")) ?: continue
                    adb.shell(id, ElevatedStart.command(apk, pkg, ElevatedStart.Source.USB))
                    var up = false
                    repeat(20) {
                        if (!up) {
                            delay(250)
                            up = adb.shell(id, "pidof filet_elevated").trim().isNotEmpty()
                        }
                    }
                    if (up) {
                        // Still up a moment later: it found Filet and took its socket.
                        delay(800)
                        if (adb.shell(id, "pidof filet_elevated").trim().isNotEmpty()) {
                            since[id] = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                            outcome = State.ON to null
                            break
                        }
                    }
                    val log = adb.shell(id, "cat ${ElevatedStart.LOG}")
                    outcome = if (log.contains("ClassNotFoundException")) State.OLD to versionOf(id, pkg)
                    else State.FAILED to (log.lines().lastOrNull { it.isNotBlank() } ?: "It stopped as it started.")
                }
                if (outcome.first == State.ON) notes.remove(id) else notes[id] = outcome
            } catch (e: Exception) {
                notes[id] = State.FAILED to (e.message ?: "The phone stopped answering.")
            } finally {
                busy -= id
                wake.trySend(Unit)
            }
        }
    }

    /** "0.8.2", the version of [pkg] on [id], for "Filet 0.8.2 on this phone has no elevated access yet". */
    private fun versionOf(id: String, pkg: String): String? = runCatching {
        PhoneFacts.versionName(adb.shell(id, "dumpsys package $pkg | grep -m1 versionName"))
    }.getOrNull()

    /** End it on [id]. Started over USB it runs as the shell user, which may end it. */
    fun stop(id: String) {
        scope.launch(Dispatchers.IO) {
            // Said in its log, so the next look doesn't read a stop as a kill and start it again.
            autoTried += id
            runCatching { adb.shell(id, "kill \$(pidof filet_elevated); echo '${ElevatedStart.STOPPED}' >> ${ElevatedStart.LOG}") }
            since.remove(id)
            notes.remove(id)
            wake.trySend(Unit)
        }
    }

    fun setAuto(id: String, on: Boolean) {
        setAutoStart(id, on)
        wake.trySend(Unit)
    }

    private companion object {
        /** How long after the window opens the USB watcher starts. */
        const val START_AFTER_MS = 3_000L
    }
}

/**
 * Runs [block], which waits in a read that ignores cancellation, and ends that read when the coroutine is
 * cancelled by closing what [block] hands over. Bug identified here: the two USB watchers sat in blocking
 * reads, the window's scope waited for them on a quit, and the tool never finished quitting; a process
 * with no window was left holding the drives and the one-copy lock.
 */
internal suspend fun <T> closedOnCancel(block: (opened: (AutoCloseable) -> Unit) -> T): T = coroutineScope {
    val held = java.util.concurrent.atomic.AtomicReference<AutoCloseable?>()
    val closer = launch(Dispatchers.IO) {
        try { awaitCancellation() } finally { held.get()?.let { runCatching { it.close() } } }
    }
    try {
        block { c -> held.set(c); if (!closer.isActive) runCatching { c.close() } }
    } finally {
        held.set(null)
        closer.cancel()
    }
}
