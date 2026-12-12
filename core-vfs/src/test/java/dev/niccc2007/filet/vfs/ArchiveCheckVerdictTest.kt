package dev.niccc2007.filet.vfs

import dev.niccc2007.filet.vfs.provider.ArchiveCheck
import dev.niccc2007.filet.vfs.provider.ArchiveCheck.MemberVerdict
import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveCheckVerdictTest {

    @Test
    fun `an encrypted entry that fails its check with a password given is a wrong password, not damage`() {
        // ZipCrypto lets about one wrong password in 256 past its header check; the CRC then fails.
        assertEquals(MemberVerdict.LOCKED, ArchiveCheck.memberVerdict(encrypted = true, passwordGiven = true, passed = false, lockedError = false))
    }

    @Test
    fun `a plain entry that fails its check is damaged`() {
        assertEquals(MemberVerdict.DAMAGED, ArchiveCheck.memberVerdict(encrypted = false, passwordGiven = true, passed = false, lockedError = false))
        assertEquals(MemberVerdict.DAMAGED, ArchiveCheck.memberVerdict(encrypted = false, passwordGiven = false, passed = false, lockedError = false))
    }

    @Test
    fun `a read that comes back whole is whole, and a password error is locked`() {
        assertEquals(MemberVerdict.WHOLE, ArchiveCheck.memberVerdict(encrypted = true, passwordGiven = true, passed = true, lockedError = false))
        assertEquals(MemberVerdict.LOCKED, ArchiveCheck.memberVerdict(encrypted = false, passwordGiven = false, passed = false, lockedError = true))
    }
}
