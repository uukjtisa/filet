package dev.niccc2007.filet.locker

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FileThumb
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SortOrder
import dev.niccc2007.filet.browser.SwitcherGroup
import dev.niccc2007.filet.browser.ViewPopover
import dev.niccc2007.filet.browser.ago
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.home.CategoryTiles
import dev.niccc2007.filet.home.holdOnEmpty
import dev.niccc2007.filet.home.MediaCategory
import dev.niccc2007.filet.locker.LockerFeed.Shelf
import dev.niccc2007.filet.media.AudioFacts
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.tabs.StorageTile
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.ui.downCue

/**
 * The header every Locker screen opens with: the lock-state line, a big title, the line under it,
 * its buttons, and the bar a Keep unlocked runs down.
 *
 * Decision: the Locker is told apart by this layout, never by a colour of its own. It is drawn
 * in the palette's own surface, accent and text, as every other screen in Filet is.
 *
 * @param state what follows "Locker ·": how it will lock, or the time left.
 * @param lit the state in the accent with even-width figures, for a countdown that ticks.
 * @param fraction how much of a Keep unlocked is left; 0 draws no bar.
 * @param steps the step of set-up shown and how many there are.
 * @param compact the smaller title of a page inside the Locker (All Content, a category), where
 *   the title names a place rather than saying a state.
 * @param aside drawn level with the title's foot at the far side: a category's List or Gallery.
 */
@Composable
internal fun LockerHead(
    title: String,
    sub: String?,
    /** The line over the title: the Locker's name, or a backup's. */
    label: String = LockerRoster.FIRST_NAME,
    state: String? = null,
    lit: Boolean = false,
    fraction: Float = 0f,
    steps: Pair<Int, Int>? = null,
    menu: (@Composable () -> Unit)? = null,
    compact: Boolean = false,
    aside: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    /** A page's own controls under its title, wrapping as a tab header's do (New in the Locker). */
    controls: (@Composable () -> Unit)? = null,
) {
    val colors = Filet.colors
    val ink = MaterialTheme.colorScheme.onSurface
    val bar by animateFloatAsState(fraction, tween(900, easing = LinearEasing), label = "hold")
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(22.dp).clip(RoundedCornerShape(7.dp)).background(colors.accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(FiletIcons.Lock, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp))
                    }
                    Spacer(Modifier.width(7.dp))
                    // STANDARD OK: the Locker's own name or a backup's, which can be any length
                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (state != null) {
                        Text("  ·  ", fontSize = 12.sp, color = colors.fg2)
                        Text(
                            state,
                            fontSize = 12.sp,
                            color = if (lit) colors.accent else colors.fg2,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            fontSize = if (compact) 24.sp else 34.sp,
                            lineHeight = if (compact) 30.sp else 40.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.6).sp,
                            color = ink,
                            maxLines = if (compact) 1 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                        )
                        if (sub != null) Text(sub, fontSize = 13.sp, color = colors.fg2, lineHeight = 18.sp)
                    }
                    if (aside != null) {
                        Spacer(Modifier.width(10.dp))
                        aside()
                    }
                }
                if (actions != null) {
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
                }
                if (controls != null) {
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(top = 11.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) { controls() }
                }
                if (steps != null) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        repeat(steps.second) { i ->
                            Box(
                                Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(6.dp))
                                    .background(if (i < steps.first) colors.accent else colors.seam),
                            )
                        }
                    }
                }
            }
            if (menu != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 2.dp)) { menu() }
        }
        // The Keep unlocked bar, along the header's foot. Its room is kept when it is not running,
        // so the header does not jump by its height when a timer starts or stops.
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            if (bar > 0f) Box(Modifier.fillMaxWidth(bar).fillMaxHeight().background(colors.accent))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
    }
}

/** A button in the header: round, the filled one for what the header is mostly for. */
@Composable
internal fun HeadPill(label: String, primary: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(18.dp)
    Text(
        label,
        fontSize = 12.sp,
        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
        color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        modifier = Modifier
            .clip(shape)
            .background(if (primary) colors.accent else colors.raised)
            .then(if (primary) Modifier else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, shape))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 8.dp),
    )
}

/**
 * The clock a Keep unlocked is timed on, read again as each second of it passes. Still while
 * nothing is running, so a Locker with no timer costs nothing.
 */
