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

    /** Given in place of the document from the next opening on: the same one with something of it changed, not yet saved. */
    @Volatile var instead: ByteArray? = null

    val length: Long get() = instead?.size?.toLong() ?: of.value.length

    fun openAt(from: Long): InputStream = instead?.let { ByteArrayInputStream(it, from.toInt(), it.size - from.toInt()) } ?: of.value.openAt(from)

    companion object {
        /** The size of the whole document, beside a piece of it. Left out where nobody knows it. */
        const val SIZE = "X-Filet-Size"

        /** One that takes work to come by, such as the listing of an archive: [find] runs at the first read, on its thread. */
        fun late(find: () -> DocBytes): DocBytes = DocBytes(lazy { find().let { Of(it.length, it::openAt) } })
    }

    class Served(val status: Int, val reason: String, val headers: Map<String, String>, val body: InputStream)

    fun serve(from: Long?, to: Long?): Served {
        if (from == null || length < 0) {
            return Served(200, "OK", if (length >= 0) mapOf(SIZE to "$length", "Content-Length" to "$length") else emptyMap(), if (length >= 0) First(openAt(0), length) else openAt(0))
        }
        if (from >= length) return Served(416, "Past the end", mapOf(SIZE to "$length"), ByteArrayInputStream(ByteArray(0)))
        val last = minOf(to ?: (length - 1), length - 1)
        return Served(
            200, "OK",
            mapOf(SIZE to "$length", "Content-Length" to "${last - from + 1}"),
            First(openAt(from), last - from + 1),
        )
    }

    /** The first [left] bytes of a stream, and then its end. */
    private class First(from: InputStream, private var left: Long) : FilterInputStream(from) {
        override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left <= 0) return -1
            // you asked for a lot. you get what's left
            return super.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }

        override fun skip(n: Long): Long = super.skip(minOf(n, left)).also { left -= it }

        /** All that is left and not what is ready: Android's WebView takes this for the length of the answer. */
        override fun available(): Int = left.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

        override fun markSupported(): Boolean = false
    }
}
