package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.ui.text.font.FontWeight
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgCheckItem
import dev.niccc2007.filet.ui.dialogs.DlgChoice
import dev.niccc2007.filet.ui.dialogs.DlgChoiceGrid
import dev.niccc2007.filet.ui.dialogs.DlgChecklist
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgKv
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.dialogs.DlgPlace
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.provider.ArchiveCapabilities
import dev.niccc2007.filet.vfs.provider.ArchiveNaming
import dev.niccc2007.filet.vfs.provider.ArchiveOptions
import dev.niccc2007.filet.vfs.provider.Archives
import dev.niccc2007.filet.vfs.provider.CompressEstimate
import dev.niccc2007.filet.vfs.provider.SizeEstimate
import dev.niccc2007.filet.vfs.provider.WrapChoice
import dev.niccc2007.filet.vfs.provider.EncryptionMethod
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Which modal the browser is currently asking for. One at a time, by construction. */
sealed interface Dialog {
    data object NewFolder : Dialog
    data object NewFile : Dialog
    /** @param open the file is open in a viewer, which stays on it under the new name. */
    data class Rename(val node: VNode, val open: Boolean = false) : Dialog
    /** @param draft the form as it was when it closed for Change's folder pick; null opens a fresh one. */
    data class Compress(val draft: CompressDraft? = null) : Dialog
    /** Merge parts, Split into parts, or a Check's report. See ArchiveToolSheets.kt. */
    data class ArchiveTool(val sheet: ArchiveSheet) : Dialog
    /**
     * @param items what to delete when it is not the focused pane's selection - a gallery tile
     *   held for its peek, where there is no selection. Carried on the dialogue itself, so a
     *   dismissed one leaves nothing behind for the next delete to pick up.
     */
    data class ConfirmDelete(
        val count: Int,
        val sample: String,
        val items: List<VNode>? = null,
        /** After the delete is under way - a viewer moving off the file it was showing. */
        val then: (() -> Unit)? = null,
    ) : Dialog
    data class Properties(val node: VNode) : Dialog
    /** Details over several selected items at once. See `SelectionSummary`. */
    data class PropertiesMany(val nodes: List<VNode>) : Dialog
    /** A Wi-Fi network from a code turned out to be saved already. See `WifiSavedDialog`. */
    data class WifiSaved(val ssid: String, val password: String) : Dialog

    /**
     * The link details dialogue, for Make a link…, a new link's details and Edit link alike.
     * Everything chosen rides in [form], across the picks that close the dialogue while they run.
     * See links/LinkSheets.kt.
     */
    data class LinkSheet(val form: dev.niccc2007.filet.links.LinkForm) : Dialog

    /** The dock's New link, first step: the link file's name, in [into]. */
    data class NewLink(val into: dev.niccc2007.filet.vfs.VPath, val name: String) : Dialog

    /** A link file whose target is gone. */
    data class BrokenLink(val file: VNode) : Dialog
}

