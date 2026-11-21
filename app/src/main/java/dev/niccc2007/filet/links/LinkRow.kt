package dev.niccc2007.filet.links

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode

/** The small word after a link's name. */
enum class LinkTag(val text: String) { LINK("link"), MISSING("missing") }

/**
 * How a link file's row draws: as what it points at.
 *
 * @param shown what the icon, the size, the date and the item count are read from - the target,
 *   or the link file itself where there is no target to read.
 * @param line a line that replaces the row's details, or null to keep them.
 * @param faded a broken link.
 */
@Immutable
data class LinkLook(
    val shown: VNode,
    val name: String,
    val tag: LinkTag?,
    val line: String?,
    val count: Int?,
    val faded: Boolean,
) {
    companion object {
        /** Null for a file that is not a link Filet can read: it draws as the file it is. */
        fun of(node: VNode, view: LinkView?): LinkLook? = when (view) {
            // Still being read: the link file as itself, already marked as a link.
            null -> LinkLook(node, node.name, LinkTag.LINK, null, null, faded = false)
            LinkView.Blank -> LinkLook(node, node.name, LinkTag.LINK, "Not pointed anywhere yet", null, faded = false)
            LinkView.Unreadable -> null
            is LinkView.Ok -> LinkLook(
                shown = view.target,
                name = view.link.shown ?: LinkFormat.shownName(node.name),
                tag = LinkTag.LINK,
                line = view.link.query?.let { "Search · “$it”" },
                count = view.count,
                faded = false,
            )
            is LinkView.Missing -> LinkLook(
                shown = ghost(node, view.link, view.pointedAt),
                name = view.link.shown ?: LinkFormat.shownName(node.name),
                tag = LinkTag.MISSING,
                line = view.pointedAt?.let { "Pointed at " + LinkPaths.where(it) } ?: "Its target is gone",
                count = null,
                faded = true,
            )
            is LinkView.Unreachable -> LinkLook(
                shown = ghost(node, view.link, view.target),
                name = view.link.shown ?: LinkFormat.shownName(node.name),
                tag = LinkTag.LINK,
                line = "Its drive is not answering",
                count = null,
                faded = false,
            )
        }

        /** Something to draw the target's kind of icon from, when the target cannot be read. */
        private fun ghost(node: VNode, link: FiletLink, at: dev.niccc2007.filet.vfs.VPath?): VNode =
            VNode(at ?: node.path, isDir = link.kind != LinkKind.FILE, size = -1, mtime = 0)
    }
}

/** A row's look for [node] when it is a link file; null for every other file. */
@Composable
fun rememberLinkLook(node: VNode): LinkLook? {
    if (!LinkFormat.isLink(node)) return null
    val context = LocalContext.current
    val links = remember(context) { runCatching { Links.of(FiletApp.graphOf(context)) }.getOrNull() }
        ?: return LinkLook.of(node, null)
    val changed by links.changed.collectAsState()
    val view by produceState<LinkView?>(null, node.path, node.mtime, node.size, changed) {
        value = runCatching { links.view(node) }.getOrNull()
    }
    return LinkLook.of(node, view)
}

/** The arrow on a link's icon: `.file .i .arrow` in the links mock. */
@Composable
fun LinkBadge(size: Dp, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    Box(modifier.size(size).clip(CircleShape).background(colors.accent)) {
        val ink = colors.sunken
        Canvas(Modifier.size(size).padding(size * 0.27f)) {
            val w = this.size.width
            val stroke = w * 0.2f
            drawLine(ink, Offset(0f, w), Offset(w, 0f), stroke, StrokeCap.Round)
            drawLine(ink, Offset(w * 0.32f, 0f), Offset(w, 0f), stroke, StrokeCap.Round)
            drawLine(ink, Offset(w, 0f), Offset(w, w * 0.68f), stroke, StrokeCap.Round)
        }
    }
}

/** The word after the name: `.tag` and `.tag.miss` in the links mock. */
@Composable
fun LinkTagChip(tag: LinkTag, modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val missing = tag == LinkTag.MISSING
    Text(
        tag.text,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (missing) colors.bad else colors.accent,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (missing) colors.bad.copy(alpha = 0.16f) else colors.accent.copy(alpha = 0.18f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
