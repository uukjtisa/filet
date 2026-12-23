package dev.niccc2007.filet.nearby

import kotlinx.coroutines.launch
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import dev.niccc2007.filet.FiletApp

/**
 * The phone has finished starting: bring back the listener behind "Also while Filet is closed".
 *
 * Without it the listener only ever started from Filet's screen, because Android refuses a
 * listener started from the background. A restart therefore left the phone invisible to every
 * other Filet until it was opened once, which is one of the ways a phone came to see others
 * without being seen. Booting is one of the moments Android does allow the start, and
 * `connectedDevice` is not among the service types Android 15 refuses at boot.
 *
 * It also writes down that it ran ([BootMark]), whether or not the setting is on: several phone
 * makers block an app from starting after a restart until it is allowed in their own settings,
 * and a boot that came and went without this running is how Network check knows that happened.
 */
class BootStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val app = context.applicationContext
        // phone just booted. be gentle
        val graph = runCatching { FiletApp.graphOf(app) }.getOrNull() ?: return
        BootMark.note(graph.prefs, BootMark.bootCount(app))
        val s = graph.nearby.incoming.settings.value
        if (s.ready && s.bootStart) InboxService.start(app)
        // Elevated access, turned on before the restart: start it again by itself, or say it
        // stopped. Inside the boot broadcast's own minute, giving Wi-Fi time to join first.
        if (graph.elevated.turnedOn) {
            val done = goAsync()
            graph.scope.launch {
                try {
                    // 50 seconds before android kills us
                    kotlinx.coroutines.withTimeoutOrNull(50_000) {
                        repeat(25) {
                            if (dev.niccc2007.filet.elevated.ElevatedBoot.onWifi(app)) return@repeat
                            kotlinx.coroutines.delay(1_000)
                        }
                        graph.elevated.afterRestart()
                    } ?: dev.niccc2007.filet.elevated.ElevatedNotices.stoppedAtRestart(app, desktopOnly = false)
                } finally {
                    done.finish()
                }
            }
        }
    }

    private companion object {
        /** The standard one, and the "quick boot" some makers send instead of it. */
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }
}

/**
 * Whether [BootStart] ran after the latest restart. The rule is pure and tested; the reads are
 * the small functions at the bottom.
 */
object BootMark {
    /** Not a setting: a note of the last boot [BootStart] saw. Never exported. */
    const val KEY_SEEN = "nearby.boot.seen"

    /**
     * Not a setting: the boot Filet first ran in. Without it a phone that blocked the start from
     * the very first restart never writes [KEY_SEEN] at all, and "nothing seen" would read as
     * "can't tell" for ever instead of as the block it is.
     */
    const val KEY_FIRST = "nearby.boot.first"

    /**
     * Not a setting: the boot in which the maker's page (or its steps) was last opened from Filet.
     * Whether it was allowed there can only be read after the next restart, so until then the
     * row counts as done rather than asking again for something just given.
     */
    const val KEY_ASKED = "nearby.boot.asked"

    /**
     * How long after a restart the start is still allowed to be on its way. Some phones deliver
     * the boot broadcast a minute or more after the home screen appears.
     */
    const val GRACE_MS = 3 * 60_000L

    enum class State {
        /** It ran after this restart. */
        STARTED,

        /** The maker's page was opened in this boot; the next restart tells. */
        ASKED,

        /** A restart came and went without it: something on the phone stopped it. */
        BLOCKED,

        /**
         * Can't be said: no restart since Filet first ran, the phone doesn't count its boots, or
         * it started too recently to tell.
         */
        UNKNOWN,
    }

    fun state(seen: Int?, first: Int?, asked: Int?, current: Int?, uptimeMs: Long): State = when {
        current == null -> State.UNKNOWN
        seen == current -> State.STARTED
        asked == current -> State.ASKED
        seen == null && (first == null || first == current) -> State.UNKNOWN
        uptimeMs < GRACE_MS -> State.UNKNOWN
        else -> State.BLOCKED
    }

    /**
     * True when it ran this boot, false when this boot came and went without it, and null when
     * that can't be said (asked and not yet restarted counts as can't be said).
     */
    fun startedThisBoot(state: State): Boolean? = when (state) {
        State.STARTED -> true
        State.BLOCKED -> false
        State.ASKED, State.UNKNOWN -> null
    }

    /** Whether the permissions list counts it as given: seen working, or allowed and not yet tested. */
    fun counted(state: State): Boolean = when (state) {
        State.STARTED, State.ASKED -> true
        State.BLOCKED, State.UNKNOWN -> false
    }

    fun note(prefs: dev.niccc2007.filet.data.Prefs, boot: Int?) {
        if (boot != null) prefs.putString(KEY_SEEN, boot.toString())
    }

    /** Written once, the first time Filet runs; later runs leave it alone. */
    fun noteFirst(prefs: dev.niccc2007.filet.data.Prefs, boot: Int?) {
        if (boot != null && prefs.getString(KEY_FIRST) == null) prefs.putString(KEY_FIRST, boot.toString())
    }

    fun noteAsked(context: Context) {
        val prefs = runCatching { FiletApp.graphOf(context.applicationContext).prefs }.getOrNull() ?: return
        bootCount(context)?.let { prefs.putString(KEY_ASKED, it.toString()) }
    }

    /** This phone's boot count, or null on one that doesn't keep it. */
    fun bootCount(context: Context): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull()

    fun state(context: Context, prefs: dev.niccc2007.filet.data.Prefs): State = state(
        seen = prefs.getString(KEY_SEEN)?.toIntOrNull(),
        first = prefs.getString(KEY_FIRST)?.toIntOrNull(),
        asked = prefs.getString(KEY_ASKED)?.toIntOrNull(),
        current = bootCount(context),
        uptimeMs = SystemClock.elapsedRealtime(),
    )
}
