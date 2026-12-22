package dev.niccc2007.filet.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A dot that has said its piece asks for no more frames: the ones it asked for kept Home drawing for hours. */
class BreathTest {

    /** A 120 Hz display that counts the frames asked of it. */
    private class Display(private val scope: TestScope) : MonotonicFrameClock {
        var frames = 0
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(8)
            frames++
            return onFrame(scope.testScheduler.currentTime * 1_000_000)
        }
    }

    private fun breathe(going: Breath.Going, after: TestScope.(Display, Animatable<Float, *>, () -> Boolean) -> Unit) = runTest {
        val display = Display(this)
        val value = Animatable(Breath.FULL)
        val job = backgroundScope.launch { withContext(display) { Breath.run(value, going) } }
        after(display, value) { job.isCompleted }
        job.cancel()
    }

    @Test fun `a greeting breathes three times, then stops asking for frames`() = breathe(Breath.Going.GREETING) { display, value, done ->
        advanceTimeBy(Breath.HALF_MS / 2L)
        assertTrue("dimming", value.value < 0.9f)
        advanceTimeBy(Breath.HALF_MS * 2L * Breath.BREATHS + 500)
        assertTrue("over", done())
        assertEquals(Breath.FULL, value.value, 0f)
        val asked = display.frames
        assertTrue("it did move", asked > 100)
        advanceTimeBy(60_000)
        assertEquals("no frame after the last breath", asked, display.frames)
    }

    @Test fun `a steady dot asks for nothing at all`() = breathe(Breath.Going.STEADY) { display, value, done ->
        advanceTimeBy(10_000)
        assertTrue(done())
        assertEquals(0, display.frames)
        assertEquals(Breath.FULL, value.value, 0f)
    }

    @Test fun `work under way keeps breathing until it ends`() = breathe(Breath.Going.LASTING) { display, _, done ->
        advanceTimeBy(30_000)
        val asked = display.frames
        advanceTimeBy(5_000)
        assertFalse(done())
        assertTrue(display.frames > asked + 300)
    }
}