@Composable
fun FiletDialogs(vm: BrowserViewModel) {
    // ── nothing is drawn over the browser while a pick is live ────────────────────────────
    //
    // Bug identified here, and it is why the whole picking system read as dead.
    //
    // A pick DRIVES THE BROWSER: it opens a tab, puts a band across the top naming the
    // operation, and takes its answer from the folder being looked at. Almost every caller,
    // though, is itself a sheet - the metadata writer, the archive-save prompt, the settings
    // export and import sheets. Those sheets are drawn from their own state by this function,
    // and nothing ever took them off the screen. So asking the metadata writer for a picture
    // opened the pick tab correctly, drew the band correctly, and then drew the metadata sheet
    // on top of all of it: a dialogue that would not close, a browser nobody could reach, and
    // a tab per attempt piling up behind it.
    //
    // The state is NOT cleared, only not drawn. The sheet is exactly as it was when the pick
    // ends, with the answer applied - which is the behaviour a caller wants anyway, and the
    // reason this is a drawing rule rather than seven callers remembering to hide themselves.
    //
    // Refined after it was too blunt: it hid EVERY dialogue, including a New folder opened
    // from the dock while choosing a destination - which then sprang up when the pick was
    // cancelled, as a stale dialogue for an action taken minutes earlier. Only the SHEETS are
    // hidden, because those are the pick's callers. The `Dialog` family below - new folder,
    // new file, rename, properties - is what somebody legitimately does while standing in a
    // destination, and it draws normally.
    val picking = vm.inAppPick.collectAsState().value != null

    // The door out of the Locker: its hand-off dialogue, its ask, and the sheets they open. Not
    // one of a pick's callers, so drawn while picking too: the picker handing a Locker file to
    // the app that asked is one of the ways that asks.
    dev.niccc2007.filet.locker.LockerLeaveHost(vm)
    // A change inside a split archive: Merge first, or Rebuild the parts. Not a pick's caller.
    SplitEditPrompt()
    // An encrypted archive's password, asked for when a file in it is first read. Not a pick's
    // caller, and drawn above every screen, so a viewer opening a file can ask too.
    ArchivePasswordPrompt()

    // The shortcut sheet is its own flow rather than a `Dialog` case: it carries what the
    // shortcut opens, a name, an opener and an icon, and its chooser picks through the browser,
    // which is why it is one of the sheets hidden while picking.
    vm.shortcutSheet.collectAsState().value?.takeUnless { picking }?.let { state ->
        dev.niccc2007.filet.shortcuts.ShortcutSheetHost(state, vm)
    }
    // Change icon: its sheet and its Undo, both kept in the icons package.
    dev.niccc2007.filet.icons.FolderIconHost(hidden = picking)
    // PDF password, from the file list: one PDF's lock, change or remove. See `PdfPasswordFlow`.
    dev.niccc2007.filet.docs.PdfPasswordHost(vm, hidden = picking)

    // The prompt for a file edited inside an archive. Same reason again: it carries the edited
    // text and a callback, which no value-type dialog case can hold.
    val archiveSave by vm.archiveSave.collectAsState()
    archiveSave?.takeUnless { picking }?.let { p ->
        ArchiveSaveSheet(
            fileName = p.node.name,
            archiveName = p.archiveName,
            cost = p.cost,
            refusal = p.refusal,
            busy = p.busy,
            onUpdate = vm::confirmArchiveSave,
            onElsewhere = vm::saveArchiveMemberElsewhere,
            onDismiss = vm::cancelArchiveSave,
        )
    }

    // Carrying a setup to another phone. Flows of their own for the same reason as the
    // sheets above: one holds counts read from storage, the other a parsed file.
    vm.exportPlan.collectAsState().value?.takeUnless { picking }?.let { counts ->
        dev.niccc2007.filet.settings.ExportSheet(
            counts = counts,
            onExport = vm::exportSettings,
            onDismiss = vm::dismissTransfer,
        )
    }
    vm.importOffer.collectAsState().value?.takeUnless { picking }?.let { offer ->
        dev.niccc2007.filet.settings.ImportSheet(
            from = offer.from,
            reading = offer.reading,
            onImport = vm::importSettings,
            onDismiss = vm::dismissTransfer,
        )
    }
    // After an import whose file carries another app icon: asked, never switched unasked.
    vm.appIconOffer.collectAsState().value?.let { to ->
        dev.niccc2007.filet.icons.AppIconAsk(to, onUse = vm::useImportedAppIcon, onKeep = vm::keepAppIcon)
    }
    vm.fastShareFor.collectAsState().value?.let { nodes ->
        // Drawn while picking too, only hidden: its code's Save image is the pick, and the share
        // must outlive it (see FastShareSheet's `hidden`).
        dev.niccc2007.filet.nearby.FastShareSheet(vm, nodes, onClose = vm::closeFastShare, hidden = picking)
    }
    // Another Filet pushing or asking to pair, whatever screen Filet is on.
    dev.niccc2007.filet.nearby.NearbyPopups(vm)
    dev.niccc2007.filet.portal.PortalPopups(vm)

    // The extraction's settings are NOT a dialogue any more. They are a card over the folder
    // being changed, rendered beside the ghosts that show the result - see `ExtractCard`, and
    // `PaneView` for where it is hosted. A modal here covered the one drawing worth looking at
    // and made the folder underneath unreachable.

    // A drop waiting to be told what it is. Not a `Dialog` case: it is a pending OPERATION
    // holding the paths it will act on, and it lives on the browser state beside the drag it
    // came from rather than in the one-at-a-time modal slot.
    val browser by vm.state.collectAsState()
    browser.dropAsk?.let { drop ->
        // Where they land, and where they leave when it is a move.
        val mark = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, drop.paths.map { drop.dest.child(it.name) } + drop.paths)
        DropDialog(drop, vm::answerDrop, vm::cancelDrop, elevated = mark)
    }
    browser.denied?.let { DeniedDialog(it, vm::dismissDenial) }
    browser.duplicateAsk?.let {
        DuplicateDialog(it, vm::confirmDuplicate, vm::cancelDuplicate, elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, it.paths))
    }
    browser.stopAsk?.let { items ->
        val askAgain by vm.prefs.stopConfirm.collectAsState()
        StopDialog(
            items = items,
            askAgain = askAgain,
            onAskAgain = vm.prefs::setStopConfirm,
            onStop = vm::stopFilet,
            onDismiss = vm::cancelStop,
        )
    }

    val dialog by vm.dialog.collectAsState()
    when (val d = dialog) {
        null -> Unit
        is Dialog.NewFolder -> NameDialog(
            vm.createTargetName()?.let { "New folder in $it" } ?: "New folder",
            "", "Create", vm::dismissDialog,
            elevated = newHereElevated(vm),
        ) { vm.createFolder(it) }
        is Dialog.NewFile -> NewFileDialog(vm::dismissDialog, elevated = newHereElevated(vm)) { vm.createFile(it) }
        is Dialog.Rename -> NameDialog(
            "Rename", d.node.name, "Rename", vm::dismissDialog, selectStem = true,
            elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(d) { listOf(d.node.path) }),
        ) {
            vm.rename(d.node.path, it, follow = d.open)
        }
        is Dialog.Compress -> CompressDialog(vm, d.draft)
        is Dialog.ArchiveTool -> ArchiveToolSheet(vm, d.sheet)
        is Dialog.ConfirmDelete -> {
            val items = d.items
            if (items != null) {
                DeleteDialog(vm, items, vm::dismissDialog, d.then)
            } else {
                // No nodes to ask about: one named item, deleted for good as it always was.
                ConfirmDialog(
                    title = "Delete ${d.sample} for good?",
                    body = DeleteWords.TICK_SUB,
                    confirm = "Delete for good",
                    destructive = true,
                    onDismiss = vm::dismissDialog,
                ) {
                    vm.deleteSelection(null, forGood = true)
                    d.then?.invoke()
                }
            }
        }
        is Dialog.Properties ->
            if (dev.niccc2007.filet.links.LinkFormat.isLink(d.node)) {
                dev.niccc2007.filet.links.LinkDetailsDialog(vm, d.node, vm::dismissDialog)
            } else {
                PropertiesDialog(vm, d.node, vm::dismissDialog)
            }
        is Dialog.PropertiesMany -> PropertiesManyDialog(vm, d.nodes, vm::dismissDialog)
        is Dialog.WifiSaved -> dev.niccc2007.filet.qr.WifiSavedDialog(d.ssid, d.password, vm, vm::dismissDialog)
        is Dialog.LinkSheet -> dev.niccc2007.filet.links.LinkSheetDialog(vm, d.form, vm::dismissDialog)
        is Dialog.NewLink -> NameDialog(
            "New link", d.name, "Create", vm::dismissDialog, selectStem = true,
            elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(d) { listOf(d.into.child(d.name)) }),
        ) {
            vm.createLink(d.into, it)
        }
        is Dialog.BrokenLink -> dev.niccc2007.filet.links.BrokenLinkDialog(vm, d.file, vm::dismissDialog)
    }
}