@Composable
internal fun rememberHoldClock(hold: Hold?): Long {
    val now by produceState(SystemClock.elapsedRealtime(), hold) {
        value = SystemClock.elapsedRealtime()
        // count down out loud
        while (hold != null) {
            // To the next whole second of what is left, so the figure turns over on the second.
            val left = hold.leftMs(value)
            if (left <= 0L) break
            delay((left % 1000L).let { if (it == 0L) 1000L else it })
            value = SystemClock.elapsedRealtime()
        }
    }
    return now
}

/** How the open Locker will lock, said after "Locker ·" when no timer is running. */
internal fun lockWord(onLeave: Boolean, inBackground: Boolean): String = when {
    onLeave -> "locks when you leave"
    inBackground -> "locks when Filet is put away"
    else -> "stays open until you lock it"
}

/** What follows "Locker ·" on every page of it, and the Keep unlocked bar along the header's foot. */
internal class LockState(val words: String, val lit: Boolean, val fraction: Float, val hold: Hold?)

@Composable
internal fun rememberLockState(vm: BrowserViewModel): LockState {
    val vault = currentLocker(vm)
    val pending by vault.pending.collectAsState()
    val sending by vault.sending.collectAsState()
    val hold by vault.hold.collectAsState()
    val rules = rememberRules(vm, vault)
    val onLeave = rules.lockOnLeave
    val inBackground = rules.lockInBackground
    val now = rememberHoldClock(hold)
    val h = hold
    // A backup looked inside has no lock, timer or rules of its own to describe (LockerPlace).
    val look = rememberLook(vm) != null
    return LockState(
        words = LockerPlace.stateLine(
            look,
            when {
                pending -> if (sending) "locks when the send finishes" else "locks when the copy finishes"
                h != null -> TimeLeft.words(h.leftMs(now))
                else -> lockWord(onLeave, inBackground)
            },
        ),
        lit = !look && h != null && !pending,
        fraction = if (look) 0f else h?.fraction(now) ?: 0f,
        hold = if (look) null else h,
    )
}

/** The backup being looked inside where this is drawn, or null in the Locker itself. */
@Composable
internal fun rememberLook(vm: BrowserViewModel): Lockers.Look? {
    val vault = currentLocker(vm)
    val looks by vm.lockers.looks.collectAsState()
    return looks.firstOrNull { it.id == vault.id }
}

/** The line over a header's title where this is drawn: the Locker's own name, or the backup's. */
@Composable
internal fun rememberHeadLabel(vm: BrowserViewModel): String {
    val vault = currentLocker(vm)
    val roster by vm.lockers.roster.collectAsState()
    return LockerPlace.label(rememberLook(vm)?.name, roster.of(vault.id)?.name ?: LockerRoster.FIRST_NAME)
}

/**
 * The Locker's Home, at its top folder while it is open: the header, the wrong tries made while
 * it was locked, everything in it as one card drawn as Home draws a drive, Home's own category
 * tiles, and what came in this week. Its files are not listed here: All Content is the list.
 *
 * Decision: Home's parts, not look-alikes of them. The card is [StorageTile], the tiles are Home's
 * [CategoryTiles] and the cards fold as Home's do ([SwitcherGroup], with Home's fold store), so the
 * Locker cannot drift from the screen it is drawn after.
 *
 * Decision: the All Content card ends in the dotted line, which is how Home draws a place with no
 * capacity of its own. An empty track would read as "empty", and the Locker has no size to fill.
 *
 * Decision: all six categories always, as on Home, even with nothing of a kind in it. A category
 * that comes and goes with its files moves every other tile each time it does.
 */
