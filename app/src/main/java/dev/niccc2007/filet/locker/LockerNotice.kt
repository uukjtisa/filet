package dev.niccc2007.filet.locker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.R

/**
 * While an Everywhere hold keeps the Locker open with Filet out of sight, the shade says so and
 * offers Lock now. Quiet (low importance, no sound), ongoing so it cannot be swiped away while
 * the Locker is in fact open, counting down on its own, and gone by itself when the time is up
 * even if Filet is not running to take it down.
 *
 * In Filet holds post nothing: they end the moment Filet leaves the screen, so there is never a
 * moment the shade could be the only place the Locker shows as open.
 */
object LockerNotice {

    /** What the shade should show for [hold]: a notice only for an Everywhere hold with time left. Pure. */
    fun shows(hold: Hold?, nowElapsed: Long): Boolean =
        hold != null && hold.mode == HoldMode.EVERYWHERE && hold.leftMs(nowElapsed) > 0

    fun sync(context: Context, hold: Hold?, nowElapsed: Long, nowWall: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (hold == null || !shows(hold, nowElapsed)) {
            runCatching { manager.cancel(ID) }
            return
        }
        ensureChannel(manager)
        val left = hold.leftMs(nowElapsed)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lock = PendingIntent.getBroadcast(
            context, 1,
            Intent(context, LockerLockNow::class.java).setAction(ACTION_LOCK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Locker open")
            .setContentText("Kept open everywhere. Anyone holding this phone can open it until then.")
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(nowWall + left)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(left)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Lock now", lock).build())
            .build()
        runCatching { manager.notify(ID, n) }
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Locker open", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Keep unlocked holds the Locker open outside Filet, with Lock now."
                setShowBadge(false)
            },
        )
    }

    const val ACTION_LOCK = "dev.niccc2007.filet.locker.LOCK_NOW"
    private const val CHANNEL = "filet.locker.open"
    private val ID = dev.niccc2007.filet.Notifications.LOCKER
}

/** The notification's Lock now. Not exported: only Filet's own notification reaches it. */
class LockerLockNow : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LockerNotice.ACTION_LOCK) return
        val vault = runCatching { FiletApp.graphOf(context.applicationContext).locker }.getOrNull()
        if (vault == null || HoldRule.locks(LockEvent.LOCK_PRESSED, vault.hold.value, true)) vault?.lock()
        LockerNotice.sync(context, null, 0, 0)
    }
}
