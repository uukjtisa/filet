package dev.niccc2007.filet.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import java.util.WeakHashMap

/**
 * When a viewer keeps the phone's screen from timing out.
 *
 * Bug identified here: nothing in Filet asked for the screen to stay on, so the phone's own
 * timeout (15 seconds on many phones) turned the screen off in the middle of a video.
 *
 * Decision: a media player keeps it on while it is playing, not merely while it is open. A paused
 * video left on a table should still let the screen go off, as every flagship player does; Play
 * brings the hold back. Only the full-screen players count - the video player (picture-in-picture
 * included, which is the same screen in a small window) and the music player opened full - so a
 * song in the background or in the small player never touches the timeout.
 *
 * Decision: every other viewer keeps it on while it is open. A document, a picture or a text file
 * is read, and reading is exactly when no finger touches the screen for the length of a phone's
 * timeout. This was two switches (players on, other viewers off); neither is a choice worth a row,
 * so both went. What it costs: a viewer left open on a table keeps the screen on until it is
 * closed or the phone is locked.
 */
object ScreenAwake {
    enum class Where {
        /** The full-screen video or music player, or a video in picture-in-picture. */
        MEDIA_PLAYER,

        /** Any other viewer or editor: documents, pictures, text, archives and the rest. */
        OTHER_VIEWER,
    }

    fun wanted(where: Where, playing: Boolean): Boolean = when (where) {
        Where.MEDIA_PLAYER -> playing
        Where.OTHER_VIEWER -> true
    }

    /** Which rule a viewer goes by. The players hold the screen themselves; everything else, a book above all, is read. */
    fun whereFor(viewer: dev.niccc2007.filet.handlers.HandlerId): Where =
        if (viewer == dev.niccc2007.filet.handlers.HandlerId.MEDIA) Where.MEDIA_PLAYER else Where.OTHER_VIEWER

    // views that keep the screen up all night
    private val holds = WeakHashMap<View, Int>()

    /**
     * Counted per window, so a viewer letting go does not switch it off under another that still
     * wants it (the video player inside a viewer host that also holds it, say).
     */
    internal fun take(view: View) = synchronized(holds) {
        val n = (holds[view] ?: 0) + 1
        holds[view] = n
        if (n == 1) view.keepScreenOn = true
    }

    internal fun give(view: View) = synchronized(holds) {
        val n = (holds[view] ?: 1) - 1
        if (n <= 0) {
            holds.remove(view)
            view.keepScreenOn = false
        } else {
            holds[view] = n
        }
    }
}

/** Keeps the screen on while this is in the composition and [on] is true. */
@Composable
fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        if (!on) return@DisposableEffect onDispose {}
        ScreenAwake.take(view)
        onDispose { ScreenAwake.give(view) }
    }
}
