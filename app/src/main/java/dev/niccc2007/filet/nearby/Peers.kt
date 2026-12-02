package dev.niccc2007.filet.nearby

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/** How a peer was found. Shown on the row, because it is the first diagnostic when a
 *  transfer fails - and because it teaches that Wi-Fi Direct exists. */
enum class FoundBy { MDNS, MANUAL, PAIRED }

data class Peer(
    val uuid: String,
    val name: String,
    val model: String,
    val host: String,
    val port: Int,
    val foundBy: FoundBy,
    val lastSeen: Long,
    val paired: Boolean,
    val reachable: Boolean = true,
    /**
     * Every announcement name this phone is still heard under, [uuid] included while its own
     * record lives; empty means [uuid] alone. One phone can be heard under several: mDNS renames
     * an announcement that clashes with a record still alive on the network ("Filet-X (2)"), and
     * those rows are folded into this one ([PeerList.found]).
     */
    val aliases: Set<String> = emptySet(),
) {
    val label: String get() = name.ifEmpty { host }
    /** The announcement names this row answers to. */
    val heardAs: Set<String> get() = aliases.ifEmpty { setOf(uuid) }
    val base: String get() = "http://" + NetHost.authority(host, port)
}

/**
 * Peers this device has paired with.
 *
 * Pairing is remembered by **UUID plus a shared token**, not by address: a phone changes IP
 * every time it rejoins a network, and a pairing keyed on the address would evaporate.
 */
object PairedPeers {

    private const val PREF = "filet-peers"
    private const val KEY = "paired"

