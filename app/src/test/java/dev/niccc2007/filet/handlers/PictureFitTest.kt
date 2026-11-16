package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Test

/** A texture's picture fitted or filled inside a view of another shape. */
class PictureFitTest {

    private fun near(want: Pair<Float, Float>, got: Pair<Float, Float>) {
        assertEquals(want.first, got.first, 0.001f)
        assertEquals(want.second, got.second, 0.001f)
    }

    @Test
    fun `a wide picture in a tall view fits with bars above and below`() {
        // View 1:2, picture 2:1. Stretched to the view it is squeezed; fitted, its height shrinks.
        near(1f to 0.25f, PictureFit.scale(box = 0.5f, picture = 2f, fill = false))
    }

    @Test
    fun `a wide picture in a tall view fills by growing past the sides`() {
        near(4f to 1f, PictureFit.scale(box = 0.5f, picture = 2f, fill = true))
    }

    @Test
    fun `a tall picture in a wide view fits with bars at the sides, and fills past top and bottom`() {
        near(0.25f to 1f, PictureFit.scale(box = 2f, picture = 0.5f, fill = false))
        near(1f to 4f, PictureFit.scale(box = 2f, picture = 0.5f, fill = true))
    }

    @Test
    fun `the same shape, or one not known yet, is left as it is`() {
        near(1f to 1f, PictureFit.scale(box = 1.5f, picture = 1.5f, fill = false))
        near(1f to 1f, PictureFit.scale(box = 1.5f, picture = 1.5f, fill = true))
        near(1f to 1f, PictureFit.scale(box = 1.5f, picture = 0f, fill = true))
    }
}
