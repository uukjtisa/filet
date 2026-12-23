package dev.niccc2007.filet.handlers.big

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.niccc2007.filet.handlers.EXTRA_SCROLL
import dev.niccc2007.filet.handlers.FiletCodeEditor
import dev.niccc2007.filet.handlers.FiletLanguage
import dev.niccc2007.filet.handlers.HandlerId
import dev.niccc2007.filet.handlers.ModeRows
import dev.niccc2007.filet.handlers.SaveChoice
import dev.niccc2007.filet.handlers.SaveEditor
import dev.niccc2007.filet.handlers.SaveWayRow
import dev.niccc2007.filet.handlers.Syntax
import dev.niccc2007.filet.handlers.ViewMode
import dev.niccc2007.filet.handlers.ViewModes
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.handlers.ViewerKind
import dev.niccc2007.filet.handlers.ViewerMore
import dev.niccc2007.filet.handlers.filetScheme
import dev.niccc2007.filet.handlers.rememberLeaveGuardTo
import dev.niccc2007.filet.playback.FastScroller
import dev.niccc2007.filet.playback.ScrollTrack
import dev.niccc2007.filet.text.big.BigSearch
import dev.niccc2007.filet.text.big.BigText
import dev.niccc2007.filet.text.big.Pieces
import dev.niccc2007.filet.text.big.Window
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSlider
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.ScrollEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.text.LineSeparator
import io.github.rosemoe.sora.widget.EditorSearcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/**
 * Big-file mode: the text editor for a file too big to hold, or with a line too long to hold as one
 * (`BigText.wanted`). The engine is `text/big` in core-vfs-jvm; this is its screen.
 *
 * The editor holds a [Window] of about 256 KB of the file at a time, and every edit made in it goes
 * straight into the document's pieces ([Pieces]), so moving to another part of the file loses
 * nothing. Scrolling near either end of the window moves the window; the rail (the app's
 * [FastScroller], pinned) and Go to reach any point at once. Undo and redo are the document's, for
 * the whole session. Save streams a whole new copy beside the file and swaps it in.
 *
 * Before every read of the file and before Save, the file's stamp is checked: a file something
 * else changed stops editing, turns Save off, and offers Copy my edits and Reload.
 */
