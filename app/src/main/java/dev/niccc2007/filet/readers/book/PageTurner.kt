package dev.niccc2007.filet.readers.book

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.page.ReaderState
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Turns a book's pages, under a finger or by itself.
 *
 * The engine only ever changes the page at once. So a picture is taken of the page being left and
 * laid over it, the engine turns underneath, and what is seen turning is the picture: its front
 * going, or the page beneath coming into view where it was. A turn let go of too early is turned back
 * underneath before the picture is taken away.
 *
 * One turn at a time. A tap during one finishes it and starts the next, so quick taps all count.
 */
@Stable
internal class PageTurner(private val state: ReaderState, private val activity: Activity?, private val scope: CoroutineScope) {

    /**
     * @param shot the page as it was. @param way 1 on, -1 back, in reading order.
     * @property arrived the page asked for is there, under the picture.
     */
    class Turn(val shot: ImageBitmap, val way: Int, val turning: Turning, val two: Boolean) {
        var arrived by mutableStateOf(false)
    }

    var turn by mutableStateOf<Turn?>(null)
        private set

    /** What lies over the page is out of the way for the moment its picture is taken. */
    var hiding by mutableStateOf(false)
        private set

    /** Something lies over the page: the bars, the way back, the card. Set by the screen. */
    var covered = false

    // The page as it was before anything lay over it, and which page that was.
    private var kept: Bitmap? = null
    private var keptAs: Any? = null

    /** Takes the picture of the page called [name] ahead, while nothing lies over it, for a turn begun with the bars up. */
    suspend fun keep(name: Any) {
        if (covered || turn != null || keptAs == name) return
        val b = picture(kept) ?: return
        kept = b
        keptAs = name
    }

    /** The page now on screen, as [keep] calls it. */
    var name: Any? = null

    /** How far it has come, read only while drawing. */
    var over by mutableFloatStateOf(0f)

    val busy: Boolean get() = job?.isActive == true

    private var job: Job? = null
    private var starting: Deferred<Turn?>? = null

    // Which turn is the latest: one overtaken while its picture was being taken still turns the page, unseen.
    private var latest = 0

    // Which way the engine still has to be turned back, for a turn let go of too early.
    private var owed = 0
    private var way = 0
    private var ids = 0
    private val waiting = HashMap<Int, CompletableDeferred<Unit>>()
    private var spare: Bitmap? = null

    fun turned(id: Int) {
        waiting.remove(id)?.complete(Unit)
    }

    private fun can(way: Int): Boolean = state.place?.let { if (way > 0) !it.end else !it.top } == true

    private fun ask(way: Int): CompletableDeferred<Unit> {
        val id = ++ids
        return CompletableDeferred<Unit>().also { waiting[id] = it; state.ask(DocOrder.Turn(way, id)) }
    }

    /** A finger has begun to turn: true when there is a page to turn to. */
    fun begin(way: Int, turning: Turning, two: Boolean): Boolean {
        if (!can(way)) return false
        val clearing = turn != null
        finish()
        over = 0f
        this.way = way
        val mine = latest
        starting = scope.async { start(way, turning, two, mine, clearing) }
        return true
    }

    // turn the damn page
    private suspend fun start(way: Int, turning: Turning, two: Boolean, mine: Int, clearing: Boolean): Turn? {
        // The turn before it has to be off the screen, or it would be in this one's picture.
        if (clearing) repeat(2) { withFrameNanos { } }
        val shot = if (mine == latest) shot() else null
        val t = if (shot != null && mine == latest) Turn(shot.asImageBitmap(), way, turning, two) else null
        if (t != null) {
            turn = t
            // The picture has to be up before the page under it changes.
            repeat(2) { withFrameNanos { } }
        }
        val came = ask(way)
        scope.launch { withTimeoutOrNull(ARRIVAL_MS) { came.await() }; t?.arrived = true }
        return t
    }

    /** The finger is off: over it goes, or back it falls. */
    fun release(goes: Boolean) {
        val began = starting ?: return
        if (!goes) owed = way
        job = scope.launch {
            val t = began.await()
            if (t == null) {
                if (!goes) settle()
                return@launch
            }
            // Coming in from the side, it has to be there before it can come.
            if (t.way < 0 && t.turning == Turning.SLIDE) withTimeoutOrNull(PATIENCE_MS) { while (!t.arrived) withFrameNanos { } }
            run(t, if (goes) 1f else 0f)
            if (!goes) withTimeoutOrNull(PATIENCE_MS) { settle()?.await() }
            else withTimeoutOrNull(ARRIVAL_MS) { while (!t.arrived) withFrameNanos { } }
            if (turn === t) turn = null
        }
    }

    /** Turns the engine back where a turn was taken back, once. */
    private fun settle(): CompletableDeferred<Unit>? {
        val back = owed
        owed = 0
        return if (back == 0) null else ask(-back)
    }

    /** A turn by itself: a tap, a volume key. */
    fun go(way: Int, turning: Turning, two: Boolean) {
        if (!can(way)) return
        if (turning == Turning.INSTANT || turning == Turning.SCROLL) { finish(); ask(way); return }
        if (begin(way, turning, two)) release(goes = true)
    }

    /** Whatever is turning is over now. */
    fun finish() {
        latest++
        settle()
        job?.cancel()
        job = null
        starting = null
        turn = null
    }

    private suspend fun run(t: Turn, to: Float) {
        val from = over
        val ms = TurnRule.lasts(t.turning, t.two, from, to)
        val began = withFrameNanos { it }
        while (true) {
            val k = withFrameNanos { (it - began) / 1_000_000f / ms }
            over = from + (to - from) * TurnRule.ease(k)
            if (k >= 1f) break
        }
        over = to
    }

    private suspend fun shot(): Bitmap? {
        if (!covered) return picture(spare).also { spare = it }
        kept?.takeIf { keptAs == name && it.width == state.view?.width && it.height == state.view?.height }?.let { return it }
        // Come to with the bars up, so never seen without them: they step aside for two frames.
        hiding = true
        try {
            repeat(2) { withFrameNanos { } }
            return picture(spare).also { spare = it }
        } finally {
            hiding = false
        }
    }

    /** The page as it is on the screen, into [into] where it fits. Null where it can't be taken; the turn is then at once. */
    private suspend fun picture(into: Bitmap?): Bitmap? {
        val view = state.view ?: return null
        val window = activity?.window ?: return null
        if (view.width <= 0 || view.height <= 0 || !view.isAttachedToWindow) return null
        val at = IntArray(2).also(view::getLocationInWindow)
        val bitmap = into?.takeIf { it.width == view.width && it.height == view.height } ?: Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val ok = withTimeoutOrNull(PICTURE_MS) {
            suspendCancellableCoroutine { on ->
                runCatching {
                    PixelCopy.request(window, Rect(at[0], at[1], at[0] + view.width, at[1] + view.height), bitmap, { r -> if (on.isActive) on.resume(r == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
                }.onFailure { if (on.isActive) on.resume(false) }
            }
        }
        // Late, it may still be written to: not one to use again.
        return if (ok == true) bitmap else null
    }

    private companion object {
        const val PATIENCE_MS = 4_000L

        /** A page still being taken out of a slow archive: an empty page with a ring stands there until it comes. */
        const val ARRIVAL_MS = 30_000L
        const val PICTURE_MS = 250L
    }
}
