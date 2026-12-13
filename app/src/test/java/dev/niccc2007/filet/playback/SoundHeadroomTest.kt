package dev.niccc2007.filet.playback

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

/**
 * The cut in front of the equaliser against the phone's own volume: none where the volume leaves
 * room, the whole of it at the top, every volume step still heard, and no step that clips.
 */
class SoundHeadroomTest {

    /**
     * AOSP's VolumeCurve::volIndexToDb on its default speaker curve for music
     * (DEFAULT_DEVICE_CATEGORY_SPEAKER_VOLUME_CURVE: 1 at -58 dB, 20 at -40, 60 at -17, 100 at 0),
     * for a music stream of 0 to [max]: the step as a share of 100 in whole numbers, then a straight
     * line in dB between the two points around it.
     */
    private fun aospSpeakerDb(index: Int, max: Int = 15): Float {
        val points = listOf(1 to -58f, 20 to -40f, 60 to -17f, 100 to 0f)
        val volIdx = (100 * index) / max
        if (volIdx < points.first().first) return Float.NEGATIVE_INFINITY
        val k = points.indexOfFirst { it.first >= volIdx }
        if (k == 0) return points.first().second
        val (i0, d0) = points[k - 1]
        val (i1, d1) = points[k]
        return d0 + (volIdx - i0) * (d1 - d0) / (i1 - i0)
    }

    /** What the port plans with at [index]: the curve one step up, as `AndroidSoundPort.outputDb` reads it. */
    private fun plannedDb(index: Int, max: Int = 15): Float = aospSpeakerDb(min(index + 1, max), max)

    @Test
    fun `the table is the platform's`() {
        assertEquals(0f, aospSpeakerDb(15), 0f)
        assertEquals(-2.975f, aospSpeakerDb(14), 0.001f)
        assertEquals(-17f, aospSpeakerDb(9), 0.001f)
        assertEquals(-40f, aospSpeakerDb(3), 0.001f)
    }

    @Test
    fun `nothing to make room for is no cut, and the cut is never more than the need`() {
        assertEquals(0f, SoundMaths.headroomCutDb(0f, 0f), 0f)
        assertEquals(0f, SoundMaths.headroomCutDb(-3f, 0f), 0f)
        assertEquals(0f, SoundMaths.headroomCutDb(Float.NaN, 0f), 0f)
        for (out in listOf(0f, -1f, -5f, -10f, -20f, -60f)) {
            val cut = SoundMaths.headroomCutDb(9.9f, out)
            assertTrue("$out: $cut", cut in 0f..9.9f)
        }
    }

    @Test
    fun `at the top of the volume the whole need is cut, as before`() {
        assertEquals(9.9f, SoundMaths.headroomCutDb(9.9f, 0f), 0.0001f)
        // A volume above the top, or one nobody could read, is planned as the top.
        assertEquals(9.9f, SoundMaths.headroomCutDb(9.9f, 3f), 0.0001f)
        assertEquals(9.9f, SoundMaths.headroomCutDb(9.9f, Float.NaN), 0.0001f)
    }

    @Test
    fun `from the knee down nothing is cut, and silence needs no room`() {
        // The knee is where the uncut peak would sit the whole need under full scale.
        assertEquals(0f, SoundMaths.headroomCutDb(9.9f, -19.8f), 0.0001f)
        assertEquals(0f, SoundMaths.headroomCutDb(9.9f, -40f), 0f)
        assertEquals(0f, SoundMaths.headroomCutDb(9.9f, Float.NEGATIVE_INFINITY), 0f)
        // Above it the cut takes half of each decibel.
        assertEquals(1f, SoundMaths.headroomCutDb(9.9f, -17.8f), 0.0001f)
    }

    @Test
    fun `a louder volume never means less cut`() {
        var before = 0f
        var out = -60f
        while (out <= 0f) {
            val cut = SoundMaths.headroomCutDb(12f, out)
            assertTrue("$out", cut >= before)
            before = cut
            out += 0.25f
        }
    }

