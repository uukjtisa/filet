package dev.niccc2007.filet.vfs.provider.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The share list's DCE/RPC and NDR bytes (C706, MS-RPCE, MS-SRVS), checked against the layouts
 * the specifications fix. The replies are built as Windows sends them.
 */
class SmbSharesTest {

    private fun le(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun `the bind asks for srvsvc 3_0 over NDR in one context`() {
        val b = SmbShares.bind(callId = 1)
        val bb = le(b)
        assertEquals(5, b[0].toInt()) // version
        assertEquals(11, b[2].toInt()) // bind
        assertEquals(3, b[3].toInt()) // first and last fragment
        assertEquals(0x10, b[4].toInt()) // little-endian data
        assertEquals(b.size, bb.getShort(8).toInt())
        assertEquals(1, bb.getInt(12))
        assertEquals(1, b[24].toInt()) // one context
        // srvsvc's UUID as it travels: 4b324fc8-1670-01d3-...
        assertEquals(0x4b324fc8, bb.getInt(32))
        assertEquals(0x1670, bb.getShort(36).toInt())
        assertEquals(0x01d3, bb.getShort(38).toInt())
        assertEquals(3, bb.getShort(48).toInt())
        assertEquals(0x8a885d04.toInt(), bb.getInt(52))
        assertEquals(2, bb.getInt(68))
        assertEquals(72, b.size)
    }

    /** A bind_ack accepting (or refusing) the one context, with a secondary address. */
    private fun ack(result: Int, port: String = "\\PIPE\\srvsvc"): ByteArray {
        val body = ByteArrayOutputStream()
        fun s(v: Int) = body.write(le(ByteArray(2)).putShort(v.toShort()).array())
        fun i(v: Int) = body.write(le(ByteArray(4)).putInt(v).array())
        s(4280); s(4280); i(0x1234)
        val sec = (port + "\u0000").toByteArray(Charsets.US_ASCII)
        s(sec.size); body.write(sec)
        while ((16 + body.size()) % 4 != 0) body.write(0)
        body.write(1); body.write(0); s(0) // one result
        s(result); s(0); body.write(ByteArray(20))
        val b = body.toByteArray()
        val head = le(ByteArray(16))
        head.put(5).put(0).put(12).put(3).put(byteArrayOf(0x10, 0, 0, 0)).putShort((16 + b.size).toShort()).putShort(0).putInt(1)
        return head.array() + b
    }

    @Test
    fun `an accepting bind_ack is read past its secondary address`() {
        assertTrue(SmbShares.bindAccepted(ack(0)))
        assertTrue(SmbShares.bindAccepted(ack(0, port = "\\PIPE\\ntsvcs")))
        assertFalse(SmbShares.bindAccepted(ack(2)))
        assertFalse(SmbShares.bindAccepted(byteArrayOf(5, 0, 13)))
    }

    @Test
    fun `the request is NetrShareEnum at level 1 for the server named`() {
        val r = SmbShares.enumRequest("\\\\PC", callId = 2)
        val bb = le(r)
        assertEquals(0, r[2].toInt()) // request
        assertEquals(r.size, bb.getShort(8).toInt())
        assertEquals(r.size - 24, bb.getInt(16)) // alloc hint is the stub
        assertEquals(15, bb.getShort(22).toInt()) // opnum
        // The server name, a conformant varying string: "\\PC" and its terminator, 5 characters.
        assertEquals(5, bb.getInt(28))
        assertEquals(0, bb.getInt(32))
        assertEquals(5, bb.getInt(36))
        assertEquals("\\\\PC\u0000", String(r, 40, 10, Charsets.UTF_16LE))
        // Padded to 4 after the string, then level 1 twice.
        assertEquals(1, bb.getInt(52))
        assertEquals(1, bb.getInt(56))
        assertEquals(-1, bb.getInt(r.size - 12)) // everything in one reply
    }

    /** A NetrShareEnum level 1 reply's stub, as Windows lays it out. */
    private fun reply(vararg shares: Triple<String, Long, String>): ByteArray {
        val o = ByteArrayOutputStream()
        fun i(v: Int) = o.write(le(ByteArray(4)).putInt(v).array())
        fun str(t: String) {
            while (o.size() % 4 != 0) o.write(0)
            val c = t + "\u0000"
            i(c.length); i(0); i(c.length)
            o.write(c.toByteArray(Charsets.UTF_16LE))
        }
        i(1); i(1); i(0x20000) // level, switch, container
        i(shares.size); i(0x20004); i(shares.size) // count, buffer, max count
        for ((n, share) in shares.withIndex()) {
            i(0x20008 + n * 8); i(share.second.toInt()); i(0x2000c + n * 8)
        }
        for ((name, _, remark) in shares) {
            str(name); str(remark)
        }
        while (o.size() % 4 != 0) o.write(0)
        i(shares.size); i(0); i(0) // total, resume handle, status
        return o.toByteArray()
    }

    @Test
    fun `the reply's shares are read with their types and remarks`() {
        val listed = SmbShares.parseEnum(
            reply(
                Triple("ADMIN$", 0x80000000L, "Remote Admin"),
                Triple("C$", 0x80000000L, "Default share"),
                Triple("IPC$", 0x80000003L, "Remote IPC"),
                Triple("Media", 0L, "Movies and music"),
                Triple("Users", 0L, ""),
                Triple("Printer", 1L, "Office"),
            ),
        )
        assertEquals(6, listed.size)
        assertEquals(SmbShares.Listed("Media", 0L, "Movies and music"), listed[3])
        assertEquals(0x80000003L, listed[2].type)
    }

    @Test
    fun `only the folders a person shared are offered`() {
        val shares = SmbShares.disks(
            listOf(
                SmbShares.Listed("ADMIN$", 0x80000000L, ""),
                SmbShares.Listed("IPC$", 0x80000003L, ""),
                SmbShares.Listed("Media", 0L, "Movies and music"),
                SmbShares.Listed("Printer", 1L, ""),
                SmbShares.Listed("hidden$", 0L, ""),
                SmbShares.Listed("Users", 0L, ""),
            ),
        )
        assertEquals(listOf(SmbShares.Share("Media", "Movies and music"), SmbShares.Share("Users", "")), shares)
    }

    @Test
    fun `an empty reply is no shares, not an error`() {
        assertEquals(emptyList<SmbShares.Listed>(), SmbShares.parseEnum(reply()))
    }

    private fun response(stub: ByteArray, last: Boolean = true, type: Int = 2): ByteArray {
        val h = le(ByteArray(24))
        h.put(5).put(0).put(type.toByte()).put((if (last) 3 else 1).toByte()).put(byteArrayOf(0x10, 0, 0, 0))
        h.putShort((24 + stub.size).toShort()).putShort(0).putInt(2).putInt(stub.size).putShort(0).put(0).put(0)
        return h.array() + stub
    }

    @Test
    fun `a response fragment gives its stub and says whether more follow`() {
        val f = SmbShares.fragment(response(byteArrayOf(1, 2, 3, 4), last = false))
        assertEquals(listOf<Byte>(1, 2, 3, 4), f.stub.toList())
        assertFalse(f.last)
        assertTrue(SmbShares.fragment(response(byteArrayOf(9))).last)
    }

    @Test(expected = IllegalStateException::class)
    fun `a fault is an error with its status`() {
        SmbShares.fragment(response(le(ByteArray(8)).putInt(0x5).array(), type = 3))
    }
}
