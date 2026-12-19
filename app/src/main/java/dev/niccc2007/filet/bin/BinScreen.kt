package dev.niccc2007.filet.bin

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.FootButton
import dev.niccc2007.filet.browser.PaneController
import dev.niccc2007.filet.browser.PillShape
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.vfs.provider.CollisionChoice
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFact
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The Bin: what every drive's bin holds, as one list, newest first.
 *
 * A summary card first - how much, how long it is kept, a bar per drive, Restore all and Empty
 * bin - then drive chips to narrow it, then the items under date headings. A row is a file row:
 * the item's own thumbnail, where it came from with its drive as a tag, its size, and the days
 * it has left (warn from three). A network drive that does not answer is "Not loaded", with
 * Load, and is never emptied blind.
 *
 * A tap opens a file read-only, from the bin; a hold selects, as in every list, and the pill
 * holds Restore, Where it was and Delete for good.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BinScreen(
    vm: BrowserViewModel,
    pane: PaneController,
    /** A Locker's own Bin: only its bin is read, its items stay sealed, and To the bin releases. */
    locker: dev.niccc2007.filet.locker.LockerVault? = null,
) {
    val bins = vm.bins
    val revision by bins.revision.collectAsState()
    val app by vm.state.collectAsState()
    val keepDays = vm.binKeepDays()
    var forced by remember { mutableStateOf(emptySet<VPath>()) }
    val tops = remember(locker) { if (locker != null) listOf(dev.niccc2007.filet.locker.LockerPaths.rootOf(locker.id)) else null }
    val lockerName = locker?.let { vm.lockerNameOf(dev.niccc2007.filet.locker.LockerPaths.rootOf(it.id)) ?: "Locker" }
    val shelves by produceState<List<Bins.Shelf>?>(null, revision, forced) {
        value = bins.read(tops ?: vm.binTops(), waitMs = 4_000).map { sh ->
            if (sh.items == null && sh.top in forced) bins.read(listOf(sh.top), waitMs = 60_000).first() else sh
        }
    }
    val scope = rememberCoroutineScope()
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    var drive by remember { mutableStateOf<VPath?>(null) }
    val loaded = shelves.orEmpty().filter { it.items != null }
    val all = remember(shelves) { loaded.flatMap { it.items!! }.sortedByDescending { it.deletedAt } }
    val shown = remember(all, drive, query) {
        all.filter { drive == null || VPath.parse(it.top) == drive }
            .filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name, it.original) }
    }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(shown) {
        val ids = shown.mapTo(HashSet()) { it.id }
        if (!ids.containsAll(selected)) selected = selected.filterTo(HashSet()) { it in ids }
    }
    dev.niccc2007.filet.browser.InnerBack(vm, enabled = selected.isNotEmpty()) { selected = emptySet() }
    var asking by remember { mutableStateOf<BinAsk?>(null) }
    val now = remember(shelves) { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }
    val nameOf: (String) -> String = { t -> vm.binDriveName(t) }

    fun restore(items: List<BinItem>) {
        scope.launch {
            val clash = items.filter { bins.clashes(it) }
            if (clash.isNotEmpty()) asking = BinAsk.Clash(items, clash.size) else vm.restoreFromBin(items, CollisionChoice.KEEP_BOTH)
            selected = emptySet()
        }
    }

    Box(Modifier.fillMaxSize()) {
        val listState = dev.niccc2007.filet.browser.rememberKeptListState("bin")
        // Opened from a row on Home's Bin card: scrolled to that item, once it is read.
        LaunchedEffect(shown) {
            if (shown.isEmpty()) return@LaunchedEffect
            val id = vm.takeBinAt() ?: return@LaunchedEffect
            var at = 3 + if (query.isNotBlank() && shown.isEmpty()) 1 else 0
            val heads = shown.groupBy { BinRules.head(it.deletedAt, now, zone) }
            for (h in BinRules.Head.entries) {
                val rows = heads[h] ?: continue
                val n = rows.indexOfFirst { it.id == id }
                if (n >= 0) { listState.scrollToItem(at + 1 + n); return@LaunchedEffect }
                at += 1 + rows.size
            }
        }
        LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState) {
            item(key = "head") { BinHeading(all.size, if (lockerName != null) "$lockerName · Bin" else "Bin") }
            if (shelves == null) return@LazyColumn
            if (all.isEmpty() && shelves!!.none { it.items == null }) {
                item(key = "empty") { BinEmpty(keepDays) { vm.openBinSettings(pane) } }
                return@LazyColumn
            }
            item(key = "sum") {
                BinSummary(loaded, all, keepDays, nameOf, sealed = locker != null, onRestoreAll = { restore(all) }, onEmpty = { asking = BinAsk.Empty })
            }
            item(key = "chips") {
                BinChips(loaded, all.size, drive, nameOf) { drive = it }
            }
            if (shown.isEmpty() && query.isNotBlank()) item(key = "nomatch") { dev.niccc2007.filet.ui.NoMatch(query) }
            val heads = shown.groupBy { BinRules.head(it.deletedAt, now, zone) }
            for (h in BinRules.Head.entries) {
                val rows = heads[h] ?: continue
                item(key = "h-${h.name}") { SectionRow(h.words, note = "${rows.size}") }
                items(rows, key = { it.id }) { i ->
                    BinRow(
                        vm, i, keepDays, now, nameOf,
                        chosen = i.id in selected,
                        onTap = {
                            if (selected.isNotEmpty()) selected = if (i.id in selected) selected - i.id else selected + i.id
                            else vm.openFromBin(i, pane)
                        },
                        onHold = { selected = selected + i.id },
                    )
                }
            }
            val unread = shelves!!.filter { it.items == null && (drive == null || it.top == drive) }
            if (unread.isNotEmpty()) {
                item(key = "h-unread") { SectionRow("Not loaded") }
                items(unread, key = { "u-" + it.top }) { sh ->
                    BinUnloaded(nameOf(sh.top.toString())) { forced = forced + sh.top }
                }
            }
            item(key = "foot") { Spacer(Modifier.height(96.dp)) }
        }

        val chosen = shown.filter { it.id in selected }
        if (chosen.isNotEmpty()) {
            BinPill(
                chosen,
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                onRestore = { restore(chosen) },
                onWhere = { vm.revealBinOrigin(chosen.first(), pane); selected = emptySet() },
                onForGood = { asking = BinAsk.ForGood(chosen) },
                onRelease = if (locker != null) ({ asking = BinAsk.Release(chosen) }) else null,
            )
        }
    }

    // A bin inside an app's closed folder is emptied and restored from through Elevated access.
    val touched = when (val a = asking) {
        null -> emptyList()
        is BinAsk.Empty -> all
        is BinAsk.ForGood -> a.items
        is BinAsk.Clash -> a.items
        is BinAsk.Release -> emptyList()
    }
    val elevated = dev.niccc2007.filet.elevated.throughElevated(
        vm.vfs,
        remember(touched) { touched.map { it.top }.distinct().mapNotNull { t -> runCatching { dev.niccc2007.filet.vfs.VPath.parse(t).child("bin") }.getOrNull() } },
    )
    when (val a = asking) {
        null -> Unit
        is BinAsk.Empty -> BinEmptyDialog(loaded, shelves.orEmpty().filter { it.items == null }, nameOf, elevated, onDismiss = { asking = null }) {
            asking = null
            vm.emptyBin(all)
        }
        is BinAsk.ForGood -> BinForGoodDialog(a.items, elevated, onDismiss = { asking = null }) {
            asking = null
            selected = emptySet()
            vm.emptyBin(a.items)
        }
        is BinAsk.Release -> BinReleaseDialog(a.items, lockerName ?: "Locker", onDismiss = { asking = null }) {
            asking = null
            selected = emptySet()
            vm.releaseLockerBin(a.items)
        }
        is BinAsk.Clash -> Dlg(onDismiss = { asking = null }, elevated = elevated) {
            DlgHeader(
                FiletIcons.Undo,
                if (a.taken == 1) "A file with that name is there now" else "${a.taken} names are taken now",
                sub = "Where they were, something else has the same name.",
                onClose = { asking = null },
            )
            DlgBody { DlgCaption("Replace sends what is there now to the bin, so nothing is lost.") }
            DlgFooter {
                // The same three answers, in the same words, as Extract's (one owner: CollisionChoice).
                for (c in listOf(CollisionChoice.SKIP, CollisionChoice.OVERWRITE, CollisionChoice.KEEP_BOTH)) {
                    DlgBtn(dev.niccc2007.filet.browser.collisionLabel(c), kind = if (c == CollisionChoice.KEEP_BOTH) BtnKind.PRIMARY else BtnKind.PLAIN) {
                        asking = null; vm.restoreFromBin(a.items, c)
                    }
                }
            }
        }
    }
}

