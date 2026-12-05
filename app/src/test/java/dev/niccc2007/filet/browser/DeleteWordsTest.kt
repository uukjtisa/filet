package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Test

/** The delete question's words: to the bin by default, for good when ticked or when it can't go. */
class DeleteWordsTest {

    @Test fun `the title says where the ticked items go`() {
        assertEquals("Move 3 items to the bin?", DeleteWords.title(3, 3, forGood = false))
        assertEquals("Move 2 of 3 items to the bin?", DeleteWords.title(2, 3, forGood = false))
        assertEquals("Move 1 of 100 items to the bin?", DeleteWords.title(1, 100, forGood = false))
        assertEquals("Delete 3 items for good?", DeleteWords.title(3, 3, forGood = true))
        assertEquals("Move IMG_2041.jpg to the bin?", DeleteWords.title(1, 1, forGood = false, one = "IMG_2041.jpg"))
        assertEquals("Delete IMG_2041.jpg for good?", DeleteWords.title(1, 1, forGood = true, one = "IMG_2041.jpg"))
        assertEquals("Nothing ticked to delete", DeleteWords.title(0, 100, forGood = false))
    }

    @Test fun `the line under it says how long, or that it can't be restored`() {
        assertEquals("Kept 30 days, then deleted for good. Restore them from the Bin.", DeleteWords.sub(3, false, 30))
        assertEquals("Kept 1 day, then deleted for good. Restore it from the Bin.", DeleteWords.sub(1, false, 1))
        assertEquals("Kept until the bin is emptied. Restore them from the Bin.", DeleteWords.sub(2, false, 0))
        assertEquals("They skip the bin and can't be restored.", DeleteWords.sub(3, true, 30))
        assertEquals("It skips the bin and can't be restored.", DeleteWords.sub(1, true, 30))
    }

    @Test fun `the button names what happens`() {
        assertEquals("Move to bin", DeleteWords.confirm(3, 0))
        assertEquals("Delete for good", DeleteWords.confirm(0, 3))
        assertEquals("Move 1 · delete 1", DeleteWords.confirm(1, 1))
    }

    @Test fun `a mixed delete is said before it happens`() {
        assertEquals("1 of these can't go to the bin and is deleted for good. The rest go to the bin.", DeleteWords.mixed(1))
        assertEquals("2 of these can't go to the bin and are deleted for good. The rest go to the bin.", DeleteWords.mixed(2))
    }
}
