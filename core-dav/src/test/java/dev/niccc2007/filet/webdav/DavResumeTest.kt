package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.WriteResume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DavResumeTest {

    private val key = WriteResume.newKey()

    @Test
    fun `an upload of no known size says only where it goes on`() {
        assertEquals(5L, DavResume.startOf("bytes 5-*/*", null))
        assertEquals(0L, DavResume.startOf(null, null))
    }

    @Test
    fun `no Content-Range is a whole upload, from the first byte`() {
        assertEquals(0L, DavResume.startOf(null, 100))
    }

    @Test
    fun `the rest of a file starts where its range says, when the length agrees`() {
        assertEquals(400L, DavResume.startOf("bytes 400-999/1000", 600))
        assertEquals(0L, DavResume.startOf("bytes 0-999/1000", 1000))
    }

    @Test
    fun `a range that does not add up is refused, never guessed at`() {
        // math doesn't add up. good. it shouldn't
        assertNull(DavResume.startOf("bytes 400-999/1000", 599))   // body length disagrees
        assertNull(DavResume.startOf("bytes 400-998/1000", 599))   // does not run to the end
        assertNull(DavResume.startOf("bytes 400-999/*", 600))      // unknown total
        assertNull(DavResume.startOf("bytes */1000", 0))           // no range at all
        assertNull(DavResume.startOf("bytes 500-400/1000", 1))     // backwards
        assertNull(DavResume.startOf("items 0-9/10", 10))          // not bytes
        assertNull(DavResume.startOf("bytes 400-999/1000", null))  // chunked, and claims a size
        assertNull(DavResume.startOf("bytes 400-*/*", 600))        // a size, and claims not to know it
    }

    @Test
    fun `a part's name gives back its key, and only a real key`() {
        assertEquals(key, DavResume.keyOf(DavResume.partName(key)))
        assertNull(DavResume.keyOf(".filet-part-1a2b3c"))           // a plain upload's part
        assertNull(DavResume.keyOf(".filet-part-../../x"))
        assertNull(DavResume.keyOf("movie.mkv"))
        assertTrue(DavResume.isPart(".filet-part-1a2b3c"))
        assertFalse(DavResume.isPart("filet-part-1a2b3c"))
    }

    @Test
    fun `the key is read from the request's header, and a bad one is ignored`() {
        assertEquals(key, DavResume.keyIn(mapOf(DavResume.KEY_HEADER to key)))
        assertNull(DavResume.keyIn(mapOf(DavResume.KEY_HEADER to "nope")))
        assertNull(DavResume.keyIn(emptyMap()))
    }

    @Test
    fun `a part is removed once six hours old, never sooner, and never with no time`() {
        val now = 100L * DavResume.STALE_MS
        assertFalse(DavResume.stale(now - DavResume.STALE_MS + 1, now))
        assertTrue(DavResume.stale(now - DavResume.STALE_MS, now))
        assertFalse(DavResume.stale(0, now))
    }
}
