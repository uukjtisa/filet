package dev.niccc2007.filet.remotes

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * The NetBIOS packets a PC's name is asked for and told with, byte for byte (RFC 1001/1002).
 * The replies here are built as a Windows PC sends them.
 */
class NetBiosTest {

    @Test
    fun `a name is encoded as RFC 1001's own example`() {
        // RFC 1001 section 14.1: "FRED" padded with spaces encodes to these 32 letters.
        val enc = NetBios.encode("FRED", 0x20)
        assertEquals(32, enc[0].toInt())
        assertEquals("EGFCEFEECACACACACACACACACACACACA", String(enc, 1, 32, Charsets.US_ASCII))
        assertEquals(0, enc[33].toInt())
    }

    @Test
    fun `a name is asked for upper case, as a workstation`() {
        val enc = NetBios.encode("desktop", 0x00)
        assertArrayEquals(NetBios.encode("DESKTOP", 0x00), enc)
        // The suffix byte 0x00 is the last pair, "AA".
        assertEquals("AA", String(enc, 31, 2, Charsets.US_ASCII))
    }

    @Test
    fun `a broadcast query carries the id, the broadcast flag and one question`() {
        val q = NetBios.nameQuery("PC", 0x1234)
        val b = ByteBuffer.wrap(q)
        assertEquals(0x1234, b.getShort(0).toInt())
        assertEquals(0x0110, b.getShort(2).toInt())
        assertEquals(1, b.getShort(4).toInt())
        assertEquals(0x0020, b.getShort(12 + 34).toInt())
    }

    @Test
    fun `the address in a positive answer is read`() {
        val reply = answer(0x1234, 0x0020, byteArrayOf(0, 0, 192.toByte(), 168.toByte(), 1, 5))
        assertEquals("192.168.1.5", NetBios.answerAddress(reply, 0x1234))
    }

    @Test
    fun `an answer to another question, or an error, is not taken`() {
        val reply = answer(0x1234, 0x0020, byteArrayOf(0, 0, 192.toByte(), 168.toByte(), 1, 5))
        assertNull(NetBios.answerAddress(reply, 0x9999))
        val refused = reply.copyOf().also { it[3] = (it[3].toInt() or 0x03).toByte() }
        assertNull(NetBios.answerAddress(refused, 0x1234))
    }

    @Test
    fun `a node status answer gives the machine's own name, not its workgroup`() {
        val names = ByteArrayOutputStream()
        names.write(3)
        names.write(entry("WORKGROUP", 0x00, group = true))
        names.write(entry("DESKTOP-7Q2L", 0x00, group = false))
        names.write(entry("DESKTOP-7Q2L", 0x20, group = false))
        val reply = answer(0x0042, 0x0021, names.toByteArray())
        assertEquals("DESKTOP-7Q2L", NetBios.statusName(reply, 0x0042))
    }

    @Test
    fun `a truncated answer is not read past its end`() {
        val reply = answer(0x0042, 0x0021, byteArrayOf(5) + entry("PC", 0x00, group = false))
        assertEquals("PC", NetBios.statusName(reply, 0x0042))
        assertNull(NetBios.statusName(reply.copyOf(40), 0x0042))
    }

    private fun entry(name: String, suffix: Int, group: Boolean): ByteArray {
        val b = ByteBuffer.allocate(18)
        val padded = name.padEnd(15, ' ').take(15)
        b.put(padded.toByteArray(Charsets.US_ASCII)).put(suffix.toByte()).putShort(if (group) 0x8400.toShort() else 0x0400)
        return b.array()
    }

    /** A response: header, the question's name echoed, type, class, TTL, length, data. */
    private fun answer(id: Int, type: Int, data: ByteArray): ByteArray {
        val name = NetBios.encode("X", 0x00)
        val b = ByteBuffer.allocate(12 + name.size + 10 + data.size)
        b.putShort(id.toShort()).putShort(0x8500.toShort()).putShort(0).putShort(1).putShort(0).putShort(0)
        b.put(name).putShort(type.toShort()).putShort(1).putInt(0).putShort(data.size.toShort()).put(data)
        return b.array()
    }
}