    fun all(context: Context): List<JSONObject> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getJSONObject(it) }
        }.getOrElse { emptyList() }
    }

    fun isTrusted(context: Context, uuid: String): Boolean =
        all(context).any { it.optString("uuid") == uuid }

    fun tokenFor(context: Context, uuid: String): String? =
        all(context).firstOrNull { it.optString("uuid") == uuid }?.optString("token")

    fun remember(context: Context, uuid: String, name: String, token: String) {
        val list = all(context).filterNot { it.optString("uuid") == uuid }
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        arr.put(JSONObject().put("uuid", uuid).put("name", name).put("token", token).put("at", System.currentTimeMillis()))
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun forget(context: Context, uuid: String) {
        val arr = JSONArray()
        all(context).filterNot { it.optString("uuid") == uuid }.forEach { arr.put(it) }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    /**
     * This instance's identity.
     *
     * Generated per install rather than derived from the signing key: per-install is the more
     * private of the two options in NEARBY.md §7, and the cost - a reinstall loses existing
     * pairings - is a one-time re-pair rather than a privacy property given away forever.
     */
    fun selfUuid(context: Context): String {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        sp.getString("self", null)?.let { return it }
        val id = UUID.randomUUID().toString()
        sp.edit().putString("self", id).apply()
        return id
    }

    fun selfName(context: Context): String {
        val sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return sp.getString("selfName", null)
            ?: (android.os.Build.MODEL ?: "Android").also { sp.edit().putString("selfName", it).apply() }
    }

    /**
     * The name this phone is announced by on the network, and so the id other phones know it by:
     * its Devices row, its pairing and its pushes all go by it.
     */
    fun serviceName(context: Context): String = "Filet-" + selfName(context).take(20)

    fun setSelfName(context: Context, name: String) =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("selfName", name).apply()

    fun newToken(): String {
        val b = ByteArray(24)
        SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    /**
     * The four-digit short authentication string shown on both screens.
     *
     * Trust-on-first-use over a self-signed certificate is MITM-able on a hostile network.
     * Deriving a code from both UUIDs and the session token means a machine in the middle
     * would have to make two different pairs of numbers agree, which it cannot.
     */
    fun shortCode(uuidA: String, uuidB: String, token: String): String {
        val ordered = listOf(uuidA, uuidB).sorted()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((ordered[0] + ordered[1] + token).toByteArray())
        val n = ((digest[0].toInt() and 0xFF) shl 8 or (digest[1].toInt() and 0xFF)) % 10000
        return "%04d".format(n)
    }
}

/**
 * The rows of the Filets-nearby list as announcements come and go. Pure, so the rules that once
 * kept a gone phone on screen are tested away from Android.
 *
 * Bug identified here: a phone that stopped announcing (its Filet minimised with the inbox shut,
 * its Wi-Fi off, its Filet killed) stayed in the list. `onServiceLost` compared the row's NAME,
 * which has the `Filet-` prefix taken off, with the announcement's service name, which keeps it,
 * so the two never matched and nothing was ever removed. A row is keyed by the service name
 * ([Peer.uuid]); removal goes by that key now.
 */
internal object PeerList {

    /** The suffix mDNS adds to an announcement whose name clashed: "Filet-X (2)" (RFC 6762 §9). */
    private val RENAMED = Regex(""" \(\d+\)$""")

    /** [service] without a clash suffix: "Filet-X (3)" is "Filet-X". */
    fun plain(service: String): String = service.replace(RENAMED, "")

    /**
     * [peer] heard or looked up again. It replaces every row it is the same phone as: one with
     * the same name, or one heard at the same address, which on a local network is one phone.
     *
     * Bug identified here: a phone that announced again while its old record was still alive was
     * renamed by mDNS to "Filet-X (2)", then "Filet-X (3)", and each name became a row of its
     * own. The copies read as new phones with Pair, because pairing is looked up by the name, so
     * the paired phone was listed three times and two of them looked like strangers. The row
     * keeps the paired name when one of its names is paired, otherwise the name without a clash
     * suffix, which is the name the phone sends under; the address, port and time come from the
     * newest answer. Folding goes by address and never by the name alone: two phones of the same
     * model both announce "Filet-<model>" and must stay two rows.
     */
    fun found(peers: List<Peer>, peer: Peer): List<Peer> {
        if (peer.foundBy == FoundBy.MANUAL) {
            return (peers.filterNot { it.uuid == peer.uuid } + peer).sortedBy { it.label.lowercase() }
        }
        val same = peers.filter {
            it.foundBy != FoundBy.MANUAL && (peer.uuid in it.heardAs || it.host == peer.host)
        }
        val all = same + peer
        val keep = all.firstOrNull { it.paired }
            ?: all.firstOrNull { it.uuid == plain(it.uuid) }
            ?: peer
        val row = peer.copy(
            uuid = keep.uuid,
            name = keep.name,
            foundBy = keep.foundBy,
            paired = keep.paired,
            aliases = all.flatMapTo(LinkedHashSet()) { it.heardAs },
        )
        return (peers.filterNot { it in same } + row).sortedBy { it.label.lowercase() }
    }

    /**
     * The announcement [serviceName] went away. A row typed in by hand never came from one. A
     * row heard under several names leaves only when the last of them has gone.
     */
    fun lost(peers: List<Peer>, serviceName: String): List<Peer> = peers.mapNotNull { p ->
        val left = p.heardAs - serviceName
        when {
            p.foundBy == FoundBy.MANUAL || serviceName !in p.heardAs -> p
            left.isEmpty() -> null
            // Still heard under another name. The key stays, paired name and all; only the
            // names it is heard under shrink.
            else -> p.copy(aliases = left)
        }
    }

    /** [serviceName] answered a fresh round of announcements: its row is current as of [now]. */
    fun heard(peers: List<Peer>, serviceName: String, now: Long): List<Peer> =
        peers.map { if (serviceName in it.heardAs) it.copy(lastSeen = now) else it }

    /**
     * A fresh scan starts from nothing heard. What an earlier scan collected is not evidence a
     * phone is still there: its Filet may have closed, or it may be on another address. Rows
     * typed in by hand stay; nothing re-announces them.
     */
    fun fresh(peers: List<Peer>): List<Peer> = peers.filter { it.foundBy == FoundBy.MANUAL }

    /**
     * After a round of announcements asked for at [roundAt], the rows that did not answer it are
     * gone. A goodbye packet can be lost (a phone dropping off Wi-Fi sends none), so this sweep is
     * what makes such a phone leave the list at all. Rows typed in by hand stay.
     */
    fun sweep(peers: List<Peer>, roundAt: Long): List<Peer> =
        peers.filter { it.foundBy == FoundBy.MANUAL || it.lastSeen >= roundAt }
}

/**
 * mDNS discovery, on Android's own `NsdManager`.
 *
 * `NsdManager` rather than jmdns: it is in the platform, and a bundled mDNS stack on Android is
 * a well-known source of battery complaints. It does NOT reliably hold the multicast lock, which
 * this comment once claimed; [MulticastHold] does that, only while scanning or announcing.
 *
 * This finds peers on a shared network. It does **not** work through AP client isolation -
 * which most hotel and many hotspot networks enable - and that failure is diagnosable rather
 * than mysterious: mDNS finds the peer, TCP then refuses. [DiscoveryState.isolationSuspected]
 * carries that signal so the UI can say what is actually wrong.
 */
class NearbyDiscovery(private val context: Context) {

    data class DiscoveryState(
        val scanning: Boolean = false,
        val advertising: Boolean = false,
        val peers: List<Peer> = emptyList(),
        val isolationSuspected: Boolean = false,
        val error: String? = null,
    )

    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val _state = MutableStateFlow(DiscoveryState())
    val state: StateFlow<DiscoveryState> = _state.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null

    /** The port last announced, so a network move can announce it again with fresh addresses. */
    @Volatile private var advertisedPort = 0

    /** Announce again on the same port, after a network move; nothing when nothing was announced. */
    fun readvertise() {
        advertisedPort.takeIf { it > 0 && registrationListener != null }?.let(::advertise)
    }

    fun advertise(port: Int) {
        val manager = nsd ?: return
        advertisedPort = port
        // An announcement nobody can hear: Android 17 refuses the local network without the
        // permission. See LocalNetwork.
        if (!LocalNetwork.allowed(context)) return
        // Bug identified here: announcing again meant unregistering and registering in the same
        // breath. The old record was still alive when the new one probed for its name, so mDNS
        // renamed it "Filet-X (2)", and every other phone listed this one twice. The new record
        // now goes up once the old one has said goodbye, or after [REANNOUNCE_WAIT_MS] if that
        // callback never comes.
        // Already waiting for a goodbye: the newest port is the one that goes up.
        if (waitingPort > 0) {
            waitingPort = port
            return
        }
        val old = registrationListener
        if (old != null) {
            val turn = ++announceTurn
            registrationListener = null
            waitingPort = port
            runCatching { manager.unregisterService(old) }.onFailure { waitingPort = 0; register(manager, port) }
            handler.postDelayed({ if (turn == announceTurn) registerWaiting() }, REANNOUNCE_WAIT_MS)
            return
        }
        register(manager, port)
    }

    /** The port waiting for the old record's goodbye before it is announced; 0 when none. */
    @Volatile private var waitingPort = 0

    /** Which re-announcement a delayed fallback belongs to, so a later one cancels it. */
    @Volatile private var announceTurn = 0

    private fun registerWaiting() {
        val manager = nsd ?: return
        val port = waitingPort.takeIf { it > 0 } ?: return
        waitingPort = 0
        if (registrationListener == null) register(manager, port)
    }

    private fun register(manager: NsdManager, port: Int) {
        val info = NsdServiceInfo().apply {
            serviceName = PairedPeers.serviceName(context)
            serviceType = SERVICE_TYPE
            this.port = port
            dev.niccc2007.filet.webdav.NsdPick.announceOwnIpv4(this)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                _state.value = _state.value.copy(advertising = true)
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
                _state.value = _state.value.copy(advertising = false, error = "Could not announce on this network.")
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {
                _state.value = _state.value.copy(advertising = false)
                // The goodbye this re-announcement waited for.
                handler.post { registerWaiting() }
            }
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {
                handler.post { registerWaiting() }
            }
        }
        registrationListener = listener
        MulticastHold.hold(context, "nearby.ads", true)
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    fun stopAdvertising() {
        val manager = nsd ?: return
        waitingPort = 0
        announceTurn++
        registrationListener?.let { runCatching { manager.unregisterService(it) } }
        registrationListener = null
        MulticastHold.hold(context, "nearby.ads", false)
        _state.value = _state.value.copy(advertising = false)
    }

    /**
     * How many screens want the scan. The Share page and the fast share dialog over it both start
     * one; without counting, closing the dialog stopped the page's scan under it, and the page's
     * list then froze at whatever it had heard. The same fault and fix as `DavBeacon.startScan`.
     */
    private val scanners = java.util.concurrent.atomic.AtomicInteger(0)
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Listen for Filets nearby, balanced with [stopScan]. The first caller starts from nothing
     * heard ([PeerList.fresh]); while anyone is listening, the listener is rebuilt every
     * [HEAL_EVERY_MS] and the rows that did not answer that round are dropped ([PeerList.sweep]).
     */
    fun startScan() {
        // Not the first: a scan is already running for someone else (the Share page under a
        // fast share). The newcomer still gets a round of its own at once, so what it lists was
        // heard now and not whenever that scan began.
        if (scanners.incrementAndGet() != 1) {
            rescan()
            return
        }
        _state.update { it.copy(peers = PeerList.fresh(it.peers), isolationSuspected = false) }
        MulticastHold.hold(context, "nearby.scan", true)
        beginScan()
    }

    /** Give up this caller's interest; the scan stops when it was the last. */
    fun stopScan() {
        if (scanners.updateAndGet { (it - 1).coerceAtLeast(0) } > 0) return
        handler.removeCallbacks(heal)
        handler.removeCallbacks(sweepRound)
        endScan()
        MulticastHold.hold(context, "nearby.scan", false)
    }

    /**
     * A round now, asked for by hand (Rescan, a refresh) or by a second screen joining a scan:
     * the listener rebuilt, and the rows that do not answer within [SWEEP_GRACE_MS] swept. Does
     * nothing when no one is scanning: it never starts a scan by itself.
     *
     * Bug identified here: a refresh of the Share page called [startScan] with no [stopScan] to
     * match, so every refresh left the count one higher for good. The scan then never stopped,
     * and a later fast share was never the first caller, so it never started fresh and showed
     * whatever had been heard before.
     */
    fun rescan() {
        if (scanners.get() <= 0) return
        handler.removeCallbacks(heal)
        handler.post(heal)
    }

    /**
     * A round of announcements, asked for by rebuilding the listener: NSD answers a new listener
     * with every service on the network, so a phone that is still there is heard again and one
     * that left without a goodbye is not.
     */
    private val heal = Runnable {
        if (scanners.get() > 0 && LocalNetwork.allowed(context)) {
            roundAt = System.currentTimeMillis()
            endScan()
            beginScan()
            handler.removeCallbacks(sweepRound)
            handler.postDelayed(sweepRound, SWEEP_GRACE_MS)
        }
    }

    private val sweepRound = Runnable {
        if (scanners.get() > 0) _state.update { it.copy(peers = PeerList.sweep(it.peers, roundAt)) }
    }

    @Volatile private var roundAt = 0L

    private fun beginScan() {
        val manager = nsd ?: run {
            _state.value = _state.value.copy(error = "This device has no network service discovery.")
            return
        }
        // No permission, no listener: without it, Android 17 answers one with its device picker.
        // See LocalNetwork. Nearby asks for it before it scans.
        if (!LocalNetwork.allowed(context)) return
        handler.removeCallbacks(heal)
        handler.postDelayed(heal, HEAL_EVERY_MS)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {
                _state.value = _state.value.copy(scanning = true, error = null)
            }
            override fun onDiscoveryStopped(type: String) {
                _state.value = _state.value.copy(scanning = false)
            }
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                _state.value = _state.value.copy(scanning = false, error = "Discovery failed ($code).")
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                // Our own advertisement comes back to us; showing yourself in the peer list
                // is the first thing every implementation gets wrong.
                if (info.serviceName.contains(PairedPeers.selfName(context))) return
                // Answering this round is what keeps a row past the sweep, even when the lookup
                // below collides with another and fails.
                _state.update { it.copy(peers = PeerList.heard(it.peers, info.serviceName, System.currentTimeMillis())) }
                resolve(manager, info, tries = 0)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                _state.update { it.copy(peers = PeerList.lost(it.peers, info.serviceName)) }
            }
        }
        discoveryListener = listener
        runCatching { manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun endScan() {
        val manager = nsd ?: return
        discoveryListener?.let { runCatching { manager.stopServiceDiscovery(it) } }
        discoveryListener = null
        _state.update { it.copy(scanning = false) }
    }

    /**
     * Listen again from scratch after this device changed network - a scan that was running, and
     * only that. What was heard on the old network is forgotten: those addresses are not this
     * network's.
     *
     * Bug identified here (issue #38): a network change STARTED peer discovery, whether Nearby
     * had been opened or not, and on Android 17 every start without the permission is the
     * system's device picker over whatever screen was up.
     */
    fun restartScan() {
        if (scanners.get() <= 0) return
        endScan()
        _state.update { it.copy(peers = PeerList.fresh(it.peers), isolationSuspected = false) }
        beginScan()
    }

    /**
     * Look [info] up. Before Android 14 NSD resolves one service at a time and refuses a second
     * with FAILURE_ALREADY_ACTIVE; several phones announcing at once then lost all but the first
     * lookup, and those phones never reached the list. A refused lookup is tried again shortly.
     */
    private fun resolve(manager: NsdManager, info: NsdServiceInfo, tries: Int) {
        @Suppress("DEPRECATION")
        manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                if (code == NsdManager.FAILURE_ALREADY_ACTIVE && tries < RESOLVE_TRIES && scanners.get() > 0) {
                    handler.postDelayed({ runCatching { resolve(manager, info, tries + 1) } }, RESOLVE_RETRY_MS * (tries + 1))
                }
            }
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                // Every address the lookup offered, and the shared rule picks: an IPv4 address on
                // this network first. Taking `host` as given took whichever came first, which
                // since Android 14 can be an IPv6 one - see NetHost.authority.
                val host = dev.niccc2007.filet.webdav.NsdPick.address(resolved) ?: return
                val uuid = resolved.serviceName
                val peer = Peer(
                    uuid = uuid,
                    name = resolved.serviceName.removePrefix("Filet-"),
                    model = "",
                    host = host,
                    port = resolved.port,
                    foundBy = if (PairedPeers.isTrusted(context, uuid)) FoundBy.PAIRED else FoundBy.MDNS,
                    lastSeen = System.currentTimeMillis(),
                    paired = PairedPeers.isTrusted(context, uuid),
                )
                _state.update { it.copy(peers = PeerList.found(it.peers, peer)) }
            }
        })
    }

    /**
     * Look [peer] up again, for a push that found nothing at its address: a phone that rejoined
     * the Wi-Fi has a new one, and the record heard before still names the old. The fresh answer
     * replaces the row, keyed by the same name.
     */
    fun refresh(peer: Peer) {
        val manager = nsd ?: return
        if (peer.foundBy == FoundBy.MANUAL || !LocalNetwork.allowed(context)) return
        // Every name the phone was heard under: the one the row is keyed by may be the record
        // that went stale.
        for (name in peer.heardAs) {
            val info = NsdServiceInfo().apply {
                serviceName = name
                serviceType = SERVICE_TYPE
            }
            runCatching { resolve(manager, info, tries = 0) }
        }
    }

    /** Record a peer typed in by hand, for the case where discovery cannot work at all. */
    fun addManual(host: String, port: Int) {
        val peer = Peer(
            uuid = "manual:$host:$port",
            name = host,
            model = "",
            host = host,
            port = port,
            foundBy = FoundBy.MANUAL,
            lastSeen = System.currentTimeMillis(),
            paired = false,
        )
        _state.value = _state.value.copy(
            peers = (_state.value.peers.filterNot { it.uuid == peer.uuid } + peer)
        )
    }

    fun markUnreachable(uuid: String) {
        _state.value = _state.value.copy(
            peers = _state.value.peers.map { if (it.uuid == uuid) it.copy(reachable = false) else it },
            // Found on mDNS but refusing TCP is the signature of AP client isolation, not of
            // a broken app - and saying so is the difference between a bug report and a fix.
            isolationSuspected = true,
        )
    }

    private companion object {
        const val SERVICE_TYPE = "_filet._tcp."
        /** A fresh round of announcements this often while a list is on screen. */
        const val HEAL_EVERY_MS = 30_000L
        /** How long a round has to answer before the rows that did not are dropped. */
        const val SWEEP_GRACE_MS = 6_000L
        const val RESOLVE_TRIES = 3
        const val RESOLVE_RETRY_MS = 400L
        /** How long a re-announcement waits for the old record's goodbye before going ahead. */
        const val REANNOUNCE_WAIT_MS = 1_500L
    }
}
