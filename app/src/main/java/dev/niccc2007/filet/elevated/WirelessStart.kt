package dev.niccc2007.filet.elevated

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.adb.FiletAdb
import dev.niccc2007.filet.vfs.elevated.ElevatedStart
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import java.net.InetAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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

    /**
     * Null when the service was started, else why not. [step] names what it is doing now. With no
     * [screens] (a phone paired by [selfPair]) it never waits for a code or points at Android's
     * question about the Wi-Fi: neither exists there.
     */
    suspend fun start(step: (String) -> Unit, screens: Boolean = true): String? = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT < ElevatedRoute.WIRELESS_SDK) return@withContext "Wireless debugging needs Android 11 or later."
        if (!onWifi()) return@withContext "Join a Wi-Fi network first. Android runs Wireless debugging only on Wi-Fi, not on mobile data or the phone's own hotspot."
        val switchedOn = !owner.wirelessDebuggingOn() && owner.wirelessDebugging(true)
        val adb = FiletAdb.of(identity()).apply { setThrowOnUnauthorised(true) }
        var started = false
        var asking = false
        try {
            if (switchedOn) step("Turning on Wireless debugging")
            step("Looking for Wireless debugging")
            val first = if (paired()) connectAndStart(adb) else Outcome.NEEDS_PAIRING
            if (first == Outcome.STARTED) return@withContext null.also { started = true }
            if (!screens) {
                if (first == Outcome.NEEDS_PAIRING) graph()?.prefs?.putString(KEY_SELF, null)
                return@withContext "This Wi-Fi isn't set up yet: start it from Filet Desktop once while on it."
            }
            if (first == Outcome.NOT_FOUND && paired() && switchedOn) {
                // Switched on by Filet and still not there: Android is asking about this Wi-Fi.
                ElevatedNotices.allowThisWifi(app)
                // Left on while Android's question is up; switching it off would take the question away.
                asking = true
                return@withContext "Android asks once for each new Wi-Fi before Wireless debugging runs on it. Tap Always allow, then press Start."
            }
            // A wrong code, or one typed while Android's pairing box was closed, waits for the next
            // rather than ending the start: Set up and the notification both keep asking.
            var wait = WAIT_CODE
            var tries = 0
            while (true) {
                note = if (wait == WAIT_CODE) null else "$wait."
                step(wait)
                val code = awaitCode() ?: return@withContext "No pairing code came. Press Start to try again."
                step("Pairing")
                val pairing = discover(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 15_000)
                val ok = pairing != null && runCatching { adb.pair(pairing.host, pairing.port, code) }.getOrDefault(false)
                if (ok) break
                if (++tries >= MAX_TRIES) {
                    return@withContext ElevatedNotices.pairResult(
                        app,
                        if (pairing == null) "Open Pair device with pairing code first, then type its code." else "That code didn't pair. Tap Pair device with pairing code again for a new one.",
                    )
                }
                wait = if (pairing == null) WAIT_OPEN else WAIT_NEW
            }
            graph()?.prefs?.putString(KEY_PAIRED, "1")
            step("Starting")
            when (connectAndStart(adb)) {
                Outcome.STARTED -> {
                    started = true
                    ElevatedNotices.pairResult(app, null)
                    null
                }
                else -> ElevatedNotices.pairResult(app, "Paired, but Filet couldn't connect. Check Wireless debugging is on, then press Start.")
            }
        } finally {
            runCatching { adb.close() }
            waiting = null
            // Never left on by Filet: switched on for this start and the start didn't happen.
            if (switchedOn && !started && !asking) owner.wirelessDebugging(false)
        }
    }

    private enum class Outcome { STARTED, NEEDS_PAIRING, NOT_FOUND }

    private suspend fun connectAndStart(adb: FiletAdb): Outcome {
        val at = discover(AdbMdns.SERVICE_TYPE_TLS_CONNECT, 8_000) ?: return Outcome.NOT_FOUND
        return try {
            if (!adb.connect(at.host, at.port)) return Outcome.NEEDS_PAIRING
            val line = ElevatedStart.command(app.applicationInfo.sourceDir, app.packageName, ElevatedStart.Source.WIRELESS)
            val said = adb.shell(line)
            if (said.contains("filet-elevated-started")) Outcome.STARTED else Outcome.NOT_FOUND
        } catch (e: AdbPairingRequiredException) {
            Outcome.NEEDS_PAIRING
        } catch (e: io.github.muntashirakon.adb.AdbAuthenticationFailedException) {
            Outcome.NEEDS_PAIRING
        } catch (e: Exception) {
            Outcome.NOT_FOUND
        } finally {
            runCatching { adb.disconnect() }
        }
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

    /** The phone's own adb service of [type], within [timeoutMs]. Other phones on the Wi-Fi are left out. */
    private suspend fun discover(type: String, timeoutMs: Long): Found? {
        val found = CompletableDeferred<Found>()
        val mdns = AdbMdns(app, type) { host: InetAddress?, port: Int ->
            if (port > 0) found.complete(Found(host?.hostAddress ?: "127.0.0.1", port))
        }
        mdns.start()
        return try {
            withTimeoutOrNull(timeoutMs) { found.await() }
        } finally {
            mdns.stop()
        }
    }

    private fun onWifi(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.allNetworks.any { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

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
        const val KEY_SELF = "elevated.selfWifi"

        private const val SUPPORTED = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.SUPPORTED
        private const val TRUST = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.TRUST
        private const val PAIR = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.PAIR
        private const val PAIR_STOP = dev.niccc2007.filet.vfs.elevated.ElevatedWire.AdbWifiOp.PAIR_STOP
    }
}

/** What the boot receiver asks before Elevated access starts again after a restart. */
object ElevatedBoot {
    fun onWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val now = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(now)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
}
