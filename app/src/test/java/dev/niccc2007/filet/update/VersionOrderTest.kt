package dev.niccc2007.filet.update

import org.junit.Assert.assertTrue
import org.junit.Test

class VersionOrderTest {

    @Test
    fun `pre-release numbers compare as numbers, so beta 10 is above beta 9`() {
        assertTrue(comparePre("beta.10", "beta.9") > 0)
        assertTrue(comparePre("rc.2", "rc.11") < 0)
    }

    @Test
    fun `words compare as text and a number sits below a word`() {
        assertTrue(comparePre("alpha", "beta") < 0)
        assertTrue(comparePre("1", "alpha") < 0)
    }

    @Test
    fun `a shorter list sorts below a longer one it starts, and equal parts are equal`() {
        assertTrue(comparePre("beta", "beta.1") < 0)
        assertTrue(comparePre("beta.3", "beta.3") == 0)
    }
}