private sealed interface BinAsk {
    data object Empty : BinAsk
    data class ForGood(val items: List<BinItem>) : BinAsk
    data class Clash(val items: List<BinItem>, val taken: Int) : BinAsk
    data class Release(val items: List<BinItem>) : BinAsk
}

/** The page's title, or nothing when the one-handed band shows it. */
@Composable
private fun BinHeading(count: Int, title: String) {
    val counted = if (count == 0) "Empty" else "$count ${if (count == 1) "item" else "items"}"
    if (dev.niccc2007.filet.browser.bandTakesHeading(title, counted)) return
    Column(Modifier.fillMaxWidth().padding(start = 15.dp, end = 12.dp, top = 14.dp, bottom = 8.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.24).sp, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(2.dp))
        Text(counted, fontSize = 11.sp, color = Filet.colors.fg3)
    }
}

/**
 * The summary card: what the bin holds, how long each item is kept, its two page-wide actions,
 * and a bar of which drives hold it. FILET-STANDARD §7 "The Bin's summary card".
 */
@Composable
private fun BinSummary(
    shelves: List<Bins.Shelf>,
    all: List<BinItem>,
    keepDays: Int,
    nameOf: (String) -> String,
    /** A Locker's Bin: one place, still encrypted, so no drive bar and the line says so. */
    sealed: Boolean = false,
    onRestoreAll: () -> Unit,
    onEmpty: () -> Unit,
) {
    val colors = Filet.colors
    // A card in a list: 12 dp corners (FILET-STANDARD §5).
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(colors.raised)
            .border(1.dp, colors.lineSoft, shape)
            .padding(horizontal = 13.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(humanSize(all.sumOf { it.bytes }), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "${all.size} ${if (all.size == 1) "item" else "items"} · " + (if (sealed) "encrypted · " else "") +
                        if (keepDays <= 0) "kept until emptied" else if (sealed) "kept $keepDays days" else "each kept $keepDays days",
                    fontSize = 11.sp, color = colors.fg3,
                )
            }
            dev.niccc2007.filet.settings.SmallButton("Restore all", onClick = onRestoreAll)
            Spacer(Modifier.width(6.dp))
            dev.niccc2007.filet.settings.SmallButton("Empty bin", bad = true, onClick = onEmpty)
        }
        if (!sealed) {
            Spacer(Modifier.height(11.dp))
            BinDriveBar(shelves, nameOf)
        }
    }
}

