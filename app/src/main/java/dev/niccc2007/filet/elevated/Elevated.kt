package dev.niccc2007.filet.elevated

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.nearby.BootMark
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import dev.niccc2007.filet.vfs.provider.RootProvider
import dev.niccc2007.filet.vfs.provider.elevated.ElevatedClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Elevated access: Filet's own shell-level (or root) service, one layer under every power that
 * needs more than an app's permissions.
 *
 * This holds what the rest of Filet reads: whether it runs ([state]), whether it was turned on
 * (kept through restarts; the service itself is not, it is started again), and the three ways
 * to start it. The service's own code is `ElevatedServer` in `:core-vfs`; reads of Android/data
 * go through [client] inside the local provider.
 */
class Elevated(private val app: Context, private val scope: CoroutineScope, private val prefs: Prefs) {

    /** Where the service is: its port and token, from its broadcast, kept across Filet's own restarts. */
    @Volatile
    private var endpoint: dev.niccc2007.filet.vfs.elevated.ElevatedWire.Endpoint? = run {
        val port = prefs.getString(KEY_PORT)?.toIntOrNull()
        val token = prefs.getString(KEY_TOKEN)
        if (port != null && token != null) dev.niccc2007.filet.vfs.elevated.ElevatedWire.Endpoint(port, token) else null
    }

    val client = ElevatedClient({ endpoint }, onGone = { revive() })

    /** A way to start it; Set up shows one tab for each this phone has ([ElevatedRoute.ways]). */
    enum class Route { ROOT, WIRELESS, DESKTOP }

    sealed interface State {
        data object Off : State
        /** [again]: Filet started it by itself, after Android killed the service or the phone restarted. */
        data class Starting(val route: Route, val step: String, val again: Boolean = false) : State
        data class On(val source: ElevatedStart.Source, val root: Boolean, val since: Long = 0) : State
        /** Turned on, not running: stopped by a restart, or ended some other way. [waiting]: it starts again by itself on Wi-Fi. [why] its own start again didn't work. */
        data class Stopped(val atRestart: Boolean, val waiting: Boolean = false, val why: WifiPlan.Why? = null) : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The last start's failure, for the row and Set up to say; null after a good start. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    val running: Boolean get() = _state.value is State.On

    /** The Wi-Fi tab's own progress. Kept apart from the PC's wait, since both run at once. */
    sealed interface Try {
        data object Idle : Try
        data class Running(val step: String) : Try
        data class Failed(val why: String) : Try
    }

    private val _wifi = MutableStateFlow<Try>(Try.Idle)
    val wifi: StateFlow<Try> = _wifi.asStateFlow()

    /** The PC tab waiting for Filet Desktop to start it. */
    private val _pcWaiting = MutableStateFlow(false)
    val pcWaiting: StateFlow<Boolean> = _pcWaiting.asStateFlow()

    /** Why it stopped and couldn't start again by itself, in a few words ([ElevatedWords.short]). */
    private val _stoppedWhy = MutableStateFlow<String?>(null)
    val stoppedWhy: StateFlow<String?> = _stoppedWhy.asStateFlow()

    @Volatile
    private var wifiJob: Job? = null

    /**
     * Set by a Cancel or a start that failed, cleared by the next start or the service coming up:
     * while set, a gone service is not started again by itself.
     *
     * Bug identified here: a start again over Wi-Fi that failed was tried again a minute later, and
     * again, each time switching Wireless debugging on, which presented as Wireless debugging
     * turning itself on after an unplug.
     */
    @Volatile
    private var held = false

    /** The last start ended for want of a Wi-Fi that works: the next one to turn up starts it again. */
    @Volatile
    private var waitingWifi = false

    /** The Wi-Fi the last start failed on, and when; joining again makes a new one. */
    @Volatile
    private var failedOn: android.net.Network? = null

    @Volatile
    private var failedAt = 0L

    /** What the last start over Wi-Fi ended with, until the next one. */
    @Volatile
    private var stopWhy: WifiPlan.Why? = null

    private val wifiBack = WifiBack(app) { wifiArrived(it) }

    /** Off any Wi-Fi and waiting for one. After a start that failed on a Wi-Fi it waits for another, unsaid. */
    private val onlyWifiMissing: Boolean get() = waitingWifi && failedOn == null

    // Above init: its refresh runs on another thread at once and may revive before the class is built.

