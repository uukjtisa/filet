package dev.niccc2007.filet.elevated

import android.content.Context
import android.os.SystemClock
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.adb.AdbPort
import dev.niccc2007.filet.adb.FiletAdb
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starting Elevated access on the phone itself, over its own Wireless debugging (Android 11+).
 *
 * Paired once: the person opens Wireless debugging › Pair device with pairing code, and types the
 * code into Filet's notification ([ElevatedNotices.pairing]), so nobody switches between the two
 * screens. After that Filet connects with its own key, runs [ElevatedStart.command], and switches
 * Wireless debugging off again ([Elevated.start]). After a restart it does the same by itself,
 * switching Wireless debugging on just long enough, with the right the service gave it.
 */
class WirelessStart(private val app: Context, private val owner: Elevated) {

    @Volatile
    private var waiting: CompletableDeferred<String>? = null

    /** What the code notification says while it waits: why another code is wanted, or null. */
    @Volatile
    private var note: String? = null

    /** Whether the code is asked for in a notification as well as in Set up. On unless switched off. */
    fun noticeOn(): Boolean = graph()?.prefs?.getString(KEY_NOTICE) != "0"

    /** Switch the code notification; one already up goes or comes at once. */
    fun setNotice(on: Boolean) {
        graph()?.prefs?.putString(KEY_NOTICE, if (on) null else "0")
        if (!waitingForCode) return
        if (on) ElevatedNotices.pairing(app, note) else ElevatedNotices.clearPairing(app)
    }

    /** Whether the person said this phone has a Wireless debugging screen ([ElevatedRoute.pairsOnScreen]). */
    fun toldScreen(): Boolean = graph()?.prefs?.getString(KEY_SCREEN) == "1"

    /** Set, or taken back by "No Wireless debugging?", so a mistaken tap is never for good. */
    fun tellScreen(has: Boolean) {
        graph()?.prefs?.putString(KEY_SCREEN, if (has) "1" else null)
    }

    /** Filet's key has been paired with this phone's Wireless debugging. */
    fun paired(): Boolean = files().readAdbIdentity() != null && graph()?.prefs?.getString(KEY_PAIRED) == "1"

    /**
     * Paired by Filet itself ([selfPair]), on a phone whose Wireless debugging screen was taken
     * out: it starts over Wi-Fi after a restart, on a Wi-Fi it was set up on, with no screen to
     * fall back to.
     */
    fun selfPaired(): Boolean = paired() && graph()?.prefs?.getString(KEY_SELF) == "1"

