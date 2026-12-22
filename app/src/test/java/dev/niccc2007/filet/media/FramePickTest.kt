package dev.niccc2007.filet.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePickTest {
    private val black = IntArray(100) { it % 3 }
    private val darker = IntArray(100) { it % 6 }
    private val white = IntArray(100) { 255 }
    private val night = IntArray(100) { if (it % 10 == 0) 90 else 6 }

    @Test
    fun `black, white and flat are blank, a dark scene is not`() {
        assertTrue(FramePick.isBlank(black))
        assertTrue(FramePick.isBlank(white))
        assertFalse(FramePick.isBlank(night))
    }

    @Test
    fun `the first frame with something in it is taken, and no later one is read`() {
        var read = 0
        val frames = sequenceOf(black, night, white).onEach { read++ }
        assertEquals(night, FramePick.best(frames) { it })
        assertEquals(2, read)
    }

    @Test
    fun `a video dark all through still has a picture`() {
        assertEquals(darker, FramePick.best(sequenceOf(black, darker, white)) { it })
        assertNull(FramePick.best(emptySequence<IntArray>()) { it })
    }

    @Test
    fun `the moments stay inside a short video`() {
        assertEquals("past the opening first", listOf(2_000L, 3_000L, 1_000L), FramePick.moments(60_000))
        assertEquals(listOf(2_000L, 1_000L), FramePick.moments(2_500))
        assertEquals(listOf(300L), FramePick.moments(600))
        assertEquals(3, FramePick.moments(0).size)
    }
}