/** A slim bar of each drive's share of the bin, and its legend. Shared by the page and Home's card. */
@Composable
internal fun BinDriveBar(shelves: List<Bins.Shelf>, nameOf: (String) -> String) {
    val colors = Filet.colors
    val parts = shelves.mapNotNull { sh -> sh.items?.takeIf { it.isNotEmpty() }?.let { sh.top to it.sumOf { i -> i.bytes } } }
    val inks = listOf(colors.accent, colors.good, colors.warn, colors.fg2)
    val total = parts.sumOf { it.second }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.sunken)) {
        parts.forEachIndexed { i, (_, b) ->
            Box(Modifier.weight((b.toFloat() / total).coerceAtLeast(0.02f)).height(6.dp).background(inks[i % inks.size]))
        }
    }
    Spacer(Modifier.height(7.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        parts.forEachIndexed { i, (t, b) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(inks[i % inks.size]))
                Spacer(Modifier.width(5.dp))
                Text("${nameOf(t.toString())} ${humanSize(b)}", fontSize = 10.5.sp, color = colors.fg2, maxLines = 1)
            }
        }
    }
}

/** "All 37 · Internal 30 · SD card 6": narrows the list to one drive. */
@Composable
private fun BinChips(shelves: List<Bins.Shelf>, count: Int, drive: VPath?, nameOf: (String) -> String, onPick: (VPath?) -> Unit) {
    val many = shelves.count { !it.items.isNullOrEmpty() }
    if (many < 2) return
    dev.niccc2007.filet.ui.HScroll(spacing = 6.dp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
        dev.niccc2007.filet.browser.SearchPill("All $count", on = drive == null) { onPick(null) }
        for (sh in shelves) {
            val n = sh.items?.size ?: 0
            if (n == 0) continue
            dev.niccc2007.filet.browser.SearchPill("${nameOf(sh.top.toString())} $n", on = drive == sh.top) { onPick(sh.top) }
        }
    }
}

