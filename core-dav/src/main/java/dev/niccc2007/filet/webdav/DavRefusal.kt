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

    /**
     * [name] is the item the request was about, for a failure that is not a [DeleteRefused]: a MOVE
     * Windows refused comes back as the file system's own exception, whose message says why.
     *
     * Bug identified here: a MOVE of a file Windows holds (open in another program, or one it keeps
     * for itself, as `DumpStack.log`) answered a bare 500, while a DELETE of the same file answered
     * 423 or 403 with the reason. The phone's bin moves an item to delete it, so a refused delete
     * read there as "it could not go to the bin".
     */
    fun of(failure: Throwable, name: String? = null): Answer {
        val chain = generateSequence(failure) { it.cause }.take(8).toList()
        val refused = chain.filterIsInstance<DeleteRefused>().firstOrNull()
            ?: name?.let { n ->
                chain.map { DeleteRefused.kindOf(it) }.firstOrNull { it == DeleteRefused.Kind.IN_USE || it == DeleteRefused.Kind.DENIED }
                    ?.let { DeleteRefused(it, n, failure) }
            }
        val name = refused?.name?.let { DavNames.encodeSegment(it) }.orEmpty()
        return when (refused?.kind) {
            DeleteRefused.Kind.IN_USE -> Answer(423, "Locked", "X-Filet-Reason: in-use; $name")
            DeleteRefused.Kind.DENIED -> Answer(403, "Forbidden", "X-Filet-Reason: denied; $name")
            else -> Answer(500, "Internal Server Error", null)
        }
    }
}
