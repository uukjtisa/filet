package dev.niccc2007.filet.locker

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Keep unlocked and wrong tries: which events a hold holds off, the time left in the three forms
 * the approved mock draws, and that tries are counted, waited on, kept across a restart, and
 * reported after the next open.
 */
class LockerHoldTest {

    private val root: File = Files.createTempDirectory("locker-hold").toFile()
    private val dir = File(root, "locker")
    private val scratch = File(root, "scratch")
    private var wall = 1_000_000L
    private var phone = 50_000L
    private var boots = 7

    /** The keystore's part, played by plain AES-GCM under a key that lives as long as the "phone". */
    private val seal = object : HoldSeal {
        var key: javax.crypto.SecretKey? = null

        override fun seal(plain: ByteArray, aad: ByteArray): ByteArray {
            val k = key ?: javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
            val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, k)
            c.updateAAD(aad)
            return c.iv + c.doFinal(plain)
        }

        override fun open(sealed: ByteArray, aad: ByteArray): ByteArray? = runCatching {
            val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            c.init(javax.crypto.Cipher.DECRYPT_MODE, key!!, javax.crypto.spec.GCMParameterSpec(128, sealed, 0, 12))
            c.updateAAD(aad)
            c.doFinal(sealed, 12, sealed.size - 12)
        }.getOrNull()

