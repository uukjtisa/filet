package dev.niccc2007.filet.locker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The waits after wrong tries, and the strength meter's words. */
class LockerAttemptsTest {

    @Test fun `five tries are free, then the waits grow and stop at an hour`() {
        for (n in 0 until LockerAttempts.FREE) assertEquals(0L, LockerAttempts.waitAfter(n))
        // five wrong passwords. go sit down
        assertEquals(30_000L, LockerAttempts.waitAfter(5))
        assertEquals(60_000L, LockerAttempts.waitAfter(6))
        assertEquals(300_000L, LockerAttempts.waitAfter(7))
        assertEquals(900_000L, LockerAttempts.waitAfter(8))
        assertEquals(3_600_000L, LockerAttempts.waitAfter(9))
        assertEquals(3_600_000L, LockerAttempts.waitAfter(40))
    }

    @Test fun `what is left counts down, and a clock moved back restarts it`() {
        assertEquals(27_000L, LockerAttempts.left(5, lastFailAt = 1_000_000L, now = 1_003_000L))
        assertEquals(0L, LockerAttempts.left(5, lastFailAt = 1_000_000L, now = 1_040_000L))
        assertEquals(30_000L, LockerAttempts.left(5, lastFailAt = 1_000_000L, now = 500_000L))
        assertEquals(0L, LockerAttempts.left(3, lastFailAt = 1_000_000L, now = 1_000_001L))
    }

    @Test fun `the wait reads as a clock`() {
        assertEquals("0:27", LockerAttempts.clock(26_100L))
        assertEquals("4:05", LockerAttempts.clock(245_000L))
        assertEquals("1:00:00", LockerAttempts.clock(3_600_000L))
    }

    @Test fun `common patterns are weak, a long mixed password is strong`() {
        fun level(p: String) = LockerStrength.estimate(p.toCharArray()).level
        assertEquals(LockerStrength.Level.WEAK, level("123456"))
        assertEquals(LockerStrength.Level.WEAK, level("aaaaaaaa"))
        assertEquals(LockerStrength.Level.WEAK, level("summer2024"))
        assertEquals(LockerStrength.Level.STRONG, level("Tr4in-fence-Lamp-91!"))
        assertTrue(LockerStrength.bits("abcdefgh".toCharArray()) < LockerStrength.bits("qzmxkwvp".toCharArray()))
    }

    @Test fun `the time is said in the largest unit that fits`() {
        assertEquals("under a second", LockerStrength.duration(0.2))
        assertEquals("about 3 days", LockerStrength.duration(3.4 * 86_400))
        assertEquals("about 1 hour", LockerStrength.duration(3_700.0))
        assertEquals("longer than a lifetime", LockerStrength.duration(1e12))
    }
}
