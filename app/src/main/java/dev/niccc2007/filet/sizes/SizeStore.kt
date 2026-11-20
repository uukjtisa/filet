package dev.niccc2007.filet.sizes

import dev.niccc2007.filet.vfs.VPath

/**
 * Everything beneath a folder, the folder's own files included, kept up to date by arithmetic.
 *
 * [folders] counts the folders beneath, not the folder itself. [open] counts folders here or
 * beneath that have not been listed yet, and [blocked] those that refused a listing; with
 * [unsized], either one being above zero makes the total a floor rather than an answer.
 * [unchecked] counts folders read in an earlier run, or marked for a re-read, and not read again
 * since: the figure is complete but last known until it reaches zero.
 */
data class SubTotals(
    val bytes: Long = 0,
    val files: Long = 0,
    val folders: Long = 0,
    val unsized: Long = 0,
    val open: Long = 0,
    val blocked: Long = 0,
    val unchecked: Long = 0,
) {
    operator fun plus(o: SubTotals) = SubTotals(bytes + o.bytes, files + o.files, folders + o.folders, unsized + o.unsized, open + o.open, blocked + o.blocked, unchecked + o.unchecked)
    operator fun minus(o: SubTotals) = SubTotals(bytes - o.bytes, files - o.files, folders - o.folders, unsized - o.unsized, open - o.open, blocked - o.blocked, unchecked - o.unchecked)
    operator fun unaryMinus() = ZERO - this

    /** Every folder beneath was listed and every file had a size: the total is the answer. */
    val complete: Boolean get() = open == 0L && blocked == 0L && unsized == 0L

    companion object {
        val ZERO = SubTotals()

        /** What one folder adds to its parent's count of folders beneath, on top of its own subtree. */
        val ONE_FOLDER = SubTotals(folders = 1)

        /** What a folder's own record adds to its subtree, by its state. */
        fun self(state: DirState, facts: DirFacts, checked: Boolean = true): SubTotals {
            val stale = if (checked) 0L else 1L
            return when (state) {
                DirState.UNLISTED -> SubTotals(open = 1)
                DirState.BLOCKED -> SubTotals(blocked = 1, unchecked = stale)
                DirState.LISTED -> SubTotals(bytes = facts.bytes, files = facts.files.toLong(), unsized = facts.unsized.toLong(), unchecked = stale)
            }
        }
    }
}

enum class DirState {
    /** Known to exist, from its parent's listing, and not read yet. */
    UNLISTED,

    /** Read; its facts are what the listing said. */
    LISTED,

    /** The listing was refused: no permission, or the backend failed. */
    BLOCKED,
}

/** One folder's record: its own facts and the running totals of everything beneath it. */
data class SizeRecord(
    val path: VPath,
    val state: DirState,
    val facts: DirFacts,
    /** When it was listed, or 0. */
    val listedAt: Long,
    val sub: SubTotals,
    /** Read this run, and not marked for a re-read since. */
    val checked: Boolean = true,
)

/**
 * One record per folder, and the totals beneath each kept by bubbling differences upward.
 *
 * Replacing a folder's record adds `new own - old own` to it and to every folder above it, so
 * nothing below or beside it is read again; a folder that disappears from its parent's listing
 * takes its whole subtree's totals with it in one subtraction. The contract every implementation
 * keeps, and `SizeStoreContractTest` checks after random sequences of changes: each folder's
 * [SizeRecord.sub] equals a recount from scratch of its own facts and its children's.
 */
interface SizeStore {
    /**
     * [dir] was listed: its direct files gave [facts], and [folders] are the names of its direct
     * folders. A folder name that is new gets an unlisted record; one that is gone takes its
     * subtree with it.
     */
    fun put(dir: VPath, facts: DirFacts, folders: Collection<String>, at: Long)

    /** [dir] refused a listing. What was beneath it is dropped; it counts as blocked. */
    fun block(dir: VPath, at: Long)

    /** [dir] and everything beneath it are gone, or forgotten. */
    fun remove(dir: VPath)

    /** Every folder read under [under], itself included, is to be read again; its figures stay. */
    fun uncheck(under: VPath)

    /** [dir] was checked against its time and is unchanged: checked, with nothing read. */
    fun confirm(dir: VPath)

    /** [from] was renamed or moved to [to], whole. A move into its own subtree is refused. */
    fun move(from: VPath, to: VPath): Boolean

    fun get(dir: VPath): SizeRecord?

    /** The names of [dir]'s direct folders that have records. */
    fun children(dir: VPath): List<String>

    /**
     * Up to [limit] folders under [under] (itself included) that are due a read - never listed,
     * or unchecked - shallowest first. Subtrees with nothing due are not entered.
     */
    fun due(under: VPath, limit: Int): List<VPath>

    /** Bytes and count per extension, summed over [under]'s subtree. */
    fun exts(under: VPath): Map<String, ExtTally>

    /** The largest files of 1 MiB or more under [under], of extension [ext] or of any. */
    fun large(under: VPath, ext: String?, limit: Int): List<Pair<VPath, LargeFile>>
}
