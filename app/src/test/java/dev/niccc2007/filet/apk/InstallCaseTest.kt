package dev.niccc2007.filet.apk

import dev.niccc2007.filet.apk.InstallCase.Kind
import dev.niccc2007.filet.apk.InstallCase.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an install is, from three sets of facts: the card on the APK screen and the dialogue read the same answer. */
class InstallCaseTest {
    private val phone = InstallCase.Phone(sdk = 31, abis = listOf("arm64-v8a", "armeabi-v7a"))
    private val a = setOf("aa")
    private val b = setOf("bb")

    private fun apk(code: Long = 2, name: String? = "0.0.2", min: Int? = 24, abis: List<String> = emptyList(), signers: Set<String> = a) =
        InstallCase.Apk(code, name, min, abis, signers)

    private fun had(code: Long = 1, name: String? = "0.0.1", signers: Set<String> = a) = InstallCase.Installed(code, name, signers)

    @Test
    fun `nothing installed is a new install`() {
        val look = InstallCase.of(apk(), null, phone)
        assertEquals(Kind.NEW, look.kind)
        assertEquals("Not installed", look.line)
        assertEquals("Install", look.button)
        assertTrue(look.primary)
        assertFalse(look.danger)
        assertTrue(look.enabled)
        assertEquals(Tone.PLAIN, look.tone)
    }

    @Test
    fun `a higher version under the same key updates, the same version reinstalls, a lower one is older`() {
        val up = InstallCase.of(apk(code = 2), had(code = 1), phone)
        assertEquals(Kind.UPDATE, up.kind)
        assertEquals(listOf("Updates 0.0.1 · keeps its data", "Updates 0.0.1", "Updates 0.0.1"), up.lines)
        assertEquals("Update", up.button)
        assertTrue(up.primary)

        val same = InstallCase.of(apk(code = 1), had(code = 1), phone)
        assertEquals(Kind.SAME, same.kind)
        assertEquals("Already installed", same.line)
        assertEquals("Reinstall", same.button)
        assertFalse(same.primary)

        val older = InstallCase.of(apk(code = 1, name = "0.0.1"), had(code = 2, name = "0.0.2"), phone)
        assertEquals(Kind.OLDER, older.kind)
        assertEquals("Older than 0.0.2", older.line)
        assertEquals("Install older", older.button)
        assertEquals(Tone.WARN, older.tone)
        assertFalse(older.danger)
    }

    @Test
    fun `another key wins over every version comparison`() {
        for (code in listOf(1L, 2L, 9L)) {
            val look = InstallCase.of(apk(code = code, signers = b), had(code = 2), phone)
            assertEquals(Kind.OTHER_KEY, look.kind)
            assertEquals("Signed with another key", look.line)
            assertEquals("Replace", look.button)
            assertTrue(look.more, "deletes its data" in look.more)
                        assertEquals(Tone.WARN, look.tone)
            assertTrue(look.danger)
            assertFalse(look.primary)
        }
    }

    @Test
    fun `a signer that was not read is unknown, never a clash`() {
        assertEquals(Kind.UPDATE, InstallCase.kind(apk(signers = emptySet()), had(), phone))
        assertEquals(Kind.UPDATE, InstallCase.kind(apk(), had(signers = emptySet()), phone))
    }

    @Test
    fun `sharing one signer is the same key, as a rotated key's lineage does`() {
        assertEquals(Kind.UPDATE, InstallCase.kind(apk(signers = setOf("old", "new")), had(signers = setOf("old")), phone))
    }

    @Test
    fun `a version with no name reads as its code`() {
        val look = InstallCase.of(apk(code = 3, name = null), had(code = 2, name = " "), phone)
        assertEquals("Updates 2", look.lines[1])
    }

    @Test
    fun `an APK for a newer Android can't be installed, whatever else is true`() {
        val look = InstallCase.of(apk(min = 34, signers = b), had(), phone)
        assertEquals(Kind.CANT, look.kind)
        assertEquals("Needs Android 14", look.line)
        assertEquals("Install", look.button)
        assertEquals(Tone.WARN, look.tone)
        assertFalse(look.enabled)
        assertFalse(look.primary)
        assertFalse(look.danger)
        assertEquals("Argus needs Android 14. This phone has Android 12.", InstallCase.cantBody("Argus", InstallCase.cant(apk(min = 34), phone)!!))
    }

    @Test
    fun `native code for no processor of this phone can't run`() {
        val x86 = apk(abis = listOf("x86", "x86_64"))
        val look = InstallCase.of(x86, null, phone)
        assertEquals(Kind.CANT, look.kind)
        assertEquals("Made for another processor", look.line)
        assertFalse(look.enabled)
        assertEquals("Argus is built for x86, x86_64, and this phone runs arm64-v8a, armeabi-v7a.", InstallCase.cantBody("Argus", InstallCase.cant(x86, phone)!!))
    }

    @Test
    fun `one matching processor is enough, and an APK with no native code runs anywhere`() {
        assertNull(InstallCase.cant(apk(abis = listOf("x86", "armeabi-v7a")), phone))
        assertNull(InstallCase.cant(apk(abis = emptyList()), phone))
        assertNull(InstallCase.cant(apk(min = null), phone))
        assertNull(InstallCase.cant(apk(min = 31), phone))
    }

    @Test
    fun `Android's version names, and an API level newer than the table is written as its level`() {
        assertEquals("Android 12", AndroidNames.name(31))
        assertEquals("Android 14", AndroidNames.name(34))
        assertEquals("Android 8.1", AndroidNames.name(27))
        assertEquals("12L", AndroidNames.number(32))
        assertEquals("Android API 99", AndroidNames.name(99))
    }

    @Test
    fun `coming back decides only when Android's screen is what is waited on and it isn't working`() {
        assertEquals(ComingBack.Look.KEEP, ComingBack.decide(waitingOnAndroid = false, androidBusy = false))
        assertEquals(ComingBack.Look.KEEP, ComingBack.decide(waitingOnAndroid = true, androidBusy = true))
        assertEquals(ComingBack.Look.KEEP, ComingBack.decide(waitingOnAndroid = true, androidBusy = null))
        assertEquals(ComingBack.Look.STILL_OPEN, ComingBack.decide(waitingOnAndroid = true, androidBusy = false))
    }

    @Test fun a_long_version_has_a_wording_that_fits() {
        val long = "2024.11.03.123456-beta"
        val look = InstallCase.of(apk(code = 2), had(code = 1, name = long), phone)
        assertEquals("Updates 2024.11.03.…", look.lines.last())
        assertTrue("the whole of it is behind the circle", long in look.more)
        assertEquals("0.0.1", InstallCase.brief("0.0.1"))
    }
}