    /**
     * Set this phone up to start over Wi-Fi by itself, while the service runs (started from Filet
     * Desktop): the service trusts the current Wi-Fi and opens a pairing with a password Filet
     * picks ([AdbWifi][dev.niccc2007.filet.vfs.provider.elevated.ElevatedClient.adbWifi]), Filet
     * pairs its key with it, then Wi-Fi adb goes off again. Null when done, else why not. Run after
     * each start from the PC, so each Wi-Fi it is plugged in on is added.
     */
    suspend fun selfPair(client: dev.niccc2007.filet.vfs.provider.elevated.ElevatedClient): String? = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT < ElevatedRoute.WIRELESS_SDK) return@withContext "needs Android 11"
        if (!onWifi()) return@withContext "not on Wi-Fi"
        // supported or not. it won't say why
        if (runCatching { client.adbWifi(SUPPORTED) }.getOrNull() != "true") return@withContext "no Wi-Fi adb on this phone"
        val trusted = runCatching { client.adbWifi(TRUST) }.getOrElse { "error: " + it.message }
        if (trusted != "ok") return@withContext trusted
        try {
            if (!paired()) {
                val name = "filet-" + java.util.UUID.randomUUID().toString().take(8)
                val password = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
                val opened = runCatching { client.adbWifi(PAIR, name, password) }.getOrElse { "error: " + it.message }
                if (opened != "ok") return@withContext opened
                try {
                    val at = discover(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 12_000) ?: return@withContext "the pairing didn't show on Wi-Fi"
                    val adb = FiletAdb.of(identity())
                    val ok = try {
                        runCatching { adb.pair(at.host, at.port, password) }.getOrDefault(false)
                    } finally {
                        runCatching { adb.close() }
                    }
                    if (!ok) return@withContext "the pairing was refused"
                    graph()?.prefs?.putString(KEY_PAIRED, "1")
                } finally {
                    runCatching { client.adbWifi(PAIR_STOP) }
                }
            }
            graph()?.prefs?.putString(KEY_SELF, "1")
            noteWifi()
            null
        } finally {
            owner.wirelessDebugging(false)
        }
    }

    /** A pairing code typed into the notification. */
    fun onCode(code: String) {
        waiting?.complete(code.filter(Char::isDigit))
    }

    /** A pairing code typed into Set up. */
    fun codeFromSetup(code: String) {
        if (noticeOn()) ElevatedNotices.pairingWith(app)
        onCode(code)
    }

    val waitingForCode: Boolean get() = waiting?.isActive == true

    /** The Wi-Fi the last start was on when it ended, null for none. */
    @Volatile
    var lastWifi: android.net.Network? = null
        private set

    /** Note the Wi-Fi the phone is on as one it starts on. */
    fun noteWifi() {
        val mark = WifiNow.network(app)?.let { WifiNow.mark(app, it) } ?: return
        graph()?.prefs?.let { it.putString(KEY_SEEN, WifiNow.remember(it.getString(KEY_SEEN), mark)) }
    }

    /** Whether any Wi-Fi was ever noted: none on a phone set up before they were. */
    val notedAny: Boolean get() = !graph()?.prefs?.getString(KEY_SEEN).isNullOrEmpty()

    /**
     * Null when the service was started, else why not, in words to show. [step] names what it is
     * doing now. What to do next is [WifiPlan]'s to say; this only looks, switches and asks.
     *
     * Only an [asked] start, one somebody pressed, on a phone with the [screens] for it, may wait
     * for a code or leave Android's question about a new Wi-Fi up.
     */
    suspend fun start(step: (String) -> Unit, asked: Boolean, screens: Boolean): String? = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT < ElevatedRoute.WIRELESS_SDK) return@withContext WifiPlan.Why.OLD_ANDROID.words
        val adb = FiletAdb.of(identity()).apply {
            setThrowOnUnauthorised(true)
            setTimeout(CONNECT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        var ours = owner.keepsWirelessDebugging()
        var started = false
        var leaveOn = false
        var typed = false
        var since = SystemClock.elapsedRealtime()
        var net = WifiNow.network(app)
        val hadWifi = net != null
        var heard = WifiPlan.Heard.NOT_YET
        var looks = 0
        var switches = 0
        var refusals = 0
        try {
            while (true) {
                val here = WifiNow.network(app)
                lastWifi = here
                if (here != null && here != net) {
                    // Another Wi-Fi than the one it began on: nothing learned there holds here.
                    net = here
                    heard = WifiPlan.Heard.NOT_YET
                    looks = 0
                    switches = 0
                }
                val mark = here?.let { WifiNow.mark(app, it) }
                val next = WifiPlan.next(
                    WifiPlan.Facts(
                        asked = asked,
                        wifi = here != null,
                        hadWifi = hadWifi,
                        knownWifi = WifiNow.known(graph()?.prefs?.getString(KEY_SEEN), mark),
                        screens = screens,
                        paired = paired(),
                        mayToggle = owner.mayToggleWirelessDebugging(),
                        on = owner.wirelessDebuggingOn(),
                        ours = ours,
                        heard = heard,
                        looks = looks,
                        switches = switches,
                        refusals = refusals,
                        spentMs = SystemClock.elapsedRealtime() - since,
                    ),
                )
                android.util.Log.i(TAG, "wifi start: $next after $heard, looks $looks, switches $switches, asked $asked")
                when (next) {
                    is WifiPlan.Next.End -> {
                        // The key is no use any more: the next start from the PC, or the next code, pairs again.
                        if (next.why == WifiPlan.Why.PAIR_AGAIN || next.why == WifiPlan.Why.PAIR_AGAIN_PC) forgetPairing()
                        if (next.why == WifiPlan.Why.ALLOW_HERE && asked) {
                            ElevatedNotices.allowThisWifi(app)
                            // Left on while Android's question is up; switching it off would take the question away.
                            leaveOn = true
                        }
                        if (typed) ElevatedNotices.pairResult(app, next.why.words)
                        return@withContext next.why.words
                    }
                    WifiPlan.Next.AskCode -> {
                        if (refusals > 0) forgetPairing()
                        askForCodes(adb, step)?.let { return@withContext it }
                        typed = true
                        heard = WifiPlan.Heard.NOT_YET
                        looks = 0
                        refusals = 0
                        // Minutes may have gone into the code; the search's own time starts now.
                        since = SystemClock.elapsedRealtime()
                        step("Starting")
                    }
                    WifiPlan.Next.SwitchOn, WifiPlan.Next.SwitchAgain -> {
                        step("Turning on Wireless debugging")
                        if (next == WifiPlan.Next.SwitchAgain) {
                            owner.wirelessDebugging(false)
                            // off and on again. the oldest fix there is
                            delay(OFF_MS)
                        }
                        if (owner.wirelessDebugging(true)) ours = true
                        switches++
                        // Android answers a Wi-Fi it doesn't trust by switching it straight back.
                        delay(SETTLE_MS)
                    }
                    is WifiPlan.Next.Look -> {
                        if (!typed) step("Looking for Wireless debugging")
                        val at = discover(AdbMdns.SERVICE_TYPE_TLS_CONNECT, next.ms) { owner.wirelessDebuggingOn() && WifiNow.network(app) == net }
                        val said = when {
                            at != null -> connectAndStart(adb, at)
                            !owner.wirelessDebuggingOn() -> WifiPlan.Heard.SWITCHED_BACK
                            else -> WifiPlan.Heard.SILENT
                        }
                        if (said == null) {
                            started = true
                            if (mark != null) graph()?.prefs?.let { it.putString(KEY_SEEN, WifiNow.remember(it.getString(KEY_SEEN), mark)) }
                            if (typed) ElevatedNotices.pairResult(app, null)
                            return@withContext null
                        }
                        heard = said
                        looks++
                        refusals = if (said == WifiPlan.Heard.REFUSED) refusals + 1 else 0
                        if (at != null) delay(AGAIN_MS)
                    }
                }
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } finally {
            runCatching { adb.close() }
            waiting = null
            // Never left on by Filet: switched on for this start and the start didn't happen.
            if (ours && !started && !leaveOn) owner.wirelessDebugging(false)
        }
    }

    /**
     * Pair by codes typed into Set up or the notification, until one works. Null once paired, else
     * why it ended. A wrong code, or one typed while Android's pairing box was closed, waits for
     * the next rather than ending the start.
     */
    private suspend fun askForCodes(adb: FiletAdb, step: (String) -> Unit): String? {
        var wait = WAIT_CODE
        var tries = 0
        while (true) {
            note = if (wait == WAIT_CODE) null else "$wait."
            step(wait)
            val code = awaitCode() ?: return "No pairing code came. Press Start to try again."
            step("Pairing")
            val pairing = discover(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 15_000)
            val ok = pairing != null && runCatching { runInterruptible { adb.pair(pairing.host, pairing.port, code) } }.getOrDefault(false)
            currentCoroutineContext().ensureActive()
            if (ok) break
            if (++tries >= MAX_TRIES) {
                return ElevatedNotices.pairResult(
                    app,
                    if (pairing == null) "Open Pair device with pairing code first, then type its code." else "That code didn't pair. Tap Pair device with pairing code again for a new one.",
                )
            }
            wait = if (pairing == null) WAIT_OPEN else WAIT_NEW
        }
        graph()?.prefs?.putString(KEY_PAIRED, "1")
        return null
    }

    private fun forgetPairing() {
        graph()?.prefs?.putString(KEY_PAIRED, null)
        graph()?.prefs?.putString(KEY_SELF, null)
    }

    /**
     * Connect to adb [at] and run the start line. Null when the service started, else what came of it.
     *
     * Bug identified here: the connection and the shell's answer were waited for without a limit, on
     * a thread a Cancel couldn't reach. An adbd that took the connection and then restarted held the
     * start for good, and every later start waited behind it.
     */
    private suspend fun connectAndStart(adb: FiletAdb, at: Found): WifiPlan.Heard? {
        val said = runLine(adb, at)
        // The service itself is the answer that counts, not the line's text: a start that worked was taken
        // for a failed one when that text got lost, and the service was started over, up to four times.
        return if (said == WifiPlan.Heard.NO_ANSWER && owner.upWithin(UP_ANYWAY_MS)) null else said
    }

    private suspend fun runLine(adb: FiletAdb, at: Found): WifiPlan.Heard? = try {
        val line = ElevatedStart.command(app.applicationInfo.sourceDir, app.packageName, ElevatedStart.Source.WIRELESS)
        val said = withTimeoutOrNull(ANSWER_MS) {
            // The phone's own loopback: the Wi-Fi address goes away with the Wi-Fi, adbd listens on both.
            runInterruptible { if (adb.connect(LOOPBACK, at.port)) adb.shell(line) else null }
        }
        if (said?.contains("filet-elevated-started") == true) null else WifiPlan.Heard.NO_ANSWER
    } catch (e: CancellationException) {
        throw e
    } catch (e: AdbPairingRequiredException) {
        WifiPlan.Heard.REFUSED
    } catch (e: io.github.muntashirakon.adb.AdbAuthenticationFailedException) {
        WifiPlan.Heard.REFUSED
    } catch (e: Exception) {
        // A Cancel can surface as the stream's own error.
        currentCoroutineContext().ensureActive()
        WifiPlan.Heard.NO_ANSWER
    } finally {
        runCatching { adb.disconnect() }
    }

    private suspend fun awaitCode(): String? {
        val wait = CompletableDeferred<String>()
        waiting = wait
        if (noticeOn()) ElevatedNotices.pairing(app, note)
        return try {
            // five minutes to type six numbers
            withTimeoutOrNull(5 * 60_000L) { wait.await() }?.takeIf { it.length == 6 }
                .also { if (it == null) ElevatedNotices.clearPairing(app) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Cancelled while waiting: the reply box would otherwise sit there unanswered.
            ElevatedNotices.clearPairing(app)
            throw e
        }
    }

    private class Found(val host: String, val port: Int)

    /**
     * The phone's own adb service of [type], within [timeoutMs] and only while [stillWorth] it. Other
     * phones on the Wi-Fi are left out.
     *
     * Two ways side by side, the first to know wins: what adbd announces over the Wi-Fi, and the port
     * looked for on the phone itself ([AdbPort]). Some phones never let an app in the background hear the
     * announcement. The pairing service can't be told from others by asking, so it is only listened for.
     */
    private suspend fun discover(type: String, timeoutMs: Long, stillWorth: () -> Boolean = { true }): Found? = coroutineScope {
        val found = CompletableDeferred<Found>()
        val mdns = AdbMdns(app, type) { host: InetAddress?, port: Int ->
            if (port > 0) found.complete(Found(host?.hostAddress ?: "127.0.0.1", port))
        }
        val asking = if (type != AdbMdns.SERVICE_TYPE_TLS_CONNECT) null else launch(Dispatchers.IO) {
            while (isActive && !found.isCompleted) {
                // Its threads ask as well, so a look that was called off ends with the next port.
                val port = try {
                    runInterruptible { AdbPort.find { isActive && !found.isCompleted } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // No threads left to give: hearing it over the Wi-Fi goes on by itself.
                    android.util.Log.w(TAG, "wifi start: couldn't look on the phone", e)
                    return@launch
                }
                if (port > 0 && found.complete(Found(LOOPBACK, port))) android.util.Log.i(TAG, "wifi start: found on the phone itself")
                delay(ASK_AGAIN_MS)
            }
        }
        mdns.start()
        try {
            withTimeoutOrNull(timeoutMs) {
                while (true) {
                    withTimeoutOrNull(CHECK_MS) { found.await() }?.let { return@withTimeoutOrNull it }
                    if (!stillWorth()) return@withTimeoutOrNull null
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
        } finally {
            asking?.cancel()
            mdns.stop()
        }
    }

    private fun onWifi(): Boolean = WifiNow.network(app) != null

    private fun identity(): FiletAdb.Identity {
        files().readAdbIdentity()?.let { (key, cert) -> return FiletAdb.Identity(key, cert) }
        val made = FiletAdb.newIdentity()
        files().writeAdbIdentity(made.key, made.cert)
        graph()?.prefs?.putString(KEY_PAIRED, null)
        return made
    }

    private fun graph() = runCatching { FiletApp.graphOf(app) }.getOrNull()
    private fun files() = graph()?.files ?: dev.niccc2007.filet.data.AppFiles(app)

    companion object {
        const val KEY_PAIRED = "elevated.paired"
        const val KEY_NOTICE = "elevated.pairNotice"
        const val KEY_SCREEN = "elevated.hasPairScreen"

        /** The steps a start shows while it waits for a code; Set up shows its code box on these. */
        const val WAIT_CODE = "Waiting for the pairing code"
        const val WAIT_NEW = "That code didn't pair. Waiting for a new one"
        const val WAIT_OPEN = "The pairing code wasn't open. Waiting for a new one"

        fun asksCode(step: String?): Boolean = step == WAIT_CODE || step == WAIT_NEW || step == WAIT_OPEN

        /** Codes tried before a start gives up. */
        private const val MAX_TRIES = 5

        /** The Wi-Fis it has started on, as marks ([WifiNow.mark]). */
        const val KEY_SEEN = "elevated.wifiSeen"

        private const val TAG = "filet-elevated"
        private const val LOOPBACK = "127.0.0.1"
        private const val CONNECT_MS = 6_000L
        private const val ANSWER_MS = 12_000L
        private const val UP_ANYWAY_MS = 3_000L
        private const val CHECK_MS = 400L
        private const val ASK_AGAIN_MS = 1_000L
        private const val SETTLE_MS = 400L
        private const val OFF_MS = 700L
        private const val AGAIN_MS = 600L
        const val KEY_SELF = "elevated.selfWifi"

        private const val SUPPORTED = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.SUPPORTED
        private const val TRUST = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.TRUST
        private const val PAIR = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.PAIR
        private const val PAIR_STOP = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.PAIR_STOP
    }
}

/** What the boot receiver asks before Elevated access starts again after a restart. */
object ElevatedBoot {
    fun onWifi(context: Context): Boolean = WifiNow.network(context) != null
}
