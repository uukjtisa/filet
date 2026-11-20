package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.browser.FolderTotal

/**
 * What a folder's record lets a row honestly say. See `FolderTotal` for the five states and the
 * promise each one makes.
 *
 * Only a complete subtree checked this session is [FolderTotal.Settled]. A complete one not yet
 * checked is [FolderTotal.LastKnown], shown at once and breathing while [running]; anything with
 * a folder unread or refused, or a file with no size, is a floor.
 */
object FolderState {
    fun of(record: SizeRecord?, checked: Boolean, running: Boolean, rechecks: Boolean = true): FolderTotal {
        if (record == null) return if (running) FolderTotal.Confirming(0) else FolderTotal.Unknown
        val sub = record.sub
        // A folder known only from its parent's listing, with nothing read beneath it, has no
        // figure: "0 B+" would read as a floor of nothing, which says less than a dash.
        if (record.state == DirState.UNLISTED && sub.bytes == 0L && sub.files == 0L) {
            return if (running) FolderTotal.Confirming(0) else FolderTotal.Unknown
        }
        return when {
            !sub.complete -> if (running) FolderTotal.Confirming(sub.bytes) else FolderTotal.AtLeast(sub.bytes)
            checked && !running -> FolderTotal.Settled(sub.bytes)
            else -> FolderTotal.LastKnown(sub.bytes, checking = running, approx = !rechecks && !running)
        }
    }
}
