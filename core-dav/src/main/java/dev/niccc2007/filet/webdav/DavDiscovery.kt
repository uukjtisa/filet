package dev.niccc2007.filet.webdav

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * The announcement, as a contract both ends can read.
 *
 * ## Why the strings live here and not in the thing that broadcasts them
 *
 * A phone announces over `NsdManager` and a PC announces over JmDNS, because Android has a
 * service-discovery API and a desktop JVM has none. Two platforms, two libraries, and that is
 * unavoidable - but the bytes on the wire are one protocol and there is no version of this where
 * they are allowed to differ. A service type spelled `_filet-dav._tcp` in one place and
 * `_filet-dav._tcp.` in the other produces two networks that cannot see each other, with nothing
 * to read and no error to report. The same goes for every TXT key: a listener reading `write`
 * where the announcer wrote `w` sees a read-only share and refuses writes that would have worked.
 *
 * So the wire format is declared once, here, in the module both ends already depend on. A new
 * field is added in one place and both sides have it; it cannot be added to one and forgotten in
 * the other, which is the failure this file exists to make impossible.
 */
object DavDiscovery {

    /**
     * Its own type, not Nearby's.
     *
     * `_filet._tcp.` means "this device is sharing files over Nearby" and leads to a peer browsed
     * in place. This means "this device is mountable as a drive", which has a different port, a
     * different credential and a different lifetime. One service type answering two questions is
     * how a client ends up connecting to the wrong port.
     *
     * The trailing dot is part of it. DNS-SD treats the type as a fully qualified name and some
     * resolvers will not match without it.
     */
    const val SERVICE_TYPE = "_filet-dav._tcp."

    /**
     * Filet Desktop saying it runs on this network, sharing or not: Elevated access's Set up ticks
     * "Get Filet Desktop" when it hears one. Its instance name is the PC's name.
     */
    const val PC_TYPE = "_filet-pc._tcp."

    /** The base path, `/a/` - the part of `/a/<code>` that is not a secret. */
    const val ATTR_PATH = "path"

    /** "Whole phone", "Filet/Shared" or a folder name, so a row can say what would be mounted. */
    const val ATTR_SCOPE = "scope"

    /** `"1"` when the far end said it would accept writes. Advisory; every request re-checks. */
    const val ATTR_WRITE = "w"

    /**
     * A stable id for the device advertising, so the SAME device on a different network is
     * recognisable as the same device.
     *
     * Without it, identity is the address - which is exactly the assumption that made one tablet
     * into two saved entries, one per network. The address is the one thing about a host that is
     * guaranteed to change.
     *
     * It is not a secret and carries nothing about the device: a random value made once and kept,
     * which is all that is needed to answer "is this the box I already know".
     */
    const val ATTR_ID = "id"

    /**
     * The id of the share announced, so two shares on one device - one port, told apart only by
     * their codes, which are never broadcast - are two things to a listener.
     *
     * Bug identified here: with only the device and the port to go on, a second share from a phone
     * that already had one saved was taken for the saved one, and never got a drive of its own.
     * The id is not a secret: it is a number the hosting phone made for the share. A saved remote
     * learns the same id from [SHARE_HEADER] on its own requests, which need the code.
     */
    const val ATTR_SHARE = "sid"

    /** The reply header that carries [ATTR_SHARE]'s value to a request that named the code. */
    const val SHARE_HEADER = "X-Filet-Share"

    /**
     * The announcer's own IPv4 addresses, comma-separated, so a listener can dial one even when
     * its resolver hands back nothing but an IPv6 link-local address.
     *
     * Bug identified here: before API 34 Android's resolver returns one address per service, and
     * on a network that carries IPv6 it was often the announcer's `fe80::` address with no
     * interface named on it, which nothing can dial. Look for servers listed a PC at that address
     * and every open failed, while the PC listened on its IPv4 the whole time. A TXT record
     * arrives intact through NsdManager and JmDNS alike, so the IPv4 rides along in one.
     */
    const val ATTR_IPV4 = "a4"

