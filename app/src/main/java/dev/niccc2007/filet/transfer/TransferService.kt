package dev.niccc2007.filet.transfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.Notifications
import dev.niccc2007.filet.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

/**
 * The foreground service that keeps Filet alive while an Activity job runs, and its notification:
 * quiet, with the job's progress and Cancel. Started and stopped by [TransferKeepAlive]
 * only; nothing else talks to it.
 *
 * A data-sync service, which Android 15 stops after six hours in a day: [onTimeout] stops it at
 * once, as the platform requires, and the transfers carry on under the keep-alive's locks.
 */
class TransferService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground FIRST, before anything that can throw: startForegroundService lights a
        // five-second fuse, and the platform kills the process if it burns out.
        val keep = TransferKeepAlive.of(this)
        val graph = runCatching { FiletApp.graphOf(applicationContext) }.getOrNull()
        runCatching { show(TransferNote.of(graph?.ledger?.jobs?.value.orEmpty(), keep.state.value.jobs, keep.state.value.untracked)) }
        if (graph == null) { stopEverything(); return START_NOT_STICKY }

        if (intent?.action == ACTION_CANCEL) {
            intent.getLongArrayExtra(EXTRA_JOBS)?.forEach { graph.ledger.requestCancel(it) }
        }
        if (!keep.state.value.shown) { stopEverything(); return START_NOT_STICKY }

        if (watch?.isActive != true) {
            watch = scope.launch {
                combine(keep.state, graph.ledger.jobs) { s, jobs -> s to jobs }.conflate().collect { (s, jobs) ->
                    if (!s.shown) { stopEverything(); return@collect }
                    runCatching { show(TransferNote.of(jobs, s.jobs, s.untracked)) }
                    // The shade is redrawn at most once a second, however fast the bytes move.
                    delay(1_000)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        TransferKeepAlive.of(this).serviceTimedOut = true
        stopEverything()
    }

    override fun onDestroy() {
        watch?.cancel()
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private fun stopEverything() {
        // foreground, not foreground. android can't decide
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    private fun show(note: TransferNote) {
        ensureChannel(this)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                .putExtra(dev.niccc2007.filet.jobs.EXTRA_OPEN_ACTIVITY, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(note.title)
            .setContentText(note.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setProgress(100, note.percent ?: 0, note.percent == null)
        if (note.cancels.isNotEmpty()) {
            val cancel = PendingIntent.getService(
                this, 1,
                Intent(this, TransferService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOBS, note.cancels.toLongArray()),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, note.cancelLabel, cancel).build())
        }
        val n = b.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
    }

    companion object {
        private const val ACTION_CANCEL = "dev.niccc2007.filet.transfer.CANCEL"
        private const val EXTRA_JOBS = "jobs"
        internal const val CHANNEL = "filet.transfers"
        private val ID = Notifications.TRANSFERS

        fun start(context: Context) {
            runCatching {
                val intent = Intent(context, TransferService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }

        /**
         * Quiet: the shade shows it, nothing sounds or pops up.
         *
         * Named Activity, after the page its lines come from, since every running job is in it
         * and not only transfers. The id stays, so a channel someone already turned off stays off;
         * creating it again only renames it, which Android allows for name and description.
         */
        internal fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL)?.name == CHANNEL_NAME) return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Copies, moves, archives and transfers while they run, and how they ended"
                    setShowBadge(false)
                },
            )
        }

        private const val CHANNEL_NAME = "Activity"
    }
}
