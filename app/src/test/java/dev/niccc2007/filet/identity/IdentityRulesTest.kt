package dev.niccc2007.filet.identity

import dev.niccc2007.filet.identity.IdentityRules.IdTrust
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one order Filet finds a file again in, and the build check on a kept index id. */
class IdentityRulesTest {

    private fun p(s: String) = VPath.of("local", "/storage/emulated/0/$s")
    private val was = p("Music/song.m4a")
    private val renamed = p("Music/Song (live).m4a")
    private val elsewhere = p("Download/song.m4a")

    /** A phone where [present] exist, as their own paths. */
    private fun look(vararg present: VPath): suspend (VPath) -> VPath? = { q -> q.takeIf { it in present } }

    private fun find(
        trust: IdTrust,
        history: VPath? = null,
        index: VPath? = null,
        present: Array<VPath>,
        asked: MutableList<Long> = ArrayList(),
    ) = runBlocking {
        IdentityRules.locate(
            last = listOf(was),
            id = 7L,
            trust = trust,
            movedTo = { if (it == was) history else null },
            byId = { asked += it; index },
            look = look(*present),
        )
    }

    @Test fun `an id is believed only under the index build that issued it`() {
        assertEquals(IdTrust.BEFORE_PLACE, IdentityRules.idTrust("k1", "k1"))
        assertEquals(IdTrust.NONE, IdentityRules.idTrust("k1", "k2"))
        assertEquals(IdTrust.NONE, IdentityRules.idTrust("k1", null))
        assertEquals(IdTrust.AFTER_PLACE, IdentityRules.idTrust(null, "k2"))
        assertEquals(IdTrust.AFTER_PLACE, IdentityRules.idTrust(null, null))
    }

    @Test fun `a rename in the file history wins over a new file under the old name`() {
        val found = find(IdTrust.BEFORE_PLACE, history = renamed, index = was, present = arrayOf(was, renamed))
        assertEquals(renamed to FileIdentity.Evidence.HISTORY, found)
    }

    @Test fun `an id from this build wins over the old place`() {
        val found = find(IdTrust.BEFORE_PLACE, index = elsewhere, present = arrayOf(was, elsewhere))
        assertEquals(elsewhere to FileIdentity.Evidence.INDEX, found)
    }

    @Test fun `an id of unknown age is asked only when the place has nothing`() {
        assertEquals(was to FileIdentity.Evidence.PLACE, find(IdTrust.AFTER_PLACE, index = elsewhere, present = arrayOf(was, elsewhere)))
        assertEquals(elsewhere to FileIdentity.Evidence.INDEX, find(IdTrust.AFTER_PLACE, index = elsewhere, present = arrayOf(elsewhere)))
    }

    @Test fun `an id from a cleared index is never asked`() {
        val asked = ArrayList<Long>()
        assertNull(find(IdTrust.NONE, index = elsewhere, present = arrayOf(elsewhere), asked = asked))
        assertTrue(asked.isEmpty())
    }

    @Test fun `every answer is looked at before it is believed`() {
        // The history and the index both name places where nothing is now.
        assertEquals(was to FileIdentity.Evidence.PLACE, find(IdTrust.BEFORE_PLACE, history = renamed, index = elsewhere, present = arrayOf(was)))
        assertNull(find(IdTrust.BEFORE_PLACE, history = renamed, index = elsewhere, present = emptyArray()))
    }

    @Test fun `the wrong kind of thing is passed over`() = runBlocking {
        val found = IdentityRules.locate(
            last = listOf(was), id = null, trust = IdTrust.NONE,
            movedTo = { null }, byId = { null },
            look = { q -> if (q == was) "folder" else null },
            fits = { it == "file" },
        )
        assertNull(found)
    }

    @Test fun `a name that was the file's own follows it, a chosen one stays`() {
        assertEquals("Song (live).m4a", IdentityRules.followName("song.m4a", "song.m4a", "Song (live).m4a"))
        assertEquals("Gym mix", IdentityRules.followName("Gym mix", "song.m4a", "Song (live).m4a"))
        assertEquals("Song (live)", IdentityRules.followName("song", "song.m4a", "Song (live).m4a", stem = true))
        assertEquals("song.m4a", IdentityRules.followName("song.m4a", "song.m4a", "song.m4a"))
    }
}
