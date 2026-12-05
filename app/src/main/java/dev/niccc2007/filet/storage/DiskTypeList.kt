package dev.niccc2007.filet.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.DlgTickBox
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.KindInks
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One kind's row in By type and the extensions under it, largest first. */
data class TypeGroup(val kind: SizeKind, val files: Int, val bytes: Long, val exts: List<ExtTally>)

/**
 * Which files an extension's picks name. [all] picks every file of the extension, loaded or
 * not; [flipped] holds the exceptions to it, or the picks themselves when [all] is off. Kept as
 * an exception list so "Pick all" over seven thousand photos never loads them to tick them.
 */
data class ExtPicks(val all: Boolean = false, val flipped: Set<String> = emptySet()) {
    fun has(path: String): Boolean = all != (path in flipped)

    fun flip(path: String): ExtPicks = copy(flipped = if (path in flipped) flipped - path else flipped + path)

    /** How many of the extension's [total] files are picked. */
    fun count(total: Int): Int = if (all) (total - flipped.size).coerceAtLeast(0) else flipped.size

    /** Whether every one of [total] is picked: the Pick all tick is on. */
    fun every(total: Int): Boolean = total > 0 && count(total) == total

    /** A tap on Pick all: every file, or none when every file already is. */
    fun pickAll(total: Int): ExtPicks = if (every(total)) ExtPicks() else ExtPicks(all = true)

    /** Whether [taking] needs every path of the extension, rather than the picks alone. */
    val needsEvery: Boolean get() = all || flipped.isEmpty()

    /**
     * What an add to the basket takes: the picked files, or all of them when none is picked, as
     * the button says ([DiskTypeWords.add]). [every] is the extension's whole list when
     * [needsEvery], else unused.
     */
    fun taking(every: List<String>): List<String> =
        if (!all && flipped.isNotEmpty()) flipped.sorted() else every.filter(::has).ifEmpty { every }
}

/**
 * By type's decisions, apart from drawing them: the query, the kinds and their extensions, and
 * how many files an open extension lists.
 */
object DiskTypePlan {
    /** Files an extension lists when it opens. */
    const val FIRST = 3

    /** Files a tap on "N more" adds. */
    const val STEP = 25

    /**
     * The question for [here] and below. With a filter, only the files it matches count (G2):
     * its parts apply here, wherever it was set. Zero-byte files are left out, so no row is
     * empty and "Pick all N" counts what the list can show.
     */
    fun query(here: String, filter: FileQuery?): FileQuery {
        val base = filter ?: FileQuery(here)
        return base.copy(under = here, atLeast = maxOf(1L, base.atLeast))
    }

    /**
     * Each extension under the kind most of its bytes are, kinds largest first. Everything else
     * comes last whatever its size: it is the rest, not a kind to compare. A kind or extension
     * with no bytes has no row.
     */
    fun groups(tallies: List<ExtTally>): List<TypeGroup> =
        tallies.filter { it.bytes > 0 }
            .groupBy { it.kind }
            .map { (kind, exts) ->
                TypeGroup(kind, exts.sumOf { it.files }, exts.sumOf { it.bytes }, exts.sortedWith(compareByDescending<ExtTally> { it.bytes }.thenBy { it.ext }))
            }
            .sortedWith(compareBy<TypeGroup> { it.kind == SizeKind.OTHER }.thenByDescending { it.bytes }.thenBy { it.kind.ordinal })

    /** What every share is of: the bytes that count here. */
    fun total(groups: List<TypeGroup>): Long = groups.sumOf { it.bytes }

    /** The files of an extension's [files] not yet listed after [shown]. */
    fun more(files: Int, shown: Int): Int = (files - shown).coerceAtLeast(0)

    /** How many to list after a tap on "N more". */
    fun next(shown: Int): Int = shown + STEP
}

