package dev.niccc2007.filet.readers.sheet

import dev.niccc2007.filet.readers.sheet.SheetFit.Of
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetFitTest {
    @Test fun `the page's note of its sizes is read, and held to what the sliders reach`() {
        assertEquals(SheetFit(0.83f, 0f, -0.5f, false), SheetFit.read("0.83|0|-0.5|0"))
        // zoom level 99. calm down
        assertEquals(SheetFit(2.5f, 1f, -1f, true), SheetFit.read("99|7|-7|1"))
    }

    @Test fun `anything else is no sizes at all`() {
        for (s in listOf(null, "", "1|2", "a|0|0|0", "NaN|0|0|0", "1|Infinity|0|0", "1|0|0|0|0")) assertNull(s, SheetFit.read(s))
    }

    @Test fun `each slider says what it does`() {
        val f = SheetFit(1.2f, -0.4f, 0.5f, false)
        assertEquals("120%", f.words(Of.SIZE))
        assertEquals("Tighter", f.words(Of.COLUMNS))
        assertEquals("Taller", f.words(Of.ROWS))
        assertEquals("Wider", f.words(Of.COLUMNS, 0.3f))
        assertEquals("Fits", f.words(Of.ROWS, 0.01f))
        assertEquals("Excel", f.copy(excel = true).words(Of.COLUMNS))
        assertEquals("120%", f.copy(excel = true).words(Of.SIZE))
    }

    @Test fun `near the middle is the middle`() {
        assertEquals(0f, SheetFit.settled(0.04f), 0f)
        assertEquals(-0.06f, SheetFit.settled(-0.06f), 0f)
        assertEquals(1f, SheetFit.settled(3f), 0f)
    }
}