/**
 * Dropping items back onto the folder they came from.
 *
 * One question with one answer, so it is a confirm and not the move-or-copy prompt: there is
 * nothing to choose between here. Moving something into the folder it is already in is a no-op,
 * which is why this case used to be refused outright.
 */
/** Whether New folder and New file, made in the folder on screen, go through Elevated access. */
@Composable
private fun newHereElevated(vm: BrowserViewModel): Boolean =
    dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember { listOfNotNull(vm.createTarget()?.child("new")) })

@Composable
fun DuplicateDialog(
    pending: dev.niccc2007.filet.browser.PendingDuplicate,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    elevated: Boolean = false,
) {
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(FiletIcons.Copy, "Make a copy", onClose = onDismiss)
        DlgBody {
            Text(
                if (pending.count == 1) {
                    "Make a copy of \"${pending.label}\" in this folder?"
                } else {
                    "Make a copy of ${pending.count} items in this folder?"
                },
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = Filet.colors.fg2,
            )
            Spacer(Modifier.height(8.dp))
            // Says the name it will use rather than leaving it to be discovered afterwards -
            // the one thing somebody wants to know before agreeing is what they will end up
            // looking at.
            DlgCaption(
                if (pending.count == 1) {
                    "Named " + dev.niccc2007.filet.browser.DuplicateName.PREFIX + pending.label
                } else {
                    "Each named " + dev.niccc2007.filet.browser.DuplicateName.PREFIX +
                        "the original, numbered if that is taken"
                },
            )
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn("Make a copy", kind = BtnKind.PRIMARY) { onConfirm() }
        }
    }
}

/**
 * An action that was refused.
 *
 * Not a toast. A refusal has two things to say - what was refused, and what would have to change
 * before it would not be - and the second one is the part that is worth showing at all. A toast
 * has room for neither, which is why "permission denied" used to be the whole message.
 *
 * One banner, carrying the headline. The detail is body text below it rather than a second
 * banner, because only one of the two is an obstacle.
 */
