package dev.niccc2007.filet.shortcuts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.TabGroup
import dev.niccc2007.filet.browser.TabTarget
import dev.niccc2007.filet.browser.tabGlyph
import dev.niccc2007.filet.script.Script
import kotlinx.coroutines.launch
import dev.niccc2007.filet.ui.downCue

/**
 * What Filet has put on your home screen, and everything it could.
 *
 * A pinned shortcut is otherwise write-only: you make one and it disappears into the
 * launcher. Keeping the list here is what makes them editable, cleanable and countable.
 *
 * Below the list are the catalogues: every tab, the actions and the scripts. An action has no
 * row in a folder to long-press, so its catalogue is the only way one gets made. Each is a
 * folding section with its count; the two longer-tail ones start folded.
 */
@Composable
fun ShortcutsScreen(vm: BrowserViewModel) {
    // The Shortcuts tab wears its own Legacy icons choice. See IconStyles.
    androidx.compose.runtime.CompositionLocalProvider(
        dev.niccc2007.filet.icons.LocalIconStyle provides dev.niccc2007.filet.icons.LocalIconStyles.current.shortcuts,
    ) { ShortcutsScreenBody(vm) }
}

@Composable
private fun ShortcutsScreenBody(vm: BrowserViewModel) {
    val allRecords by vm.shortcuts.all.collectAsState()
    val allScripts by vm.scripts.scripts.collectAsState()
    val folded by vm.shortcuts.folded.collectAsState()
    val menu by vm.shortcuts.menu.collectAsState()
    val sharing = vm.nearby.state.collectAsState().value.running
    // Narrowed by the pane's search box: what is pinned, and what could be.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    fun match(vararg f: String?) = dev.niccc2007.filet.ui.TextMatch.matches(query, *f)
    val searching = query.isNotBlank()
    // Opening the tab is a moment to look: an icon may have been taken off the home screen.
    LaunchedEffect(Unit) { vm.shortcuts.reconcileSoon() }

    val placedIds = remember(allRecords) { allRecords.mapTo(HashSet()) { it.id } }
    val lines = remember(allRecords, allScripts, query, folded, menu) {
        shortcutLines(
            records = allRecords.filter { match(it.label, it.kindLabel()) }.sortedByDescending { it.createdAt },
            tabs = TabTarget.entries.filter { match(it.label, it.home, it.group.label) },
            actions = AppAction.LISTED.filter { match(it.label, it.description) },
            scripts = allScripts.filter { match(it.name) },
            placedIds = placedIds,
            folded = if (searching) emptySet() else folded,
            searching = searching,
            nothingPlaced = allRecords.isEmpty(),
            menu = menu,
        )
    }

    val list = dev.niccc2007.filet.browser.rememberKeptListState("shortcuts")
    val scope = rememberCoroutineScope()
    // A link into a folded section opens it and brings its heading to the top.
    fun goTo(section: String) {
        vm.shortcuts.unfold(section)
        scope.launch {
            val at = lines.indexOfFirst { it is Line.Head && it.id == section }
            if (at >= 0) list.animateScrollToItem(at + HEADER_ITEMS)
        }
    }

    LazyColumn(Modifier.fillMaxSize().downCue(list), state = list) {
        item { ShortcutsHeader(onNew = vm::newShortcut) }
        items(lines, key = { it.key }) { line ->
            when (line) {
                is Line.NoMatch -> dev.niccc2007.filet.ui.NoMatch(query)
                is Line.Empty -> ShortcutsEmpty(
                    onTabs = { goTo(ShortcutStore.FOLD_TABS) },
                    onActions = { goTo(ShortcutStore.FOLD_ACTIONS) },
                )
                is Line.Head -> FoldHead(line.label, line.count, line.folded, foldable = !searching, of = line.of) {
                    vm.shortcuts.toggleFold(line.id)
                }
                is Line.Group -> GroupLabel(line.group.label)
                is Line.MenuChosen -> HoldMenuChosen(line.ids, sharing) { vm.shortcuts.setMenu(it) }
                is Line.MenuGroup -> GroupLabel(line.label)
                is Line.MenuAdd -> HoldMenuAdd(line.id, sharing, line.full) {
                    vm.shortcuts.setMenu(HoldMenu.added(menu, line.id))
                }
                is Line.Placed -> ShortcutRow(
                    record = line.record,
                    // Only a launcher that never reports leaves a row unconfirmed. See PinReconcile.
                    live = !line.record.unconfirmed,
                    onOpen = { vm.openShortcutRecord(line.record) },
                    onEdit = { vm.editShortcut(line.record) },
                    onRemove = { vm.removeShortcut(line.record) },
                )
                is Line.Tab -> CatalogueRow(
                    icon = tabGlyph(line.target),
                    label = line.target.label,
                    art = line.target.art,
                    placed = line.placed,
                ) { vm.askToPin(line.target, SheetFrom.TAB) }
                is Line.Action -> CatalogueRow(
                    icon = actionGlyph(line.action),
                    label = line.action.label,
                    art = line.action.art,
                    desc = line.action.description,
                    placed = line.placed,
                ) { vm.askToPin(line.action, SheetFrom.TAB) }
                is Line.ScriptPick -> {
                    // Pinning does not approve. A script that has never been approved would tap
                    // through to a consent dialog from the home screen, so the row says so first.
                    val approved = vm.scripts.isApproved(line.script)
                    CatalogueRow(
                        icon = FiletIcons.Script,
                        label = line.script.name,
                        art = dev.niccc2007.filet.browser.TabTarget.SCRIPTS.art,
                        desc = if (approved) "Runs on tap" else "Approve it once before it can run from the home screen",
                        placed = line.placed,
                        warn = !approved,
                    ) { vm.askToPin(line.script, SheetFrom.TAB) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Items the list draws before the first [Line]: the tab's heading. */
private const val HEADER_ITEMS = 1

/** One row of the Shortcuts tab, in order. Built as plain data so a link can find its section. */
internal sealed interface Line {
    val key: String

    data object NoMatch : Line { override val key = "nomatch" }
    data object Empty : Line { override val key = "empty" }
    data class Head(val id: String, val label: String, val count: Int, val folded: Boolean, val of: Int? = null) : Line {
        override val key get() = "head-$id"
    }
    /** The hold menu's chosen entries, with the preview above them: one item, so a drag stays inside it. */
    data class MenuChosen(val ids: List<String>) : Line { override val key = "menu-chosen" }
    data class MenuGroup(val label: String) : Line { override val key get() = "menu-group-$label" }
    data class MenuAdd(val id: String, val full: Boolean) : Line { override val key get() = "menu-add-$id" }
    data class Group(val group: TabGroup) : Line { override val key get() = "group-${group.name}" }
    data class Placed(val record: ShortcutRecord) : Line { override val key get() = "placed-${record.id}" }
    data class Tab(val target: TabTarget, val placed: Boolean) : Line { override val key get() = "tab-${target.id}" }
    data class Action(val action: AppAction, val placed: Boolean) : Line { override val key get() = "action-${action.name}" }
    data class ScriptPick(val script: Script, val placed: Boolean) : Line { override val key get() = "script-${script.id}" }
}

/**
 * The Shortcuts tab as a list of rows.
 *
 * - Nothing on the home screen and no search: the empty card stands where the list would be.
 * - A section with nothing in it (no scripts yet, or nothing matching a search) has no heading.
 * - A folded section keeps its heading and count and drops its rows.
 * - A catalogue row knows whether that thing is already on the home screen, by the id its
 *   shortcut would have.
 * - The hold menu follows the home-screen list, its chosen entries then what else could go in.
 *   A search leaves it out: it would list every tab a second time under the Tabs results.
 */
internal fun shortcutLines(
    records: List<ShortcutRecord>,
    tabs: List<TabTarget>,
    actions: List<AppAction>,
    scripts: List<Script>,
    placedIds: Set<String>,
    folded: Set<String>,
    searching: Boolean,
    nothingPlaced: Boolean,
    menu: List<String>? = null,
): List<Line> = buildList {
    if (searching && records.isEmpty() && tabs.isEmpty() && actions.isEmpty() && scripts.isEmpty()) {
        add(Line.NoMatch)
        return@buildList
    }
    if (nothingPlaced && !searching) {
        add(Line.Empty)
    } else if (records.isNotEmpty()) {
        val shut = ShortcutStore.FOLD_PLACED in folded
        add(Line.Head(ShortcutStore.FOLD_PLACED, "On your home screen", records.size, shut))
        if (!shut) records.forEach { add(Line.Placed(it)) }
    }
    if (menu != null && !searching) {
        val shut = ShortcutStore.FOLD_MENU in folded
        add(Line.Head(ShortcutStore.FOLD_MENU, "Hold menu", menu.size, shut, of = LauncherShortcuts.MAX))
        if (!shut) {
            add(Line.MenuChosen(menu))
            val full = menu.size >= LauncherShortcuts.MAX
            for ((label, ids) in HoldMenu.offered(menu)) {
                add(Line.MenuGroup(label))
                ids.forEach { add(Line.MenuAdd(it, full)) }
            }
        }
    }
    if (tabs.isNotEmpty()) {
        // An icon pinned before its tab was renamed still counts as that tab's.
        val placedTabs = placedIds.mapTo(HashSet(), dev.niccc2007.filet.browser.Renames::tabRoute)
        val shut = ShortcutStore.FOLD_TABS in folded
        add(Line.Head(ShortcutStore.FOLD_TABS, "Tabs", tabs.size, shut))
        if (!shut) {
            for (group in TabGroup.entries) {
                val inGroup = tabs.filter { it.group == group }
                if (inGroup.isEmpty()) continue
                add(Line.Group(group))
                inGroup.forEach { add(Line.Tab(it, TAB_PREFIX + it.id in placedTabs)) }
            }
        }
    }
    if (actions.isNotEmpty()) {
        val shut = ShortcutStore.FOLD_ACTIONS in folded
        add(Line.Head(ShortcutStore.FOLD_ACTIONS, "Actions", actions.size, shut))
        if (!shut) actions.forEach { add(Line.Action(it, "action:${it.name}" in placedIds)) }
    }
    if (scripts.isNotEmpty()) {
        val shut = ShortcutStore.FOLD_SCRIPTS in folded
        add(Line.Head(ShortcutStore.FOLD_SCRIPTS, "Scripts", scripts.size, shut))
        if (!shut) scripts.forEach { add(Line.ScriptPick(it, "script:${it.id}" in placedIds)) }
    }
}

/**
 * The tab's heading with New shortcut on its right, as the mock draws it. The shared tab heading
 * puts its actions on a row of their own under the title; this is that heading's look with the
 * one action beside the title instead.
 */
@Composable
private fun ShortcutsHeader(onNew: () -> Unit) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(scheme.surface, scheme.background)))
            .padding(start = 15.dp, end = 11.dp, top = 14.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // In one-handed mode the band shows the title; see bandTakesHeading.
        if (dev.niccc2007.filet.browser.bandTakesHeading("Home screen shortcuts", null)) {
            Spacer(Modifier.weight(1f))
        } else {
            Text(
                "Home screen shortcuts",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.24).sp,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            "+ New shortcut",
            fontSize = 12.sp,
            color = colors.accent,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onNew)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
}
