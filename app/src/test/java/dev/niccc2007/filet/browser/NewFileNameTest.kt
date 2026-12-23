package dev.niccc2007.filet.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewFileNameTest {

    @Test fun `a bare name gets the suggested ending`() {
        assertEquals("shopping.txt", NewFileName.of("shopping", ".txt"))
        assertEquals("notes.md", NewFileName.of("  notes ", ".md"))
    }

    @Test fun `a name with its own ending is made exactly as typed`() {
        assertEquals("build.gradle.kts", NewFileName.of("build.gradle.kts", ".txt"))
        assertEquals("page.HTML", NewFileName.of("page.HTML", ".txt"))
    }

    @Test fun `a dot file wants nothing added`() {
        assertTrue(NewFileName.ownEnding(".bashrc"))
        // dotfiles are not extensions. tell windows
        assertEquals(".bashrc", NewFileName.of(".bashrc", ".txt"))
    }

    @Test fun `deleting the ending brings the suggestion back`() {
        assertTrue(NewFileName.ownEnding("todo.md"))
        assertFalse(NewFileName.ownEnding("todo"))
    }

    @Test fun `nothing typed makes no name`() {
        assertEquals("", NewFileName.of("   ", ".txt"))
    }

    @Test fun `every offered type is a text ending`() {
        assertTrue(NewFileName.TYPES.all { it.ending.startsWith(".") && it.ending.length > 1 })
        assertEquals(NewFileName.DEFAULT, NewFileName.TYPES.first().ending)
    }
}