@Composable
internal fun BigEditorScreen(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wrap by vm.prefs.editorWrap.collectAsState()
    val fmt = remember { NumberFormat.getIntegerInstance() }

    var opened by remember(node.path) { mutableStateOf<Pair<BigText, BigOpen>?>(null) }
    var error by remember(node.path) { mutableStateOf<String?>(null) }
    var reopen by remember(node.path) { mutableIntStateOf(0) }
    var startAt by remember(node.path) { mutableLongStateOf(0L) }
    var counted by remember(node.path) { mutableFloatStateOf(0f) }
    var lineTotal by remember(node.path) { mutableStateOf<Long?>(null) }
    var stale by remember(node.path) { mutableStateOf(false) }
    var saving by remember(node.path) { mutableStateOf<Float?>(null) }
    // Bumped by every change to the document, so what reads it is drawn again.
    var tick by remember(node.path) { mutableIntStateOf(0) }
    var editor by remember(node.path) { mutableStateOf<FiletCodeEditor?>(null) }
    val held = remember(node.path) { Held() }
    // Where the top of the screen is in the file, for the rail.
    var topByte by remember(node.path) { mutableLongStateOf(0L) }
    var scrolling by remember(node.path) { mutableStateOf(false) }
    val jumps = remember(node.path) { kotlinx.coroutines.flow.MutableStateFlow<Long?>(null) }
    // A selection past the part of the file held: from Select all, or one carried off screen.
    var bigSel by remember(node.path) { mutableStateOf<LongRange?>(null) }
    var goTo by remember(node.path) { mutableStateOf(false) }

    var findOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replaceWith by remember { mutableStateOf("") }
    val hits = remember(node.path) { Hits() }
    var hitTick by remember(node.path) { mutableIntStateOf(0) }
    var searched by remember(node.path) { mutableStateOf<Float?>(null) }
    var current by remember(node.path) { mutableIntStateOf(-1) }

    val big = opened?.first
    // What the editor's own callbacks read: they outlive the composition that made them, and a
    // value read once would be the document before a reload or a save that opened it again.
    fun cur(): BigText? = opened?.first
    val length = remember(big, tick) { big?.doc?.length ?: node.size }
    val dirty = remember(big, tick) { big?.doc?.changed == true }
    val canUndo = remember(big, tick) { big?.doc?.canUndo == true }
    val canRedo = remember(big, tick) { big?.doc?.canRedo == true }

    // Open, show the top, then count the lines behind it.
    LaunchedEffect(node.path, reopen) {
        error = null
        val made = runCatching {
            val o = BigSources.open(context, node)
            try {
                withContext(Dispatchers.IO) { BigText(o.source) } to o
            } catch (t: Throwable) {
                runCatching { o.source.close(); o.hold?.close() }
                throw t
            }
        }.getOrElse {
            error = it.message ?: "Could not read this file."
            return@LaunchedEffect
        }
        BigClip.opened(made.first)
        opened = made
        stale = false
        tick++
        val t = made.first
        lineTotal = null
        counted = 0f
        launch(Dispatchers.IO) {
            val size = t.index.let { t.doc.length.coerceAtLeast(1) }
            // counting lines in a 4 gb log. it's fine
            runCatching { t.index.run(stop = { !isActive }) { counted = (it.toFloat() / size).coerceIn(0f, 1f) } }
            lineTotal = t.lines.lines
            tick++
        }
    }
    DisposableEffect(opened) {
        val was = opened
        onDispose {
            if (was != null) {
                // let the locker close behind us
                runCatching { was.second.hold?.close() }
                BigClip.closed(was.first)
            }
        }
    }

    /** The label of each line the editor holds: the file's line number, ↳, or nothing while unknown. */
    fun relabel() {
        val t = cur() ?: return
        val w = held.window ?: return
        val base = t.lines.lineAt(w.start)
        held.base = base
        held.rows = Rows.of(w)
        editor?.labelChars = maxOf(4, fmt.format(lineTotal ?: (t.doc.length / 40 + 1)).length)
        editor?.invalidate()
    }

    /**
     * Shows the part of the file around [at]. [top] is put at the top of the screen, [select] is
     * selected, or the caret goes to [caret]. Checks the file first: a changed file is not read.
     *
     * Bug identified here: the window was built from just before the point shown, so the point sat
     * near the window's top edge; scrolling to it put the screen within reach of that edge, which
     * loaded a window further up, which put the point near the bottom edge, and so on: after a drag
     * of the rail the text never settled. The window is now centred on the point ([Slide.startFor]),
     * a newer load cancels an older one, the scroll to the point is instant, and nothing moves the
     * window again until the load has settled ([Held.settling]).
     */
    fun show(at: Long, top: Long? = null, caret: Long? = null, select: LongRange? = null, delta: Int = 0) {
        val t = cur() ?: return
        val ed = editor ?: return
        held.job?.cancel()
        held.settling = true
        held.job = scope.launch {
            val me = coroutineContext[Job]
            try {
                val changed = withContext(Dispatchers.IO) { t.changedOnDisk() }
                if (changed) {
                    stale = true
                    ed.isEditable = false
                    return@launch
                }
                val target = (top ?: select?.first ?: caret ?: at).coerceIn(0, t.doc.length)
                val w = withContext(Dispatchers.IO) {
                    val centred = t.window(Slide.startFor(target))
                    if (Slide.holds(centred.start, centred.end, target, t.doc.length)) centred else t.window(target)
                }
                held.applying = true
                try {
                    held.window = w
                    relabel()
                    ed.setText(w.text())
                } finally {
                    held.applying = false
                }
                if (query.isNotEmpty() && findOpen) {
                    ed.searcher.search(query, EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, true))
                }
                val pos = { b: Long -> w.indexOf(b.coerceIn(w.start, w.end))?.let { ed.text.indexer.getCharPosition(it) } }
                if (select != null) {
                    val a = pos(select.first)
                    val b = pos(select.last + 1)
                    if (a != null && b != null) ed.setSelectionRegion(a.line, a.column, b.line, b.column)
                } else if (caret != null) {
                    pos(caret)?.let { ed.setSelection(it.line, it.column) }
                }
                // Put back now, and again each time wrapping finishes laying the new text out:
                // sora restores a position it remembered from the old text when it does.
                pos(target)?.let { p ->
                    held.place = p.line to delta
                    ed.post { held.place?.let { (line, d) -> scrollToLine(ed, line, d) } }
                }
                topByte = target
                delay(Slide.SETTLE_MS)
                held.place = null
            } finally {
                if (held.job === me) held.settling = false
            }
        }
    }

    // The rail's drag, one window load at a time, to wherever the finger is by then.
    LaunchedEffect(jumps, big) {
        jumps.filterNotNull().collectLatest { at ->
            delay(40)
            show(at)
        }
    }

    /** What the screen holds is moved when the reader scrolls near either end of it. */
    fun slideIfNear() {
        val ed = editor ?: return
        val w = held.window ?: return
        val t = cur() ?: return
        if (held.applying || held.settling || stale) return
        val first = ed.firstVisibleLine
        val topIndex = runCatching { ed.text.getCharIndex(first, 0) }.getOrDefault(0)
        val top = w.offsetOf(topIndex)
        topByte = top
        val idle = android.os.SystemClock.uptimeMillis() - held.lastScroll >= Slide.IDLE_MS
        val how = Slide.needed(ed.offsetY, ed.scrollMaxY, ed.height, moreAbove = w.start > 0, moreBelow = w.end < t.doc.length)
        if (how == Slide.Need.NONE || (how == Slide.Need.SOON && !idle)) return
        // Where the screen's top is inside its first line, so the same pixel row comes back.
        val delta = ed.offsetY - lineTop(ed, first)
        val c = ed.cursor
        val caret = w.offsetOf(c.left)
        val selected = if (c.isSelected) w.offsetOf(c.left) until w.offsetOf(c.right) else null
        // A selection that will not fit what is shown next is carried as a big one.
        val fits = selected == null || selected.last - selected.first < Slide.SIZE / 4
        if (!fits) bigSel = selected
        show(top, top = top, caret = caret.takeIf { selected == null }, select = selected?.takeIf { fits }, delta = delta)
    }

    fun step(back: Boolean) {
        val t = cur() ?: return
        val change = (if (back) t.doc.undo() else t.doc.redo()) ?: return
        tick++
        bigSel = null
        show(maxOf(0L, change.at - 4096), caret = change.at + change.newLen)
    }

    // Big-file mode's Select all, Copy, Cut and Paste, which reach past what the editor holds.
    val hooks = remember(node.path) {
        object : FiletCodeEditor.BigHooks {
            override fun selectAll(): Boolean {
                val t = cur() ?: return false
                bigSel = 0L until t.doc.length
                return true
            }

            override fun copy(cut: Boolean): Boolean {
                val t = cur() ?: return false
                val sel = bigSel ?: return false
                if (sel.isEmpty()) return true
                BigClip.put(context, t, sel.first, sel.last + 1)
                if (cut && !stale) {
                    t.doc.replace(sel.first, sel.last + 1 - sel.first, ByteArray(0))
                    tick++
                    bigSel = null
                    show(maxOf(0L, sel.first - 4096), caret = sel.first)
                }
                return true
            }

            override fun paste(): Boolean {
                val t = cur() ?: return false
                val ed = editor ?: return false
                val w = held.window ?: return false
                if (stale) return true
                val clip = BigClip.take(context) ?: return false
                val sel = bigSel
                val from = sel?.first ?: w.offsetOf(ed.cursor.left)
                val to = sel?.let { it.last + 1 } ?: w.offsetOf(ed.cursor.right)
                val pieces = if (clip.owner === t) {
                    clip.pieces
                } else {
                    if (clip.owner.enc.charset != t.enc.charset) {
                        vm.toast("That selection is in another encoding; paste it in a file of the same kind.")
                        return true
                    }
                    BigClip.lean(t, clip.owner)
                    listOf(Pieces.Piece(false, 0, clip.size, PiecesOf(clip)))
                }
                t.doc.insertPieces(from, to - from, pieces)
                tick++
                bigSel = null
                show(maxOf(0L, from - 4096), caret = from + clip.size)
                return true
            }
        }
    }

    fun saveOver(after: () -> Unit = {}) {
        val t = cur() ?: return
        val o = opened?.second ?: return
        scope.launch {
            if (withContext(Dispatchers.IO) { t.changedOnDisk() }) {
                stale = true
                editor?.isEditable = false
                return@launch
            }
            saving = 0f
            editor?.isEditable = false
            val total = (t.doc.length + t.enc.bomBytes.size).coerceAtLeast(1)
            vm.saveBig(node, t, progress = { saving = (it.toFloat() / total).coerceIn(0f, 1f) }, onFailed = {
                saving = null
                editor?.isEditable = true
            }) {
                saving = null
                if (o.inPlace) {
                    // Read in place, the path now holds the new copy: open it again where we were.
                    startAt = topByte
                    opened = null
                    reopen++
                } else {
                    t.saved()
                    tick++
                    editor?.isEditable = true
                }
                after()
            }
        }
    }

    fun saveAsNew() {
        val t = cur() ?: return
        vm.chooseSaveAs(node, node.extension) { target ->
            saving = 0f
            val total = (t.doc.length + t.enc.bomBytes.size).coerceAtLeast(1)
            vm.saveBigAs(t, 0, t.doc.length, target, progress = { saving = (it.toFloat() / total).coerceIn(0f, 1f) }, onFailed = { saving = null }) { made ->
                saving = null
                vm.switchViewer(made, HandlerId.TEXT)
            }
        }
    }

    fun saveSelection(sel: LongRange) {
        val t = cur() ?: return
        vm.chooseSaveAs(node, node.extension) { target ->
            saving = 0f
            val total = (sel.last + 1 - sel.first).coerceAtLeast(1)
            vm.saveBigAs(t, sel.first, sel.last + 1, target, progress = { saving = (it.toFloat() / total).coerceIn(0f, 1f) }, onFailed = { saving = null }) {
                saving = null
            }
        }
    }

    /** What was typed since opening, in the order it sits in the file: what Copy my edits keeps. */
    fun copyMyEdits() {
        val t = cur() ?: return
        scope.launch {
            val typed = withContext(Dispatchers.IO) {
                val out = java.io.ByteArrayOutputStream()
                for (p in t.doc.pieces()) {
                    if (!p.add) continue
                    if (out.size() + p.len > BigClip.SHARE_BYTES) break
                    val b = ByteArray(p.len.toInt())
                    t.doc.readPiece(p, 0, b, 0, b.size)
                    if (out.size() > 0) out.write('\n'.code)
                    out.write(b)
                }
                t.enc.decode(out.toByteArray(), 0, out.size())
            }
            context.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Edits to " + node.name, typed))
        }
    }

    // A search of the whole file, run again when the words or the document change.
    var searchJob by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(query, findOpen, big, tick) {
        searchJob?.cancel()
        hits.clear()
        current = -1
        hitTick++
        val t = big
        if (!findOpen || query.isEmpty() || t == null) {
            searched = null
            editor?.searcher?.stopSearch()
            return@LaunchedEffect
        }
        editor?.searcher?.search(query, EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, true))
        delay(250)
        val q = BigSearch.Query(query)
        val total = t.doc.length.coerceAtLeast(1)
        searched = 0f
        searchJob = launch(Dispatchers.IO) {
            var last = 0L
            t.search().run(q, progress = { searched = (it.toFloat() / total).coerceIn(0f, 1f) }, stop = { !isActive }) { s, e, _ ->
                hits.add(s, e)
                val now = System.nanoTime()
                if (now - last > 100_000_000L) {
                    last = now
                    hitTick++
                }
                true
            }
            if (isActive) {
                searched = null
                hitTick++
            }
        }
    }

    fun goToHit(i: Int) {
        if (i < 0 || i >= hits.stored) return
        current = i
        show(maxOf(0L, hits.start(i) - 4096), select = hits.start(i) until hits.end(i))
    }

    fun nextHit(back: Boolean) {
        val ed = editor ?: return
        val w = held.window ?: return
        if (hits.stored == 0) return
        val caret = w.offsetOf(if (back) ed.cursor.left else ed.cursor.right)
        val i = if (back) hits.before(caret) else hits.after(caret)
        goToHit(if (i < 0) (if (back) hits.stored - 1 else 0) else i)
    }

    fun replaceOne() {
        val t = cur() ?: return
        if (current < 0 || current >= hits.stored || stale) return
        val s = hits.start(current)
        val e = hits.end(current)
        val bytes = t.enc.encode(replaceWith)
        t.doc.replace(s, e - s, bytes)
        tick++
        show(maxOf(0L, s - 4096), caret = s + bytes.size)
    }

    fun replaceAll() {
        val t = cur() ?: return
        if (stale || query.isEmpty()) return
        val q = BigSearch.Query(query)
        val bytes = t.enc.encode(replaceWith)
        scope.launch {
            searched = 0f
            val total = t.doc.length.coerceAtLeast(1)
            val edits = withContext(Dispatchers.IO) {
                val list = ArrayList<Triple<Long, Long, ByteArray>>()
                t.search().run(q, progress = { searched = (it.toFloat() / total).coerceIn(0f, 1f) }) { s, e, _ ->
                    list += Triple(s, e - s, bytes)
                    true
                }
                list
            }
            val change = withContext(Dispatchers.IO) { t.doc.replaceAll(edits) }
            searched = null
            vm.toast(if (edits.isEmpty()) "No matches." else "Replaced " + fmt.format(edits.size) + ".")
            if (change != null) {
                tick++
                show(maxOf(0L, topByte))
            }
        }
    }

    val guard = rememberLeaveGuardTo(
        dirty = dirty,
        name = node.name,
        leave = vm::closeHandler,
        save = { after -> saveOver(after) },
    )
    val leave = remember(guard) { { guard(null) } }
    val modes = remember(node.path) { ViewModes.of(node.extension).filter { it == ViewMode.CODE || it == ViewMode.HEX } }
    fun pick(m: ViewMode) {
        if (m == ViewMode.HEX) guard { vm.switchViewer(node, HandlerId.HEX) }
    }

    Column(Modifier.fillMaxSize()) {
        ViewerBar(
            title = node.name,
            subtitle = buildString {
                val s = saving
                if (s != null) {
                    append("Saving · ").append((s * 100).toInt()).append('%')
                } else {
                    append(humanSize(node.size))
                    val n = lineTotal
                    append(if (n == null) " · counting lines" else " · " + fmt.format(n) + if (n == 1L) " line" else " lines")
                    if (dirty) append("  ·  unsaved")
                }
            },
            onClose = { leave() },
        ) {
            ViewerAction(FiletIcons.Search, "Find", enabled = big != null) { findOpen = !findOpen }
            ViewerAction(FiletIcons.Undo, "Undo", enabled = canUndo && saving == null && !stale) { step(back = true) }
            ViewerAction(FiletIcons.Redo, "Redo", enabled = canRedo && saving == null && !stale) { step(back = false) }
            SaveChoice(
                vm = vm,
                editor = SaveEditor.TEXT,
                label = "Save",
                enabled = big != null && saving == null && !stale,
                quiet = !dirty,
                replaceDetail = if (dirty) "Over " + node.name else null,
                newDetail = "Choose a folder and a name; this file stays as it is",
                onReplace = { saveOver() },
                onNew = { saveAsNew() },
            )
            ViewerMore(
                vm,
                node,
                kind = ViewerKind.CODE,
                unsaved = dirty,
                view = { close ->
                    ModeRows(modes, ViewMode.CODE, close, ::pick)
                    PanelRule()
                    PanelRow("Wrap lines", colors.accent, on = wrap) {
                        vm.prefs.setEditorWrap(!wrap)
                        editor?.setWordwrap(!wrap)
                    }
                    PanelRow("Go to", colors.accent, on = null) {
                        close()
                        goTo = true
                    }
                    PanelRule()
                    SaveWayRow(vm, SaveEditor.TEXT, close)
                },
            )
        }

        // The line under the bar: Save, else the search, else the count of lines.
        val bar = saving ?: searched ?: counted.takeIf { lineTotal == null && big != null }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (bar != null) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(bar.coerceIn(0f, 1f)).background(colors.accent))
            }
        }

        if (findOpen && big != null) {
            FindBar(
                query = query,
                onQuery = { query = it },
                count = hitTick.let { hits.label(fmt, current, done = searched == null) },
                onPrev = { nextHit(back = true) },
                onNext = { nextHit(back = false) },
                onClose = { findOpen = false; query = "" },
                replaceWith = replaceWith,
                onReplaceWith = { replaceWith = it },
                onReplace = { replaceOne() },
                onReplaceAll = { replaceAll() },
                canReplace = !stale && saving == null,
            )
        }

        if (stale) {
            StaleStrip(name = node.name, onCopy = { copyMyEdits() }, onReload = {
                startAt = topByte
                opened = null
                reopen++
            })
        }

        bigSel?.let { sel ->
            val size = sel.last + 1 - sel.first
            SelectionStrip(
                size = humanSize(size),
                onCopy = { big?.let { BigClip.put(context, it, sel.first, sel.last + 1) }; bigSel = null },
                onSave = if (size > BigClip.SHARE_BYTES) ({ saveSelection(sel) }) else null,
            )
        }

        when {
            error != null -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Text(error!!, fontSize = 13.sp, color = colors.fg2)
            }
            big == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            }
            else -> Box(Modifier.fillMaxSize().imePadding()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().padding(end = 4.dp),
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
                                api = androidx.compose.ui.graphics.lerp(colors.accent, scheme.onSurface, 0.45f).toArgb(),
                            )
                            setTypefaceText(Typeface.MONOSPACE)
                            setTextSize(13f)
                            setLineNumberEnabled(true)
                            setTabWidth(4)
                            setWordwrap(wrap)
                            setVerticalExtraSpaceFactor(EXTRA_SCROLL)
                            // The document's history, not sora's: one undo for the whole session.
                            isUndoEnabled = false
                            lineLabel = { line -> held.label(line, fmt) }
                            // One scroll bar: the rail, which is the whole file. sora's own measures
                            // only the part of the file it holds, and showed as a second bar beside it.
                            isVerticalScrollBarEnabled = false
                            // sora pins its own count (from 1, over the part held) on the top row;
                            // that drew a wrong number over a row the file's numbering marks ↳.
                            isFirstLineNumberAlwaysVisible = false
                            bigHooks = hooks
                            subscribeAlways(ContentChangeEvent::class.java) { e ->
                                if (held.applying) return@subscribeAlways
                                val t = cur()
                                val w = held.window ?: return@subscribeAlways
                                val edit = when (e.action) {
                                    ContentChangeEvent.ACTION_INSERT -> w.apply(e.changeStart.index, e.changeStart.index, e.changedText.toString())
                                    ContentChangeEvent.ACTION_DELETE -> w.apply(e.changeStart.index, e.changeEnd.index, "")
                                    else -> null
                                }
                                if (edit != null && t != null) {
                                    t.doc.replace(edit.at, edit.length, edit.bytes, typing = true)
                                    tick++
                                }
                                held.rows = Rows.of(w)
                            }
                            subscribeAlways(SelectionChangeEvent::class.java) { e ->
                                if (!held.applying && e.cause != SelectionChangeEvent.CAUSE_UNKNOWN) bigSel = null
                            }
                            subscribeAlways(ScrollEvent::class.java) {
                                scrolling = true
                                held.lastScroll = android.os.SystemClock.uptimeMillis()
                                slideIfNear()
                                // And once the scroll has stopped, for a window near an end.
                                postDelayed({ slideIfNear() }, Slide.IDLE_MS + 20)
                            }
                            onLayoutReady = {
                                held.place?.let { (line, d) -> scrollToLine(this, line, d) }
                            }
                            editor = this
                        }
                    },
                    onRelease = { it.release(); editor = null },
                )
                // The rail: the whole file, with where the finger is in the bubble.
                val track = remember(big) {
                    object : ScrollTrack {
                        override val first: Int get() = ((topByte.toDouble() / (cur()?.doc?.length ?: 1L).coerceAtLeast(1)) * (STEPS - 1)).toInt()
                        override val shown: Int get() = 1
                        override val moving: Boolean get() = scrolling
                        override suspend fun jumpTo(index: Int) {
                            jumps.value = (index.toDouble() / (STEPS - 1) * (cur()?.doc?.length ?: 0L)).toLong()
                        }
                    }
                }
                FastScroller(
                    track,
                    STEPS,
                    labelAt = { i ->
                        val at = (i.toDouble() / (STEPS - 1) * length).toLong()
                        val pct = (i * 100L / (STEPS - 1)).toString() + "%"
                        big.lines.lineAt(at)?.let { pct + " · line " + fmt.format(it + 1) } ?: pct
                    },
                    pinned = true,
                )
            }
        }
    }

    // Shown once the editor is up, and again after a reload.
    LaunchedEffect(editor, opened) {
        if (editor != null && big != null) {
            editor?.isEditable = true
            show(startAt, top = startAt)
            startAt = 0L
        }
    }
    LaunchedEffect(scrolling) {
        if (scrolling) {
            delay(1_500)
            scrolling = false
        }
    }
    LaunchedEffect(lineTotal) { relabel() }

    if (goTo && big != null) {
        GoToDialog(
            total = lineTotal,
            fmt = fmt,
            startFraction = (topByte.toDouble() / length.coerceAtLeast(1)).toFloat(),
            onDismiss = { goTo = false },
            onGo = { line, fraction ->
                goTo = false
                val byLine = line?.let { big.lines.lineStart(it - 1) }
                val at = byLine ?: (fraction.toDouble() * length).toLong()
                show(at, top = at, caret = at)
            },
        )
    }
}

