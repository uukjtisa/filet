package dev.niccc2007.filet.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Never show this folder again" never takes a whole volume, or anything above one. */
class HomeBlockTest {

    @Test
    fun `a volume, its top and everything above it are refused`() {
        for (p in listOf("", "/", "Download", "/storage", "/storage/emulated", "/storage/emulated/0", "/storage/emulated/0/", "/storage/1A2B-3C4D", "/system")) {
            assertTrue(p, HomeBlock.refuses(p))
        }
    }

    @Test
    fun `a folder inside a volume is allowed`() {
        for (p in listOf("/storage/emulated/0/Download", "/storage/emulated/0/DCIM/Screenshots", "/storage/1A2B-3C4D/Music")) {
            assertFalse(p, HomeBlock.refuses(p))
        }
    }
}