@Composable
internal fun LockerHomePage(vm: BrowserViewModel, open: (LockerPage) -> Unit) {
    val vault = currentLocker(vm)
    val rev by vault.revision.collectAsState()
    val tries by vault.triesBeforeOpen.collectAsState()
    // Its Home's arrangement, sealed in its own record (LockerHomeLayout): read as it changes.
    val record by vault.record.meta.collectAsState()
    val home = remember(record) { LockerHomeLayout.of(record) }
    // Outside the Locker's bin: what it lists, and so what its card and counts say (LockerIndex.shown).
    val files = remember(rev) { runCatching { vault.read { it.shown() } }.getOrDefault(emptyList()) }
    val folders = remember(rev) { runCatching { vault.read { it.shownTotals().folders } }.getOrDefault(0) }
    val fresh = remember(files, home.shown) { LockerFeed.newest(files).take(home.shown) }
    val bytes = remember(files) { files.sumOf { it.size } }
    val lock = rememberLockState(vm)
    var keep by remember { mutableStateOf(false) }
    val roster by vm.lockers.roster.collectAsState()
    val looks by vm.lockers.looks.collectAsState()
    val look = looks.firstOrNull { it.id == vault.id }

    // Home's own edit state over the Locker's cards (HomeEditCards). Never in a backup being looked
    // inside: it is read only. Held by the page, so leaving it, or locking, ends the editing.
    var editing by remember { mutableStateOf(false) }
    val edit = editing && look == null
    /** The arrangement as it was before Reset, while Undo can bring it back. */
    var undo by remember { mutableStateOf<LockerHomeLayout?>(null) }
    /** The card whose heading was held, for its Edit Home / Hide menu. */
    var sectionMenu by remember { mutableStateOf<String?>(null) }
    // Each change reads the record afresh on its lane (LockerMetaStore.change), so a fold made
    // while a move was being sealed is never written back over.
    fun change(f: (LockerHomeLayout) -> LockerHomeLayout) {
        vault.record.change { m -> m.withHome(f(LockerHomeLayout.of(m))) }
    }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val enterEdit by androidx.compose.runtime.rememberUpdatedState {
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        editing = true
    }
    // Back ends the editing even when its header has scrolled away.
    androidx.activity.compose.BackHandler(enabled = edit) { editing = false; undo = null }
    val viewport = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }

    // One card's body, the same live in the list and under the edit strip.
    val card: @Composable (String) -> Unit = { id ->
        when (id) {
            LockerHomeLayout.ALL -> Box(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 12.dp, bottom = 4.dp)) {
                // Home's storage icon, not the lock: the card is a place, as a drive's is.
                StorageTile(
                    icon = FiletIcons.Storage,
                    kind = "All Content",
                    value = "${files.size} file${if (files.size == 1) "" else "s"}",
                    caption = listOfNotNull(
                        humanSize(bytes),
                        if (folders > 0) "$folders folder${if (folders == 1) "" else "s"}" else null,
                        "sealed with your password",
                    ).joinToString(" · "),
                    dotted = true,
                ) { open(LockerPage.All) }
            }
            LockerHomeLayout.CATEGORIES -> SwitcherGroup(
                title = "Categories",
                detail = "",
                open = edit || !home.folded(LockerHomeLayout.CATEGORIES),
                onToggle = { if (!edit) change { it.toggleFold(LockerHomeLayout.CATEGORIES) } },
                onLongClick = if (edit || look != null) null else ({ sectionMenu = LockerHomeLayout.CATEGORIES }),
            ) {
                CategoryTiles(MediaCategory.entries) { open(LockerPage.Category(it)) }
            }
            LockerHomeLayout.NEW -> if (fresh.isEmpty()) {
                // Nothing to list until a file is put in; editing still shows the card, so it can
                // be moved or taken off before it has anything in it.
                if (edit) dev.niccc2007.filet.home.EditPlaceholder("Files put in the Locker show here, the last one first.")
            } else {
                SwitcherGroup(
                    title = if (look != null) "Newest in the backup" else "New in the Locker",
                    detail = "",
                    open = edit || !home.folded(LockerHomeLayout.NEW),
                    onToggle = { if (!edit) change { it.toggleFold(LockerHomeLayout.NEW) } },
                    onLongClick = if (edit || look != null) null else ({ sectionMenu = LockerHomeLayout.NEW }),
                ) {
                    val nodes = remember(fresh) { fresh.map { LockerFeed.node(vault.id, it) } }
                    for ((i, e) in fresh.withIndex()) {
                        LockerRow(nodes[i], fromLine(e)) { vm.openNode(nodes[i], from = nodes) }
                    }
                    // Home's own last row for its New files card, opening the whole list as a
                    // page of its own in place, as a category opens.
                    dev.niccc2007.filet.browser.SwitcherRow(
                        FiletIcons.Download, "See all", index = 0, reduced = true, quiet = true,
                    ) { open(LockerPage.New) }
                }
            }
        }
    }

    val cued2 = dev.niccc2007.filet.browser.rememberKeptListState("locker.home")
    LazyColumn(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewport[0] = it.boundsInWindow() }
            // A hold on any empty part of the Home opens the edit state, as on Home (holdOnEmpty).
            .then(
                if (edit || look != null) Modifier
                else Modifier.pointerInput(Unit) { holdOnEmpty { enterEdit() } },
            )
            .downCue(cued2),
        state = cued2,
    ) {
        // A backup being looked inside: the Home you know, read only, with the way in instead of
        // Lock and Keep unlocked (the approved Lockers mock, "Looking inside").
        if (look != null) {
            item(key = "head") {
                LockerHead(
                    title = "Open",
                    sub = countLine(files.size, bytes),
                    label = look.name + " · a backup",
                ) {
                    HeadPill("Import all", primary = true) { vm.importAllFromLook(look.id) }
                    HeadPill("Close") { vm.closeLook(look.id) }
                }
            }
            item(key = "readonly") { ReadOnlyLine() }
        } else if (edit) {
            item(key = "editHead") {
                dev.niccc2007.filet.home.HomeEditHeader(
                    undo = undo != null,
                    onReset = {
                        undo = home
                        change { LockerHomeLayout.DEFAULT }
                    },
                    onUndo = {
                        val back = undo
                        undo = null
                        if (back != null) change { back }
                    },
                    onDone = { editing = false; undo = null },
                    title = "Editing the Locker's Home",
                )
            }
        } else item(key = "head") {
            val h = lock.hold
            LockerHead(
                title = "Open",
                label = roster.of(vault.id)?.name ?: LockerRoster.FIRST_NAME,
                sub = countLine(files.size, bytes) + when (h?.mode) {
                    HoldMode.EVERYWHERE -> " · held open everywhere"
                    HoldMode.IN_FILET -> " · held open in Filet"
                    null -> ""
                },
                state = lock.words,
                lit = lock.lit,
                fraction = lock.fraction,
                menu = { LockerMenuButton(vm, onEditHome = { enterEdit() }) },
            ) {
                HeadPill("Lock", primary = true) { vm.lockLocker(vault) }
                if (h != null) HeadPill("Stop the timer") { vault.stopHold() } else HeadPill("Keep unlocked") { keep = true }
            }
        }
        if (look == null && !edit && tries.isNotEmpty()) {
            item(key = "tries") { TriesLine(LockerFeed.triesLine(tries, System.currentTimeMillis())) { vault.dismissTries() } }
        }
        if (edit) {
            item(key = "edit") {
                dev.niccc2007.filet.home.HomeEditCards(
                    specs = LOCKER_CARDS,
                    layout = home.layout,
                    coach = false,
                    listState = cued2,
                    viewport = { viewport[0] },
                    onTouched = { undo = null },
                    onLayout = { l -> change { it.withLayout(l) } },
                    options = mapOf(
                        LockerHomeLayout.NEW to {
                            dev.niccc2007.filet.home.CountOptions(home.shown, LockerHomeLayout.COUNTS) { n ->
                                change { it.withNewCount(n) }
                            }
                        },
                    ),
                    footnote = "Saved in the Locker, sealed with it. Its backups carry it.",
                ) { id -> dev.niccc2007.filet.home.Inert { card(id) } }
            }
        } else {
            // In the order it was arranged, without the cards taken off. New in the Locker has
            // nothing to draw until a file is put in.
            for (id in home.layout.visible) {
                if (id == LockerHomeLayout.NEW && fresh.isEmpty()) continue
                item(key = id) { card(id) }
            }
        }
        item(key = "end") { Spacer(Modifier.height(28.dp)) }
    }
    sectionMenu?.let { id ->
        dev.niccc2007.filet.browser.SectionMenu(
            LOCKER_CARDS.first { it.id == id },
            onRearrange = { editing = true },
            onHide = { change { h -> h.withLayout(h.layout.hide(id, emptySet())) } },
            onClose = { sectionMenu = null },
            rearrange = FiletIcons.Rename to "Edit Home",
        )
    }
    if (keep) KeepUnlockedSheet(vm) { keep = false }
}

