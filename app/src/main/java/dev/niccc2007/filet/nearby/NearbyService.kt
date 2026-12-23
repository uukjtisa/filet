package dev.niccc2007.filet.nearby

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
import dev.niccc2007.filet.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The foreground service that keeps the share alive.
 *
 * This is the case SEARCH.md §7.2 rules **in**, not out: the user asked for it, it is visible,
 * it has a Stop action in the notification, and it stops itself when idle. The rule that
 * forbids a persistent indexing service is the same rule that permits this one - the
 * distinction is whether the user is watching.
 *
 * `connectedDevice` is the honest type, the one [InboxService] uses for the same job: a listening
 * socket that other devices on the network reach. Its prerequisite is CHANGE_WIFI_MULTICAST_STATE,
 * which the manifest already holds.
 *
 * Bug identified here: this ran as `dataSync`, on the reasoning that Android 15's cap of six
 * hours in twenty-four was far beyond a share session. It is not beyond PC hosting, where a
 * mapped drive stays up all day, and the six hours are shared by every `dataSync` service the
 * app runs (transfers and indexing count too). When they ran out Android called `onTimeout`,
 * nothing here answered, and the process was killed with ForegroundServiceDidNotStopInTimeException
 * while the phone sat untouched. `connectedDevice` has no daily limit; the idle stop below is
 * still what ends a forgotten share.
 */
class NearbyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var idleWatch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground FIRST, before anything that can fail or take time - including the
        // stop path.
        //
        // `startForegroundService` starts a five-second fuse, and if `startForeground` has not
        // been called when it burns out the platform kills the process with
        // ForegroundServiceDidNotStartInTimeException. The stop branch used to return without
        // ever calling it, and so did any path where building the notification threw. Both
        // presented to the user as "the app crashed when I turned sharing on".
        runCatching { startForegroundCompat(null) }

        val graph = runCatching { FiletApp.graphOf(applicationContext) }.getOrNull()
        if (graph == null) { stopSelf(); return START_NOT_STICKY }

        // ACTION_STOP is the Stop button on the notification, and it is the only intent that
        // COMMANDS anything. Every other delivery is a nudge to reconcile with the server:
        // running means be in the shade, stopped means get out of it.
        //
        // That distinction is what makes a quick stop-then-start safe. A command queued by the
        // app would still be in flight when the next start bound its socket, and would then
        // tear down a server the user had just asked for. A nudge that arrives late reads the
        // server as it is now and leaves a running share alone.
        when (intent?.action) {
            ACTION_STOP -> {
                // Stopped from inside the service, so the service is not asked to stop - it
                // stops itself two lines down. Asking is what produced the endless lap.
                //
                // Both, because this notification stands for both. Stopping one and leaving
                // the other listening with nothing in the shade is a socket the user believes
                // they closed.
                graph.nearby.stop(StopOrigin.SERVICE)
                graph.webdav.stop()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        // Either server counts. WebDAV hosting has exactly the same need as the share - a
        // listening socket that has to outlive the app being backgrounded - and giving it a
        // second foreground service would put two permanent notifications in the shade for one
        // idea. Explorer drops the mapped drive the moment the process is trimmed, and a drive
        // that disappears when you switch apps reads as the feature being broken.
        if (!graph.nearby.isRunning() && !graph.davState.value.running) {
            // Nothing to keep alive. Do not sit in the notification shade claiming otherwise.
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        // Guarded like the one at the top, and for the reason the one at the top is guarded.
        // This call was bare, so a notification that failed to build took the service down -
        // and with START_STICKY the platform brought it straight back into the same branch,
        // with the server still running in the app process, to fail again. That is the crash
        // loop that could only be escaped by force-stopping Filet.
        if (runCatching { startForegroundCompat(graph.nearby.state.value) }.isFailure) {
            graph.nearby.stop(StopOrigin.IDLE)
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        idleWatch?.cancel()
        idleWatch = scope.launch {
            while (true) {
                delay(30_000)
                if (!graph.nearby.isRunning() && !graph.davState.value.running) { stopSelf(); break }
                // The hosting session has its own idle clock and closes itself; this only has
                // to ask, so the notification goes away with it.
                graph.webdav.stopIfIdle()
                if (!graph.nearby.isRunning()) {
                    if (!graph.davState.value.running) { stopSelf(); break }
                    startForegroundCompat(graph.nearby.state.value)
                    continue
                }
                graph.nearby.grants.sweep()
                if (graph.nearby.idleExpired()) {
                    // Stopping itself is the default, not something to remember. An open
                    // server you forgot about is the actual risk here.
                    graph.nearby.stop(StopOrigin.IDLE)
                    stopSelf()
                    break
                }
                startForegroundCompat(graph.nearby.state.value)
            }
        }
        // NOT sticky.
        //
        // START_STICKY asks the platform to restart this service after it dies, which is the
        // right answer for something that should survive being killed for memory - and the
        // wrong one here, because the most likely reason it died is that starting it failed.
        // Sharing is something he switched on deliberately and can switch on again; silently
        // resurrecting it is how a single failure became an unbreakable cycle.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        idleWatch?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        // service begone
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
    }

    /** @param state null while the fuse is being put out and nothing is known yet. */
    private fun startForegroundCompat(state: ServerState?) {
        ensureChannel(this)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, NearbyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Sharing over this network")
            .setContentText(
                when {
                    state == null || state.url.isEmpty() -> "Starting…"
                    else -> "${state.url}  ·  ${state.clients.size} connected"
                }
            )
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Stop", stop).build())
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(ID, notification)
        }
    }

    companion object {
        const val ACTION_STOP = "dev.niccc2007.filet.nearby.STOP"
        private const val CHANNEL = "filet.nearby"
        // Declared in dev.niccc2007.filet.Notifications: an id is a key across the whole
        // app, and declaring one locally is what let the updater collide with this.
        private val ID = dev.niccc2007.filet.Notifications.NEARBY

        fun start(context: Context) {
            val intent = Intent(context, NearbyService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        /**
         * Tell the service the server has stopped.
         *
         * Deliberately NOT [ACTION_STOP]: the caller has already stopped the server, and
         * ACTION_STOP would stop it a second time - which is the call that used to come back
         * round into the manager and start the loop. A plain intent asks the service to look
         * at the server and do whatever matches, which for a stopped server is to leave the
         * shade and stop itself.
         *
         * Guarded because a service that is not running is nothing to stop, and on Android 12
         * a start from the background throws rather than being ignored.
         */
        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, NearbyService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) != null) return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Nearby sharing", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Filet is serving files on your network."
                    setShowBadge(false)
                }
            )
        }
    }
}

private fun CoroutineScope.cancel() = coroutineContext[Job]?.cancel()
