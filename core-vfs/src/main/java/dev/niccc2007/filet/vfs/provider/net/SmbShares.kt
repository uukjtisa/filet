package dev.niccc2007.filet.vfs.provider.net

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ImpersonationLevel
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.PipeShare
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumSet

/**
 * The shared folders a Windows PC or a NAS offers, read with the server's own share list.
 *
 * smbj speaks SMB2 and SMB3 but has no call for "which shares are there"; that question is a
 * remote procedure call, `NetrShareEnum` (MS-SRVS opnum 15), carried over the `srvsvc` named pipe
 * of the `IPC$` share. It is the same call Windows' `net view \\PC` and Finder's share list make.
 * The encoding here is the smallest correct subset of DCE/RPC (C706) and NDR: one bind, one
 * request, one reply, level 1 (name, type, remark). Decision: written here rather than taken
 * from a DCE/RPC library, because one call does not justify a dependency and its licence review,
 * and the bytes are fixed by the two specifications.
 *
 * Hidden shares (a name ending in `$`: `C$`, `ADMIN$`, `IPC$`) and anything that is not a disk
 * (printers, pipes, devices) are left out: none of them is a folder somebody shared.
 */
object SmbShares {

    /** One shared folder: its [name] and the [remark] the owner gave it, if any. */
    data class Share(val name: String, val remark: String)

