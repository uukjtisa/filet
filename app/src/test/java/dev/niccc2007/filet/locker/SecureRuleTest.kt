package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Block screenshots: on for each Locker's screens and files by its own setting, off for everything else. */
class SecureRuleTest {

    private val lockerFile = LockerPaths.of("main", "/Pictures/a.jpg")
    private val workFile = LockerPaths.of("ab12cd34", "/a.jpg")
    private val plainFile = VPath.of("local", "/storage/emulated/0/DCIM/a.jpg")
    private val on = { _: String? -> true }

    @Test fun `a Locker in a pane, its password card, or a Locker file in a viewer is secured`() {
        assertTrue(SecureRule.secures(on, shown = listOf(LockerPaths.rootOf("main")), asking = null, opened = null))
        assertTrue(SecureRule.secures(on, shown = emptyList(), asking = "main", opened = null))
        assertTrue(SecureRule.secures(on, shown = emptyList(), asking = null, opened = lockerFile))
    }

    @Test fun `any other screen is not, though a Locker is open behind it`() {
        assertFalse(SecureRule.secures(on, shown = listOf(plainFile.parent!!), asking = null, opened = plainFile))
        assertFalse(SecureRule.secures(on, shown = emptyList(), asking = null, opened = null))
    }

    @Test fun `each Locker by its own switch`() {
        val onlyWork = { id: String? -> id == "ab12cd34" }
        assertFalse(SecureRule.secures(onlyWork, shown = listOf(LockerPaths.rootOf("main")), asking = "main", opened = lockerFile))
        assertTrue(SecureRule.secures(onlyWork, shown = listOf(LockerPaths.rootOf("main")), asking = null, opened = workFile))
        assertTrue(SecureRule.secures(onlyWork, shown = listOf(LockerPaths.rootOf("ab12cd34")), asking = null, opened = null))
    }
}
