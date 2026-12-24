package dev.niccc2007.filet.handlers

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import dev.niccc2007.filet.settings.ViewerOptionEntries
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.docs.MarkdownPageActions
import dev.niccc2007.filet.docs.ReadingSpot
import dev.niccc2007.filet.docs.ReadingSpots
import dev.niccc2007.filet.docs.SaveSpotOnLeave
import dev.niccc2007.filet.docs.SpotCard
import dev.niccc2007.filet.docs.SpotKind
import dev.niccc2007.filet.docs.rememberSavedSpot
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Above this, a text editor is the wrong tool and the hex viewer is the right one. */
/** Up to this many characters, a text the same length as the file is compared to it outright. */
private const val SAME_TEXT_CHARS = 1_000_000

internal const val MAX_EDIT_BYTES = dev.niccc2007.filet.text.big.BigText.MAX_WHOLE_BYTES

/**
 * The code editor, on sora-editor (LGPL-2.1, linked as an unmodified binary dependency).
 *
 * sora is here for the parts that are genuinely hard: virtualised rendering of a 40,000-line
 * file, selection handles, undo history, incremental search. The syntax colouring is Filet's
 * own ([FiletLanguage]) because the alternative is shipping and maintaining a TextMate
 * grammar per file type to produce four colours.
 *
 * ## Markdown and HTML: one switch between the page and its source
 *
 * A Markdown file has a rendered form, and the renderer existed - the document reader's - with
 * nothing in the editor reaching it. So editing a README was writing
 * blind: save, close, open it in the reader, look, come back, and every one of those trips
 * cost the undo history. Now one button flips between them, in this screen.
 *
 * Rendered from the editor's BUFFER, never from the file on disk - the point is to see the
 * edit before it is saved. And the editor stays composed underneath the page, hidden, so
 * flipping back finds the same editor: unsaved text, caret and undo history all intact.
 * Rebuilding it from a string on every flip would keep the words and lose everything else.
 *
 * HTML gets the same switch, and its page is the HTML viewer's own (`HtmlPage`): scripts run,
 * nothing leaves the phone, and the page reads only its own folder. The buffer is served in
 * place of the file and every asset beside it comes from the folder as usual. The page is torn
 * down on the way back to the source, so its timers do not run on behind the editor.
 *
 * @param startRendered open on the page rather than the source - how the document reader hands
 *   a Markdown file over, so there is one screen with one switch rather than a reader and an
 *   editor each pointing at the other.
 */
/**
 * The text editor: the whole file in memory, or big-file mode ([BigEditorScreen]) for a file over
 * [MAX_EDIT_BYTES] or with a line too long to hold as one (`BigText.wanted`). A file under the
 * size is read first, and moves to big-file mode when one of its lines turns out too long.
 */
@Composable
fun TextEditorScreen(vm: BrowserViewModel, node: VNode, startRendered: Boolean = false) {
    var big by remember(node.path) { mutableStateOf(dev.niccc2007.filet.text.big.BigText.wanted(node.size, 0)) }
    if (big) {
        dev.niccc2007.filet.handlers.big.BigEditorScreen(vm, node)
    } else {
        WholeTextEditor(vm, node, startRendered) { big = true }
    }
}

