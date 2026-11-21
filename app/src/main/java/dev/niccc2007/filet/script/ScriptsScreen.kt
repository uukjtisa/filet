package dev.niccc2007.filet.script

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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.InnerBack
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.PanelPopover
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.dialogs.PanelSide
import dev.niccc2007.filet.ui.tabs.EmptyTab
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.tabs.TabButton
import dev.niccc2007.filet.ui.tabs.TabHeader
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.ui.downCue

/** The Scripts tab's pages. The list is the tab; the others are steps into it that Back leaves. */
private enum class Page { LIST, TERMINAL, HISTORY, API }

/**
 * The script manager.
 *
 * Every row shows what the script is allowed to touch before it is run, not after. That is
 * the whole user-facing half of the security model - the other half is [GuardedVfs].
 *
 * A run opens the terminal, where its output arrives as it is printed and stays selectable and
 * copyable after; every run is kept in the history.
 */
@Composable
fun ScriptsScreen(vm: BrowserViewModel) {
    val all by vm.scripts.scripts.collectAsState()
    val runs by vm.scriptRuns.collectAsState()
    val live by vm.scriptLive.collectAsState()
    val running by vm.scriptRunning.collectAsState()
    // Narrowed by the pane's search box: scripts by name, the API by call and description.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current

    val pages = remember { mutableStateListOf(Page.LIST) }
    val page = pages.last()
    var historyOf by remember { mutableStateOf<Script?>(null) }
    var naming by remember { mutableStateOf<Script?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Script?>(null) }
    var openOnRun by remember { mutableStateOf(false) }

    fun go(p: Page) { if (pages.last() != p) pages += p }

    // A run started here opens the terminal once it has actually started - not on the tap, which
    // may still be waiting on the consent card and may be cancelled there.
    LaunchedEffect(live?.id) {
        val r = live ?: return@LaunchedEffect
        if (openOnRun && r.running && r.from == RUN_FROM_LIST) {
            openOnRun = false
            go(Page.TERMINAL)
        }
    }
    InnerBack(vm, enabled = pages.size > 1) { pages.removeAt(pages.lastIndex) }

    fun run(script: Script) {
        openOnRun = true
        vm.requestRun(script)
    }

    when (page) {
        Page.TERMINAL -> Column(Modifier.fillMaxSize()) {
            PageBar("Terminal", onBack = { pages.removeAt(pages.lastIndex) })
            val r = live
            val script = r?.let { x -> all.firstOrNull { it.id == x.scriptId } }
            ScriptConsole(
                vm,
                r,
                compact = false,
                modifier = Modifier.fillMaxWidth().weight(1f),
                onRunAgain = script?.let { s -> { run(s) } },
                onEdit = script?.let { s -> { vm.editScript(s) } },
            )
        }

        Page.HISTORY -> {
            val cued3 = dev.niccc2007.filet.browser.rememberKeptListState("scripts-history")
            LazyColumn(Modifier.fillMaxSize().downCue(cued3), state = cued3) {
            item {
                PageBar(
                    historyOf?.let { "History · " + it.name } ?: "History",
                    onBack = { pages.removeAt(pages.lastIndex) },
                    action = if (runs.isNotEmpty()) "Clear" else null,
                ) { vm.clearScriptRuns(historyOf?.id) }
            }
            val shown = runs.filter { r ->
                (historyOf == null || r.scriptId == historyOf?.id) && dev.niccc2007.filet.ui.TextMatch.matches(query, r.scriptName, r.output)
            }
            if (shown.isEmpty()) item { EmptyTab(FiletIcons.Clock, "No runs yet", "Every run is kept here, with what it printed.") }
            items(shown, key = { it.id }) { r ->
                RunRow(r) {
                    vm.showScriptRun(r.id)
                    go(Page.TERMINAL)
                }
            }
        }
        }

        Page.API -> {
            val cued2 = dev.niccc2007.filet.browser.rememberKeptListState("scripts-api")
            LazyColumn(Modifier.fillMaxSize().downCue(cued2), state = cued2) {
            item { PageBar("API", onBack = { pages.removeAt(pages.lastIndex) }) }
            scriptApiItems(vm, query)
        }
        }

        Page.LIST -> {
            val scripts = remember(all, query) { all.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.name, it.id) } }
            val lastRun = remember(runs) { runs.groupBy { it.scriptId }.mapValues { it.value.first() } }
            val cued = dev.niccc2007.filet.browser.rememberKeptListState("scripts")
            LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
                item {
                    TabHeader("Scripts") {
                        TabButton("New script", FiletIcons.Script, primary = true) { creating = true }
                        TabButton("Terminal", FiletIcons.Terminal, enabled = live != null) { go(Page.TERMINAL) }
                        TabButton("History", FiletIcons.Clock) { historyOf = null; go(Page.HISTORY) }
                        TabButton("API", FiletIcons.Code) { go(Page.API) }
                        // The API is not on the internet, so a model cannot know it. This hands over
                        // the whole brief in one copy, and the user appends what they want.
                        TabButton("Copy AI prompt", FiletIcons.Copy) {
                            vm.copyText(ScriptPrompt.TEXT, "Prompt copied — paste it and add what you want")
                        }
                        TabButton("Examples", FiletIcons.Download) { vm.restoreScriptExamples() }
                    }
                }
                if (scripts.isEmpty() && all.isNotEmpty()) item { dev.niccc2007.filet.ui.NoMatch(query) }
                if (all.isEmpty()) item { EmptyTab(FiletIcons.Script, "No scripts yet") }
                items(scripts, key = { it.id }) { script ->
                    ScriptRow(
                        vm = vm,
                        script = script,
                        busy = running == script.id,
                        last = lastRun[script.id],
                        onRun = { run(script) },
                        onLast = { r ->
                            vm.showScriptRun(r.id)
                            go(Page.TERMINAL)
                        },
                        onHistory = {
                            historyOf = script
                            go(Page.HISTORY)
                        },
                        onRename = { naming = script },
                        onDelete = { deleting = script },
                    )
                }
            }
        }
    }

    if (creating) {
        ScriptNameDialog("New script", "", "Create") { name ->
            creating = false
            if (name != null) vm.newScript(name)
        }
    }
    naming?.let { s ->
        ScriptNameDialog("Rename “${s.name}”", s.name, "Rename") { name ->
            naming = null
            if (name != null) vm.renameScript(s, name)
        }
    }
    deleting?.let { s ->
        Dlg(onDismiss = { deleting = null }) {
            DlgHeader(FiletIcons.Delete, "Delete “${s.name}”?", sub = s.id + ".lua", tone = DlgTone.BAD)
            DlgBody { Text("Its file goes from the Scripts folder. Its runs stay in the history.", fontSize = 12.sp) }
            DlgFooter {
                DlgBtn("Cancel") { deleting = null }
                DlgBtn("Delete", kind = BtnKind.DANGER) {
                    deleting = null
                    vm.deleteScript(s)
                }
            }
        }
    }
    ScriptDialogs(vm)
}