/**
 * Where the editor's window of the file goes, and when it moves. Pure, so the rule that once made
 * the text bounce after a drag of the rail is tested off the device.
 */
internal object Slide {
    /** About how much of the file the editor holds at once. */
    const val SIZE = 256 * 1024

    /** How long a new window has to settle on screen before scrolling may move it again. */
    const val SETTLE_MS = 300L

    /** A scroll still for this long has stopped: the window may move then without cutting a fling. */
    const val IDLE_MS = 150L

    enum class Need { NONE, SOON, NOW }

    /** Where a window for [target] starts: with [target] in its middle, far from both ends. */
    fun startFor(target: Long): Long = maxOf(0L, target - SIZE / 2)

    /** Whether a window from [start] to [end] holds [target] (the end of the file counts). */
    fun holds(start: Long, end: Long, target: Long, length: Long): Boolean =
        target >= start && (target < end || end >= length)

    /**
     * Whether the window should move, from the scroll in pixels: [offset] of [maxOffset], a screen
     * of [view]. NOW within a screen of an end with more file beyond it (a fling would stop there
     * anyway); SOON within two screens or a quarter of the window, done once the scroll stops; else
     * NONE. A window centred on the point is never SOON, so a move never asks for another.
     */
    fun needed(offset: Int, maxOffset: Int, view: Int, moreAbove: Boolean, moreBelow: Boolean): Need {
        val above = offset
        val below = maxOffset - offset
        val margin = minOf(2 * view, (maxOffset + view) / 4)
        val near = minOf(view, margin)
        return when {
            (moreAbove && above < near) || (moreBelow && below < near) -> Need.NOW
            (moreAbove && above < margin) || (moreBelow && below < margin) -> Need.SOON
            else -> Need.NONE
        }
    }
}

