package dev.niccc2007.filet.readers.page

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.readers.DocEngines
import dev.niccc2007.filet.readers.ReaderClock
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocPage
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocStart
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * One open document as its engine tells it: what a [DocPage] reported, held for the screen.
 *
 * The same for every kind. A screen reads what its engine reports and leaves the rest alone.
 */
@Stable
class ReaderState internal constructor(internal val bytes: DocBytes, internal val clock: ReaderClock? = null) {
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
    var place by mutableStateOf<DocReport.Place?>(null)
        private set
    var contents by mutableStateOf<List<DocReport.Entry>>(emptyList())
        private set
    var found by mutableStateOf<DocReport.Found?>(null)
        internal set
    /** What is selected, and what was found, on pages the app draws itself. */
    var spots by mutableStateOf<DocReport.Spots?>(null)
        internal set
    var hit by mutableStateOf<DocReport.Spots?>(null)
        internal set

    /** What is selected on the page, or null. */
    var picked by mutableStateOf<DocReport.Picked?>(null)
        internal set

    /** The highlight that was tapped, until something else is. */
    var marked by mutableStateOf<DocReport.Marked?>(null)

    /** Where the pictures of a PDF's pages are, by page, as far as they were asked for. */
    val pictures = androidx.compose.runtime.mutableStateMapOf<Int, List<DocReport.Spots.Box>>()

    /** Told by a book once its sheets are counted. */
    var onSheets: (String) -> Unit = {}

    var cell by mutableStateOf<DocReport.Cell?>(null)
    var book by mutableStateOf<DocReport.Book?>(null)
        private set
    var link by mutableStateOf<String?>(null)

    /** Why the document isn't on screen, or null. [lost] is the page itself giving up. */
    var failed by mutableStateOf<DocReport.Why?>(null)
        private set

    /** Asked for by the password dialogue. Trying again is a new page: see [attempt]. */
    var password: String? = null
        private set

    var onTap: (Float, Float) -> Unit = { _, _ -> }
    var onAsk: () -> Unit = {}
    var onTurned: (Int) -> Unit = {}
    var onPeek: (String) -> Unit = {}
    var onJumped: (String) -> Unit = {}
    var onWordless: (DocReport.Wordless) -> Unit = {}

    internal var attempt by mutableIntStateOf(0)
        private set

    /** Let go of while Filet is out of sight, to be opened again at the same place. */
    internal var asleep by mutableStateOf(false)
    internal var page: DocPage? = null

    /** Takes the orders in place of the page, for one that is only there once it is needed. */
    internal var gate: ((DocOrder) -> Unit)? = null

    fun ask(order: DocOrder) {
        gate?.invoke(order) ?: page?.ask(order)
    }

    /** Hands over what is selected, as text. */
    fun text(then: (String) -> Unit) { page?.picked(then) ?: then("") }

    /** Hands over what is selected, as a highlight keeps it. */
    fun marking(then: (dev.niccc2007.filet.readers.engine.DocMarking?) -> Unit) { page?.marking(then) ?: then(null) }

    /** What is on screen, for a picture of it. */
    val view: android.view.View? get() = page?.view

    /** Again from the start, with [password] if there is one. */
    fun retry(password: String? = this.password) {
        this.password = password
        shown = false
        counted = false
        picked = null
        marked = null
        failed = null
        attempt++
    }

    internal fun take(mail: DocReport) {
        when (mail) {
            is DocReport.Shown -> { pages = mail.pages; shown = true }
            is DocReport.Count -> { if (mail.pages > 0) pages = mail.pages; counted = mail.all; working = !mail.all }
            // The page moved under it: the bar over a highlight has nothing to stand by any more.
            is DocReport.Place -> { if (place?.let { it.item != mail.item || it.whole != mail.whole } == true) marked = null; place = mail }
            is DocReport.Marked -> marked = mail
            is DocReport.Sheets -> onSheets(mail.counts)
            is DocReport.Contents -> contents = if (mail.more) (contents + mail.entries).take(ReaderMail.MOST_ENTRIES) else mail.entries
            is DocReport.Found -> found = mail
            is DocReport.Cell -> cell = mail
            is DocReport.Picked -> { marked = null; picked = if (mail.moving) picked?.copy(moving = true) else mail; if (mail.kind != DocReport.Picked.Kind.TEXT) cell = null }
            is DocReport.Unpicked -> picked = null
            is DocReport.Spots -> { val s = mail.takeIf { it.boxes.isNotEmpty() }; if (mail.found) hit = s else spots = s }
            is DocReport.Pictures -> pictures[mail.page] = mail.boxes
            is DocReport.Wordless -> onWordless(mail)
            is DocReport.Book -> book = mail
            is DocReport.Link -> link = mail.address
            is DocReport.Tap -> onTap(mail.x, mail.y)
            is DocReport.Ask -> onAsk()
            is DocReport.Peek -> onPeek(mail.text)
            is DocReport.Turned -> onTurned(mail.id)
            is DocReport.Jumped -> onJumped(mail.mark)
            is DocReport.Took -> clock?.took(mail, pages)
            is DocReport.Pan -> clock?.pan(mail)
            is DocReport.Stopped -> clock?.stopped(mail)
            is DocReport.Failed -> {
                val over = ends(mail, shown)
                // Always, whether it ends the document or not: the page is the only one that knows why.
                FiletLog.w("reader", (if (over) "the document can't be shown" else "a part of the document can't be shown") + ": ${mail.why}, ${mail.detail.ifEmpty { "no reason given" }}")
                if (over) failed = mail.why
            }
        }
    }

