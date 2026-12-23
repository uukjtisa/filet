package dev.niccc2007.filet.browser

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.unit.IntOffset
import dev.niccc2007.filet.ui.Motion
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.delay

/**
 * Folders opening and closing in a tree, animated: the rows a fold adds fade in, the rows it
 * takes away fade out, and the rows below slide to their new places. Quick, and only for a
 * fold - a folder opened or closed in place, or the rows of a folder just opened arriving in
 * place of its "Reading…" row. Anything else the list does - another folder, another sort, a
 * file deleted or arriving, Disk map settling its order - changes at once, as it always has.
 *
 * Bug identified here: the tree snapped when a folder opened or closed, the rows below jumping
 * a screen at a time, so it was hard to see what had opened and where the rest had gone.
 *
 * Decision: a row's way out is set by the last layout it was in, so a fold is drawn in two
 * steps. First the rows on screen are laid out once more, unchanged, with their animation armed;
 * the frame after, the fold goes in. That is two frames, well under 40 ms, between a tap and the
 * tree moving. Arming every row all the time would have been simpler and wrong: a folder left
 * for another, or a file deleted, would fade its rows out over the new ones.
 *
 * One per tree list, remembered by it. [rows] is read in composition, [settle] runs in an
 * effect keyed on the freshly flattened rows, and [armed] is read by each row for its specs.
 */
@Stable
internal class TreeMotion {
    /** What the list was flattened from, compared to tell a fold from any other change. */
    class Inputs(
        val cwd: VPath?,
        val top: List<VNode>,
        val open: Set<VPath>,
        val branches: Map<VPath, List<VNode>>,
        /** How many "Reading…" rows the flattened list held. */
        val reading: Int,
    )

    private var shown by mutableStateOf<List<TreeRow>>(emptyList())
    private var shownOf: Inputs? = null

    /** Whether the rows on screen animate into the next change. Read by each row. */
    var armed by mutableStateOf(false)
        private set

    /** Bumped by each [settle], so a superseded one never disarms the one after it. */
    private var generation = 0

    /**
     * The rows to draw for [fresh], flattened from [now]: the rows already on screen, a frame or
     * two longer, while [now] is a fold that [settle] is arming for; [fresh] otherwise.
     */
    fun rows(fresh: List<TreeRow>, now: Inputs, animate: Boolean): List<TreeRow> {
        val was = shownOf ?: return fresh
        // not a fold. no show
        if (!animate || !isFold(was, now)) return fresh
        return shown
    }

    /**
     * Puts [fresh] on screen: at once for any change but a fold; for a fold, after the rows on
     * screen have been laid out armed, and then disarmed once the animation has run.
     */
    suspend fun settle(fresh: List<TreeRow>, now: Inputs, animate: Boolean) {
        val turn = ++generation
        val was = shownOf
        val fold = animate && was != null && isFold(was, now)
        if (!fold) {
            shown = fresh
            shownOf = now
            armed = false
            return
        }
        try {
            armed = true
            // The first frame lays the unchanged rows out with `armed` read; the second is the
            // one that puts the fold in, so the rows leaving already know how to leave.
            withFrameNanos { }
            withFrameNanos { }
            shown = fresh
            shownOf = now
            // let the tree stop shaking
            delay(SETTLE_MS)
        } finally {
            if (generation == turn) armed = false
        }
    }

    companion object {
        /** The slide of the rows that move. Quick: a fold is a glance, not a show. */
        const val MOVE_MS = Motion.MID

        /** Rows leaving go quicker than rows arriving, so the two never read as one smear. */
        const val LEAVE_MS = Motion.FAST

        /** Long enough for the slowest of the three to finish before the rows are disarmed. */
        const val SETTLE_MS = MOVE_MS + 80L

        val fadeIn: FiniteAnimationSpec<Float> = tween(MOVE_MS, easing = Motion.Out)
        val move: FiniteAnimationSpec<IntOffset> = tween(MOVE_MS, easing = Motion.Out)
        val fadeOut: FiniteAnimationSpec<Float> = tween(LEAVE_MS, easing = Motion.Out)

        /** The inputs [rows] flattened into, with its "Reading…" rows counted. */
        fun inputsOf(
            cwd: VPath?,
            top: List<VNode>,
            open: Set<VPath>,
            branches: Map<VPath, List<VNode>>,
            rows: List<TreeRow>,
        ): Inputs = Inputs(cwd, top, open, branches, rows.count { it.loading })

        /**
         * Whether going from [was] to [now] is a fold: the same folder and the same rows at its
         * top, with a folder opened or closed under it, or a "Reading…" row replaced by what it
         * was reading. Same instances short-circuit, so a list that has not moved costs nothing.
         */
        fun isFold(was: Inputs, now: Inputs): Boolean {
            if (was.open === now.open && was.branches === now.branches && was.top === now.top && was.cwd == now.cwd) return false
            if (was.cwd != now.cwd) return false
            if (was.top !== now.top && was.top != now.top) return false
            if (was.open != now.open) return true
            if (was.branches === now.branches) return false
            // Only the branches moved. Animated only when a branch that was being read has
            // arrived: every other branch change is the folder's contents changing, or a sort.
            return now.reading < was.reading
        }
    }
}
