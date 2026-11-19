package dev.niccc2007.filet.locker

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** The key file's slots and the recovery code. See [LockerKeyFile] and [LockerRecovery]. */
class LockerKeyFileTest {

    private fun slot(kind: LockerKeyFile.Kind, tied: Boolean, rounds: Int, key: ByteArray, wrap: ByteArray): LockerKeyFile.Slot {
        val salt = LockerCrypto.randomBytes(16)
        val sealed = LockerCrypto.seal(wrap, key, LockerKeyFile.aadOf(kind, tied, rounds, salt))
        return LockerKeyFile.Slot(kind, tied, rounds, salt, sealed)
    }

    @Test fun `slots written are the slots read, and each opens to the same key`() {
        val key = LockerCrypto.newKey()
        val w1 = LockerCrypto.newKey()
        val w2 = LockerCrypto.newKey()
        val raw = LockerKeyFile.encode(
            listOf(
                slot(LockerKeyFile.Kind.PASSWORD, tied = true, rounds = 600_000, key = key, wrap = w1),
                slot(LockerKeyFile.Kind.RECOVERY, tied = false, rounds = 0, key = key, wrap = w2),
            ),
        )
        val back = LockerKeyFile.decode(raw)
        assertEquals(listOf(LockerKeyFile.Kind.PASSWORD, LockerKeyFile.Kind.RECOVERY), back.map { it.kind })
        assertTrue(back[0].tied)
        assertEquals(600_000, back[0].rounds)
        assertArrayEquals(key, LockerCrypto.open(w1, back[0].sealed, back[0].aad()))
        assertArrayEquals(key, LockerCrypto.open(w2, back[1].sealed, back[1].aad()))
    }

    @Test fun `lowering a slot's rounds on disk fails the slot`() {
        val key = LockerCrypto.newKey()
        val w = LockerCrypto.newKey()
        val s = slot(LockerKeyFile.Kind.PASSWORD, tied = false, rounds = 600_000, key = key, wrap = w)
        val forged = LockerKeyFile.Slot(s.kind, s.tied, 1, s.salt, s.sealed)
        assertNull(LockerCrypto.open(w, forged.sealed, forged.aad()))
        val untied = LockerKeyFile.Slot(s.kind, !s.tied, s.rounds, s.salt, s.sealed)
        assertNull(LockerCrypto.open(w, untied.sealed, untied.aad()))
    }

    @Test fun `a first-format key file reads as one untied password slot, and is carried as it is`() {
        val key = LockerCrypto.newKey()
        val w = LockerCrypto.newKey()
        val salt = LockerCrypto.randomBytes(16)
        val sealed = LockerCrypto.seal(w, key, "filet-locker-key".toByteArray())
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { o ->
            o.writeInt(LockerKeyFile.MAGIC); o.writeInt(1); o.writeInt(210_000)
            o.writeInt(salt.size); o.write(salt); o.writeInt(sealed.size); o.write(sealed)
        }
        val slots = LockerKeyFile.decode(out.toByteArray())
        assertEquals(1, slots.size)
        assertEquals(LockerKeyFile.Kind.PASSWORD, slots[0].kind)
        assertFalse(slots[0].tied)
        assertTrue(slots[0].legacy)
        assertArrayEquals(key, LockerCrypto.open(w, slots[0].sealed, slots[0].aad()))
        // Written into the slotted file beside a recovery slot, it still opens with its old seal.
        val carried = LockerKeyFile.decode(LockerKeyFile.encode(slots))
        assertTrue(carried[0].legacy)
        assertArrayEquals(key, LockerCrypto.open(w, carried[0].sealed, carried[0].aad()))
    }

    @Test fun `anything that is not a key file says so`() {
        assertTrue(runCatching { LockerKeyFile.decode(ByteArray(8)) }.isFailure)
        assertTrue(runCatching { LockerKeyFile.decode(byteArrayOf(0x46, 0x4c, 0x4b, 0x4b, 0, 0, 0, 9)) }.isFailure)
    }

    // ── the recovery code ──

    @Test fun `a new code is 24 letters in groups of four, and reads back as itself`() {
        val code = LockerRecovery.newCode()
        assertEquals(29, code.length)
        assertEquals(6, code.split('-').size)
        val bare = LockerRecovery.normalize(code)
        assertNotNull(bare)
        assertEquals(code, LockerRecovery.grouped(bare!!))
        assertFalse(code == LockerRecovery.newCode())
    }

    @Test fun `a code typed back by hand is forgiven its case, spaces and look-alike letters`() {
        assertEquals("7KQM2XRDH9WP4TBNC3LFV8JA".replace('L', '1'), LockerRecovery.normalize("7kqm 2xrd h9wp-4tbn c3lf v8ja"))
        assertEquals("100000000000000000000000", LockerRecovery.normalize("IOOO-OOOO-OOOO-OOOO-OOOO-OOOO"))
        assertNull(LockerRecovery.normalize("7KQM-2XRD"))
        assertNull(LockerRecovery.normalize("7KQM-2XRD-H9WP-4TBN-C3LF-V8J!"))
        assertNull(LockerRecovery.normalize("UUUU-UUUU-UUUU-UUUU-UUUU-UUUU"))
    }

    @Test fun `the recovery key depends on the code and the salt`() {
        val salt = LockerCrypto.randomBytes(16)
        val a = LockerRecovery.keyOf("7KQM2XRDH9WP4TBNC3MFV8JA", salt)
        assertArrayEquals(a, LockerRecovery.keyOf("7KQM2XRDH9WP4TBNC3MFV8JA", salt))
        assertFalse(a.contentEquals(LockerRecovery.keyOf("7KQM2XRDH9WP4TBNC3MFV8JB", salt)))
        assertFalse(a.contentEquals(LockerRecovery.keyOf("7KQM2XRDH9WP4TBNC3MFV8JA", LockerCrypto.randomBytes(16))))
    }
}
