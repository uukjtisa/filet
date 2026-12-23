package dev.niccc2007.filet.nearby

import android.content.Context
import dev.niccc2007.filet.data.Prefs

/**
 * Whether listening with Filet closed survives Filet leaving the screen on this phone.
 *
 * Several makers (Honor and Huawei among them) stop an app's background service soon after it
 * leaves the screen unless it may run in the background in their own app-launch settings, quiet
 * notification or not, and nothing in Android says so: the inbox just shuts and a send finds
 * nobody (hub 1f25a5b7cf95270d, a Honor Pad that received only while Filet was open). So
 * [InboxService] notes when it starts holding the inbox open ([noteHeld]) and clears the note when
 * it stops cleanly ([noteReleased]). Filet coming on screen in a fresh process with the note still
 * there, from this same boot and with no app update since, means the service died holding it:
 * something stopped it. Coming on screen to find it still holding after a while away means it
 * survives. The rule is pure ([found], [state]) and tested; the reads and writes are below it.
 */
object InboxMark {
    /** Not a setting: "<boot>:<wall ms>" while the service holds the inbox open. Never exported. */
    const val KEY_HELD = "nearby.inbox.held"

    /** Not a setting: when a stop in the background was last found. Never exported. */
    const val KEY_STOPPED = "nearby.inbox.stopped"

    /** Not a setting: when listening was last found to have outlived a while away. Never exported. */
    const val KEY_LIVED = "nearby.inbox.lived"

    /** Not a setting: when the maker's page was last opened from Filet for this. Never exported. */
    const val KEY_ASKED = "nearby.inbox.asked"

    /** Not a setting: when Filet last left the screen. Never exported. */
    const val KEY_LEFT = "nearby.inbox.left"

    /** How long away counts as proof: these makers stop a background app within minutes. */
    const val AWAY_MS = 10 * 60_000L

    /** What coming on screen found. */
    enum class Found { STOPPED, LIVED, NOTHING }

    enum class State {
        /** Listening was last seen to outlive Filet being away. */
        LIVES,

        /** The last time Filet was away, something stopped the listening. */
        STOPPED,

        /** The maker's page was opened since: counted as done until the next time tells. */
        ASKED,

        /** Nothing seen yet either way. */
        UNKNOWN,
    }

    /**
     * Coming on screen: [heldNow] is the service holding the inbox in this very process, [held]
     * the note it left ("<boot>:<wall ms>", null when it stopped cleanly or never ran), [current]
     * this boot, [updatedAt] when the app was last installed or updated (an update ends the
     * process too, and is no stop), [awayMs] how long Filet was off screen.
     */
    fun found(held: String?, current: Int?, heldNow: Boolean, updatedAt: Long?, awayMs: Long?): Found {
        // did we sleep or did we die
        if (heldNow) return if (awayMs != null && awayMs >= AWAY_MS) Found.LIVED else Found.NOTHING
        val boot = held?.substringBefore(':')?.toIntOrNull() ?: return Found.NOTHING
        val since = held.substringAfter(':', "").toLongOrNull() ?: return Found.NOTHING
        if (current == null || boot != current) return Found.NOTHING
        if (updatedAt != null && updatedAt >= since) return Found.NOTHING
        return Found.STOPPED
    }

    /** The latest of the three things seen says where it stands. */
    fun state(stoppedAt: Long?, livedAt: Long?, askedAt: Long?): State {
        val last = listOfNotNull(
            stoppedAt?.let { it to State.STOPPED },
            livedAt?.let { it to State.LIVES },
            askedAt?.let { it to State.ASKED },
        ).maxByOrNull { it.first } ?: return State.UNKNOWN
        return last.second
    }

    /** Whether the maker's line is worth showing: a stop was seen, or nothing has been yet. */
    fun shows(state: State): Boolean = state == State.STOPPED || state == State.UNKNOWN

    // ── reads and writes ──

    fun noteHeld(context: Context, prefs: Prefs) {
        // how many times has this phone rebooted
        val boot = BootMark.bootCount(context) ?: return
        prefs.putString(KEY_HELD, "$boot:${System.currentTimeMillis()}")
    }

    fun noteReleased(prefs: Prefs) = prefs.putString(KEY_HELD, null)

    fun noteLeft(prefs: Prefs) = prefs.putString(KEY_LEFT, System.currentTimeMillis().toString())

    fun noteAsked(prefs: Prefs) = prefs.putString(KEY_ASKED, System.currentTimeMillis().toString())

    /** Coming on screen: what was found is written down, and returned for the trace. */
    fun onScreen(context: Context, prefs: Prefs, heldNow: Boolean): Found {
        val now = System.currentTimeMillis()
        val f = found(
            held = prefs.getString(KEY_HELD),
            current = BootMark.bootCount(context),
            heldNow = heldNow,
            updatedAt = updatedAt(context),
            awayMs = prefs.getString(KEY_LEFT)?.toLongOrNull()?.let { now - it },
        )
        when (f) {
            Found.STOPPED -> {
                prefs.putString(KEY_STOPPED, now.toString())
                // Spent: the service writes a fresh one when it starts again.
                prefs.putString(KEY_HELD, null)
            }
            Found.LIVED -> prefs.putString(KEY_LIVED, now.toString())
            Found.NOTHING -> Unit
        }
        return f
    }

    fun state(prefs: Prefs): State = state(
        stoppedAt = prefs.getString(KEY_STOPPED)?.toLongOrNull(),
        livedAt = prefs.getString(KEY_LIVED)?.toLongOrNull(),
        askedAt = prefs.getString(KEY_ASKED)?.toLongOrNull(),
    )

    private fun updatedAt(context: Context): Long? = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrNull()
}
