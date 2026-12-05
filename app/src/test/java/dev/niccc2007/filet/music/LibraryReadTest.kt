package dev.niccc2007.filet.music

import dev.niccc2007.filet.home.CategoryResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryReadTest {

    private val songs = AllMusicRead.Key("ADDED", true, listOf("/storage/emulated/0/Music"), 30_000L, 0L)

    @Test
    fun `only a new sort or filter clears the list, a read again swaps it in place`() {
        assertTrue(AllMusicRead.clears(null, songs))
        assertFalse(AllMusicRead.clears(songs, songs.copy()))
        assertTrue(AllMusicRead.clears(songs, songs.copy(sort = "NAME")))
        assertTrue(AllMusicRead.clears(songs, songs.copy(descending = false)))
        assertTrue(AllMusicRead.clears(songs, songs.copy(folders = emptyList())))
        assertTrue(AllMusicRead.clears(songs, songs.copy(minMs = 0L)))
        assertTrue(AllMusicRead.clears(songs, songs.copy(maxMs = 600_000L)))
    }

    @Test
    fun `a failed read again keeps the rows, a first read shows what came back`() {
        assertFalse(AllMusicRead.takes(showing = true, got = CategoryResult.Failed("busy")))
        assertTrue(AllMusicRead.takes(showing = false, got = CategoryResult.Failed("busy")))
        assertTrue(AllMusicRead.takes(showing = true, got = CategoryResult.Found(emptyList())))
        // Every song gone, or the permission taken away, is news the list must show.
        assertTrue(AllMusicRead.takes(showing = true, got = CategoryResult.Empty))
        assertTrue(AllMusicRead.takes(showing = true, got = CategoryResult.Refused))
    }

    @Test
    fun `changes inside the settle read once, after the last`() = runTest {
        var fired = 0
        val settle = Settle(backgroundScope, { testScheduler.currentTime }) { fired++ }

        settle.poke(2_000)
        advanceTimeBy(1_500)
        // The second Music pane, or the next song of the same scan.
        settle.poke(2_000)
        advanceTimeBy(1_900)
        assertEquals(0, fired)

        advanceTimeBy(200)
        runCurrent()
        assertEquals(1, fired)
        advanceUntilIdle()
        assertEquals(1, fired)
    }

    @Test
    fun `a steady stream of changes still reads by the ceiling`() = runTest {
        val at = mutableListOf<Long>()
        val settle = Settle(backgroundScope, { testScheduler.currentTime }) { at += testScheduler.currentTime }

        repeat(11) {
            settle.poke(2_000)
            advanceTimeBy(1_000)
        }
        runCurrent()

        assertEquals(listOf(Settle.CEILING_MS), at)
    }

    @Test
    fun `coming back reads soon, and a quiet index reads nothing`() = runTest {
        var fired = 0
        val settle = Settle(backgroundScope, { testScheduler.currentTime }) { fired++ }

        advanceTimeBy(60_000)
        assertEquals(0, fired)

        settle.poke(LibraryCache.RESUME_MS)
        advanceTimeBy(LibraryCache.RESUME_MS + 1)
        assertEquals(1, fired)
    }
}
