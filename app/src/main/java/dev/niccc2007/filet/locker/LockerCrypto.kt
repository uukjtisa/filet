package dev.niccc2007.filet.locker

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The Locker's encryption: what a locked file looks like on disk, and how the key is kept.
 *
 * ## Why chunks, and not one stream
 *
 * AES-GCM over a whole file is the obvious shape and it fails on Android in a way that only shows
 * on a big file: the platform's GCM decrypt holds back every byte until it has checked the tag at
 * the very end, so opening a 2 GB video in the Locker would mean 2 GB in memory before the first
 * frame. A file here is a run of chunks of [CHUNK] bytes, each sealed on its own, so a reader holds
 * one chunk at a time and a player can start at any chunk without reading the ones before it.
 *
 * Each chunk's nonce is the file's random prefix, the chunk's number and a flag on the last one,
 * and the file's header is bound into every chunk. So a chunk cannot be moved to another place in
 * the file, swapped in from another file, or the file cut short at a chunk boundary, without the
 * read failing - the three things a chunked format gets wrong when it seals the chunks alone.
 *
 * ## One key per file (`FLK2`)
 *
 * A file written now is sealed under its own key, [fileKey] of the Locker's key and the file's id,
 * and the id is bound into every chunk as well. Bug identified here: under `FLK1` every file used
 * the Locker's one key and nothing tied a sealed file to its entry, so two sealed files swapped on
 * disk each opened cleanly as the other - a picture could be made to show under another's name by
 * anything able to write the folder. Now the swapped file fails to open. It also retires the one
 * question the shared key left open, two files drawing the same random 7-byte nonce prefix.
 * `FLK1` files are still read, with the Locker's key; nothing is sealed again.
 *
 * ## The key
 *
 * Files are sealed with one random key, which is itself kept sealed under a key made from the
 * password ([derive], PBKDF2 with SHA-256). Changing the password re-seals that one key and
 * touches no file. A wrong password is a failed seal, not a comparison against a stored hash, so
 * nothing on disk can be checked against guesses faster than the derivation allows.
 *
 * Pure `javax.crypto`, so all of it is tested off the device.
 */
object LockerCrypto {

    /** Plain bytes per chunk. 64 KiB: small enough to hold, large enough that the tags cost little. */
    const val CHUNK = 64 * 1024

