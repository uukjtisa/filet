package dev.niccc2007.filet.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackCardRulesTest {

    @Test
    fun `a card whose picture was dropped from memory is not complete`() {
        // The bug: read, has a cover, cover evicted. Taken as complete, it never read the cover again.
        assertFalse(TrackCardRules.complete(pending = false, artHere = false, hasArt = true))
    }

    @Test
    fun `read with its picture, or read with none to have, is complete`() {
        assertTrue(TrackCardRules.complete(pending = false, artHere = true, hasArt = true))
        assertTrue(TrackCardRules.complete(pending = false, artHere = false, hasArt = false))
    }

    @Test
    fun `a card not read yet is never complete`() {
        assertFalse(TrackCardRules.complete(pending = true, artHere = false, hasArt = false))
    }

    @Test
    fun `an edited file never finds its old cover on disk`() {
        val before = TrackCardRules.coverRest(4_200_000L, 1_700_000_000_000L, 160)
        assertNotEquals(before, TrackCardRules.coverRest(4_200_001L, 1_700_000_000_000L, 160))
        assertNotEquals(before, TrackCardRules.coverRest(4_200_000L, 1_700_000_000_001L, 160))
        assertNotEquals(before, TrackCardRules.coverRest(4_200_000L, 1_700_000_000_000L, 320))
        assertTrue(before.startsWith("card|"))
    }
}
