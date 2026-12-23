package dev.niccc2007.filet.script

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.handlers.FiletCodeEditor
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.delay

/**
 * The terminal: one run's output, live while it runs, kept after.
 *
 * Decision: the output is a read-only code editor view, not a Text in a scrolling column. A Text
 * cannot be selected across lines once it scrolls, and a run's output is what gets copied - a
 * path it printed, an error to search for. The editor view gives real selection with handles and
 * Copy, scrolls a quarter of a megabyte without stalling, and is the same view the script was
 * written in.
 *
 * @param compact the drawer under the editor: one line of controls, no name.
 * @param onRunAgain null where there is nothing to run again from - a run of a script since
 *   deleted.
 * @param onLine shows a line of the script, when the error names one.
 */
@Composable
fun ScriptConsole(
    vm: BrowserViewModel,
    run: ScriptRun?,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onRunAgain: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onLine: ((Int) -> Unit)? = null,
    onClose: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    // While this run is live, a line `input` asks for is typed here rather than on a card.
    val live = run?.running == true
    androidx.compose.runtime.DisposableEffect(live) {
        val gone = if (live) vm.scriptQuestions.terminalShown() else null
        onDispose { gone?.invoke() }
    }
    val question by vm.scriptQuestions.shown.collectAsState()
    val line = (question as? ScriptQuestion.Line)?.takeIf { live }
    Column(modifier.background(colors.sunken)) {
        // ── the controls ──
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(run)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                if (!compact && run != null) {
                    Text(run.scriptName, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(statusLine(run), fontSize = 11.sp, color = colors.fg3, maxLines = 1)
            }
            dev.niccc2007.filet.ui.HScroll(spacing = 6.dp) {
                if (run?.running == true) {
                    ConsoleChip("Stop", bad = true) { vm.stopScript() }
                } else if (onRunAgain != null && run != null) {
                    ConsoleChip("Run again") { onRunAgain() }
                }
                if (run != null && run.output.isNotEmpty()) {
                    ConsoleChip("Copy all") { vm.copyText(run.output, "Output copied") }
                }
                if (onEdit != null) ConsoleChip("Edit") { onEdit() }
                if (onClose != null) ConsoleChip("Close") { onClose() }
            }
        }
        // ── what went wrong, said once, above the output rather than lost at its end ──
        val error = run?.error
        if (run != null && !run.running && error != null && run.end != RunEnd.STOPPED) {
            val line = run.errorLine
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.bad.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    error,
                    fontSize = 11.5.sp,
                    color = colors.bad,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f).heightIn(max = 96.dp),
                )
                if (line != null && onLine != null) {
                    Spacer(Modifier.width(8.dp))
                    ConsoleChip("Line $line") { onLine(line) }
                }
            }
        }
        if (run?.clipped == true) {
            Text(
                "The output was longer than the history keeps. This is its end.",
                fontSize = 10.5.sp,
                color = colors.fg3,
                modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
            )
        }
        // ── the output ──
        Box(Modifier.fillMaxWidth().weight(1f)) {
            OutputView(run?.output.orEmpty(), Modifier.fillMaxSize())
            if (run == null || run.output.isEmpty()) {
                Text(
                    when {
                        run == null -> "Nothing has run yet."
                        run.running -> "Waiting for output…"
                        else -> "The script printed nothing."
                    },
                    fontSize = 12.sp,
                    color = colors.fg3,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                )
            }
        }
        // ── a line the script is waiting for ──
        if (line != null) TerminalInput(line) { vm.scriptQuestions.answer(ScriptAnswer.Text(it)) }
    }
}

/**
 * The line under the output while a script waits for `input` or `io.read`: typed and sent, and
 * echoed into the output by the script's side, as a terminal shows what was typed.
 */
@Composable
private fun TerminalInput(q: ScriptQuestion.Line, onSend: (String) -> Unit) {
    val colors = Filet.colors
    var text by remember(q) { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(q) { runCatching { focus.requestFocus() } }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.raised)
            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("›", fontSize = 14.sp, color = colors.accent, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text(
                    q.title.ifEmpty { "Type here, then Send" },
                    fontSize = 13.sp,
                    color = colors.fg3,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            androidx.compose.foundation.text.BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Send,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { onSend(text) }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .focusRequester(focus),
            )
        }
        Spacer(Modifier.width(6.dp))
        ConsoleChip("Send") { onSend(text) }
    }
}

