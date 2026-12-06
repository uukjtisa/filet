package dev.niccc2007.filet.music

import dev.niccc2007.filet.home.CategoryResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun `two askers at once read the index once`() = runTest {
        // The banner and the wall, opening together on a cold start.
        val shared = SharedRead<String, List<Int>>(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val banner = async { shared.get("k") { reads++; gate.await(); listOf(1, 2) } }
        val wall = async { shared.get("k") { reads++; gate.await(); listOf(1, 2) } }
        runCurrent()
        gate.complete(Unit)
        assertEquals(listOf(1, 2), banner.await())
        assertEquals(listOf(1, 2), wall.await())
        assertEquals(1, reads)
    }

    @Test
    fun `a read asked for after the last one ended reads again, so nothing goes stale`() = runTest {
        val shared = SharedRead<String, Int>(backgroundScope)
        var reads = 0
        assertEquals(1, shared.get("k") { ++reads })
        runCurrent()
        assertEquals(2, shared.get("k") { ++reads })
        assertEquals(2, reads)
    }

    @Test
    fun `another key is another read, and a read that throws answers null`() = runTest {
        val shared = SharedRead<String, Int>(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val a = async { shared.get("a") { reads++; gate.await(); 1 } }
        val b = async { shared.get("b") { reads++; gate.await(); 2 } }
        runCurrent()
        gate.complete(Unit)
        assertEquals(1, a.await())
        assertEquals(2, b.await())
        assertEquals(2, reads)
        assertNull(shared.get("c") { error("the index went away") })
    }

    @Test
    fun `an asker that goes away does not cancel the read for the others`() = runTest {
        val shared = SharedRead<String, Int>(backgroundScope)
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val gone = launch { shared.get("k") { reads++; gate.await(); 7 } }
        val stays = async { shared.get("k") { reads++; gate.await(); 7 } }
        runCurrent()
        gone.cancel()
        gate.complete(Unit)
        assertEquals(7, stays.await())
        assertEquals(1, reads)
    }

    @Test
    fun `a failed re-read keeps the library, a failed first read says why`() {
        val busy = CategoryResult.Failed("database is locked")
        assertEquals(LibraryTake.Step.KEEP, LibraryTake.step(held = true, got = busy))
        assertEquals(LibraryTake.Step.FAILED_FIRST, LibraryTake.step(held = false, got = busy))
    }

    @Test
    fun `an answer from the index replaces the library, an empty or refused one included`() {
        for (held in listOf(true, false)) {
            assertEquals(LibraryTake.Step.REPLACE, LibraryTake.step(held, CategoryResult.Found(emptyList())))
            // Every song gone, or the permission taken away, is news the sections must show.
            assertEquals(LibraryTake.Step.REPLACE, LibraryTake.step(held, CategoryResult.Empty))
            assertEquals(LibraryTake.Step.REPLACE, LibraryTake.step(held, CategoryResult.Refused))
        }
    }

    @Test
    fun `an empty section says why the index refused before it says it is reading`() {
        val none = "No albums yet."
        assertEquals("The media index refused the query: database is locked", LibraryTake.caption(true, "database is locked", none))
        assertEquals("The media index refused the query: database is locked", LibraryTake.caption(false, "database is locked", none))
        assertEquals("Reading the media index", LibraryTake.caption(true, null, none))
        assertEquals(none, LibraryTake.caption(false, null, none))
    }
}
