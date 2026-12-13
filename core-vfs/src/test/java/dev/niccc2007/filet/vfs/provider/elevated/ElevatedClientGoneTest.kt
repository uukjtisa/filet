package dev.niccc2007.filet.vfs.provider.elevated

import dev.niccc2007.filet.vfs.elevated.ElevatedWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

/**
 * A service that answered and then stops answering is reported gone once, whichever way the call
 * finds it gone.
 *
 * Bug identified here: a connection that opened and closed before the service's proof (a service
 * being killed as adbd restarts) marked it not running without telling Filet, so the start again
 * waited for the next 30-second look and the folder said "closed to apps" meanwhile.
 */
class ElevatedClientGoneTest {

    private val token = "0123456789abcdef0123456789abcdef"

    /** A stand-in for the service: answers [answers] pings properly, then closes every connection unanswered. */
    private fun service(answers: Int): ServerSocket {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        Thread {
            var left = answers
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    if (left-- <= 0) return@use
                    val input = DataInputStream(s.getInputStream())
                    val out = DataOutputStream(s.getOutputStream())
                    input.readInt()
                    input.readInt()
                    val nonce = ByteArray(ElevatedWire.NONCE).also { input.readFully(it) }
                    input.readFully(ByteArray(ElevatedWire.PROOF))
                    input.readUnsignedByte()
                    out.write(ElevatedWire.proof(token, ElevatedWire.Side.SERVICE, nonce))
                    out.writeByte(ElevatedWire.OK)
                    out.writeInt(ElevatedWire.VERSION); out.writeInt(2000); out.writeInt(1); out.writeUTF("usb"); out.writeLong(0)
                    out.flush()
                }
            }
        }.apply { isDaemon = true }.start()
        return server
    }

    @Test
    fun `a connection closed before the proof is reported gone once`() {
        service(answers = 1).use { server ->
            val gone = AtomicInteger()
            val client = ElevatedClient({ ElevatedWire.Endpoint(server.localPort, token) }, onGone = { gone.incrementAndGet() })
            assertNotNull(client.ping())
            assertTrue(client.running())
            assertNull(client.ping())
            assertEquals(1, gone.get())
            // Already known gone: a second failure says nothing new.
            assertNull(client.ping())
            assertEquals(1, gone.get())
        }
    }

    @Test
    fun `a refused connection is reported gone once`() {
        val server = service(answers = 1)
        val port = server.localPort
        val gone = AtomicInteger()
        val client = ElevatedClient({ ElevatedWire.Endpoint(port, token) }, onGone = { gone.incrementAndGet() })
        assertNotNull(client.ping())
        server.close()
        assertNull(client.ping())
        assertEquals(1, gone.get())
    }

    @Test
    fun `a service that never answered is not reported gone`() {
        service(answers = 0).use { server ->
            val gone = AtomicInteger()
            val client = ElevatedClient({ ElevatedWire.Endpoint(server.localPort, token) }, onGone = { gone.incrementAndGet() })
            assertNull(client.ping())
            assertEquals(0, gone.get())
        }
    }
}