@Composable
fun DeniedDialog(denial: dev.niccc2007.filet.vfs.Denial, onDismiss: () -> Unit) {
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Info, "Not allowed", tone = DlgTone.BAD, onClose = onDismiss)
        DlgBody {
            DlgWarn(denial.headline, bad = true)
            Spacer(Modifier.height(10.dp))
            Text(denial.detail, fontSize = 13.sp, lineHeight = 19.sp, color = Filet.colors.fg2)
            Spacer(Modifier.height(10.dp))
            DlgKv(denial.action.verb.replaceFirstChar { it.uppercase() }, denial.path.name, mono = true)
            // The host's own words, when it gave any. Shown verbatim and never interpreted - a
            // server's explanation is usually better than a guess at one.
            denial.hostSaid?.let {
                Spacer(Modifier.height(6.dp))
                DlgCaption(it)
            }
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("OK", kind = BtnKind.PRIMARY, onClick = onDismiss)
        }
    }
}

/**
 * What a drop between two panes should do.
 *
 * Both answers are rows of equal weight rather than a footer's confirm and cancel: a move and a
 * copy are two different operations, not an action and its refusal. The suggested one is only
 * marked, because the same-volume rule it comes from is a good guess and a bad decision.
 *
 * Asked every time. The "always do this" tick is gone with the setting that stored it: with no
 * settings row left there would be nowhere to undo a remembered choice, so one tick would have
 * silently turned every later drop into a move - the one mistake here that loses data.
 */
@Composable
fun DropDialog(
    pending: PendingDrop,
    onAnswer: (DropAction) -> Unit,
    onDismiss: () -> Unit,
    elevated: Boolean = false,
) {
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(
            FiletIcons.Cut,
            if (pending.count == 1) "Drop 1 item" else "Drop ${pending.count} items",
            onClose = onDismiss,
        )
        DlgBody {
            DlgCaption("Into ${pending.destLabel}")
            Spacer(Modifier.height(8.dp))
            DlgPick(
                icon = FiletIcons.Cut,
                label = "Move",
                detail = "Takes it out of where it came from",
                tag = if (pending.suggested == DropAction.MOVE) "suggested" else null,
                ours = true,
                onClick = { onAnswer(DropAction.MOVE) },
            )
            // STANDARD OK: copies the files, not to the clipboard
            DlgPick(
                icon = FiletIcons.Copy,
                label = "Copy",
                detail = "Leaves the original where it is",
                tag = if (pending.suggested == DropAction.COPY) "suggested" else null,
                ours = true,
                onClick = { onAnswer(DropAction.COPY) },
            )
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = onDismiss)
        }
    }
}

/**
 * @param selectStem pre-selects the name without its extension, the way every desktop rename
 *   does. Selecting the whole thing means the extension gets typed over by accident.
 */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    selectStem: Boolean = false,
    elevated: Boolean = false,
    onDone: (String) -> Unit,
) {
    val stemEnd = if (selectStem) initial.lastIndexOf('.').let { if (it > 0) it else initial.length } else initial.length
    var value by remember {
        mutableStateOf(TextFieldValue(initial, TextRange(0, stemEnd)))
    }
    val invalid = value.text.contains('/') || value.text == "." || value.text == ".."
    // dismissOnScrim is off: there is typing in here, and a stray tap outside the card throwing
    // away a half-entered name is the kind of loss nobody reports and everybody resents.
    Dlg(onDismiss = onDismiss, dismissOnScrim = false, elevated = elevated) {
        DlgHeader(FiletIcons.Rename, title, onClose = onDismiss)
        DlgBody {
            // The kit's field over a TextFieldValue, which keeps the stem selected, so typing
            // replaces the name and leaves the extension; and, as the dialogue's first field, it
            // opens with the cursor in it and the keyboard up (DlgFocus).
            DlgField(
                "Name", value, { value = it }, tight = true,
                error = if (invalid) "A name can't be . or .. or hold a /." else null,
            )
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                confirm,
                kind = BtnKind.PRIMARY,
                enabled = value.text.isNotBlank() && !invalid,
            ) { onDone(value.text.trim()); onDismiss() }
        }
    }
}

/**
 * New file (#88): one Name field with the ending as a faint suggestion at its end. A tap on the
 * ending lists the types by name; a dot typed into the name puts the suggestion aside and the
 * file is made as typed. The rule is [NewFileName].
 */