    /** The engine has gone quiet for too long: let go of it, as if it had said it failed. */
    fun giveUp() {
        page?.close()
        lost()
    }

    internal fun lost() {
        FiletLog.w("reader", "the engine is gone: its process ended, it went quiet, or it could not start")
        page = null
        failed = DocReport.Why.ENGINE
    }

    internal fun source() = bytes

    companion object {
        /** Whether [mail] is the end of the document on screen. One page or picture that fails leaves the rest readable. Pure. */
        fun ends(mail: DocReport.Failed, shown: Boolean): Boolean = !shown || mail.whole || mail.why != DocReport.Why.ENGINE
    }
}

/**
 * Reads [node] where it lies, by range, through the app's one file system.
 *
 * @param bytes what the engine is given instead of the file itself: a comic out of its archive.
 * @param changed the file was saved since [node] was listed, so the length it says is no longer true.
 */
@Composable
fun rememberReader(node: VNode, changed: Boolean = false, bytes: DocBytes? = null): ReaderState {
    val context = LocalContext.current
    return remember(node.path) {
        val vfs = FiletApp.graphOf(context).vfs
        val clock = ReaderClock(ReaderClock.kind(node.name, node.size))
        if (bytes != null) return@remember ReaderState(bytes, clock)
        // On the WebView's own thread, never the screen's: see [ReaderPage]'s client.
        ReaderState(DocBytes(if (node.size > 0 && !changed) node.size else -1L) { from ->
            runBlocking(Dispatchers.IO) { if (from > 0) vfs.openReadAt(node.path, from) else vfs.openRead(node.path) }
        }, clock)
    }
}

/**
 * The engine's page on screen.
 *
 * It holds the engine's memory for exactly as long as it is composed. Out of sight it is given back
 * when Android asks for memory, and opened again where it was.
 *
 * @param draw what kind of document it is, for `DocEngines` to pick the engine by.
 * @param start read again for each start, so it carries the place reached.
 */
@Composable
fun ReaderView(state: ReaderState, draw: DocEngines.Draw, ground: Color, modifier: Modifier = Modifier, start: () -> DocStart) {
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
        // Nothing said and nothing shown is the one way of failing that would leave no trace.
        LaunchedEffect(Unit) {
            delay(QUIET_MS)
            // it's been quiet for a while. suspicious
            if (!state.shown && state.failed == null) FiletLog.w("reader", "${QUIET_MS / 1000} s on, nothing is on the screen yet")
        }
        // Bug identified here: started again, the new page was already in [ReaderState.page] when the old one was let go
        // of, and the new one was closed in its place. Nothing came after that. Each lets go of its own.
        val own = remember { arrayOfNulls<DocPage>(1) }
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                val frame = FrameLayout(ctx)
                frame.setBackgroundColor(ground.toArgb())
                state.clock?.asking()
                runCatching {
                    DocEngines.engineFor(draw).open(ctx, state.source(), start(), watch = FiletLog.verbose, state::take) {
                        // Killed while nobody was looking is not a failure to show anyone.
                        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) state.lost() else state.asleep = true
                    }
                }.onSuccess { page ->
                    own[0] = page
                    state.page = page
                    page.view.setBackgroundColor(ground.toArgb())
                    frame.addView(page.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    // A phone whose WebView is being updated, or has none, has no page to give.
                }.onFailure {
                    FiletLog.w("reader", "the engine could not start", it)
                    frame.post { state.lost() }
                }
                frame
            },
            onRelease = {
                own[0]?.close()
                if (state.page === own[0]) state.page = null
                // Whoever closes a document often opens the next one. Not while this one is only starting over.
                if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) DocEngines.expect(context.applicationContext, draw)
            },
        )
    }
}

/** How long a document may take before the log says that it does. */
private const val QUIET_MS = 20_000L

/** A colour as the pages' styles read it. */
internal fun Color.css(): String = "#%06X".format(toArgb() and 0xFFFFFF)
