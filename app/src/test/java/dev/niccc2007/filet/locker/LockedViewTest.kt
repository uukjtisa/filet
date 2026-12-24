package dev.niccc2007.filet.locker

import org.junit.Assert.assertEquals
import org.junit.Test

class LockedViewTest {

    @Test fun `a file outside a Locker is never covered`() {
        for (there in listOf(true, false)) for (open in listOf(true, false)) {
            assertEquals(LockedView.CLEAR, LockedView.of(private = false, there = there, open = open))
        }
    }

    @Test fun `a Locker's file shows only while its Locker is open`() {
        assertEquals(LockedView.CLEAR, LockedView.of(private = true, there = true, open = true))
        assertEquals(LockedView.LOCKED, LockedView.of(private = true, there = true, open = false))
    }

    @Test fun `with its Locker erased or its look closed there is nothing to unlock`() {
        assertEquals(LockedView.GONE, LockedView.of(private = true, there = false, open = false))
    }
}
