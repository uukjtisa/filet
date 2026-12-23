package dev.niccc2007.filet.desktop.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * The small process's end: it sends every value in [values] as it changes and does what the window
 * asks for by name in [calls].
 *
 * One window at a time: a new one takes the place of the last, which is what a window started again
 * after a crash needs. A window that goes away costs nothing here: its collectors end with its socket
 * and the values carry on without anybody watching.
 */
internal class CoreLink(
    private val build: String,
    private val values: Map<String, StateFlow<*>>,
    private val calls: Map<String, suspend (List<Any?>) -> Any?>,
    /** A window has connected, or the last one has gone. */
    private val watched: (Boolean) -> Unit = {},
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val door = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
    private var last: Socket? = null

    val port: Int get() = door.localPort

    /** Handed to the window in its environment, never on its command line, where any program can read it. */
    val token: String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun open() {
        Thread({
            while (!door.isClosed) {
                // someone's at the door
                val s = runCatching { door.accept() }.getOrNull() ?: break
                scope.launch { runCatching { serve(s) }; runCatching { s.close() } }
            }
        }, "filet-link").apply { isDaemon = true; start() }
    }

    private suspend fun serve(s: Socket) {
        s.tcpNoDelay = true
        s.soTimeout = HELLO_MS
        val from = DataInputStream(s.getInputStream().buffered())
        if (!Wire.welcome(Wire.readHello(from), token, build)) return
        s.soTimeout = 0
        synchronized(this) { last?.let { runCatching { it.close() } }; last = s }
        val out = DataOutputStream(s.getOutputStream().buffered())
        val mine = Job(scope.coroutineContext[Job])
        val here = CoroutineScope(scope.coroutineContext + mine)
        fun say(m: Wire.Said) = runCatching { synchronized(out) { Wire.write(out, m) } }.onFailure { runCatching { s.close() } }
        watched(true)
        try {
            // A flow keeps only its newest value, so a window that is slow to draw misses the ones
            // between and never falls behind.
            for ((name, flow) in values) here.launch { flow.collect { say(Wire.Value(name, it)) } }
            while (true) {
                val asked = Wire.read(from) as? Wire.Call ?: continue
                here.launch {
                    val done = runCatching { (calls[asked.name] ?: error("no such call: ${asked.name}"))(asked.args) }
                    say(Wire.Done(asked.id, done.getOrNull(), done.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }))
                }
            }
        } finally {
            mine.cancel()
            val still = synchronized(this) { (last === s).also { if (it) last = null } }
            if (still) watched(false)
        }
    }

    override fun close() {
        runCatching { door.close() }
        synchronized(this) { last?.let { runCatching { it.close() } } }
        scope.cancel()
    }

    private companion object {
        /** A caller that says nothing is not a window. */
        const val HELLO_MS = 3_000
    }
}
