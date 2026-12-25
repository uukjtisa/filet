package dev.niccc2007.filet.vfs

import java.io.OutputStream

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

/**
 * [use] for a file being written: when the block throws, a stream that can be dropped is, and makes nothing.
 *
 * Bug identified here: only [Vfs.copy] dropped its stream. Everywhere else a source that failed halfway, or a
 * cancel, closed it, and on a network drive closing is what makes the file: the part that had arrived stood
 * under the real name, over the whole one it was to replace.
 */
inline fun <O : OutputStream, R> O.useWhole(block: (O) -> R): R {
    var failed = false
    try {
        return block(this)
    } catch (e: Throwable) {
        failed = true
        throw e
    } finally {
        if (!failed) close() else runCatching { if (this is Abortable) abort() else close() }
    }
}
