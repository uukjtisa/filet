package dev.niccc2007.filet.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.tabs.SectionRow
import dev.niccc2007.filet.ui.tabs.TRow
import dev.niccc2007.filet.ui.theme.Filet

/**
 * Every tool, grouped by what it is for ([Tools.SECTIONS]), one line each. A tap opens the tool;
 * the pin at the end keeps it in the side bar's Tools fold, which shows only the pinned ones and
 * then "All tools", this page.
 *
 * Decision: a pin per row, always there, instead of an edit mode with checkboxes. A mode that
 * selects rows reads as a selection left on, and it is one more state to get out of; a pin is a
 * control of its own, lit when on and a faint outline when off, so the rows stay plain rows that
 * open things. The icons are the side bar's own (SpecialPanes.DESTINATIONS), so a tool looks the
 * same in both places.
 */
@Composable
fun ToolsScreen(vm: BrowserViewModel) {
    val colors = Filet.colors
    val saved by vm.prefs.toolPins.collectAsState()
    // Keyed on the revision a refresh bumps (as AppsScreen), so pulling down re-checks Trawl.
    val revision = vm.state.collectAsState().value.revision
    val trawl = remember(revision) { vm.trawlInstalled() }
    val all = remember(trawl) { Tools.all(trawl) }
    // The pane's search box narrows the rows by name, line and group.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    val shown = all.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.label, it.desc, it.section) }
    val pins = Tools.pins(saved).toSet()
    val list = dev.niccc2007.filet.browser.rememberKeptListState("tools")
    LazyColumn(Modifier.fillMaxSize().downCue(list), state = list) {
        item(key = "hint") {
            Text(
                "Pinned tools also show in the side bar.",
                fontSize = 11.sp,
                color = colors.fg3,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
            )
        }
        for (section in shown.map { it.section }.distinct()) {
            item(key = "s:$section") { SectionRow(section) }
            items(shown.filter { it.section == section }, key = { it.id }) { t ->
                TRow(
                    t.icon, t.label, sub = t.desc,
                    onClick = { Tools.open(vm, t) },
                    trailing = { PinToggle(t.id in pins, t.label) { vm.prefs.setToolPins(Tools.toggled(saved, t.id)) } },
                )
            }
        }
        if (shown.isEmpty()) {
            item(key = "none") {
                Text("No tool matches.", fontSize = 12.sp, color = colors.fg3, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

/**
 * A row's pin (FILET-STANDARD §7, "A row's pin"): [FiletIcons.PinFilled] in `accent` when the
 * tool is in the side bar, [FiletIcons.Pin] in `fg3` at half strength when not, on a 40 dp target.
 */
@Composable
private fun PinToggle(on: Boolean, label: String, toggle: () -> Unit) {
    val colors = Filet.colors
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Switch, onClick = toggle)
            .semantics { contentDescription = if (on) "Unpin $label from the side bar" else "Pin $label to the side bar" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (on) FiletIcons.PinFilled else FiletIcons.Pin,
            contentDescription = null,
            tint = if (on) colors.accent else colors.fg3.copy(alpha = 0.55f),
            modifier = Modifier.size(18.dp),
        )
    }
}
