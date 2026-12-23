package dev.niccc2007.filet.netcheck

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.nearby.BootMark
import dev.niccc2007.filet.nearby.LocalNetwork
import dev.niccc2007.filet.nearby.NetAddresses
import dev.niccc2007.filet.nearby.NetHost
import dev.niccc2007.filet.perms.AutoStart
import dev.niccc2007.filet.webdav.FiletHello
import dev.niccc2007.filet.webdav.ReachBack
import java.net.HttpURLConnection
import java.net.NetworkInterface
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The measuring half of Network check: what this phone is doing on the network, which Filet
 * devices it hears and whether they answer both ways, and whether each saved remote answers. The
 * conclusions are [NetVerdict]'s; this only measures, off the main thread, and holds the result.
 *
 * Lives as long as the page. The page holds the discovery scans while it is open, so what is
 * heard here is fresh rather than whatever a listener caught minutes ago.
 */
class NetCheck(
    private val context: Context,
    private val vm: BrowserViewModel,
    private val scope: CoroutineScope,
) {
    enum class Kind(val label: String) { PC("PC tool"), DRIVE("Drive"), NEARBY("Nearby") }

    /** A Filet device heard announcing, and what probing it found. */
    data class Device(
        val key: String,
        val name: String,
        val kind: Kind,
        val host: String,
        val port: Int,
        val probe: NetProbe.Result? = null,
        /** Two-way: it reached this phone back. Null: not asked, or it is too old to be asked. */
        val back: Boolean? = null,
    )

    /** A saved remote, and what dialling each of its addresses found. */
    data class Remote(
        val id: String,
        val label: String,
        val protocol: String,
        val port: Int,
        val tried: List<String>,
        val answered: Boolean? = null,
        val answeredAt: String? = null,
        val reason: String? = null,
        val heardAt: String? = null,
    )

    data class Phone(
        val ipv4: String?,
        val prefix: Int?,
        val vpn: Boolean,
        val localNetwork: Boolean,
        /** Android 17 and later ask for the local network; earlier ones don't. */
        val localNetworkAsked: Boolean,
        val driveAnnounced: Boolean,
        val nearbyAnnounced: Boolean,
        val listening: Boolean,
        val closedTick: Boolean,
        val batteryFree: Boolean,
        val bootStart: Boolean,
        val boot: BootMark.State,
        val maker: AutoStart.Maker?,
    )

    data class Report(
        val at: Long,
        val phone: Phone,
        val devices: List<Device>,
        val remotes: List<Remote>,
        val findings: List<NetVerdict.Finding>,
        val running: Boolean,
    )

    /** "Try an address": what was typed, and what answered there. */
    data class Tried(val typed: String, val result: NetProbe.Result?, val what: String? = null, val bad: Boolean = false)

    private val _report = MutableStateFlow<Report?>(null)
    val report: StateFlow<Report?> = _report.asStateFlow()

    private val _tried = MutableStateFlow<Tried?>(null)
    val tried: StateFlow<Tried?> = _tried.asStateFlow()

    private var running: Job? = null

    /** Measure everything again. A check already running is left to finish. */
    fun check() {
        if (running?.isActive == true) return
        running = scope.launch {
            val phone = withContext(Dispatchers.IO) { phone() }
            val heard = heard()
            val saved = vm.connections.all()
            // Shown at once, then filled in as the probes come back.
            _report.value = Report(System.currentTimeMillis(), phone, heard, saved.map { remoteOf(it) }, emptyList(), running = true)
            val devices = coroutineScope { heard.map { d -> async(Dispatchers.IO) { probe(d) } }.awaitAll() }
            val heardAt = heardAddresses(devices)
            val remotes = coroutineScope {
                saved.map { c -> async(Dispatchers.IO) { dial(remoteOf(c)).copy(heardAt = heardAt[c.id]) } }.awaitAll()
            }
            val findings = NetVerdict.of(inputs(phone, devices, remotes))
            _report.value = Report(System.currentTimeMillis(), phone, devices, remotes, findings, running = false)
        }
    }

    /** One address, typed: does anything answer, and if it is Filet, which one. */
    fun tryAddress(typed: String) {
        val target = NetProbe.parse(typed, DEFAULT_PORT)
        if (target == null) {
            _tried.value = Tried(typed, null, "That isn't an address. Type one like 192.168.1.20:8321.", bad = true)
            return
        }
        _tried.value = Tried(typed, null)
        scope.launch {
            val (host, port) = target
            val r = NetProbe.tcp(host, port)
            val what = if (r.ok) withContext(Dispatchers.IO) { hello(host, port)?.let { describe(it) } } else null
            _tried.value = Tried(typed, r, what)
        }
    }

    /** "Use the new address": the saved remote learns it and tries it first. Then check again. */
    fun useAddress(arg: String) {
        val id = arg.substringBefore('\n')
        val host = arg.substringAfter('\n', "")
        if (id.isBlank() || host.isBlank()) return
        vm.useRemoteAddress(id, host)
        check()
    }

    fun restartDiscovery() {
        vm.restartDiscovery()
        vm.toast("Announcing again and listening again")
    }

    /** Every check above as plain text, to paste into an issue. */
    fun text(): String {
        val r = _report.value ?: return "Network check: not run yet."
        val p = r.phone
        return buildString {
            appendLine("Filet Network check, ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(r.at))}")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine()
            appendLine(NetVerdict.headline(r.findings))
            for (f in r.findings) appendLine("- [${f.who.label}] ${f.text}")
            appendLine()
            appendLine("This phone")
            for ((k, v) in phoneRows(p)) appendLine("  $k: $v")
            appendLine()
            appendLine("Heard on this network")
            if (r.devices.isEmpty()) appendLine("  nothing")
            for (d in r.devices) appendLine("  ${d.name} (${d.kind.label}) ${NetHost.authority(d.host, d.port)}: ${deviceState(d)}")
            appendLine()
            appendLine("Saved remotes")
            if (r.remotes.isEmpty()) appendLine("  none")
            for (s in r.remotes) appendLine("  ${s.label} (${s.protocol}) tried ${s.tried.joinToString(", ")}: ${remoteState(s)}")
        }
    }

    // ── measuring ──

    private fun phone(): Phone {
        val addr = NetAddresses.primary()
        val prefix = addr?.let { a ->
            runCatching {
                NetworkInterface.getByName(a.iface)?.interfaceAddresses
                    ?.firstOrNull { it.address?.hostAddress == a.ip }?.networkPrefixLength?.toInt()
            }.getOrNull()
        }
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val vpn = runCatching {
            cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }.getOrDefault(false)
        val incoming = vm.nearby.incoming.settings.value
        val beacon = vm.davBeacon.state.value
        val peers = vm.nearby.discovery.state.value
        val battery = runCatching {
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
        val boot = runCatching {
            BootMark.state(context, dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext).prefs)
        }.getOrDefault(BootMark.State.UNKNOWN)
        return Phone(
            ipv4 = addr?.ip,
            prefix = prefix,
            vpn = vpn,
            localNetwork = LocalNetwork.allowed(context),
            localNetworkAsked = Build.VERSION.SDK_INT >= LocalNetwork.ASKS_FROM,
            driveAnnounced = beacon.advertising,
            nearbyAnnounced = peers.advertising,
            listening = beacon.scanning || peers.scanning,
            closedTick = incoming.ready,
            batteryFree = battery,
            bootStart = incoming.bootStart,
            boot = boot,
            maker = AutoStart.here(),
        )
    }

    private fun heard(): List<Device> {
        val drives = vm.davBeacon.state.value.hosts.map { h ->
            Device("dav:${h.deviceId.ifEmpty { h.host }}:${h.port}", h.name, Kind.DRIVE, h.host, h.port)
        }
        val peers = vm.nearby.discovery.state.value.peers.map { p ->
            Device("nearby:${p.uuid}", p.name, Kind.NEARBY, p.host, p.port)
        }
        return (drives + peers).distinctBy { it.key }
    }

    /** Connect; then, for a Filet that answered, the hello (PC or phone) and the way back. */
    private suspend fun probe(d: Device): Device {
        val r = NetProbe.tcp(d.host, d.port)
        if (!r.ok) return d.copy(probe = r)
        val kind = if (d.kind == Kind.DRIVE) {
            if (hello(d.host, d.port)?.optString("kind") == "pc") Kind.PC else Kind.DRIVE
        } else {
            d.kind
        }
        return d.copy(kind = kind, probe = r, back = reachesBack(d))
    }

    /**
     * Two-way: a listener on a free port here, and a request asking [d] to dial it. True when its
     * dial arrived with the token; false when it was asked and nothing arrived; null when it
     * doesn't know the question (a Filet from before Network check) or the request itself failed.
     */
    private suspend fun reachesBack(d: Device): Boolean? = withContext(Dispatchers.IO) {
        runCatching {
            ReachBack.Listener().use { l ->
                coroutineScope {
                    // call me back. i'll wait
                    val arrived = async(Dispatchers.IO) { l.await(REACH_WAIT_MS) }
                    val code = when (d.kind) {
                        Kind.NEARBY -> post(
                            "http://${NetHost.authority(d.host, d.port)}${ReachBack.NEARBY_PATH}",
                            JSONObject().put("port", l.port).put("token", l.token).toString(),
                        )
                        Kind.DRIVE, Kind.PC -> get(
                            "http://${NetHost.authority(d.host, d.port)}${ReachBack.PATH}?${ReachBack.form(l.port, l.token)}",
                        ).first
                    }
                    val from = arrived.await()
                    when {
                        from != null -> true
                        code == 200 -> false
                        else -> null
                    }
                }
            }
        }.getOrNull()
    }

    private fun remoteOf(c: dev.niccc2007.filet.vfs.provider.net.NetConnection) = Remote(
        id = c.id,
        label = c.label.ifEmpty { c.host },
        protocol = c.protocol.label,
        port = c.port,
        tried = vm.connections.candidates(c),
    )

    /** Each address in turn, best first, until one answers. */
    private suspend fun dial(s: Remote): Remote {
        var last: String? = null
        for (host in s.tried) {
            val r = NetProbe.tcp(host, s.port)
            if (r.ok) return s.copy(answered = true, answeredAt = host, reason = null)
            last = r.reason
        }
        return s.copy(answered = false, reason = last ?: "no address")
    }

    /**
     * Saved remotes whose device was heard answering at an address they don't have, by remote id.
     * Matched with the same rules that learn addresses on their own (`savedRemoteFor`).
     */
    private fun heardAddresses(devices: List<Device>): Map<String, String> {
        val out = HashMap<String, String>()
        val answering = devices.filter { it.probe?.ok == true }.map { it.host to it.port }.toSet()
        for (h in vm.davBeacon.state.value.hosts) {
            if ((h.host to h.port) !in answering) continue
            val c = vm.savedRemoteFor(h) ?: continue
            if (vm.connections.candidates(c).none { it.equals(h.host, ignoreCase = true) }) out[c.id] = h.host
        }
        return out
    }

    private fun inputs(p: Phone, devices: List<Device>, remotes: List<Remote>) = NetVerdict.Inputs(
        ipv4 = p.ipv4,
        localNetworkAllowed = p.localNetwork,
        vpn = p.vpn,
        closedTick = p.closedTick,
        batteryFree = p.batteryFree,
        bootStart = p.bootStart,
        makerGate = p.maker?.takeIf { it.gates }?.label,
        startedThisBoot = BootMark.startedThisBoot(p.boot),
        isolationSuspected = vm.nearby.discovery.state.value.isolationSuspected,
        heard = devices.map { NetVerdict.Heard(it.name, it.host, it.port, it.probe?.ok, it.probe?.ms, it.back) },
        saved = remotes.map { NetVerdict.Saved(it.id, it.label, it.tried, it.answered, it.heardAt) },
    )

    // ── the wire ──

    private fun hello(host: String, port: Int): JSONObject? {
        val (code, body) = get("http://${NetHost.authority(host, port)}${FiletHello.PATH}")
        // anything but 200 is a no
        return if (code == 200) runCatching { JSONObject(body) }.getOrNull() else null
    }

    private fun describe(hello: JSONObject): String {
        val name = hello.optString("name").ifEmpty { "a Filet device" }
        return if (hello.optString("kind") == "pc") "Filet's PC tool on $name" else "Filet on $name"
    }

    private fun get(url: String): Pair<Int, String> = request(url, null)

    private fun post(url: String, json: String): Int = request(url, json).first

    /** One short request; the status and body, or -1 when it didn't complete. */
    private fun request(url: String, json: String?): Pair<Int, String> = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = NetProbe.CONNECT_MS
            // The far side dials back before it answers, so the read waits a dial longer.
            c.readTimeout = ReachBack.DIAL_MS + 2_000
            c.useCaches = false
            if (json != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val body = runCatching { (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } }
                .getOrNull().orEmpty()
            code to body.take(16_384)
        } finally {
            c.disconnect()
        }
    }.getOrDefault(-1 to "")

    companion object {
        /** The port "Try an address" assumes: a phone's Nearby door. */
        const val DEFAULT_PORT = 8321

        /** How long the way back gets: the far side's dial, and its request on the way. */
        const val REACH_WAIT_MS = ReachBack.DIAL_MS + 2_500

        /** This phone's rows, as label and value; the page and the report read the same list. */
        fun phoneRows(p: Phone): List<Pair<String, String>> = buildList {
            add("Wi-Fi address" to (p.ipv4?.let { ip -> p.prefix?.let { "$ip /$it" } ?: ip } ?: "None"))
            add("Announcing the drive" to if (p.driveAnnounced) "Yes" else "No")
            add(
                "Announcing to Nearby" to when {
                    !p.nearbyAnnounced -> "No"
                    p.closedTick -> "Yes, also while Filet is closed"
                    else -> "Only while Filet is open"
                },
            )
            add("Listening for others" to if (p.listening) "Yes" else "No")
            add("Local network permission" to if (!p.localNetworkAsked) "Not needed" else if (p.localNetwork) "Given" else "Not given")
            add("VPN" to if (p.vpn) "On" else "Off")
            if (p.closedTick && p.bootStart) {
                add(
                    "Starting after a restart" to when (p.boot) {
                        BootMark.State.STARTED -> "Yes"
                        BootMark.State.BLOCKED -> "Stopped by ${p.maker?.label ?: "this phone"}"
                        BootMark.State.ASKED -> "Allowed; the next restart tells"
                        BootMark.State.UNKNOWN -> "Not known until a restart"
                    },
                )
            }
        }

        fun deviceState(d: Device): String = when {
            d.probe == null -> "checking"
            !d.probe.ok -> d.probe.reason ?: "no answer"
            d.back == true -> "both ways, ${d.probe.ms} ms"
            d.back == false -> "one way, ${d.probe.ms} ms"
            else -> "answers, ${d.probe.ms} ms"
        }

        fun remoteState(s: Remote): String = when (s.answered) {
            null -> "checking"
            true -> "answers at ${s.answeredAt}"
            false -> (s.reason ?: "no answer") + (s.heardAt?.let { ", its device is at $it" } ?: "")
        }
    }
}