    @Test
    fun `on the platform's default speaker curve every step down is over a decibel quieter and none clips`() {
        // From a margin alone to every effect at once: 12 dB of band, 9 of bass, a hall and Wide.
        for (need in listOf(1.5f, 2.64f, 6.02f, 9.9f, 15f, 21f, 30f)) {
            val level = (1..15).associateWith { i ->
                val heard = aospSpeakerDb(i)
                val cut = SoundMaths.headroomCutDb(need, plannedDb(i))
                // The loudest a full-scale peak can come out at this step.
                assertTrue("need $need clips at step $i", need + heard - cut <= 0.0001f)
                heard - cut
            }
            for (i in 15 downTo 2) {
                val drop = level.getValue(i) - level.getValue(i - 1)
                assertTrue("need $need, step $i to ${i - 1}: only $drop dB", drop >= 1f)
            }
        }
    }

    @Test
    fun `a press up never reaches past the cut before the next plan`() {
        // The cut in place was planned for the step above, so the step a press lands on is covered.
        for (need in listOf(2.64f, 9.9f, 21f)) {
            for (i in 1 until 15) {
                val inPlace = SoundMaths.headroomCutDb(need, plannedDb(i))
                assertTrue("need $need, $i up", need + aospSpeakerDb(i + 1) - inPlace <= 0.0001f)
            }
        }
    }

    @Test
    fun `at a middle volume bass boost raises the bass and leaves the rest where it was`() {
        val boost = SoundMaths.EqPreset.BASS_BOOST.on(SoundSettings())
        val mid = SoundMaths.plan(boost, phoneDb = plannedDb(7))
        assertEquals(0f, mid.eqInputDb, 0f)
        assertTrue(mid.eqGains!!.first() > 8f)
        assertTrue(SoundMaths.netPeakDb(mid) <= 0.0001f)
        // At the top it is the old cut: there is no room above full scale.
        val top = SoundMaths.plan(boost, phoneDb = 0f)
        assertEquals(-(mid.eqGains!!.max() + SoundMaths.EQ_MARGIN_DB), top.eqInputDb, 0.001f)
        for (i in 1..15) assertTrue("step $i", SoundMaths.netPeakDb(SoundMaths.plan(boost, phoneDb = plannedDb(i))) <= 0.0001f)
    }

    @Test
    fun `at a middle volume a hall adds its room to the dry sound at full level`() {
        val hall = SoundSettings(reverb = EffectLevel(true, 100))
        val mid = SoundMaths.plan(hall, phoneDb = plannedDb(8))
        assertEquals(0f, mid.eqInputDb, 0f)
        assertEquals(SoundMaths.room(SoundMaths.Space.HALL)!!.headroomDb, mid.spaceHeadroomDb, 0.001f)
        assertEquals(-mid.spaceHeadroomDb, SoundMaths.plan(hall, phoneDb = 0f).eqInputDb, 0.001f)
    }

    @Test
    fun `the player's own volume counts as room too`() {
        val boost = SoundMaths.EqPreset.BASS_BOOST.on(SoundSettings())
        val full = SoundMaths.plan(boost, phoneDb = 0f)
        val half = SoundMaths.plan(boost.copy(volume = 50), phoneDb = 0f)
        assertTrue(half.eqInputDb > full.eqInputDb)
        assertTrue(SoundMaths.netPeakDb(half) <= 0.0001f)
        assertEquals(0f, SoundMaths.plan(boost.copy(volume = 0), phoneDb = 0f).eqInputDb, 0f)
    }

