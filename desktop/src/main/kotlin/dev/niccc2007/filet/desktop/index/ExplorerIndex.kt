package dev.niccc2007.filet.desktop.index

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Filet Explorer's index, asked over its pipe. One question and one answer to a connection: a length,
 * then that many bytes, numbers little end first. Its format carries a version, and another than
 * [VERSION] is never guessed at.
 *
 * What it knows belongs to it: nothing is ever written to it here, and its files are never opened.
 */
internal class ExplorerIndex(private val waitMs: Long = 1_500, private val exchange: (ByteArray) -> ByteArray = ::overPipe) : IndexSource {
    enum class Said { READY, BUILDING, OFF, OTHER_VERSION }

    /** One question at a time. A thread of its own, so that a service that hangs holds up nobody else. */
    private var line = thread()

    private fun thread() = Executors.newSingleThreadExecutor { r -> Thread(r, "filet-explorer-index").apply { isDaemon = true } }

    private fun say(question: ByteArray): ByteBuffer? {
        val on = synchronized(this) { line }
        val asked = on.submit<ByteArray> { exchange(question) }
        val b = runCatching { asked.get(waitMs, TimeUnit.MILLISECONDS) }.getOrElse { e ->
            // A read from a pipe can't be called off: that thread is left to it, and the next question gets another.
            if (e is TimeoutException) synchronized(this) { if (line === on) { on.shutdownNow(); line = thread() } }
            return null
        }
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    }

    /** How its index is, or null when it doesn't answer. */
    fun status(): Said? = say(statusQuestion())?.let(::readStatus)

    override fun ask(ask: Ask): Page? = say(searchQuestion(ask))?.let(::readPage)

    companion object {
        const val VERSION = 3
        const val MOST = 1_000
        private const val PIPE = "\\\\.\\pipe\\Filet-Explorer"
        private const val LONGEST = 4 shl 20
        private const val STATUS = 1
        private const val SEARCH = 2
        private const val OTHER_VERSION = 2

        private fun overPipe(question: ByteArray): ByteArray = RandomAccessFile(PIPE, "rw").use { p ->
            // In one write: the service reads the length and the rest as one message.
            p.write(ByteBuffer.allocate(4 + question.size).order(ByteOrder.LITTLE_ENDIAN).putInt(question.size).put(question).array())
            val head = ByteArray(4).also(p::readFully)
            val n = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).int
            if (n !in 1..LONGEST) throw IOException("an answer of $n bytes")
            ByteArray(n).also(p::readFully)
        }

        private class Out {
            private val b = ByteArrayOutputStream()
            fun byte(v: Int) = apply { b.write(v) }
            fun int(v: Int) = apply { for (i in 0..3) b.write(v ushr (8 * i)) }
            fun text(s: String) = apply { val t = s.toByteArray(); int(t.size); b.write(t) }
            fun done(): ByteArray = b.toByteArray()
        }

        fun statusQuestion(): ByteArray = Out().int(VERSION).byte(STATUS).done()

        fun searchQuestion(a: Ask): ByteArray = Out().int(VERSION).byte(SEARCH).text(a.words).text(a.under.replace('/', '\\'))
            // Every drive: the folder already says which.
            .int(0).byte(a.order.ordinal).int(a.limit.coerceIn(1, MOST)).int(a.skip.coerceAtLeast(0)).byte(if (a.quiet) 2 else 0).done()

        /** Off when every drive is, building while any is still read. */
        fun readStatus(b: ByteBuffer): Said? = runCatching {
            when (b.get().toInt()) {
                0 -> Unit
                OTHER_VERSION -> return Said.OTHER_VERSION
                else -> return null
            }
            val states = List(b.get().toInt() and 0xFF) { b.get(); val s = b.get().toInt(); b.get(); b.int; s }
            when {
                states.isEmpty() || states.all { it == 3 } -> Said.OFF
                states.any { it == 0 } -> Said.BUILDING
                else -> Said.READY
            }
        }.getOrNull()

        /** Null for an answer that isn't one, whole or not at all. */
        fun readPage(b: ByteBuffer): Page? = runCatching {
            if (b.get().toInt() != 0) return null
            val total = b.int.toLong() and 0xFFFFFFFFL
            val partial = b.get().toInt() != 0
            val n = b.int
            if (n !in 0..MOST) return null
            val items = List(n) {
                val length = b.int
                if (length !in 0..b.remaining()) return null
                val path = String(b.array(), b.position(), length).also { b.position(b.position() + length) }
                val size = b.long
                val modified = b.int.toLong() and 0xFFFFFFFFL
                val created = b.int.toLong() and 0xFFFFFFFFL
                val flags = b.get().toInt()
                b.get()
                Known(path, size, modified, created, folder = flags and 1 != 0)
            }
            Page(total, partial, items)
        }.getOrNull()
    }
}
