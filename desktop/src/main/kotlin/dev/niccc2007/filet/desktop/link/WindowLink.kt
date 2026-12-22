package dev.niccc2007.filet.desktop.link

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** The window's end of [CoreLink]: the same values as flows to draw from, and the same calls. */
internal class WindowLink(port: Int, token: String, build: String) : AutoCloseable {
    private val socket = Socket(InetAddress.getLoopbackAddress(), port).apply { tcpNoDelay = true }
    private val out = DataOutputStream(socket.getOutputStream().buffered())
    private val flows = ConcurrentHashMap<String, MutableStateFlow<Any?>>()
    private val waiting = ConcurrentHashMap<Long, CompletableDeferred<Any?>>()
    private val ids = AtomicLong()
    private val _up = MutableStateFlow(true)

    /** False once the small process has gone: the window has nothing left to show and closes. */
    val up: StateFlow<Boolean> = _up.asStateFlow()

    init {
        Wire.writeRaw(out, Wire.hello(token, build))
        Thread({
            runCatching {
                val from = DataInputStream(socket.getInputStream().buffered())
                while (true) when (val m = Wire.read(from)) {
                    is Wire.Value -> flows.getOrPut(m.name) { MutableStateFlow(m.value) }.value = m.value
                    is Wire.Done -> waiting.remove(m.id)?.let { w ->
                        if (m.failed != null) w.completeExceptionally(IOException(m.failed)) else w.complete(m.value)
                    }
                    is Wire.Call -> Unit
                }
            }
            _up.value = false
            for (id in waiting.keys) waiting.remove(id)?.completeExceptionally(IOException("Filet Desktop has stopped"))
        }, "filet-link").apply { isDaemon = true; start() }
    }

    /** The value called [name], [first] until it arrives. Ask for each with one [first] only. */
    @Suppress("UNCHECKED_CAST")
    fun <T> value(name: String, first: T): StateFlow<T> = flows.getOrPut(name) { MutableStateFlow(first) } as StateFlow<T>

    /** Has [name] done and waits for what it gives back. Throws with the reason when it could not be. */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> call(name: String, vararg args: Any?): T {
        val id = ids.incrementAndGet()
        val done = CompletableDeferred<Any?>()
        waiting[id] = done
        try {
            withContext(Dispatchers.IO) { synchronized(out) { Wire.write(out, Wire.Call(id, name, args.toList())) } }
            if (!_up.value) throw IOException("Filet Desktop has stopped")
            return done.await() as T
        } finally {
            waiting.remove(id)
        }
    }

    override fun close() { runCatching { socket.close() } }
}
