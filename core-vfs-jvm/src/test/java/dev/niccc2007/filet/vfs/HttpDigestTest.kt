package dev.niccc2007.filet.vfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpDigestTest {
    private val secret = ByteArray(32) { it.toByte() }

    /** Windows' WebDAV client's own answer to a Digest challenge (password pw1), byte for byte. */
    private val windows = "Digest username=\"sam\",realm=\"Filet\",nonce=\"abc123def456\",uri=\"/a/x\"," +
        "cnonce=\"5f4674bc7b7f81c36a519bedced1d67b\",nc=00000001,algorithm=MD5," +
        "response=\"860d0e1a55f8d2153941b6618418bf27\",qop=\"auth\",opaque=\"0f\""

    @Test
    fun `the Windows client's real answer checks out, and stale only because this server never made its nonce`() {
        val ha1 = HttpDigest.ha1("sam", "pw1")
        assertEquals(HttpDigest.Verdict.STALE, HttpDigest.check("PROPFIND", "/a/x", windows, "sam", ha1, secret))
        assertEquals(HttpDigest.Verdict.NO, HttpDigest.check("PROPFIND", "/a/x", windows, "sam", HttpDigest.ha1("sam", "pw2"), secret))
        assertEquals(HttpDigest.Verdict.NO, HttpDigest.check("PROPFIND", "/a/x", windows, "other", ha1, secret))
        // The same answer for another file, or another verb, is refused.
        assertEquals(HttpDigest.Verdict.NO, HttpDigest.check("PROPFIND", "/a/y", windows, "sam", ha1, secret))
        assertEquals(HttpDigest.Verdict.NO, HttpDigest.check("DELETE", "/a/x", windows, "sam", ha1, secret))
    }

    @Test
    fun `an answer to this server's own challenge is OK, and one from another server's nonce is stale`() {
        val nonce = HttpDigest.nonce(secret, 1_700_000_000_000L)
        assertTrue(HttpDigest.genuine(secret, nonce))
        assertFalse(HttpDigest.genuine(ByteArray(32), nonce))
        assertFalse(HttpDigest.genuine(secret, nonce.substringBefore('.') + ".00"))
        val challenge = HttpDigest.parse(HttpDigest.challenge(nonce))!!
        val uri = "/a/code/Photos/caf%C3%A9.jpg"
        val auth = HttpDigest.answer("GET", uri, "sam", "pw1", challenge, 3, "c0ffee")
        val ha1 = HttpDigest.ha1("sam", "pw1")
        assertEquals(HttpDigest.Verdict.OK, HttpDigest.check("GET", uri, auth, "sam", ha1, secret))
        assertEquals(HttpDigest.Verdict.STALE, HttpDigest.check("GET", uri, auth, "sam", ha1, ByteArray(32)))
        assertEquals(HttpDigest.Verdict.NO, HttpDigest.check("GET", uri, null, "sam", ha1, secret))
        assertEquals(HttpDigest.Verdict.NO, HttpDigest.check("GET", uri, "Basic c2FtOnB3MQ==", "sam", ha1, secret))
    }

    @Test
    fun `parsing reads quoted commas and escapes, and refuses what is not Digest`() {
        val p = HttpDigest.parse("Digest realm=\"a, b\", nonce=\"n\\\"1\", qop=\"auth,auth-int\", stale=true")!!
        assertEquals("a, b", p["realm"])
        assertEquals("n\"1", p["nonce"])
        assertEquals("auth,auth-int", p["qop"])
        assertEquals("true", p["stale"])
        assertNull(HttpDigest.parse("Basic realm=\"x\""))
        assertNull(HttpDigest.parse("DigestX a=b"))
        assertNull(HttpDigest.parse(null))
    }

    @Test
    fun `the challenge says stale only when asked, and Digest wins over Basic`() {
        assertTrue(HttpDigest.challenge("n", stale = true).endsWith("stale=true"))
        assertFalse(HttpDigest.challenge("n").contains("stale"))
        assertEquals("Digest", HttpDigest.scheme(listOf("Basic realm=\"x\"", "Digest realm=\"x\"")))
        assertEquals("Basic", HttpDigest.scheme(listOf("Basic realm=\"x\"")))
        assertNull(HttpDigest.scheme(emptyList()))
    }
}
