package dev.niccc2007.filet.handlers

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTurnTest {

    @Test
    fun `a landscape clip turned a quarter on a tall screen fills its width again`() {
        // 1080 x 2340 screen, a 1920 x 1080 clip: fitted 1080 x 607.5, turned 607.5 x 1080.
        val s = VideoTurn.sidewaysFit(1080, 2340, 1920, 1080)
        assertEquals(1080f / 607.5f, s, 0.001f)
        // And never taller than the screen once turned.
        assertEquals(true, 1080f * s <= 2340f)
    }

    @Test
    fun `upright and half turns are not scaled, and unknown sizes change nothing`() {
        assertEquals(VideoTurn.Layer(0f, 1f, 1f), VideoTurn.layer(1080, 2340, 1920, 1080, 0, false))
        assertEquals(VideoTurn.Layer(180f, 1f, 1f), VideoTurn.layer(1080, 2340, 1920, 1080, 2, false))
        assertEquals(1f, VideoTurn.sidewaysFit(0, 0, 1920, 1080))
        assertEquals(1f, VideoTurn.sidewaysFit(1080, 2340, 0, 0))
    }

    @Test
    fun `turns wrap, either way`() {
        assertEquals(270f, VideoTurn.layer(10, 10, 10, 10, -1, false).degrees)
        assertEquals(90f, VideoTurn.layer(10, 10, 10, 10, 5, false).degrees)
    }

    @Test
    fun `a mirror flips left to right as seen, whatever the turn`() {
        val up = VideoTurn.layer(10, 10, 10, 10, 0, true)
        assertEquals(-1f, up.scaleX)
        assertEquals(1f, up.scaleY)
        // The layer scales before it turns, so after a quarter the flip is on the other axis.
        val side = VideoTurn.layer(10, 10, 10, 10, 1, true)
        assertEquals(1f, side.scaleX)
        assertEquals(-1f, side.scaleY)
    }

    @Test
    fun `every hold is found by what it asks for, and anything else follows the phone`() {
        for (h in VideoTurn.Hold.entries) assertEquals(h, VideoTurn.Hold.of(h.request))
        assertEquals(VideoTurn.Hold.FOLLOW, VideoTurn.Hold.of(null))
        assertEquals(VideoTurn.Hold.FOLLOW, VideoTurn.Hold.of(12345))
        // Seven holds, each asking for something different.
        assertEquals(7, VideoTurn.Hold.entries.map { it.request }.toSet().size)
    }
}
