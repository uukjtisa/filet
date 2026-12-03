package dev.niccc2007.filet.media

import dev.niccc2007.filet.media.MediaUris.PictureRead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a cover or a poster is read for a file with no path on this phone. */
class MediaUrisTest {

    @Test
    fun `the stream server's link is opened by its URL, a document through the resolver`() {
        assertTrue(MediaUris.byUrl("http"))
        assertTrue(MediaUris.byUrl("HTTPS"))
        assertFalse(MediaUris.byUrl("content"))
        assertFalse(MediaUris.byUrl("file"))
        assertFalse(MediaUris.byUrl(null))
    }

    @Test
    fun `a network drive that reads from any offset gives a link, one that cannot gives nothing`() {
        assertEquals(PictureRead.LINK, MediaUris.pictureReadOf("smb", hasPath = false, remote = true, ranges = true))
        // The only other way would be a copy of the whole file, for a picture.
        assertEquals(PictureRead.NONE, MediaUris.pictureReadOf("webdav", hasPath = false, remote = true, ranges = false))
    }

    @Test
    fun `another app's drive is read by its document address`() {
        assertEquals(PictureRead.DOCUMENT, MediaUris.pictureReadOf("saf", hasPath = false, remote = false, ranges = false))
    }

    @Test
    fun `a file here, a Locker file and a file in an archive are not read this way`() {
        assertEquals(PictureRead.NONE, MediaUris.pictureReadOf("local", hasPath = true, remote = false, ranges = true))
        assertEquals(PictureRead.NONE, MediaUris.pictureReadOf("locker", hasPath = false, remote = false, ranges = true))
        // A picture never asks for an archive's password.
        assertEquals(PictureRead.NONE, MediaUris.pictureReadOf("zip", hasPath = false, remote = false, ranges = true))
    }
}
