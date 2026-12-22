package dev.niccc2007.filet.vfs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class DrivePictureTest {
    private val jpeg = ByteArray(40_000) { it.toByte() }

    @Test
    fun `an answer that says it is the picture is one`() {
        assertArrayEquals(jpeg, DrivePicture.of(200, DrivePicture.VERSION) { ByteArrayInputStream(jpeg) })
    }

    @Test
    fun `a 200 without the header is the video itself, and none of it is read`() {
        var opened = false
        assertNull(DrivePicture.of(200, null) { opened = true; ByteArrayInputStream(jpeg) })
        assertNull(DrivePicture.of(404, DrivePicture.VERSION) { opened = true; ByteArrayInputStream(jpeg) })
        assertFalse(opened)
    }

    @Test
    fun `one without an end is stopped at the most a picture may be`() {
        var read = 0L
        var closed = false
        val endless = object : InputStream() {
            override fun read() = 1.also { read++ }
            override fun read(b: ByteArray, off: Int, len: Int) = len.also { read += it }
            override fun close() { closed = true }
        }
        assertNull(DrivePicture.of(200, DrivePicture.VERSION) { endless })
        assertTrue(read <= DrivePicture.MOST_BYTES + 32 * 1024)
        assertTrue(closed)
        assertNull("nothing in it", DrivePicture.of(200, DrivePicture.VERSION) { ByteArrayInputStream(ByteArray(0)) })
    }
}
