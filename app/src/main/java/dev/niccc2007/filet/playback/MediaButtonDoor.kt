package dev.niccc2007.filet.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import dev.niccc2007.filet.log.FiletLog

/**
 * Where a headset or Bluetooth play press goes when nothing of Filet's is playing.
 *
 * While something plays, the session in [PlaybackService] takes every button. Once it has stopped,
 * or Filet has been closed, Android sends a press to the media-button receiver of the last session
 * that played; the session names this one (`setMediaButtonBroadcastReceiver`). A press that means
 * play starts the service, which plays the last queue from where its track was left ([LastQueue],
 * [ResumeStore]): what Spotify does with its own earphone press.
 *
 * Exported, as every media-button receiver has to be: Android delivers to it from outside the app.
 * Another app sending it a fake press can only start the last queue, which a real press does too.
 * Android lets the service start in the foreground from here because the press is a media-button
 * event, which carries a temporary allowance for exactly this.
 */
class MediaButtonDoor : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return
        @Suppress("DEPRECATION")
        val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return
        if (!MediaButtons.startsCold(event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.repeatCount)) return
        val start = Intent(context, PlaybackService::class.java).setAction(PlaybackService.ACTION_RESUME_LAST)
        // a headphone button woke us up for this
        runCatching { ContextCompat.startForegroundService(context, start) }
            .onFailure { FiletLog.w("playback", "media button could not start the player: $it") }
    }
}
