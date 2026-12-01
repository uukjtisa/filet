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
    fun `the screen turns a quarter each way and passes over upside down where the phone refuses it`() {
        assertEquals(1, VideoTurn.screenTurned(0, +1, upsideDown = false))
        assertEquals(3, VideoTurn.screenTurned(0, -1, upsideDown = false))
        // From sideways, on towards upside down: skipped, so it lands on the other sideways.
        assertEquals(3, VideoTurn.screenTurned(1, +1, upsideDown = false))
        assertEquals(1, VideoTurn.screenTurned(3, -1, upsideDown = false))
        assertEquals(2, VideoTurn.screenTurned(1, +1, upsideDown = true))
        assertEquals(0, VideoTurn.screenTurned(3, +1, upsideDown = false))
    }

    @Test
    fun `the panel's turn reaches upside down, and a phone that ignores a hold is caught`() {
        // The panel turns with upside down allowed: right from sideways is upside down.
        assertEquals(2, VideoTurn.screenTurned(1, +1, upsideDown = true))
        assertEquals(2, VideoTurn.screenTurned(3, -1, upsideDown = true))
        assertEquals("Upside down", VideoTurn.screenName(2))
        // Held upside down but still drawn upright: refused. Held and drawn alike, or not held: not.
        assertEquals(true, VideoTurn.holdRefused(2, 0))
        assertEquals(false, VideoTurn.holdRefused(2, 2))
        assertEquals(false, VideoTurn.holdRefused(null, 0))
        assertEquals(false, VideoTurn.holdRefused(6, 2))
    }

    @Test
    fun `each held way asks for the orientation that keeps it, and reads back from it`() {
        for (q in 0..3) assertEquals(q, VideoTurn.screenQuarterOfRequest(VideoTurn.screenRequest(q)))
        // Four different requests: turned right and turned left are not the same landscape.
        assertEquals(4, (0..3).map { VideoTurn.screenRequest(it) }.toSet().size)
        assertEquals(null, VideoTurn.screenQuarterOfRequest(null))
        assertEquals(null, VideoTurn.screenQuarterOfRequest(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR))
    }

    @Test
    fun `the display's rotation is read as the way the phone is turned`() {
        assertEquals(0, VideoTurn.screenQuarterOf(android.view.Surface.ROTATION_0))
        // ROTATION_90 is the phone turned anticlockwise: its top to the left.
        assertEquals(3, VideoTurn.screenQuarterOf(android.view.Surface.ROTATION_90))
        assertEquals(1, VideoTurn.screenQuarterOf(android.view.Surface.ROTATION_270))
        // Holding where the phone already is asks for the orientation it is in.
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            VideoTurn.screenRequest(VideoTurn.screenQuarterOf(android.view.Surface.ROTATION_90)),
        )
    }

    @Test
    fun `the picture's turn has a name and a state for every quarter`() {
        assertEquals("Upright", VideoTurn.pictureName(0))
        assertEquals("90° right", VideoTurn.pictureName(1))
        assertEquals("90° left", VideoTurn.pictureName(-1))
        assertEquals("as filmed", VideoTurn.pictureState(4))
        assertEquals("turned right", VideoTurn.pictureState(5))
    }
}