@Composable
fun NewFileDialog(onDismiss: () -> Unit, elevated: Boolean = false, onDone: (String) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var ending by remember { mutableStateOf(NewFileName.DEFAULT) }
    var open by remember { mutableStateOf(false) }
    val own = NewFileName.ownEnding(value.text)
    val made = NewFileName.of(value.text, ending)
    val invalid = value.text.contains('/') || value.text.trim() == "." || value.text.trim() == ".."
    Dlg(onDismiss = onDismiss, dismissOnScrim = false, elevated = elevated) {
        DlgHeader(FiletIcons.Rename, "New file", onClose = onDismiss)
        DlgBody {
            DlgField(
                "Name", value, { value = it }, tight = true,
                error = if (invalid) "A name can't be . or .. or hold a /." else null,
                hint = if (own && !invalid) "Made as typed: $made" else null,
                suffix = if (own) null else ending,
                suffixChoice = if (own) null else dev.niccc2007.filet.ui.dialogs.SuffixChoice(
                    open = open,
                    onTap = { open = !open },
                ) {
                    dev.niccc2007.filet.ui.dialogs.PopMenu(expanded = open, onDismiss = { open = false }, below = 38.dp) {
                        for (t in NewFileName.TYPES) {
                            dev.niccc2007.filet.ui.dialogs.PopRow(
                                icon = null,
                                label = t.label,
                                end = t.ending,
                                active = t.ending == ending,
                            ) { ending = t.ending; open = false }
                        }
                    }
                },
            )
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                "Create",
                kind = BtnKind.PRIMARY,
                enabled = made.isNotBlank() && !invalid,
            ) { onDone(made); onDismiss() }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    destructive: Boolean,
    onDismiss: () -> Unit,
    /** A fact under the title, such as how much a clear deletes. */
    sub: String? = null,
    onConfirm: () -> Unit,
) {
    Dlg(onDismiss = onDismiss) {
        // A destructive confirmation gets the red icon tile and the red button, and it gets no
        // close cross - the two answers are both in the footer, and a third way out that means
        // "no" without saying so is how a delete prompt becomes ambiguous.
        DlgHeader(
            if (destructive) FiletIcons.Delete else FiletIcons.Info,
            title,
            sub = sub,
            tone = if (destructive) DlgTone.BAD else DlgTone.NORMAL,
        )
        DlgBody {
            Text(body, fontSize = 13.sp, lineHeight = 19.sp, color = Filet.colors.fg2)
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgBtn(
                confirm,
                kind = if (destructive) BtnKind.DANGER else BtnKind.PRIMARY,
            ) { onConfirm(); onDismiss() }
        }
    }
}

/**
 * A song's length, bitrate and sample rate, read from the file when Details opens. Nothing at all
 * for a file the reader cannot parse, rather than three rows saying "unknown".
 */
@Composable
private fun SoundFacts(vm: BrowserViewModel, node: VNode) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var facts by remember(node.path) { mutableStateOf(dev.niccc2007.filet.media.AudioFacts.known(node)) }
    LaunchedEffect(node.path) {
        if (facts == null) {
            // bitrate, for the three people who care
            facts = runCatching { dev.niccc2007.filet.media.AudioFacts.read(context, vm.vfs, node, anyDrive = true) }.getOrNull()
        }
    }
    val f = facts ?: return
    if (f.bitrate == null && f.durationMs == null && f.sampleRate == null) return
    DlgSection("Sound")
    f.durationMs?.let { DlgKv("Length", dev.niccc2007.filet.media.AudioFacts.length(it)) }
    f.bitrate?.let { DlgKv("Bitrate", dev.niccc2007.filet.media.AudioFacts.kbps(it)) }
    f.sampleRate?.let { DlgKv("Sample rate", dev.niccc2007.filet.media.AudioFacts.khz(it)) }
}

/**
 * Every part of the split set [node] belongs to, in order: present ones with their size, a missing
 * one in the careful colour and saying so (archive tools mock §8). Sizes are read off the disk as
 * the card opens; the names are already known.
 */
@Composable
private fun PartFacts(vm: BrowserViewModel, node: VNode, verdict: dev.niccc2007.filet.vfs.provider.PartVerdict) {
    val colors = Filet.colors
    var sizes by remember(node.path, verdict) { mutableStateOf<Map<String, Long>>(emptyMap()) }
    LaunchedEffect(node.path, verdict) {
        val dir = vm.osPathOf(node)?.let { dev.niccc2007.filet.vfs.provider.PartPaths.folderOf(it) } ?: return@LaunchedEffect
        sizes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            dev.niccc2007.filet.vfs.provider.PartPaths.sizesIn(dir, verdict.parts)
        }
    }
    val all = remember(verdict) {
        (verdict.parts + verdict.missing).distinct()
            .sortedBy { dev.niccc2007.filet.vfs.provider.PartSets.indexOf(it, verdict.style) }
    }
    DlgSection("Parts · ${all.size}")
    for (name in all) {
        val gone = name in verdict.missing
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.layout.Box(
                Modifier
                    .size(7.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .then(
                        if (gone) Modifier.border(1.dp, colors.warn, androidx.compose.foundation.shape.CircleShape)
                        else Modifier.background(colors.good),
                    ),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                name,
                fontSize = 12.sp,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                color = if (gone) colors.warn else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (gone) "missing" else sizes[name]?.let { humanSize(it) } ?: "",
                fontSize = 11.sp,
                color = if (gone) colors.warn else colors.fg3,
            )
        }
    }
}

