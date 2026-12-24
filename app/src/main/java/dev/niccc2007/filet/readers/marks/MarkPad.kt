package dev.niccc2007.filet.readers.marks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.docs.OfficeEditSession
import dev.niccc2007.filet.docs.OfficeMarks
import dev.niccc2007.filet.docs.PdfDoc
import dev.niccc2007.filet.docs.PdfMarks
import dev.niccc2007.filet.handlers.SaveChoice
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.handlers.SaveEditor
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.jobs.JobKind
import dev.niccc2007.filet.log.FiletLog
import dev.niccc2007.filet.readers.engine.DocMarking
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a kind of document can keep highlights: in the file itself, as its own programs do, or only in Filet. */
enum class MarkHome { WORD, SLIDES, PDF, FILET }

/**
 * The highlights of one open document: what the file has, what was made here, and Save.
 *
 * One for every reader. A screen gives it what a selection was and draws [shown]; everything made is kept
 * at once ([MarkStore]), and goes into the file only when Save is pressed.
 */
@Stable
class MarkPad internal constructor(private val vm: BrowserViewModel, node: VNode, val home: MarkHome, private val scope: CoroutineScope) {
    /** The file as it stands: read again after a Save, since its size and time are what a copy of it goes by. */
    var node by mutableStateOf(node)
        private set

    /** Highlights saved while the document was open. The picture on screen was drawn before, so they are drawn over it still. */
    internal var drawnHere by mutableStateOf<List<Mark>>(emptyList())

    private val store = FiletApp.graphOf(vm.appContext).marks

    var book by mutableStateOf(MarkBook())
        private set

    /** What the file itself has. */
    var inFile by mutableStateOf<List<Mark>>(emptyList())
        private set
    var ready by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set

    /** What counts the pages now, kept with each highlight made: see [Mark.by]. */
    internal var countedBy = ""

    /** Which highlight the bar is over, and where on the page: left, top, right, bottom in shares. */
    var open by mutableStateOf<Pair<String, FloatArray>?>(null)

    val shown: List<Mark> get() = book.shown(inFile)
    val canSave: Boolean get() = home != MarkHome.FILET
    val unsaved: Boolean get() = canSave && book.unsaved

    fun mark(id: String): Mark? = shown.firstOrNull { it.id == id }

    /** Whether the engine's own picture of the page has [m] in it. */
    internal fun isDrawn(m: Mark): Boolean = m.id.startsWith(FROM_FILE) && drawnHere.none { it.sameWords(m) } && inFile.any { it.id == m.id }

    /** The document as it was saved here. What is started again starts from this: its length is another than when it was listed. */
    internal var saved: ByteArray? = null
        private set

    internal suspend fun load(password: String?) {
        // A new password is a new file under the same name.
        withContext(Dispatchers.IO) { runCatching { vm.vfs.stat(node.path) }.getOrNull() }?.let { node = it }
        val kept = withContext(Dispatchers.IO) { store.of(node.path) }
        val file = withContext(Dispatchers.IO) { runCatching { read(password) }.getOrElse { emptyList() } }
        inFile = file
        book = kept
        ready = true
    }

    private suspend fun read(password: String?): List<Mark> = when (home) {
        MarkHome.FILET -> emptyList()
        // A page of text is parsed twice over for this, so a very large file shows its own only as the engine draws them.
        MarkHome.WORD, MarkHome.SLIDES -> if (node.size > OfficeEditSession.MAX_BYTES) emptyList() else OfficeMarks.read(session(bytes())).map { it.mark }
        MarkHome.PDF -> PdfDoc.source(vm.localCopy, node) { PdfMarks.read(it, password) } ?: emptyList()
    }

    private fun session(b: ByteArray) = OfficeEditSession.load(b, presentation = home == MarkHome.SLIDES)
    private suspend fun bytes(): ByteArray = withContext(Dispatchers.IO) { vm.vfs.openRead(node.path).use { it.readBytes() } }

    private fun keep(next: MarkBook) {
        book = next
        store.put(node.path, next)
    }

    /** What was selected, highlighted in the colour used last. Its id. */
    fun add(m: DocMarking): String {
        val id = "m" + java.lang.Long.toString(System.currentTimeMillis(), 36) + (book.mine.size % 10)
        val one = Mark(id, m.words, m.before, m.after, m.item, m.share, m.spot, last, lastUnder, at = System.currentTimeMillis(), label = m.label, by = countedBy)
        keep(book.with(one, m.over, inFile))
        return id
    }

    /** [m] with another colour, line or note. Its id, which one of the file's own changes by it. */
    fun change(m: Mark): String {
        last = m.hue
        lastUnder = m.under
        keep(book.with(m, emptyList(), inFile))
        return book.mine.lastOrNull { it.sameWords(m) }?.id ?: m.id
    }

    fun remove(id: String) {
        if (open?.first == id) open = null
        keep(book.without(id, inFile))
    }

    fun page(p: PageMark) = keep(book.paged(p.copy(at = System.currentTimeMillis())))
    fun counted(counts: String) = keep(book.counted(counts))

    /** The words of every highlight, in the order they are read, each with its note. */
    fun asText(): String = ordered.joinToString("\n\n") { m -> m.words.trim() + if (m.note.isBlank()) "" else "\n" + m.note.trim() }

    val ordered: List<Mark> get() {
        // A book's pages are counted in more ways than one, and its share of the text in only one.
        val find = placeOf ?: return shown.sortedWith(if (home == MarkHome.FILET) compareBy({ it.share }, { it.at }) else compareBy({ it.item }, { it.share }, { it.at }))
        return shown.map { it to (find(it) ?: Int.MAX_VALUE) }.sortedWith(compareBy({ it.second }, { it.first.at })).map { it.first }
    }