/** By type's words. */
object DiskTypeWords {
    const val HEAD = "KIND · HERE AND BELOW"
    const val SIZE = "SIZE ▾"
    const val ALL = "All files"
    const val ALL_SUB = "Largest first, anywhere under here"

    /** The list head's words ([DiskHeadWords.of]), so both heads say it one way. */
    fun ofHead(folderName: String): String = DiskHeadWords.of(folderName)

    /** The three letters in a kind's tile. */
    fun glyph(kind: SizeKind): String = when (kind) {
        SizeKind.VIDEOS -> "VID"
        SizeKind.PICTURES -> "IMG"
        SizeKind.AUDIO -> "AUD"
        SizeKind.ARCHIVES -> "ZIP"
        SizeKind.PACKAGES -> "APK"
        SizeKind.DOCUMENTS -> "DOC"
        SizeKind.OTHER -> "···"
    }

    fun ext(ext: String): String = if (ext.isEmpty()) "No extension" else ".$ext"

    fun files(n: Int): String = MapFilter.files(n)

    /** "Pick all 14 .mkv files · 8.1 GB"; a name with no extension says so. */
    fun pickAll(n: Int, ext: String, bytes: Long): String {
        val size = humanSize(bytes)
        if (ext.isEmpty()) return if (n == 1) "Pick the 1 file with no extension · $size" else "Pick all ${MapFilter.count(n)} files with no extension · $size"
        return if (n == 1) "Pick the 1 .$ext file · $size" else "Pick all ${MapFilter.count(n)} .$ext files · $size"
    }

    /** The add's words: all of them while none or every one is picked, else how many. */
    fun add(picked: Int, total: Int): String = if (picked <= 0 || picked >= total) "Add all to basket" else "Add ${MapFilter.count(picked)} to basket"

    fun more(n: Int): String = "${MapFilter.count(n)} more, largest first"

    /** Where a file sits, from [here]: its folder below it, or Here. */
    fun where(folder: String, here: String): String {
        val f = SizeMap.norm(folder)
        val h = SizeMap.norm(here)
        if (f == h) return "Here"
        val prefix = if (h.endsWith("/")) h else "$h/"
        return if (f.startsWith(prefix)) f.substring(prefix.length) else f.substringAfterLast('/')
    }

    fun empty(filtered: Boolean, walking: Boolean): String = when {
        walking -> "Reading…"
        filtered -> "No file here matches the filter."
        else -> "No files here."
    }
}

/**
 * By type (L2): the files at [folder] and below, by kind and then by extension, under the head
 * "KIND · HERE AND BELOW". All files stays the first row. A kind opens to its extensions; an
 * extension opens to Pick all, its largest files and "N more". With [filter] only the files it
 * matches count, in every row and share (G2).
 *
 * Read off the main thread through [DiskMap.files]; nothing here deletes. Picks gather files for
 * [onAddToBasket], which takes `VPath` strings; [onOpen] is a tap on a file row.
 */