    /** When the cable last came out (elapsedRealtime), 0 for never. */
    @Volatile
    private var unpluggedAt = 0L

    /** One revive at a time: a failed call and the look that follows it both report the same death. */
    private val reviving = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var unplugWatch: Job? = null

    /** Turned on once and not stopped since. Kept through restarts. */
    val turnedOn: Boolean get() = prefs.getString(KEY_ON) == "1"

    /** Something to record each elevated action with (the Activity list); set by the app graph. */
    @Volatile
    var record: (title: String, detail: String, failed: Boolean) -> Unit = { _, _, _ -> }

    val wireless = WirelessStart(app, this)

    private val starting = Mutex()

    init {
        // While it is on, a look every 30 s (one local connection): a service adbd took down is
        // noticed and started again (revive) even when nothing in Filet is reaching for it.
        scope.launch(Dispatchers.IO) {
            while (true) {
                delay(30_000)
                // still alive in there?
                val s = _state.value
                if (ElevatedRoute.keepsLooking(turnedOn, held, on = s is State.On, stoppedNow = s is State.Stopped && !s.atRestart)) runCatching { refresh() }
            }
        }
        scope.launch(Dispatchers.IO) { refresh() }
        watchTheCable()
        // A "starting again" notice from a process that died mid-start says nothing true now.
        ElevatedNotices.clearRestarting(app)
    }

    /** Ask the service whether it runs, and say so in [state]. */
    suspend fun refresh(): State = withContext(Dispatchers.IO) {
        val info = client.ping()
        val now: State = when {
            info != null -> {
                val source = ElevatedStart.Source.entries.firstOrNull { it.word == info.source } ?: ElevatedStart.Source.USB
                // Started from outside (Filet Desktop) while Filet thought it off: it is on now.
                if (!turnedOn) noteOn(source)
                if (source == ElevatedStart.Source.USB) setUpWifiStart(info.pid)
                // Started over Wi-Fi before Wi-Fis were noted: the one it is on is one it knows.
                if (source == ElevatedStart.Source.WIRELESS && !wireless.notedAny) wireless.noteWifi()
                // Up from the PC or root while a Wi-Fi start was still trying: that one isn't needed.
                if (source != ElevatedStart.Source.WIRELESS) wifiJob?.takeIf { it.isActive }?.cancel()
                _wifi.value = Try.Idle
                _pcWaiting.value = false
                _stoppedWhy.value = null
                held = false
                stopWaiting()
                State.On(source, info.root, info.since)
            }
            turnedOn -> State.Stopped(atRestart = prefs.getString(KEY_BOOT)?.toIntOrNull() != BootMark.bootCount(app), waiting = onlyWifiMissing, why = stopWhy)
            else -> State.Off
        }
        // Wanted and not there, in this boot: adbd took it down (a replug, a USB mode change).
        if (now is State.Stopped && !now.atRestart) revive()
        if (_state.value !is State.Starting || info != null) _state.value = now
        now
    }

    /** The service said it is up (its broadcast), and where. */
    fun onUp(port: Int, token: String?) {
        if (port > 0 && !token.isNullOrBlank()) {
            endpoint = dev.niccc2007.filet.vfs.elevated.ElevatedWire.Endpoint(port, token)
            prefs.putString(KEY_PORT, port.toString())
            prefs.putString(KEY_TOKEN, token)
        }
        scope.launch(Dispatchers.IO) {
            val was = _state.value
            val now = refresh()
            if (now is State.On && was !is State.On) {
                _problem.value = null
                record("Elevated access started", sourceWords(now.source), false)
            }
        }
    }

    /** The ways this phone has, one tab each. Reads su's presence, so off the main thread. */
    fun ways(): List<Route> = ElevatedRoute.ways(RootProvider.looksRooted(), android.os.Build.VERSION.SDK_INT)

    /** Whether Wi-Fi pairs on the phone's own screen. Reads the Settings app, so off the main thread. */
    fun pairsOnScreen(): Boolean =
        ElevatedRoute.pairsOnScreen(android.os.Build.VERSION.SDK_INT, DevOptions.hasWirelessDebugging(app), told = wireless.toldScreen(), selfPaired = wireless.selfPaired())

