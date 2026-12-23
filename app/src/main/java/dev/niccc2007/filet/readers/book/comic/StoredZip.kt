package dev.niccc2007.filet.readers.book.comic

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * A zip that is nowhere: the pages of a comic in another container, laid out as the uncompressed
 * zip the book engine knows how to read. Pure.
 *
 * Only its sizes and names exist. The engine reads a zip by asking for the end of it and then for
 * the parts it wants, so a page's bytes are asked of [page] when that page is, and never before.
 * That is what lets a comic in a RAR be read through the same locked page as every other book, with
 * nothing unpacked whole.
 *
 * Sizes come from the archive's headers and may be lies. Each page takes exactly the room its header
 * claims: more is cut off, less is followed by zeros, and nothing after it moves.
 */
class StoredZip(files: List<File>, private val page: (Int) -> InputStream) {

    data class File(val name: String, val size: Long)

    private class Part(val from: Long, val to: Long, val bytes: ByteArray?, val page: Int)

    private val parts = ArrayList<Part>(files.size * 2 + 1)
    val length: Long

    init {
        require(files.size <= MOST_FILES) { "too many pages" }
        var at = 0L
        val directory = ByteArrayOutputStream()
        for ((i, f) in files.withIndex()) {
            val name = f.name.toByteArray()
            require(name.size <= MOST_NAME && f.size in 0..MOST_SIZE) { "page $i" }
            // What a zip says of a file, the same in both places it says it.
            val told = Words().two(20).two(UTF8).two(0).two(0).two(DAY).four(0).four(f.size).four(f.size).two(name.size).two(0).bytes()
            // writing a zip header with my bare hands
            val head = Words().four(0x04034b50).bytes() + told + name
            directory.write(Words().four(0x02014b50).two(20).bytes() + told + Words().two(0).two(0).two(0).four(0).four(at).bytes() + name)
            parts += Part(at, at + head.size, head, -1)
            if (f.size > 0) parts += Part(at + head.size, at + head.size + f.size, null, i)
            // The engine reads in pieces this long. Two pages never share one, or showing the first would wait for the second.
            at = (at + head.size + f.size + PIECE - 1) / PIECE * PIECE
            require(at <= MOST) { "too large" }
        }
        val list = directory.toByteArray()
        val end = list + Words().four(0x06054b50).two(0).two(0).two(files.size).two(files.size).four(list.size.toLong()).four(at).two(0).bytes()
        parts += Part(at, at + end.size, end, -1)
        length = at + end.size
    }

    /** Its bytes from [from] on. Nothing is asked of a page until it is read. */
    fun openAt(from: Long): InputStream = object : InputStream() {
        private var at = from.coerceAtLeast(0)
        private var next = parts.binarySearch { if (it.to <= at) -1 else 1 }.let { -it - 1 }
        private var open: InputStream? = null

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (at >= length) return -1
            val part = parts[next]
            val n: Int
            if (at < part.from) {
                n = minOf(len.toLong(), part.from - at).toInt()
                b.fill(0, off, off + n)
            } else {
                val want = minOf(len.toLong(), part.to - at).toInt()
                n = if (part.bytes != null) {
                    part.bytes.copyInto(b, off, (at - part.from).toInt(), (at - part.from).toInt() + want)
                    want
                } else {
                    val s = open ?: page(part.page).also { open = it; pass(it, at - part.from) }
                    s.read(b, off, want).let { got -> if (got > 0) got else { b.fill(0, off, off + want); want } }
                }
            }
            at += n
            if (at >= part.to) { close(); next++ }
            return n
        }

        private fun pass(s: InputStream, count: Long) {
            var left = count
            // skip skip skip. no seek here
            while (left > 0) {
                val n = s.skip(left)
                if (n <= 0 && s.read() < 0) return
                left -= n.coerceAtLeast(1)
            }
        }

        override fun close() {
            open?.let { try { it.close() } catch (_: IOException) { } }
            open = null
        }
    }

    private class Words {
        private val out = ByteArrayOutputStream(46)
        fun two(v: Int) = apply { out.write(v); out.write(v shr 8) }
        fun four(v: Long) = apply { two(v.toInt() and 0xffff); two((v shr 16).toInt() and 0xffff) }
        fun bytes(): ByteArray = out.toByteArray()
    }

    companion object {
        /** What the engine reads at a time: `RUN` in filet-far.js. */
        const val PIECE = 128 * 1024L

        /** Past these a zip needs another way of writing its sizes. */
        const val MOST = 0xFFFF_0000L
        // ten thousand pages. that's a library
        const val MOST_FILES = 10_000
        const val MOST_NAME = 1_000
        const val MOST_SIZE = 256L * 1024 * 1024
        private const val UTF8 = 0x0800
        private const val DAY = 0x21
    }
}
