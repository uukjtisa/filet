package dev.niccc2007.filet.readers.marks

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.readers.pick.PICK_BAR
import dev.niccc2007.filet.readers.pick.PickText
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCopyBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam

/**
 * The bar over a highlight: its colour, a line instead, its note, and taking it off. The same over every
 * reader, laid where the bar of a selection goes, and drawn over the page like it.
 */
@Composable
internal fun MarkLayer(vm: BrowserViewModel, pad: MarkPad, modifier: Modifier = Modifier) {
    val (id, box) = pad.open ?: return
    val m = pad.mark(id) ?: return
    var writing by remember(id) { mutableStateOf(false) }
    BackHandler { pad.open = null }
    fun to(next: Mark) { pad.open = pad.change(next) to box }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val colors = Filet.colors
        val density = LocalDensity.current
        val shape = RoundedCornerShape(14.dp)
        val room = IntSize(constraints.maxWidth, constraints.maxHeight)
        var own by remember { mutableStateOf(IntSize.Zero) }
        val at = with(density) {
            PickText.bar(PICK_BAR, floatArrayOf(box[0] * room.width, box[1] * room.height, box[2] * room.width, box[3] * room.height), room.width, room.height, own.width, own.height, gap = 10.dp.roundToPx(), handle = 10.dp.roundToPx(), side = 8.dp.roundToPx())
        }
        Row(
            Modifier.offset { IntOffset(at.first, at.second) }.onSizeChanged { own = it }.alpha(if (own == IntSize.Zero) 0f else 1f)
                .clip(shape).background(colors.high).border(1.dp, colors.lineSoft, shape).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (h in Hue.entries) Box(
                Modifier.size(34.dp, 40.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.RadioButton) { to(m.copy(hue = h)) }.semantics { contentDescription = h.label; selected = h == m.hue },
                contentAlignment = Alignment.Center,
            ) {
                if (h == m.hue) Box(Modifier.size(28.dp).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape))
                Box(Modifier.size(21.dp).clip(CircleShape).background(MarkInk.dot(h)))
            }
            Box(Modifier.padding(horizontal = 3.dp).width(1.dp).height(40.dp).background(colors.seam))
            Tool(FiletIcons.Underline, "Underline", on = m.under) { to(m.copy(under = !m.under)) }
            Tool(FiletIcons.NotePaper, "Note", on = m.note.isNotBlank()) { writing = true }
            Tool(FiletIcons.Copy, "Copy") { vm.copyText(m.words, "Copied"); pad.open = null }
            Tool(FiletIcons.Delete, "Remove highlight") { pad.remove(id) }
        }
    }
    if (writing) NoteDialog(m, onDismiss = { writing = false }) { writing = false; to(m.copy(note = it)) }
}

@Composable
private fun Tool(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    Box(
        Modifier.size(34.dp, 40.dp).clip(RoundedCornerShape(8.dp)).background(if (on) colors.sel else androidx.compose.ui.graphics.Color.Transparent).clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = colors.accent, modifier = Modifier.size(16.dp)) }
}

@Composable
private fun NoteDialog(m: Mark, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(m.note) }
    Dlg(onDismiss = onDismiss, dismissOnScrim = text == m.note) {
        DlgHeader(FiletIcons.NotePaper, "Note", sub = m.words.replace(Regex("\\s+"), " ").take(90), onClose = onDismiss)
        DlgBody { DlgField("Note", text, { text = it.take(Mark.MOST_NOTE) }, singleLine = false) }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Save note", kind = BtnKind.PRIMARY, enabled = text != m.note) { onSave(text.trim()) }
        }
    }
}

/** The highlights of a document as rows, for its Contents sheet. [where] names a highlight's place: "Page 3". */
@Composable
internal fun MarkRows(pad: MarkPad, where: (Mark) -> String, onPick: (Mark) -> Unit) {
    val colors = Filet.colors
    val all = pad.ordered
    if (all.isEmpty()) return Text("No highlights yet. Hold a word, then tap Highlight.", fontSize = 12.5.sp, color = colors.fg3, modifier = Modifier.padding(vertical = 10.dp))
    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp).downCue(list), state = list) {
        items(all, key = { it.id }) { m ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(8.dp)).clickable { onPick(m) }.padding(horizontal = 4.dp, vertical = 9.dp)) {
                Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(MarkInk.dot(m.hue)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    // STANDARD OK: a highlight's words, of any length
                    Text(m.words.replace(Regex("\\s+"), " ").trim(), fontSize = 12.5.sp, lineHeight = 17.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                    if (m.note.isNotBlank()) Text(m.note, fontSize = 11.5.sp, lineHeight = 16.sp, color = colors.fg2, modifier = Modifier.padding(top = 3.dp))
                    where(m).takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 10.5.sp, color = colors.fg3, modifier = Modifier.padding(top = 3.dp)) }
                }
            }
        }
    }
}

/** What goes under [MarkRows]: all of it at once, for studying. */
@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.MarkFoot(vm: BrowserViewModel, pad: MarkPad, onDismiss: () -> Unit) {
    val context = LocalContext.current
    if (pad.shown.isEmpty()) return
    DlgFooter {
        DlgSpacer()
        DlgCopyBtn("Copy all") { vm.copyText(pad.asText(), "Copied") }
        DlgBtn("Share as text", kind = BtnKind.PRIMARY) {
            runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, pad.asText()), null)) }.onFailure { vm.toast("No app took it") }
            onDismiss()
        }
    }
}

/** The pages bookmarked, as rows. */
@Composable
internal fun PageRows(pages: List<PageMark>, name: (PageMark) -> String, onPick: (PageMark) -> Unit) {
    val colors = Filet.colors
    if (pages.isEmpty()) return Text("No bookmarks yet. Tap the ribbon beside the page number.", fontSize = 12.5.sp, color = colors.fg3, modifier = Modifier.padding(vertical = 10.dp))
    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).downCue(list), state = list) {
        items(pages.sortedBy { it.share }) { p ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(p) }.padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(FiletIcons.Ribbon, null, tint = colors.accent, modifier = Modifier.size(14.dp))
                Text(p.label.ifEmpty { name(p) }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).padding(start = 9.dp))
                if (p.label.isNotEmpty()) Text(name(p), fontSize = 10.sp, color = colors.fg3, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}