    /**
     * Begin [route] without waiting on it: the Wi-Fi start in its own job, so Cancel can end it; the
     * PC's wait as a flag, since Filet Desktop does the starting.
     */
    fun begin(route: Route, again: Boolean = false) {
        when (route) {
            // Only waiting: opening Set up must not lift a hold on starting again by itself.
            Route.DESKTOP -> {
                _pcWaiting.value = true
                settle()
            }
            Route.WIRELESS -> if (wifiJob?.isActive != true) wifiJob = scope.launch { start(route, again) }
            Route.ROOT -> scope.launch { start(route, again) }
        }
    }

    /** Cancel [route]'s start, leaving the other way as it is. */
    fun cancel(route: Route) {
        when (route) {
            Route.DESKTOP -> _pcWaiting.value = false
            Route.WIRELESS -> {
                // A Cancel of Filet's own start again holds it off until the next Start.
                held = true
                stopWaiting(called = true)
                wifiJob?.cancel()
                wifiJob = null
                _wifi.value = Try.Idle
                ElevatedNotices.clearRestarting(app)
                ElevatedNotices.clearPairing(app)
            }
            Route.ROOT -> Unit
        }
        settle()
    }

    /** The state from the two ways' progress, while the service isn't up. */
    private fun settle() {
        val s = _state.value
        if (s is State.On) return
        val w = _wifi.value
        when {
            w is Try.Running -> _state.value = State.Starting(Route.WIRELESS, w.step, (s as? State.Starting)?.again == true)
            _pcWaiting.value -> _state.value = State.Starting(Route.DESKTOP, "Waiting for Filet Desktop")
            s is State.Starting -> {
                _state.value = State.Off
                scope.launch(Dispatchers.IO) { refresh() }
            }
        }
    }

    /**
     * Start by [route], [again] when Filet does it by itself. Null when it runs afterwards, else what
     * stopped it, in words to show. Over Wireless debugging this may wait for a pairing code, typed
     * into the notification. [Route.DESKTOP] only begins the wait: Filet Desktop starts it.
     */
    suspend fun start(route: Route, again: Boolean = false): String? {
        if (route == Route.DESKTOP) {
            begin(route)
            return null
        }
        return starting.withLock {
            withContext(Dispatchers.IO) {
                held = false
                stopWaiting()
                if (client.ping() != null) return@withContext null.also { refresh() }
                _problem.value = null
                // An unplugged phone is often in a pocket with its screen off, where Android may stop
                // the processor between two steps. Held for the start alone.
                val awake = if (route == Route.WIRELESS) keepAwake() else null
                try {
                    if (route == Route.WIRELESS && again) {
                        var over = false
                        val why = withTimeoutOrNull(WifiPlan.START_LIMIT_MS) { startNow(route, again).also { over = true } }
                        if (over) why else fail(route, WifiPlan.Why.NOTHING_HEARD.words, again)
                    } else {
                        startNow(route, again)
                    }
                } finally {
                    runCatching { awake?.release() }
                }
            }
        }
    }

    private suspend fun startNow(route: Route, again: Boolean): String? {
        val step = { word: String ->
            if (route == Route.WIRELESS) _wifi.value = Try.Running(word)
            _state.value = State.Starting(route, word, again)
            if (again) ElevatedNotices.restarting(app, ElevatedWords.over(route), word, cancellable = route == Route.WIRELESS)
        }
        val apk = app.applicationInfo.sourceDir
        try {
            val why: String? = when (route) {
                Route.ROOT -> {
                    step("Asking for root")
                    val line = ElevatedStart.command(apk, app.packageName, ElevatedStart.Source.ROOT)
                    if (RootProvider.runAsRoot(line)) null else "Root was not given."
                }
                else -> wireless.start(step, asked = !again, screens = pairsOnScreen())
            }
            if (why != null) return fail(route, why, again)
            val source = if (route == Route.ROOT) ElevatedStart.Source.ROOT else ElevatedStart.Source.WIRELESS
            val up = awaitUp()
            // Bug identified here: a start whose service didn't answer returned before this line
            // and left Wireless debugging on. It is switched off whatever the outcome now.
            if (route == Route.WIRELESS && !keepsWirelessDebugging()) wirelessDebugging(false)
            if (!up) return fail(route, "The service did not answer after starting.", again)
            if (route == Route.WIRELESS && !keepsWirelessDebugging() && !survivesWirelessOff(step)) {
                return fail(route, "The service stopped when Wireless debugging went off.", again)
            }
            noteOn(source)
            refresh()
            if (again) ElevatedNotices.clearRestarting(app)
            record(if (again) "Elevated access started again" else "Elevated access started", sourceWords(source), false)
            return null
        } catch (e: CancellationException) {
            // Cancelled anywhere after Wireless debugging went on: it goes off again.
            if (route == Route.WIRELESS && !keepsWirelessDebugging()) wirelessDebugging(false)
            _wifi.value = Try.Idle
            ElevatedNotices.clearRestarting(app)
            throw e
        }
    }