/** A page's own bar: Back, its title, and one action at the end. */
@Composable
private fun PageBar(title: String, onBack: () -> Unit, action: String? = null, onAction: () -> Unit = {}) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(FiletIcons.Back, "Back", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(title, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (action != null) ConsoleChip(action, onClick = onAction)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScriptRow(
    vm: BrowserViewModel,
    script: Script,
    busy: Boolean,
    last: ScriptRun?,
    onRun: () -> Unit,
    onLast: (ScriptRun) -> Unit,
    onHistory: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = Filet.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 15.dp, end = 15.dp, bottom = 9.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, if (menu) colors.accent else colors.lineSoft, RoundedCornerShape(12.dp))
                .background(colors.raised)
                // A tap opens the script, as a tap on a file does; a hold is its menu, as in
                // every other tab.
                .combinedClickable(onClick = { vm.editScript(script) }, onLongClick = { menu = true })
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(FiletIcons.Script, null, tint = colors.accent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(10.dp))
                val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
                dev.niccc2007.filet.browser.ListNameText(
                    text = remember(script.name, query, colors.accent) {
                        dev.niccc2007.filet.ui.highlighted(script.name, query, colors.accent)
                    },
                    color = androidx.compose.material3.LocalContentColor.current,
                    startSp = 13f,
                    lines = 1,
                    isDir = true,
                    modifier = Modifier.weight(1f),
                )
                if (script.approved) {
                    Text("approved", fontSize = 9.sp, color = colors.good)
                    Spacer(Modifier.width(6.dp))
                }
            }
            // The file it is, when its name is not just the script's: what the Scripts folder lists.
            if (script.id != ScriptNames.fileName(script.name)) {
                Text(
                    script.id + ".lua",
                    fontSize = 10.5.sp,
                    color = colors.fg3,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 24.dp, top = 1.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            script.permissions.describe().forEach { line ->
                Text("· $line", fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip(if (busy) "Running…" else "Run", primary = true, enabled = !busy, onClick = onRun)
                Chip("Edit", primary = false, enabled = true) { vm.editScript(script) }
                if (last != null) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .clickable { onLast(last) }
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(last)
                        Spacer(Modifier.width(6.dp))
                        Text(lastLine(last), fontSize = 10.5.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (menu) {
            val close = { menu = false }
            PanelPopover(side = PanelSide.BELOW, onDismiss = close, heading = script.name, gap = 4.dp) {
                PanelRow("Run", colors.accent, null, FiletIcons.Play) { close(); onRun() }
                PanelRow("Edit", colors.accent, null, FiletIcons.Code) { close(); vm.editScript(script) }
                PanelRow("History", colors.accent, null, FiletIcons.Clock) { close(); onHistory() }
                PanelRule()
                PanelRow("Rename", colors.accent, null, FiletIcons.Rename) { close(); onRename() }
                PanelRow("Duplicate", colors.accent, null, FiletIcons.Copy) { close(); vm.duplicateScript(script) }
                PanelRow("Open location", colors.accent, null, FiletIcons.Open) { close(); vm.revealScript(script) }
                if (script.approved) {
                    PanelRow("Remove approval", colors.accent, null, FiletIcons.Shield) { close(); vm.revokeScript(script) }
                }
                PanelRule()
                PanelRow("Delete", colors.bad, null, FiletIcons.Delete, ink = colors.bad) { close(); onDelete() }
            }
        }
    }
}

/** A row's last run, in a few words. */
private fun lastLine(r: ScriptRun): String {
    val ago = RunTime.ago(r.startedAt, System.currentTimeMillis())
    return when (r.end) {
        RunEnd.RUNNING -> "Running"
        RunEnd.DONE -> "Finished $ago"
        RunEnd.FAILED -> "Failed $ago"
        RunEnd.STOPPED -> "Stopped $ago"
        RunEnd.TIMED_OUT -> "Ran out of time $ago"
    }
}

/** One run in the history: how it ended, when, and its first printed line. */
@Composable
private fun RunRow(r: ScriptRun, onOpen: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 15.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(r)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.scriptName, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (r.from == RUN_FROM_EDITOR) {
                    Spacer(Modifier.width(6.dp))
                    Text("from the editor", fontSize = 9.5.sp, color = colors.fg3)
                }
            }
            Text(
                lastLine(r) + " · " + RunTime.of(r.elapsedMs),
                fontSize = 10.5.sp,
                color = colors.fg3,
            )
            val first = (r.error ?: r.output.lineSequence().firstOrNull { it.isNotBlank() }).orEmpty()
            if (first.isNotEmpty()) {
                Text(
                    first,
                    fontSize = 10.5.sp,
                    color = if (r.error != null) colors.bad else colors.fg2,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Chip(text: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 11.5.sp,
        color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (primary) colors.accent else colors.high)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}
