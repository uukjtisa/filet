package dev.niccc2007.filet.links

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.Dialog
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgAction
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgKv
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Make a link: the links mock's "Make one".
 *
 * Decision: Put it in offers the top of the target's drive and Other folder…, and no more. The
 * mock had the target's own parent as a third chip; it was taken out on review. A link put
 * beside what it opens saves no steps, and the top of the drive is where a link is for.
 */
@Composable
fun MakeLinkDialog(vm: BrowserViewModel, d: Dialog.MakeLink, onDismiss: () -> Unit) {
    val target = d.target
    val (top, topLabel) = remember(target.path) { vm.linkTop(target.path) }
    val place = d.place ?: top
    var name by rememberSaveable(target.path) { mutableStateOf(d.name ?: LinkFormat.fileName(target.name)) }
    val inside = place.contains(target.path)
    var reach by rememberSaveable(target.path, place) {
        mutableStateOf(if (inside) d.reach else LinkReach.ANYWHERE)
    }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(
            FiletIcons.Link,
            "Link file",
            sub = "A file that opens ${LinkPaths.where(target.path, topLabel)}, in Filet.",
            onClose = onDismiss,
        )
        DlgBody {
            DlgField("Name", name, { name = it })
            Label("Put it in")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(topLabel, on = place == top) {
                    if (place != top) vm.askLinkAgain(d.copy(place = top, name = name, reach = reach))
                }
                Chip(if (place == top) "Other folder…" else place.name.ifEmpty { place.toString() }, on = place != top) {
                    vm.pickLinkPlace(d.copy(name = name, reach = reach))
                }
            }
            Spacer(Modifier.height(10.dp))
            Label("Reach")
            ReachOptions(reach, insideAllowed = inside, wide = true) { reach = it }
            if (!inside) {
                Note("${place.name.ifEmpty { topLabel }} does not hold ${target.name}, so only Anywhere reaches it.")
            } else if (reach == LinkReach.ANYWHERE) {
                Note("Anywhere can break if the target or the link is moved.")
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Make", kind = BtnKind.PRIMARY, enabled = name.isNotBlank()) {
                vm.makeLink(target, place, name, reach)
            }
        }
    }
}

/**
 * Where a link points: the mock's "A new, blank one", and Point elsewhere.
 *
 * The search line is the one thing past the mock. A link can be a saved search (the answers on
 * the hub entry), and this is the one place a link is told what to open; left empty, it opens
 * what is picked.
 */
@Composable
fun PointLinkDialog(vm: BrowserViewModel, file: VNode, onDismiss: () -> Unit) {
    var reach by rememberSaveable(file.path) { mutableStateOf(LinkReach.INSIDE) }
    var query by rememberSaveable(file.path) { mutableStateOf("") }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Link,
            "Where does this link point?",
            sub = "Pick a folder or a file. The link opens it from then on.",
            onClose = onDismiss,
        )
        DlgBody {
            ReachOptions(reach, insideAllowed = true, wide = false) { reach = it }
            if (reach == LinkReach.ANYWHERE) Note("Anywhere can break if the target or the link is moved.")
            Spacer(Modifier.height(10.dp))
            DlgField("Search in it", query, { query = it }, hint = "Optional: a saved search in a folder")
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Choose…", kind = BtnKind.PRIMARY) { vm.pointLink(file, reach, query.trim().ifEmpty { null }) }
        }
    }
}

/** A link whose target is gone: the mock's "Broken". */
@Composable
fun BrokenLinkDialog(vm: BrowserViewModel, file: VNode, onDismiss: () -> Unit) {
    val view = rememberLinkView(file)
    val at = (view as? LinkView.Missing)?.pointedAt
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Link,
            LinkFormat.shownName(file.name),
            sub = if (at != null) "${LinkPaths.where(at)} is not there any more." else "What it opened is not there any more.",
            tone = DlgTone.WARN,
            onClose = onDismiss,
        )
        DlgBody {
            DlgAction(FiletIcons.Search, "Find it", sub = "Look its name up and point the link at it.") { vm.findLinkTarget(file) }
            DlgAction(FiletIcons.Link, "Point elsewhere", sub = "Pick the folder or file it should open.") {
                vm.dismissDialog()
                vm.pointLinkElsewhere(file)
            }
            DlgAction(FiletIcons.Delete, "Delete the link", danger = true) { vm.deleteLink(file) }
        }
    }
}

