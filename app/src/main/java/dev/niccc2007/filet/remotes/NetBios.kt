package dev.niccc2007.filet.remotes

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

/**
 * A Windows PC's name, both ways, over NetBIOS name service (RFC 1002, UDP 137).
 *
 * Android's resolver knows DNS and nothing else, and a home network's DNS rarely knows a PC's
 * name: Windows answers to its name over NetBIOS (and LLMNR), which is how `\\DESKTOP-7Q2L` works
 * from another PC. So a typed name is asked for by broadcast ([find]), and a PC the sweep found
 * by its address is asked what it is called ([nameOf]): without it a found row read as a bare
 * address, which is a stranger on the network rather than the person's own desktop.
 *
 * The packets are built and read by pure functions with their test (`NetBiosTest`).
 */
object NetBios {

    /**
     * The address answering to [name] on this network, or null when nothing did in [timeoutMs].
     * Asked of every IPv4 network this device is on, by broadcast.
     */
    fun find(name: String, timeoutMs: Int = 1500): String? = runCatching {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = timeoutMs
            val id = (System.nanoTime() and 0x7FFF).toInt()
            val ask = nameQuery(name, id)
            for (to in broadcasts()) {
                // shout into the lan like it's 1987
                runCatching { socket.send(DatagramPacket(ask, ask.size, InetAddress.getByName(to), PORT)) }
            }
            val until = System.currentTimeMillis() + timeoutMs
            val buf = ByteArray(1024)
            while (System.currentTimeMillis() < until) {
                val p = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(p)
                } catch (_: SocketTimeoutException) {
                    break
                }
                answerAddress(buf.copyOf(p.length), id)?.let { return@use it }
            }
            null
        }
    }.getOrNull()

    /** What the PC at [ip] calls itself, or null when it does not speak NetBIOS. */
    fun nameOf(ip: String, timeoutMs: Int = 800): String? = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val id = (System.nanoTime() and 0x7FFF).toInt()
            val ask = statusQuery(id)
            socket.send(DatagramPacket(ask, ask.size, InetAddress.getByName(ip), PORT))
            val buf = ByteArray(2048)
            val p = DatagramPacket(buf, buf.size)
            socket.receive(p)
            statusName(buf.copyOf(p.length), id)
        }
    }.getOrNull()

    // ── the pure part ──

    /** A broadcast name query for [name] as a workstation (suffix 0x00). */
    fun nameQuery(name: String, id: Int): ByteArray {
        val b = ByteBuffer.allocate(12 + 34 + 4)
        b.putShort(id.toShort()).putShort(0x0110).putShort(1).putShort(0).putShort(0).putShort(0)
        b.put(encode(name, 0x00)).putShort(TYPE_NB).putShort(CLASS_IN)
        return b.array()
    }

    /** A node status query (`*`), sent to one address. */
    fun statusQuery(id: Int): ByteArray {
        val b = ByteBuffer.allocate(12 + 34 + 4)
        b.putShort(id.toShort()).putShort(0x0000).putShort(1).putShort(0).putShort(0).putShort(0)
        b.put(encode("*", 0x00, pad = 0)).putShort(TYPE_NBSTAT).putShort(CLASS_IN)
        return b.array()
    }

    /**
     * A NetBIOS name as it travels (first-level encoding): 15 characters padded, a suffix byte,
     * each byte split into two letters from `A`, behind a length of 32 and ending in a zero.
     */
    fun encode(name: String, suffix: Int, pad: Int = 0x20): ByteArray {
        val raw = ByteArray(16) { pad.toByte() }
        val bytes = name.uppercase().toByteArray(Charsets.US_ASCII)
        // 15 letters for a pc name. netbios was a mistake
        for (i in 0 until minOf(15, bytes.size)) raw[i] = bytes[i]
        raw[15] = suffix.toByte()
        val out = ByteArray(34)
        out[0] = 32
        for (i in 0 until 16) {
            val v = raw[i].toInt() and 0xFF
            out[1 + i * 2] = ('A'.code + (v shr 4)).toByte()
            out[2 + i * 2] = ('A'.code + (v and 0x0F)).toByte()
        }
        out[33] = 0
        return out
    }

    /** The first address in a positive name query response to [id], or null. */
    fun answerAddress(reply: ByteArray, id: Int): String? {
        val r = answer(reply, id, TYPE_NB) ?: return null
        val (b, at, len) = r
        if (len < 6) return null
        val ip = ByteArray(4) { b.get(at + 2 + it) }
        return InetAddress.getByAddress(ip).hostAddress
    }

    /**
     * The machine's own name in a node status response: the first unique (not group) name with
     * the workstation or file server suffix. Trimmed of its padding.
     */
    fun statusName(reply: ByteArray, id: Int): String? {
        val r = answer(reply, id, TYPE_NBSTAT) ?: return null
        val (b, at, len) = r
        if (len < 1) return null
        val count = b.get(at).toInt() and 0xFF
        var fallback: String? = null
        for (i in 0 until count) {
            val start = at + 1 + i * 18
            if (start + 18 > at + len || start + 18 > reply.size) break
            val name = String(reply, start, 15, Charsets.US_ASCII).trimEnd(' ', '\u0000')
            val suffix = reply[start + 15].toInt() and 0xFF
            val group = (b.getShort(start + 16).toInt() and 0x8000) != 0
            if (group || name.isEmpty()) continue
            if (suffix == 0x00 || suffix == 0x20) return name
            if (fallback == null) fallback = name
        }
        return fallback
    }

    /** The answer record of a response to [id] of [type]: the buffer, where its data starts, and its length. */
    private fun answer(reply: ByteArray, id: Int, type: Short): Triple<ByteBuffer, Int, Int>? {
        if (reply.size < 12 + 34 + 10) return null
        val b = ByteBuffer.wrap(reply)
        if ((b.getShort(0).toInt() and 0xFFFF) != (id and 0xFFFF)) return null
        val flags = b.getShort(2).toInt() and 0xFFFF
        if (flags and 0x8000 == 0 || flags and 0x000F != 0) return null // not a response, or an error
        if ((b.getShort(6).toInt() and 0xFFFF) < 1) return null
        var at = 12
        // The name: labels to a zero, or a pointer.
        while (at < reply.size) {
            val len = reply[at].toInt() and 0xFF
            if (len == 0) { at += 1; break }
            if (len and 0xC0 == 0xC0) { at += 2; break }
            at += 1 + len
        }
        if (at + 10 > reply.size) return null
        if (b.getShort(at) != type) return null
        val dataLen = b.getShort(at + 8).toInt() and 0xFFFF
        val data = at + 10
        if (data + dataLen > reply.size) return null
        return Triple(b, data, dataLen)
    }

    /** Every IPv4 broadcast address this device can send to, and the all-ones one. */
    private fun broadcasts(): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            for (nif in NetworkInterface.getNetworkInterfaces().toList()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (ia in nif.interfaceAddresses) {
                    if (ia.address !is Inet4Address) continue
                    ia.broadcast?.hostAddress?.let { out += it }
                }
            }
        }
        out += "255.255.255.255"
        return out.toList()
    }

    // port 137. still alive. somehow
    private const val PORT = 137
    private const val TYPE_NB: Short = 0x0020
    private const val TYPE_NBSTAT: Short = 0x0021
    private const val CLASS_IN: Short = 0x0001
}
