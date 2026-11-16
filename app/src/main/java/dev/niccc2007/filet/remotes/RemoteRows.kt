package dev.niccc2007.filet.remotes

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BarGlyph
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.FootButton
import dev.niccc2007.filet.browser.FootDivider
import dev.niccc2007.filet.browser.ListNameText
import dev.niccc2007.filet.browser.PILL_MAX_WIDTH
import dev.niccc2007.filet.browser.PillShape
import dev.niccc2007.filet.browser.SelectMark
import dev.niccc2007.filet.ui.dialogs.PanelPopover
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.dialogs.PanelSide
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.provider.net.NetConnection

/**
 * What a saved share's row says, and what a test says when it ends.
 *
 * The row is the address and when it was last opened, as it was before the file-list rows: the
 * kind is in the address's scheme, and the plain-text warning and a test's verdict were tags on
 * every row that read as noise (his note, 2026-11-16). A verdict is said once, when it arrives.
 */
internal object RemoteMeta {
    /** Between the pieces of a row's second line, as the file list spaces its own. */
    const val GAP = "  ·  "

    /** "smb://192.168.1.20/media", the address the row is reached at. */
    fun address(c: NetConnection): String =
        c.protocol.scheme + "://" + c.host + if (c.share.isNotEmpty()) "/" + c.share else ""

    /**
     * The address, then "opened 3h ago" when it has been. Nothing, and not "never opened", for a
     * share not used yet: that is the ordinary state of one just added, and labelling it is a
     * reproach rather than information. "Opened" because the stamp is written when the share is
     * opened, not when opening it worked.
     */
    fun sub(c: NetConnection, now: Long): String {
        val ago = agoWords(c.lastUsedAt, now)
        return address(c) + if (ago.isEmpty()) "" else GAP + "opened " + ago
    }

    /** One share's answer, by the name its row shows. */
    data class Heard(val name: String, val verdict: RemoteProbe.Verdict)

    /** The toast when every share answered: by name for one, as a count for several. */
    fun allWorked(heard: List<Heard>): String {
        if (heard.size == 1) {
            val h = heard.single()
            return h.name + " is reachable" + if (h.verdict.detail.isEmpty()) "." else " " + h.verdict.detail + "."
        }
        return if (heard.size == 2) "Both are reachable." else "All ${heard.size} are reachable."
    }

    /** The heading of the card that names what failed. */
    fun failedTitle(heard: List<Heard>): String {
        val failed = heard.filterNot { it.verdict.ok }
        return when {
            heard.size == 1 -> heard.single().name + ": " + heard.single().verdict.label
            failed.size == heard.size -> if (heard.size == 2) "Neither answered" else "None of ${heard.size} answered"
            else -> "${failed.size} of ${heard.size} did not answer"
        }
    }
}

/** The smallest a remote row's name gets before it fades. */
internal const val NAME_FLOOR_SP = 10.5f

/** The smallest its address line gets before it fades: the address is mono and starts small. */
internal const val SUB_FLOOR_SP = 8f

/**
 * One row of the Remotes screen, saved or found: a glyph, the name, and one line under it.
 *
 * Compact, as the screen's rows were before the file-list rows, and as the Found on this network
 * rows still are. Each line stays on one line whatever is in it: it shrinks a point at a time to
 * its floor and past that fades at the end, as a file's name does. A long name or address used to
 * wrap the row onto a second line and push the rest of the list down.
 *
 * The glyph is its own target and toggles the selection when [onIconClick] is given; while
 * [busy] it is a small ring, the only sign a test is running. [menu] is composed inside the row's
 * box, so the hold card opens at the row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RemoteLine(
    title: String,
    sub: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onIconClick: (() -> Unit)? = null,
    selected: Boolean = false,
    held: Boolean = false,
    busy: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    menu: @Composable () -> Unit = {},
) {
    val colors = Filet.colors
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(
                    when {
                        selected -> colors.sel
                        held -> colors.high
                        else -> Color.Transparent
                    },
                )
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(LEAD)
                    .clip(CircleShape)
                    .then(if (onIconClick != null) Modifier.clickable(onClick = onIconClick) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp).semantics { contentDescription = "Testing" },
                        color = colors.accent,
                        strokeWidth = 1.6.dp,
                    )
                } else {
                    Icon(icon, null, tint = colors.accent, modifier = Modifier.size(17.dp))
                }
                SelectMark(selected, Modifier.align(Alignment.BottomEnd), side = 12.dp)
            }
            Column(Modifier.weight(1f)) {
                ListNameText(
                    text = dev.niccc2007.filet.ui.highlighted(title, query, colors.accent),
                    color = MaterialTheme.colorScheme.onSurface,
                    startSp = 12.5f,
                    lines = 1,
                    isDir = true,
                    floorSp = NAME_FLOOR_SP,
                )
                if (sub.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    ListNameText(
                        text = dev.niccc2007.filet.ui.highlighted(sub, query, colors.accent),
                        color = colors.fg3,
                        startSp = 9.5f,
                        lines = 1,
                        isDir = true,
                        fontFamily = FontFamily.Monospace,
                        floorSp = SUB_FLOOR_SP,
                    )
                }
            }
            trailing?.invoke()
        }
        menu()
    }
}

/** The glyph's target: the glyph, with room round it for a finger. */
private val LEAD = 26.dp