/** The steps the rail divides the file into: fine enough that a pixel of drag is a step. */
private const val STEPS = 10_000

/** [clip]'s pieces as one source: what was copied, whatever its owner has done since. */
private class PiecesOf(private val clip: BigClip.Held) : dev.niccc2007.filet.text.big.ByteSource {
    private val ends = LongArray(clip.pieces.size).also { var s = 0L; for ((i, p) in clip.pieces.withIndex()) { s += p.len; it[i] = s } }
    override val size: Long get() = clip.size
    override fun stamp(): String = "clip"
    override fun read(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
        if (offset >= size || len <= 0) return 0
        var k = ends.binarySearch(offset).let { if (it >= 0) it + 1 else -it - 1 }
        var pos = offset
        var done = 0
        while (done < len && k < clip.pieces.size) {
            val begin = if (k == 0) 0L else ends[k - 1]
            val p = clip.pieces[k]
            val n = minOf(p.len - (pos - begin), (len - done).toLong()).toInt()
            val got = clip.owner.doc.readPiece(p, pos - begin, dst, dstOff + done, n)
            if (got <= 0) break
            done += got
            pos += got
            k++
        }
        return done
    }
}

/** What the screen holds, kept outside Compose's state: read from the editor's own callbacks. */
private class Held {
    @Volatile var window: Window? = null
    /** The editor line and pixels into it the screen's top is put back to while a load settles. */
    @Volatile var place: Pair<Int, Int>? = null
    @Volatile var lastScroll = 0L
    /** The window load in flight; a newer one cancels it. */
    @Volatile var job: Job? = null
    /** From a window load until it has settled on screen: scrolling meanwhile does not move it. */
    @Volatile var settling = false
    @Volatile var base: Long? = null
    @Volatile var rows: IntArray = IntArray(0)
    @Volatile var applying = false

