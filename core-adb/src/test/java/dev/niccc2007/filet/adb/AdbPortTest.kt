package dev.niccc2007.filet.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

class AdbPortTest {
    private val here = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    /** A program that reads a greeting and answers with [answer]. */
    private fun server(answer: ByteArray, then: (Int) -> Unit) = ServerSocket(0, 5, here).use { s ->
        thread(isDaemon = true) { runCatching { while (true) s.accept().use { c -> c.getInputStream().read(ByteArray(64)); c.getOutputStream().write(answer); Thread.sleep(50) } } }
        then(s.localPort)
    }

    private fun message(command: Int) = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(command).putInt(0x01000000).putInt(0).putInt(0).putInt(0).putInt(command.inv()).array()

    @Test fun `only a request for TLS is Wireless debugging`() {
        server(message(0x534c5453)) { assertTrue(AdbPort.isWireless(it)) }
        server(message(0x48545541)) { assertFalse("adb over a cable asks for a key", AdbPort.isWireless(it)) }
        server("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) { assertFalse(AdbPort.isWireless(it)) }
        server(ByteArray(0)) { assertFalse("silent", AdbPort.isWireless(it)) }
    }

    @Test fun `a port in use is told from a free one`() {
        val (used, free) = ServerSocket(0, 5, here).use { s -> s.localPort to ServerSocket(0, 5, here).use { it.localPort } }.let { (_, f) -> ServerSocket(0, 5, here) to f }
        used.use {
            assertEquals(listOf(it.localPort), AdbPort.taken(it.localPort, it.localPort) { true })
            if (free != it.localPort) assertEquals(emptyList<Int>(), AdbPort.taken(free, free) { true })
        }
    }

    @Test fun `called off, it finds nothing and ends`() = assertEquals(0, AdbPort.find { false })

    @Test fun `the greeting is adb's`() {
        val b = ByteBuffer.wrap(AdbPort.greeting()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("CNXN", String(AdbPort.greeting(), 0, 4))
        assertEquals("host::".length + 1, b.getInt(12))
        assertEquals(b.getInt(0).inv(), b.getInt(20))
        assertEquals("host::".sumOf { it.code }, b.getInt(16))
    }
}