    /** Lists [session]'s server's disk shares. Throws what smbj throws when it is refused. */
    fun list(session: Session): List<Share> {
        val ipc = session.connectShare("IPC$") as PipeShare
        try {
            ipc.open(
                "srvsvc",
                SMB2ImpersonationLevel.Impersonation,
                EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_WRITE_DATA, AccessMask.FILE_READ_ATTRIBUTES),
                null,
                EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ, SMB2ShareAccess.FILE_SHARE_WRITE),
                SMB2CreateDisposition.FILE_OPEN,
                null,
            ).use { pipe ->
                val ack = pipe.transact(bind(callId = 1))
                require(bindAccepted(ack)) { "the server refused the share list" }
                val server = "\\\\" + session.connection.remoteHostname
                var reply = pipe.transact(enumRequest(server, callId = 2))
                val stub = ByteArrayOutputStream()
                // keep asking for shares until windows shuts up
                while (true) {
                    val frag = fragment(reply)
                    stub.write(frag.stub)
                    if (frag.last) break
                    val buf = ByteArray(MAX_FRAG)
                    val n = pipe.read(buf)
                    if (n <= 0) break
                    reply = buf.copyOf(n)
                }
                return disks(parseEnum(stub.toByteArray()))
            }
        } finally {
            runCatching { ipc.close() }
        }
    }

    // ── the pure part, tested ──

    /** A share as the server lists it: [type] is MS-SRVS's STYPE word. */
    data class Listed(val name: String, val type: Long, val remark: String)

    /** The folders a person shared: disk shares, hidden ones left out, in the server's order. */
    fun disks(listed: List<Listed>): List<Share> = listed
        .filter { (it.type and 0xFFFF) == STYPE_DISKTREE && (it.type and STYPE_SPECIAL) == 0L && !it.name.endsWith("$") }
        .map { Share(it.name, it.remark) }

    /** The bind that asks for the srvsvc interface, version 3.0, in NDR. */
    fun bind(callId: Int): ByteArray {
        val body = le(4 + 2 + 2 + 4 + 4 + 20 + 20)
        body.putShort(MAX_FRAG.toShort()).putShort(MAX_FRAG.toShort()).putInt(0)
        body.put(ONE).put(ZERO).putShort(0) // one context
        body.putShort(0).put(ONE).put(ZERO) // context 0, one transfer syntax
        body.put(SRVSVC_UUID).putShort(3).putShort(0)
        body.put(NDR_UUID).putInt(2)
        return pdu(PTYPE_BIND, callId, body.array())
    }

    /** Whether a bind_ack accepted the first context. */
    fun bindAccepted(ack: ByteArray): Boolean {
        if (ack.size < 26 || ack[2].toInt() != PTYPE_BIND_ACK) return false
        val b = ByteBuffer.wrap(ack).order(ByteOrder.LITTLE_ENDIAN)
        var at = 16 + 2 + 2 + 4
        val secLen = b.getShort(at).toInt() and 0xFFFF
        at += 2 + secLen
        at = (at + 3) and 3.inv()
        if (at + 6 > ack.size) return false
        val results = ack[at].toInt() and 0xFF
        if (results < 1) return false
        return b.getShort(at + 4).toInt() == 0
    }

    /** NetrShareEnum at level 1, every share in one reply. */
    fun enumRequest(server: String, callId: Int): ByteArray {
        val s = ByteArrayOutputStream()
        // ServerName: a unique pointer to a conformant varying string.
        val chars = server + '\u0000'
        int(s, 0x00020000)
        int(s, chars.length)
        int(s, 0)
        int(s, chars.length)
        s.write(chars.toByteArray(Charsets.UTF_16LE))
        pad4(s)
        int(s, 1) // InfoStruct.Level
        int(s, 1) // the union's switch
        int(s, 0x00020004) // a pointer to an empty SHARE_INFO_1_CONTAINER
        int(s, 0) // EntriesRead
        int(s, 0) // Buffer, null
        int(s, -1) // PreferedMaximumLength: everything
        int(s, 0x00020008) // ResumeHandle, present
        int(s, 0)
        val stub = s.toByteArray()
        val body = le(8 + stub.size)
        body.putInt(stub.size).putShort(0).putShort(OPNUM_SHARE_ENUM.toShort()).put(stub)
        return pdu(PTYPE_REQUEST, callId, body.array())
    }

    /** A response PDU's stub, and whether it is the last fragment. */
    class Fragment(val stub: ByteArray, val last: Boolean)

    fun fragment(pdu: ByteArray): Fragment {
        require(pdu.size >= 24) { "a reply too short to read" }
        val type = pdu[2].toInt()
        if (type == PTYPE_FAULT) {
            val status = ByteBuffer.wrap(pdu).order(ByteOrder.LITTLE_ENDIAN).getInt(24)
            throw IllegalStateException("the share list was refused (0x%08x)".format(status))
        }
        require(type == PTYPE_RESPONSE) { "not a reply" }
        val b = ByteBuffer.wrap(pdu).order(ByteOrder.LITTLE_ENDIAN)
        val fragLen = b.getShort(8).toInt() and 0xFFFF
        val authLen = b.getShort(10).toInt() and 0xFFFF
        val end = (fragLen.coerceAtMost(pdu.size)) - (if (authLen > 0) authLen + 8 else 0)
        return Fragment(pdu.copyOfRange(24, end.coerceAtLeast(24)), (pdu[3].toInt() and PFC_LAST_FRAG) != 0)
    }

    /** The shares in a NetrShareEnum level 1 reply's stub. */
    fun parseEnum(stub: ByteArray): List<Listed> {
        val r = Reader(stub)
        r.int() // Level
        r.int() // switch
        if (r.int() == 0) return emptyList() // container pointer
        val count = r.int()
        if (r.int() == 0 || count == 0) return emptyList() // buffer pointer
        val max = r.int()
        val n = minOf(count, max)
        val heads = (0 until n).map { Triple(r.int(), r.int().toLong() and 0xFFFFFFFFL, r.int()) }
        return heads.map { (namePtr, type, remarkPtr) ->
            val name = if (namePtr != 0) r.string() else ""
            val remark = if (remarkPtr != 0) r.string() else ""
            Listed(name, type, remark)
        }
    }

    private class Reader(private val bytes: ByteArray) {
        private val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        private var at = 0
        fun int(): Int {
            at = (at + 3) and 3.inv()
            require(at + 4 <= bytes.size) { "the share list ended early" }
            return b.getInt(at).also { at += 4 }
        }
        fun string(): String {
            int() // max count
            int() // offset
            val actual = int()
            require(actual in 0..4096 && at + actual * 2 <= bytes.size) { "a share name that does not fit" }
            val s = String(bytes, at, actual * 2, Charsets.UTF_16LE)
            at += actual * 2
            return s.trimEnd('\u0000')
        }
    }

    private fun pdu(type: Int, callId: Int, body: ByteArray): ByteArray {
        val b = le(16 + body.size)
        b.put(5.toByte()).put(ZERO).put(type.toByte()).put((PFC_FIRST_FRAG or PFC_LAST_FRAG).toByte())
        b.put(byteArrayOf(0x10, 0, 0, 0))
        b.putShort((16 + body.size).toShort()).putShort(0).putInt(callId)
        b.put(body)
        return b.array()
    }

    private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    private fun int(s: ByteArrayOutputStream, v: Int) {
        s.write(le(4).putInt(v).array())
    }

    private fun pad4(s: ByteArrayOutputStream) {
        while (s.size() % 4 != 0) s.write(0)
    }

    /** A GUID as it travels: the first three fields little-endian, the rest as written. */
    private fun guid(text: String): ByteArray {
        val hex = text.replace("-", "")
        val raw = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        fun swap(from: Int, len: Int) = raw.copyOfRange(from, from + len).reversedArray()
        return swap(0, 4) + swap(4, 2) + swap(6, 2) + raw.copyOfRange(8, 16)
    }

    private val SRVSVC_UUID = guid("4b324fc8-1670-01d3-1278-5a47bf6ee188")
    private val NDR_UUID = guid("8a885d04-1ceb-11c9-9fe8-08002b104860")

    private const val ONE: Byte = 1
    private const val ZERO: Byte = 0
    private const val PTYPE_REQUEST = 0
    private const val PTYPE_RESPONSE = 2
    private const val PTYPE_FAULT = 3
    private const val PTYPE_BIND = 11
    private const val PTYPE_BIND_ACK = 12
    private const val PFC_FIRST_FRAG = 0x01
    private const val PFC_LAST_FRAG = 0x02
    private const val OPNUM_SHARE_ENUM = 15
    // 4280. i didn't pick it. microsoft did
    private const val MAX_FRAG = 4280
    private const val STYPE_DISKTREE = 0L
    private const val STYPE_SPECIAL = 0x80000000L
}
