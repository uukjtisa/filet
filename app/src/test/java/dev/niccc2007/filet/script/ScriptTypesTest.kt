package dev.niccc2007.filet.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** `fs.type`: the bytes first, the name where they say nothing, and whether the two agree. */
class ScriptTypesTest {

    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10)
    private val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
    private val zip = bytes(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
    private fun ftyp(brand: String) = bytes(0, 0, 0, 0x18) + "ftyp$brand".toByteArray()

    @Test fun `a photo saved as bin is a picture, and the name disagrees`() {
        val t = ScriptTypes.of("photo.bin", jpeg)
        assertEquals("image", t.kind)
        assertEquals("image/jpeg", t.mime)
        assertEquals("content", t.by)
        assertFalse(t.agrees)
    }

    @Test fun `a photo named as one agrees`() {
        val t = ScriptTypes.of("photo.jpg", jpeg)
        assertEquals("image", t.kind)
        assertEquals("content", t.by)
        assertTrue(t.agrees)
        assertEquals("jpg", t.ext)
    }

    @Test fun `a picture with no extension is found by its bytes`() {
        val t = ScriptTypes.of("IMG_0001", png)
        assertEquals("image/png", t.mime)
        assertTrue(t.agrees)
    }

    @Test fun `a docx is a document, not an archive, though its bytes are a zip`() {
        val t = ScriptTypes.of("report.docx", zip)
        assertEquals("document", t.kind)
        assertTrue(t.agrees)
    }

    @Test fun `a zip under a name the table does not know is an archive`() {
        val t = ScriptTypes.of("backup.weird", zip)
        assertEquals("archive", t.kind)
        assertEquals("application/zip", t.mime)
    }

    @Test fun `iso media is told apart by its brand`() {
        assertEquals("video/mp4", ScriptTypes.of("clip", ftyp("isom")).mime)
        assertEquals("image", ScriptTypes.of("shot", ftyp("heic")).kind)
        assertEquals("audio", ScriptTypes.of("song", ftyp("M4A ")).kind)
    }

    @Test fun `plain text with no name to go by is text`() {
        val t = ScriptTypes.of("README", "hello, world\n".toByteArray())
        assertEquals("text", t.kind)
        assertEquals("text/plain", t.mime)
    }

    @Test fun `text cut through a character by the read is still text`() {
        // "na" and the first of the two bytes of "ï".
        val cut = "naïve".toByteArray().copyOf(3)
        assertEquals("text", ScriptTypes.of("note", cut).kind)
    }

    @Test fun `bytes that say nothing leave it to the name`() {
        val t = ScriptTypes.of("song.mp3", bytes(0x00, 0x01, 0x02))
        assertEquals("audio", t.kind)
        assertEquals("name", t.by)
    }

    @Test fun `nothing to go by at all is other`() {
        val t = ScriptTypes.of("blob", bytes(0x00, 0x01, 0x02))
        assertEquals("other", t.kind)
        assertEquals("none", t.by)
    }

    @Test fun `a folder is a folder`() {
        assertEquals("folder", ScriptTypes.FOLDER.kind)
    }
}