/**
 * The hold menu: the same panel as the mini player's glow and every viewer's More, opened at the
 * held row. Forget is last and in the warning colour because it is the one that cannot be undone.
 */
@Composable
internal fun RemoteMenu(
    c: NetConnection,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onSelect: () -> Unit,
    onIndex: () -> Unit,
    onForget: () -> Unit,
) {
    val colors = Filet.colors
    PanelPopover(side = PanelSide.BELOW, onDismiss = onDismiss, heading = c.label.ifEmpty { c.host }, gap = 4.dp) {
        PanelRow("Open location", colors.accent, null, FiletIcons.Open, onClick = onOpen)
        PanelRow("Test", colors.accent, null, FiletIcons.Wifi, onClick = onTest)
        PanelRow("Edit", colors.accent, null, FiletIcons.Code, onClick = onEdit)
        PanelRow("Duplicate", colors.accent, null, FiletIcons.Copy, onClick = onDuplicate)
        PanelRow("Select", colors.accent, null, FiletIcons.Check, onClick = onSelect)
        PanelRule()
        // Off for every share unless turned on here. It does not promise the share is watched:
        // an index is as fresh as its last pass.
        PanelRow("Keep a search index", colors.accent, c.indexed, onClick = onIndex)
        PanelRule()
        PanelRow("Forget", colors.bad, null, FiletIcons.Delete, ink = colors.bad, onClick = onForget)
    }
}

/** What a one-share action says when more than one is picked. */
internal const val ONE_SHARE = "Pick one share for this"

/**
 * The file list's selection pill, holding this screen's actions: the count, Clear, a divider,
 * the captioned buttons, and All. Built from the same parts as the file list's, so the two cannot
 * drift apart.
 */
@Composable
internal fun RemotesPill(
    count: Int,
    total: Int,
    onClear: () -> Unit,
    onAll: () -> Unit,
    onOpen: () -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onForget: () -> Unit,
    onBlocked: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Filet.colors
    val one = if (count == 1) null else ONE_SHARE
    Column(
        modifier
            .widthIn(max = PILL_MAX_WIDTH)
            .shadow(6.dp, PillShape)
            .clip(PillShape)
            .background(colors.raised)
            .border(1.dp, colors.lineSoft, PillShape),
    ) {
        Row(
            Modifier.padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                count.toString(),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .padding(start = 10.dp)
                    .semantics { contentDescription = "$count selected" },
            )
            BarGlyph(FiletIcons.Close, "Clear selection", onClear)
            FootDivider()
            Box(Modifier.weight(1f, fill = false)) {
                dev.niccc2007.filet.ui.HScroll(ground = colors.raised, spacing = 6.dp) {
                    FootButton(FiletIcons.Open, "Open", blocked = one, onBlocked = onBlocked, onClick = onOpen)
                    FootButton(FiletIcons.Wifi, "Test", onClick = onTest)
                    FootButton(FiletIcons.Code, "Edit", blocked = one, onBlocked = onBlocked, onClick = onEdit)
                    FootButton(FiletIcons.Copy, "Duplicate", blocked = one, onBlocked = onBlocked, onClick = onDuplicate)
                    FootButton(FiletIcons.Delete, "Forget", tint = colors.bad, onClick = onForget)
                }
            }
            if (count < total) {
                Text(
                    "All",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.fg2,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable(onClick = onAll)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                )
            }
        }
    }
}