@Composable
private fun WholeTextEditor(vm: BrowserViewModel, node: VNode, startRendered: Boolean, onTooLong: () -> Unit) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    var loading by remember(node.path) { mutableStateOf(true) }
    var error by remember(node.path) { mutableStateOf<String?>(null) }
    var text by remember(node.path) { mutableStateOf("") }
    var dirty by remember(node.path) { mutableStateOf(false) }
    // Remembered across files and restarts: a setting of how text is read, not of this file.
    val wrap by vm.prefs.editorWrap.collectAsState()
    // A Lua file is a script: Run, and the terminal under the text. See script/ScriptConsole.
    val isScript = remember(node.path) { node.extension.equals("lua", ignoreCase = true) }
    var consoleOpen by remember(node.path) { mutableStateOf(false) }
    var consoleHeight by remember { mutableStateOf(260.dp) }
    val liveRun by vm.scriptLive.collectAsState()
    // The suggestions: settings, what they are drawn from, and where the caret is.
    val assist = remember { EditorAssistPrefs.of(vm.prefs) }
    val suggestOn by assist.on.collectAsState()
    val suggestScope by assist.scope.collectAsState()
    val indexed by assist.extra.collectAsState()
    val vocab = remember(node.path) { Vocabulary.forExtension(node.extension) }
    var caretTick by remember(node.path) { androidx.compose.runtime.mutableIntStateOf(0) }
    var textTick by remember(node.path) { androidx.compose.runtime.mutableIntStateOf(0) }
    // Where the person last typed. A suggestion shows only there: moving the caret to read is not
    // asking for one.
    var typedAt by remember(node.path) { mutableStateOf<Pair<Int, Int>?>(null) }
    var fileWords by remember(node.path) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var indexWords by remember(node.path) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    val pathKids = remember(node.path) { androidx.compose.runtime.mutableStateMapOf<String, List<Pair<String, Boolean>>>() }
    var findOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var editor by remember(node.path) { mutableStateOf<CodeEditor?>(null) }
    // The editor's own history, not sora's: the buttons, Save and the question about leaving
    // all read this one model, so they cannot disagree. See EditHistory.
    val history = remember(node.path) { EditHistory(TextEdit::merge) }
    var canUndo by remember(node.path) { mutableStateOf(false) }
    var canRedo by remember(node.path) { mutableStateOf(false) }
    // Set while an undo or redo writes into the editor, so its own change is not recorded.
    val applying = remember(node.path) { booleanArrayOf(false) }
    // Unsaved text kept against Filet being killed (Drafts): the one found at open and not yet
    // answered, and the file's size and time the edits began from.
    val drafts = remember { Drafts(vm.vfs, dev.niccc2007.filet.vfs.VPath.of("local", vm.appContext.filesDir.absolutePath + "/" + DraftPlan.DIR)) }
    var kept by remember(node.path) { mutableStateOf<Draft?>(null) }
    var base by remember(node.path) { mutableStateOf(node.size to node.mtime) }
    // Whether the draft at open has been looked for: nothing is written or deleted before, or the
    // editor's first setText could take away the draft about to be offered.
    var draftChecked by remember(node.path) { mutableStateOf(false) }
    // The workspace's own AndroidManifest.xml gets Code | Form (WorkingCopyPlace.isManifest); every
    // other file, and every other manifest, is the code editor alone.
    val manifestFile = remember(node.path) { dev.niccc2007.filet.apk.WorkingCopyPlace.isManifest(node.path) }
    var formShown by remember(node.path) { mutableStateOf(false) }
    var formState by remember(node.path) { mutableStateOf<dev.niccc2007.filet.apk.manifest.ManifestFormState?>(null) }
    var formStrings by remember(node.path) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var switchAsk by remember(node.path) { mutableStateOf<Boolean?>(null) }

    val markdown = remember(node.path) {
        dev.niccc2007.filet.docs.DocFormat.of(node.extension) == dev.niccc2007.filet.docs.DocFormat.MARKDOWN
    }
    val webPage = remember(node.path) { node.extension in dev.niccc2007.filet.docs.HTML_EXTENSIONS }
    // The kinds with a page to show.
    val renders = markdown || webPage
    var rendering by remember(node.path) { mutableStateOf(startRendered && renders) }
    // Whether the page on screen was reached from the editor, so back returns to it. A file that
    // opened on its page has no editor behind it to return to, and back leaves.
    var cameFromEdit by remember(node.path) { mutableStateOf(false) }
    // The same the other way: the source on screen was reached from the page, so back returns
    // to the page, drawn again from the buffer, edits and saves included.
    var cameFromPage by remember(node.path) { mutableStateOf(false) }
    // The text the page is drawn from: the buffer as it was at the flip.
    var renderSource by remember(node.path) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val page = dev.niccc2007.filet.docs.rememberDocPageState(node.path)
    // How far down the web page is, for handing the place to the source and back. See ModePlace.
    val htmlScroll = remember(node.path) { dev.niccc2007.filet.docs.HtmlScroll() }
    val scope = rememberCoroutineScope()
    // A link on the page to another file opens it over this one, as a tap on it in a folder
    // would, and Back returns here; a link to a folder goes to the folder, which means leaving
    // the viewers for the browser. See BrowserViewModel.followLink.
    val place = remember(node.path) {
        dev.niccc2007.filet.docs.DocPlace(
            file = node.path,
            open = { path -> vm.followLink(path) },
            say = { vm.toast(it) },
            stamp = node.mtime,
        )
    }

    // The source's own reading spot, a line. Offered the first time the source is on screen -
    // a Markdown file handed over from the reader opens on its page, which has its own - and
    // only that once, however often the switch is flipped.
    val where = remember(node.path) { EditorWhere() }
    val savedLine = rememberSavedSpot(node.path.toString(), SpotKind.LINE)
    var lineCard by remember(node.path) { mutableStateOf<ReadingSpot?>(null) }
    var lineOffered by remember(node.path) { mutableStateOf(false) }
    LaunchedEffect(savedLine, rendering, loading) {
        if (savedLine != null && !rendering && !loading && !lineOffered) {
            lineOffered = true
            lineCard = savedLine
        }
    }
    /** How many lines the source has, from the editor when it is up, else from the text read. */
    fun lineCountNow(): Int = editor?.lineCount ?: (text.count { it == '\n' } + 1)

    /** The source line at the top of whatever is showing: the page's, or the editor's. */
    fun topLineNow(): Int = when {
        rendering && markdown -> page.topLine.coerceAtLeast(0)
        rendering && webPage -> ModePlace.lineOfFraction(htmlScroll.fraction(), lineCountNow())
        else -> where.first
    }

    /** Have the page open at [line] of the source: its block, or as far down for a web page. */
    fun showOnPage(line: Int) {
        if (markdown) page.showLine(line) else if (webPage) htmlScroll.goTo(ModePlace.fractionOfLine(line, lineCountNow()))
    }

    // Arriving from Hex: the byte it was showing, as a line of this source.
    LaunchedEffect(loading, editor, rendering) {
        if (loading || (!rendering && editor == null)) return@LaunchedEffect
        val byte = ModePlace.take(node.path.toString()) ?: return@LaunchedEffect
        val line = ModePlace.lineOfByte(text, byte)
        lineOffered = true
        lineCard = null
        if (rendering) showOnPage(line) else editor?.let { ed -> ed.post { ed.scrollToLine(line) } }
    }

    SaveSpotOnLeave(node.path) {
        if (loading || error != null) return@SaveSpotOnLeave
        val path = node.path.toString()
        ReadingSpots.of(context).left(path, SpotKind.LINE, top = where.first <= 0, end = where.last >= where.count - 1) {
            ReadingSpot(path, SpotKind.LINE, item = where.first, label = "line ${where.first + 1}", stamp = node.mtime)
        }
    }

    /**
     * Page to source or back. The keyboard goes with the source: there is nothing to type into.
     * A flip made by Back is the return itself, so it leaves nothing behind for the next Back,
     * which then leaves the screen rather than flipping again.
     */
    fun flip(viaBack: Boolean = false) {
        // The place goes with the flip, both ways: the source opens at the line the page was
        // showing, and the page at the block the source was on. See ModePlace.
        if (rendering) {
            val line = topLineNow()
            rendering = false
            cameFromEdit = false
            cameFromPage = !viaBack
            lineOffered = true
            lineCard = null
            editor?.let { ed -> ed.post { ed.scrollToLine(line) } }
            return
        }
        showOnPage(where.first)
        cameFromPage = false
        cameFromEdit = !viaBack
        val ed = editor
        renderSource = ed?.text?.toString() ?: text
        if (ed != null) {
            ed.clearFocus()
            context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(ed.windowToken, 0)
        }
        findOpen = false
        rendering = true
    }

    /**
     * Unsaved means the text differs from the file. Standing on the saved step answers that;
     * off it, a small file of the same length is compared outright, so typing a letter and
     * deleting it leaves Save dim as well.
     */
    fun sync() {
        canUndo = history.canUndo
        canRedo = history.canRedo
        val now = editor?.text
        dirty = !history.isClean && !(now != null && now.length == text.length && text.length <= SAME_TEXT_CHARS && now.toString() == text)
    }

    /** Put [e] into the editor and leave the caret after it. */
    fun put(ed: CodeEditor, e: TextEdit) {
        val t = ed.text
        val from = t.indexer.getCharPosition(e.start)
        val to = t.indexer.getCharPosition(e.start + e.removed.length)
        applying[0] = true
        try {
            t.replace(from.line, from.column, to.line, to.column, e.inserted)
        } finally {
            applying[0] = false
        }
        val end = t.indexer.getCharPosition(e.start + e.inserted.length)
        ed.setSelection(end.line, end.column)
    }

    fun step(back: Boolean) {
        val ed = editor ?: return
        val e = (if (back) history.undo() else history.redo()) ?: return
        put(ed, if (back) e.inverse() else e)
        sync()
    }

    /** Over the file; the history marks where the file now stands. */
    fun saveOver(after: () -> Unit = {}) {
        val ed = editor ?: return
        val body = ed.text.toString()
        vm.saveText(node, body) {
            text = body
            history.markClean()
            sync()
            // Saved: the draft has nothing the file does not, and the next edits start from this.
            vm.viewModelScope.launch(Dispatchers.IO) {
                drafts.delete(node.path)
                vm.vfs.stat(node.path)?.let { base = it.size to it.mtime }
            }
            after()
        }
    }

    /** Into a new file chosen with Filet's picker, which then becomes the file being edited. */
    fun saveAsNew() {
        val ed = editor ?: return
        val body = ed.text.toString()
        val page = rendering
        vm.chooseSaveAs(node, node.extension) { target ->
            vm.saveTextAs(target, body, like = node.path) { made ->
                // The edits went into the new file; this one's draft would offer them again.
                vm.viewModelScope.launch(Dispatchers.IO) { drafts.delete(node.path) }
                vm.switchViewer(made, if (page) ViewModes.handlerFor(ViewMode.PAGE, made.extension) else HandlerId.TEXT)
            }
        }
    }

    // Replace is offered only where the file can be written; Save as new always is.
    val blocked = remember(node.path) { node.path.parent?.let { vm.writeBlockReason(it) } }

    /** Run the text as it is on screen, and open the terminal under it. */
    fun runScript() {
        val ed = editor ?: return
        vm.runScriptText(node, ed.text.toString())
        consoleOpen = true
    }

    /**
     * A path from Filet's own picker, put in at the caret: quoted in code, bare inside a string
     * or on a header line, where the quotes are already there or not wanted.
     */
    fun insertPath(folder: Boolean) {
        vm.pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = if (folder) "Choose a folder to put its path in " + node.name else "Choose a file to put its path in " + node.name,
                want = if (folder) dev.niccc2007.filet.pick.PickSpec.Want.FOLDER else dev.niccc2007.filet.pick.PickSpec.Want.FILE,
                confirmLabel = if (folder) "Use this folder" else "",
            ),
        ) { r ->
            val p = (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first ?: return@pick
            val ed = editor ?: return@pick
            val c = ed.cursor
            val line = c.leftLine
            val col = c.leftColumn
            val lineText = ed.text.getLineString(line)
            val bare = Suggest.stringAt(lineText, col) != null || lineText.trimStart().startsWith("--")
            val put = if (bare) p.toString() else "\"" + p + "\""
            if (c.isSelected) ed.deleteText()
            val at = ed.cursor
            ed.text.insert(at.leftLine, at.leftColumn, put)
            ed.restartInput()
        }
    }

    /** Another folder whose files of this type feed the suggestions: another project's names. */
    fun indexFolder() {
        vm.pick(
            dev.niccc2007.filet.pick.PickSpec(
                title = "Choose a folder whose ." + node.extension + " files the suggestions learn from",
                want = dev.niccc2007.filet.pick.PickSpec.Want.FOLDER,
                confirmLabel = "Index this folder",
            ),
        ) { r ->
            (r as? dev.niccc2007.filet.pick.PickResult.Picked)?.first?.let { assist.addExtra(it) }
        }
    }

    val formDirty = formShown && formState?.dirty == true

    /**
     * The form's text into the editor as one step, so Undo there takes it back. Only the part that
     * differs is replaced, and the caret and the line at the top are put back after: `put` leaves the
     * caret after what it inserted, which for a whole-text change was the end of the file.
     */
    fun formIntoEditor() {
        val ed = editor ?: return
        val now = formState?.text ?: return
        val was = ed.text.toString()
        if (was == now) return
        val max = minOf(was.length, now.length)
        var head = 0
        while (head < max && was[head] == now[head]) head++
        var tail = 0
        while (tail < max - head && was[was.length - 1 - tail] == now[now.length - 1 - tail]) tail++
        val e = TextEdit(head, was.substring(head, was.length - tail), now.substring(head, now.length - tail))
        val line = ed.cursor.leftLine
        val column = ed.cursor.leftColumn
        val top = where.first
        history.push(e, android.os.SystemClock.uptimeMillis())
        put(ed, e)
        val l = line.coerceIn(0, (ed.lineCount - 1).coerceAtLeast(0))
        // the line is shorter now. don't fall off
        ed.setSelection(l, column.coerceAtMost(runCatching { ed.text.getColumnCount(l) }.getOrDefault(0)))
        ed.post { ed.scrollToLine(top) }
        sync()
    }

    /** The form's edits saved over the file, through the editor, so the file has one writer. */
    fun saveForm(after: () -> Unit = {}) {
        val fs = formState ?: return
        formIntoEditor()
        val now = fs.text
        saveOver { fs.reset(now); after() }
    }

    /** The editor back to the file as saved, as one step that Undo takes back. */
    fun dropCode() {
        val ed = editor ?: return
        val e = TextEdit(0, ed.text.toString(), text)
        history.push(e, android.os.SystemClock.uptimeMillis())
        put(ed, e)
        history.markClean()
        sync()
    }

    /** The Form over the file as saved; the editor stays beneath it, as it was. */
    fun openForm() {
        val saved = text
        formState = dev.niccc2007.filet.apk.manifest.ManifestFormState(saved)
        editor?.let { ed ->
            ed.clearFocus()
            context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(ed.windowToken, 0)
        }
        findOpen = false
        formShown = true
        scope.launch {
            formStrings = withContext(Dispatchers.IO) {
                runCatching {
                    val label = dev.niccc2007.filet.apk.manifest.Manifest.of(saved).label ?: return@runCatching emptyMap()
                    val res = node.path.parent?.child("res")?.child("values")?.child("strings.xml") ?: return@runCatching emptyMap()
                    val file = vm.vfs.stat(res) ?: return@runCatching emptyMap()
                    val value = dev.niccc2007.filet.apk.manifest.Manifest.stringIn(vm.readText(file), label) ?: return@runCatching emptyMap()
                    mapOf(label to value)
                }.getOrDefault(emptyMap())
            }
        }
    }

    // Each way asks first when the side being left holds edits the other can't see (SwitchAsk).
    fun toForm() = if (dirty) switchAsk = true else openForm()
    fun toCode() = if (formState?.dirty == true) switchAsk = false else formShown = false

    val guard = rememberLeaveGuardTo(
        dirty = dirty || formDirty,
        name = node.name,
        // Leaving on purpose (Discard, or with nothing unsaved) takes the draft with it. One found
        // at open and not answered yet is kept: leaving is not an answer to it.
        leave = {
            if (kept == null) vm.viewModelScope.launch(Dispatchers.IO) { drafts.delete(node.path) }
            vm.closeHandler()
        },
        save = { after -> if (formDirty) saveForm(after) else saveOver(after) },
    )
    val leave = remember(guard) { { guard(null) } }
    // Page and Code are this screen; Hex is the hex viewer, which reads the file as saved, so
    // going there asks about unsaved edits first.
    val modes = remember(node.path) { ViewModes.of(node.extension) }
    val mode = if (rendering) ViewMode.PAGE else ViewMode.CODE
    fun pick(m: ViewMode) {
        when (m) {
            ViewMode.PAGE, ViewMode.CODE -> if (m != mode) flip()
            ViewMode.HEX -> guard {
                ModePlace.carry(node.path.toString(), ModePlace.byteOfLine(editor?.text?.toString() ?: text, topLineNow()))
                vm.switchViewer(node, HandlerId.HEX)
            }
        }
    }
    // Back from the page goes to the editor behind it, as it was - the editor stays composed under
    // the page, so its cursor and scroll are still there. Declared after the guard, so a page
    // reached from the editor answers back before the question about leaving does.
    val backFlips = if (rendering) cameFromEdit else cameFromPage
    androidx.activity.compose.BackHandler(enabled = backFlips) { flip(viaBack = true) }
    androidx.activity.compose.BackHandler(enabled = formShown) { toCode() }

    LaunchedEffect(node.path) {
        loading = true
        val result = runCatching {
            withContext(Dispatchers.IO) {
                vm.readText(node)
            }
        }
        val read = result.getOrNull()
        if (read != null && dev.niccc2007.filet.text.big.BigText.wanted(node.size, longestLine(read))) {
            onTooLong()
            return@LaunchedEffect
        }
        result.onSuccess {
            text = it
            loading = false
            if (rendering) renderSource = it
            // A draft left by a Filet that was killed: offered when it says something the file does not.
            val d = withContext(Dispatchers.IO) { drafts.read(node.path) }
            if (DraftPlan.offer(d, it)) kept = d else if (d != null) withContext(Dispatchers.IO) { drafts.delete(node.path) }
            draftChecked = true
        }
            .onFailure {
                error = it.message ?: "Could not read this file."
                loading = false
            }
    }

    // The draft, written once typing has stopped for a moment, and at once when Filet goes to the
    // background, which is when Android may end it. Back to the file's own text, it goes. Never
    // while a draft found at open is unanswered: that would write over the edits it offers.
    fun keepDraft(body: String) {
        val (size, modified) = base
        // Held before the write starts: leaving Filet locks the Locker right after this, and the
        // lock then waits for the draft instead of refusing it. Nothing to hold outside a Locker.
        val hold = vm.lockers.holdFor(listOf(node.path))
        vm.viewModelScope.launch(Dispatchers.IO) {
            try {
                runCatching { drafts.write(node.path, Draft(body, System.currentTimeMillis(), size, modified)) }
            } finally {
                hold?.close()
            }
        }
    }
    LaunchedEffect(textTick, draftChecked) {
        if (loading || error != null || !draftChecked || textTick == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(DraftPlan.SETTLE_MS)
        if (kept != null) return@LaunchedEffect
        val body = editor?.text?.toString() ?: return@LaunchedEffect
        if (dirty) keepDraft(body) else withContext(Dispatchers.IO) { drafts.delete(node.path) }
    }
    val nowDirty by androidx.compose.runtime.rememberUpdatedState(dirty)
    val nowKept by androidx.compose.runtime.rememberUpdatedState(kept)
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, node.path) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP && nowDirty && nowKept == null && draftChecked) {
                editor?.text?.toString()?.let(::keepDraft)
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }

    Column(Modifier.fillMaxSize()) {
        ViewerBar(
            title = node.name,
            subtitle = buildString {
                append(node.path.parent?.path ?: "")
                if (dirty || formDirty) append("  ·  unsaved")
                // The one fact that explains a page that looks incomplete - see `HtmlScreen`.
                if (rendering && webPage) append("  ·  offline")
            },
            onClose = { if (backFlips) flip(viaBack = true) else leave() },
        ) {
            // The tools that act on the text hide while the page is up: they would act on an
            // editor nobody can see, and the page's own controls take their place. Save stays -
            // an edit made a moment ago is still unsaved.
            if (rendering) {
                if (markdown) MarkdownPageActions(page)
            } else {
                // A script runs from here, its terminal under the text: edit, run, read, in one place.
                if (isScript) ViewerAction(FiletIcons.Play, "Run", enabled = !loading && error == null) { runScript() }
                // Find, Undo, Redo and Save are the bar; Wrap is a setting of the view and lives
                // with the modes under the three-dot menu, so it is not here a second time.
                if (formShown) {
                    // On the Form, Undo and Redo are the form's; there is no text to find in.
                    val fs = formState
                    ViewerAction(FiletIcons.Undo, "Undo", enabled = fs?.canUndo == true) { fs?.undo() }
                    ViewerAction(FiletIcons.Redo, "Redo", enabled = fs?.canRedo == true) { fs?.redo() }
                } else {
                    ViewerAction(FiletIcons.Search, "Find", enabled = !loading) { findOpen = !findOpen }
                    ViewerAction(FiletIcons.Undo, "Undo", enabled = canUndo) { step(back = true) }
                    ViewerAction(FiletIcons.Redo, "Redo", enabled = canRedo) { step(back = false) }
                }
            }
            // Lit only while the text differs from the file, and still pressed when it does not:
            // Save as new is there for a clean file too.
            SaveChoice(
                vm = vm,
                editor = SaveEditor.TEXT,
                label = "Save",
                enabled = !loading && error == null,
                quiet = !(dirty || formDirty),
                replaceDetail = if ((dirty || formDirty) && blocked == null) "Over " + node.name else null,
                newDetail = "Choose a folder and a name; this file stays as it is",
                onReplace = { if (formShown) saveForm() else saveOver() },
                onNew = {
                    if (formShown) {
                        formIntoEditor()
                        formShown = false
                    }
                    saveAsNew()
                },
            )
            // The file's modes, then wrapping as a switch that says which way it is. A switch
            // leaves the panel open: its own state is the answer. A file that could not be read
            // as text keeps only the way to its bytes.
            ViewerMore(
                vm,
                node,
                kind = ViewerKind.CODE,
                unsaved = dirty,
                view = if (loading) {
                    null
                } else {
                    { close ->
                        val shown = if (error != null) modes.filter { it == ViewMode.HEX || it == mode } else modes
                        ModeRows(shown, mode, close, ::pick)
                        if (rendering && markdown && error == null) {
                            dev.niccc2007.filet.ui.dialogs.PanelRule()
                            dev.niccc2007.filet.ui.dialogs.PanelHeading("For every document", first = false)
                            ViewerOptionEntries(vm.prefs, dev.niccc2007.filet.settings.ViewerOption.DOCUMENT, close, vm::toast)
                        }
                        if (!rendering && error == null) {
                            dev.niccc2007.filet.ui.dialogs.PanelRule()
                            dev.niccc2007.filet.ui.dialogs.PanelRow("Wrap lines", Filet.colors.accent, on = wrap) {
                                vm.prefs.setEditorWrap(!wrap)
                                editor?.setWordwrap(!wrap)
                            }
                            if (isScript) {
                                dev.niccc2007.filet.ui.dialogs.PanelRow("Terminal", Filet.colors.accent, on = consoleOpen) {
                                    consoleOpen = !consoleOpen
                                }
                            }
                            // The suggestions: on or off, and what they learn from. Detected from the
                            // file's type - Lua gets Filet's API and Lua's library, every language
                            // its own words - then this file, this folder, and folders added here.
                            dev.niccc2007.filet.ui.dialogs.PanelRule()
                            dev.niccc2007.filet.ui.dialogs.PanelRow("Suggestions", Filet.colors.accent, on = suggestOn) {
                                assist.setOn(!suggestOn)
                            }
                            if (suggestOn) {
                                dev.niccc2007.filet.ui.dialogs.PanelRow(
                                    "Learn from this folder too",
                                    Filet.colors.accent,
                                    on = suggestScope == SuggestScope.FOLDER,
                                ) {
                                    assist.setScope(if (suggestScope == SuggestScope.FOLDER) SuggestScope.FILE else SuggestScope.FOLDER)
                                }
                                dev.niccc2007.filet.ui.dialogs.PanelRow("Learn from another folder…", Filet.colors.accent, null, FiletIcons.Folder) {
                                    close()
                                    indexFolder()
                                }
                                indexed.forEach { p ->
                                    dev.niccc2007.filet.ui.dialogs.PanelRow("Forget " + p.name, Filet.colors.fg2, null, FiletIcons.Close) {
                                        assist.removeExtra(p)
                                    }
                                }
                            }
                            dev.niccc2007.filet.ui.dialogs.PanelRule()
                            dev.niccc2007.filet.ui.dialogs.PanelRow("Insert a file path…", Filet.colors.accent, null, FiletIcons.File) {
                                close()
                                insertPath(folder = false)
                            }
                            dev.niccc2007.filet.ui.dialogs.PanelRow("Insert a folder path…", Filet.colors.accent, null, FiletIcons.Folder) {
                                close()
                                insertPath(folder = true)
                            }
                            dev.niccc2007.filet.ui.dialogs.PanelRule()
                            SaveWayRow(vm, SaveEditor.TEXT, close)
                        }
                    }
                },
            )
        }

        if (manifestFile && !loading && error == null && !rendering) {
            dev.niccc2007.filet.apk.manifest.CodeFormSwitch(formShown) { f -> if (f) toForm() else toCode() }
        }

        if (findOpen && !loading && !rendering && !formShown) {
            Row(
                Modifier.fillMaxWidth().background(colors.high).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        val ed = editor
                        if (ed != null) {
                            if (it.isEmpty()) ed.searcher.stopSearch()
                            else ed.searcher.search(it, EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, true))
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = scheme.onSurface, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.weight(1f),
                )
                ViewerAction(FiletIcons.Up, "Previous") { editor?.searcher?.gotoPrevious() }
                ViewerAction(FiletIcons.Download, "Next") { editor?.searcher?.gotoNext() }
                ViewerAction(FiletIcons.Close, "Close find") { findOpen = false; query = ""; editor?.searcher?.stopSearch() }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            }
            error != null -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Text(error!!, fontSize = 13.sp, color = colors.fg2)
            }
            else -> Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    // Two fixes, both about where the text can actually be seen.
                    //
                    // `imePadding` is the one that matters most: the editor filled the window, so the
                    // keyboard covered its bottom third and a caret down there was behind it. Nothing
                    // scrolled it into view because as far as the editor was concerned it WAS in
                    // view - the window had not changed size. Inset by the keyboard, the editor is
                    // the part of the screen that is actually visible, and its own scrolling does the
                    // rest.
                    //
                    // The end padding is for wrapped lines clipping at the right edge. A glyph whose
                    // ink is wider than the advance width it was measured by paints outside the box
                    // the wrap was computed for - the same fault as an italic terminal overhanging its
                    // own box. A few pixels of reserve costs nothing and is simpler than fighting the
                    // measurement.
                    // (The keyboard inset is on the column around this, so a terminal under the
                    // text is lifted with it.)
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(end = 4.dp)
                        // Hidden, not removed, while the page is up - see the class note.
                        .graphicsLayer { alpha = if (rendering || formShown) 0f else 1f },
                    factory = { ctx ->
                        FiletCodeEditor(ctx).apply {
                            setEditorLanguage(FiletLanguage(Syntax.forExtension(node.extension)))
                            colorScheme = filetScheme(
                                bg = scheme.background.toArgb(),
                                fg = scheme.onSurface.toArgb(),
                                accent = colors.accent.toArgb(),
                                comment = colors.fg3.toArgb(),
                                literal = colors.good.toArgb(),
                                annotation = colors.warn.toArgb(),
                                lineNumber = colors.fg3.toArgb(),
                                selection = colors.sel.toArgb(),
                                currentLine = colors.hover.toArgb(),
                                // Filet's API and the language's library: between the accent and
                                // the text, so it reads as given rather than as a keyword.
                                api = androidx.compose.ui.graphics.lerp(colors.accent, scheme.onSurface, 0.45f).toArgb(),
                            )
                            setTypefaceText(Typeface.MONOSPACE)
                            setTextSize(13f)
                            setLineNumberEnabled(true)
                            setTabWidth(4)
                            setWordwrap(wrap)
                            // Scroll past the last line, always, with a ceiling.
                            //
                            // Without it the content ends at the last line, so a caret on that line
                            // cannot be scrolled any higher - which is exactly the case where the
                            // keyboard is in the way and scrolling is what you want. A factor rather
                            // than a fixed number of lines, so it is the same gesture on any screen,
                            // and well under 1 so the file cannot be scrolled off into nothing.
                            setVerticalExtraSpaceFactor(EXTRA_SCROLL)
                            setText(text)
                            // The dirty flag drives the save button, so it must come from the
                            // editor's own content events, not from a guess about focus.
                            // Filet's history in place of sora's, so there is one of each answer.
                            isUndoEnabled = false
                            subscribeAlways(io.github.rosemoe.sora.event.ContentChangeEvent::class.java) { e ->
                                if (applying[0]) return@subscribeAlways
                                val change = when (e.action) {
                                    io.github.rosemoe.sora.event.ContentChangeEvent.ACTION_INSERT ->
                                        TextEdit(e.changeStart.index, "", e.changedText.toString())
                                    io.github.rosemoe.sora.event.ContentChangeEvent.ACTION_DELETE ->
                                        TextEdit(e.changeStart.index, e.changedText.toString(), "")
                                    else -> null
                                }
                                if (change != null) history.push(change, android.os.SystemClock.uptimeMillis())
                                sync()
                                textTick++
                                if (e.action == io.github.rosemoe.sora.event.ContentChangeEvent.ACTION_INSERT) {
                                    typedAt = e.changeEnd.line to e.changeEnd.column
                                } else if (e.action == io.github.rosemoe.sora.event.ContentChangeEvent.ACTION_DELETE) {
                                    typedAt = e.changeStart.line to e.changeStart.column
                                }
                            }
                            subscribeAlways(io.github.rosemoe.sora.event.SelectionChangeEvent::class.java) { caretTick++ }
                            // Kept as it moves, so the spot can be saved after the editor is gone.
                            // From where the scroll ENDS: a fling announces itself once, at its
                            // start, with its end in the event, and the screen read at that moment
                            // is where the finger let go rather than where the text came to rest.
                            subscribeAlways(io.github.rosemoe.sora.event.ScrollEvent::class.java) { e ->
                                val row = rowHeight.coerceAtLeast(1)
                                val last = (layout.rowCount - 1).coerceAtLeast(0)
                                fun lineAt(y: Int) = runCatching { layout.getLineNumberForRow((y / row).coerceIn(0, last)) }.getOrDefault(0)
                                where.first = lineAt(e.endY)
                                where.last = lineAt(e.endY + height)
                                where.count = lineCount
                                caretTick++
                            }
                            editor = this
                        }
                    },
                    onRelease = { it.release(); editor = null },
                )
                // The suggestion, faint after the caret; a tap locks it in.
                if (suggestOn && !rendering && !findOpen && !formShown) {
                    GhostLayer(
                        editor = editor,
                        caretTick = caretTick,
                        textTick = textTick,
                        typedAt = typedAt,
                        vocab = vocab,
                        fileWords = fileWords,
                        indexWords = indexWords,
                        pathKids = pathKids,
                        loadKids = { folder ->
                            scope.launch {
                                val kids = withContext(Dispatchers.IO) {
                                    // autocomplete for people who type paths. all two of them
                                    runCatching { dev.niccc2007.filet.vfs.VPath.parse(folder).let { vm.vfs.list(it) } }.getOrNull()
                                }
                                pathKids[folder] = kids?.map { it.name to it.isDir }.orEmpty()
                            }
                        },
                        onAccepted = { line, col -> typedAt = line to col },
                    )
                }
                // Under the page when it is up, which covers it: the card is the source's.
                SpotCard(lineCard, Modifier.align(Alignment.TopEnd)) { s ->
                    editor?.let { ed -> ed.scrollToLine(ReadingSpots.goal(s, node.mtime, ed.lineCount).item) }
                }
                // A draft from a Filet that was killed, laid over the text (it moves nothing).
                kept?.let { d ->
                    DraftCard(
                        draft = d,
                        changed = DraftPlan.changedSince(d, node.size, node.mtime),
                        differing = remember(d, text) { DraftPlan.linesDiffering(d.text, text) },
                        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                        onDiscard = {
                            kept = null
                            vm.viewModelScope.launch(Dispatchers.IO) { drafts.delete(node.path) }
                        },
                        onRestore = {
                            val ed = editor
                            if (ed != null) {
                                // One step, so Undo takes it away again; the draft stays until a Save.
                                val e = TextEdit(0, ed.text.toString(), d.text)
                                history.push(e, android.os.SystemClock.uptimeMillis())
                                put(ed, e)
                                sync()
                            }
                            kept = null
                        },
                    )
                }
                if (rendering) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(scheme.background)
                            // Takes the page's touches, so a tap on its empty space cannot reach
                            // the hidden editor beneath and bring the keyboard up over a page.
                            .pointerInput(Unit) {
                                awaitPointerEventScope { while (true) awaitPointerEvent() }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        renderSource?.let {
                            if (markdown) {
                                dev.niccc2007.filet.docs.MarkdownPage(it, key = node.path, place = place, page = page)
                            } else {
                                dev.niccc2007.filet.docs.HtmlPage(vm.vfs, node.path, Modifier.fillMaxSize(), buffer = it, scroll = htmlScroll)
                            }
                        }
                    }
                }
                // The workspace manifest's Form, laid over the editor the way the page is: the
                // editor stays composed beneath, so its cursor, scroll and undo are there on the way back.
                val fs = formState
                if (formShown && fs != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(scheme.background)
                            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                    ) {
                        dev.niccc2007.filet.apk.manifest.ManifestForm(fs, stringOf = { formStrings[it] }, head = null)
                    }
                }
                switchAsk?.let { toF ->
                    dev.niccc2007.filet.apk.manifest.SwitchAsk(
                        toForm = toF,
                        changes = formState?.changes ?: 0,
                        onCancel = { switchAsk = null },
                        onDrop = {
                            switchAsk = null
                            if (toF) {
                                dropCode()
                                openForm()
                            } else {
                                formShown = false
                            }
                        },
                        onSave = {
                            switchAsk = null
                            if (toF) saveOver { openForm() } else saveForm { formShown = false }
                        },
                    )
                }
            }
            // The terminal, under the text. Its top edge is dragged to size it.
            if (isScript && consoleOpen && !rendering) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.high)
                        .draggable(
                            orientation = androidx.compose.foundation.gestures.Orientation.Vertical,
                            state = androidx.compose.foundation.gestures.rememberDraggableState { d ->
                                consoleHeight = (consoleHeight - with(density) { d.toDp() }).coerceIn(110.dp, 640.dp)
                            },
                        )
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).background(colors.fg3.copy(alpha = 0.5f), androidx.compose.foundation.shape.RoundedCornerShape(2.dp)))
                }
                dev.niccc2007.filet.script.ScriptConsole(
                    vm,
                    liveRun,
                    compact = true,
                    modifier = Modifier.fillMaxWidth().height(consoleHeight),
                    onRunAgain = { runScript() },
                    onLine = { line ->
                        editor?.let { ed ->
                            val l = (line - 1).coerceIn(0, (ed.lineCount - 1).coerceAtLeast(0))
                            ed.setSelection(l, 0)
                            ed.ensurePositionVisible(l, 0)
                        }
                    },
                    onClose = { consoleOpen = false },
                )
            }
            }
        }
    }

    // What the suggestions learn from: this file as it is typed, and the folders chosen for it.
    LaunchedEffect(textTick, suggestOn) {
        if (!suggestOn) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        val t = editor?.text?.toString() ?: return@LaunchedEffect
        fileWords = withContext(Dispatchers.Default) { Suggest.wordsOf(t) }
    }
    LaunchedEffect(node.path, suggestOn, suggestScope, indexed) {
        indexWords = if (!suggestOn) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) { EditorIndex.gather(vm.vfs, node.path, node.extension, suggestScope, indexed) }
        }
    }
    // A script run from here asks for consent and its questions here.
    if (isScript) dev.niccc2007.filet.script.ScriptDialogs(vm)

    DisposableEffect(node.path) {
        onDispose { editor?.let { runCatching { it.release() } }; editor = null }
    }
}

