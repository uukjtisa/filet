package dev.niccc2007.filet.identity

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * What a file holds, as a short name: its length and a hash of its first and last [SPAN] bytes.
 * Two files with the same print hold the same thing, wherever they are and whatever they are
 * called, so a renamed, moved or copied song is still the same song.
 *
 * Decision: the two ends, not the whole file. A song is read whole to measure its beat, and
 * hashing all of it again only to name the result would double that read. The first and last
 * 64 KiB differ between any two recordings (container headers, tags, the closing frames), and
 * the length rules out an edit that kept both ends. The alternative this replaced, the address
 * with the length and modification time, called a renamed song a stranger.
 */
object ContentPrint {
    // read a bit of the start and call it a fingerprint
    const val SPAN = 64 * 1024

    /** The print of a file [size] bytes long whose first and last bytes are [head] and [tail]. */
    fun of(size: Long, head: ByteArray, tail: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(size.toString().toByteArray())
        md.update(0)
        md.update(head)
        md.update(1)
        md.update(tail)
        val digest = md.digest()
        val hex = StringBuilder("c").append(java.lang.Long.toString(size, 36)).append('-')
        for (i in 0 until 12) hex.append(String.format("%02x", digest[i]))
        return hex.toString()
    }

    /** The print of the file behind [channel], [size] bytes long; null when it cannot be read. */
    fun read(channel: FileChannel, size: Long): String? = runCatching {
        if (size <= 0L) return null
        val head = readAt(channel, 0L, minOf(SPAN.toLong(), size).toInt())
        val tailStart = maxOf(0L, size - SPAN)
        val tail = readAt(channel, tailStart, (size - tailStart).toInt())
        of(size, head, tail)
    }.getOrNull()

    private fun readAt(channel: FileChannel, from: Long, n: Int): ByteArray {
        val buf = ByteBuffer.allocate(n)
        var at = from
        // fill the buffer. all of it. please
        while (buf.hasRemaining()) {
            val got = channel.read(buf, at)
            if (got < 0) break
            at += got
        }
        return buf.array().copyOf(buf.position())
    }
}
