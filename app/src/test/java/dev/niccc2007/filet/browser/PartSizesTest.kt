package dev.niccc2007.filet.browser

import dev.niccc2007.filet.browser.PartSizes.Unit.GB_UNIT
import dev.niccc2007.filet.browser.PartSizes.Unit.MB_UNIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartSizesTest {

    private val mb = 1024L * 1024

    @Test fun the_small_sizes_are_offered_first() {
        assertEquals(listOf("5 MB", "10 MB", "25 MB", "100 MB", "700 MB", "4 GB"), PartSizes.PRESETS.map { it.first })
        assertEquals(5 * mb, PartSizes.PRESETS[0].second)
        // FAT32's limit is one byte short of 4 GiB, which is the whole point of the preset.
        assertEquals(4L * 1024 * mb - 1, PartSizes.PRESETS.last().second)
    }

    @Test fun a_typed_size_reads_in_its_unit_with_either_decimal_mark() {
        assertEquals(15 * mb, PartSizes.bytesOf("15", MB_UNIT))
        assertEquals(15 * mb, PartSizes.bytesOf(" 15 ", MB_UNIT))
        assertEquals(1536 * mb, PartSizes.bytesOf("1.5", GB_UNIT))
        assertEquals(1536 * mb, PartSizes.bytesOf("1,5", GB_UNIT))
    }

    @Test fun nothing_usable_is_not_a_size() {
        for (bad in listOf("", "  ", "abc", "0", "-3", "1..2", "NaN")) {
            assertNull(bad, PartSizes.bytesOf(bad, MB_UNIT))
        }
        assertTrue(PartSizes.bytesOf("0.5", MB_UNIT)!! > 0)
    }
}
