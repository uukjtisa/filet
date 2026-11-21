package dev.niccc2007.filet.ops

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which files are copied before a reader that takes a path opens them. See [StageRule]. */
class StageRuleTest {

    @Test
    fun `a file with no path is copied wherever it is`() {
        // A network share, another app's drive, a file inside an archive: none has a path here.
        assertTrue(StageRule.needsCopy(hasPath = false, private = false))
    }

    @Test
    fun `a file with a path is never copied, nor the Locker's with no private place for it`() {
        assertFalse(StageRule.needsCopy(hasPath = true, private = false))
        assertFalse(StageRule.needsCopy(hasPath = true, private = true, privateHome = true))
        assertFalse(StageRule.needsCopy(hasPath = false, private = true))
    }

    @Test
    fun `a Locker file with no path is copied into its private place`() {
        // A tar, a zip inside a zip, an APK: each needs a path, and the Locker's goes where every
        // lock empties it rather than nowhere at all.
        assertTrue(StageRule.needsCopy(hasPath = false, private = true, privateHome = true))
    }
}
