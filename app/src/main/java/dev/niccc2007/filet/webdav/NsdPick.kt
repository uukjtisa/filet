package dev.niccc2007.filet.webdav

import android.net.nsd.NsdServiceInfo
import android.os.Build

/**
 * The one Android door for "which address is this resolved service dialled at", and for the
 * IPv4 list this phone puts in its own announcements.
 *
 * Bug identified here: three resolvers (drive discovery, Look for servers, Nearby) each built
 * their own candidate list, and below API 34 that list is the single deprecated `host` - on a
 * network that carries IPv6, often the far end's bare `fe80::` address, which no socket can dial.
 * A PC or phone then showed up in a list and every open failed, while the same pair worked the
 * other way round. The far end now announces its IPv4 addresses ([DavDiscovery.ATTR_IPV4]) and
 * every resolver weighs them here, through the rule the desktop tool shares.
 */
object NsdPick {

    /** The address to dial for [info], or null when the lookup offered nothing at all. */
    fun address(info: NsdServiceInfo): String? {
        val candidates = mutableListOf<java.net.InetAddress>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // take every address it has. one might work
            runCatching { candidates.addAll(info.hostAddresses) }
        }
        @Suppress("DEPRECATION")
        runCatching { info.host?.let { candidates.add(it) } }
        return DavDiscovery.pickAddress(candidates, DavDiscovery.announcedIpv4(attr(info, DavDiscovery.ATTR_IPV4)))
    }

    /** One TXT value as text, or null when absent or blank. */
    fun attr(info: NsdServiceInfo, key: String): String? =
        runCatching { info.attributes[key]?.toString(Charsets.UTF_8) }.getOrNull()
            ?.takeIf { it.isNotBlank() }

    /**
     * Put this phone's reachable IPv4 addresses on [info] as [DavDiscovery.ATTR_IPV4], or
     * nothing when it has none (a record with an empty value would read as "no addresses" to
     * nobody's benefit). Read at announce time; a network move re-announces, so it follows.
     */
    fun announceOwnIpv4(info: NsdServiceInfo) {
        val a4 = DavDiscovery.ipv4Attr(dev.niccc2007.filet.nearby.NetAddresses.reachable().map { it.ip })
        if (a4.isNotEmpty()) runCatching { info.setAttribute(DavDiscovery.ATTR_IPV4, a4) }
    }
}