    private fun keepAwake(): android.os.PowerManager.WakeLock? = runCatching {
        app.getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "filet:elevated-start")
            .apply { setReferenceCounted(false); acquire(WifiPlan.START_LIMIT_MS) }
    }.getOrNull()

    /** [called] off by hand, or just over because a start begins or the service is up. */
    private fun stopWaiting(called: Boolean = false) {
        stopWhy = null
        if (!waitingWifi && !called) return
        waitingWifi = false
        wifiBack.stop(called)
    }

    /**
     * A Wi-Fi turned up. When the last start ended for want of one it starts again, a minute at the
     * soonest after a start that failed on a Wi-Fi, so one that keeps dropping doesn't switch Wireless
     * debugging on and off all day. The start's job, or null when there is nothing to do.
     *
     * [waited] is set by the background job, which only exists while waiting and may run in a new
     * process, where [waitingWifi] was never set.
     */
    fun wifiArrived(net: android.net.Network, waited: Boolean = false): Job? {
        wifiJob?.takeIf { it.isActive }?.let { return it }
        fun worth() = WifiPlan.startsOnWifi(
            turnedOn = turnedOn,
            waiting = waitingWifi || waited,
            running = _state.value is State.On,
            starting = (_state.value as? State.Starting)?.let { it.route != Route.DESKTOP } == true,
            same = net == failedOn,
        )
        if (!worth()) return null
        return scope.launch(Dispatchers.IO) {
            val soonest = if (failedAt == 0L) 0L else failedAt + ElevatedRoute.REVIVE_MS - android.os.SystemClock.elapsedRealtime()
            delay(maxOf(ElevatedRoute.WIFI_SETTLE_MS, soonest))
            if (!worth() || WifiNow.network(app) == null || client.ping() != null || byItself() != Route.WIRELESS) return@launch
            begin(Route.WIRELESS, again = true)
            wifiJob?.join()
        }
    }

    /**
     * Whether the service lives on once Wireless debugging is off. Where switching it off takes adbd's
     * process group down with it, the phone is marked to keep Wireless debugging on while elevated
     * access runs, and it starts again once.
     */
    private suspend fun survivesWirelessOff(step: (String) -> Unit): Boolean {
        delay(2_500)
        if (client.ping() != null) return true
        prefs.putString(KEY_KEEP_WD, "1")
        record("Wireless debugging stays on", "Turning it off stopped elevated access on this phone", true)
        if (wireless.start(step, asked = false, screens = pairsOnScreen()) != null) return false
        return awaitUp()
    }

    /** This phone keeps Wireless debugging on while elevated access runs ([survivesWirelessOff]). */
    fun keepsWirelessDebugging(): Boolean = prefs.getString(KEY_KEEP_WD) == "1"

    /** Stop now. Nothing elevated runs until Start. */
    suspend fun stop() = withContext(Dispatchers.IO) {
        stopWaiting(called = true)
        wifiJob?.cancel()
        wifiJob = null
        _wifi.value = Try.Idle
        _pcWaiting.value = false
        client.stop()
        if (keepsWirelessDebugging()) wirelessDebugging(false)
        // Kept only until a Stop: the next Wi-Fi start checks again, so one bad look isn't for good.
        prefs.putString(KEY_KEEP_WD, null)
        ElevatedNotices.clearStopped(app)
        prefs.putString(KEY_ON, null)
        _state.value = State.Off
        record("Elevated access stopped", "", false)
    }

    /**
     * After a restart: start again by itself when it can (Wireless debugging, on Wi-Fi, with the
     * right to switch it, paired before), else say it stopped. Called from the boot receiver.
     */
    suspend fun afterRestart(): Boolean {
        if (!turnedOn) return true
        if (refresh() is State.On) return true
        val by = byItself()
        if (by != null) {
            // In a job of its own, so the notification's and the row's Cancel reach it.
            val job = scope.launch { start(by, again = true) }
            if (by == Route.WIRELESS) wifiJob = job
            job.join()
            if (refresh() is State.On) return true
            if (_state.value is State.Starting) _state.value = State.Off
        }
        val why = _problem.value?.takeIf { by != null }
        ElevatedNotices.stoppedAtRestart(app, desktopOnly = by == null, say = why?.let { ElevatedWords.note(it, onlyWifiMissing) }, waiting = onlyWifiMissing)
        return false
    }

