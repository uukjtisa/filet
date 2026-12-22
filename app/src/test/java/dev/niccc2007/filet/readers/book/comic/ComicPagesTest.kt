package dev.niccc2007.filet.readers.book.comic

import dev.niccc2007.filet.vfs.provider.ArchiveProvider.Held
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicPagesTest {
    private fun of(vararg names: String, size: Long = 9) = ComicPages.of(names.map { Held(it, size) })

    @Test fun `pictures only, in the order people count`() {
        val p = of("c/page10.jpg", "c/ComicInfo.xml", "c/page2.JPG", "c/notes.txt", "c/page1.png", "__MACOSX/c/._page1.png", "c/._page2.jpg", "Thumbs.db")
        assertEquals(listOf("c/page10.jpg", "c/page2.jpg", "c/page1.png"), p.names)
        assertEquals("1, 2, 10", listOf(2, 1, 0), p.order)
        assertEquals("asked of the archive by the name it has there", "c/page2.JPG", p.files[1].name)
    }

    @Test fun `a name that climbs out, hides or repeats is only a label, and a clean one`() {
        val p = of("../../data/x.jpg", "a/./b.jpg", "a/b.jpg", "a/\u202egpj.exe\u0000.jpg", "a/B.JPG")
        for (n in p.names) {
            assertFalse(n, n.split('/').any { it == ".." || it == "." })
            assertTrue(n, n.none { it.isISOControl() || it in '\u202a'..'\u202e' })
        }
        assertEquals("no two alike", p.names.size, p.names.map { it.lowercase() }.toSet().size)
        assertEquals(5, p.names.size)
    }

    @Test fun `a page with no size, or an absurd one, is passed over`() {
        assertEquals(0, of("a.jpg", size = 0).names.size)
        assertEquals(0, of("a.jpg", size = -1).names.size)
        assertEquals(0, of("a.jpg", size = Long.MAX_VALUE).names.size)
        assertTrue(ComicPages.of(List(20_000) { Held("$it.jpg", 1) }).files.size == StoredZip.MOST_FILES)
        assertTrue("a very long name still fits", of("x".repeat(5_000) + ".jpg").names.single().toByteArray().size <= StoredZip.MOST_NAME)
    }

    @Test fun `a zip under any name, and what else it may be`() {
        val zip = byteArrayOf(0x50, 0x4b, 3, 4, 20, 0, 0, 0)
        assertTrue(Comic.isPlainZip(zip, 8))
        assertFalse("locked", Comic.isPlainZip(zip.copyOf().also { it[6] = 1 }, 8))
        assertFalse("cut short", Comic.isPlainZip(zip, 5))
        assertFalse(Comic.isPlainZip("Rar!\u001a\u0007\u0001\u0000".toByteArray(), 8))
        assertEquals("It's locked with a password, and Filet can't open a locked RAR.", Comic.words(java.io.IOException("x", java.io.IOException("Encryption is not supported"))))
    }
}
