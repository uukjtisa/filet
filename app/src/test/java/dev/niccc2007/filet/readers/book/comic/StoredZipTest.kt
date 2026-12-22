package dev.niccc2007.filet.readers.book.comic

import dev.niccc2007.filet.readers.book.comic.StoredZip.File as Page
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredZipTest {
    private val pages = listOf(ByteArray(300_000) { (it % 251).toByte() }, ByteArray(5) { 7 }, ByteArray(131_072) { (it % 13).toByte() })
    private val asked = ArrayList<Int>()
    private fun zip(sizes: List<Long> = pages.map { it.size.toLong() }) =
        StoredZip(sizes.mapIndexed { i, s -> Page("Issue é/page$i.jpg", s) }) { asked += it; ByteArrayInputStream(pages[it]) }

    private fun read(z: StoredZip): Map<String, ByteArray> {
        val f = java.io.File.createTempFile("stored", ".zip")
        try {
            f.outputStream().use { z.openAt(0).copyTo(it) }
            assertEquals(z.length, f.length())
            return ZipFile(f).use { r -> r.entries().asSequence().associate { e -> e.name to r.getInputStream(e).readBytes() } }
        } finally { f.delete() }
    }

    @Test fun `any zip reader opens it and finds every page whole`() {
        val got = read(zip())
        assertEquals(listOf("Issue é/page0.jpg", "Issue é/page1.jpg", "Issue é/page2.jpg"), got.keys.toList())
        got.values.forEachIndexed { i, b -> assertArrayEquals(pages[i], b) }
    }

    @Test fun `read from any place it says the same`() {
        val z = zip()
        val whole = z.openAt(0).readBytes()
        for (from in listOf(0L, 1L, 40L, 299_999L, 300_100L, StoredZip.PIECE * 3, StoredZip.PIECE * 3 + 50, z.length - 1, z.length)) {
            assertArrayEquals("$from", whole.copyOfRange(from.toInt(), whole.size), z.openAt(from).readBytes())
        }
    }

    @Test fun `its list is read without asking for a page`() {
        val z = zip()
        z.openAt(z.length - 200).readBytes()
        assertEquals(emptyList<Int>(), asked)
    }

    @Test fun `showing one page never asks for the next`() {
        val z = zip()
        z.openAt(0).use { s -> var left = (StoredZip.PIECE * 3).toInt(); val b = ByteArray(8192); while (left > 0) left -= s.read(b, 0, minOf(left, b.size)) }
        assertEquals(setOf(0), asked.toSet())
    }

    @Test fun `a size that lies moves nothing after it`() {
        val got = read(zip(listOf(100L, 400_000L, 131_072L))).values.toList()
        assertArrayEquals("more is cut off", pages[0].copyOf(100), got[0])
        assertArrayEquals("less is followed by nothing", pages[1].copyOf(400_000), got[1])
        assertArrayEquals(pages[2], got[2])
    }

    @Test fun `no list and no size may be beyond what a zip can say`() {
        assertThrows(IllegalArgumentException::class.java) { StoredZip(List(StoredZip.MOST_FILES + 1) { Page("$it", 1) }) { error("") } }
        assertThrows(IllegalArgumentException::class.java) { zip(listOf(StoredZip.MOST_SIZE + 1)) }
        assertThrows(IllegalArgumentException::class.java) { zip(listOf(-1L)) }
        assertThrows(IllegalArgumentException::class.java) { StoredZip(List(17) { Page("$it", StoredZip.MOST_SIZE) }) { error("") } }
        assertTrue(zip(emptyList()).length > 0)
    }
}
