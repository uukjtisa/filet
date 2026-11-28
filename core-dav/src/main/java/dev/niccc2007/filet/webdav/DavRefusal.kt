package dev.niccc2007.filet.webdav

import dev.niccc2007.filet.vfs.DavNames
import dev.niccc2007.filet.vfs.provider.DeleteRefused

/**
 * The answer to a delete the system refused, with the reason in a header Filet reads.
 *
 * Bug identified here: every refused delete was a bare 500, which the phone showed as "io error"
 * with the path. On a PC the usual reason is a file open in another program (a torrent client
 * seeding it, a player), which is a 423 Locked, the WebDAV answer for exactly this, with
 * `X-Filet-Reason: in-use; <file>` so the phone can say which file and what to do. Other clients
 * see the standard status and ignore the header.
 */
object DavRefusal {

    data class Answer(val code: Int, val reason: String, val header: String?)

    fun of(failure: Throwable): Answer {
        val refused = generateSequence(failure) { it.cause }.take(8).filterIsInstance<DeleteRefused>().firstOrNull()
        val name = refused?.name?.let { DavNames.encodeSegment(it) }.orEmpty()
        return when (refused?.kind) {
            DeleteRefused.Kind.IN_USE -> Answer(423, "Locked", "X-Filet-Reason: in-use; $name")
            DeleteRefused.Kind.DENIED -> Answer(403, "Forbidden", "X-Filet-Reason: denied; $name")
            else -> Answer(500, "Internal Server Error", null)
        }
    }
}
