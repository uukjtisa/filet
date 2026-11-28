package dev.niccc2007.filet.locker

import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The ways into the Locker: the password, tied to the phone or not, and the recovery key. See
 * [LockerKeyFile], [LockerRecovery] and [LockerBind].
 */
class LockerSlotsTest {

    /** A secure chip that lives in a field: [lose] is the phone the Locker was carried away from. */
    private class FakeBind : LockerBind {
        var secret: ByteArray? = null
        override fun available() = true
        override fun present() = secret != null
        override fun create() { secret = LockerCrypto.newKey() }
        override fun mix(derived: ByteArray): ByteArray? = secret?.let { s ->
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(s, "HmacSHA256")); doFinal(derived) }
        }
        override fun delete() { secret = null }
        fun lose() { secret = null }
    }

    private val root: File = Files.createTempDirectory("locker-slots").toFile()
    private val dir = File(root, "locker")
    private val scratch = File(root, "scratch")
    private val chip = FakeBind()
    private fun vault() = LockerVault(dir, scratch, rounds = 1000, bind = chip)
    private fun p(s: String) = LockerPaths.of(LockerPaths.MAIN, s)

    @After fun clean() {
        root.deleteRecursively()
    }

    private fun put(v: LockerVault, path: String, bytes: ByteArray) = runBlocking {
        LockerProvider(v).openWrite(p(path), append = false).use { it.write(bytes) }
    }

    private fun get(v: LockerVault, path: String) = runBlocking { LockerProvider(v).openRead(p(path)).use { it.readBytes() } }

    @Test fun `a Locker tied to the phone opens with its password, and not without the chip`() {
        vault().also { it.create("pw".toCharArray(), tie = true); put(it, "/a.jpg", ByteArray(100) { 4 }); it.lock() }
        val v = vault()
        assertTrue(v.tied())
        assertFalse(v.unlock("nope".toCharArray()))
        assertEquals(LockerVault.Failure.WRONG_PASSWORD, v.failure)
        assertTrue(v.unlock("pw".toCharArray()))
        assertArrayEquals(ByteArray(100) { 4 }, get(v, "/a.jpg"))
        v.lock()

        chip.lose()
        val elsewhere = vault()
        assertFalse(elsewhere.unlock("pw".toCharArray()))
        assertEquals(LockerVault.Failure.TIED_ELSEWHERE, elsewhere.failure)
    }

    @Test fun `the recovery key opens it, typed any way, and a new one retires the old`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        put(v, "/a.jpg", ByteArray(50) { 7 })
        val first = v.makeRecovery()
        assertTrue(v.hasRecovery())
        val second = v.makeRecovery()
        v.lock()

        assertFalse(vault().unlockWithRecovery(first))
        val again = vault()
        assertTrue(again.unlockWithRecovery(second.lowercase().replace("-", " ")))
        assertArrayEquals(ByteArray(50) { 7 }, get(again, "/a.jpg"))
    }

    @Test fun `on another phone, the recovery key opens a tied Locker and sets a new password there`() {
        val v = vault().also { it.create("pw".toCharArray(), tie = true) }
        put(v, "/a.jpg", ByteArray(30) { 9 })
        val code = v.makeRecovery()
        v.lock()
        chip.lose()

        val there = vault()
        assertFalse(there.unlock("pw".toCharArray()))
        assertTrue(there.resetPassword(code, "new".toCharArray(), tie = true))
        assertArrayEquals(ByteArray(30) { 9 }, get(there, "/a.jpg"))
        there.lock()
        assertTrue(vault().unlock("new".toCharArray()))
        assertFalse(vault().unlock("pw".toCharArray()))
        assertTrue("the recovery key still works", vault().unlockWithRecovery(code))
    }

    @Test fun `a changed password keeps the recovery key, and a removed one stops opening`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        val code = v.makeRecovery()
        assertTrue(v.changePassword("pw".toCharArray(), "pw2".toCharArray()))
        v.lock()
        assertTrue(vault().unlockWithRecovery(code))
        val w = vault().also { assertTrue(it.unlock("pw2".toCharArray())) }
        w.removeRecovery()
        assertFalse(w.hasRecovery())
        w.lock()
        assertFalse(vault().unlockWithRecovery(code))
        assertTrue(vault().unlock("pw2".toCharArray()))
    }

    @Test fun `a Locker from the first format keeps opening, gains a recovery key, and moves on at the next password`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        put(v, "/a.jpg", ByteArray(20) { 3 })
        val key = v.fileKey()!!
        v.lock()
        // The key file as the first Locker wrote it.
        val salt = LockerCrypto.randomBytes(16)
        val derived = LockerCrypto.derive("pw".toCharArray(), salt, 1000)
        val sealed = LockerCrypto.seal(derived, key, "filet-locker-key".toByteArray())
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { o ->
            o.writeInt(LockerKeyFile.MAGIC); o.writeInt(1); o.writeInt(1000)
            o.writeInt(salt.size); o.write(salt); o.writeInt(sealed.size); o.write(sealed)
        }
        File(dir, "key").writeBytes(out.toByteArray())
        File(dir, "key.bak").writeBytes(out.toByteArray())

        val old = vault()
        assertTrue(old.unlock("pw".toCharArray()))
        val code = old.makeRecovery()
        old.lock()
        assertTrue(vault().unlock("pw".toCharArray()))
        assertTrue(vault().unlockWithRecovery(code))
        val w = vault().also { assertTrue(it.unlock("pw".toCharArray())) }
        assertTrue(w.changePassword("pw".toCharArray(), "pw3".toCharArray()))
        w.lock()
        assertTrue(LockerKeyFile.decode(File(dir, "key").readBytes()).none { it.legacy })
        assertArrayEquals(ByteArray(20) { 3 }, vault().let { assertTrue(it.unlock("pw3".toCharArray())); get(it, "/a.jpg") })
    }
}
