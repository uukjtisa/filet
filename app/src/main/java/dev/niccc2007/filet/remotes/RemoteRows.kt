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
import dev.niccc2007.filet.vfs.provider.net.NetProtocol

/**
 * What a saved share's row says: its address and when it was last opened, and the tag at its side.
 *
 * Bug identified here: a round of changes took the tag and the Test button off every saved share,
 * so a test could only be started from the hold card and its answer was a toast that was gone in
 * two seconds. A share's state is something to read at a glance, the way the Found on this network
 * rows read "saved", and the row is where it is read. The tag and the button are back as they
 * were; the hold card and the selection stay, and so does each line keeping to one line.
 */
internal object RemoteMeta {
    /** Between the pieces of a row's second line, as the file list spaces its own. */
    const val GAP = "  ·  "

    /** "smb://192.168.1.20/media", the address the row is reached at. */
    fun address(c: NetConnection): String =
        c.protocol.scheme + "://" + c.host + if (c.share.isNotEmpty()) "/" + c.share else ""

    /**
     * The address, then "3h ago" when it has been opened. Nothing, and not "never opened", for a
     * share not used yet: that is the ordinary state of one just added, and labelling it is a
     * reproach rather than information.
     */
    fun sub(c: NetConnection, now: Long): String {
        val ago = agoWords(c.lastUsedAt, now)
        return address(c) + if (ago.isEmpty()) "" else GAP + ago
    }

    /** How a tag reads: the colour of its kind. */
    enum class Tone { RUNNING, GOOD, BAD, PLAIN }

    data class Tag(val label: String, val tone: Tone)

    /**
     * The tag beside a saved share: what is KNOWN about it, and no more.
     *
     * While it is dialled, "dialling". After a test, what the dial returned: "reachable", or the
     * failure's own short name. Untested, only what is certain from the form: "plain HTTP" or
     * "plain FTP" for a share that sends its password unencrypted, otherwise the protocol's name.
     * "Connected" on an untested share would be a guess dressed as a fact.
     */
    fun tag(c: NetConnection, verdict: RemoteProbe.Verdict?, busy: Boolean): Tag = when {
        busy -> Tag("dialling", Tone.RUNNING)
        verdict != null && verdict.ok -> Tag("reachable", Tone.GOOD)
        verdict != null -> Tag(verdict.label, Tone.BAD)
        !c.useTls && c.protocol == NetProtocol.FTP -> Tag("plain FTP", Tone.RUNNING)
        !c.useTls && c.protocol == NetProtocol.WEBDAV -> Tag("plain HTTP", Tone.RUNNING)
        else -> Tag(c.protocol.name, Tone.PLAIN)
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
    /** The lists this device's files are shown in. Null for a place that isn't another Filet. */
    onLists: (() -> Unit)? = null,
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
        if (onLists != null) PanelRow("Its files in Filet's lists", colors.accent, null, FiletIcons.Rows, onClick = onLists)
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
                dev.niccc2007.filet.ui.HScroll(spacing = 6.dp) {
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
