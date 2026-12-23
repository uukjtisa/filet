package dev.niccc2007.filet.remotes

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetAddress

/**
 * Finding the address behind a name typed into the add form, as the line under the box reports.
 *
 * In the order a home network answers: DNS (a router that names its clients, or a real domain),
 * then NetBIOS for a bare Windows name ([NetBios]), then `<name>.local` for a Mac, a Linux box or
 * a NAS that announces itself over mDNS.
 */
object NetNames {

    /**
     * @param ip the address found.
     * @param keepName whether the name itself will resolve again later. A name only NetBIOS knows
     *   does not (Android's resolver cannot ask it), so the place is saved with [ip] as its address
     *   and the name as its label; a DNS or `.local` name is saved as typed, which survives the
     *   address changing.
     */
    data class Found(val ip: String, val keepName: Boolean)

    suspend fun resolve(name: String): Found? = withContext(Dispatchers.IO) {
        val n = name.trim()
        if (n.isEmpty() || RemoteAddress.isIp(n)) return@withContext null
        coroutineScope {
            val bios = if (RemoteAddress.isBareName(n)) async { NetBios.find(n) } else null
            dns(n)?.let { return@coroutineScope Found(it, keepName = true) }
            bios?.await()?.let { return@coroutineScope Found(it, keepName = false) }
            if (!n.endsWith(".local", ignoreCase = true) && !n.contains('.')) {
                dns("$n.local")?.let { return@coroutineScope Found(it, keepName = false) }
            }
            null
        }
    }

    /**
     * One DNS lookup, bounded. The resolver has no timeout argument and does not stop when a
     * coroutine is cancelled, so the wait is on a future and an unanswered lookup is left to end
     * on its own.
     */
    private fun dns(n: String): String? = runCatching {
        java.util.concurrent.CompletableFuture.supplyAsync {
            InetAddress.getAllByName(n).firstOrNull { it is java.net.Inet4Address }?.hostAddress
        }.get(DNS_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }.getOrNull()

    // 2 seconds for dns then i move on
    private const val DNS_MS = 2000L
}
