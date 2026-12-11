package dev.niccc2007.filet.webdav

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A phone that is hosting says so, and a phone that is looking hears it.
 *
 * ## Why this exists
 *
 * Adding another phone as a remote meant reading an IP off one screen and typing it into another,
 * along with a port and a base path of `/a/<code>`. Every character of that is already known to
 * both devices; the only reason it was being retyped is that neither was saying it out loud.
 *
 * Nearby already advertises `_filet._tcp.` when sharing is on, and that is a different service
 * answering a different question - it carries the Nearby HTTP port and leads to a peer browsed
 * in place. Hosting is a mountable drive, with its own port, its own credential and its own
 * lifetime, so it gets its own service type rather than being crammed into that one as a flag.
 *
 * ## What travels, and what deliberately does not
 *
 * The TXT record carries the base path and what is being shared. **It does not carry the access
 * code.** Broadcasting the password with the address would make the code decorative - anything on
 * the network could mount the phone - and the whole point of the code is that reaching the share
 * takes something the other side was told. Discovery fills in the address; the person supplies the
 * code, once, and it is then remembered like any other connection.
 */
class DavBeacon(private val context: Context) : DavAnnouncer {

    data class State(
        val advertising: Boolean = false,
        val scanning: Boolean = false,
        val hosts: List<DavHost> = emptyList(),
        val error: String? = null,
    )

    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private val _state = MutableStateFlow(State())

    /** Which row each heard name stands for, so a lost duplicate never takes its share's row with it. */
    private val rowOf = ConcurrentHashMap<String, String>()
    val state: StateFlow<State> = _state.asStateFlow()

    /** One registration per share, by share id. Several shares ride one port. */
    private val registrations = ConcurrentHashMap<Long, NsdManager.RegistrationListener>()

    /**
     * The same shares announced again under the standard type, by share id.
     *
     * This is the Filet-to-others direction, and it was missing: the phone announced only
     * `_filet-dav._tcp`, which nothing but Filet has ever heard of. A Mac, a Linux file manager
     * or any ordinary WebDAV client looks for `_webdav._tcp` and therefore could not see a
     * phone that was hosting - the address had to be read off one screen and typed into another,
     * which is the exact problem the beacon exists to remove.
     *
     * Two registrations rather than one of a different type: Filet's own type carries the TXT
     * records the app relies on and other Filets listen for it, so replacing it would fix this
     * direction by breaking the one that worked.
     */
    private val openRegistrations = ConcurrentHashMap<Long, NsdManager.RegistrationListener>()

    /**
     * What each live share announced, kept so it can be announced again.
     *
     * The registration listener alone is not enough to re-register: the platform needs the whole
     * `NsdServiceInfo` back. Without this, reacting to a network change meant asking the server to
     * re-derive every share's details, and the beacon already had them.
     */
    private data class Ad(
        val id: Long,
        val label: String,
        val port: Int,
        val basePath: String,
        val scope: String,
        val writable: Boolean,
        val signIn: Boolean,
    )

    private val ads = ConcurrentHashMap<Long, Ad>()

    /** For retrying a resolve and for the periodic re-scan. Both are delayed work, not loops. */
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var discovery: NsdManager.DiscoveryListener? = null