/** The Locker Home's cards as its edit state names them, in their default order. */
private val LOCKER_CARDS = listOf(
    dev.niccc2007.filet.browser.SectionSpec(LockerHomeLayout.ALL, "All Content"),
    dev.niccc2007.filet.browser.SectionSpec(LockerHomeLayout.CATEGORIES, "Categories"),
    dev.niccc2007.filet.browser.SectionSpec(LockerHomeLayout.NEW, "New in the Locker"),
)

/** Under a backup's header: what can and cannot be done in it. */
@Composable
private fun ReadOnlyLine() {
    val colors = Filet.colors
    Text(
        "Read only. Select files and Copy to Locker, or Import all.",
        fontSize = 12.sp,
        color = colors.fg2,
        lineHeight = 17.sp,
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.high)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

internal fun countLine(files: Int, bytes: Long): String =
    "$files file${if (files == 1) "" else "s"} · ${humanSize(bytes)}"

/**
 * The Home card's line while Keep unlocked runs: what is in the Locker, then the time left.
 * [totals] is the file count and bytes, null while they are still being read.
 */
internal fun heldLine(totals: Pair<Int, Long>?, left: String): String =
    listOfNotNull(totals?.let { countLine(it.first, it.second) }, left).joinToString(" · ")

/** "from Camera": the folder it came from, by its own name. Null when that is not known. */
internal fun fromWhere(e: LockerIndex.Entry): String? =
    e.origin?.let { "from " + LockerProvider.placeOf(it).substringAfterLast('/') }

/** "from Camera · 2 h ago": the folder it came from, by its own name, and when. */
private fun fromLine(e: LockerIndex.Entry): String =
    listOfNotNull(fromWhere(e), ago(LockerFeed.putIn(e)).ifEmpty { null }).joinToString(" · ")

/**
 * Along the top of a sub-folder of the open Locker: what is in the Locker, Lock, and the same ⋮
 * as the Home's. Sub-folders keep the plain list; only the top is a Home.
 */
@Composable
fun LockerStrip(vm: BrowserViewModel) {
    val vault = currentLocker(vm)
    val colors = Filet.colors
    val rev by vault.revision.collectAsState()
    val (count, bytes) = remember(rev) {
        runCatching { vault.read { i -> i.shownTotals().let { it.files to it.bytes } } }.getOrDefault(0 to 0L)
    }
    val hold by vault.hold.collectAsState()
    val now = rememberHoldClock(hold)
    val looks by vm.lockers.looks.collectAsState()
    val look = looks.firstOrNull { it.id == vault.id }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Lock, null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            // A backup's folders: its name and read only, and Close where Lock would be.
            if (look != null) {
                Text(
                    look.name + " · a backup, read only",
                    fontSize = 12.sp, color = colors.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "Close",
                    fontSize = 12.sp,
                    color = colors.accent,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.closeLook(look.id) }.padding(horizontal = 12.dp, vertical = 9.dp),
                )
                return@Row
            }
            Text(
                "Locker · " + (hold?.let { TimeLeft.words(it.leftMs(now)) } ?: countLine(count, bytes)),
                fontSize = 12.sp, color = colors.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.weight(1f),
            )
            Text(
                "Lock",
                fontSize = 12.sp,
                color = colors.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.lockLocker(vault) }.padding(horizontal = 9.dp, vertical = 5.dp),
            )
            LockerMenuButton(vm)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
    }
}

