package dev.niccc2007.filet.elevated

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.Notifications
import dev.niccc2007.filet.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Elevated access's notifications: the pairing code's reply box, how pairing went, and the quiet
 * "stopped at restart" with its way back. Wording from the approved mock (P4, P7).
 */
object ElevatedNotices {
    private const val CHANNEL = "elevated"
    /** Silent: progress while it starts again by itself, which needs no hand. */
    private const val CHANNEL_QUIET = "elevated-progress"
    const val KEY_CODE = "code"
    /** MainActivity opens Set up when started with this. */
    const val EXTRA_SETUP = "dev.niccc2007.filet.extra.ELEVATED_SETUP"

    private fun manager(context: Context): NotificationManager? {
        val m = context.getSystemService(NotificationManager::class.java) ?: return null
        if (m.getNotificationChannel(CHANNEL) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL, "Elevated access", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Pairing with Wireless debugging, and when elevated access stops at a restart"
                },
            )
        }
        if (m.getNotificationChannel(CHANNEL_QUIET) == null) {
            m.createNotificationChannel(
                NotificationChannel(CHANNEL_QUIET, "Elevated access starting again", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress while elevated access starts again by itself"
                    setShowBadge(false)
                },
            )
        }
        return m
    }

    private fun base(context: Context, title: String, text: String) = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setOnlyAlertOnce(true)

    private fun setup(context: Context) = PendingIntent.getActivity(
        context, 5201,
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra(EXTRA_SETUP, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** The reply box the code is typed into, over Android's own pairing page. */
    fun pairing(context: Context, note: String? = null) {
        val m = manager(context) ?: return
        val reply = PendingIntent.getBroadcast(
            context, 5202, Intent(context, ElevatedPairReply::class.java),
            // Mutable: the reply box writes the code into this intent.
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val input = RemoteInput.Builder(KEY_CODE).setLabel("Pairing code").build()
        val action = Notification.Action.Builder(null, "Type the code", reply).addRemoteInput(input).build()
        m.notify(
            Notifications.ELEVATED_PAIR,
            base(context, "Elevated access: type the pairing code", note ?: "From Wireless debugging › Pair device with pairing code.")
                .addAction(action)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build(),
        )
    }

    /** Typed: say it is being used, so the reply box does not sit there spinning. */
    fun pairingWith(context: Context) {
        manager(context)?.notify(
            Notifications.ELEVATED_PAIR,
            base(context, "Elevated access", "Pairing…").setOngoing(true).build(),
        )
    }

    /** How it went: [why] when it failed, null when it is on. Returns [why]. */
    fun pairResult(context: Context, why: String?): String? {
        val m = manager(context) ?: return why
        if (why == null) {
            val stop = PendingIntent.getBroadcast(
                context, 5203, Intent(context, ElevatedStopNow::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            m.notify(
                Notifications.ELEVATED_PAIR,
                base(context, "Elevated access is on", "Wireless debugging is off again.")
                    .addAction(Notification.Action.Builder(null, "Stop", stop).build())
                    .setTimeoutAfter(60_000)
                    .build(),
            )
        } else {
            m.notify(
                Notifications.ELEVATED_PAIR,
                base(context, "Elevated access didn't start", why).setContentIntent(setup(context)).setAutoCancel(true).build(),
            )
        }
        return why
    }

    fun clearPairing(context: Context) {
        manager(context)?.cancel(Notifications.ELEVATED_PAIR)
    }

    /**
     * While it starts again by itself (mock filet-elevated-start-mock P3): silent, with progress, and
     * Cancel where the start can be cancelled (Wi-Fi; a root prompt can't be).
     */
    fun restarting(context: Context, over: String, step: String, cancellable: Boolean) {
        val m = manager(context) ?: return
        val cancel = PendingIntent.getBroadcast(
            context, 5204, Intent(context, ElevatedCancelStart::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        m.notify(
            TAG_RESTARTING,
            Notifications.ELEVATED,
            Notification.Builder(context, CHANNEL_QUIET)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Starting elevated access again")
                .setContentText(over.replaceFirstChar { it.uppercase() } + " · " + step.replaceFirstChar { it.lowercase() })
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(setup(context))
                .apply { if (cancellable) addAction(Notification.Action.Builder(null, "Cancel", cancel).build()) }
                .build(),
        )
    }

    /** Tagged apart from the stopped notice, so a progress notice left by a dead process can be cleared alone. */
    private const val TAG_RESTARTING = "restarting"

    fun clearRestarting(context: Context) {
        manager(context)?.cancel(TAG_RESTARTING, Notifications.ELEVATED)
    }

    /**
     * It stopped without a Stop, in this boot, and Filet couldn't start it again by itself: [text] says
     * why and the way back. [waiting] for a Wi-Fi, it needs no hand, and Stop is how to call it off.
     */
    fun stoppedNow(context: Context, text: String, waiting: Boolean) {
        stopped(context, "Elevated access stopped", text, waiting)
    }

    /** [say] is what the start after the restart ended with, when there was one. */
    fun stoppedAtRestart(context: Context, desktopOnly: Boolean, say: String? = null, waiting: Boolean = false) {
        stopped(context, "Elevated access stopped at restart", say ?: if (desktopOnly) ElevatedWords.PLUG_IN + "." else ElevatedWords.ON_WIFI + ".", waiting)
    }

    private fun stopped(context: Context, title: String, text: String, waiting: Boolean) {
        val action = if (waiting) {
            val stop = PendingIntent.getBroadcast(
                context, 5203, Intent(context, ElevatedStopNow::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            Notification.Action.Builder(null, "Stop", stop).build()
        } else {
            Notification.Action.Builder(null, "Set up", setup(context)).build()
        }
        manager(context)?.notify(
            Notifications.ELEVATED,
            base(context, title, text).setContentIntent(setup(context)).addAction(action).setAutoCancel(true).build(),
        )
    }

    /** Android asks before Wireless debugging runs on a Wi-Fi it hasn't seen. */
    fun allowThisWifi(context: Context) {
        manager(context)?.notify(
            Notifications.ELEVATED,
            base(context, "Elevated access: allow this Wi-Fi", "Android asks once for each new Wi-Fi. Tap Always allow.")
                .setContentIntent(setup(context)).setAutoCancel(true).build(),
        )
    }

    fun clearStopped(context: Context) {
        manager(context)?.cancel(Notifications.ELEVATED)
        clearRestarting(context)
    }
}

/** The pairing code from the notification's reply box. */
class ElevatedPairReply : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ElevatedNotices.KEY_CODE)?.toString() ?: return
        ElevatedNotices.pairingWith(context)
        // six digits. don't fat finger them
        runCatching { FiletApp.graphOf(context.applicationContext).elevated.wireless.onCode(code) }
    }
}

/** Cancel, from the "starting again" notification. */
class ElevatedCancelStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { FiletApp.graphOf(context.applicationContext).elevated.cancel(Elevated.Route.WIRELESS) }
    }
}

/** Stop, from the "is on" notification. */
class ElevatedStopNow : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = runCatching { FiletApp.graphOf(context.applicationContext) }.getOrNull() ?: return
        val done = goAsync()
        graph.scope.launch(Dispatchers.IO) {
            try {
                graph.elevated.stop()
                ElevatedNotices.clearPairing(context)
            } finally {
                done.finish()
            }
        }
    }
}

/**
 * The service saying it is up, with its port and token. Sent by the service itself (as the shell
 * user or root) to Filet's package alone, so it is exported; the manifest lets only a sender that
 * holds DUMP through (the shell user does, root passes every check, no ordinary app can), or
 * another app could point Filet at a server of its own and be sent what Filet reads and writes.
 */
class ElevatedUp : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching {
            FiletApp.graphOf(context.applicationContext).elevated.onUp(intent.getIntExtra("port", 0), intent.getStringExtra("token"))
        }
        ElevatedNotices.clearStopped(context)
    }
}
