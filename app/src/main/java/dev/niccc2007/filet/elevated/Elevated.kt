package dev.niccc2007.filet.elevated

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.nearby.BootMark
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import dev.niccc2007.filet.vfs.provider.RootProvider
import dev.niccc2007.filet.vfs.provider.elevated.ElevatedClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

    val client = ElevatedClient({ endpoint }, onGone = { revive("gone") })

    /** The route Set up shows on this phone: one, never two ([ElevatedRoute.of]). */
    enum class Route { ROOT, WIRELESS, DESKTOP }

    sealed interface State {
        data object Off : State
        data class Starting(val route: Route, val step: String) : State
        data class On(val source: ElevatedStart.Source, val root: Boolean, val since: Long = 0) : State
        /** Turned on, not running: stopped by a restart, or ended some other way. */
        data class Stopped(val atRestart: Boolean) : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The last start's failure, for the row and Set up to say; null after a good start. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()

    val running: Boolean get() = _state.value is State.On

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
                if (turnedOn && _state.value is State.On) runCatching { refresh() }
            }
        }
        scope.launch(Dispatchers.IO) { refresh() }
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
                State.On(source, info.root, info.since)
            }
            turnedOn -> State.Stopped(atRestart = prefs.getString(KEY_BOOT)?.toIntOrNull() != BootMark.bootCount(app))
            else -> State.Off
        }
        // Wanted and not there, in this boot: adbd took it down (a replug, a USB mode change).
        if (now is State.Stopped && !now.atRestart) revive("stopped")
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

    /** Which route this phone gets. Reads the Settings app, so off the main thread. */
    fun route(): Route = ElevatedRoute.of(
        rooted = RootProvider.looksRooted(),
        sdk = android.os.Build.VERSION.SDK_INT,
        wirelessRow = DevOptions.hasWirelessDebugging(app),
    )

    /**
     * Start by [route]. Null when it runs afterwards, else what stopped it, in words to show.
     * Over Wireless debugging this may wait for a pairing code, typed into the notification.
     */
    suspend fun start(route: Route): String? = starting.withLock {
        withContext(Dispatchers.IO) {
            if (client.ping() != null) return@withContext null.also { refresh() }
            _problem.value = null
            var overWifi = false
            val apk = app.applicationInfo.sourceDir
            val why: String? = when (route) {
                Route.ROOT -> {
                    _state.value = State.Starting(route, "Asking for root")
                    val line = ElevatedStart.command(apk, app.packageName, ElevatedStart.Source.ROOT)
                    if (RootProvider.runAsRoot(line)) null else "Root was not given."
                }
                Route.WIRELESS -> wireless.start(step = { word -> _state.value = State.Starting(route, word) })
                Route.DESKTOP -> {
                    // A phone Filet paired itself (setUpWifiStart) tries Wi-Fi first; where that
                    // Wi-Fi isn't set up, it waits for Filet Desktop as any other.
                    val step = { word: String -> _state.value = State.Starting(route, word) }
                    overWifi = wireless.selfPaired() && wireless.start(step, screens = false) == null
                    if (!overWifi) _state.value = State.Starting(route, "Waiting for Filet Desktop")
                    null
                }
            }
            if (why != null) return@withContext fail(why)
            if (route == Route.DESKTOP && !overWifi) return@withContext null
            val source = when (route) {
                Route.ROOT -> ElevatedStart.Source.ROOT
                else -> ElevatedStart.Source.WIRELESS
            }
            if (!awaitUp()) return@withContext fail("The service did not answer after starting.")
            noteOn(source)
            if (route == Route.WIRELESS || overWifi) wirelessDebugging(false)
            refresh()
            record("Elevated access started", sourceWords(source), false)
            null
        }
    }

    /** Stop now. Nothing elevated runs until Start. */
    suspend fun stop() = withContext(Dispatchers.IO) {
        client.stop()
        prefs.putString(KEY_ON, null)
        _state.value = State.Off
        record("Elevated access stopped", "", false)
    }

    /** Leave a Starting that was waiting on Filet Desktop. */
    fun cancelWaiting() {
        if (_state.value is State.Starting) scope.launch(Dispatchers.IO) {
            _state.value = State.Off
            refresh()
        }
    }

    /**
     * After a restart: start again by itself when it can (Wireless debugging, on Wi-Fi, with the
     * right to switch it, paired before), else say it stopped. Called from the boot receiver.
     */
    suspend fun afterRestart(): Boolean {
        if (!turnedOn) return true
        if (refresh() is State.On) return true
        val desktopPhone = ElevatedRoute.of(RootProvider.isGranted(), android.os.Build.VERSION.SDK_INT, DevOptions.hasWirelessDebugging(app)) == Route.DESKTOP
        val canByItself = mayToggleWirelessDebugging() && wireless.paired() && (!desktopPhone || wireless.selfPaired())
        if (RootProvider.isGranted()) {
            if (start(Route.ROOT) == null) return true
        } else if (canByItself) {
            start(if (desktopPhone) Route.DESKTOP else Route.WIRELESS)
            if (refresh() is State.On) return true
            // Not waiting on a PC after a restart: the notice says what to do instead.
            if (_state.value is State.Starting) _state.value = State.Off
        }
        ElevatedNotices.stoppedAtRestart(app, desktopOnly = (desktopPhone || !canByItself) && !RootProvider.isGranted())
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
     * a minute, so a service that keeps being killed doesn't spin.
     */
    private fun revive(why: String) {
        if (!turnedOn || _state.value is State.Starting) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - revivedAt < 60_000) return
        revivedAt = now
        scope.launch(Dispatchers.IO) {
            if (client.ping() != null) return@launch
            val desktopPhone = route() == Route.DESKTOP
            val byItself = RootProvider.isGranted() ||
                (mayToggleWirelessDebugging() && wireless.paired() && (!desktopPhone || wireless.selfPaired()))
            if (byItself) {
                start(
                    when {
                        RootProvider.isGranted() -> Route.ROOT
                        desktopPhone -> Route.DESKTOP
                        else -> Route.WIRELESS
                    },
                )
                if (refresh() is State.On) {
                    record("Elevated access started again", "It had stopped ($why); started over " + (if (RootProvider.isGranted()) "root" else "Wi-Fi"), false)
                    return@launch
                }
                if (_state.value is State.Starting) _state.value = State.Stopped(atRestart = false)
            }
            ElevatedNotices.stoppedNow(app)
        }
    }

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
        if (android.os.Build.VERSION.SDK_INT < ElevatedRoute.WIRELESS_SDK) return
        scope.launch(Dispatchers.IO) {
            if (route() != Route.DESKTOP) return@launch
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

    private suspend fun awaitUp(): Boolean {
        repeat(40) {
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

    private suspend fun fail(why: String): String {
        _problem.value = why
        _state.value = State.Off
        refresh()
        record("Elevated access did not start", why, true)
        return why
    }

    companion object {
        const val KEY_ON = "elevated.on"
        const val KEY_SOURCE = "elevated.source"
        const val KEY_BOOT = "elevated.boot"
        const val KEY_PORT = "elevated.port"
        const val KEY_TOKEN = "elevated.token"

        /** Settings.Global.ADB_WIFI_ENABLED, which is hidden API under its constant's name. */
        const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

        fun sourceWords(source: ElevatedStart.Source) = when (source) {
            ElevatedStart.Source.WIRELESS -> "Through Wireless debugging"
            ElevatedStart.Source.USB -> "From Filet Desktop over USB"
            ElevatedStart.Source.ROOT -> "With root"
        }
    }
}