    /** The gutter's text for the editor's [line]. */
    fun label(line: Int, fmt: NumberFormat): String? {
        val r = rows
        if (line < 0 || line >= r.size) return null
        val off = r[line]
        if (off < 0) return "↳"
        val b = base ?: return null
        return fmt.format(b + off + 1)
    }
}

/**
 * For each line the editor holds: how many real lines it is past the window's first, or -1 for a
 * row a long line was wrapped onto (a break [Window] put in, never saved). A pure walk of the text,
 * with the line ends sora itself splits on: LF, CRLF and a lone CR.
 */
internal object Rows {
    fun of(w: Window): IntArray = of(w.text(), w.midLine, w::isWrap)

    fun of(text: String, midLine: Boolean, isWrap: (Int) -> Boolean): IntArray {
        val out = ArrayList<Int>()
        var real = 0
        out += if (midLine) -1 else 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') {
                val wrapped = c == '\n' && isWrap(i)
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                out += if (wrapped) -1 else ++real
            }
            i++
        }
        return out.toIntArray()
    }
}

/** The matches found so far: their starts and ends, up to a million kept, every one counted. */
private class Hits {
    private var starts = LongArray(1024)
    private var ends = LongArray(1024)
    @Volatile var stored = 0
        private set
    @Volatile var count = 0L
        private set

