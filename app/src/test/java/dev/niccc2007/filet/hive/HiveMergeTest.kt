package dev.niccc2007.filet.hive

import org.junit.Assert.assertEquals
import org.junit.Test

/** Another device's files among this phone's. */
class HiveMergeTest {
    private fun into(own: List<Int>, others: List<Int>, whole: Boolean) = HiveMerge.into(own.map { it to "own" }, others.map { it to "far" }, whole) { it.first.toLong() }

    @Test
    fun `one order for both`() =
        assertEquals(listOf(9 to "far", 8 to "own", 6 to "far", 5 to "own"), into(listOf(8, 5), listOf(9, 6), whole = true))

    @Test
    fun `what is older than the page waits for its page`() {
        assertEquals(listOf(9 to "far", 8 to "own", 5 to "own"), into(listOf(8, 5), listOf(9, 3, 1), whole = false))
        assertEquals(listOf(9 to "far", 8 to "own", 5 to "own", 3 to "far", 1 to "far"), into(listOf(8, 5), listOf(9, 3, 1), whole = true))
    }

    @Test
    fun `of the same moment, this phone's first`() = assertEquals(listOf(5 to "own", 5 to "far"), into(listOf(5), listOf(5), whole = true))

    @Test
    fun `alone, either side is itself`() {
        assertEquals(listOf(4 to "own", 7 to "own"), into(listOf(4, 7), emptyList(), whole = true))
        assertEquals(listOf(4 to "far"), into(emptyList(), listOf(4), whole = true))
    }

    @Test
    fun `a row says which device, and the folder when there is one`() {
        assertEquals("Honor · Download/Films", HiveMerge.place("Honor", "Download/Films/a.mkv"))
        assertEquals("Honor", HiveMerge.place("Honor", "a.mkv"))
    }
}
