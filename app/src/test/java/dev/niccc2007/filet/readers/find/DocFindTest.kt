package dev.niccc2007.filet.readers.find

import dev.niccc2007.filet.readers.Unshown
import dev.niccc2007.filet.readers.engine.DocReport.Found
import dev.niccc2007.filet.readers.engine.DocReport.Why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocFindTest {
    @Test fun `the count says where it is, and that it is still looking`() {
        assertEquals("", DocFind.count("", Found(3, 1, false)))
        assertEquals("", DocFind.count("a", null))
        assertEquals("", DocFind.count("a", Found(0, 0, true)))
        assertEquals("No matches", DocFind.count("a", Found(0, 0, false)))
        assertEquals("2 of 9", DocFind.count("a", Found(9, 2, false)))
        assertEquals("2 of 9…", DocFind.count("a", Found(9, 2, true)))
    }

    @Test fun `what isn't shown by the engine is shown another way, or said`() {
        assertNull(Unshown.of(null, plain = true))
        assertEquals(Unshown.ASK, Unshown.of(Why.WRONG_PASSWORD, plain = true))
        assertEquals(Unshown.PROTECTED, Unshown.of(Why.PROTECTED, plain = false))
        for (w in listOf(Why.DAMAGED, Why.TOO_OLD, Why.ENGINE)) {
            assertEquals(Unshown.PLAIN, Unshown.of(w, plain = true))
            assertEquals(Unshown.DAMAGED, Unshown.of(w, plain = false))
        }
    }
}