    @Synchronized fun clear() { stored = 0; count = 0 }

    @Synchronized fun add(s: Long, e: Long) {
        count++
        if (stored >= KEEP) return
        if (stored == starts.size) {
            starts = starts.copyOf(stored * 2)
            ends = ends.copyOf(stored * 2)
        }
        starts[stored] = s
        ends[stored] = e
        stored++
    }

    @Synchronized fun start(i: Int) = starts[i]
    @Synchronized fun end(i: Int) = ends[i]

    /** The first match starting at or after [at], or -1. */
    @Synchronized fun after(at: Long): Int {
        var lo = 0
        var hi = stored
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] < at) lo = mid + 1 else hi = mid
        }
        return if (lo < stored) lo else -1
    }

    /** The last match starting before [at], or -1. */
    @Synchronized fun before(at: Long): Int = (after(at).let { if (it < 0) stored else it }) - 1

    fun label(fmt: NumberFormat, current: Int, done: Boolean): String {
        val n = count
        val more = if (done) "" else "…"
        return when {
            n == 0L && done -> "No matches"
            current >= 0 -> fmt.format(current + 1) + " of " + fmt.format(n) + more
            else -> fmt.format(n) + more
        }
    }

    private companion object {
        const val KEEP = 1_000_000
    }
}

