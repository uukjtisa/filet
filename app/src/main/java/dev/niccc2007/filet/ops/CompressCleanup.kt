package dev.niccc2007.filet.ops

import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.provider.CheckReport

/**
 * Whether the originals of a compression may be deleted once the archive exists, and if not, why.
 *
 * Deleting them is the one step of Compress that takes something away (they go through the one
 * delete, so to the bin where the drive has one), so every doubt is a reason to keep them and the
 * answer starts at keep. The archive has to read back whole
 * with every file in it before anything goes: a write that reported success is not proof, because
 * a full card, a cut connection or a cipher fault surfaces only when the bytes are read.
 */
object CompressCleanup {

    /**
     * Why the box cannot be ticked for an archive written into [folder] from [items], or null when
     * it can. Said under the box in the dialogue and checked again before anything is deleted.
     *
     * @param readable whether Filet can read a file in [folder] back on this device.
     */
    fun blocked(items: List<VPath>, folder: VPath, readable: Boolean): String? = when {
        // The archive would be deleted with the folder it was written into.
        items.any { it.contains(folder) } -> "The archive is going inside what is being compressed, so the originals stay."
        !readable -> "Filet reads an archive back only from this device's storage, so the originals stay."
        else -> null
    }

    sealed interface Verdict {
        data object Delete : Verdict
        data class Keep(val why: String) : Verdict
    }

    /**
     * The decision, after the archive is written.
     *
     * @param blocked [blocked]'s answer, asked again now.
     * @param notAdded how many of the chosen items could not be added.
     * @param filesIn how many files went in, folders not counted.
     * @param report the archive read back with its password, or null when it could not be.
     */
    fun verdict(blocked: String?, notAdded: Int, filesIn: Int, report: CheckReport?): Verdict = when {
        blocked != null -> Verdict.Keep(blocked)
        notAdded > 0 -> Verdict.Keep("$notAdded of them could not be added")
        report == null -> Verdict.Keep("the archive could not be read back")
        report.unreadable != null -> Verdict.Keep("the archive could not be read back")
        !report.whole -> Verdict.Keep("the archive did not read back whole")
        report.locked > 0 -> Verdict.Keep("${report.locked} of its files could not be read back")
        report.files != filesIn -> Verdict.Keep("the archive read back ${report.files} of $filesIn files")
        else -> Verdict.Delete
    }
}
