package dev.niccc2007.filet.bin

import dev.niccc2007.filet.bin.BinRules.Fate
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the delete job does with an item, against what the delete question said of it. */
class BinFateTest {

    @Test fun `what the bin takes goes to the bin, whatever was asked`() {
        assertEquals(Fate.BIN, BinRules.fate(toBin = true, asked = true))
        assertEquals(Fate.BIN, BinRules.fate(toBin = true, asked = null))
    }

    @Test fun `an item the question sent to the bin is never deleted for good`() {
        assertEquals(Fate.LEAVE, BinRules.fate(toBin = false, asked = true))
    }

    @Test fun `an item the question showed as deleted for good, or with no question, is deleted`() {
        assertEquals(Fate.FOR_GOOD, BinRules.fate(toBin = false, asked = false))
        assertEquals(Fate.FOR_GOOD, BinRules.fate(toBin = false, asked = null))
    }

    @Test fun `a refusal says the item was left, not deleted`() {
        val big = BinRules.Refusal.TooBig(cap = 10, percent = 10, drive = "network drive") { "$it B" }
        assertEquals("Bigger than this drive's bin (10 B, 10% of the network drive), so it was left where it was", big.kept)
        assertEquals("The server refused a bin folder, so it was left where it was", BinRules.Refusal.NoBin("The server refused a bin folder").kept)
    }
}
