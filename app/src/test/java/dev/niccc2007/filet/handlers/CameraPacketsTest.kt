package dev.niccc2007.filet.handlers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

class CameraPacketsTest {
    /** [count] packets of a broadcast, no two alike. */
    private fun plain(count: Int): ByteArray = ByteArray(count * 188).also { b ->
        Random(5).nextBytes(b)
        for (i in 0 until count) b[i * 188] = 0x47
    }

    private fun timed(plain: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        for (i in plain.indices step 188) {
            write(byteArrayOf(9, 9, 9, 9))
            write(plain, i, minOf(188, plain.size - i))
        }
    }.toByteArray()

    /** Gives [bytes] in uneven pieces, as a network does, and keeps where it was opened. */
    private class Kept(val bytes: ByteArray, val saysLength: Boolean = true) : CameraReader.File {
        val opens = ArrayList<Long>()
        private var at = 0
        private var turn = 0

        override fun open(at: Long): Long {
            opens += at
            this.at = at.toInt()
            return if (saysLength) bytes.size - at else CameraReader.UNKNOWN
        }

        override fun read(into: ByteArray, from: Int, most: Int): Int {
            if (at >= bytes.size) return -1
            val n = minOf(most, bytes.size - at, intArrayOf(1, 700, 3, 191, 4096, 193)[turn++ % 6])
            System.arraycopy(bytes, at, into, from, n)
            at += n
            return n
        }
    }

    private fun CameraReader.all(piece: Int = 1_000): ByteArray {
        val out = ByteArrayOutputStream()
        val b = ByteArray(piece)
        while (true) {
            val n = read(b, 0, b.size)
            if (n < 0) return out.toByteArray()
            assertTrue("a read that gives nothing would spin", n > 0)
            out.write(b, 0, n)
        }
    }

    @Test
    fun `a camera's recording reads as the stream it holds, whatever size the pieces are`() {
        val stream = plain(400)
        for (piece in listOf(1, 7, 188, 192, 1_000, 65_536)) {
            val r = CameraReader(Kept(timed(stream)), HashMap())
            assertEquals(stream.size.toLong(), r.open("a", 0))
            assertArrayEquals("pieces of $piece", stream, r.all(piece))
        }
    }

    @Test
    fun `a jump lands on the same byte of the stream, and tells what is left`() {
        val stream = plain(5_000)
        val file = Kept(timed(stream))
        val r = CameraReader(file, HashMap())
        r.open("a", 0)
        for (place in listOf(0, 1, 187, 188, 189, 94_000, 700_001, stream.size - 188, stream.size - 1)) {
            assertEquals("$place", (stream.size - place).toLong(), r.open("a", place.toLong()))
            assertArrayEquals("$place", stream.copyOfRange(place, stream.size), r.all())
        }
        assertEquals(700_001L / 188 * 192 + 4 + 700_001 % 188, file.opens[7])
    }

    @Test
    fun `the end is nothing more to read, and past it is refused`() {
        val stream = plain(10)
        val file = Kept(timed(stream))
        val r = CameraReader(file, HashMap())
        r.open("a", 0)
        assertEquals(0L, r.open("a", stream.size.toLong()))
        assertEquals(-1, r.read(ByteArray(10), 0, 10))
        assertEquals("not asked of the drive", 1, file.opens.size)
        assertThrows(CameraReader.PastEnd::class.java) { r.open("a", stream.size + 1L) }
    }

    @Test
    fun `a recording cut off in the middle of a packet gives all that is there`() {
        val stream = plain(50)
        val whole = timed(stream)
        for (cut in listOf(1, 3, 4, 100, 187)) {
            val kept = whole.copyOf(whole.size - 192 + cut)
            val r = CameraReader(Kept(kept), HashMap())
            val said = r.open("a", 0)
            val got = r.all()
            assertEquals("cut at $cut", said, got.size.toLong())
            assertArrayEquals(stream.copyOf(got.size), got)
        }
    }

    @Test
    fun `any other file is read as it is, a broadcast and the shortest too`() {
        val mp4 = ByteArray(5_000) { (it * 7).toByte() }
        for (bytes in listOf(plain(100), mp4, ByteArray(300) { 0x47 }, ByteArray(5), ByteArray(0))) {
            val file = Kept(bytes)
            val r = CameraReader(file, HashMap())
            assertEquals(bytes.size.toLong(), r.open("a", 0))
            assertArrayEquals(bytes, r.all())
            if (bytes.size > 100) {
                assertEquals(bytes.size - 77L, r.open("a", 77))
                assertArrayEquals(bytes.copyOfRange(77, bytes.size), r.all())
                assertEquals("its own places, unchanged", listOf(0L, 77L), file.opens)
            }
        }
    }

    @Test
    fun `with no length told, it reads to the end all the same`() {
        val stream = plain(60)
        val r = CameraReader(Kept(timed(stream), saysLength = false), HashMap())
        assertEquals(CameraReader.UNKNOWN, r.open("a", 0))
        assertArrayEquals(stream, r.all())
        assertEquals(CameraReader.UNKNOWN, r.open("a", 1_000))
        assertArrayEquals(stream.copyOfRange(1_000, stream.size), r.all())
    }

    @Test
    fun `what a file is, is told by several packets and not by one byte`() {
        val camera = timed(plain(5))
        assertTrue(CameraPackets.isOne(camera))
        assertFalse(CameraPackets.isOne(plain(5)))
        assertFalse("one packet off", CameraPackets.isOne(camera.copyOf().also { it[192 * 3 + 4] = 0 }))
        assertFalse("too short to tell", CameraPackets.isOne(camera.copyOf(192 * 2)))
        // A packet's own bytes may hold 0x47 anywhere, the place of the other layout included.
        assertTrue(CameraPackets.isOne(camera.copyOf().also { it[0] = 0x47 }))
    }
}
