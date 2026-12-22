package dev.niccc2007.filet.readers.page

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * One open document as its page tells it: what [ReaderPage] reported, held for the screen.
 *
 * The same for every kind. A screen reads what its engine reports and leaves the rest alone.
 */
@Stable
class ReaderState internal constructor(private val bytes: DocBytes) {
    /** Something can be seen. */
    var shown by mutableStateOf(false)
        private set

    /** Pages, slides or a book's page numbers, and whether that is the final number. */
    var pages by mutableIntStateOf(0)
        private set
    var counted by mutableStateOf(false)
        private set

    /** A change asked for is taking long enough to say so. */
    var working by mutableStateOf(false)
        private set
    var place by mutableStateOf<ReaderMail.Place?>(null)
        private set
    var contents by mutableStateOf<List<ReaderMail.Entry>>(emptyList())
        private set
    var found by mutableStateOf<ReaderMail.Found?>(null)
        internal set
    var cell by mutableStateOf<ReaderMail.Cell?>(null)
    var book by mutableStateOf<ReaderMail.Book?>(null)
        private set
    var link by mutableStateOf<String?>(null)

    /** Why the document isn't on screen, or null. [lost] is the page itself giving up. */
    var failed by mutableStateOf<ReaderMail.Why?>(null)
        private set

    /** Asked for by the password dialogue. Trying again is a new page: see [attempt]. */
    var password: String? = null
        private set

    var onTap: (Float, Float) -> Unit = { _, _ -> }
    var onAsk: () -> Unit = {}
    var onTurned: (Int) -> Unit = {}
    var onPeek: (String) -> Unit = {}
    var onJumped: (String) -> Unit = {}

    internal var attempt by mutableIntStateOf(0)
        private set

    /** Let go of while Filet is out of sight, to be opened again at the same place. */
    internal var asleep by mutableStateOf(false)
    internal var page: ReaderPage? = null

    fun call(name: String, vararg args: Any?) {
        page?.call(name, *args)
    }

    /** What is on screen, for a picture of it. */
    val view: android.view.View? get() = page?.view

    /** Again from the start, with [password] if there is one. */
    fun retry(password: String? = this.password) {
        this.password = password
        shown = false
        counted = false
        failed = null
        attempt++
    }

    internal fun take(mail: ReaderMail) {
        when (mail) {
            is ReaderMail.Shown -> { pages = mail.pages; shown = true }
            is ReaderMail.Count -> { if (mail.pages > 0) pages = mail.pages; counted = mail.all; working = !mail.all }
            is ReaderMail.Place -> place = mail
            is ReaderMail.Contents -> contents = if (mail.more) (contents + mail.entries).take(ReaderMail.MOST_ENTRIES) else mail.entries
            is ReaderMail.Found -> found = mail
            is ReaderMail.Cell -> cell = mail
            is ReaderMail.Book -> book = mail
            is ReaderMail.Link -> link = mail.address
            is ReaderMail.Tap -> onTap(mail.x, mail.y)
            is ReaderMail.Ask -> onAsk()
            is ReaderMail.Peek -> onPeek(mail.text)
            is ReaderMail.Turned -> onTurned(mail.id)
            is ReaderMail.Jumped -> onJumped(mail.mark)
            is ReaderMail.Failed -> if (ends(mail, shown)) failed = mail.why
        }
    }

    /** The engine has gone quiet for too long: let go of it, as if it had said it failed. */
    fun giveUp() {
        page?.close()
        lost()
    }

    internal fun lost() {
        page = null
        failed = ReaderMail.Why.ENGINE
    }

    internal fun source() = bytes

    companion object {
        /** Whether [mail] is the end of the document on screen. One page or picture that fails leaves the rest readable. Pure. */
        fun ends(mail: ReaderMail.Failed, shown: Boolean): Boolean = !shown || mail.whole || mail.why != ReaderMail.Why.ENGINE
    }
}

/**
 * Reads [node] where it lies, by range, through the app's one file system.
 *
 * @param changed the file was saved since [node] was listed, so the length it says is no longer true.
 */
@Composable
fun rememberReader(node: VNode, changed: Boolean = false): ReaderState {
    val context = LocalContext.current
    return remember(node.path) {
        val vfs = FiletApp.graphOf(context).vfs
        // On the WebView's own thread, never the screen's: see [ReaderPage]'s client.
        ReaderState(DocBytes(if (node.size > 0 && !changed) node.size else -1L) { from ->
            runBlocking(Dispatchers.IO) { if (from > 0) vfs.openReadAt(node.path, from) else vfs.openRead(node.path) }
        })
    }
}

/**
 * The engine's page on screen.
 *
 * It holds the engine's memory for exactly as long as it is composed. Out of sight it is given back
 * when Android asks for memory, and opened again where it was.
 *
 * @param options for the page's start; read again for each start, so it carries the place reached.
 */
@Composable
fun ReaderView(state: ReaderState, start: String, ground: Color, modifier: Modifier = Modifier, options: () -> JSONObject) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    DisposableEffect(state, owner) {
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START && state.asleep) { state.asleep = false; state.retry() } }
        owner.lifecycle.addObserver(watch)
        val memory = object : android.content.ComponentCallbacks2 {
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) state.asleep = true
            }
        }
        context.applicationContext.registerComponentCallbacks(memory)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            context.applicationContext.unregisterComponentCallbacks(memory)
        }
    }
    if (state.asleep) return
    key(state, state.attempt) {
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                val frame = FrameLayout(ctx)
                frame.setBackgroundColor(ground.toArgb())
                runCatching {
                    ReaderPage(ctx, state.source(), start, options(), state::take) {
                        // Killed while nobody was looking is not a failure to show anyone.
                        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) state.lost() else state.asleep = true
                    }
                }.onSuccess { page ->
                    state.page = page
                    page.view.setBackgroundColor(ground.toArgb())
                    frame.addView(page.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    // A phone whose WebView is being updated, or has none, has no page to give.
                }.onFailure { frame.post { state.lost() } }
                frame
            },
            onRelease = {
                state.call("close")
                state.page?.close()
                state.page = null
            },
        )
    }
}

/** A colour as the pages' styles read it. */
internal fun Color.css(): String = "#%06X".format(toArgb() and 0xFFFFFF)