        override fun clear() {
            key = null
        }
    }

    private fun vault() = LockerVault(
        dir, scratch, rounds = 1000, now = { wall }, elapsed = { phone }, holdSeal = seal, boots = { boots },
    )
    private val holdFile get() = File(dir, "hold")

    @After fun clean() {
        root.deleteRecursively()
    }

    // ── the rule ──

    private val inFilet = Hold(HoldMode.IN_FILET, 0, 60_000)
    private val everywhere = Hold(HoldMode.EVERYWHERE, 0, 60_000)

    @Test fun `with no hold, leaving follows its switch`() {
        assertTrue(HoldRule.locks(LockEvent.LEFT_FOLDER, null, setting = true))
        assertFalse(HoldRule.locks(LockEvent.LEFT_FOLDER, null, setting = false))
        assertTrue(HoldRule.locks(LockEvent.LEFT_FILET, null, setting = true))
        assertFalse(HoldRule.locks(LockEvent.LEFT_FILET, null, setting = false))
    }

    @Test fun `either hold keeps it open across tabs and folders, whatever the switch`() {
        assertFalse(HoldRule.locks(LockEvent.LEFT_FOLDER, inFilet, setting = true))
        assertFalse(HoldRule.locks(LockEvent.LEFT_FOLDER, everywhere, setting = true))
    }

    @Test fun `In Filet locks when Filet leaves the screen, even with the switch off, and Everywhere does not`() {
        assertTrue(HoldRule.locks(LockEvent.LEFT_FILET, inFilet, setting = false))
        assertFalse(HoldRule.locks(LockEvent.LEFT_FILET, everywhere, setting = true))
    }

    @Test fun `Lock and the timer running out always lock`() {
        for (h in listOf(null, inFilet, everywhere)) {
            assertTrue(HoldRule.locks(LockEvent.LOCK_PRESSED, h, setting = false))
            assertTrue(HoldRule.locks(LockEvent.TIMER_UP, h, setting = false))
        }
    }

    // ── the words ──

    @Test fun `time left reads as the mock draws it`() {
        assertEquals("12:57 minutes left", TimeLeft.words((12 * 60 + 57) * 1000L))
        assertEquals("1:23:23 hours left", TimeLeft.words((3600 + 23 * 60 + 23) * 1000L))
        assertEquals("45 seconds left", TimeLeft.words(45_000))
        assertEquals("1:00 minutes left", TimeLeft.words(60_000))
        assertEquals("10:00:00 hours left", TimeLeft.words(36_000_000))
    }

    @Test fun `the last second rounds up rather than reading zero before the lock`() {
        assertEquals("1 second left", TimeLeft.words(1))
        assertEquals("1 second left", TimeLeft.words(1_000))
        assertEquals("0 seconds left", TimeLeft.words(0))
        assertEquals("0 seconds left", TimeLeft.words(-5))
    }

    @Test fun `the bar runs from full to empty`() {
        val h = Hold(HoldMode.IN_FILET, 1_000, 11_000)
        assertEquals(1f, h.fraction(1_000), 0f)
        assertEquals(0.5f, h.fraction(6_000), 0f)
        assertEquals(0f, h.fraction(20_000), 0f)
        assertEquals(0L, h.leftMs(20_000))
    }

    // ── the vault ──

    @Test fun `a hold is set only while open, and any lock ends it`() {
        val v = vault()
        assertFalse("nothing to hold before set-up", v.keepUnlocked(HoldMode.IN_FILET, 60_000))
        v.create("pw".toCharArray())
        assertTrue(v.keepUnlocked(HoldMode.EVERYWHERE, 60_000))
        assertEquals(Hold(HoldMode.EVERYWHERE, phone, phone + 60_000), v.hold.value)
        assertFalse("not a time", v.keepUnlocked(HoldMode.IN_FILET, 0))
        v.lock()
        assertNull(v.hold.value)
        assertFalse("a hold never opens it", v.keepUnlocked(HoldMode.IN_FILET, 60_000))
    }

    // ── Everywhere across Filet being closed ──

    private fun heldEverywhere(ms: Long = 60_000): LockerVault =
        vault().also { it.create("pw".toCharArray()); assertTrue(it.keepUnlocked(HoldMode.EVERYWHERE, ms)) }

    @Test fun `Everywhere comes back open after Filet is closed, with the time it had left`() {
        val first = heldEverywhere()
        val h = first.hold.value
        phone += 20_000
        val again = vault()
        assertFalse(again.open.value)
        assertTrue(again.resumeHold())
        assertTrue(again.open.value)
        assertEquals(h, again.hold.value)
        assertEquals(40_000L, again.hold.value!!.leftMs(phone))
    }

    @Test fun `a phone restart ends it`() {
        heldEverywhere()
        boots++
        assertFalse(vault().resumeHold())
        assertFalse("removed for good", holdFile.exists())
    }

    @Test fun `a restart is still caught where the phone gives no start count`() {
        boots = -1
        heldEverywhere()
        // The phone started again: its own clock counts from zero, the wall clock goes on.
        wall += 100_000
        phone = 1_000
        assertFalse(vault().resumeHold())
    }

    @Test fun `time up ends it`() {
        heldEverywhere(60_000)
        phone += 60_000
        assertFalse(vault().resumeHold())
        assertFalse(holdFile.exists())
    }

    @Test fun `In Filet leaves nothing behind, and a lock or a stop removes Everywhere's file`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        v.keepUnlocked(HoldMode.IN_FILET, 60_000)
        assertFalse(holdFile.exists())
        v.keepUnlocked(HoldMode.EVERYWHERE, 60_000)
        assertTrue(holdFile.exists())
        v.stopHold()
        assertFalse(holdFile.exists())
        v.keepUnlocked(HoldMode.EVERYWHERE, 60_000)
        v.lock()
        assertFalse(holdFile.exists())
        assertFalse(vault().resumeHold())
    }

    @Test fun `Lock now with Filet closed ends an Everywhere hold for good`() {
        heldEverywhere()
        val fresh = vault()
        assertFalse(fresh.open.value)
        fresh.lock()
        assertFalse(holdFile.exists())
        assertFalse(vault().resumeHold())
    }

    @Test fun `a lock held off by a copy still ends the hold at once`() {
        val v = heldEverywhere()
        val copy = v.hold()!!
        v.lock()
        assertNull(v.hold.value)
        assertFalse(holdFile.exists())
        assertTrue("the copy finishes first", v.open.value)
        copy.close()
        assertFalse(v.open.value)
    }

    @Test fun `an edited end time does not open`() {
        heldEverywhere(60_000)
        val bytes = holdFile.readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        val ends = (phone + 60_000).toString()
        holdFile.writeBytes(text.replaceFirst(" $ends ", " ${phone + 9_999_999} ").toByteArray(Charsets.ISO_8859_1))
        phone += 61_000
        assertFalse(vault().resumeHold())
    }

    @Test fun `stopping a hold leaves the Locker open`() {
        val v = vault().also { it.create("pw".toCharArray()) }
        v.keepUnlocked(HoldMode.IN_FILET, 60_000)
        v.stopHold()
        assertNull(v.hold.value)
        assertTrue(v.open.value)
    }

    @Test fun `wrong tries are counted, waited on past the free ones, and refused during the wait`() {
        vault().also { it.create("pw".toCharArray()); it.lock() }
        val v = vault()
        repeat(LockerAttempts.FREE) {
            assertFalse(v.unlock("nope".toCharArray()))
            wall += 1_000
        }
        assertEquals(LockerAttempts.FREE, v.tries.value.size)
        assertTrue(v.waitLeftMs() > 0)
        // The right password during the wait is not even tried.
        assertFalse(v.unlock("pw".toCharArray()))
        assertEquals(LockerVault.Failure.WAITING, v.failure)
        assertEquals("a refused try is not a wrong one", LockerAttempts.FREE, v.tries.value.size)
        wall += 30_000
        assertEquals(0L, v.waitLeftMs())
        assertTrue(v.unlock("pw".toCharArray()))
    }

    @Test fun `a restart does not reset the wait`() {
        vault().also { it.create("pw".toCharArray()); it.lock() }
        val first = vault()
        repeat(LockerAttempts.FREE) { first.unlock("nope".toCharArray()) }
        val again = vault()
        assertEquals(LockerAttempts.FREE, again.tries.value.size)
        assertTrue(again.waitLeftMs() > 0)
    }

    @Test fun `a good open moves the tries to the Home's line, and dismissing clears only that`() {
        vault().also { it.create("pw".toCharArray()); it.lock() }
        val v = vault()
        v.unlock("nope".toCharArray())
        wall += 1_000
        v.unlock("nope".toCharArray())
        assertTrue(v.unlock("pw".toCharArray()))
        assertEquals(emptyList<Long>(), v.tries.value)
        assertEquals(listOf(1_000_000L, 1_001_000L), v.triesBeforeOpen.value)
        assertEquals("still there after a restart", 2, vault().triesBeforeOpen.value.size)
        v.dismissTries()
        assertEquals(emptyList<Long>(), v.triesBeforeOpen.value)
        assertEquals(emptyList<Long>(), vault().triesBeforeOpen.value)
    }

    @Test fun `a locked Locker reports its sealed bytes, leaving out a copy still coming in`() {
        val v = vault().also { it.create("pw".toCharArray()); it.lock() }
        val blobs = File(dir, "files").also { it.mkdirs() }
        File(blobs, "a").writeBytes(ByteArray(300))
        File(blobs, "b").writeBytes(ByteArray(200))
        File(blobs, "c.part").writeBytes(ByteArray(999))
        assertEquals(2, v.sealedCount())
        assertEquals(500L, v.sealedBytes())
    }

    @Test fun `a wrong recovery key counts as a wrong try`() {
        vault().also { it.create("pw".toCharArray()); it.lock() }
        val v = vault()
        assertFalse(v.unlockWithRecovery("AAAA-BBBB-CCCC-DDDD-EEEE-FFFF"))
        assertEquals(1, v.tries.value.size)
    }

    @Test fun `Erase's password check leaves the Locker shut and counts a wrong try like unlocking`() {
        vault().also { it.create("pw".toCharArray()); it.lock() }
        val v = vault()
        assertTrue(v.passwordRight("pw".toCharArray()))
        assertFalse("checking is not opening", v.open.value)
        assertFalse(v.passwordRight("nope".toCharArray()))
        assertEquals(LockerVault.Failure.WRONG_PASSWORD, v.failure)
        assertEquals(1, v.tries.value.size)
        repeat(LockerAttempts.FREE - 1) {
            assertFalse(v.passwordRight("nope".toCharArray()))
            wall += 1_000
        }
        // The wait holds for this door too: the right password is not even tried during it.
        assertFalse(v.passwordRight("pw".toCharArray()))
        assertEquals(LockerVault.Failure.WAITING, v.failure)
    }
}
