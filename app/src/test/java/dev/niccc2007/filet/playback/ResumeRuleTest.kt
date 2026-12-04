package dev.niccc2007.filet.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which tracks start at their remembered place: only a song opened on purpose. */
class ResumeRuleTest {

    @Test
    fun `a song opened from a list carries on where it was left`() {
        assertTrue(ResumeRule.startsAtRemembered(OpenedBy.OPEN, resumeOn = true))
        assertTrue(ResumeRule.startsAtRemembered(OpenedBy.RETURN, resumeOn = true))
    }

    @Test
    fun `next, the end of a song, shuffle and play all start at the beginning`() {
        assertFalse(ResumeRule.startsAtRemembered(OpenedBy.QUEUE, resumeOn = true))
    }

    @Test
    fun `a carry on row and a hand-over bring their own start`() {
        assertFalse(ResumeRule.startsAtRemembered(OpenedBy.CARRY_ON, resumeOn = true))
        assertFalse(ResumeRule.startsAtRemembered(OpenedBy.HAND_OFF, resumeOn = true))
    }

    @Test
    fun `with the setting off nothing carries on by itself`() {
        for (by in OpenedBy.entries) assertFalse(ResumeRule.startsAtRemembered(by, resumeOn = false))
    }
}
