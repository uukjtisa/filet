package dev.niccc2007.filet.vfs.elevated

import org.junit.Assert.assertEquals
import org.junit.Test

class PickerMarkTest {
    @Test
    fun `what was switched off is what gets switched back on`() {
        val note = PickerMark.write(0, listOf("com.google.android.documentsui"))
        assertEquals("0 com.google.android.documentsui", note)
        assertEquals(listOf(listOf("pm", "default-state", "--user", "0", "com.google.android.documentsui")), PickerMark.putBack("$note\n"))
    }

    @Test
    fun `a note that is empty, damaged or names something that isn't a package runs nothing`() {
        assertEquals(emptyList<List<String>>(), PickerMark.putBack(""))
        assertEquals(emptyList<List<String>>(), PickerMark.putBack("com.android.documentsui"))
        assertEquals(emptyList<List<String>>(), PickerMark.putBack("0 ;reboot --x documentsui"))
    }
}
