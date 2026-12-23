package dev.niccc2007.filet.script

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dev.niccc2007.filet.MainActivity
import dev.niccc2007.filet.Notifications
import dev.niccc2007.filet.R
import dev.niccc2007.filet.data.AppFiles

/**
 * What the engine reaches on the phone that is not storage and not the screen: where a script's
 * kept values live, the notification a script posts, and Android's media reader.
 *
 * Apart from [ScriptHost], which is the screen and goes away with it: these outlive any screen,
 * so a script run from a shortcut with Filet closed can still keep a value and post a result.
 *
 * @param kept where `store` keeps values; null where nothing can be kept, and `store` then says so.
 * @param notify posts [text] under [title] for [script], and says whether it showed. Null where
 *   there is no phone to post on; `filet.notify` then says so.
 */
class ScriptServices(
    val kept: KeptFiles?,
    val notify: ((script: String, title: String, text: String) -> Boolean)?,
    val probe: MediaProbe,
) {
    companion object {
        /** An engine with no app around it: the tests, and a build that never wired one. */
        val BARE = ScriptServices(kept = null, notify = null, probe = MediaProbe.NONE)

        fun of(context: Context): ScriptServices {
            val app = context.applicationContext
            return ScriptServices(
                kept = AppFiles(app).keptFiles,
                notify = { script, title, text -> ScriptNotice.show(app, script, title, text) },
                probe = RetrieverProbe,
            )
        }
    }
}

/**
 * A script's notification: `filet.notify(title, text)`. A result that outlives the screen, for a
 * long run or one started from a shortcut.
 *
 * Decision: one per script. Tagged with the script's name under one id, so a script posting
 * "50% done" then "Done" updates its own notification rather than stacking two, and two scripts
 * never replace each other's. Tapping it opens Filet.
 */
object ScriptNotice {

    fun show(context: Context, script: String, title: String, text: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        // Refused by the person (or never asked, on Android 13 and later): say so, and let the
        // script decide what to do instead, rather than pretending it showed.
        if (!manager.areNotificationsEnabled()) return false
        ensureChannel(manager)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = dev.niccc2007.filet.text.Clusters.take(text, TEXT_CAP)
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(dev.niccc2007.filet.text.Clusters.take(title, TITLE_CAP).ifBlank { script })
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSubText(script)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // a script wants to say something. ok
        return runCatching { manager.notify(script, Notifications.SCRIPT, n) }.isSuccess
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Scripts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "What a script posts with filet.notify."
            },
        )
    }

    private const val CHANNEL = "filet.scripts"
    const val TITLE_CAP = 100
    const val TEXT_CAP = 2000
}