    @Volatile
    private var revivedAt = 0L

    /**
     * Elevated access was on and its service is gone without a Stop: Android killed it with adbd
     * (everything started over adb lives in adbd's process group, killed whenever adbd restarts:
     * on some phones every replug or USB mode change, on all of them USB debugging switched off).
     * Started again where Filet can by itself: root, or over Wi-Fi on a phone paired for it. Else a
     * notice says to plug into the PC, where Filet Desktop starts it again on the plug. At most once
     * a minute ([ElevatedRoute.reviveNow]), so a service that keeps being killed doesn't spin.
     *
     * The state turns to starting again (or stopped) the moment the death is seen, before the start
     * does its first step, so the folder, the notification and Settings say so at once.
     */
    private fun revive() {
        if (!turnedOn || held || _state.value is State.Starting) return
        val now = android.os.SystemClock.elapsedRealtime()
        val afterUnplug = unpluggedAt > 0 && now - unpluggedAt < ElevatedRoute.UNPLUG_RECENT_MS
        if (!ElevatedRoute.reviveNow(now - revivedAt, afterUnplug)) return
        if (!reviving.compareAndSet(false, true)) return
        revivedAt = now
        scope.launch(Dispatchers.IO) {
            try {
                if (client.ping() != null) return@launch
                val by = byItself()
                if (by == null) {
                    held = true
                    _stoppedWhy.value = ElevatedWords.PLUG_IN
                    _state.value = State.Stopped(atRestart = false)
                    ElevatedNotices.stoppedNow(app, ElevatedWords.PLUG_IN + ".", waiting = false)
                    return@launch
                }
                if (by == Route.WIRELESS) _wifi.value = Try.Running(ElevatedWords.FIRST_STEP)
                _state.value = State.Starting(by, ElevatedWords.FIRST_STEP, again = true)
                ElevatedNotices.restarting(app, ElevatedWords.over(by), ElevatedWords.FIRST_STEP, cancellable = by == Route.WIRELESS)
                record("Elevated access stopped", ElevatedWords.again(by, afterUnplug), false)
                begin(by, again = true)
            } finally {
                reviving.set(false)
            }
        }
    }

    /**
     * The cable came out ([ElevatedRoute.unplugged]). On a phone whose adbd restarts at an unplug the
     * service dies a moment later; look for it every half second until it is gone (start again) or
     * has clearly outlived the unplug.
     */
    private fun onUnplugged() {
        if (!turnedOn || held || _state.value !is State.On) return
        unpluggedAt = android.os.SystemClock.elapsedRealtime()
        if (unplugWatch?.isActive == true) return
        unplugWatch = scope.launch(Dispatchers.IO) {
            repeat(ElevatedRoute.UNPLUG_LOOKS) {
                if (_state.value !is State.On) return@launch
                if (client.ping() == null) {
                    revive()
                    return@launch
                }
                delay(ElevatedRoute.UNPLUG_LOOK_MS)
            }
        }
    }