    /**
     * Announce one share. Called when that share starts.
     *
     * Registered per share rather than once per phone, because the shares are separate things to
     * mount - different roots, different permissions - and a single announcement would make a
     * phone offering three of them look like it offered one.
     */
    // No default on `writable` here: the interface declares it and Kotlin refuses to let an
    // override restate one, because then two declarations would each claim to decide it.
    override fun advertise(
        id: Long,
        label: String,
        port: Int,
        basePath: String,
        scope: String,
        writable: Boolean,
        signIn: Boolean,
    ) {
        val manager = nsd ?: return
        stopAdvertising(id)
        // Not sent without the network permission, which Android 17 refuses until it is given -
        // see LocalNetwork. Still recorded, so the grant announces it: see [readvertiseAll].
        if (!dev.niccc2007.filet.nearby.LocalNetwork.allowed(context)) {
            ads[id] = Ad(id, label, port, basePath, scope, writable, signIn)
            return
        }
        val info = NsdServiceInfo().apply {
            // The label is in the name because the name is the only field a resolver is
            // guaranteed to hand back before the TXT records arrive.
            serviceName = DavDiscovery.serviceName(selfName(), label)
            serviceType = DavDiscovery.SERVICE_TYPE
            this.port = port
            // Attributes rather than a name convention. A service name is one string that every
            // resolver treats differently; TXT records are what DNS-SD has for this.
            setAttribute(DavDiscovery.ATTR_PATH, basePath)
            setAttribute(DavDiscovery.ATTR_SCOPE, scope)
            setAttribute(DavDiscovery.ATTR_WRITE, if (writable) "1" else "0")
            setAttribute(DavDiscovery.ATTR_ID, deviceId(context))
            setAttribute(DavDiscovery.ATTR_SHARE, id.toString())
            if (signIn) setAttribute(DavDiscovery.ATTR_SIGNIN, "1")
            NsdPick.announceOwnIpv4(this)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = refreshAdvertising()
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {
                registrations.remove(id)
                refreshAdvertising()
            }
            override fun onServiceUnregistered(i: NsdServiceInfo) = refreshAdvertising()
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) = Unit
        }
        registrations[id] = listener
        ads[id] = Ad(id, label, port, basePath, scope, writable, signIn)
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
        advertiseOpenly(manager, id, label, port, basePath)
        refreshAdvertising()
    }

    /**
     * Announce the same share under `_webdav._tcp`, for clients that are not Filet.
     *
     * Failure here is deliberately quiet and deliberately separate from the registration above.
     * This one is a courtesy to other software; Filet-to-Filet discovery rides the other type
     * and must not be reported as broken because a second registration of the same port was
     * refused. `path` is the TXT key ordinary WebDAV clients already read, which is why
     * [DavDiscovery.ATTR_PATH] spells it the way it does.
     */
    private fun advertiseOpenly(
        manager: NsdManager,
        id: Long,
        label: String,
        port: Int,
        basePath: String,
    ) {
        val info = NsdServiceInfo().apply {
            serviceName = DavDiscovery.serviceName(selfName(), label)
            serviceType = OPEN_SERVICE_TYPE
            this.port = port
            setAttribute(DavDiscovery.ATTR_PATH, basePath)
            NsdPick.announceOwnIpv4(this)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {
                openRegistrations.remove(id)
            }
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) = Unit
        }
        openRegistrations[id] = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    /**
     * Announce every live share again, because the network moved underneath them.
     *
     * A registration is bound to the interface it was made on. When a device changes network the
     * record keeps naming an address that has stopped existing, so anything looking for the share
     * finds nothing - and the only fix available was stopping and starting hosting by hand, which
     * is precisely what this does automatically. [advertise] withdraws first, so re-calling it IS
     * the stop and start.
     */
    fun readvertiseAll() {
        for (ad in ads.values.toList()) {
            advertise(ad.id, ad.label, ad.port, ad.basePath, ad.scope, ad.writable, ad.signIn)
        }
    }

    /** Withdraw one share's announcement. */
    override fun stopAdvertising(id: Long) {
        val manager = nsd ?: return
        // The record is dropped by the caller's stop, and restored by [advertise] when this is
        // being called as the first half of a re-announcement.
        ads.remove(id)
        registrations.remove(id)?.let { runCatching { manager.unregisterService(it) } }
        openRegistrations.remove(id)?.let { runCatching { manager.unregisterService(it) } }
        refreshAdvertising()
    }

    /** Withdraw everything. */
    fun stopAdvertising() {
        val manager = nsd ?: return
        ads.clear()
        for (id in registrations.keys.toList()) {
            registrations.remove(id)?.let { runCatching { manager.unregisterService(it) } }
        }
        for (id in openRegistrations.keys.toList()) {
            openRegistrations.remove(id)?.let { runCatching { manager.unregisterService(it) } }
        }
        refreshAdvertising()
    }

    private fun refreshAdvertising() {
        val on = registrations.isNotEmpty()
        // Held while announcing too: a host answers queries, and a query is multicast. Without
        // the lock a PC that starts looking after this phone's announcement never hears back.
        dev.niccc2007.filet.nearby.MulticastHold.hold(context, "beacon.ads", on)
        _state.value = _state.value.copy(advertising = on)
    }

    /**
     * How many callers currently want a scan.
     *
     * There are two now, and that is what this counter is for. The Remotes screen scans while it
     * is open, and the app scans for as long as it is in the foreground so a saved remote can
     * learn the address its device moved to. Without counting, whichever one stopped first
     * stopped the other's scan too - and since the screen stops its scan on dispose, leaving
     * that screen killed the app-wide one. Learning then only happened while somebody was
     * looking at the very screen that made it unnecessary.
     */
    private val scanners = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Listen for other phones hosting.
     *
     * Balanced with [stopScan]: every caller that starts one stops it, and the scan runs while
     * at least one of them wants it.
     */
    fun startScan() {
        if (scanners.incrementAndGet() != 1) return
        // Held across heals and restarts, released only when the last caller stops: the heal
        // rebuilds the listener every 45 s and has no reason to drop the lock in between.
        dev.niccc2007.filet.nearby.MulticastHold.hold(context, "beacon.scan", true)
        beginScan()
    }

    /** Give up this caller's interest in scanning, and stop when it was the last. */
    fun stopScan() {
        if (scanners.updateAndGet { (it - 1).coerceAtLeast(0) } > 0) return
        endScan()
        dev.niccc2007.filet.nearby.MulticastHold.hold(context, "beacon.scan", false)
    }

    /**
     * Start listening again from scratch, because what was heard before is no longer true.
     *
     * Called when this device changes network. A discovery listener carries the view it built on
     * the old interface: hosts that were reachable are not, and hosts that are now reachable were
     * never announced to it. Restarting is the only way to get a fresh round of announcements,
     * because mDNS does not re-announce on request.
     *
     * @param forget true when the addresses already collected are known to be stale - which they
     *   are after THIS device moves, and are not after a periodic heal.
     */
    fun restartScan(forget: Boolean) {
        if (scanners.get() <= 0) return
        endScan()
        if (forget) {
            rowOf.clear()
            _state.value = _state.value.copy(hosts = emptyList())
        }
        beginScan()
    }

    /**
     * Rebuild the listener periodically while scanning.
     *
     * Not paranoia: NSD drops announcements in ways nothing reports. A resolve that collides with
     * one already in flight fails, a listener can stop delivering after the peer's own network
     * churn, and neither produces an error anybody can act on. The symptom is a host that is on the
     * network and not in the list, which is indistinguishable from the feature being broken - and
     * was being worked around by hand, by opening a screen until it appeared.
     *
     * Hosts already found are kept: this asks for a fresh round of announcements, it does not
     * declare what is known to be wrong.
     */
    private fun scheduleHeal() {
        handler.removeCallbacks(heal)
        handler.postDelayed(heal, HEAL_EVERY_MS)
    }

    // Only a scan somebody asked for - Remotes open - and only with the network permission. A heal
    // that started a listener on its own was a new device picker every 45 s on Android 17 (#38).
    private val heal = Runnable {
        if (scanners.get() > 0 && dev.niccc2007.filet.nearby.LocalNetwork.allowed(context)) {
            endScan()
            beginScan()
        }
    }

    private fun beginScan() {
        val manager = nsd ?: run {
            _state.value = _state.value.copy(error = "This device has no network service discovery.")
            return
        }
        if (discovery != null) return
        // No permission, no listener. Without it Android 17 answers each one with its device
        // picker - and the heal starts a new one every 45 s. See LocalNetwork.
        if (!dev.niccc2007.filet.nearby.LocalNetwork.allowed(context)) return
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
                // This phone's own advertisement comes straight back to it, and listing yourself
                // as something to mount is the first thing every implementation gets wrong.
                //
                // Against what this beacon ACTUALLY advertised, rather than `contains(selfName())`
                // as it was. The self name is `Build.MODEL`, so on two phones of the same model
                // every announcement contained the listener's own name and the one host somebody
                // wanted was thrown away before it was ever resolved. The platform also renames
                // on a collision, so this test can still miss - which is why the real guard is
                // the device id, checked after the resolve in [resolve].
                if (isOwnAd(info.serviceName)) return
                resolve(manager, info)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                // Matched on the advertised name, which is what a lost notice carries - the
                // address and port are only known after a resolve that will now never happen.
                // A share heard under two names (a responder's " (2)") keeps its row while the
                // other name still announces it.
                val lost = DavDiscovery.displayName(info.serviceName)
                val row = rowOf.remove(lost)
                _state.value = _state.value.copy(
                    hosts = _state.value.hosts.filterNot { h ->
                        when {
                            row == null -> h.name == DavDiscovery.plainName(lost) && !rowOf.containsValue(h.key)
                            rowOf.containsValue(row) -> false
                            else -> h.key == row
                        }
                    },
                )
            }
        }
        discovery = listener
        runCatching { manager.discoverServices(DavDiscovery.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
        scheduleHeal()
    }

    private fun endScan() {
        val manager = nsd ?: return
        handler.removeCallbacks(heal)
        discovery?.let { runCatching { manager.stopServiceDiscovery(it) } }
        discovery = null
        _state.value = _state.value.copy(scanning = false)
    }

    /**
     * Turn a found service into an address, retrying when the platform says "not now".
     *
     * A failed resolve used to be discarded without a word, and the most common failure is not
     * about the service at all: the platform resolves one at a time, so a device announcing several
     * shares - or a re-announcement arriving while another resolve is in flight - loses all but the
     * first with `FAILURE_ALREADY_ACTIVE`. From outside, that is a host sitting on the network and
     * never appearing in the list, which is the symptom that was being worked around by opening a
     * screen and waiting.
     */
    private fun resolve(manager: NsdManager, info: NsdServiceInfo, attempt: Int = 0) {
        @Suppress("DEPRECATION")
        runCatching {
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) {
                    if (attempt + 1 >= RESOLVE_TRIES) return
                    // Backed off, and only while somebody is still scanning - a retry firing into
                    // a stopped scan would put a host into a list nothing is showing.
                    handler.postDelayed(
                        { if (scanners.get() > 0) resolve(manager, info, attempt + 1) },
                        RESOLVE_BACKOFF_MS * (attempt + 1),
                    )
                }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    // The authority on "is this me", and the reason the name test above is
                    // allowed to be imperfect: the id is minted once per install, so it is the
                    // only field that is actually unique per device.
                    if (attr(i, DavDiscovery.ATTR_ID) == deviceId(context)) return
                    val address = pickAddress(i) ?: return
                    val found = DavHost(
                        name = DavDiscovery.displayName(i.serviceName),
                        host = address,
                        port = i.port,
                        basePath = attr(i, DavDiscovery.ATTR_PATH) ?: "/",
                        scope = attr(i, DavDiscovery.ATTR_SCOPE) ?: "",
                        writable = attr(i, DavDiscovery.ATTR_WRITE) == "1",
                        deviceId = attr(i, DavDiscovery.ATTR_ID).orEmpty(),
                        shareId = attr(i, DavDiscovery.ATTR_SHARE).orEmpty(),
                        signIn = attr(i, DavDiscovery.ATTR_SIGNIN) == "1",
                    )
                    // One row per share (DavDiscovery.merged), never appended. A resolver
                    // re-announces, and a list that appends shows the same phone four times after
                    // a minute on the network. Bug identified here: rows were keyed by address,
                    // port and the heard name, so a share a responder had renamed ("N-DESKTOP-D:"
                    // and "N-DESKTOP-D: (2)") was two rows, both offering the same drive.
                    val before = _state.value.hosts
                    val after = DavDiscovery.merged(before, found)
                    val row = after.first { DavDiscovery.sameShare(it, found) }.key
                    val replaced = before.filter { DavDiscovery.sameShare(it, found) }.map { it.key }.toSet()
                    rowOf.replaceAll { _, k -> if (k in replaced) row else k }
                    rowOf[found.name] = row
                    _state.value = _state.value.copy(hosts = after)
                }
            })
        }
    }

    /**
     * Every address a resolved service offered, for [DavDiscovery.pickAddress] to choose from.
     *
     * The choosing rule is shared with the PC and lives in that file; this half is the Android
     * plumbing around it. `hostAddresses` is the full list and arrived in API 34, and the
     * deprecated single `host` is what everything below that has - so both are collected and the
     * rule sees whatever this device could offer.
     */
    private fun pickAddress(info: NsdServiceInfo): String? = NsdPick.address(info)

    private fun attr(info: NsdServiceInfo, key: String): String? = NsdPick.attr(info, key)

    /** Whether [name] is one of the names this beacon is currently announcing. */
    private fun isOwnAd(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val self = selfName()
        return ads.values.any { DavDiscovery.serviceName(self, it.label) == name }
    }

    private fun selfName(): String =
        runCatching { dev.niccc2007.filet.nearby.PairedPeers.selfName(context) }.getOrDefault("phone")

    internal companion object {

        /**
         * The service type every other WebDAV client in the world looks for.
         *
         * Announced alongside Filet's own type, not instead of it - see [openRegistrations].
         */
        const val OPEN_SERVICE_TYPE = "_webdav._tcp."

        /**
         * How often the listener is rebuilt while scanning.
         *
         * Long enough that it is not a poll - one re-registration a minute costs nothing - and
         * short enough that a host which was missed appears without anybody waiting on it.
         */
        const val HEAL_EVERY_MS = 45_000L

        /**
         * How many times a resolve is retried, and how long apart.
         *
         * `FAILURE_ALREADY_ACTIVE` is the common one and it is not an error about the service: the
         * platform allows one resolve at a time, so a phone announcing three shares loses two of
         * them. They were being dropped silently, which is a host found and never resolved - so it
         * never reached the list and never taught a saved remote anything.
         */
        const val RESOLVE_TRIES = 4
        const val RESOLVE_BACKOFF_MS = 700L

        // The service type, the TXT keys and the name convention are all in [DavDiscovery],
        // because a PC announces the same service through a different library and the two
        // cannot be allowed to spell it differently. See that file for why.

        private const val ID_KEY = "beacon.deviceId"

        /** This install's id, minted on first use and kept. */
        fun deviceId(context: Context): String {
            val sp = context.applicationContext
                .getSharedPreferences("filet-beacon", Context.MODE_PRIVATE)
            sp.getString(ID_KEY, null)?.let { return it }
            val fresh = java.util.UUID.randomUUID().toString()
            sp.edit().putString(ID_KEY, fresh).apply()
            return fresh
        }
    }
}