@Composable
private fun PropertiesDialog(vm: BrowserViewModel, node: VNode, onDismiss: () -> Unit) {
    val colors = Filet.colors
    var origin by remember(node.path) { mutableStateOf<dev.niccc2007.filet.index.Provenance?>(null) }
    // where did you even get this
    LaunchedEffect(node.path) { origin = runCatching { vm.provenanceOf(node.path) }.getOrNull() }
    // A file: whether Android's index holds it. A folder: whether gallery apps see what is in it,
    // and which folder hides it when they don't. Read off the disk and the index, so it arrives a
    // moment after the card.
    var gallery by remember(node.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(node.path) { gallery = runCatching { vm.galleryLine(node) }.getOrNull() }
    // A part of a split archive: the set it belongs to, judged by part 1's bytes. Known already
    // when its folder was listed; read here when Details was reached some other way (a search).
    var part by remember(node.path) { mutableStateOf(PartLooks.of(node)) }
    LaunchedEffect(node.path) { if (part == null) part = vm.partVerdictOf(node) }

    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(node.path) { listOf(node.path) }, reading = true)
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(
            if (node.isDir) FiletIcons.Folder else FiletIcons.Info,
            node.name,
            sub = node.path.parent?.path ?: node.path.path,
            onClose = onDismiss,
        )
        DlgBody {
            DlgKv(
                "Type",
                when {
                    node.isDir -> "Folder"
                    part?.archive == true -> part!!.typeLine()
                    else -> FileKind.of(node).name.lowercase()
                },
            )
            DlgKv("Volume", node.path.scheme, mono = true)
            DlgKv("Path", node.path.path, mono = true)
            if (node.isDir) FolderFacts(node)
            // A negative size means nobody has stat'd this node, not a file of minus one
            // byte. It reached the screen as "(-1 bytes)" from the player, whose nodes are
            // rebuilt from a track id - fixed at the source, and refused here as well,
            // because this dialog is reachable from anywhere and a nonsense number is worse
            // than an admission.
            if (!node.isDir) {
                DlgKv(
                    "Size",
                    if (node.size >= 0) "${humanSize(node.size)}  (${node.size} bytes)"
                    else "unknown",
                )
            }
            DlgKv("Modified", if (node.mtime > 0) STAMP.format(Date(node.mtime)) else "unknown")
            DlgKv("Readable", if (node.readable) "yes" else "no")
            DlgKv("Writable", if (node.writable) "yes" else "no")
            if (node.hidden) DlgKv("Hidden", "yes")
            gallery?.let { DlgKv(if (node.isDir) "Gallery" else "Native index", it) }
            MemoryFacts(node)
            if (dev.niccc2007.filet.media.AudioFacts.isAudio(node)) SoundFacts(vm, node)
            part?.takeIf { it.archive }?.let { PartFacts(vm, node, it) }

            // The Source block, kept whole and kept last.
            //
            // Android has no mark-of-the-web, so this is the only memory a file has of where it
            // came from, and it carries three actions that exist nowhere else in
            // the app: open the page it came from, find other files from the same host, fetch it
            // again. An earlier pass at this dialogue invented a hash row and dropped this
            // entirely, which is why it is called out here - it is the one part of Details that
            // is not in every other file manager.
            origin?.let { p ->
                DlgSection("Source")
                p.origin?.let { DlgKv("From", it, mono = true) }
                p.pageTitle?.let { DlgKv("Title", it) }
                p.uploader?.let { DlgKv("By", it) }
                p.format?.let { DlgKv("Format", it) }
                DlgKv("Recorded", if (p.at > 0) STAMP.format(Date(p.at)) else "")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    p.origin?.let { url ->
                        SmallAction("Open original") { vm.openUrl(url); onDismiss() }
                        SmallAction("Find others") { vm.searchByOrigin(hostOf(url)); onDismiss() }
                        SmallAction("Get again") {
                            vm.requestRedownload(url, p.format, node.name); onDismiss()
                        }
                    }
                }
            }
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Close", fill = false, onClick = onDismiss)
        }
    }
}

/**
 * Details for several items: one summary in the single card's look rather than a card each.
 * Folders are measured while it is open, as a single folder's card does, from the size engine,
 * and the size counts up as they go.
 */