/** Where the editor's screen is, in lines. Written as it scrolls; read when the screen is left. */
private class EditorWhere {
    var first = 0
    var last = 0
    var count = 0
}

/**
 * Scroll so [line] is the first on screen.
 *
 * sora reports a character's offset at the BOTTOM of its row, so a row's top is one row up. The
 * first row of the line, so a wrapped line starts at its start.
 */
private fun CodeEditor.scrollToLine(line: Int) {
    val l = line.coerceIn(0, (lineCount - 1).coerceAtLeast(0))
    val y = (layout.getCharLayoutOffset(l, 0)[0] - rowHeight).toInt().coerceIn(0, scrollMaxY.coerceAtLeast(0))
    scroller.forceFinished(true)
    scroller.startScroll(offsetX, offsetY, 0, y - offsetY)
    invalidate()
}

/**
 * Map Filet's palette onto sora's colour ids.
 *
 * Explicit rather than one of sora's bundled schemes: an editor that does not match the app
 * it is embedded in looks like a different program, and the whole point of the palette
 * setting is that the user picked it.
 */
internal fun filetScheme(
    bg: Int, fg: Int, accent: Int, comment: Int, literal: Int,
    annotation: Int, lineNumber: Int, selection: Int, currentLine: Int, api: Int,
): EditorColorScheme = EditorColorScheme().apply {
    setColor(EditorColorScheme.WHOLE_BACKGROUND, bg)
    setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, bg)
    setColor(EditorColorScheme.TEXT_NORMAL, fg)
    setColor(EditorColorScheme.KEYWORD, accent)
    setColor(EditorColorScheme.COMMENT, comment)
    setColor(EditorColorScheme.LITERAL, literal)
    setColor(EditorColorScheme.OPERATOR, fg)
    setColor(EditorColorScheme.ANNOTATION, annotation)
    setColor(EditorColorScheme.HTML_TAG, accent)
    setColor(EditorColorScheme.ATTRIBUTE_NAME, annotation)
    setColor(EditorColorScheme.ATTRIBUTE_VALUE, literal)
    setColor(EditorColorScheme.IDENTIFIER_NAME, fg)
    setColor(EditorColorScheme.IDENTIFIER_VAR, fg)
    setColor(EditorColorScheme.FUNCTION_NAME, api)
    setColor(EditorColorScheme.LINE_NUMBER, lineNumber)
    setColor(EditorColorScheme.LINE_NUMBER_CURRENT, accent)
    setColor(EditorColorScheme.LINE_DIVIDER, lineNumber)
    setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, selection)
    setColor(EditorColorScheme.CURRENT_LINE, currentLine)
    setColor(EditorColorScheme.SELECTION_INSERT, accent)
    setColor(EditorColorScheme.SELECTION_HANDLE, accent)
    setColor(EditorColorScheme.BLOCK_LINE, lineNumber)
    setColor(EditorColorScheme.BLOCK_LINE_CURRENT, accent)
    setColor(EditorColorScheme.MATCHED_TEXT_BACKGROUND, selection)
    setColor(EditorColorScheme.SCROLL_BAR_THUMB, lineNumber)
    setColor(EditorColorScheme.SCROLL_BAR_THUMB_PRESSED, accent)
}

