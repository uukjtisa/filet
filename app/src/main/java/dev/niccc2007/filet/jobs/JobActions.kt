package dev.niccc2007.filet.jobs

import dev.niccc2007.filet.ui.Labels
import kotlin.math.abs

/** A page of Filet's that work belongs to, for its row to lead back to. */
enum class JobPage { CLEAN_UP }

/** One thing an Activity row offers. The label is what the button says. */
enum class JobAction(val label: String) {
    /** Where a running job lives, again: an app job's dialogue, an APK step's APK screen. */
    SHOW("Show"),

    /** The app an install left, opened. */
    OPEN_APP("Open app"),

    /** The file the work made, in whatever opens it. */
    OPEN("Open"),

    /** The page of Filet's the work belongs to ([Job.page]), while it runs and after. */
    OPEN_PAGE("Open"),

    /** The folder the work made, opened. "Open" for a folder read as opening a file. */
    OPEN_FOLDER("Open folder"),

    /** The result in the folder that holds it, selected; several results, all selected. */
    SHOW_IN_FOLDER(Labels.OPEN_LOCATION),
    PAUSE("Pause"),
    RESUME("Resume"),
    STOP("Stop"),
    RETRY("Retry"),
    RUN_AGAIN("Run again"),

    /** What a finished Check found: the report it opened with, again. */
    REPORT("Report"),
}

/**
 * What an Activity row offers, declared once for both places that offer it: the opened row and
 * the hold menu. So a kind of job cannot ship with a way to its result in one and not the other,
 * and a new kind does not compile until [resultOf] says what its result is.
 *
 * A tap only ever opens the row; nothing here happens until one of these is pressed. Copies and
 * moves used to go to their folder on the tap itself, which hid their details behind a jump.
 */
object JobActions {

    /** What a kind of job leaves behind, for deciding how to show it. */
    enum class Result {
        /** Always a folder: open it, or see it in the folder that holds it. */
        FOLDER,

        /** Always a file: open it, or see it where it is. */
        FILE,

        /** A file or a folder depending on the work: both ways are offered. */
        EITHER,

        /** Nothing to go to. */
        NONE,
    }

    /** Exhaustive, so a new [JobKind] has to decide this before it compiles. */
    fun resultOf(kind: JobKind): Result = when (kind) {
        // Into a folder: copied or moved into, extracted into, measured, beat-mapped.
        JobKind.COPY, JobKind.MOVE, JobKind.EXTRACT, JobKind.MEASURE, JobKind.BEAT -> Result.FOLDER
        // The folder the items went from.
        JobKind.DELETE -> Result.FOLDER
        // An archive written, a file saved, a download, a file that arrived from another Filet.
        JobKind.COMPRESS, JobKind.SAVE, JobKind.FETCH, JobKind.DOWNLOAD, JobKind.RECEIVED -> Result.FILE
        // A signed APK or a decompiled folder; and whatever another app published.
        JobKind.APK, JobKind.OTHER -> Result.EITHER
        // No result recorded yet. A way to what an index found or a script printed needs a place
        // to open first; until then these rows show their figures and nothing to go to.
        JobKind.INDEX, JobKind.SCRIPT -> Result.NONE
        // A download by someone else: the file was already here, so there is nothing new to go to.
        JobKind.SERVED -> Result.NONE
        // Files sent away: they were already here, and what came of it is a link, on the Portal page.
        JobKind.UPLOAD -> Result.NONE
        // The file is on screen once its row has gone; a row left behind is one that failed.
        JobKind.OPEN -> Result.NONE
        // One merged archive, or the parts of one: what was made is recorded, and shown.
        JobKind.PARTS -> Result.FILE
        // Nothing made. What it found is its report, offered as [JobAction.REPORT].
        JobKind.CHECK -> Result.NONE
        // A line that says what was done; what it acted on is an app or the service, not a file.
        JobKind.ELEVATED -> Result.NONE
        // An app, not a file: [Job.app] offers it.
        JobKind.APP -> Result.NONE
    }

    /** Everything [job] offers now, in the order the buttons stand. */
    fun of(job: Job): List<JobAction> = buildList {
        if (job.page != null) add(JobAction.OPEN_PAGE)
        if (job.running) {
            if (job.kind == JobKind.APP || job.detail == dev.niccc2007.filet.ops.Clashes.ASKING) add(JobAction.SHOW)
            else if (job.kind == JobKind.APK && job.from.isNotEmpty()) add(JobAction.SHOW)
            if (job.pausable) add(if (job.paused) JobAction.RESUME else JobAction.PAUSE)
            if (job.cancellable) add(JobAction.STOP)
            return@buildList
        }
        if (job.kind == JobKind.CHECK && job.state == JobState.DONE) add(JobAction.REPORT)
        if (job.app.isNotEmpty() && job.state == JobState.DONE) add(JobAction.OPEN_APP)
        // Two buttons reading Open would leave it to luck which is which.
        if (job.opened.isNotEmpty()) addAll(results(job).filter { job.page == null || it != JobAction.OPEN })
        // failed? there's a button for that
        if (job.canRunAgain) {
            val retry = job.state == JobState.FAILED || job.state == JobState.CANCELLED
            add(if (retry) JobAction.RETRY else JobAction.RUN_AGAIN)
        }
    }
}

/**
 * The ways to a finished job's result, one meaning everywhere:
 * - **Open** opens the one file it made; **Open folder** opens the one folder it made;
 * - **Open location** shows the result in the folder holding it, selected - every result at
 *   once when the work made several (an archive that held several items, a copy of several);
 * - a row that never said what it made (one kept from before [Job.made]) offers the same two
 *   for the one path it knows, a folder for a folder kind. "Go to folder" is gone: it did what
 *   Open folder does under a third name.
 *
 * What was made is [Job.made], recorded by [JobLedger.landed]; rows from before it, and work
 * that does not say, fall back on [JobActions.resultOf].
 */
internal fun JobActions.results(job: Job): List<JobAction> {
    val one = if (job.openedDir) JobAction.OPEN_FOLDER else JobAction.OPEN
    return when {
        job.made.size > 1 -> listOf(JobAction.SHOW_IN_FOLDER)
        job.made.size == 1 -> listOf(one, JobAction.SHOW_IN_FOLDER)
        else -> when (resultOf(job.kind)) {
            JobActions.Result.FOLDER -> listOf(JobAction.OPEN_FOLDER, JobAction.SHOW_IN_FOLDER)
            JobActions.Result.FILE, JobActions.Result.EITHER -> listOf(one, JobAction.SHOW_IN_FOLDER)
            JobActions.Result.NONE -> emptyList()
        }
    }
}

/**
 * Where a swiped Activity row settles when the finger lifts: back, or off to one side.
 *
 * Away past 40% of the row or on a fling; anything less springs back, so a sideways wobble while
 * scrolling never clears a row. The side is the one the row is heading for, the fling counted.
 */
object SwipeAway {
    const val AWAY_FRACTION = 0.4f
    const val FLING_PX_PER_S = 2_000f

    /** The offset to settle at: 0 for back, or minus or plus [widthPx] for away. */
    fun settle(offsetPx: Float, widthPx: Float, velocity: Float): Float {
        val away = abs(offsetPx) > widthPx * AWAY_FRACTION || abs(velocity) > FLING_PX_PER_S
        if (!away) return 0f
        return if (offsetPx + velocity / 10f < 0f) -widthPx else widthPx
    }
}
