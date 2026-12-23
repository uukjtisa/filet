package dev.niccc2007.filet.handlers

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GlimpseRunTest {
    private val plan = List(5) { GlimpsePlan.Clip(it * 10_000L, 1_200L) }

    /** Draws a picture every 40 ms while playing, the first [slow] after it was started. */
    private inner class Fake(val scope: TestScope, var seekMs: Long = 20, var slow: Long = 0, var stuck: Boolean = false) : GlimpseDeck {
        override var frames = 0
        var playing = false
        val sought = ArrayList<Long>()

        override fun start() {
            started = true
            if (playing) return
            playing = true
            // a video player made of delays
            scope.backgroundScope.launch { delay(slow + 1); while (playing) { if (!stuck) frames++; delay(40) } }
        }

        private var started = false

        /** As Android's player: a pause before the first start is an error that ends it. */
        override fun pause() {
            check(started) { "paused before it was started" }
            playing = false
        }

        override suspend fun seek(ms: Long, within: Long): Boolean {
            sought += ms
            return withTimeoutOrNull(within) { delay(seekMs); true } ?: false
        }
    }

    private class Shown(val at: Long, val deck: Int, val clip: Int)

    private fun TestScope.go(decks: List<Fake?>, patience: Long = GlimpseRun.DRIVE_MS): List<Shown> {
        val shown = ArrayList<Shown>()
        backgroundScope.launch {
            GlimpseRun(plan, { decks.getOrNull(it) }, patience, { d, c -> shown += Shown(currentTime, d, c) }, {}, { currentTime }).run()
        }
        return shown
    }

    @Test
    fun `five clips in order on two players in turn, and round again`() = runTest {
        val shown = go(listOf(Fake(this), Fake(this)))
        advanceTimeBy(7_000)
        assertEquals(listOf(0, 1, 2, 3, 4, 0), shown.map { it.clip })
        assertEquals(listOf(0, 1, 0, 1, 0, 1), shown.map { it.deck })
        shown.zipWithNext { a, b -> assertTrue("a gap of ${b.at - a.at - 1_200}", b.at - a.at - 1_200 <= 60) }
    }

    @Test
    fun `a clip still on its way leaves the last picture up, held, until it has drawn`() = runTest {
        val first = Fake(this)
        val second = Fake(this, seekMs = 4_000, slow = 300)
        val shown = go(listOf(first, second))
        advanceTimeBy(3_000)
        assertEquals(listOf(0), shown.map { it.deck })
        assertFalse("held, not playing on", first.playing)
        advanceTimeBy(2_000)
        assertEquals(listOf(0, 1), shown.map { it.deck })
        assertTrue("its own picture before it is shown", second.frames > 0)
    }

    @Test
    fun `a second player that arrives during the first clip is ready for the next`() = runTest {
        val decks = arrayListOf<Fake?>(Fake(this), null)
        val shown = go(decks)
        advanceTimeBy(600)
        decks[1] = Fake(this, seekMs = 300)
        advanceTimeBy(1_000)
        assertEquals(listOf(0, 1), shown.map { it.deck })
        assertTrue(shown[1].at - shown[0].at <= 1_260)
    }

    @Test
    fun `a player that never draws is never shown`() = runTest {
        val shown = go(listOf(Fake(this), Fake(this, stuck = true)), patience = 500)
        advanceTimeBy(12_000)
        assertTrue(shown.size > 3)
        assertEquals(setOf(0), shown.map { it.deck }.toSet())
    }

    @Test
    fun `one player goes through every clip by itself, and its end ends the glimpse`() = runTest {
        val decks = arrayListOf<Fake?>(Fake(this), null)
        val shown = ArrayList<Int>()
        val over = CompletableDeferred<Unit>()
        backgroundScope.launch {
            GlimpseRun(plan, { decks[it] }, GlimpseRun.HERE_MS, { _, c -> shown += c }, {}, { currentTime }).run()
            over.complete(Unit)
        }
        advanceTimeBy(6_000)
        assertEquals(listOf(0, 1, 2, 3, 4), shown)
        decks[0] = null
        advanceTimeBy(1_500)
        runCurrent()
        assertTrue(over.isCompleted)
    }
}
