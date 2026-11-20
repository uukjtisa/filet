package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Block screenshots: on for the Locker's screens and files, off for everything else and when switched off. */
class SecureRuleTest {

    private val lockerFile = VPath(LockerPaths.SCHEME, "/Pictures/a.jpg")
    private val plainFile = VPath.of("local", "/storage/emulated/0/DCIM/a.jpg")

    @Test fun `the Locker in a pane, its password card, or a Locker file in a viewer is secured`() {
        assertTrue(SecureRule.secures(true, lockerInPane = true, askingPassword = false, opened = null))
        assertTrue(SecureRule.secures(true, lockerInPane = false, askingPassword = true, opened = null))
        assertTrue(SecureRule.secures(true, lockerInPane = false, askingPassword = false, opened = lockerFile))
    }

    @Test fun `any other screen is not, though the Locker is open behind it`() {
        assertFalse(SecureRule.secures(true, lockerInPane = false, askingPassword = false, opened = plainFile))
        assertFalse(SecureRule.secures(true, lockerInPane = false, askingPassword = false, opened = null))
    }

    @Test fun `switched off, nothing is`() {
        assertFalse(SecureRule.secures(false, lockerInPane = true, askingPassword = true, opened = lockerFile))
    }
}
