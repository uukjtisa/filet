package dev.niccc2007.filet.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random

/** A file's print: the same for the same bytes wherever they are, different for different bytes. */
class ContentPrintTest {

    private fun bytes(n: Int, seed: Int) = Random(seed).nextBytes(n)

    private fun printOf(data: ByteArray): String? {
        val f = File.createTempFile("print", ".m4a")
        try {
            f.writeBytes(data)
            return RandomAccessFile(f, "r").use { ContentPrint.read(it.channel, f.length()) }
        } finally {
            f.delete()
        }
    }

    @Test fun `the same bytes under another name give the same print`() {
        val song = bytes(300_000, 1)
        assertEquals(printOf(song), printOf(song.copyOf()))
    }

    @Test fun `reading a file gives what its two ends give`() {
        val big = bytes(300_000, 2)
        val span = ContentPrint.SPAN
        assertEquals(
            ContentPrint.of(big.size.toLong(), big.copyOfRange(0, span), big.copyOfRange(big.size - span, big.size)),
            printOf(big),
        )
        val small = bytes(1_000, 3)
        assertEquals(ContentPrint.of(small.size.toLong(), small, small), printOf(small))
    }

    @Test fun `a different recording, a different length or a changed end each give another print`() {
        val song = bytes(300_000, 4)
        val other = bytes(300_000, 5)
        val longer = song + byteArrayOf(0)
        val retagged = song.copyOf().also { it[10] = (it[10] + 1).toByte() }
        val p = printOf(song)
        assertNotEquals(p, printOf(other))
        assertNotEquals(p, printOf(longer))
        assertNotEquals(p, printOf(retagged))
    }

    @Test fun `an empty file has no print`() {
        assertNull(printOf(ByteArray(0)))
    }
}