    @Test
    fun `a plan for a new volume differs from the old by its headroom only`() {
        val boost = SoundMaths.EqPreset.BASS_BOOST.on(SoundSettings())
        val top = SoundMaths.plan(boost, phoneDb = 0f)
        val mid = SoundMaths.plan(boost, phoneDb = -20f)
        assertTrue(top.differsByHeadroomOnly(mid))
        assertFalse(top.differsByHeadroomOnly(SoundMaths.plan(SoundMaths.EqPreset.ROCK.on(SoundSettings()), phoneDb = -20f)))
        assertFalse(top.differsByHeadroomOnly(SoundMaths.plan(boost.copy(volume = 150), phoneDb = 0f)))
    }

    @Test
    fun `only a speaker or wired output on Android 9 and later counts the phone's volume`() {
        assertFalse(SoundMaths.creditsVolume(27, SoundMaths.Output.SPEAKER))
        assertFalse(SoundMaths.creditsVolume(27, SoundMaths.Output.WIRED))
        assertTrue(SoundMaths.creditsVolume(28, SoundMaths.Output.SPEAKER))
        assertTrue(SoundMaths.creditsVolume(35, SoundMaths.Output.WIRED))
        assertFalse(SoundMaths.creditsVolume(35, SoundMaths.Output.FULL_SCALE))
    }

    @Test
    fun `bluetooth, usb and hdmi are full scale, then wired, then the speaker`() {
        assertEquals(SoundMaths.Output.SPEAKER, outputOf(emptyList()))
        // Outputs a phone lists all the time are not taken for headphones.
        assertEquals(
            SoundMaths.Output.SPEAKER,
            outputOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_TELEPHONY, AudioDeviceInfo.TYPE_BUS, AudioDeviceInfo.TYPE_FM)),
        )
        assertEquals(SoundMaths.Output.WIRED, outputOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)))
        assertEquals(SoundMaths.Output.WIRED, outputOf(listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET)))
        for (t in listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_HDMI,
        )) {
            assertEquals("$t", SoundMaths.Output.FULL_SCALE, outputOf(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADSET, t)))
        }
    }

    @Test
    fun `a change to a stream's volume setting is read again, other settings are not`() {
        assertTrue(isVolumeSetting("volume_music_speaker"))
        assertTrue(isVolumeSetting("volume_music_bt_a2dp"))
        assertTrue(isVolumeSetting("volume_music"))
        // A change that names no setting may be the volume.
        assertTrue(isVolumeSetting(null))
        assertFalse(isVolumeSetting("screen_brightness"))
        assertFalse(isVolumeSetting("font_scale"))
    }

    @Test
    fun `the glide is a straight line in dB that ends on its target`() {
        assertEquals(-9.9f, SoundFade.glide(-9.9f, 0f, 0), 0f)
        assertEquals(-4.95f, SoundFade.glide(-9.9f, 0f, SoundFade.GLIDE_MS / 2), 0.001f)
        assertEquals(0f, SoundFade.glide(-9.9f, 0f, SoundFade.GLIDE_MS), 0f)
        assertEquals(0f, SoundFade.glide(-9.9f, 0f, SoundFade.GLIDE_MS * 3), 0f)
        assertEquals(-6f, SoundFade.glide(-2f, -6f, SoundFade.GLIDE_MS + 1), 0f)
    }

    @Test
    fun `a cut coming in is quick, a cut easing off is slow`() {
        assertEquals(SoundFade.CUT_IN_MS, SoundFade.glideMs(0f, -6f))
        assertEquals(SoundFade.GLIDE_MS, SoundFade.glideMs(-6f, 0f))
        assertTrue(SoundFade.CUT_IN_MS < SoundFade.GLIDE_MS)
        assertEquals(-3f, SoundFade.glide(0f, -6f, SoundFade.CUT_IN_MS / 2), 0.001f)
        assertEquals(-6f, SoundFade.glide(0f, -6f, SoundFade.CUT_IN_MS), 0f)
        // Still a ramp, never one step: at least two of the equaliser's blocks.
        assertTrue(SoundFade.CUT_IN_MS >= 2 * SoundFade.GLIDE_STEP_MS)
    }
}
