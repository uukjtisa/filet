package dev.niccc2007.filet.tools

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.shortcuts.TabArt
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam

/**
 * Every tool, grouped by what it is for ([Tools.SECTIONS]): each group a card (FILET-STANDARD §5,
 * "Card of rows"), each tool a row with its own picture, its name and what it is for. A tap opens
 * the tool; the pin at the end keeps it in the side bar's Tools fold, which shows only the pinned
 * ones and then "All tools", this page.
 *
 * Decision: a pin per row, always there, instead of an edit mode with checkboxes. A mode that
 * selects rows reads as a selection left on, and it is one more state to get out of; a pin is a
 * control of its own, lit when on and a faint outline when off, so the rows stay rows that open
 * things.
 *
 * Decision: the pictures are the tools' tab art, the drawings their home-screen shortcuts and the
 * launcher's hold menu already use, in the palette's colours; with the plainer icon style chosen
 * (IconStyle.LEGACY) they are the side bar's line glyphs. The first version drew the side bar's
 * small grey glyphs on bare rows, and the page read as thin next to everything else Filet draws.
 */
@Composable
fun ToolsScreen(vm: BrowserViewModel) {
    val colors = Filet.colors
    val saved by vm.prefs.toolPins.collectAsState()
    // Keyed on the revision a refresh bumps (as AppsScreen), so pulling down re-checks Trawl.
    val revision = vm.state.collectAsState().value.revision
    val trawl = remember(revision) { vm.trawlPackage() }
    val all = remember(trawl) { Tools.all(trawl != null) }
    // The pane's search box narrows the rows by name, line and group.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    val shown = all.filter { dev.niccc2007.filet.ui.TextMatch.matches(query, it.label, it.desc, it.section) }
    val pins = Tools.pins(saved).toSet()
    val list = dev.niccc2007.filet.browser.rememberKeptListState("tools")
    LazyColumn(Modifier.fillMaxSize().downCue(list), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "head") { ToolsHeader(all.size, all.count { it.id in pins }) }
        for (section in shown.map { it.section }.distinct()) {
            val rows = shown.filter { it.section == section }
            item(key = "s:$section") { GroupHead(section, rows.size) }
            item(key = "c:$section") {
                Column(
                    Modifier
                        .padding(horizontal = 12.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.raised)
                        .border(1.dp, colors.lineSoft, RoundedCornerShape(12.dp)),
                ) {
                    rows.forEachIndexed { k, t ->
                        if (k > 0) HorizontalDivider(color = colors.seam, modifier = Modifier.padding(start = 69.dp))
                        ToolRow(
                            t, on = t.id in pins, trawl = trawl, query = query,
                            onOpen = { Tools.open(vm, t) },
                            onHold = Tools.hold(vm, t),
                            onPin = { vm.prefs.setToolPins(Tools.toggled(saved, t.id)) },
                        )
                    }
                }
            }
        }
        if (shown.isEmpty()) {
            item(key = "none") {
                Text("No tool matches.", fontSize = 11.sp, color = colors.fg3, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

/** The page's title and how many tools there are, in the manner of the Shortcuts page's header. */
@Composable
private fun ToolsHeader(total: Int, pinned: Int) {
    val colors = Filet.colors
    val scheme = MaterialTheme.colorScheme
    // In one-handed mode the band shows both lines; see bandTakesHeading. Nothing else of the
    // heading is left, so its item keeps a sliver of room (OneHand.headingShows, #79).
    val banded = dev.niccc2007.filet.browser.bandTakesHeading("Tools", "$total tools · $pinned in the side bar")
    if (dev.niccc2007.filet.browser.OneHand.headingShows(banded, rest = false) == dev.niccc2007.filet.browser.OneHand.HeadingShows.ROOM) {
        dev.niccc2007.filet.browser.HeadingHandedUp()
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(scheme.surface, scheme.background)))
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
    ) {
        Text("Tools", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.24).sp, color = scheme.onSurface)
        Text(
            "$total tools · $pinned in the side bar · pin one to keep it there",
            fontSize = 11.sp,
            color = colors.fg3,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** A group's heading: the Settings section heading's role (FILET-STANDARD §1.2), with its count. */
@Composable
private fun GroupHead(label: String, count: Int) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 7.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.fg2)
        Text(count.toString(), fontSize = 11.sp, color = colors.fg3, modifier = Modifier.padding(bottom = 1.dp))
    }
}

/** One tool in its group's card: picture, name, what it is for (up to two lines), and its pin. */
@Composable
private fun ToolRow(t: Tool, on: Boolean, trawl: String?, query: String, onOpen: () -> Unit, onHold: (() -> Unit)?, onPin: () -> Unit) {
    val colors = Filet.colors
    val ink = colors.accent
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onHold, onClick = onOpen)
            .padding(start = 12.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        ToolPicture(t, trawl)
        Column(Modifier.weight(1f)) {
            Text(
                remember(t.label, query, ink) { dev.niccc2007.filet.ui.highlighted(t.label, query, ink) },
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(t.desc, fontSize = 11.sp, lineHeight = 15.sp, color = colors.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        PinToggle(on, t.label, onPin)
    }
}

/**
 * A tool's picture on a 44 dp well: its tab art, Trawl's own app icon, or with the plainer icon
 * style (and while Trawl's icon decodes) the side bar's line glyph.
 */
@Composable
private fun ToolPicture(t: Tool, trawl: String?) {
    val colors = Filet.colors
    val plain = dev.niccc2007.filet.icons.LocalIconStyle.current == dev.niccc2007.filet.icons.IconStyle.LEGACY
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(colors.sunken),
        contentAlignment = Alignment.Center,
    ) {
        val art = t.art
        when {
            !plain && art != null -> TabArt(art, 38.dp)
            !plain && t.id == Tools.TRAWL && trawl != null -> {
                val context = LocalContext.current
                val px = with(LocalDensity.current) { 32.dp.roundToPx() }
                var icon by remember(trawl) { mutableStateOf(dev.niccc2007.filet.apk.AppIcons.cached(trawl)) }
                LaunchedEffect(trawl) { if (icon == null) icon = dev.niccc2007.filet.apk.AppIcons.of(context, trawl, px) }
                val bitmap = icon
                if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(32.dp))
                else Icon(t.icon, null, tint = colors.fg2, modifier = Modifier.size(20.dp))
            }
            else -> Icon(t.icon, null, tint = colors.fg2, modifier = Modifier.size(20.dp))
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
