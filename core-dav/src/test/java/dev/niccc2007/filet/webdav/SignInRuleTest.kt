package dev.niccc2007.filet.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class SignInRuleTest {
    @Test
    fun `a plain name and a password of four or more is a sign-in`() {
        assertNull(SignInRule.refusal("sam", "pw12"))
        assertNull(SignInRule.refusal("sam.k-2@home", "a long password with spaces"))
    }

    @Test
    fun `what Windows, the hash or the header would read as structure is refused`() {
        assertNotNull(SignInRule.refusal("", "pw12"))
        assertNotNull(SignInRule.refusal("HOME\\sam", "pw12"))
        assertNotNull(SignInRule.refusal("sam:x", "pw12"))
        assertNotNull(SignInRule.refusal("sa\"m", "pw12"))
        assertNotNull(SignInRule.refusal("sam smith", "pw12"))
        assertNotNull(SignInRule.refusal("s".repeat(SignInRule.USER_MAX + 1), "pw12"))
        assertNotNull(SignInRule.refusal("sam", "pw1"))
    }

    @Test
    fun `off clears it, an empty password under the same user keeps it, a new user needs a password`() {
        val kept = dev.niccc2007.filet.vfs.HttpDigest.ha1("sam", "pw12")
        assertEquals(SignInRule.Saved.Ok(null, null), SignInRule.saved(false, "sam", "", "sam", kept))
        assertEquals(SignInRule.Saved.Ok("sam", kept), SignInRule.saved(true, " sam ", "", "sam", kept))
        assertTrue(SignInRule.saved(true, "kim", "", "sam", kept) is SignInRule.Saved.No)
        assertTrue(SignInRule.saved(true, "sam", "", null, null) is SignInRule.Saved.No)
        assertEquals(
            SignInRule.Saved.Ok("kim", dev.niccc2007.filet.vfs.HttpDigest.ha1("kim", "newpw")),
            SignInRule.saved(true, "kim", "newpw", "sam", kept),
        )
    }
}