@Composable
private fun PropertiesManyDialog(vm: BrowserViewModel, nodes: List<VNode>, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val sum = remember(nodes) { SelectionSummary.of(nodes) }
    val engine = remember { dev.niccc2007.filet.FiletApp.graphOf(context).sizes.engine }
    val folders = remember(nodes) { nodes.filter { it.isDir } }
    LaunchedEffect(folders) { for (f in folders) if (engine.measuresUnasked(f.path)) engine.ask(f.path) }
    val flows = remember(folders) { folders.map { engine.watch(it.path) } }
    val totals by remember(flows) {
        if (flows.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyList())
        else kotlinx.coroutines.flow.combine(flows) { it.toList() }
    }.collectAsState(initial = flows.map { it.value })
    val size = SelectionSize.of(sum.fileBytes, sum.unknown, totals)

    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(nodes) { nodes.map { it.path } }, reading = true)
    Dlg(onDismiss = onDismiss, elevated = elevated) {
        DlgHeader(
            FiletIcons.Info,
            "${nodes.size} items",
            sub = sum.parent?.path ?: "In ${sum.parents} folders",
            onClose = onDismiss,
        )
        DlgBody {
            DlgKv("Selected", sum.countLine)
            DlgKv("Size", size.text)
            DlgKv("Type", sum.typeLine)
            DlgKv("Folder", sum.parent?.path ?: "${sum.parents} different", mono = sum.parent != null)
            sum.newest?.let { DlgKv("Newest", STAMP.format(Date(it.mtime)) + "  " + it.name) }
            sum.oldest?.takeIf { it !== sum.newest }?.let { DlgKv("Oldest", STAMP.format(Date(it.mtime)) + "  " + it.name) }
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Close", fill = false, onClick = onDismiss)
        }
    }
}

@Composable
private fun SmallAction(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 3.dp),
    )
}

/** `https://youtube.com/watch?v=x` -> `youtube.com`, which is what "find others" means. */
private fun hostOf(url: String): String =
    runCatching { java.net.URI(url).host ?: url }.getOrDefault(url).removePrefix("www.")

private val STAMP = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

/**
 * Name it, say where it goes, pick a container, compress.
 *
 * The extension sits in the name's own box, past a seam, and can be typed over, because plenty
 * of formats in the world are an ordinary archive under a name of their own - `.mcaddon`, `.cbz`,
 * `.epub`. It follows the format while it still holds a default, so switching to Tar.gz with a
 * pre-filled `.zip` in it moves to `.tar.gz`; once it holds something typed, it is left alone.
 * See `ArchiveNaming`.
 *
 * Saves to is always shown. Opened in a folder, the folder is on screen; opened from a gallery
 * or New files, nothing said where the archive would land. Change closes this for Filet's folder
 * pick and opens it again with everything typed kept: the form is a [CompressDraft] carried by
 * [Dialog.Compress], not this composable's own memory.
 *
 * The formats are a grid of cards rather than rows: six rows with a sentence each pushed the
 * options that depend on the choice off the screen, so the choice and its consequences were never
 * seen together. The words and order are [CompressForm]'s, which is tested.
 */