/**
 * How much empty space is scrollable past the last line, as a fraction of the viewport.
 *
 * Enough to lift the final line clear of a keyboard, which is the whole reason it exists. Kept
 * well below 1 so a short file cannot be scrolled until it is off the screen entirely - scroll
 * past the end is a convenience, and an unbounded one is its own annoyance.
 */
internal const val EXTRA_SCROLL = 0.6f

/** The longest line of [text], in characters. */
private fun longestLine(text: String): Long {
    var best = 0
    var from = 0
    while (from <= text.length) {
        val nl = text.indexOf('\n', from).let { if (it < 0) text.length else it }
        if (nl - from > best) best = nl - from
        from = nl + 1
    }
    return best.toLong()
}

/**
 * The card a kept draft is offered on, laid over the bottom of the editor: when the edits were
 * kept, how much they differ (or that the file changed since), Discard and Restore. Over the
 * text rather than above it, so nothing in the editor moves when it comes or goes.
 */
@Composable
private fun DraftCard(
    draft: Draft,
    changed: Boolean,
    differing: Int,
    modifier: Modifier,
    onDiscard: () -> Unit,
    onRestore: () -> Unit,
) {
    val colors = Filet.colors
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    val at = remember(draft.at) {
        val day = java.time.LocalDate.now()
        val then = java.time.Instant.ofEpochMilli(draft.at).atZone(java.time.ZoneId.systemDefault())
        val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(then)
        if (then.toLocalDate() == day) time else java.time.format.DateTimeFormatter.ofPattern("d MMM").format(then) + ", " + time
    }
    androidx.compose.foundation.layout.Column(
        modifier
            .padding(start = 10.dp, end = 10.dp, bottom = 22.dp)
            .fillMaxWidth()
            .shadow(8.dp, shape)
            .clip(shape)
            .background(colors.high)
            .border(1.dp, MaterialTheme.colorScheme.primaryContainer, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text("Unsaved edits from $at were kept when Filet closed.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
        Text(
            if (changed) "The file was changed since. Restoring puts your edits over it."
            else if (differing == 1) "1 line differs from the file." else "$differing lines differ from the file.",
            fontSize = 11.sp,
            color = if (changed) colors.warn else colors.fg3,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp, Alignment.End)) {
            DlgBtn("Discard", fill = false, onClick = onDiscard)
            DlgBtn("Restore", kind = BtnKind.PRIMARY, onClick = onRestore)
        }
    }
}