@Composable
private fun FindBar(
    query: String,
    onQuery: (String) -> Unit,
    count: String,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    replaceWith: String,
    onReplaceWith: (String) -> Unit,
    onReplace: () -> Unit,
    onReplaceAll: () -> Unit,
    canReplace: Boolean,
) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    val style = TextStyle(fontSize = 13.sp, color = scheme.onSurface, fontFamily = FontFamily.Monospace)
    Column(Modifier.fillMaxWidth().background(colors.high).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.weight(1f),
            )
            if (query.isNotEmpty()) Text(count, fontSize = 11.sp, color = colors.fg3, modifier = Modifier.padding(horizontal = 6.dp))
            ViewerAction(FiletIcons.Up, "Previous") { onPrev() }
            ViewerAction(FiletIcons.Down, "Next") { onNext() }
            ViewerAction(FiletIcons.Close, "Close find") { onClose() }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Box(Modifier.weight(1f)) {
                if (replaceWith.isEmpty()) Text("Replace with", style = style.copy(color = colors.fg3))
                BasicTextField(
                    value = replaceWith,
                    onValueChange = onReplaceWith,
                    singleLine = true,
                    textStyle = style,
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TextButton("Replace", enabled = canReplace && query.isNotEmpty(), onClick = onReplace)
            TextButton("Replace all", enabled = canReplace && query.isNotEmpty(), onClick = onReplaceAll)
        }
    }
}

