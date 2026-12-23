package dev.niccc2007.filet.handlers

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One of the glimpse's players, as [GlimpseRun] needs it. */
internal interface GlimpseDeck {
    /** How many pictures it has drawn. Only that it grows matters. */
    val frames: Int
    fun start()
    fun pause()

    /** Go to [ms] and return once there; false when that failed or took longer than [within]. */
    suspend fun seek(ms: Long, within: Long): Boolean
}

/**
 * A glimpse's clips, round and round, on one player or two ([GlimpseSchedule]).
 *
 * Bug identified here: a player was brought to the front as it was started, before it had drawn
 * anything. On this phone the next clip is ready long before its turn, so it hardly showed; off a
 * drive it may not be, and the preview would have gone black in the middle. The one on screen now
 * stays there, still on its last picture, until the next has a picture of its own to show.
 *
 * @param patience how long a clip may take to be reached and drawn: short for a file here, longer
 *   for one on a drive.
 * @param show the player and the clip that are on screen from now.
 */
internal class GlimpseRun(
    private val plan: List<GlimpsePlan.Clip>,
    private val deckAt: (Int) -> GlimpseDeck?,
    private val patience: Long,
    private val show: (deck: Int, clip: Int) -> Unit,
    private val within: (Float) -> Unit,
    private val now: () -> Long,
) {
    /** Until the first player is gone. */
    suspend fun run() = coroutineScope {
        var step = 0
        var onScreen: Int? = null
        // Which player already sits on the next clip, and the job getting it there.
        var cued: Int? = null
        var cue: Job? = null
        // loop the preview until they blink
        while (true) {
            val count = if (deckAt(1) != null) GlimpseSchedule.DECKS else 1
            val d = GlimpseSchedule.deckFor(step, count)
            val deck = deckAt(d) ?: break
            val index = GlimpseSchedule.clipFor(step, plan.size)
            val c = plan[index]
            // Gone with its surface: there is nothing of it on screen to hold on to.
            if (onScreen?.let { deckAt(it) } == null) onScreen = null
            // Its clip is over and the next is not there yet: hold the last picture.
            if (cued != d) onScreen?.let { deckAt(it)?.pause() }
            cue?.join()
            // Not made ready ahead (one player, or the second only just arrived): seek now.
            if (cued != d) deck.seek(c.startMs, patience)
            cued = null
            val before = deck.frames
            deck.start()
            if (!drew(deck, before) && onScreen != null && onScreen != d) {
                // Nothing to show for it. What is on screen stays, and the clip after it is tried.
                deck.pause()
                step++
                delay(TICK_MS)
                continue
            }
            show(d, index)
            // The other player stops only once this one is seen, so the switch has no gap. The one
            // that was on screen, not simply the other: Android's player answers a pause before it
            // was ever started with an error, and the second is often made ready just now.
            onScreen?.takeIf { it != d }?.let { deckAt(it)?.pause() }
            onScreen = d
            cue = null
            // The clip's clock starts at its first picture, so a slow seek does not eat it.
            val began = now()
            while (true) {
                val elapsed = now() - began
                within((elapsed.toFloat() / c.lengthMs).coerceIn(0f, 1f))
                // Looked at through the clip and not once: the second player is often still being
                // made as the first clip starts, and is wanted ready by its end.
                if (cue == null && deckAt(1) != null) {
                    val nd = GlimpseSchedule.cueFor(step, GlimpseSchedule.DECKS)
                    val nc = plan[GlimpseSchedule.clipFor(step + 1, plan.size)]
                    if (nd != null && nd != d) cue = launch { if (deckAt(nd)?.seek(nc.startMs, patience) == true) cued = nd }
                }
                if (elapsed >= c.lengthMs) break
                delay(TICK_MS)
            }
            step++
        }
    }

    private suspend fun drew(deck: GlimpseDeck, before: Int): Boolean {
        val asked = now()
        while (deck.frames == before) {
            if (now() - asked >= patience) return false
            delay(FRAME_LOOK_MS)
        }
        return true
    }

    companion object {
        const val TICK_MS = 50L
        private const val FRAME_LOOK_MS = 8L

        /** For a file here: one that takes longer plays from wherever its player is. */
        const val HERE_MS = 1_500L

        /** For a file on a drive in the local network. */
        const val DRIVE_MS = 8_000L
    }
}