@Composable
private fun CompressDialog(vm: BrowserViewModel, draft: CompressDraft?) {
    val colors = Filet.colors
    val formats = remember { CompressForm.ordered(vm.archiveFormats) }
    var form by remember(draft) {
        mutableStateOf(draft ?: CompressDraft.start(Archives.baseName(vm.suggestedArchiveName()), formats.first()))
    }
    // The suggested name opens selected, so typing replaces it; back from a pick, the cursor waits
    // at the end of what was typed.
    var name by remember(draft) {
        val text = form.name
        mutableStateOf(TextFieldValue(text, if (form.fresh) TextRange(0, text.length) else TextRange(text.length)))
    }
    val format = formats.firstOrNull { it.id == form.formatId } ?: formats.first()
    // Everything the window offers comes from here rather than from a `when` over format ids.
    val capability = remember(format) { ArchiveCapabilities.of(format) }
    val totalBytes = remember { vm.selectionBytes() }
    val splitProblem = remember(capability, form.split.bytes, totalBytes) {
        form.split.bytes?.let { ArchiveCapabilities.splitProblem(capability, it, totalBytes) }
    }
    // Measured once. Re-walking the selection on every keystroke in the name field would make
    // a dialog that stutters, and the selection cannot change while the dialog is up.
    val sizes = remember { vm.selectionSizes() }
    val estimate = remember(format, form.strength, sizes) { CompressEstimate.of(sizes, format, form.strength) }
    val invalid = name.text.contains('/') || name.text.trim() == "." || name.text.trim() == ".."
    val mismatch = remember(form.suffix, format) { ArchiveNaming.mismatchNote(form.suffix, format) }
    val place = remember(draft) { vm.compressPlace() }
    // Asked again when Change brings the dialogue back with another folder.
    val keepWhy = remember(draft) { vm.compressDeleteBlock() }

    val elevated = dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(draft) { listOfNotNull(vm.compressDestination()?.child("new")) }) ||
        dev.niccc2007.filet.elevated.throughElevated(vm.vfs, remember(draft) { vm.compressItems().map { it.path } }, reading = true)
    Dlg(onDismiss = vm::dismissDialog, dismissOnScrim = false, elevated = elevated) {
        DlgHeader(
            FiletIcons.Zip,
            "Compress",
            sub = "${sizes.size} item${if (sizes.size == 1) "" else "s"}  ·  " +
                humanSize(totalBytes),
            onClose = vm::dismissDialog,
        )
        DlgBody {
            DlgField(
                label = "Name",
                value = name,
                onValue = { name = it; form = form.copy(name = it.text) },
                suffix = form.suffix,
                onSuffix = { form = form.copy(suffix = ArchiveNaming.cleanSuffix(it)) },
                error = if (invalid) "A name cannot contain a slash." else null,
                tight = mismatch != null,
            )
            if (mismatch != null) {
                // Said, not prevented. Writing a 7z under another name is the feature; doing it
                // by accident is the mistake, and the two look identical here.
                DlgCaption(mismatch)
                Spacer(Modifier.height(13.dp))
            }
            DlgPlace("Saves to", place) { vm.changeCompressPlace(form.copy(name = name.text, fresh = false)) }
            DlgChoiceGrid(
                label = "Format",
                options = formats.map { DlgChoice(CompressForm.cardName(it), it.suffix, CompressForm.cardNote(it)) },
                selected = formats.indexOf(format),
            ) { i -> form = form.withFormat(formats[i], formats) }
            DlgSection("Options")
            ArchiveOptionsSection(
                capability = capability,
                strength = form.strength,
                onStrength = { form = form.copy(strength = it) },
                password = form.password,
                onPassword = { form = form.copy(password = it) },
                encryption = form.encryption,
                onEncryption = { form = form.copy(encryption = it) },
                split = form.split,
                onSplit = { form = form.copy(split = it) },
                splitProblem = splitProblem,
            )
            DlgTick(
                on = form.deleteOriginals && keepWhy == null,
                label = "Delete original files after compression",
                sub = keepWhy ?: "Only once the archive reads back whole. They go to the bin.",
                enabled = keepWhy == null,
            ) { form = form.copy(deleteOriginals = !form.deleteOriginals) }
            EstimateLine(estimate)
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = vm::dismissDialog)
            DlgBtn(
                "Compress",
                kind = BtnKind.PRIMARY,
                // A part size that cannot work is refused HERE, before a byte is written - the
                // alternative is finding out at part 100 of a 4 GB archive.
                enabled = name.text.isNotBlank() && !invalid && splitProblem == null,
            ) {
                vm.dismissDialog()
                val password = form.password
                vm.compressSelection(
                    name.text.trim(),
                    format,
                    form.suffix,
                    ArchiveOptions(
                        strength = form.strength,
                        password = password.takeIf { it.isNotEmpty() }?.toCharArray(),
                        encryption = form.encryption ?: capability.password.default.takeIf { password.isNotEmpty() },
                        splitBytes = form.split.bytes,
                    ),
                    deleteOriginals = form.deleteOriginals && keepWhy == null,
                )
            }
        }
    }
}

/**
 * What the archive will probably weigh: the range in words, a bar of it against what goes in,
 * and "already compressed" when most of it is media that will not shrink.
 *
 * A range and "About" on purpose. A single confident number is the version of this feature that
 * is wrong in public: compression depends on the bytes, not the format, and the one case where the
 * answer is certain - already-compressed media, which does not shrink - is the case where somebody
 * is about to spend ten minutes finding that out the slow way. A folder that was never measured
 * makes it "At least", with no bar, since a bar against part of the input would look known.
 *
 * The words and the bar come from [CompressForm] over [CompressEstimate], both tested; nothing is
 * computed here. The estimate's `mostlyIncompressible` and `partial` are read there.
 */
@Composable
private fun EstimateLine(estimate: SizeEstimate) {
    if (estimate.empty) return
    val colors = Filet.colors
    val bar = CompressForm.estimateBar(estimate)
    val note = CompressForm.estimateNote(estimate)
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(CompressForm.estimateWords(estimate), fontSize = 11.sp, color = colors.fg3)
        if (bar != null) {
            Box(
                Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.sunken),
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(bar).background(colors.accent.copy(alpha = 0.7f)))
            }
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (note != null) Text(note, fontSize = 11.sp, color = colors.fg3)
    }
}
