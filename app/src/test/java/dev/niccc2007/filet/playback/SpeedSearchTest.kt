package dev.niccc2007.filet.playback

import dev.niccc2007.filet.handlers.speedAt
import dev.niccc2007.filet.handlers.speedFraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedSearchTest {

    @Test
    fun `a rate refused after opening slower reopens the player`() {
        assertTrue(SpeedRefusal.reopens(refused = 4f, openedAt = 1f))
        assertTrue(SpeedRefusal.reopens(refused = 2.5f, openedAt = 2f))
    }

    @Test
    fun `a rate refused by a player opened at it is the ceiling`() {
        assertFalse(SpeedRefusal.reopens(refused = 4f, openedAt = 4f))
        // Opened faster than the refused rate: the buffer was never the reason.
        assertFalse(SpeedRefusal.reopens(refused = 3f, openedAt = 4f))
    }

    @Test
    fun `back to normal from a player opened faster reopens it`() {
        assertTrue(SpeedRefusal.reopensBack(played = 1f, openedAt = 4f))
        assertTrue(SpeedRefusal.reopensBack(played = 0.5f, openedAt = 2f))
        // Still faster than normal: the buffer holds it, no gap.
        assertFalse(SpeedRefusal.reopensBack(played = 3f, openedAt = 4f))
        // Opened at normal speed: nothing to come back from.
        assertFalse(SpeedRefusal.reopensBack(played = 1f, openedAt = 1f))
    }

    @Test
    fun `slowing down never reopens`() {
        assertFalse(SpeedRefusal.reopens(refused = 0.5f, openedAt = 1f))
        assertFalse(SpeedRefusal.reopens(refused = 1f, openedAt = 1f))
    }

    @Test
    fun `a phone that refuses 2x but takes 1,9x is held to 1,9x, not 1,5x`() {
        val tried = mutableListOf<Float>()
        val found = SpeedSearch.find(1f, 2f) { r -> tried += r; r <= 1.9f + 0.0001f }
        assertEquals(1.9f, found, 0.001f)
        assertTrue("a handful of tries, not a walk: $tried", tried.size <= 6)
    }

    @Test
    fun `a phone that takes nothing past 1x stays at 1x`() {
        assertEquals(1f, SpeedSearch.find(1f, 4f) { false }, 0f)
    }

    @Test
    fun `a gap already closed asks nothing`() {
        assertNull(SpeedSearch.next(1.95f, 2f))
        assertEquals(1f, SpeedSearch.find(1.95f, 2f) { error("no tries") } - 0.95f, 0.001f)
    }

    @Test
    fun `the rail keeps one scale whatever the ceiling`() {
        // 1x sits at the same point on the rail before a refusal and after one.
        assertEquals(speedFraction(1f), speedFraction(1f, MAX_SPEED), 0f)
        assertEquals(1f, speedAt(speedFraction(1f)), 0.001f)
        assertEquals(1f, speedFraction(MAX_SPEED), 0.0001f)
    }
}