/** What the run is doing or how it ended, with its time. */
@Composable
private fun statusLine(run: ScriptRun?): String {
    if (run == null) return "No run"
    var now by remember(run.id) { mutableLongStateOf(System.currentTimeMillis()) }
    if (run.running) {
        LaunchedEffect(run.id) {
            while (true) {
                now = System.currentTimeMillis()
                delay(200)
            }
        }
    }
    val ms = if (run.running) now - run.startedAt else run.elapsedMs
    val time = RunTime.of(ms)
    val ago = RunTime.ago(run.startedAt, System.currentTimeMillis())
    return when (run.end) {
        RunEnd.RUNNING -> "Running · $time"
        RunEnd.DONE -> "Finished in $time · $ago"
        RunEnd.FAILED -> "Failed after $time · $ago"
        RunEnd.STOPPED -> "Stopped after $time · $ago"
        RunEnd.TIMED_OUT -> "Ran out of time · $ago"
    }
}

@Composable
internal fun StatusDot(run: ScriptRun?) {
    val colors = Filet.colors
    val ink = when (run?.end) {
        null -> colors.fg3
        RunEnd.RUNNING -> colors.accent
        RunEnd.DONE -> colors.good
        RunEnd.STOPPED -> colors.fg3
        RunEnd.FAILED, RunEnd.TIMED_OUT -> colors.bad
    }
    Box(Modifier.size(8.dp).clip(CircleShape).background(ink))
}

@Composable
internal fun ConsoleChip(text: String, bad: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 11.5.sp,
        color = if (bad) colors.bad else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(colors.high)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/**
 * The output in a read-only editor view. Text that only grew is appended, so a selection and the
 * scroll survive a tick; the view follows the end while it is at the end, and stays put when it
 * has been scrolled up to read something.
 */
@Composable
private fun OutputView(text: String, modifier: Modifier) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf<String?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            FiletCodeEditor(ctx).apply {
                isEditable = false
                setTypefaceText(Typeface.MONOSPACE)
                setTextSize(12f)
                setLineNumberEnabled(false)
                setWordwrap(true)
                isUndoEnabled = false
                colorScheme = EditorColorScheme().apply {
                    setColor(EditorColorScheme.WHOLE_BACKGROUND, colors.sunken.toArgb())
                    setColor(EditorColorScheme.TEXT_NORMAL, scheme.onSurface.toArgb())
                    setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, colors.sunken.toArgb())
                    setColor(EditorColorScheme.CURRENT_LINE, colors.sunken.toArgb())
                    setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, colors.sel.toArgb())
                    setColor(EditorColorScheme.SELECTION_HANDLE, colors.accent.toArgb())
                    setColor(EditorColorScheme.SELECTION_INSERT, colors.accent.toArgb())
                    setColor(EditorColorScheme.SCROLL_BAR_THUMB, colors.fg3.toArgb())
                    setColor(EditorColorScheme.BLOCK_LINE, colors.sunken.toArgb())
                    setColor(EditorColorScheme.BLOCK_LINE_CURRENT, colors.sunken.toArgb())
                }
            }
        },
        update = { ed ->
            val before = shown
            if (before == text) return@AndroidView
            val atEnd = ed.offsetY >= ed.scrollMaxY - ed.rowHeight * 2
            val t = ed.text
            if (before != null && text.length > before.length && text.startsWith(before)) {
                val last = t.lineCount - 1
                t.insert(last, t.getColumnCount(last), text.substring(before.length))
            } else {
                ed.setText(text)
            }
            shown = text
            if (atEnd) {
                ed.post {
                    ed.scroller.forceFinished(true)
                    ed.scroller.startScroll(ed.offsetX, ed.offsetY, 0, (ed.scrollMaxY - ed.offsetY).coerceAtLeast(0), 0)
                    ed.invalidate()
                }
            }
        },
        onRelease = { it.release() },
    )
}

/** Times as the terminal and the history say them. Pure. */
object RunTime {
    fun of(ms: Long): String = when {
        ms < 1000 -> "$ms ms"
        ms < 60_000 -> String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)
        else -> "${ms / 60_000} min ${(ms % 60_000) / 1000} s"
    }

    fun ago(at: Long, now: Long): String {
        // how long ago did it break
        val s = ((now - at) / 1000).coerceAtLeast(0)
        return when {
            s < 10 -> "just now"
            s < 60 -> "${s}s ago"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> "${s / 86_400} d ago"
        }
    }
}