@Composable
fun DiskTypeList(
    map: DiskMap,
    folder: VPath,
    folderName: String,
    filter: FileQuery?,
    onAllFiles: () -> Unit,
    onAddToBasket: (paths: List<String>) -> Unit,
    onOpen: (path: String) -> Unit,
) {
    val rev by map.revision.collectAsState()
    val walking by map.walking.collectAsState()
    val here = folder.toString()
    val q = remember(here, filter) { DiskTypePlan.query(here, filter) }
    // A tick of the revision keeps the last read on screen until the next one lands.
    val read by produceState<Pair<FileQuery, List<TypeGroup>>?>(null, map, rev, q) {
        value = q to withContext(Dispatchers.IO) { DiskTypePlan.groups(map.files.extensions(q)) }
    }
    var open by remember(here, filter) { mutableStateOf(emptySet<String>()) }
    var pages by remember(here, filter) { mutableStateOf(emptyMap<String, Int>()) }
    var picks by remember(here, filter) { mutableStateOf(emptyMap<String, ExtPicks>()) }
    val openExts = open.filter { it.startsWith(EXT) }.map { it.removePrefix(EXT) }
    val shown by produceState(emptyMap<String, List<MapFile>>(), map, rev, q, openExts, pages) {
        value = withContext(Dispatchers.IO) {
            openExts.associateWith { e -> map.files.files(q.copy(ext = e), pages[e] ?: DiskTypePlan.FIRST) }
        }
    }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        TypeHead(folderName)
        val groups = read?.takeIf { it.first == q }?.second
        if (groups == null) return@Column
        if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
                Text(DiskTypeWords.empty(filter != null, walking), fontSize = 12.sp, color = Filet.colors.fg3)
            }
            return@Column
        }
        val total = DiskTypePlan.total(groups)
        val listState = rememberLazyListState()
        LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState) {
            item(key = "all") { AllRow(total, onAllFiles) }
            groups.forEach { g ->
                val kindKey = KIND + g.kind.name
                val kindOpen = kindKey in open
                item(key = kindKey) {
                    KindRow(g, total, kindOpen) { open = if (kindOpen) open - kindKey else open + kindKey }
                }
                if (kindOpen) g.exts.forEach { e ->
                    val extKey = EXT + e.ext
                    val extOpen = extKey in open
                    item(key = extKey) {
                        ExtRow(e, extOpen) { open = if (extOpen) open - extKey else open + extKey }
                    }
                    if (extOpen) {
                        val p = picks[e.ext] ?: ExtPicks()
                        item(key = "pick:" + e.ext) {
                            PickAllRow(
                                words = DiskTypeWords.pickAll(e.files, e.ext, e.bytes),
                                add = DiskTypeWords.add(p.count(e.files), e.files),
                                every = p.every(e.files),
                                onPickAll = { picks = picks + (e.ext to p.pickAll(e.files)) },
                                onAdd = {
                                    scope.launch {
                                        val every = if (p.needsEvery) withContext(Dispatchers.IO) { map.files.files(q.copy(ext = e.ext), e.files).map { it.path } } else emptyList()
                                        val paths = p.taking(every)
                                        if (paths.isNotEmpty()) onAddToBasket(paths)
                                        picks = picks - e.ext
                                    }
                                },
                            )
                        }
                        val files = shown[e.ext].orEmpty()
                        items(files, key = { FILE + it.path }) { f ->
                            FileRow(f, here, p.has(f.path), onPick = { picks = picks + (e.ext to p.flip(f.path)) }, onOpen = { onOpen(f.path) })
                        }
                        val more = DiskTypePlan.more(e.files, files.size)
                        if (files.isNotEmpty() && more > 0) item(key = "more:" + e.ext) {
                            MoreRow(DiskTypeWords.more(more)) { pages = pages + (e.ext to DiskTypePlan.next(files.size)) }
                        }
                    }
                }
            }
        }
    }
}

private const val KIND = "kind:"
private const val EXT = "ext:"
private const val FILE = "file:"

