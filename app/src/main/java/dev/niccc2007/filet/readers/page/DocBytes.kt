package dev.niccc2007.filet.readers.page

import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream

/**
 * The open document as the page is given it: whole, or the part it asks for. Pure.
 *
 * Read where it lies, through [openAt], so a book on a drive, in an archive or in the Locker is
 * never copied to be read, and a 30 MB book with a film in it costs only the pages turned.
 *
 * [length] is its size, or -1 where nobody knows; then it can only be served whole.
 */
class DocBytes private constructor(private val of: Lazy<Of>) {

    private class Of(val length: Long, val openAt: (Long) -> InputStream)

    constructor(length: Long, openAt: (Long) -> InputStream) : this(lazyOf(Of(length, openAt)))

    val length: Long get() = of.value.length

    fun openAt(from: Long): InputStream = of.value.openAt(from)

    companion object {
        /** One that takes work to come by, such as the listing of an archive: [find] runs at the first read, on its thread. */
        fun late(find: () -> DocBytes): DocBytes = DocBytes(lazy { find().let { Of(it.length, it::openAt) } })
    }

    class Served(val status: Int, val reason: String, val headers: Map<String, String>, val body: InputStream)

    fun serve(from: Long?, to: Long?): Served {
        if (from == null || length < 0) {
            val size = if (length >= 0) mapOf("Content-Length" to "$length") else emptyMap()
            return Served(200, "OK", size + ("Accept-Ranges" to if (length >= 0) "bytes" else "none"), openAt(0))
        }
        if (from >= length) return Served(416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$length"), ByteArrayInputStream(ByteArray(0)))
        val last = minOf(to ?: (length - 1), length - 1)
        return Served(
            206, "Partial Content",
            mapOf("Content-Range" to "bytes $from-$last/$length", "Content-Length" to "${last - from + 1}", "Accept-Ranges" to "bytes"),
            First(openAt(from), last - from + 1),
        )
    }

    /** The first [left] bytes of a stream, and then its end. */
    private class First(from: InputStream, private var left: Long) : FilterInputStream(from) {
        override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            return super.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }

        override fun skip(n: Long): Long = super.skip(minOf(n, left)).also { left -= it }

        override fun available(): Int = minOf(super.available().toLong(), left).toInt()

        override fun markSupported(): Boolean = false
    }
}
