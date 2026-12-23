package dev.niccc2007.filet.webdav

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom

/**
 * The two-way half of Network check: "can that device reach this phone back?"
 *
 * One device reaching another says nothing about the way back. Routers that let traffic through
 * one way only (a guest band, a mesh node, a firewall with a one-sided rule) are exactly the case
 * where a phone sees a PC and the PC never sees the phone. So the asking phone opens a
 * [Listener] on a free port and asks the far device to connect to it; the far device [dial]s,
 * says the token, and hangs up. The asking side decides from what arrives, never from what the
 * far side claims.
 *
 * **It can never be pointed anywhere else.** The far side dials only the address the request came
 * from, so the endpoint cannot be used to make one device knock on a third. It writes one fixed
 * line ([GREETING] and a hex token), so it cannot be used to send chosen bytes to a service. Ports
 * below 1024 are refused, and a [Gate] caps how often it dials. Unauthenticated, like the hello
 * beside it: it reveals nothing the request didn't already know.
 *
 * Served at [PATH] by every WebDavServer (the PC tool and a phone's drive), and at [NEARBY_PATH]
 * by a phone's Nearby door. Plain `java.net`, so it runs on the PC tool too.
 */
object ReachBack {
    /** Beside the hello, so a server that answers one answers both. */
    const val PATH = FiletHello.PATH + "/reach"

    /** The Nearby door's POST, with the same `port=…&token=…` form body. */
    const val NEARBY_PATH = "/api/reach"

    /** The line the far side says on connecting, before the token. */
    const val GREETING = "FILET-REACH "

    /** How long one dial gets: a phone waking its Wi-Fi, not a slow server. */
    const val DIAL_MS = 2_500

    private val TOKEN = Regex("[0-9a-f]{16,64}")

    data class Ask(val port: Int, val token: String)

    /**
     * `port=…&token=…` from a query string or a form body, or null when it isn't one. Ports below
     * 1024 are refused: a listener Filet opens is never there, and those are the services worth
     * protecting.
     */
    fun parse(form: String): Ask? {
        val kv = form.trim().split('&').mapNotNull { pair ->
            val i = pair.indexOf('=')
            if (i <= 0) null else pair.substring(0, i) to pair.substring(i + 1)
        }.toMap()
        val port = kv["port"]?.toIntOrNull() ?: return null
        val token = kv["token"] ?: return null
        if (port !in 1024..65535 || !TOKEN.matches(token)) return null
        return Ask(port, token)
    }

    /** The form body or query that asks for [port] and [token]. */
    fun form(port: Int, token: String): String = "port=$port&token=$token"

    /** At most [max] dials in any [windowMs]; the rest are refused rather than queued. */
    class Gate(
        private val max: Int = 6,
        private val windowMs: Long = 10_000,
        private val clock: () -> Long = System::currentTimeMillis,
    ) {
        private val times = ArrayDeque<Long>()

        @Synchronized
        fun take(): Boolean {
            val now = clock()
            // only so many pokes per minute
            while (times.isNotEmpty() && now - times.first() >= windowMs) times.removeFirst()
            if (times.size >= max) return false
            times.addLast(now)
            return true
        }
    }

    /**
     * Connect to [to] at the asked port and say the token. [to] is always the asking socket's own
     * address; nothing a request says can change it. True when the line was written.
     */
    fun dial(to: InetAddress, ask: Ask, timeoutMs: Int = DIAL_MS): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(to, ask.port), timeoutMs)
            s.soTimeout = timeoutMs
            s.getOutputStream().apply {
                write((GREETING + ask.token + "\n").toByteArray(Charsets.US_ASCII))
                flush()
            }
        }
        true
    } catch (_: IOException) {
        false
    }

    /** What the far side answers, as JSON: whether its dial went through. */
    fun answer(dialled: Boolean): String = """{"dialled":$dialled}"""

    /**
     * The asking side: a listener on a free port on every address of this device, waiting for the
     * greeting with its own token. One per device asked, so answers can't be confused.
     */
    class Listener : Closeable {
        private val server = ServerSocket(0)
        val port: Int get() = server.localPort
        val token: String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

        /**
         * Waits up to [timeoutMs] for a connection that says this token, and answers the address it
         * came from, or null when none did. A connection that says anything else is dropped and the
         * wait goes on: something else on the network knocking is not an answer.
         */
        fun await(timeoutMs: Int): String? {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return null
                // the clock keeps going while we listen
                server.soTimeout = left.toInt().coerceAtLeast(1)
                val s = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    return null
                } catch (_: IOException) {
                    return null
                }
                s.use {
                    it.soTimeout = left.coerceAtMost(1_500).toInt().coerceAtLeast(1)
                    val line = try { firstLine(it.getInputStream()) } catch (_: IOException) { null }
                    if (line == GREETING + token) return it.inetAddress?.hostAddress
                }
            }
        }

        override fun close() {
            runCatching { server.close() }
        }

        private fun firstLine(input: InputStream): String {
            val sb = StringBuilder()
            while (sb.length < GREETING.length + 64) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                sb.append(b.toChar())
            }
            return sb.toString().trimEnd('\r')
        }
    }
}