    /**
     * "1" when the share asks for a user and password on top of its code (HTTP Digest), so a
     * found row opens its form ready for them. Left out otherwise: an older host sends nothing,
     * which reads as no sign-in. Says THAT a sign-in is needed, never anything of it.
     */
    const val ATTR_SIGNIN = "auth"

    /** [addresses] as the [ATTR_IPV4] value: IPv4 literals only, at most four. */
    fun ipv4Attr(addresses: List<String>): String =
        addresses.map { it.trim() }.filter(::isIpv4).distinct().take(4).joinToString(",")

    /** The IPv4 addresses an [ATTR_IPV4] value names; anything that is not one is ignored. */
    fun announcedIpv4(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter(::isIpv4)

    /** A dotted IPv4 literal, read without a DNS lookup. */
    fun isIpv4(s: String): Boolean {
        val parts = s.split('.')
        // does it look like an ip. does it walk like one
        return parts.size == 4 && parts.all { p -> p.length in 1..3 && p.all(Char::isDigit) && p.toInt() <= 255 }
    }

    private fun literal(s: String): InetAddress? =
        if (isIpv4(s)) runCatching { InetAddress.getByAddress(s.split('.').map { it.toInt().toByte() }.toByteArray()) }.getOrNull() else null

    /** What every advertised name starts with, and what a listener strips back off. */
    const val NAME_PREFIX = "Filet-"

    /**
     * The advertised service name.
     *
     * The label is in the name because the name is the only field a resolver is guaranteed to
     * hand back before the TXT records arrive. Both parts are clipped, because a DNS-SD instance
     * name has a 63-byte ceiling and an over-long one is refused by the registrar rather than
     * truncated for you.
     *
     * Clipped in bytes, on whole characters. Bug identified here: they were clipped in characters,
     * and 24 Devanagari or Chinese characters are 72 bytes, so a phone with such a name was
     * refused and never seen on the network; a cut through an emoji made the name invalid UTF-8.
     */
    fun serviceName(self: String, label: String): String =
        NAME_PREFIX + dev.niccc2007.filet.text.Clusters.takeBytes(self, 20) + "-" + dev.niccc2007.filet.text.Clusters.takeBytes(label, 24)

    /** The display name inside an advertised service name. */
    fun displayName(serviceName: String): String = serviceName.removePrefix(NAME_PREFIX)

    /**
     * A heard name without the ` (2)` an mDNS responder appends when it finds its own name taken.
     *
     * A responder renames itself when it re-registers a name it still sees cached, or when it
     * answers on two interfaces of one link and sees its other self. The PC tool, which runs one
     * responder per interface, put "N-DESKTOP-D: (2)" beside "N-DESKTOP-D:" this way: one share,
     * heard twice.
     */
    fun plainName(name: String): String = name.replace(RENAMED, "")

    // windows adds (2) to everything it touches
    private val RENAMED = Regex(" \\(\\d+\\)$")

    /**
     * Whether [a] and [b] are one share of one device, however they were heard.
     *
     * With a device id on both, the id and the share decide (the share id where both carry one,
     * else the name without a responder's rename) and the address does not. Without, the address,
     * the port and the plain name. The PC tool's `Peers.same` is the same rule for its own list.
     */
    fun sameShare(a: DavHost, b: DavHost): Boolean =
        if (a.deviceId.isNotBlank() && b.deviceId.isNotBlank()) {
            a.deviceId == b.deviceId && if (a.shareId.isNotBlank() && b.shareId.isNotBlank()) {
                a.shareId == b.shareId
            } else {
                plainName(a.name) == plainName(b.name)
            }
        } else {
            a.host == b.host && a.port == b.port && plainName(a.name) == plainName(b.name)
        }

    /**
     * [hosts] after hearing [heard]: one row per share, under its plain name, the newest sighting
     * replacing whatever was heard of the same share before.
     */
    fun merged(hosts: List<DavHost>, heard: DavHost): List<DavHost> {
        val row = heard.copy(name = plainName(heard.name))
        return (hosts.filterNot { sameShare(it, row) } + row).sortedBy { it.name.lowercase() }
    }

    /**
     * Which of a resolved service's addresses to actually use.
     *
     * Pure, and shared by both ends, because it is a decision that can be wrong and was: a
     * resolver hands back whichever address it settled on, and on a device with more than one
     * interface that is frequently the wrong one - a link-local IPv6, or an interface on a
     * different subnet. The host then arrives looking plausible and connects to nothing.
     *
     * A routable IPv4 first, any IPv4 second, and only then whatever was offered. [announced] is
     * the far end's own [ATTR_IPV4] list, weighed with what the resolver gave, so a resolver that
     * offered only `fe80::` still yields the IPv4 the host is listening on. Link-local
     * `169.254.x.x` and IPv6 `fe80::` are dropped outright, but kept as a last resort over
     * returning nothing: a name in a list that fails to connect is still more use than a host that
     * silently never appeared. Of those, an `fe80::` that names its interface comes first, because
     * it can be dialled; one that does not, cannot.
     */
    fun pickAddress(candidates: List<InetAddress>, announced: List<String> = emptyList()): String? {
        val all = candidates + announced.mapNotNull(::literal)
        if (all.isEmpty()) return null
        val usable = all.filterNot { it.isLinkLocalAddress || it.isLoopbackAddress }
        return usable.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
            ?: usable.firstOrNull { it is Inet4Address }?.hostAddress
            ?: usable.firstOrNull()?.hostAddress
            ?: all.firstOrNull { it is Inet6Address && (it.scopeId != 0 || it.scopedInterface != null) }?.hostAddress
            ?: all.firstOrNull()?.hostAddress
    }
}

/**
 * One device heard advertising a mountable share.
 *
 * Shared between the phone and the PC on purpose. The two show it differently - the phone draws a
 * row in Home and in Remotes, the PC draws a row with a Mount button - but what was heard is the
 * same thing, and giving each end its own type would mean two places to add a field to and two
 * `key` rules to keep in step.
 */
data class DavHost(
    /** What the other device calls itself, as it advertised. */
    val name: String,
    val host: String,
    val port: Int,
    /** `/a/<code>` without the code - the part of the path that is not a secret. */
    val basePath: String,
    /** "Whole phone", "Filet/Shared" or a folder name, so the row says what would be mounted. */
    val scope: String,
    /** Whether the far end said it would accept writes. Advisory; it re-checks per request. */
    val writable: Boolean = false,
    /**
     * The advertising device's stable id, or empty from a host too old to send one.
     *
     * Empty is handled as "cannot prove who this is" everywhere it matters, rather than as a
     * value that happens to match other empties.
     */
    val deviceId: String = "",
    /** The announced share's id ([DavDiscovery.ATTR_SHARE]), or empty from a host too old to send one. */
    val shareId: String = "",
    /** Whether the share asks for a user and password ([DavDiscovery.ATTR_SIGNIN]). */
    val signIn: Boolean = false,
) {
    /**
     * A stable identity, so re-resolving does not duplicate the row.
     *
     * The label is part of it because one device can offer several shares on ONE port - they
     * differ only by their code, which is deliberately not broadcast. Keying on host:port alone
     * would collapse them into one row and hide all but the last.
     */
    val key: String get() = "$host:$port/$name"
}

/**
 * Something that can put a share on the network and take it off again.
 *
 * [WebDavServer] holds one of these and knows nothing else about discovery. That is the whole
 * reason it exists: the server is the same code on a phone and on a PC, and the announcement is
 * the one part that cannot be - `NsdManager` on one, JmDNS on the other. An interface the server
 * calls through is what keeps that difference from reaching the server at all.
 *
 * Both implementations are expected to swallow their own failures rather than throw. A share that
 * is listening and not announced still works; it is just quiet, which is the state hosting was in
 * before any of this existed.
 */
interface DavAnnouncer {

    /**
     * Announce one share.
     *
     * Per share rather than once per device, because shares are separate things to mount -
     * different roots, different permissions - and a single announcement would make a device
     * offering three of them look like it offered one.
     *
     * @param basePath always `/a/`. The code that follows it is not broadcast.
     */
    fun advertise(
        id: Long,
        label: String,
        port: Int,
        basePath: String,
        scope: String,
        writable: Boolean = false,
        signIn: Boolean = false,
    )

    /** Withdraw one share's announcement. */
    fun stopAdvertising(id: Long)
}