    private fun watchTheCable() {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                // USB_STATE is sticky: the copy handed over at registration is not an unplug.
                if (isInitialStickyBroadcast) return
                val connected = intent.extras?.takeIf { it.containsKey("connected") }?.getBoolean("connected")
                if (ElevatedRoute.unplugged(intent.action, connected)) onUnplugged()
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
            addAction(ElevatedRoute.USB_STATE)
        }
        // Exported, since both are sent by the system alone (protected broadcasts): no app can fake one.
        runCatching {
            // receivers need a flag now. sure
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(receiver, filter)
        }
    }

    /** The way this phone starts it again with no hand, or null ([ElevatedRoute.byItself]). */
    private fun byItself(): Route? = ElevatedRoute.byItself(
        rooted = RootProvider.isGranted(),
        ways = ways(),
        mayToggle = mayToggleWirelessDebugging(),
        onScreen = pairsOnScreen(),
        paired = wireless.paired(),
        selfPaired = wireless.selfPaired(),
    )

    @Volatile
    private var wifiSetUpFor = -1

    /**
     * After a start from Filet Desktop, on a phone with no Wireless debugging screen: let Filet start
     * it over Wi-Fi after a restart ([WirelessStart.selfPair]). Once per service run; each Wi-Fi it is
     * started on from the PC is added.
     */
    private fun setUpWifiStart(pid: Int) {
        if (wifiSetUpFor == pid) return
        wifiSetUpFor = pid
        // too old for wifi magic
        if (android.os.Build.VERSION.SDK_INT < ElevatedRoute.WIRELESS_SDK) return
        scope.launch(Dispatchers.IO) {
            if (pairsOnScreen()) return@launch
            val had = wireless.selfPaired()
            val why = wireless.selfPair(client)
            if (why == null && !had) record("Starts over Wi-Fi after a restart", "Set up on this Wi-Fi, no PC needed next time", false)
            if (why != null && had) record("Couldn't add this Wi-Fi", why, true)
        }
    }

    /** Whether Filet holds WRITE_SECURE_SETTINGS (the service grants it at its first start). */
    fun mayToggleWirelessDebugging(): Boolean =
        app.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Switch Wireless debugging; false when Filet may not. */
    fun wirelessDebugging(on: Boolean): Boolean = mayToggleWirelessDebugging() && runCatching {
        Settings.Global.putInt(app.contentResolver, ADB_WIFI_ENABLED, if (on) 1 else 0)
    }.getOrDefault(false)

    fun wirelessDebuggingOn(): Boolean =
        runCatching { Settings.Global.getInt(app.contentResolver, ADB_WIFI_ENABLED) == 1 }.getOrDefault(false)

    private suspend fun awaitUp(): Boolean = upWithin(8_000)

    /** Whether the service answers within [ms]. */
    internal suspend fun upWithin(ms: Long): Boolean {
        repeat((ms / 200).toInt()) {
            if (client.ping() != null) return true
            delay(200)
        }
        return false
    }

    private fun noteOn(source: ElevatedStart.Source) {
        prefs.putString(KEY_ON, "1")
        prefs.putString(KEY_SOURCE, source.word)
        prefs.putString(KEY_BOOT, BootMark.bootCount(app)?.toString())
    }

    private suspend fun fail(route: Route, why: String, again: Boolean): String {
        held = true
        // Held, except from a Wi-Fi that could change the answer: it stopped by itself, so it comes
        // back by itself. Not after a start of its own that never worked, which is not on yet.
        waitingWifi = route == Route.WIRELESS && turnedOn && WifiPlan.Why.of(why)?.onWifi == true && byItself() == Route.WIRELESS
        stopWhy = if (route == Route.WIRELESS) WifiPlan.Why.of(why) else null
        // The one it was on as it ended, not the one there is by now, which may be the next to try.
        failedOn = if (route == Route.WIRELESS) wireless.lastWifi else null
        failedAt = if (failedOn == null) 0L else android.os.SystemClock.elapsedRealtime()
        if (waitingWifi) wifiBack.watch()
        _problem.value = why
        if (route == Route.WIRELESS) _wifi.value = Try.Failed(why)
        _stoppedWhy.value = ElevatedWords.short(why)
        _state.value = State.Off
        settle()
        val now = refresh()
        if (again) ElevatedNotices.clearRestarting(app)
        // It came up all the same, a moment too late for the start that gave up on it: nothing stopped.
        if (now is State.On) return why
        if (again) {
            ElevatedNotices.stoppedNow(app, ElevatedWords.note(why, onlyWifiMissing), onlyWifiMissing)
        }
        record(if (again) "Elevated access didn't start again" else "Elevated access did not start", why, true)
        return why
    }

    companion object {
        const val KEY_ON = "elevated.on"
        const val KEY_SOURCE = "elevated.source"
        const val KEY_BOOT = "elevated.boot"
        const val KEY_PORT = "elevated.port"
        const val KEY_TOKEN = "elevated.token"
        const val KEY_KEEP_WD = "elevated.keepWirelessDebugging"

        /** Settings.Global.ADB_WIFI_ENABLED, which is hidden API under its constant's name. */
        const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

        fun sourceWords(source: ElevatedStart.Source) = when (source) {
            ElevatedStart.Source.WIRELESS -> "Through Wireless debugging"
            ElevatedStart.Source.USB -> "From Filet Desktop over USB"
            ElevatedStart.Source.ROOT -> "With root"
        }
    }
}
