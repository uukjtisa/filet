package dev.niccc2007.filet.transfer

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.Notifications
import dev.niccc2007.filet.R
import dev.niccc2007.filet.jobs.Job
import dev.niccc2007.filet.jobs.JobState

/**
 * The quiet note a long job leaves in the shade when it ends with Filet off the screen: "done"
 * or "failed", one per job, on the Activity channel.
 *
 * The running notification goes the moment the last job ends, so without this a copy left to
 * run in the background simply vanishes from the shade, and whether it finished or failed is
 * only found out by opening Filet. With Filet on screen the Activity bar's ring already says
 * so, and a note as well would be the same news twice.
 *
 * Not for a job that was stopped (the person did that, and knows), and never for one that
 * touched the Locker, whose title names the files.
 */
internal object DoneNote {

    /**
     * Filet is on screen. Set from `MainActivity.onStart` and `onStop`: visible counts, not
     * focused, so a split-screen Filet beside another app still shows its ring and gets no note.
     */
    @Volatile var onScreen: Boolean = false

    /** Whether [job], just ended, gets a note. */
    fun wanted(job: Job, onScreen: Boolean, private: Boolean): Boolean =
        !onScreen && !private && job.kind.keepsAwake && (job.state == JobState.DONE || job.state == JobState.FAILED)

    /** The note's title and line: the job's own title, then how it ended. */
    fun words(job: Job): Pair<String, String> = when (job.state) {
        JobState.FAILED -> job.title to (job.error?.takeIf { it.isNotBlank() }?.let { "Failed: $it" } ?: "Failed")
        else -> job.title to (job.detail.takeIf { it.isNotBlank() }?.let { "Done · $it" } ?: "Done")
    }

    /** Posts the note for [job] when [wanted] says so. Tapping it opens the Activity page. */
    fun post(context: Context, job: Job, private: Boolean) {
        if (!wanted(job, onScreen, private)) return
        runCatching {
            TransferService.ensureChannel(context)
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val open = PendingIntent.getActivity(
                context, 2,
                Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                    .putExtra(dev.niccc2007.filet.jobs.EXTRA_OPEN_ACTIVITY, true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val (title, line) = words(job)
            val n = Notification.Builder(context, TransferService.CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(line)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
            // Tagged by the job, so each ended job has one note and none replaces another's.
            nm.notify("job-${job.id}", Notifications.ACTIVITY_DONE, n)
        }
    }
}
