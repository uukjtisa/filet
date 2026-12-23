package dev.niccc2007.filet.nearby

import android.content.Context
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.remotes.NetNames
import dev.niccc2007.filet.remotes.RemoteAddress
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.net.NetConnections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress

/**
 * Whether a network drive is reached over the local network right now: the phone's own Wi-Fi, its
 * hotspot, or a cable.
 *
 * Decision: pictures and moving previews of a video are read off a local drive only. Over the
 * internet each one costs data and time, on Wi-Fi as much as on mobile data, so the test is how
 * the drive is reached and not what the phone is connected to.
 *
 * A private address is not the test ([FastLink.local] answers that): a home drive reached through
 * a VPN and a mobile carrier's own network both use private addresses. The address that answered
 * has to sit in the same subnet as one of this phone's own Wi-Fi, hotspot or cable links. Whatever
 * cannot be told is not local, which includes a drive behind a second router in the same building.
 *
 * One case it cannot see: a VPN to a far network numbered exactly like the one the phone is on.
 */
object LocalReach {
    /** One of this phone's own addresses, and how many leading bits its network shares. */
    class Own(val address: InetAddress, val prefix: Int, val kind: NetAddress.Kind)

    private val LOCAL = setOf(NetAddress.Kind.WIFI, NetAddress.Kind.HOTSPOT, NetAddress.Kind.WIRED)

    fun isLocal(server: InetAddress, own: List<Own>): Boolean =
        own.any { it.kind in LOCAL && sameNetwork(server.address, it.address.address, it.prefix) }

    private fun sameNetwork(a: ByteArray, b: ByteArray, prefix: Int): Boolean {
        // A prefix of nothing would match every address there is, and a full one only the phone.
        if (a.size != b.size || prefix <= 0 || prefix >= a.size * 8) return false
        // subnet math at 2 am
        for (bit in 0 until prefix) {
            val mask = 0x80 ushr (bit % 8)
            if ((a[bit / 8].toInt() and mask) != (b[bit / 8].toInt() and mask)) return false
        }
        return true
    }

    /**
     * Whether a video may be read for its picture. On this phone always, on a network drive only
     * when it is [local] - the one being looked at too, not only those in a list. Where not, there
     * is nothing on its way, so nothing says there is.
     */
    fun picturesRead(remote: Boolean, local: Boolean): Boolean = !remote || local

    /**
     * The address a remote is on: the one that last answered. Before any has, the only one it has;
     * with several and no answer yet, null, since which one will be used is not known.
     */
    fun hostOf(host: String, others: List<String>, lastGood: String): String? =
        lastGood.ifBlank { host.takeIf { others.none { o -> o.isNotBlank() && !o.equals(host, ignoreCase = true) } } }
            ?.trim()?.removeSurrounding("[", "]")?.takeIf { it.isNotEmpty() }

    private class Answer(val local: Boolean, val at: Long)

    private val answers = java.util.concurrent.ConcurrentHashMap<String, Answer>()

    /** Whether the network drive holding [path] is local now. False for anything that is not one. */
    suspend fun of(context: Context, path: VPath): Boolean =
        runCatching { FiletApp.graphOf(context).connections }.getOrNull()?.let { of(it, path) } ?: false

    suspend fun of(connections: NetConnections, path: VPath): Boolean = withContext(Dispatchers.IO) {
        val id = path.segments.firstOrNull() ?: return@withContext false
        val c = connections.byId(id) ?: return@withContext false
        val host = hostOf(c.host, c.altHosts, c.lastGood) ?: return@withContext false
        val now = android.os.SystemClock.elapsedRealtime()
        answers[host]?.let { if (now - it.at < KEEP_MS) return@withContext it.local }
        val ip = if (RemoteAddress.isIp(host) || ':' in host) host else NetNames.resolve(host)?.ip
        // is it on our wifi or in another country
        val server = ip?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }
        val local = server != null && isLocal(server, NetAddresses.own())
        answers[host] = Answer(local, now)
        local
    }

    /** A folder of videos asks once a file; the phone changes network far less often than this. */
    private const val KEEP_MS = 5_000L
}
