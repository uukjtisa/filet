package dev.niccc2007.filet.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YuvTest {
    private fun near(want: Int, got: Int) {
        for (s in listOf(16, 8, 0)) assertTrue("%08x is not %08x".format(got, want), kotlin.math.abs((want shr s and 0xFF) - (got shr s and 0xFF)) <= 3)
        assertEquals(0xFF, got ushr 24)
    }

    @Test
    fun `black, white and the three colours come out as themselves`() {
        near(0xFF000000.toInt(), Yuv.argb(16, 128, 128))
        near(0xFFFFFFFF.toInt(), Yuv.argb(235, 128, 128))
        near(0xFFFF0000.toInt(), Yuv.argb(81, 90, 240))
        near(0xFF00FF00.toInt(), Yuv.argb(145, 54, 34))
        near(0xFF0000FF.toInt(), Yuv.argb(41, 240, 110))
    }
}
