package dev.niccc2007.filet.vfs.provider

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * The other end of `RarNative.stream`: files as they come down a socket. Pure.
 *
 * What arrives was made from a file somebody sent, by code that was reading it when it broke. So
 * nothing is taken on trust: every length is checked against the most the native side ever sends,
 * and a frame out of place ends the walk as damage.
 */
internal object RarFrames {
    const val MOST_NAME = 16 * 1024
    const val MOST_BLOCK = 64 * 1024
    private const val MOST_WORDS = 1024

    /** Each file handed to [visit] in turn, by [ArchiveReader.sweep]'s rules. */
    fun read(from: InputStream, visit: (String, InputStream?, Throwable?) -> Boolean) {
        val input = DataInputStream(from)
        try {
            while (true) {
                when (val kind = input.read()) {
                    'N'.code -> Unit
                    'Z'.code -> return
                    'X'.code -> { visit("", null, ArchiveUnreadable("The archive breaks off: ${words(input)}.")); return }
                    'F'.code -> {
                        val name = normaliseMember(String(block(input, 0, MOST_NAME), Charsets.UTF_8))
                        val body = Body(input, name.substringAfterLast('/'))
                        if (!visit(name, body, null)) return
                        body.pass()
                    }
                    else -> throw BadFrame(if (kind < 0) "it ended early" else "it made no sense")
                }
            }
        } catch (e: BadFrame) {
            visit("", null, ArchiveUnreadable("The archive breaks off: ${e.message}.", e))
        } catch (e: EOFException) {
            visit("", null, ArchiveUnreadable("The archive breaks off: it ended early.", e))
        }
    }

    /** The stream itself is wrong, as opposed to a file in it. */
    private class BadFrame(message: String) : IOException(message)

    private fun block(input: DataInputStream, least: Int, most: Int): ByteArray {
        val n = input.readInt()
        if (n < least || n > most) throw BadFrame("it made no sense")
        return ByteArray(n).also(input::readFully)
    }

    private fun words(input: DataInputStream): String = String(block(input, 0, MOST_WORDS), Charsets.UTF_8)

    /** One file's bytes, up to its end. A broken one gives what there was and then fails, saying why. */
    private class Body(private val input: DataInputStream, private val leaf: String) : InputStream() {
        private var left = 0
        private var ended = false
        private var broken: IOException? = null

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (left == 0) {
                if (ended) { broken?.let { throw it }; return -1 }
                when (input.read()) {
                    'D'.code -> left = input.readInt().also { if (it < 1 || it > MOST_BLOCK) throw BadFrame("it made no sense") }
                    'E'.code -> ended = true
                    'B'.code -> {
                        ended = true
                        val why = words(input)
                        broken = ArchiveUnreadable(if (why.contains("ncrypt")) why else DamageAware.cutShortMessage(leaf), IOException(why))
                    }
                    else -> throw BadFrame("it ended early")
                }
            }
            val n = input.read(b, off, minOf(len, left))
            if (n < 0) throw EOFException()
            left -= n
            return n
        }

        /** Whatever was not wanted of it. */
        fun pass() {
            val drop = ByteArray(MOST_BLOCK)
            try {
                while (!ended || left > 0) if (read(drop, 0, drop.size) < 0) return
            } catch (_: ArchiveUnreadable) {
                // Broken is this file's own trouble, told to whoever read it. The next one follows.
            }
        }
    }
}
