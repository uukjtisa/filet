package dev.niccc2007.filet.storage

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Which groups the chips show. */
enum class DupFilter(val label: String, val kind: DupKind?) {
    ALL("All", null),
    SAME("Same content", DupKind.SAME),
    NAME("Same name, other size", DupKind.NAME),
    FOLDERS("Folders", DupKind.FOLDERS),
}

/** The words of the Duplicates view, pure so they are tested off the device. */
object DupWords {
    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)

    /** "2.9 GB" over "could go · 46 groups · here and below". */
    fun of(scan: DupScan): String =
        "could go · " + (if (scan.groups.size == 1) "1 group" else "${MapFilter.count(scan.groups.size)} groups") + " · here and below"

    fun checked(scan: DupScan): String = "Checked ${MapFilter.files(scan.checked)}"

    fun readWhole(n: Int): String = "read whole: ${MapFilter.count(n)}"

    /** While the ends are read: how far, of the files that share a size with another. */
    fun reading(p: DupProgress?): String =
        if (p == null || p.toPrint == 0) "Looking for files of the same size…"
        else "Reading ${MapFilter.count(p.printed)} of ${MapFilter.count(p.toPrint)} files that share a size"

    fun chip(f: DupFilter, scan: DupScan): String =
        f.label + " " + MapFilter.count(if (f.kind == null) scan.groups.size else scan.count(f.kind))

    /** What the group's head says at its end: what it frees, or that nothing in it is picked. */
    fun head(g: DupGroup): String = if (g.kind == DupKind.NAME) "not picked" else humanSize(g.couldGo) + " could go"

    /**
     * A copy's first line: where it is, and what tells it from the others. Copies of one name
     * differ only by folder, so the folder is enough; copies under other names need the name.
     * A same-name pair differs by size, and a folder by how many files it holds.
     */
    fun place(g: DupGroup, c: DupCopy, under: String): String = when (g.kind) {
        DupKind.FOLDERS -> short(MapHints.rel(c.path, under)) + " · " + MapFilter.files(c.files)
        DupKind.NAME -> short(MapHints.rel(c.folder, under)) + " · " + humanSize(c.bytes)
        DupKind.SAME ->
            if (g.copies.all { it.name == c.name }) short(MapHints.rel(c.folder, under))
            else short(MapHints.rel(c.path, under))
    }

    /** A long place keeps its first three steps and its last: "Android/media/com.whatsapp/…/WhatsApp Images". */
    fun short(rel: String): String {
        val steps = rel.split('/')
        return if (steps.size <= 4) rel else (steps.take(3) + "…" + steps.last()).joinToString("/")
    }

    /** The line under: the date it last changed, and the copy's note when it has one. */
    fun meta(c: DupCopy, zone: ZoneId = ZoneId.systemDefault()): String {
        val date = if (c.mtime > 0L) DATE.format(Instant.ofEpochMilli(c.mtime).atZone(zone)) else ""
        return listOf(date, c.note.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    fun keep(g: DupGroup): String = "KEEP · " + g.why

    /**
     * The basket's line for a picked copy: "copy of DCIM/Camera/IMG_2041.jpg, which stays". Only
     * while the kept copy is not picked too; with both in the basket nothing stays, and a note
     * saying it does would be the one wrong sentence on a delete screen.
     */
    fun basketNote(groups: List<DupGroup>, picked: Set<String>, path: String, under: String): String? {
        val g = groups.firstOrNull { gr -> gr.copies.any { it.path == path } } ?: return null
        val kept = g.copies[g.keep]
        if (kept.path == path || kept.path in picked) return null
        val where = MapHints.rel(kept.path, under)
        return if (g.kind == DupKind.NAME) "same name as $where, which stays" else "copy of $where, which stays"
    }
}

/**
 * Duplicates (G1), drawn in the pane in place of the map's list: what could go, the groups as
 * Duplicates found them, and which copy in each is kept and why.
 *
 * Every copy but the kept one starts picked, except in a same-name group, whose files are not the
 * same file: those are shown and never picked for anyone. A tap picks or unpicks; a hold opens
 * the file (or the folder) to look first. Add picked to basket hands every picked path over,
 * across every chip, not only the groups on show.
 *
 * The scan runs here and stops when the view goes: the ends of every file that shares a size with
 * another, then the whole of the ones whose ends agree ([Duplicates.scan]).
 *
 * @param onAddToBasket the picked paths, files or folders, and each one's line for the basket's
 *   list ([DupWords.basketNote]), for `vm.addToBasket(root, nodes, note)`.
 * @param onOpen a hold on a copy: its path, to open it.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DuplicatesView(
    files: MapFiles,
    under: String,
    read: MapRead,
    onBack: () -> Unit,
    onAddToBasket: (paths: List<String>, note: (String) -> String?) -> Unit,
    onOpen: (String) -> Unit,
) {
    val colors = Filet.colors
    var scan by remember(under) { mutableStateOf<DupScan?>(null) }
    var progress by remember(under) { mutableStateOf<DupProgress?>(null) }
    var picked by remember(under) { mutableStateOf<Set<String>>(emptySet()) }
    var filter by remember(under) { mutableStateOf(DupFilter.ALL) }
    LaunchedEffect(under) {
        val done = Duplicates.scan(files, under, read, progress = { progress = it })
        picked = done.picks
        scan = done
    }
    val s = scan
    val shown = s?.groups?.filter { filter.kind == null || it.kind == filter.kind }.orEmpty()

    Column(Modifier.fillMaxSize()) {
        // The strip: the way back, what could go, what was read, the chips.
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 7.dp),
        ) {
            Text(
                "‹ Back to the map",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                modifier = Modifier
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(start = 2.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    s?.let { humanSize(it.couldGo) } ?: "…",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    s?.let { DupWords.of(it) } ?: "looking for copies · here and below",
                    fontSize = 11.sp,
                    color = colors.fg2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(bottom = 2.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s != null) {
                    Text(DupWords.checked(s), fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = colors.fg2, maxLines = 1)
                    Text(" · " + DupWords.readWhole(s.readWhole), fontSize = 10.5.sp, color = colors.fg3, maxLines = 1)
                } else {
                    Text(
                        DupWords.reading(progress) + (progress?.let { " · " + DupWords.readWhole(it.readWhole) } ?: ""),
                        fontSize = 10.5.sp,
                        color = colors.fg3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (s != null) {
                    Spacer(Modifier.weight(1f))
                    val ready = picked.isNotEmpty()
                    Text(
                        "Add picked to basket",
                        fontSize = 10.5.sp,
                        color = if (ready) colors.accent else colors.fg3,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = ready) {
                                val now = picked
                                onAddToBasket(now.toList()) { p -> DupWords.basketNote(s.groups, now, p, under) }
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
            if (s != null) {
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (f in DupFilter.entries) MapChip(DupWords.chip(f, s), lit = filter == f) { filter = f }
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)

        when {
            s == null -> Unit
            s.groups.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = 40.dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    "No copies here: no two files hold the same bytes, and no name repeats at another size.",
                    fontSize = 12.sp,
                    color = colors.fg3,
                    textAlign = TextAlign.Center,
                )
            }
            else -> {
                val listed = rememberLazyListState()
                LazyColumn(Modifier.fillMaxSize().downCue(listed), state = listed) {
                    items(shown, key = { it.id }) { g ->
                        DupGroupBlock(
                            g = g,
                            under = under,
                            picked = picked,
                            onToggle = { p -> picked = if (p in picked) picked - p else picked + p },
                            onOpen = onOpen,
                        )
                    }
                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }
}

/**
 * One group: its name and what could go, the reason line (warn for a same-name group, whose
 * files are not the same file), and a row a copy.
 *
 * `.dupg{border-top:1px solid lineSoft;padding:8px 16px 4px}`, `.dr{height:40px;gap:9px}`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DupGroupBlock(g: DupGroup, under: String, picked: Set<String>, onToggle: (String) -> Unit, onOpen: (String) -> Unit) {
    val colors = Filet.colors
    // The seam, as the standard says for groups ("each after a seam"): the mock's `lineSoft`
    // hairline vanishes on `raised` in the dark theme.
    HorizontalDivider(thickness = 1.dp, color = colors.seam)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                g.title,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(end = 6.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(DupWords.head(g), fontSize = 11.sp, color = colors.fg2, maxLines = 1)
        }
        Text(
            g.reason,
            fontSize = 10.5.sp,
            color = if (g.kind == DupKind.NAME) colors.warn else colors.fg3,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        g.copies.forEachIndexed { i, c ->
            val on = c.path in picked
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .combinedClickable(onClick = { onToggle(c.path) }, onLongClick = { onOpen(c.path) })
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(if (on) colors.accent else Color.Transparent)
                        .border(1.5.dp, if (on) colors.accent else colors.fg3, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp))
                }
                Spacer(Modifier.size(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(DupWords.place(g, c, under), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 16.sp)
                    val meta = DupWords.meta(c)
                    if (meta.isNotEmpty()) {
                        Text(meta, fontSize = 10.5.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (i == g.keep) {
                    Spacer(Modifier.size(9.dp))
                    Text(
                        DupWords.keep(g),
                        fontSize = 10.sp,
                        color = colors.good,
                        textAlign = TextAlign.End,
                        lineHeight = 13.sp,
                        modifier = Modifier
                            .widthIn(max = 120.dp)
                            .border(1.dp, colors.good.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}
