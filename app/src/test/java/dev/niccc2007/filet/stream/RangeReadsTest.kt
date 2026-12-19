package dev.niccc2007.filet.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class RangeReadsTest {
    private val file = ByteArray(1_000_000) { (it % 251).toByte() }
    private val opens = mutableListOf<Long>()
    private val reads = RangeReads(file.size.toLong()) { at ->
        opens += at
        ByteArrayInputStream(file, at.toInt(), file.size - at.toInt()) as InputStream
    }

    private fun read(at: Long, n: Int): ByteArray {
        val out = ByteArray(n)
        val got = reads.read(at, out, n)
        return out.copyOf(got)
    }

    @Test
    fun `reading on from where it stopped keeps one stream`() {
        assertArrayEquals(file.copyOfRange(0, 4096), read(0, 4096))
        assertArrayEquals(file.copyOfRange(4096, 8192), read(4096, 4096))
        assertEquals(listOf(0L), opens)
    }

    @Test
    fun `a short jump forward reads through, anything else opens again`() {
        read(0, 100)
        assertArrayEquals(file.copyOfRange(10_100, 10_200), read(10_100, 100))
        assertEquals(listOf(0L), opens)
        assertArrayEquals(file.copyOfRange(900_000, 900_100), read(900_000, 100))
        assertArrayEquals(file.copyOfRange(50, 150), read(50, 100))
        assertEquals(listOf(0L, 900_000L, 50L), opens)
    }

    @Test
    fun `the end of the file reads short, and past it reads nothing`() {
        assertEquals(40, read(999_960, 100).size)
        assertEquals(0, read(1_000_000, 100).size)
        assertEquals(0, read(2_000_000, 100).size)
    }
}