/**
 * One item: thumbnail or kind tile, its name, its drive as a tag beside the folder it came from,
 * its size, and the days it has left (warn from three).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BinRow(
    vm: BrowserViewModel,
    i: BinItem,
    keepDays: Int,
    now: Long,
    nameOf: (String) -> String,
    chosen: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
) {
    val colors = Filet.colors
    val left = BinRules.daysLeft(i, keepDays, now)
    // The held copy, named by its id - which keeps the original's extension, so it has a thumbnail.
    val held = remember(i) { VNode(Bins.filesDir(VPath.parse(i.top)).child(i.id), i.isDir, if (i.isDir) -1 else i.bytes, i.deletedAt) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (chosen) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
            .combinedClickable(onClick = onTap, onLongClick = onHold)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp)) {
            if (chosen) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)).background(colors.accent), contentAlignment = Alignment.Center) {
                    Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                }
            } else {
                dev.niccc2007.filet.browser.FileThumb(held, 40.dp, colors.fg2)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // STANDARD OK: a file's name in a row is cut in the middle, keeping its extension.
            Text(i.name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    nameOf(i.top),
                    fontSize = 9.5.sp,
                    color = colors.fg2,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(colors.high).padding(horizontal = 4.dp, vertical = 1.dp),
                )
                Spacer(Modifier.width(6.dp))
                // STANDARD OK: a path is cut at its start, keeping the folder it ends in.
                Text(
                    vm.binFolderWords(i),
                    fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = colors.fg3,
                    maxLines = 1, overflow = TextOverflow.StartEllipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(humanSize(i.bytes), fontSize = 12.sp, color = colors.fg2)
            if (left != null) {
                Spacer(Modifier.height(3.dp))
                BinDaysPill(left)
            }
        }
    }
}

/** "30 d", "tomorrow": the days an item has left, warn from three. */
@Composable
internal fun BinDaysPill(left: Int) {
    val colors = Filet.colors
    val soon = BinRules.soon(left)
    Text(
        BinRules.leftWords(left),
        fontSize = 9.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (soon) colors.warn else colors.fg3,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (soon) colors.warn.copy(alpha = 0.14f) else colors.high)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** A network drive whose bin was not read: why, and Load. */
@Composable
private fun BinUnloaded(name: String, onLoad: () -> Unit) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(9.dp)).background(colors.high), contentAlignment = Alignment.Center) {
            Icon(FiletIcons.Wifi, null, tint = colors.fg3, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Text("Not connected, so its bin isn't read", fontSize = 10.5.sp, color = colors.fg3)
        }
        dev.niccc2007.filet.settings.SmallButton("Load", onClick = onLoad)
    }
}

/** Nothing in any bin: what the place is for, and the way to its settings. */
@Composable
private fun BinEmpty(keepDays: Int, onSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        // PROSE OK: the empty Bin is the one place that says how long it keeps a file before it goes for good.
        EmptyTab(
            FiletIcons.Delete,
            "Nothing in the bin",
            if (keepDays <= 0) "Deleted files wait here until the bin is emptied. Restore one any time before that."
            else "Deleted files wait here for $keepDays days, then go for good. Restore one any time before that.",
        )
        dev.niccc2007.filet.settings.SmallButton("Bin settings", onClick = onSettings)
    }
}