/**
 * The Locker's ⋮: Keep unlocked, its history, and its settings, which live only in here. In a
 * backup looked inside, none of those (it has no lock, history or settings of its own): its way
 * in and out instead. The rows are [LockerPlace.menu]'s.
 */
@Composable
internal fun LockerMenuButton(
    vm: BrowserViewModel,
    /** Opens the Locker Home's edit state; given only on the Home, where Edit Home is offered. */
    onEditHome: (() -> Unit)? = null,
) {
    val colors = Filet.colors
    val currentVault = currentLocker(vm)
    var menu by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    Box {
        Icon(
            FiletIcons.More,
            "Locker menu",
            tint = colors.fg2,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { menu = true }.padding(9.dp).size(20.dp),
        )
        val look = rememberLook(vm)
        PopMenu(expanded = menu, onDismiss = { menu = false }) {
            for (row in LockerPlace.menu(look = look != null, home = onEditHome != null)) when (row) {
                LockerPlace.Row.EDIT_HOME ->
                    PopRow(FiletIcons.Rename, "Edit Home", detail = "Arrange, hide and fold its cards") {
                        menu = false
                        onEditHome?.invoke()
                    }
                LockerPlace.Row.KEEP_UNLOCKED ->
                    PopRow(FiletIcons.Timer, "Keep unlocked…", detail = "Stay open for a set time") { menu = false; keep = true }
                LockerPlace.Row.HISTORY ->
                    PopRow(FiletIcons.Clock, "History", detail = "Added and released, newest first") { menu = false; history = true }
                LockerPlace.Row.BIN ->
                    PopRow(FiletIcons.Delete, "Bin", detail = "Deleted here, still encrypted") {
                        menu = false
                        vm.openLockerBin(currentVault.id)
                    }
                LockerPlace.Row.SETTINGS ->
                    PopRow(FiletIcons.Shield, "Locker settings", detail = "Locking, fingerprint, recovery, backup") { menu = false; settings = true }
                LockerPlace.Row.IMPORT_ALL ->
                    PopRow(FiletIcons.Download, "Import all", detail = "Copy everything in it into the Locker") {
                        menu = false
                        look?.let { vm.importAllFromLook(it.id) }
                    }
                LockerPlace.Row.CLOSE ->
                    PopRow(FiletIcons.Close, "Close", detail = "Stop looking inside this backup") {
                        menu = false
                        look?.let { vm.closeLook(it.id) }
                    }
            }
        }
    }
    if (keep) KeepUnlockedSheet(vm) { keep = false }
    if (history) LockerHistoryDialog(vm) { history = false }
    if (settings) LockerSettingsSheet(vm) { settings = false }
}