    private const val TAG_BITS = 128
    private const val TAG = TAG_BITS / 8
    private const val PREFIX = 7
    private val MAGIC = byteArrayOf('F'.code.toByte(), 'L'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
    private val MAGIC2 = byteArrayOf('F'.code.toByte(), 'L'.code.toByte(), 'K'.code.toByte(), '2'.code.toByte())
    private val FILE_INFO = "filet-locker-file:".toByteArray()

    /** The header: magic, chunk size and the file's nonce prefix. Bound into every chunk. */
    const val HEADER = 4 + 4 + PREFIX

    /**
     * PBKDF2 rounds. OWASP's figure for PBKDF2-HMAC-SHA256 is 600,000; this is a third of it, so
     * unlocking takes under a second on a mid-range phone. The file key is random, so a guess
     * has to go through this for every attempt and has nothing faster to test against.
     */
    const val ROUNDS = 210_000

    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    /** A new random file key. */
    fun newKey(): ByteArray = randomBytes(32)

    /** The key that seals the file key, from [password] and [salt]. Slow on purpose: see [ROUNDS]. */
    fun derive(password: CharArray, salt: ByteArray, rounds: Int = ROUNDS): ByteArray {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * HKDF with HMAC-SHA256 (RFC 5869): [length] bytes from [ikm], [salt] and [info]. Used to make
     * keys from a key that is already random, so it has no rounds; it is not for passwords.
     */
    fun hkdf(ikm: ByteArray, salt: ByteArray?, info: ByteArray, length: Int = 32): ByteArray {
        require(length in 1..255 * 32) { "hkdf length $length" }
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt == null || salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream(length)
        var t = ByteArray(0)
        var n = 1
        while (out.size() < length) {
            mac.update(t)
            mac.update(info)
            mac.update(n.toByte())
            t = mac.doFinal()
            out.write(t, 0, minOf(t.size, length - out.size()))
            n++
        }
        prk.fill(0)
        return out.toByteArray()
    }

    /** The key that seals the file with id [id], from the Locker's key. See `FLK2` above. */
    fun fileKey(lockerKey: ByteArray, id: String): ByteArray = hkdf(lockerKey, null, FILE_INFO + id.toByteArray())

    /** [plain] sealed under [key]: a fresh 12-byte nonce, then the sealed bytes. For small things. */
    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val nonce = randomBytes(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        if (aad != null) c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    /** What [seal] made, or null when [key] is wrong or a byte has changed. */
    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray? = null): ByteArray? {
        if (sealed.size < 12 + TAG) return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, 12))
            if (aad != null) c.updateAAD(aad)
            c.doFinal(sealed, 12, sealed.size - 12)
        } catch (_: AEADBadTagException) {
            null
        }
    }

    /** Seals [input] into [output] as chunks under [key]. Returns the plain byte count. */
    fun encrypt(key: ByteArray, input: InputStream, output: OutputStream, chunk: Int = CHUNK, id: String? = null): Long {
        val w = ChunkWriter(key, output, chunk, id)
        val buf = ByteArray(minOf(chunk, 1 shl 16))
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            w.write(buf, 0, r)
        }
        w.close()
        return w.written
    }

    /**
     * An OutputStream that seals what is written to it, for a writer that pushes bytes rather
     * than handing over a stream - a copy into the Locker is one. [close] seals the last chunk
     * and closes [output]; until then the file is not readable, which is the point: a copy that
     * stops half way leaves a file that fails to open rather than one that opens short.
     */
    fun encrypting(key: ByteArray, output: OutputStream, chunk: Int = CHUNK, id: String? = null): OutputStream =
        ChunkWriter(key, output, chunk, id)

    /**
     * Seals under [key] itself as `FLK1` when [id] is null, which only tests still do; with an id,
     * under that file's own key as `FLK2`.
     */
    private class ChunkWriter(key: ByteArray, private val output: OutputStream, private val chunk: Int, id: String?) : OutputStream() {
        private val header = ByteBuffer.allocate(HEADER).put(if (id == null) MAGIC else MAGIC2).putInt(chunk).put(randomBytes(PREFIX)).array()
        private val aad = aadOf(header, id)
        private val k = SecretKeySpec(if (id == null) key else fileKey(key, id), "AES")
        private val c = Cipher.getInstance("AES/GCM/NoPadding")
        // A full chunk is held back until a byte after it arrives, because only then is it
        // known not to be the last - and the last is sealed differently.
        private val pending = ByteArray(chunk)
        private var filled = 0
        private var index = 0
        private var closed = false
        var written = 0L
            private set

        init {
            output.write(header)
        }

        private fun seal(last: Boolean) {
            c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce(header, index, last)))
            c.updateAAD(aad)
            output.write(c.doFinal(pending, 0, filled))
            index++
            filled = 0
        }

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            check(!closed) { "closed" }
            var at = off
            var left = len
            while (left > 0) {
                if (filled == chunk) seal(last = false)
                val n = minOf(left, chunk - filled)
                System.arraycopy(b, at, pending, filled, n)
                filled += n
                at += n
                left -= n
                written += n
            }
        }

        override fun flush() = output.flush()

        override fun close() {
            if (closed) return
            closed = true
            seal(last = true)
            output.close()
        }
    }

    /**
     * The plain bytes of a sealed file from [offset] on, for a seek. [input] is the sealed file
     * from its first byte, and should skip cheaply - a file stream does, by moving its position -
     * since everything before the chunk holding [offset] is skipped rather than read.
     */
    fun decryptingAt(key: ByteArray, input: InputStream, offset: Long, id: String? = null): InputStream {
        require(offset >= 0) { "bad offset $offset" }
        val header = ByteArray(HEADER)
        // not our file. get out
        if (input.readNBytesCompat(header) != HEADER) throw java.io.IOException("not a Locker file")
        val chunk = ChunkReader.chunkOf(header)
        val first = offset / chunk
        skipFully(input, first * (chunk + TAG))
        val reader = ChunkReader(key, input, id, header, first.toInt())
        var drop = offset - first * chunk
        while (drop > 0) {
            val n = reader.skip(drop)
            if (n <= 0) break
            drop -= n
        }
        return reader
    }

    /** The plain size of a sealed file of [sealedSize] bytes, without opening it. */
    fun plainSize(sealedSize: Long, chunk: Int = CHUNK): Long {
        val body = sealedSize - HEADER
        if (body < TAG) return 0
        val full = body / (chunk + TAG)
        val rest = body % (chunk + TAG)
        return full * chunk + if (rest >= TAG) rest - TAG else 0
    }

    private fun skipFully(input: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val s = input.skip(left)
            if (s > 0) { left -= s; continue }
            if (input.read() < 0) throw EOFException("Locker file cut short")
            left--
        }
    }

    /**
     * A stream of the plain bytes of a sealed file. Reads one chunk at a time; a changed, moved or
     * missing chunk ends it with [java.io.IOException], never with wrong bytes.
     */
    fun decrypting(key: ByteArray, input: InputStream, id: String? = null): InputStream = ChunkReader(key, input, id)

    /**
     * Reads either format: an `FLK1` file with [key] itself, an `FLK2` file with the key of [id],
     * which it cannot be read without.
     */
    private class ChunkReader(
        key: ByteArray,
        private val input: InputStream,
        id: String?,
        known: ByteArray? = null,
        private var index: Int = 0,
    ) : InputStream() {
        private val header = known ?: ByteArray(HEADER)
        private val chunk: Int
        private val k: SecretKeySpec
        private val aad: ByteArray
        private val c = Cipher.getInstance("AES/GCM/NoPadding")
        private var buffer = ByteArray(0)
        private var at = 0
        private var ended = false

        init {
            if (known == null && input.readNBytesCompat(header) != HEADER) throw java.io.IOException("not a Locker file")
            chunk = chunkOf(header)
            val second = header.copyOfRange(0, 4).contentEquals(MAGIC2)
            if (second && id == null) throw java.io.IOException("a Locker file that needs its id to open")
            k = SecretKeySpec(if (second) fileKey(key, id!!) else key, "AES")
            aad = aadOf(header, if (second) id else null)
        }

        companion object {
            fun chunkOf(header: ByteArray): Int {
                val magic = header.copyOfRange(0, 4)
                // two magics because i changed my mind once
                if (!magic.contentEquals(MAGIC) && !magic.contentEquals(MAGIC2)) throw java.io.IOException("not a Locker file")
                val chunk = ByteBuffer.wrap(header, 4, 4).int
                if (chunk <= 0 || chunk > 16 * 1024 * 1024) throw java.io.IOException("not a Locker file")
                return chunk
            }
        }

        private fun fill(): Boolean {
            if (ended) return false
            val sealed = readFully(input, chunk + TAG)
            if (sealed.size < TAG) throw EOFException("Locker file cut short")
            // A sealed chunk shorter than a full one can only be the last; a full one may be too.
            val plain = tryOpen(sealed, last = sealed.size < chunk + TAG)
                ?: (if (sealed.size == chunk + TAG) tryOpen(sealed, last = true)?.also { ended = true } else null)
                ?: throw java.io.IOException("Locker file damaged at chunk $index")
            if (sealed.size < chunk + TAG) ended = true
            buffer = plain
            at = 0
            index++
            return true
        }

        private fun tryOpen(sealed: ByteArray, last: Boolean): ByteArray? = try {
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce(header, index, last)))
            c.updateAAD(aad)
            c.doFinal(sealed)
        } catch (_: AEADBadTagException) {
            null
        }

        override fun read(): Int {
            while (at >= buffer.size) if (!fill()) return -1
            return buffer[at++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (at >= buffer.size) if (!fill()) return -1
            val n = minOf(len, buffer.size - at)
            System.arraycopy(buffer, at, b, off, n)
            at += n
            return n
        }

        override fun close() = input.close()
    }

    /**
     * Any byte range of a sealed file, for a reader that seeks: Android's media and PDF readers
     * jump around a file rather than reading it front to back, and each jump opened as a new
     * [decryptingAt] stream would read and check a chunk again for every small read inside it.
     * This opens only the chunks a read touches and keeps the last [keep] of them.
     *
     * Knows which chunk is the last from the file's size, so a full-size last chunk is opened once,
     * not tried both ways as the streaming reader has to.
     */
    /**
     * Where a [SealedReader] reads a sealed file from, at any position: a file on disk
     * ([ChannelSource]), or a file inside a backup being looked inside.
     */
    interface SealedSource : java.io.Closeable {
        fun size(): Long

        /** Reads into [into] from [at]; the count, or -1 at the end. */
        fun read(into: java.nio.ByteBuffer, at: Long): Int
    }

    /** A sealed file on disk. */
    class ChannelSource(private val c: java.nio.channels.FileChannel) : SealedSource {
        override fun size(): Long = c.size()
        override fun read(into: java.nio.ByteBuffer, at: Long): Int = c.read(into, at)
        override fun close() = c.close()
    }

    class SealedReader(
        key: ByteArray,
        private val file: SealedSource,
        id: String?,
        private val keep: Int = 4,
        private val onClose: (SealedReader) -> Unit = {},
    ) : java.io.Closeable {
        @Volatile private var cut = false
        private val header = ByteArray(HEADER)
        private val chunk: Int
        private val k: SecretKeySpec
        private val aad: ByteArray
        private val sealedSize = file.size()
        private val c = Cipher.getInstance("AES/GCM/NoPadding")
        private val kept = object : LinkedHashMap<Int, ByteArray>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?) = size > keep
        }

        /** The plain size, from the sealed size alone. */
        val size: Long
        private val lastIndex: Int

        init {
            val buf = java.nio.ByteBuffer.wrap(header)
            // if it reads short, scream
            while (buf.hasRemaining()) if (file.read(buf, buf.position().toLong()) < 0) throw java.io.IOException("not a Locker file")
            chunk = ChunkReader.chunkOf(header)
            val second = header.copyOfRange(0, 4).contentEquals(MAGIC2)
            if (second && id == null) throw java.io.IOException("a Locker file that needs its id to open")
            k = SecretKeySpec(if (second) fileKey(key, id!!) else key, "AES")
            aad = aadOf(header, if (second) id else null)
            size = plainSize(sealedSize, chunk)
            // An empty file is one empty last chunk; otherwise the writer never leaves an empty one.
            lastIndex = if (size == 0L) 0 else ((size - 1) / chunk).toInt()
        }

        /** Up to [len] plain bytes from [pos] into [into]; -1 at or past the end. */
        @Synchronized
        fun read(pos: Long, into: ByteArray, off: Int, len: Int): Int {
            if (cut) throw java.io.IOException("the Locker is locked")
            require(pos >= 0 && off >= 0 && len >= 0 && off + len <= into.size) { "bad read" }
            if (pos >= size) return -1
            var done = 0
            var at = pos
            while (done < len && at < size) {
                val index = (at / chunk).toInt()
                val plain = open(index)
                val inside = (at - index.toLong() * chunk).toInt()
                val n = minOf(len - done, plain.size - inside)
                if (n <= 0) break
                System.arraycopy(plain, inside, into, off + done, n)
                done += n
                at += n
            }
            return done
        }

        private fun open(index: Int): ByteArray {
            kept[index]?.let { return it }
            val from = HEADER + index.toLong() * (chunk + TAG)
            val length = minOf((chunk + TAG).toLong(), sealedSize - from).toInt()
            if (length < TAG) throw EOFException("Locker file cut short")
            val sealed = java.nio.ByteBuffer.allocate(length)
            while (sealed.hasRemaining()) {
                if (file.read(sealed, from + sealed.position()) < 0) throw EOFException("Locker file cut short")
            }
            val plain = try {
                c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, nonce(header, index, index == lastIndex)))
                c.updateAAD(aad)
                c.doFinal(sealed.array())
            } catch (_: AEADBadTagException) {
                throw java.io.IOException("Locker file damaged at chunk $index")
            }
            kept[index] = plain
            return plain
        }

        /** Stops every read from here on and forgets the plain chunks it kept: the Locker locked. */
        fun cut() {
            cut = true
            runCatching { file.close() }
            synchronized(this) { kept.clear() }
        }

        override fun close() {
            cut()
            onClose(this)
        }
    }

    /** What every chunk is bound to: the header, and for `FLK2` the file's id after it. */
    private fun aadOf(header: ByteArray, id: String?): ByteArray = if (id == null) header else header + id.toByteArray()

    /** The 12-byte nonce of chunk [index]: the file's prefix, the index, and whether it is the last. */
    private fun nonce(header: ByteArray, index: Int, last: Boolean): ByteArray =
        ByteBuffer.allocate(12).put(header, 8, PREFIX).putInt(index).put(if (last) 1 else 0).array()

    /** Up to [n] bytes, fewer only at the end of [input]. */
    private fun readFully(input: InputStream, n: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(n, 1 shl 16))
        val buf = ByteArray(minOf(n, 1 shl 16))
        var left = n
        while (left > 0) {
            val r = input.read(buf, 0, minOf(left, buf.size))
            if (r < 0) break
            out.write(buf, 0, r)
            left -= r
        }
        return out.toByteArray()
    }

    internal fun InputStream.readNBytesCompat(into: ByteArray): Int {
        var got = 0
        while (got < into.size) {
            val r = read(into, got, into.size - got)
            if (r < 0) break
            got += r
        }
        return got
    }
}