/** The head: what the list covers, its one sort, and what every share is of (L2). */
@Composable
private fun TypeHead(folderName: String) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .background(MaterialTheme.colorScheme.background)
            .drawBehind { drawRect(colors.seam, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx())) }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeadWords(DiskTypeWords.HEAD)
        Spacer(Modifier.weight(1f))
        HeadWords(DiskTypeWords.SIZE)
        Spacer(Modifier.width(14.dp))
        HeadWords(DiskTypeWords.ofHead(folderName), Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun HeadWords(text: String, modifier: Modifier = Modifier) {
    Text(text, fontSize = 9.5.sp, letterSpacing = 0.9.sp, color = Filet.colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

@Composable
private fun AllRow(total: Long, onClick: () -> Unit) {
    val colors = Filet.colors
    TypeRowFrame(height = 52.dp, start = 12.dp, share = 1f, onClick = onClick) {
        Spacer(Modifier.width(CARET))
        Glyph("ALL", colors.accent)
        RowWords(DiskTypeWords.ALL, DiskTypeWords.ALL_SUB, 13.5, colors.accent, Modifier.weight(1f))
        Side(humanSize(total), DiskOrder.percent(total, total))
    }
}

@Composable
private fun KindRow(g: TypeGroup, total: Long, open: Boolean, onClick: () -> Unit) {
    val ink = KindInks.current(g.kind).fill
    TypeRowFrame(height = 52.dp, start = 12.dp, share = DiskOrder.share(g.bytes, total), onClick = onClick) {
        Caret(open)
        Glyph(DiskTypeWords.glyph(g.kind), ink)
        RowWords(g.kind.label, DiskTypeWords.files(g.files), 13.5, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        Side(humanSize(g.bytes), DiskOrder.percent(g.bytes, total))
    }
}

@Composable
private fun ExtRow(e: ExtTally, open: Boolean, onClick: () -> Unit) {
    TypeRowFrame(height = 44.dp, start = 40.dp, share = 0f, onClick = onClick) {
        Caret(open)
        RowWords(DiskTypeWords.ext(e.ext), DiskTypeWords.files(e.files), 13.0, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        Side(humanSize(e.bytes), null)
    }
}

/** Pick all on the left, the add on the right: two taps, so neither is a surprise. */
@Composable
private fun PickAllRow(words: String, add: String, every: Boolean, onPickAll: () -> Unit, onAdd: () -> Unit) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clickable(onClick = onPickAll).padding(start = 62.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DlgTickBox(every)
            Text(words, fontSize = 11.5.sp, color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            add,
            fontSize = 11.5.sp,
            color = colors.accent,
            maxLines = 1,
            modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onAdd).padding(horizontal = 6.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun FileRow(f: MapFile, here: String, picked: Boolean, onPick: () -> Unit, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(46.dp).clickable(onClick = onOpen).padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The tick's own target, wider than the box, so a tap meant for it never opens the file.
        Box(Modifier.padding(start = 53.dp).size(36.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onPick), contentAlignment = Alignment.Center) {
            DlgTickBox(picked)
        }
        RowWords(f.name, DiskTypeWords.where(f.folder, here), 12.5, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        Text(humanSize(f.bytes), fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, modifier = Modifier.padding(start = 9.dp))
    }
}

@Composable
private fun MoreRow(words: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(32.dp).clickable(onClick = onClick).padding(start = 89.dp), contentAlignment = Alignment.CenterStart) {
        Text(words, fontSize = 10.5.sp, color = Filet.colors.fg3, maxLines = 1)
    }
}

private val CARET: Dp = 12.dp

@Composable
private fun TypeRowFrame(height: Dp, start: Dp, share: Float, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val lit = Filet.colors.accent.copy(alpha = LIT_ALPHA)
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .drawBehind { if (share > 0f) drawRect(lit, size = Size(size.width * share, size.height)) }
            .clickable(onClick = onClick)
            .padding(start = start, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        content = content,
    )
}

@Composable
private fun Caret(open: Boolean) {
    Text(if (open) "▾" else "▸", fontSize = 10.sp, color = Filet.colors.fg3, modifier = Modifier.width(CARET))
}

/** A kind's tile: its colour at a fifth behind its three letters in the colour itself. */
@Composable
private fun Glyph(text: String, ink: Color) {
    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(ink.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
        Text(text, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1)
    }
}

@Composable
private fun RowWords(name: String, meta: String, nameSp: Double, ink: Color, modifier: Modifier) {
    Column(modifier) {
        Text(name, fontSize = nameSp.sp, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(meta, fontSize = 10.5.sp, color = Filet.colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Side(size: String, pct: String?) {
    Column(Modifier.width(76.dp), horizontalAlignment = Alignment.End) {
        Text(size, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        if (pct != null) Text(pct, fontSize = 10.5.sp, color = Filet.colors.fg3, maxLines = 1)
    }
}