/** A link's details: what it opens first, then the link file itself. The mock's "Details". */
@Composable
fun LinkDetailsDialog(vm: BrowserViewModel, file: VNode, onDismiss: () -> Unit) {
    val view = rememberLinkView(file)
    val context = LocalContext.current
    val link by produceState<FiletLink?>(null, file.path, view) {
        val links = runCatching { Links.of(FiletApp.graphOf(context)) }.getOrNull() ?: return@produceState
        value = (links.text(file.path) as? LinkText.Read)?.link
    }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Link, LinkFormat.shownName(file.name), onClose = onDismiss)
        DlgBody {
            DlgSection("What it opens")
            when (view) {
                null -> DlgKv("Target", "Reading…")
                LinkView.Blank -> DlgKv("Target", "Not pointed anywhere yet")
                LinkView.Unreadable -> DlgKv("Target", "Not a link Filet can read")
                is LinkView.Ok -> {
                    val t = view.target
                    val kind = when (view.link.kind) {
                        LinkKind.FOLDER -> "Folder"
                        LinkKind.FILE -> "File"
                        LinkKind.SEARCH -> "Search in"
                    }
                    DlgKv(kind, LinkPaths.where(t.path), mono = true)
                    view.link.query?.let { DlgKv("For", it) }
                    if (t.isDir) {
                        view.count?.let { DlgKv("Items", it.toString()) }
                    } else if (t.size >= 0) {
                        DlgKv("Size", humanSize(t.size))
                    }
                    if (t.mtime > 0) DlgKv("Modified", stamp(t.mtime))
                }
                is LinkView.Missing -> {
                    DlgKv("Pointed at", view.pointedAt?.let { LinkPaths.where(it) } ?: "unknown", mono = true)
                    DlgKv("Now", "Not there")
                }
                is LinkView.Unreachable -> {
                    DlgKv("On", LinkPaths.where(view.target), mono = true)
                    DlgKv("Now", "Its drive is not answering")
                }
            }
            link?.let { DlgKv("Reach", reachWords(it.reach)) }
            DlgSection("The link file")
            DlgKv("Name", file.name)
            DlgKv("In", file.path.parent?.let { LinkPaths.where(it, vm.linkTop(it).second) } ?: "")
            if (file.size >= 0) DlgKv("Size", if (file.size == 1L) "1 byte" else "${file.size} bytes")
            val made = link?.made?.takeIf { it > 0 } ?: file.mtime
            if (made > 0) DlgKv("Made", stamp(made))
        }
        DlgFooter {
            if (view is LinkView.Ok || view is LinkView.Missing) {
                DlgBtn("Point elsewhere", fill = false) {
                    onDismiss()
                    vm.pointLinkElsewhere(file)
                }
            }
            DlgSpacer()
            DlgBtn("Close", fill = false, onClick = onDismiss)
        }
    }
}

/** The view of [file], read once and again whenever a link changes. */
@Composable
private fun rememberLinkView(file: VNode): LinkView? {
    val context = LocalContext.current
    val links = remember(context) { runCatching { Links.of(FiletApp.graphOf(context)) }.getOrNull() } ?: return null
    val v by produceState<LinkView?>(null, file.path) { value = runCatching { links.view(file) }.getOrNull() }
    return v
}

private fun reachWords(r: LinkReach): String = when (r) {
    LinkReach.INSIDE -> "Only inside its folder"
    LinkReach.ANYWHERE -> "Anywhere"
}

private fun stamp(at: Long): String = SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault()).format(Date(at))

/** `.lbl` in the links mock. */
@Composable
private fun Label(text: String) {
    Text(
        text.uppercase(Locale.getDefault()),
        fontSize = 10.sp,
        letterSpacing = 1.sp,
        fontWeight = FontWeight.Bold,
        color = Filet.colors.fg3,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

/** `.chip` and `.chip.on` in the links mock. */
@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 12.sp,
        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        color = if (on) colors.accent else colors.fg2,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (on) colors.accent.copy(alpha = 0.18f) else colors.sunken)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** The two reaches, as `.opt` rows with a dot: the links mock's Reach. */
@Composable
private fun ReachOptions(reach: LinkReach, insideAllowed: Boolean, wide: Boolean, onPick: (LinkReach) -> Unit) {
    Option(
        on = reach == LinkReach.INSIDE,
        enabled = insideAllowed,
        title = "Only inside its folder",
        sub = if (wide) "Keeps working when the folder is moved, a network drive included." else "Keeps working when the folder is moved.",
    ) { onPick(LinkReach.INSIDE) }
    Option(on = reach == LinkReach.ANYWHERE, enabled = true, title = "Anywhere", sub = "Any place, on any drive.") {
        onPick(LinkReach.ANYWHERE)
    }
}

@Composable
private fun Option(on: Boolean, enabled: Boolean, title: String, sub: String, onClick: () -> Unit) {
    val colors = Filet.colors
    val ink = if (enabled) MaterialTheme.colorScheme.onSurface else colors.fg3.copy(alpha = 0.5f)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(16.dp)
                .clip(CircleShape)
                .border(2.dp, if (on && enabled) colors.accent else colors.fg3, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (on && enabled) Box(Modifier.size(7.dp).clip(CircleShape).background(colors.accent))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5.sp, color = ink)
            Text(sub, fontSize = 11.5.sp, color = colors.fg3, lineHeight = 15.sp)
        }
    }
}

/** `.note` in the links mock. */
@Composable
private fun Note(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        color = Filet.colors.warn,
        lineHeight = 15.sp,
        modifier = Modifier.wrapContentWidth().padding(top = 4.dp, bottom = 4.dp),
    )
}
