package dev.niccc2007.filet.bin

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.vfs.VPath
import java.util.concurrent.TimeUnit

/**
 * The bin's clock: what has stayed past its days goes for good, and each drive's limits hold.
 *
 * Run when Filet opens and once a day after, local drives only: a network drive's bin is cleared
 * when Filet is next on it (a delete there trims it), never by a background walk to a NAS that
 * may be asleep. Decision: a daily unique work rather than an alarm per item, because the days
 * are counted in whole days and a day late is the same promise; the alternative wakes the phone
 * for every file.
 */
object BinClock {
    const val WORK_NAME = "filet.bin.clock"

    /** Expire and trim every local drive's bin. Returns how many items went for good. */
    suspend fun run(bins: Bins, tops: List<VPath>): Int {
        val local = tops.filter { it.scheme == "local" }
        var n = bins.expire(local)
        // trash day
        for (t in local) n += runCatching { bins.trim(t) }.getOrDefault(0)
        return n
    }

    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<BinWorker>(1, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresBatteryNotLow(true)
                    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .build(),
            )
            .build()
        // once a day. if android feels like it
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}

/** The daily run of [BinClock]. Nothing to do on a phone whose bin has never held anything. */
class BinWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = FiletApp.graphOf(applicationContext)
        val tops = graph.prefs.binTops().mapNotNull { runCatching { VPath.parse(it) }.getOrNull() }
        if (tops.isEmpty()) return Result.success()
        runCatching { BinClock.run(graph.bins, tops) }
        return Result.success()
    }
}
