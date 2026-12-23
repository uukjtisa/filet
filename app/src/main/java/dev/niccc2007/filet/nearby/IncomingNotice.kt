package dev.niccc2007.filet.nearby

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.R
import dev.niccc2007.filet.browser.humanSize

/**
 * A send from another Filet, asked about in a notification: when "How a send asks" is set to
 * Notification, or when Filet may not draw over other apps. Accept and Decline answer from the
 * shade; tapping it opens Filet on the same question.
 *
 * Heads-up importance, because a send that waits silently in the shade is the problem the card
 * exists to solve.
 */
object IncomingNotice {

    fun show(context: Context, offer: PushOffer) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${offer.name} ${IncomingRules.wants(offer.files.size)}")
            .setContentText(IncomingRules.summary(offer.files) { humanSize(it) })
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(open)
            .setAutoCancel(true)
            // Swiped away (or cleared with the rest) it declines, as closing the card does; the
            // sender is told. Taken down by Filet itself (answered, or asking on screen instead),
            // it sends nothing: the system fires this only for the person's own clearing.
            .setDeleteIntent(
                PendingIntent.getBroadcast(
                    context, 5,
                    Intent(context, IncomingAnswer::class.java).setAction(ACTION_DISMISS).putExtra(EXTRA_ID, offer.id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .addAction(action(context, offer, ACTION_DECLINE, "Decline", 2))
        // Several files: Choose opens Filet on the full dialog, where each one is ticked. The
        // shade cannot hold a tick per file, and a broadcast may not start an activity.
        if (offer.files.size > 1) {
            val choose = PendingIntent.getActivity(
                context, 4,
                Intent(context, MainActivity::class.java).setAction(ACTION_CHOOSE).putExtra(EXTRA_CHOOSE, offer.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Choose", choose).build())
        }
        val n = b.addAction(action(context, offer, ACTION_ACCEPT, "Accept", 3)).build()
        runCatching { manager.notify(ID, n) }
    }

    fun cancel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }

    private fun action(context: Context, offer: PushOffer, action: String, label: String, code: Int): Notification.Action {
        val intent = Intent(context, IncomingAnswer::class.java).setAction(action).putExtra(EXTRA_ID, offer.id)
        val pending = PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null as android.graphics.drawable.Icon?, label, pending).build()
    }

    private fun ensureChannel(manager: NotificationManager) {
        // no channels back then. simpler times
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Incoming files", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Another Filet asking to send you files."
                setShowBadge(true)
            },
        )
    }

    const val ACTION_ACCEPT = "dev.niccc2007.filet.nearby.INCOMING_ACCEPT"
    const val ACTION_DECLINE = "dev.niccc2007.filet.nearby.INCOMING_DECLINE"
    const val ACTION_DISMISS = "dev.niccc2007.filet.nearby.INCOMING_DISMISS"
    const val EXTRA_ID = "offer"
    const val ACTION_CHOOSE = "dev.niccc2007.filet.nearby.INCOMING_CHOOSE"
    const val EXTRA_CHOOSE = "dev.niccc2007.filet.nearby.choose"
    private const val CHANNEL = "filet.incoming"
    private val ID = dev.niccc2007.filet.Notifications.INCOMING
}

/**
 * The notification's Accept and Decline, and its swiping away. Not exported: only Filet's own
 * notification reaches it, and an offer is answered only while it is still waiting.
 */
class IncomingAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(IncomingNotice.EXTRA_ID) ?: return
        val inbox = runCatching { FiletApp.graphOf(context.applicationContext).nearby.inbox }.getOrNull() ?: return
        if (intent.action == IncomingNotice.ACTION_DISMISS) {
            inbox.dismiss(id)
            return
        }
        val offer = inbox.offers.value.firstOrNull { it.id == id }
        IncomingNotice.cancel(context)
        if (offer == null) return
        when (intent.action) {
            IncomingNotice.ACTION_ACCEPT -> inbox.accept(offer, always = false)
            IncomingNotice.ACTION_DECLINE -> inbox.decline(offer)
        }
    }
}
