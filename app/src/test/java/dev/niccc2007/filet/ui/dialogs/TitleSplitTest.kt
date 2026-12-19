package dev.niccc2007.filet.ui.dialogs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitleSplitTest {
    @Test fun the_words_after_the_name_get_their_own_line() {
        assertEquals("Move long.name.jpg" to "to the bin?", TitleSplit.of("Move long.name.jpg to the bin?", "long.name.jpg"))
        assertEquals("Delete a.txt" to "for good?", TitleSplit.of("Delete a.txt for good?", "a.txt"))
    }

    @Test fun nothing_after_the_name_stays_one_title() {
        assertNull(TitleSplit.of("Delete photo.jpg?", "photo.jpg"))
        assertNull(TitleSplit.of("Move 3 items to the bin?", "photo.jpg"))
        assertNull(TitleSplit.of("Move  to the bin?", ""))
    }
}
