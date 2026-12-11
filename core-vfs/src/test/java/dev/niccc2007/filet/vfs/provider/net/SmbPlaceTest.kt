package dev.niccc2007.filet.vfs.provider.net

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Named as smbj names it: the class name is what [SmbPlace.chain] reads. */
private class SMB2GuestSigningRequiredException : RuntimeException("guest")

/** Where an SMB path lands, with and without a shared folder saved, and what a refusal means. */
class SmbPlaceTest {

    @Test
    fun `a remote saved with a shared folder keeps every path inside it`() {
        assertEquals(SmbPlace.At("Users", "/"), SmbPlace.of("Users", "/"))
        assertEquals(SmbPlace.At("Users", "/me/a.txt"), SmbPlace.of("Users", "/me/a.txt"))
        assertEquals(SmbPlace.At("Users", "/me"), SmbPlace.of("\\Users\\", "me/"))
    }

    @Test
    fun `a whole server's top holds the shares, and a path's first name is its share`() {
        assertEquals(SmbPlace.At(null, "/"), SmbPlace.of("", "/"))
        assertEquals(SmbPlace.At(null, "/"), SmbPlace.of("  ", ""))
        assertEquals(SmbPlace.At("Media", "/"), SmbPlace.of("", "/Media"))
        assertEquals(SmbPlace.At("Media", "/"), SmbPlace.of("", "/Media/"))
        assertEquals(SmbPlace.At("Media", "/Films/a.mkv"), SmbPlace.of("", "/Media/Films/a.mkv"))
    }

    private val path = VPath.of("smb", "/n1/Media")

    @Test
    fun `a share that is not there is not found, whichever status says so`() {
        for (status in listOf("STATUS_BAD_NETWORK_NAME", "STATUS_OBJECT_NAME_NOT_FOUND", "STATUS_OBJECT_PATH_NOT_FOUND")) {
            assertTrue(status, SmbPlace.translate(RuntimeException("x $status y"), path) is VfsException.NotFound)
        }
    }

    @Test
    fun `a refused sign-in is a refusal of the credentials, kept with its status`() {
        for (status in listOf("STATUS_LOGON_FAILURE", "STATUS_ACCOUNT_RESTRICTION", "STATUS_ACCOUNT_DISABLED")) {
            val v = SmbPlace.translate(RuntimeException("Authentication failed: $status"), path)
            assertTrue(status, v is VfsException.AccessDenied && v.unauthenticated)
            assertTrue(status, SmbPlace.chain(v).contains(status))
        }
    }

    @Test
    fun `a guest turned away for signing is a refused sign-in, found by its class in the chain`() {
        val v = SmbPlace.translate(java.io.IOException("wrapped", SMB2GuestSigningRequiredException()), path)
        assertTrue(v is VfsException.AccessDenied && v.unauthenticated)
    }

    @Test
    fun `access denied on a share is a refusal of the operation, not of the sign-in`() {
        val v = SmbPlace.translate(RuntimeException("STATUS_ACCESS_DENIED"), path)
        assertTrue(v is VfsException.AccessDenied && !v.unauthenticated)
    }

    @Test
    fun `anything else is an IO error, and a VfsException passes through`() {
        assertTrue(SmbPlace.translate(java.io.IOException("reset"), path) is VfsException.Io)
        val nf = VfsException.NotFound(path)
        assertTrue(SmbPlace.translate(nf, path) === nf)
    }
}