    /** Where a highlight is in the document's text, for one whose two views count its places differently. */
    internal var placeOf by mutableStateOf<((Mark) -> Int?)?>(null)

    // ── into the file ──

    private class Built(val bytes: ByteArray, val lost: List<Mark>, val check: (ByteArray) -> Unit)

    private suspend fun built(password: String?): Built = withContext(Dispatchers.Default) {
        val add = book.mine
        val gone = book.gone
        if (home == MarkHome.PDF) {
            if (node.size > PdfDoc.MAX_REWRITE) error("This PDF is too large to save highlights into on this phone.")
            val was = PdfDoc.source(vm.localCopy, node) { s -> ByteArray(s.size.toInt()).also { s.read(0, it, 0, it.size) } } ?: error("This PDF could not be read.")
            val src = dev.niccc2007.filet.docs.ByteArrayPdf(was)
            // They are named by number, and a file changed since by something else may have given that number away.
            val has = PdfMarks.read(src, password)
            val off = gone.filter { g -> has.any { it.id == g.id && it.spot == g.spot } }
            val out = was + PdfMarks.tail(src, password, add, off.mapNotNull { it.id.removePrefix(FROM_FILE).toIntOrNull() }.toSet(), System.currentTimeMillis())
            val want = has.size - off.size + add.size
            Built(out, emptyList()) { back -> check(PdfMarks.read(dev.niccc2007.filet.docs.ByteArrayPdf(back), password).size == want) { "The new copy did not hold the highlights, so the original was kept." } }
        } else {
            val was = bytes()
            val r = OfficeMarks.save(session(was), add, gone, System.currentTimeMillis())
            Built(r.bytes, r.lost) { back -> session(back) }
        }
    }

    /** Over the file, or into [to]. [done] is given the file they went into. */
    fun save(password: String?, to: VPath?, done: (VNode) -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            val job = vm.ledger.start("Saving highlights", (to ?: node.path).name, kind = JobKind.SAVE)
            runCatching {
                val b = built(password)
                // Not cut off by leaving the screen: stopped half way the original would be left under another name.
                val made = withContext(NonCancellable) {
                    if (to == null) { vm.replaceVerified(node, b.bytes, b.check); vm.vfs.stat(node.path) ?: node } else vm.writeNew(to, b.bytes, b.check)
                }
                val left = if (b.lost.isEmpty()) "" else "${b.lost.size} could not be placed and stay in Filet."
                if (to == null) {
                    // What went in is the file's now. What didn't find its words is still ours.
                    this@MarkPad.node = made
                    if (home != MarkHome.PDF) saved = b.bytes
                    drawnHere = drawnHere + book.mine
                    keep(book.saved().copy(mine = b.lost))
                    inFile = withContext(Dispatchers.IO) { runCatching { read(password) }.getOrDefault(inFile) }
                }
                vm.ledger.finish(job)
                // The job's own notice says it was saved. Only what it can't know is worth another.
                if (left.isNotEmpty()) vm.toast(left)
                done(made)
            }.onFailure {
                FiletLog.w("marks", "not saved: ${it.message}")
                val why = if (it is IllegalStateException) it.message ?: "The highlights could not be saved." else "Could not save: " + dev.niccc2007.filet.ops.FileOperations.readable(it)
                vm.ledger.fail(job, why)
                vm.toast(why)
            }
            saving = false
        }
    }

    /** The document with what was taken off it here taken off, or null when nothing was: the engine draws the file's own highlights itself. */
    internal suspend fun without(): ByteArray? {
        val gone = book.gone
        if (gone.isEmpty() || home != MarkHome.WORD && home != MarkHome.SLIDES) return null
        return withContext(Dispatchers.Default) { runCatching { OfficeMarks.save(session(bytes()), emptyList(), gone, 0L).bytes }.getOrNull() }
    }

    private companion object {
        const val FROM_FILE = "f:"

        /** The colour used last, for the next one: the same in every document. */
        var last = Hue.YELLOW
        var lastUnder = false
    }
}

@Composable
fun rememberMarks(vm: BrowserViewModel, node: VNode, home: MarkHome, password: String? = null): MarkPad {
    val scope = rememberCoroutineScope()
    val pad = remember(node.path) { MarkPad(vm, node, home, scope) }
    LaunchedEffect(pad, password) { pad.load(password) }
    return pad
}

/** Save, on the bar of a document that can hold them. Dim while there is nothing new, and says so. */
@Composable
internal fun MarkSave(vm: BrowserViewModel, pad: MarkPad, password: String? = null, onSaved: () -> Unit = {}) {
    if (!pad.canSave) return
    if (!pad.unsaved) return ViewerAction(FiletIcons.Save, "Save highlights", quiet = true) { vm.toast(if (pad.shown.isEmpty()) "No highlights to save yet" else "Already saved") }
    val blocked = vm.writeBlockReason(pad.node.path.parent)
    SaveChoice(
        vm, SaveEditor.MARKS, "Save highlights", enabled = pad.ready && !pad.saving,
        replaceDetail = if (blocked == null) (if (pad.home == MarkHome.PDF) "Other PDF readers show them too" else if (pad.home == MarkHome.SLIDES) "PowerPoint and LibreOffice show them too" else "Word and LibreOffice show them too") else null,
        newDetail = "This one stays as it is",
        onReplace = { pad.save(password, null) { onSaved() } },
        onNew = { vm.chooseSaveAs(pad.node, pad.node.extension) { to -> pad.save(password, to) { } } },
    )
}