/** The pill while items are chosen: how many and how much, Restore, Where it was, Delete for good. */
@Composable
private fun BinPill(
    chosen: List<BinItem>,
    modifier: Modifier,
    onRestore: () -> Unit,
    onWhere: () -> Unit,
    onForGood: () -> Unit,
    /** A Locker's Bin: To the bin (the release) in Where it was's place. */
    onRelease: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    Row(
        modifier
            .widthIn(max = dev.niccc2007.filet.browser.PILL_MAX_WIDTH)
            .shadow(6.dp, PillShape)
            .clip(PillShape)
            .background(colors.raised)
            .border(1.dp, colors.lineSoft, PillShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${chosen.size} · ${humanSize(chosen.sumOf { it.bytes })}",
            fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(10.dp))
        FootButton(FiletIcons.Undo, "Restore", tint = colors.accent, onClick = onRestore)
        if (onRelease != null) FootButton(FiletIcons.Lock, "To the bin", onClick = onRelease)
        else FootButton(FiletIcons.FolderOpen, "Where it was", onClick = onWhere)
        FootButton(FiletIcons.Delete, "Delete for good", tint = colors.bad, onClick = onForGood)
    }
}

/**
 * Delete for good, from the pill: the red question with no cross. Its own composable so each
 * of the Bin's questions carries its one warning (check-prose counts banners per function).
 */
@Composable
private fun BinForGoodDialog(items: List<BinItem>, elevated: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit) {
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(FiletIcons.Delete, if (items.size == 1) "Delete ${items[0].name} for good?" else "Delete ${items.size} items for good?", sub = humanSize(items.sumOf { it.bytes }), tone = DlgTone.BAD)
        DlgBody { DlgWarn("Deleted for good. This can't be undone.", bad = true) }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Delete for good", kind = BtnKind.DANGER, onClick = onDelete)
        }
    }
}

/** A Locker's Bin, To the bin: its items go out of the Locker, decrypted, into Internal storage's bin. */
@Composable
private fun BinReleaseDialog(items: List<BinItem>, lockerName: String, onDismiss: () -> Unit, onMove: () -> Unit) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Delete,
            if (items.size == 1) "Move ${items[0].name} to the bin?" else "Move ${items.size} items to the bin?",
            sub = "Out of “$lockerName”, into Internal storage's bin.",
            onClose = onDismiss,
            name = items.singleOrNull()?.name,
        )
        DlgBody { DlgWarn("They leave the Locker decrypted: anyone with the phone can open them there.") }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Move to bin", kind = BtnKind.PRIMARY, onClick = onMove)
        }
    }
}

/**
 * Empty bin: the red question with no cross, the drives it empties and how much from each, and
 * a line for a drive whose bin was not read, which is left as it is.
 */
@Composable
private fun BinEmptyDialog(
    shelves: List<Bins.Shelf>,
    unread: List<Bins.Shelf>,
    nameOf: (String) -> String,
    elevated: Boolean,
    onDismiss: () -> Unit,
    onEmpty: () -> Unit,
) {
    val items = shelves.flatMap { it.items.orEmpty() }
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(FiletIcons.Delete, "Empty the bin?", sub = "${items.size} ${if (items.size == 1) "item" else "items"}, ${humanSize(items.sumOf { it.bytes })}.", tone = DlgTone.BAD)
        DlgBody {
            for (sh in shelves) {
                val its = sh.items.orEmpty()
                if (its.isEmpty()) continue
                DlgFact(nameOf(sh.top.toString()) + " · ${its.size} ${if (its.size == 1) "item" else "items"}", humanSize(its.sumOf { it.bytes }))
            }
            Spacer(Modifier.height(8.dp))
            DlgWarn("Deleted for good. This can't be undone.", bad = true)
            for (u in unread) DlgCaption("${nameOf(u.top.toString())}'s bin isn't loaded, so it's left as it is.")
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Empty bin", kind = BtnKind.DANGER, onClick = onEmpty)
        }
    }
}
