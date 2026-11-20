package dev.niccc2007.filet.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which row a wheel has picked, and a duration on three wheels. */
class WheelMathTest {

    @Test fun the_middle_row_is_the_one_scrolled_to_or_the_next_past_half() {
        assertEquals(0, WheelMath.centred(0, 0, 100, 60))
        assertEquals(0, WheelMath.centred(0, 49, 100, 60))
        assertEquals(1, WheelMath.centred(0, 50, 100, 60))
        assertEquals(30, WheelMath.centred(29, 80, 100, 60))
        // Past the last row by an overscroll: still the last.
        assertEquals(59, WheelMath.centred(59, 90, 100, 60))
        // Nothing to pick, or not measured yet.
        assertEquals(0, WheelMath.centred(3, 0, 0, 60))
        assertEquals(0, WheelMath.centred(3, 0, 100, 0))
    }

    @Test fun a_duration_goes_onto_the_wheels_and_back() {
        val t = WheelMath.split(5_003_000L, maxHours = 23)
        assertEquals(WheelMath.Hms(1, 23, 23), t)
        assertEquals(5_003_000L, t.ms)
        assertEquals(WheelMath.Hms(0, 30, 0), WheelMath.split(30 * 60_000L, 23))
        // Part of a second does not show.
        assertEquals(WheelMath.Hms(0, 0, 45), WheelMath.split(45_999L, 23))
    }

    @Test fun a_time_the_wheels_cannot_hold_shows_as_the_longest_they_can() {
        assertEquals(WheelMath.Hms(23, 59, 59), WheelMath.split(48 * 3_600_000L, maxHours = 23))
        assertEquals(WheelMath.Hms(0, 0, 0), WheelMath.split(-5L, 23))
    }
}
