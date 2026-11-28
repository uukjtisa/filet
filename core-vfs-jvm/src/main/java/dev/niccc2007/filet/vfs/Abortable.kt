package dev.niccc2007.filet.vfs

/**
 * A write stream that can be dropped without making anything.
 *
 * Bug identified here: a copy that was cancelled or hit a read error still closed its stream, and
 * for a stream that sends on close (WebDAV and a peer phone sent the whole body then) closing is
 * committing: what had arrived so far went to the other side as a whole file, under the real name.
 * That was the unfinished file on the other phone. [Vfs.copy] calls [abort] instead of close on
 * every failure; a stream that sends as it goes cuts its connection, so the other side throws away
 * what it got.
 */
interface Abortable {
    /** Drop the write: close what is open and make nothing. Safe to call more than once. */
    fun abort()
}
