package dev.niccc2007.filet.readers.pdf

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.readers.engine.DocOrder
import dev.niccc2007.filet.readers.engine.DocReport
import dev.niccc2007.filet.readers.engine.DocStart
import dev.niccc2007.filet.readers.page.DocBytes
import dev.niccc2007.filet.readers.page.ReaderState
import dev.niccc2007.filet.readers.page.WebEngine
import dev.niccc2007.filet.vfs.VNode
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The words of an open PDF: what a long press selects and Search finds.
 *
 * Android draws the pages and, on most phones, tells nobody what is written on them. So the file is
 * read a second time, by PDF.js in the readers' locked page, and only for its words. That page is
 * started by the first long press or search and not before: opening a PDF costs nothing more than it did.
 *
 * A file can be built to keep any reader busy for ever. The page gives up by itself on one that takes too
 * long; [stuck] is for a page that can't even do that. Either way the page is let go of and the file
 * counts as having no words, which is said in the log without its name.
 */
@Stable
internal class PdfText(private val context: Context, val state: ReaderState, private val password: String?) {
    private var started = false
    private val waiting = ArrayList<DocOrder>()

    /** The last thing asked of the page, until it is known to answer still. */
    private var open: DocOrder? = null

    /** Nothing can be had from it any more. */
    var over by mutableStateOf(false)
        private set

    /** Asked for and not there yet. */
    var starting by mutableStateOf(false)
        private set

    /** The page being read, for a search to begin at. */
    var here: () -> Int = { 0 }

    /** Counts the orders, so that each is seen to be answered. */
    var asked by mutableStateOf(0)
        private set

    fun ask(order: DocOrder) {
        val o = if (order is DocOrder.Find) order.copy(from = here()) else order
        if (over) return none(o)
        if (!started) {
            if (o !is DocOrder.Hold && o !is DocOrder.Pictures && (o !is DocOrder.Find || o.words.isEmpty())) return
            start()
        }
        if (over) return none(o)
        if (state.shown) { state.page?.ask(o); if (o !is DocOrder.Pictures) open = o } else waiting += o
        asked++
    }

    private fun none(o: DocOrder) {
        if (o is DocOrder.Hold) state.onWordless(DocReport.Wordless(o.page, read = false))
        if (o is DocOrder.Find && o.words.isNotEmpty()) state.found = DocReport.Found(0, 0, more = false)
    }

    private fun start() {
        started = true
        starting = waiting.none { it is DocOrder.Pictures }
        runCatching { WebEngine.open(context, state.source(), DocStart.Pdf(password), watch = false, state::take) { giveUp("its process ended") } }
            .onSuccess { state.page = it }
            .onFailure { FiletLog.w("reader", "the words of a pdf could not be asked for", it); giveUp("no page could be made") }
    }

    fun ready() {
        starting = false
        waiting.toList().also { waiting.clear() }.forEach { state.page?.ask(it) }
    }

    fun giveUp(why: String) {
        // some pdfs just want to watch you suffer
        if (over) return
        over = true
        starting = false
        // pdf was a mistake
        FiletLog.w("reader", "the words of a pdf are not to be had: $why")
        state.page?.close()
        state.page = null
        state.spots = null
        state.hit = null
        (waiting + listOfNotNull(open)).also { waiting.clear(); open = null }.forEach(::none)
    }

    /** Whether the page still answers at all: a script that never ends keeps its own clock from ringing. */
    suspend fun stuck(): Boolean {
        val page = state.page ?: return false
        val heard = CompletableDeferred<Unit>()
        page.picked { heard.complete(Unit) }
        return (withTimeoutOrNull(ANSWER_MS) { heard.await() } == null).also { if (!it) open = null }
    }

    fun close() {
        state.gate = null
        state.page?.close()
        state.page = null
    }

    companion object {
        /** Longer than the page's own patience, which ends first when it can. */
        const val START_MS = 25_000L
        // 12 seconds for a pdf to find its words
        const val ANSWER_MS = 12_000L
    }
}

/** @param bytes the file as it was just rewritten, or null for the one that lies at [node]. */
@Composable
internal fun rememberPdfText(node: VNode, bytes: ByteArray?, password: String?): PdfText {
    val context = LocalContext.current
    val text = remember(node.path, bytes, password) {
        val vfs = FiletApp.graphOf(context).vfs
        val source = if (bytes != null) {
            DocBytes(bytes.size.toLong()) { from -> ByteArrayInputStream(bytes, from.toInt(), bytes.size - from.toInt()) }
        } else {
            // On the WebView's own thread, never the screen's.
            DocBytes(node.size.takeIf { it > 0 } ?: -1L) { from -> runBlocking(Dispatchers.IO) { if (from > 0) vfs.openReadAt(node.path, from) else vfs.openRead(node.path) } }
        }
        val state = ReaderState(source)
        PdfText(context, state, password).also { state.gate = it::ask }
    }
    DisposableEffect(text) { onDispose { text.close() } }
    LaunchedEffect(text, text.state.shown) { if (text.state.shown) text.ready() }
    LaunchedEffect(text, text.state.failed) { text.state.failed?.let { text.giveUp(it.name.lowercase()) } }
    LaunchedEffect(text, text.starting) { if (text.starting) { delay(PdfText.START_MS); text.giveUp("it took too long to open") } }
    LaunchedEffect(text, text.asked) { if (text.asked > 0 && text.state.shown && text.stuck()) text.giveUp("the page stopped answering") }
    return text
}