/** The wrong tries made while it was locked, said once on the next open until put away. */
@Composable
private fun TriesLine(text: String, onDismiss: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.warn.copy(alpha = 0.12f))
            .padding(start = 11.dp, top = 9.dp, bottom = 9.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 12.sp, color = colors.warn, lineHeight = 16.sp, modifier = Modifier.weight(1f))
        Icon(
            FiletIcons.Close,
            "Put away",
            tint = colors.warn,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss).padding(6.dp).size(14.dp),
        )
    }
}

/**
 * "Files", over the folder's own list, with its sort and its view, which open the View popover
 * every folder has: the same switches, not a second set.
 */
@Composable
internal fun FilesHead(vm: BrowserViewModel) {
    val colors = Filet.colors
    // The Locker's own, as its folders have (ViewSettings).
    val own = dev.niccc2007.filet.browser.rememberView(vm, LockerPaths.rootOf(currentLocker(vm).id))
    val sort = own.sort
    val step = own.step
    var view by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Files", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Box {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable { view = true }.padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(SortOrder.label(sort.key, sort.descending) + " ▾", fontSize = 12.sp, color = colors.fg3)
                Spacer(Modifier.width(10.dp))
                Icon(if (ViewStep.of(step).isGrid) FiletIcons.Grid else FiletIcons.Sort, "View", tint = colors.fg3, modifier = Modifier.size(15.dp))
            }
            if (view) ViewPopover(vm) { view = false }
        }
    }
}

/** A file in the Home's lists: its picture, its name, where it came from, its size. */
@Composable
private fun LockerRow(node: VNode, line: String, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LockerThumb(node, 44.dp, 9.dp)
        Column(Modifier.weight(1f)) {
            Text(node.name, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(humanSize(node.size), fontSize = 11.sp, color = colors.fg2)
    }
}

/**
 * A Locker file's picture, with a video's length on its corner. The length is read through the
 * sealed file's descriptor, as its frame is (see `LockerFd`), and kept only as long as the picture
 * is on screen.
 */
@Composable
internal fun LockerThumb(node: VNode, size: Dp, corner: Dp, modifier: Modifier = Modifier, badge: Boolean = true) {
    val colors = Filet.colors
    Box(
        modifier.size(size).clip(RoundedCornerShape(corner)).background(colors.raised),
        contentAlignment = Alignment.Center,
    ) {
        FileThumb(node, size, colors.fg2)
        if (badge && LockerFeed.shelfOf(node.name) == Shelf.VIDEOS) {
            val context = LocalContext.current
            val ms by produceState<Long?>(null, node.path, node.mtime) {
                value = withContext(Dispatchers.IO) { lengthOf(context, node.path) }
            }
            ms?.let { LengthBadge(AudioFacts.length(it)) }
        }
    }
}

@Composable
private fun BoxScope.LengthBadge(text: String) {
    Text(
        text,
        fontSize = 9.sp,
        fontWeight = FontWeight.SemiBold,
        // White on a dark wash: it sits on a photograph, whose colours no palette knows.
        color = Color.White,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(3.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.7f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** A video's length in the Locker, or null when it cannot be read or the Locker is locked. */
private fun lengthOf(context: Context, path: VPath): Long? {
    val fd = LockerFd.open(context, path) ?: return null
    return fd.use { pfd ->
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(pfd.fileDescriptor)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}

