package dev.niccc2007.filet.handlers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/** The parts of drawing an SVG in the picture viewer that are decisions rather than drawing. */
class SvgPictureTest {

    @Test fun only_a_vector_format_is_drawn_rather_than_decoded() {
        assertTrue(SvgPicture.handles("svg"))
        assertTrue(SvgPicture.handles("SVG"))
        for (e in listOf("png", "jpg", "gif", "webp", "heic", "xml")) assertFalse(e, SvgPicture.handles(e))
    }

    @Test fun a_small_icon_is_drawn_large_so_zooming_stays_sharp() {
        assertEquals(2400 to 2400, SvgPicture.rasterSize(24f to 24f, 2400))
        assertEquals(2400 to 1200, SvgPicture.rasterSize(48f to 24f, 2400))
    }

    @Test fun a_huge_drawing_is_brought_down_to_the_ceiling_keeping_its_shape() {
        assertEquals(1200 to 2400, SvgPicture.rasterSize(5000f to 10000f, 2400))
    }

    @Test fun a_drawing_that_declares_no_usable_size_is_drawn_square() {
        assertEquals(2400 to 2400, SvgPicture.rasterSize(null, 2400))
        assertEquals(2400 to 2400, SvgPicture.rasterSize(0f to 10f, 2400))
    }

    @Test fun a_very_thin_drawing_still_gets_a_pixel_on_its_short_side() {
        val (w, h) = SvgPicture.rasterSize(10000f to 1f, 2400)
        assertEquals(2400, w)
        assertEquals(1, h)
    }

    @Test fun the_whole_file_is_read_up_to_the_cap_and_refused_past_it() {
        val small = ByteArray(100_000) { (it % 251).toByte() }
        assertArrayEquals(small, SvgPicture.readCapped(ByteArrayInputStream(small)))
        val big = object : java.io.InputStream() {
            var left = SvgPicture.MAX_BYTES + 1
            override fun read(): Int = if (left-- > 0) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                val n = minOf(len.toLong(), left).toInt()
                left -= n
                return n
            }
        }
        assertNull(SvgPicture.readCapped(big))
    }

    // ── The drawing's size, from AndroidSVG first ──

    @Test
    fun `a size in pt with no viewBox is the size AndroidSVG converted, not none`() {
        // width="750pt" height="517.5pt" reads 1000 x 690 px; the text parse cannot read pt.
        assertEquals(1000f to 690f, SvgPicture.drawingSize(1000f, 690f, null, null, null))
    }

    @Test
    fun `one side and a viewBox give the other side in its proportions`() {
        assertEquals(400f to 200f, SvgPicture.drawingSize(400f, -1f, 100f, 50f, null))
        assertEquals(200f to 100f, SvgPicture.drawingSize(-1f, 100f, 100f, 50f, null))
    }

    @Test
    fun `a percentage size falls back to the viewBox, then to the text parse`() {
        assertEquals(24f to 24f, SvgPicture.drawingSize(-1f, -1f, 24f, 24f, 10f to 10f))
        assertEquals(10f to 10f, SvgPicture.drawingSize(-1f, -1f, null, null, 10f to 10f))
        assertEquals(null, SvgPicture.drawingSize(-1f, -1f, 0f, 0f, null))
    }

    // ── The part of a zoomed drawing on screen ──

    @Test
    fun `an unzoomed drawing whose bitmap outnumbers the screen's pixels needs no sharp part`() {
        // 2400 x 1200 into a 1080 x 2000 box: fit 0.45, so each bitmap pixel is under a screen pixel.
        assertNull(SvgRegion.visible(1080f, 2000f, 2400f, 1200f, 1f, 0f, 0f))
        assertNull(SvgRegion.visible(1080f, 2000f, 2400f, 1200f, 2.2f, 0f, 0f))
    }

    @Test
    fun `zoomed about the middle, the part on screen is the middle of the drawing`() {
        // Square 1000 bitmap fitted to a 1000 box (fit 1), zoomed 4x about the middle.
        val p = SvgRegion.visible(1000f, 1000f, 1000f, 1000f, 4f, 0f, 0f)!!
        assertEquals(0.375f, p.left, 1e-4f)
        assertEquals(0.625f, p.right, 1e-4f)
        assertEquals(0.375f, p.top, 1e-4f)
        assertEquals(4000f, p.fullW, 1e-3f)
        assertEquals(0f, p.screenX, 1e-4f)
        assertEquals(1000, p.pxW)
    }

    @Test
    fun `panned to the left edge, the part starts at the drawing's edge and on screen where it shows`() {
        // Zoomed 2x and moved right by 500: the drawing's left edge sits at x = 0.
        val p = SvgRegion.visible(1000f, 1000f, 1000f, 1000f, 2f, 500f, 0f)!!
        assertEquals(0f, p.left, 1e-4f)
        assertEquals(0.5f, p.right, 1e-4f)
        assertEquals(0f, p.screenX, 1e-4f)
        // Moved further: the edge is 200 px in, and the part starts there.
        val q = SvgRegion.visible(1000f, 1000f, 1000f, 1000f, 2f, 700f, 0f)!!
        assertEquals(0f, q.left, 1e-4f)
        assertEquals(200f, q.screenX, 1e-3f)
        assertEquals(800, q.pxW)
    }

    @Test
    fun `a drawing panned off the screen has no part`() {
        assertNull(SvgRegion.visible(1000f, 1000f, 1000f, 1000f, 2f, 3000f, 0f))
    }
}
