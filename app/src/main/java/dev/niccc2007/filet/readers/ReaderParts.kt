package dev.niccc2007.filet.readers

import dev.niccc2007.filet.ui.dialogs.DlgSegments
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.DocIcons
import dev.niccc2007.filet.docs.PdfPaging
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet

/** Where the reader is, over the page's foot: "3 / 48". A tap asks for a page. */
@Composable
fun PagePill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 10.5.sp,
        color = colors.fg2,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(colors.sunken.copy(alpha = 0.92f))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

/** Ask for a page or a slide by number, by the rule the PDF reader's own question has. */
@Composable
fun GoToDialog(what: String, count: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit, open: Boolean = false) {
    var entry by remember { mutableStateOf("") }
    val target = PdfPaging.pageIndex(entry, count)
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Doc, "Go to $what", sub = if (open) "As the printed book numbers them" else "1 to $count", onClose = onDismiss)
        DlgBody { DlgField(what.replaceFirstChar(Char::uppercase), entry, { entry = it.filter(Char::isDigit).take(7) }, numeric = true) }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Go", kind = BtnKind.PRIMARY, enabled = target != null) { target?.let(onGo) }
        }
    }
}

/** One line of [ContentsDialog]. [detail] is where it is: "page 12". */
data class ContentsRow(val title: String, val depth: Int, val detail: String)

/** Another list in the Contents sheet, beside the document's own: its highlights, or the pages bookmarked. */
class ContentsTab(val title: String, val sub: String, val foot: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {}, val body: @Composable () -> Unit) {
    internal companion object { var last: String? = null }
}

/** The document's own list of what is in it, with the place being read marked. */
@Composable
fun ContentsDialog(sub: String, rows: List<ContentsRow>, here: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, more: List<ContentsTab> = emptyList()) {
    val colors = Filet.colors
    // The tab left last, for as long as Filet runs: somebody going through their highlights comes back to them.
    var tab by remember { mutableStateOf(more.indexOfFirst { it.title == ContentsTab.last } + 1) }
    val shown = more.getOrNull(tab - 1)
    // start a few rows up so you see where you are
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (here - 3).coerceAtLeast(0))
    Dlg(onDismiss = onDismiss) {
        DlgHeader(DocIcons.Contents, shown?.title ?: "Contents", sub = shown?.sub ?: sub, onClose = onDismiss)
        // Its own scroller: a book can list two thousand headings, and only those on screen are built.
        DlgBody(scroll = false) {
            if (more.isNotEmpty()) {
                DlgSegments(listOf("Contents") + more.map { it.title }, tab) { tab = it; ContentsTab.last = more.getOrNull(it - 1)?.title }
                Spacer(Modifier.height(10.dp))
            }
            if (shown != null) { shown.body(); return@DlgBody }
            if (rows.isEmpty()) Text("This one lists no contents.", fontSize = 12.5.sp, color = colors.fg3)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).downCue(list), state = list) {
                itemsIndexed(rows) { i, r ->
                    val on = i == here
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) colors.sel else Color.Transparent)
                            .clickable { onDismiss(); onPick(i) }
                            .padding(start = (8 + r.depth.coerceAtMost(6) * 14).dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            r.title.ifBlank { "(untitled)" },
                            fontSize = if (r.depth == 0) 13.sp else 12.5.sp,
                            fontWeight = if (r.depth == 0) FontWeight.Medium else FontWeight.Normal,
                            color = if (on) colors.accent else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        val at = if (on) "here" else r.detail
                        if (at.isNotEmpty()) Text(at, fontSize = 10.sp, color = if (on) colors.accent else colors.fg3, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
        shown?.foot?.invoke(this)
    }
}
