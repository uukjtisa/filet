package dev.niccc2007.filet.netcheck

import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One TCP connect, timed. What Network check means by "answers": something accepted a connection
 * at that address and port, which is the step every Filet transfer starts with.
 */
object NetProbe {

    /** How long one address gets. Long enough for a phone waking its Wi-Fi, short enough to list. */
    const val CONNECT_MS = 2_500

    /** [ms] when it answered; [reason] in a few words when it didn't. */
    data class Result(val ok: Boolean, val ms: Long? = null, val reason: String? = null)

    // poke the port. see if it moves
    suspend fun tcp(host: String, port: Int, timeoutMs: Int = CONNECT_MS): Result = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            Result(true, ms = (System.nanoTime() - started) / 1_000_000)
        } catch (t: Throwable) {
            Result(false, reason = dev.niccc2007.filet.vfs.provider.net.NetUnreachable.reason(t))
        }
    }

    /**
     * "host:port" as typed, or null when it isn't one. An IPv6 literal goes in brackets
     * (`[fe80::1%wlan0]:8321`), the way a browser takes it; with no port, [defaultPort].
     */
    fun parse(typed: String, defaultPort: Int): Pair<String, Int>? {
        val t = typed.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("[")) {
            val close = t.indexOf(']')
            if (close < 2) return null
            val host = t.substring(1, close)
            val rest = t.substring(close + 1)
            // port is whatever comes after the colon
            val port = if (rest.isEmpty()) defaultPort else rest.removePrefix(":").toIntOrNull() ?: return null
            return (host to port).takeIf { port in 1..65535 }
        }
        val colons = t.count { it == ':' }
        if (colons > 1) return (t to defaultPort).takeIf { defaultPort in 1..65535 }
        val host = t.substringBefore(':')
        val port = if (colons == 0) defaultPort else t.substringAfter(':').toIntOrNull() ?: return null
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        return (host to port).takeIf { port in 1..65535 }
    }
}
