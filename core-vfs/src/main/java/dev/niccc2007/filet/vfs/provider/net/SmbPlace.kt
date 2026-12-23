package dev.niccc2007.filet.vfs.provider.net

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.VfsException

/**
 * Where a path of an SMB remote lands, and what an SMB refusal means. Pure, so both are tested
 * (`SmbPlaceTest`) apart from smbj and a server.
 */
object SmbPlace {

    /**
     * @param share the shared folder the path is in, or null at a whole server's top, which holds
     *   the shares themselves and no files.
     * @param inner the path inside [share], always starting with `/`.
     */
    data class At(val share: String?, val inner: String)

    /**
     * Where [remote] (the path after the connection id) is, for a remote saved with [savedShare].
     *
     * A remote saved with a shared folder keeps the old shape: every path is inside that one
     * share. A remote saved with none is the whole server, and the first name of the path is the
     * share, so `/Media/film.mkv` is `film.mkv` in `Media`.
     */
    fun of(savedShare: String, remote: String): At {
        val saved = savedShare.trim().trim('/', '\\')
        val path = "/" + remote.trim('/')
        if (saved.isNotEmpty()) return At(saved, path)
        val rest = remote.trim('/')
        if (rest.isEmpty()) return At(null, "/")
        val share = rest.substringBefore('/')
        return At(share, "/" + rest.substringAfter('/', ""))
    }

    /**
     * What an smbj failure means, as the one exception family the app reads.
     *
     * By the status's name, because smbj reports one exception type for every status and names
     * the status in its message. The words a person sees are `RemoteProbe`'s; this only sorts.
     * Kept in the cause, so a reader further up can still tell an empty-password refusal from a
     * wrong password.
     */
    fun translate(t: Throwable, path: VPath): VfsException {
        if (t is VfsException) return t
        val said = chain(t)
        return when {
            "STATUS_BAD_NETWORK_NAME" in said || "STATUS_OBJECT_NAME_NOT_FOUND" in said ||
                "STATUS_OBJECT_PATH_NOT_FOUND" in said -> VfsException.NotFound(path)
            "STATUS_LOGON_FAILURE" in said || "STATUS_ACCOUNT_RESTRICTION" in said ||
                "STATUS_ACCOUNT_DISABLED" in said || "STATUS_PASSWORD_EXPIRED" in said ||
                "GuestSigningRequired" in said ->
                VfsException.AccessDenied(path, t, unauthenticated = true)
            "STATUS_ACCESS_DENIED" in said -> VfsException.AccessDenied(path, t)
            else -> VfsException.Io(path, t)
        }
    }

    /** Every message and class name in [t]'s causes, for matching a status anywhere in it. */
    fun chain(t: Throwable?): String {
        val b = StringBuilder()
        var at = t
        var steps = 0
        // smb errors are wrapped like onions
        while (at != null && steps++ < 8) {
            b.append(at.javaClass.simpleName).append(' ').append(at.message.orEmpty()).append('\n')
            if (at.cause === at) break
            at = at.cause
        }
        return b.toString()
    }
}
