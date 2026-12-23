package dev.niccc2007.filet.transfer

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps the phone (and, for work over the network, its Wi-Fi) awake while any Activity job runs,
 * and the jobs in the shade.
 *
 * Bug identified here: no transfer kept anything awake. The app held no wake lock and no Wi-Fi
 * lock anywhere, and a copy, a Portal send or a receive ran with no foreground service of its own.
 * When the screen went off or Filet was left, the phone's power manager froze or killed the work
 * and Wi-Fi went into power save, on the sending phone and on the one hosting the drive. A
 * transfer only survived when some other foreground service happened to be running. That was the
 * "sometimes". The same held for local work until every Activity job took a hold (JobLedger).
 *
 * Every job takes a [hold] for as long as it runs. The first takes a partial wake lock, the first
 * that needs Wi-Fi a high-performance Wi-Fi lock; the last of each lets it go. A shown hold also
 * keeps [TransferService] up, the foreground service whose notification says what is running and
 * offers Cancel.
 *
 * Decision: ref-counted, one set of locks for all transfers, instead of a lock per transfer. Two
 * copies and a send are one reason to stay awake, and one notification.
 */
class TransferKeepAlive private constructor(private val app: Context) {

    private val holds = TransferHolds()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private val wifi = ArrayList<WifiManager.WifiLock>()

    data class State(val jobs: List<Long>, val untracked: Int, val shown: Boolean)

    private val _state = MutableStateFlow(State(emptyList(), 0, false))
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Android 15 lets a data-sync foreground service run six hours in a day. Set when the system
     * stopped [TransferService] for that, so it is not started again into the same refusal; the
     * transfers go on under the locks. Cleared when the last transfer ends.
     */
    @Volatile var serviceTimedOut = false

    /**
     * Hold the phone awake for one transfer until the returned handle is closed. Closing twice is
     * harmless.
     *
     * @param jobId the transfer's Activity row, or -1 when it has none.
     * @param shown whether it shows in the notification. False for work this phone serves to
     *   another device, which already runs inside the sharing service.
     * @param wifi whether it needs the Wi-Fi radio kept at full power: work over the network.
     */
    fun hold(jobId: Long = -1, shown: Boolean = true, wifi: Boolean = true): AutoCloseable {
        val token: Long
        synchronized(this) {
            val (t, change) = holds.add(jobId, shown, wifi)
            token = t
            if (change.first) acquireWake()
            if (change.wifiFirst) acquireWifi()
            publish()
        }
        if (shown) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // At once, while Filet is surely in front. From Android 12 a foreground service
                // cannot be started from the background, so the second's wait below would lose
                // the protection for a job started just before leaving Filet: the start failed
                // quietly and the job ran unprotected. The system itself keeps the notification
                // back for its first seconds, so a job that ends in a moment still flashes nothing.
                if (!serviceTimedOut) TransferService.start(app)
            } else {
                // A second later, and only if it is still running: a copy of a small file ends
                // in a moment, and a notification that flashes up and away for each one is noise.
                main.postDelayed({
                    if (_state.value.shown && !serviceTimedOut) TransferService.start(app)
                }, SHOW_AFTER_MS)
            }
        }
        return AutoCloseable { release(token) }
    }

    private fun release(token: Long) {
        synchronized(this) {
            val change = holds.remove(token) ?: return
            if (change.wifiLast) letGoWifi()
            if (change.last) {
                letGoWake()
                letGoWifi()
                serviceTimedOut = false
            }
            publish()
        }
    }

    private fun publish() {
        _state.value = State(holds.shownJobs(), holds.shownWithoutJob(), holds.anyShown())
    }

    private fun acquireWake() {
        runCatching {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "filet:transfer").apply {
                setReferenceCounted(false)
                // A ceiling, so a hold that is never closed cannot drain the battery for good.
                acquire(MAX_HOLD_MS)
            }
        }
    }

    private fun acquireWifi() {
        if (wifi.isNotEmpty()) return
        runCatching {
            val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val modes = buildList {
                // Keeps the radio out of power save with the screen off, which is when a long
                // transfer slows to a crawl or drops.
                add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
                // Its successor from Android 14; only takes effect with the screen on.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
            }
            for (mode in modes) {
                runCatching {
                    wifi += wm.createWifiLock(mode, "filet:transfer:$mode").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        }
    }

    private fun letGoWake() {
        // let the phone sleep. finally
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
    }

    private fun letGoWifi() {
        wifi.forEach { runCatching { if (it.isHeld) it.release() } }
        wifi.clear()
    }

    companion object {
        /** The longest one stretch of transfers holds the phone awake: well past any real one. */
        const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L

        /** How long a transfer runs before it shows in the notification. */
        const val SHOW_AFTER_MS = 1_000L

        @Volatile private var instance: TransferKeepAlive? = null

        fun of(context: Context): TransferKeepAlive =
            instance ?: synchronized(this) {
                instance ?: TransferKeepAlive(context.applicationContext).also { instance = it }
            }
    }
}
