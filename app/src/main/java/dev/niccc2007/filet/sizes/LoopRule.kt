package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath

/**
 * Which folders the size engine descends into, and which moves it accepts.
 *
 * A folder reached again under an inode already on the way down to it is a link back into its
 * own tree (`/storage` has such links): descending would count its contents twice and never end.
 * Backends with no inodes (zero) cannot form those cycles through Filet, so they fall through to
 * the depth cap alone, which stops a backend that lies from hanging the engine.
 */
object LoopRule {
    /** Far past any real tree; Android's 4,096-character path limit is hit long before. */
    const val MAX_DEPTH = 256

    /**
     * Whether a folder with [inode], found at [depth] below a drive's top, is given a record:
     * not past the cap, and not one of [chain], the inodes of the folders above it.
     */
    fun descends(inode: Long, chain: Collection<Long>, depth: Int): Boolean {
        if (depth > MAX_DEPTH) return false
        if (inode == 0L) return true
        return inode !in chain
    }

    /** A folder cannot move into itself or below itself, nor to another backend as a rename. */
    fun canMove(from: VPath, to: VPath): Boolean {
        if (from.scheme != to.scheme) return false
        if (from == to) return true
        return !from.contains(to)
    }
}
