package dev.niccc2007.filet.browser

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import dev.niccc2007.filet.vfs.VNode

/**
 * What happens after a long press fires on a file, wherever it was pressed: a row, a tile, or one
 * of Disk map's boxes. Select or peek, then a drag to a drop target, or the menu when the finger
 * stays. One owner, so a box held in Disk map does exactly what its row does.
 *
 * Decision: the gesture's detection stays with the caller (a row's own detector, the boxes' one
 * detector for the whole map) and only the decisions live here. The boxes are drawn on one canvas,
 * so they cannot each carry a row's modifier; before this class the only way to give them the
 * row's hold was a second copy of it, which drifts.
 *
 * The callbacks are read through [State]s, live: a row's `pointerInput` is keyed on its path, so
 * scrolling recycles the composable and hands it new callbacks while the launched block keeps the
 * old ones - the same freeze that killed pinch-to-zoom and tab dragging. Caught by
 * tools/check-deadswitch.mjs rather than by anybody noticing a misplaced drag ghost.
 */
internal class HoldDrag(
    private val pane: PaneController,
    private val vm: BrowserViewModel,
    private val registry: DropRegistry,
    private val ghost: State<(Offset?) -> Unit>,
    private val heldStill: State<(VNode, Offset, LongPressAction) -> Unit>,
    /**
     * A grid tile's peek: a hold with nothing selected lifts the tile (see `TilePeek`) instead of
     * selecting it. Null for list rows, whose hold still selects. The finger moving after the
     * peek has opened puts it away and becomes the drag it always was, so dragging out of a grid
     * still works; with a selection running, a hold does exactly what it did.
     */
    private val peek: State<((VNode) -> Unit)?>,
    private val unpeek: State<() -> Unit>,
    /** What a fresh hold on this thing is set to do (#34). See `onHeldStill` for the rest of it. */
    private val hold: State<(VNode) -> TapDo>,
) {
    private var node: VNode? = null
    private var peeking = false
    private var pointer = Offset.Zero

    /**
     * How far the finger has travelled since the long press, in pixels.
     *
     * Not a boolean any more. `moved` used to be set true by the FIRST onDrag callback, and
     * `detectDragGesturesAfterLongPress` fires that for a one-pixel twitch - which a finger
     * resting on glass always produces. So a long press that never went anywhere counted as
     * a drag, the drop landed on the folder the file was already in, and the answer to
     * press-and-hold was "Make a copy here?".
     *
     * A distance with a threshold tells the two apart the way a person means them: holding
     * still is the menu, going somewhere is a drag.
     */
    private var travelled = 0f
    private var pressAction = LongPressAction.MENU

    /** The long press fired on [pressed], the finger at [at] in root coordinates. */
    fun start(pressed: VNode, at: Offset) {
        node = pressed
        travelled = 0f
        pointer = at
        // What a long press means depends on what is already selected. Decided by
        // `longPressAction` rather than inline, because a press that quietly does the other thing
        // reads as the app ignoring you. Kept for the release, which must judge by what the press
        // FOUND rather than what it changed. Against `selectionNow`, so a pick's hold extends a
        // range as this does.
        pressAction = pane.holdAction(pressed.path)
        // A fresh press does what Hold is set to; with a selection running it extends or asks
        // about it, whatever the set says.
        val does = if (pressAction == LongPressAction.MENU) hold.value(pressed) else TapDo.SELECT
        val lift = peek.value
        if (lift != null && does == TapDo.PEEK) {
            // Set to peek: the peek, and no drag yet.
            peeking = true
            lift(pressed)
            return
        }
        // is it a drag or a sleepy finger
        when (pressAction) {
            LongPressAction.EXTEND -> pane.extendSelectionTo(pressed)
            // Select picks it up; Menu selects it for the menu that opens when the finger stays.
            // Anything else leaves the selection alone.
            LongPressAction.MENU -> if (does == TapDo.SELECT || does == TapDo.MENU) pane.selectOnly(pressed)
            LongPressAction.MENU_FOR_SELECTION -> Unit
        }
        val items = pane.selectedNodes().ifEmpty { listOf(pressed) }
        vm.beginDrag(items, pane.id)
        ghost.value(pointer)
    }

    /** The finger moved by [delta] pixels; [slop] is the platform's touch slop. */
    fun move(delta: Offset, slop: Float) {
        val pressed = node ?: return
        travelled += kotlin.math.hypot(delta.x, delta.y)
        pointer += delta
        if (peeking) {
            // Moving after the peek opened is a drag after all: put the peek away and pick the
            // tile up, the way the hold did before it peeked.
            if (travelled > slop * 2f) {
                peeking = false
                unpeek.value()
                pane.selectOnly(pressed)
                vm.beginDrag(listOf(pressed), pane.id)
                ghost.value(pointer)
            }
        } else {
            ghost.value(pointer)
            vm.dragOver(registry.hitTest(pointer))
        }
    }

    /** The finger lifted. */
    fun end(slop: Float) {
        val pressed = node ?: return
        // Lifted without going anywhere: the peek stays up with its menu.
        if (peeking) {
            peeking = false
            return
        }
        ghost.value(null)
        // Move or copy is the plan's call, not the caller's - same volume moves, a different one
        // copies, exactly as a desktop file manager does. Measured against a real distance rather
        // than against any movement at all. Twice the touch slop: far enough that a resting
        // finger never reaches it, near enough that a deliberate short drag onto the folder beside
        // this one still counts.
        if (travelled > slop * 2f) {
            vm.endDrag()
        } else {
            // Long-pressed and held STILL. That is the right-click gesture, and it is free: the
            // drag detector already had to tell the two apart to know whether a drop happened.
            // Press and move drags, press and hold opens the menu - which is what press-and-hold
            // means everywhere else on a touchscreen.
            vm.cancelDrag()
            heldStill.value(pressed, pointer, pressAction)
        }
    }

    fun cancel() {
        if (peeking) {
            peeking = false
        } else {
            ghost.value(null)
            vm.cancelDrag()
        }
    }
}
