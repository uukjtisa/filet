package dev.niccc2007.filet.adb

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

/** A shell command's answer, from an adb that says it and hangs up, sooner or later. */
class AdbShellTest {
    private fun word(s: String) = ByteBuffer.wrap(s.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).int

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun DataInputStream.message(): Message {
        val b = ByteBuffer.wrap(ByteArray(24).also(::readFully)).order(ByteOrder.LITTLE_ENDIAN)
        return Message(b.getInt(0), b.getInt(4), b.getInt(8), ByteArray(b.getInt(12)).also(::readFully))
    }

    private fun bytes(command: String, arg0: Int, arg1: Int, data: String = ""): ByteArray {
        val d = data.toByteArray()
        return ByteBuffer.allocate(24 + d.size).order(ByteOrder.LITTLE_ENDIAN).putInt(word(command)).putInt(arg0).putInt(arg1)
            .putInt(d.size).putInt(d.sumOf { it.toInt() and 0xFF }).putInt(word(command).inv()).put(d).array()
    }

    /** Says [parts], waits [beforeCloseMs], and closes. */
    private fun answer(parts: List<String>, beforeCloseMs: Long): String =
        ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { s ->
                        val from = DataInputStream(s.getInputStream())
                        val to = s.getOutputStream()
                        while (true) {
                            val m = from.message()
                            if (m.command == word("CNXN")) to.write(bytes("CNXN", 0x01000001, 4096, "device::"))
                            if (m.command == word("OPEN")) {
                                to.write(bytes("OKAY", 7, m.arg0))
                                val all = parts.map { bytes("WRTE", 7, m.arg0, it) }
                                if (beforeCloseMs == 0L) to.write(all.reduce(ByteArray::plus) + bytes("CLSE", 7, m.arg0))
                                else { all.forEach(to::write); Thread.sleep(beforeCloseMs); to.write(bytes("CLSE", 7, m.arg0)) }
                            }
                        }
                    }
                }
            }
            val said = CompletableFuture.supplyAsync {
                FiletAdb.of(id).run { try { connect("127.0.0.1", server.localPort); shell("say") } finally { runCatching { close() } } }
            }
            said.get(10, TimeUnit.SECONDS)
        }

    private val id by lazy { FiletAdb.newIdentity() }

    @Test fun `an answer is whole when the other side hangs up at once`() = repeat(20) { assertEquals("one two", answer(listOf("one ", "two"), 0)) }

    @Test fun `and when it hangs up after everything was read`() = repeat(5) { assertEquals("started", answer(listOf("started"), 150)) }

    @Test fun `a command that says nothing answers nothing`() = assertEquals("", answer(emptyList(), 50))
}