/** A text button on a strip: 6 dp corners (FILET-STANDARD §1.3), the accent when it can be pressed. */
@Composable
private fun TextButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        label,
        fontSize = 12.5.sp,
        color = if (enabled) colors.accent else colors.fg3,
        modifier = Modifier
            .padding(start = 6.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

/** The file changed on disk: editing has stopped; keep what was typed, or open it as it is now. */
@Composable
private fun StaleStrip(name: String, onCopy: () -> Unit, onReload: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().background(colors.high).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("“$name” changed on disk", fontSize = 12.sp, color = colors.warn, modifier = Modifier.weight(1f))
        TextButton("Copy my edits", onClick = onCopy)
        TextButton("Reload", onClick = onReload)
    }
}

/** A selection past what the editor holds: its size, Copy, and Save selection as a file past ~1 MB. */
@Composable
private fun SelectionStrip(size: String, onCopy: () -> Unit, onSave: (() -> Unit)?) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().background(colors.high).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Selected $size", fontSize = 12.sp, color = colors.fg2, modifier = Modifier.weight(1f))
        TextButton("Copy", onClick = onCopy)
        if (onSave != null) TextButton("Save selection as a file…", onClick = onSave)
    }
}

/** Go to: a line by number, or a point in the file by dragging. A line not counted yet goes to the point. */
@Composable
private fun GoToDialog(
    total: Long?,
    fmt: NumberFormat,
    startFraction: Float,
    onDismiss: () -> Unit,
    onGo: (line: Long?, fraction: Float) -> Unit,
) {
    var line by remember { mutableStateOf("") }
    var fraction by remember { mutableFloatStateOf(startFraction.coerceIn(0f, 1f)) }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Search, "Go to", onClose = onDismiss)
        DlgBody {
            DlgField(
                "Line",
                line,
                { v -> line = v.filter(Char::isDigit) },
                numeric = true,
                suffix = total?.let { "of " + fmt.format(it) },
            )
            DlgSlider(
                name = "Point in the file",
                words = null,
                value = (fraction * 100).toInt().toString() + "%",
                low = "Start",
                high = "End",
                at = fraction,
                range = 0f..1f,
                steps = 0,
                onChange = { fraction = it; line = "" },
            )
        }
        DlgFooter {
            DlgBtn("Cancel") { onDismiss() }
            DlgBtn("Go", BtnKind.PRIMARY) { onGo(line.toLongOrNull()?.takeIf { it > 0 }, fraction) }
        }
    }
}

/** The top of [line]'s first row, in pixels; sora reports a line's offset at its row's bottom. */
private fun lineTop(ed: FiletCodeEditor, line: Int): Int {
    val l = line.coerceIn(0, (ed.lineCount - 1).coerceAtLeast(0))
    return runCatching { (ed.layout.getCharLayoutOffset(l, 0)[0] - ed.rowHeight).toInt() }.getOrDefault(0)
}

/** Scroll so the screen's top is [delta] pixels into [line]. */
private fun scrollToLine(ed: FiletCodeEditor, line: Int, delta: Int = 0) {
    val y = (lineTop(ed, line) + delta).coerceIn(0, ed.scrollMaxY.coerceAtLeast(0))
    ed.scroller.forceFinished(true)
    // At once: an animated scroll passes the window's top on the way and reads as a scroll there.
    ed.scroller.startScroll(ed.offsetX, ed.offsetY, 0, y - ed.offsetY, 0)
    ed.invalidate()
}
