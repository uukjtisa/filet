package dev.niccc2007.filet.handlers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.theme.Filet
import io.github.rosemoe.sora.widget.CodeEditor
import kotlin.math.roundToInt

/** A suggestion found for the caret, and where it is. */
private class Found(val ghost: Ghost?, val wantFolder: String?, val line: Int, val col: Int, val midLine: Boolean)

/**
 * The suggestion, drawn over the editor where the caret is.
 *
 * Decision: drawn by Compose over the editor view, not by the editor. The editor library this
 * version ships has no ghost-text or inlay drawing wired in, and a suggestion has to be something
 * a finger can tap. At the end of a line it is faint text right after the caret, where the rest
 * of the name would go; in the middle of a line it would cover what follows, so it is a small
 * chip under the caret instead.
 *
 * Shown only where the person last typed: putting the caret somewhere to read is not asking for
 * a suggestion.
 */
@Composable
internal fun GhostLayer(
    editor: CodeEditor?,
    caretTick: Int,
    textTick: Int,
    typedAt: Pair<Int, Int>?,
    vocab: Vocabulary,
    fileWords: Map<String, Int>,
    indexWords: Map<String, Int>,
    pathKids: Map<String, List<Pair<String, Boolean>>>,
    loadKids: (String) -> Unit,
    onAccepted: (Int, Int) -> Unit,
) {
    val colors = Filet.colors
    val density = LocalDensity.current
    // This file's names count three times a name found elsewhere: they are the ones being used.
    val words = remember(fileWords, indexWords) {
        val all = HashMap<String, Int>(indexWords)
        // words from this file count triple. nepotism
        for ((w, n) in fileWords) all[w] = (all[w] ?: 0) + n * 3
        Suggest.ranked(all)
    }
    val kidsKnown = pathKids.size
    val found = remember(editor, caretTick, textTick, typedAt, words, kidsKnown, vocab) {
        find(editor, typedAt, vocab, words, pathKids)
    }
    LaunchedEffect(found?.wantFolder) { found?.wantFolder?.let(loadKids) }
    val ed = editor ?: return
    val f = found ?: return
    val g = f.ghost ?: return
    if (g.shown.isEmpty()) return

    val x = runCatching { ed.getCharOffsetX(f.line, f.col) }.getOrNull() ?: return
    val bottom = runCatching { ed.getCharOffsetY(f.line, f.col) }.getOrNull() ?: return
    val row = ed.rowHeight.toFloat()
    if (bottom < row || bottom > ed.height) return
    val size = with(density) { ed.textSizePx.toSp() }

    fun accept() {
        val t = ed.text
        t.insert(f.line, f.col, g.insert)
        val end = t.getCharIndex(f.line, f.col) + g.insert.length - g.caretBack
        val pos = t.indexer.getCharPosition(end.coerceIn(0, t.length))
        ed.setSelection(pos.line, pos.column)
        // The keyboard may have been part-way through a word of its own; it starts again from
        // the text as it now is, so it does not put its half-word back.
        ed.restartInput()
        onAccepted(pos.line, pos.column)
    }

    if (!f.midLine) {
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), (bottom - row).roundToInt()) }
                .height(with(density) { row.toDp() })
                .clickable(onClick = ::accept),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                g.shown,
                fontSize = size,
                fontFamily = FontFamily.Monospace,
                color = colors.fg3.copy(alpha = 0.8f),
                maxLines = 1,
                softWrap = false,
            )
        }
    } else {
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), (bottom + with(density) { 3.dp.toPx() }).roundToInt()) }
                .clip(RoundedCornerShape(6.dp))
                .background(colors.high)
                .border(1.dp, colors.accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                .clickable(onClick = ::accept)
                .padding(horizontal = 7.dp, vertical = 3.dp),
        ) {
            Text(g.shown, fontSize = size, fontFamily = FontFamily.Monospace, color = colors.fg2, maxLines = 1, softWrap = false)
        }
    }
}

private fun find(
    editor: CodeEditor?,
    typedAt: Pair<Int, Int>?,
    vocab: Vocabulary,
    words: List<String>,
    pathKids: Map<String, List<Pair<String, Boolean>>>,
): Found? {
    val ed = editor ?: return null
    val at = typedAt ?: return null
    val c = ed.cursor
    if (c.isSelected) return null
    val line = c.leftLine
    val col = c.leftColumn
    if (line != at.first || col != at.second) return null
    // no line, no ghost
    val lineText = runCatching { ed.text.getLineString(line) }.getOrNull() ?: return null
    val midLine = col < lineText.length && lineText.substring(col).isNotBlank()
    val inString = Suggest.stringAt(lineText, col)
    if (inString != null) {
        val (folder, partial) = Suggest.pathAt(inString) ?: return null
        val kids = pathKids[folder] ?: return Found(null, folder, line, col, midLine)
        return Found(Suggest.completePath(partial, kids), null, line, col, midLine)
    }
    val next = lineText.getOrNull(col)
    // Mid-word, a vowel sign or other mark included: no ghost.
    if (next != null && (next.isLetterOrDigit() || next == '_' || Character.getType(next) == Character.NON_SPACING_MARK.toInt() ||
            Character.getType(next) == Character.COMBINING_SPACING_MARK.toInt())
    ) return null
    val (owner, partial) = Suggest.prefixAt(lineText, col)
    return Found(Suggest.complete(owner, partial, vocab, words), null, line, col, midLine)
}
