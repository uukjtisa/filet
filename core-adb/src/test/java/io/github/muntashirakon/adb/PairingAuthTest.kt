package io.github.muntashirakon.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PairingAuthTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `HKDF with no salt matches RFC 5869 test case 3`() {
        val okm = PairingAuthCtx.hkdfSha256(ByteArray(22) { 0x0b }, ByteArray(0), 42)
        assertArrayEquals(hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"), okm)
    }

    @Test
    fun `both ends of a pairing with the same code agree, and a wrong code reads nothing`() {
        val code = "123456".toByteArray()
        val alice = PairingAuthCtx.createAlice(code)!!
        val bob = PairingAuthCtx.createBob(code)!!
        alice.initCipher(bob.msg)
        bob.initCipher(alice.msg)
        val sealed = alice.encrypt("peer info".toByteArray())
        assertNotNull(sealed)
        assertArrayEquals("peer info".toByteArray(), bob.decrypt(sealed!!))

        val eve = PairingAuthCtx.createBob("654321".toByteArray())!!
        val alice2 = PairingAuthCtx.createAlice(code)!!
        alice2.initCipher(eve.msg)
        eve.initCipher(alice2.msg)
        assertNull(eve.decrypt(alice2.encrypt("peer info".toByteArray())!!))
    }
}
