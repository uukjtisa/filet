package dev.niccc2007.filet.transfer

import dev.niccc2007.filet.jobs.Job

/**
 * What the running-operations notification says: one line for one job, a total for several.
 * Pure, so the wording and the arithmetic are tested off the device.
 *
 * Quiet, a bar where the work can measure itself, and Cancel. Its content comes from the Activity
 * rows, so it never says anything the Activity page does not. Every Activity job that keeps the
 * phone awake is in it, a local extract as much as a copy to another device, so a total says
 * "running" rather than "transfers".
 */
data class TransferNote(
    val title: String,
    val text: String,
    /** 0..100, or null for an honest indeterminate bar. */
    val percent: Int?,
    /** The rows Cancel stops; empty when there is nothing it could stop. */
    val cancels: List<Long>,
) {
    val cancelLabel: String get() = if (cancels.size > 1) "Cancel all" else "Cancel"

    companion object {
        /**
         * The note for the Activity rows [jobs], of which [held] are the transfers holding the
         * phone awake, plus [untracked] transfers with no row.
         */
        fun of(jobs: List<Job>, held: List<Long>, untracked: Int): TransferNote {
            val mine = held.mapNotNull { id -> jobs.firstOrNull { it.id == id && it.running } }
            if (mine.isEmpty()) {
                return TransferNote(if (untracked > 1) "Sending $untracked files" else "Sending a file", "Keeping the connection awake", null, emptyList())
            }
            val cancels = mine.filter { it.cancellable }.map { it.id }
            if (mine.size == 1) {
                val j = mine.single()
                val pct = j.progress?.let { (it * 100).toInt().coerceIn(0, 100) }
                val line = listOfNotNull(
                    pct?.let { "$it%" },
                    j.detail.takeIf { it.isNotBlank() } ?: j.subtitle.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                return TransferNote(j.title, line, pct, cancels)
            }
            // Several: one bar over all of them when every one knows its size, else none.
            val done = mine.sumOf { it.doneBytes ?: -1L }
            val total = mine.sumOf { it.totalBytes ?: -1L }
            val sized = mine.all { (it.totalBytes ?: 0) > 0 && it.doneBytes != null }
            // percent of what though
            val pct = if (sized && total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else null
            val more = mine.size - 1 + untracked
            return TransferNote(
                "${mine.size + untracked} running",
                listOfNotNull(pct?.let { "$it%" }, mine.first().title + if (more > 0) " and $more more" else "").joinToString(" · "),
                pct,
                cancels,
            )
        }
    }
}
