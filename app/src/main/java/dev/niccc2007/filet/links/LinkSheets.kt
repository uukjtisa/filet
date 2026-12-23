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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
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
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.tabs.HintInfo
import dev.niccc2007.filet.ui.tabs.HoldHint
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The link details dialogue: the links mock's round 2. One dialogue for Make a link… (the hold
 * menu), a new link's details (the dock's New link, once it is named) and Edit link (a held
 * link). What each door changes is in [LinkForm]: the header, Put it in or In, Make or Save.
 *
 * Opens is two nested choices, and choosing one hides what only the other has. Only a folder
 * offers Search when it opens, explained by the (i) overlay the settings use ([HoldHint] and
 * [HintInfo]), so the two read as one app.
 *
 * Decision: Put it in offers the top of the target's drive and Other folder…, and no more. A
 * link put beside what it opens saves no steps, and the top of the drive is where a link is for.
 */
@Composable
fun LinkSheetDialog(vm: BrowserViewModel, start: LinkForm, onDismiss: () -> Unit) {
    var form by remember(start) { mutableStateOf(start) }
    val target = form.target
    val anchor = target ?: form.file?.path ?: return
    val (top, topLabel) = remember(anchor) { vm.linkTop(anchor) }
    val home = form.home(top)
    val inside = form.insideAllowed(home)
    val reach = form.reachFrom(home)
    val title = when (form.mode) {
        LinkSheetMode.MAKE -> "Make a link"
        LinkSheetMode.NEW -> form.shown.ifBlank { LinkFormat.shownName(form.fileName) }
        LinkSheetMode.EDIT -> "Edit link"
    }
    val sub = when (form.mode) {
        LinkSheetMode.MAKE -> "A file that opens a place in Filet."
        LinkSheetMode.NEW -> "Where should this link point?"
        LinkSheetMode.EDIT -> form.file?.name
    }
    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(form.file, home) { listOfNotNull(form.file?.path ?: home?.child("new")) })
    Dlg(onDismiss = onDismiss, dismissOnScrim = false, elevated = elevated) {
        DlgHeader(FiletIcons.Link, title, sub = sub, onClose = onDismiss)
        DlgBody {
            Label("Opens")
            Option(on = form.folder, enabled = true, title = "A folder", sub = null) { form = form.withKind(true) }
            if (form.folder) {
                Column(Modifier.padding(start = 26.dp, bottom = 4.dp)) {
                    HoldHint(SEARCH_HINT) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                DlgTick(form.search, "Search when it opens") { form = form.copy(search = !form.search) }
                            }
                            HintInfo()
                        }
                    }
                    if (form.search) {
                        Spacer(Modifier.height(6.dp))
                        DlgField("Search for", form.query, { form = form.copy(query = it) }, hint = "The words to search for")
                    }
                }
            }
            Option(on = !form.folder, enabled = true, title = "A file", sub = null) { form = form.withKind(false) }
            Spacer(Modifier.height(10.dp))
            Label(if (form.folder) "Folder" else "File")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    target?.let { LinkPaths.where(it, vm.linkTop(it).second) } ?: if (form.folder) "Choose a folder…" else "Choose a file…",
                    fontSize = 12.5.sp,
                    fontFamily = if (target != null) FontFamily.Monospace else FontFamily.Default,
                    color = if (target != null) MaterialTheme.colorScheme.onSurface else Filet.colors.fg3,
                    maxLines = 2,
                    modifier = Modifier.weight(1f).clickable { vm.pickLinkTarget(form) }.padding(vertical = 6.dp),
                )
                Spacer(Modifier.width(8.dp))
                Chip("Change", on = false) { vm.pickLinkTarget(form) }
            }
            Spacer(Modifier.height(10.dp))
            DlgField("Shown as", form.shown, { form = form.withShown(it) })
            DlgField("Link file", form.fileName, { form = form.copy(fileName = it) })
            if (form.mode == LinkSheetMode.MAKE) {
                val atTop = form.place == null || form.place == top
                Label("Put it in")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(topLabel, on = atTop) { form = form.copy(place = null) }
                    Chip(if (atTop) "Other folder…" else form.place?.name.orEmpty().ifEmpty { form.place.toString() }, on = !atTop) {
                        vm.pickLinkPlace(form)
                    }
                }
            } else if (home != null) {
                DlgKv("In", LinkPaths.where(home, vm.linkTop(home).second))
            }
            Spacer(Modifier.height(10.dp))
            Label("Reach")
            ReachOptions(reach, insideAllowed = inside, wide = true) { form = form.copy(reach = it) }
            if (!inside && target != null) {
                Note("${home?.name?.ifEmpty { topLabel } ?: topLabel} does not hold ${target.name}, so only Anywhere reaches it.")
            } else if (reach == LinkReach.ANYWHERE) {
                Note("Anywhere can break if the target or the link is moved.")
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(if (form.mode == LinkSheetMode.EDIT) "Save" else "Make", kind = BtnKind.PRIMARY, enabled = form.missing() == null) {
                vm.saveLink(form)
            }
        }
    }
}

/** The (i) beside Search when it opens. */
private const val SEARCH_HINT =
    "Opening this link goes to the folder and searches it, and the folders inside it, for the words " +
        "below at once, so you land on the matching files instead of everything in it. The search " +
        "runs fresh each time, so new files that match show up too."

/** The name a link shows: its own Shown as, or its file's name without `.ft_lnk`. */
private fun shownOf(file: VNode, view: LinkView?): String {
    val link = when (view) {
        is LinkView.Ok -> view.link
        is LinkView.Missing -> view.link
        is LinkView.Unreachable -> view.link
        else -> null
    }
    return link?.shown ?: LinkFormat.shownName(file.name)
}

/** A link whose target is gone: the mock's "Broken". */
@Composable
fun BrokenLinkDialog(vm: BrowserViewModel, file: VNode, onDismiss: () -> Unit) {
    val view = rememberLinkView(file)
    val at = (view as? LinkView.Missing)?.pointedAt
    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(file.path) { listOf(file.path) })
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(
            FiletIcons.Link,
            shownOf(file, view),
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
        // does it still point somewhere
        val links = runCatching { Links.of(FiletApp.graphOf(context)) }.getOrNull() ?: return@produceState
        value = (links.text(file.path) as? LinkText.Read)?.link
    }
    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(file.path) { listOf(file.path) }, reading = true)
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(FiletIcons.Link, shownOf(file, view), onClose = onDismiss)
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
            link?.shown?.let { DlgKv("Shown as", it) }
            DlgKv("Name", file.name)
            DlgKv("In", file.path.parent?.let { LinkPaths.where(it, vm.linkTop(it).second) } ?: "")
            if (file.size >= 0) DlgKv("Size", if (file.size == 1L) "1 byte" else "${file.size} bytes")
            val made = link?.made?.takeIf { it > 0 } ?: file.mtime
            if (made > 0) DlgKv("Made", stamp(made))
        }
        DlgFooter {
            if (view != null) {
                DlgBtn("Edit link", fill = false) {
                    onDismiss()
                    vm.editLink(file)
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
private fun Option(on: Boolean, enabled: Boolean, title: String, sub: String?, onClick: () -> Unit) {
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
            sub?.let { Text(it, fontSize = 11.5.sp, color = colors.fg3, lineHeight = 15.sp) }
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
