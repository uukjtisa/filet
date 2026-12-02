package dev.niccc2007.filet.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a Custom size box takes, and how a size goes back into it. */
class CustomSizeTest {

    @Test fun a_number_in_its_unit_is_that_many_bytes() {
        assertEquals(3 * CustomSize.GB, CustomSize.parse("3", gb = true))
        assertEquals(750 * CustomSize.MB, CustomSize.parse("750", gb = false))
        assertEquals(CustomSize.GB + CustomSize.GB / 2, CustomSize.parse("1.5", gb = true))
        assertEquals(CustomSize.GB + CustomSize.GB / 2, CustomSize.parse("1,5", gb = true))
        assertEquals(3 * CustomSize.GB, CustomSize.parse(" 3 ", gb = true))
    }

    @Test fun nothing_that_is_not_a_usable_size_is_taken() {
        for (bad in listOf("", " ", "0", "-2", "abc", "1.2.3", "NaN", "99999999")) assertNull(bad, CustomSize.parse(bad, gb = true))
    }

    @Test fun a_size_goes_back_in_as_typed() {
        assertEquals("3", CustomSize.number(3 * CustomSize.GB, gb = true))
        assertEquals("1.5", CustomSize.number(CustomSize.GB + CustomSize.GB / 2, gb = true))
        assertEquals("750", CustomSize.number(750 * CustomSize.MB, gb = false))
    }
}
