package dev.niccc2007.filet.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgGroup
import dev.niccc2007.filet.ui.dialogs.DlgGroupRow
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgRowAction
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgStatus
import dev.niccc2007.filet.ui.dialogs.StatusTone
import dev.niccc2007.filet.ui.theme.Filet

/**
 * Where space could come from (H1): the hints [MapHints.find] made, grouped by how safe they
 * are, each with Show these and, where it frees space, Add to basket.
 *
 * Decision: Show these does the showing. It applies the hint's filter to the map at once and
 * closes this; it never opens the Filter dialogue first with the hint's choices in it, which
 * would ask for a second "Show" to get what the first one said. A hint the filter cannot say
 * goes where it can be shown: copies to Duplicates, empty folders, which hold no files and so
 * cannot appear on a map of files, to their own list in here, and the bin to its own page.
 *
 * @param hints null while [MapHints.find] is still reading.
 * @param under the map's folder, for the empty folders' places.
 * @param onShow Show these for a hint with a filter: the host applies it to the map and closes this.
 * @param onDuplicates Show these for the copies: the host opens Duplicates in the pane.
 * @param onBin Show these for the bin, with its drive or Locker tops: the host opens that Bin page.
 * @param onAddToBasket the paths, files or folders, to put in the basket.
 */
@Composable
fun MapHintsDialog(
    hints: List<MapHint>?,
    under: String,
    onShow: (FileQuery) -> Unit,
    onDuplicates: () -> Unit,
    onBin: (List<String>) -> Unit,
    onAddToBasket: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Filet.colors
    // The empty folders' own list, when their Show these was pressed.
    var folders by remember { mutableStateOf<MapHint?>(null) }

    Dlg(onDismiss = onDismiss) {
        val open = folders
        if (open != null) {
            DlgHeader(FiletIcons.Bulb, open.title, sub = open.why, onClose = onDismiss)
            DlgBody {
                DlgSection(HintGroup.TIDY.label, action = open.countWords, dot = colors.fg3)
                DlgGroup(open.paths.take(MAX_FOLDERS)) { p ->
                    DlgGroupRow(title = MapHints.rel(p, under).ifEmpty { p.substringAfterLast('/') })
                }
                if (open.paths.size > MAX_FOLDERS) {
                    DlgCaption("And ${MapFilter.count(open.paths.size - MAX_FOLDERS)} more; Add to basket takes them all.")
                }
                DlgCaption("They hold nothing, so they free nothing: taking them only tidies the drive.")
            }
            DlgFooter {
                DlgBtn("Back") { folders = null }
                DlgBtn("Add to basket", kind = BtnKind.PRIMARY) { onAddToBasket(open.paths) }
            }
            return@Dlg
        }

        DlgHeader(
            FiletIcons.Bulb,
            "Where space could come from",
            sub = "From the map already read. Nothing is deleted here: each one shows its files first.",
            onClose = onDismiss,
        )
        DlgBody {
            when {
                hints == null -> DlgStatus(StatusTone.QUIET, "Reading the map for hints…")
                hints.isEmpty() -> DlgStatus(
                    StatusTone.QUIET,
                    "Nothing here matches a hint: no spare installers, copies, thumbnail caches, old videos, old downloads, empty folders or files in the bin.",
                )
            }
            for (group in HintGroup.entries) {
                val these = hints.orEmpty().filter { it.group == group }
                if (these.isEmpty()) continue
                DlgSection(
                    group.label,
                    action = if (group == HintGroup.TIDY) "frees nothing" else humanSize(MapHints.groupTotal(these, group)),
                    dot = when (group) {
                        HintGroup.SAFE -> colors.good
                        HintGroup.CHECK -> colors.warn
                        HintGroup.TIDY -> colors.fg3
                    },
                )
                DlgGroup(these) { h ->
                    val actions = buildList {
                        add(
                            DlgRowAction("Show these") {
                                when {
                                    h.kind == HintKind.COPIES -> onDuplicates()
                                    h.kind == HintKind.BIN -> onBin(h.binTops)
                                    h.kind == HintKind.EMPTY_FOLDERS -> folders = h
                                    h.query != null -> onShow(h.query)
                                }
                            },
                        )
                        if (h.basket) add(DlgRowAction("Add to basket") { onAddToBasket(h.paths) })
                    }
                    DlgGroupRow(
                        title = h.title,
                        sub = h.why,
                        end = if (h.frees) humanSize(h.bytes) else "·",
                        endSub = h.countWords,
                        actions = actions,
                    )
                }
            }
            DlgSection("Not counted")
            DlgStatus(
                StatusTone.QUIET,
                "Apps' own caches and data are closed to file managers since Android 11. Settings › Apps › Storage clears them, one app at a time.",
            )
        }
        DlgFooter {
            DlgBtn("Done", kind = BtnKind.PRIMARY, onClick = onDismiss)
        }
    }
}

/** The empty folders listed by name; past this, a line says how many more. */
private const val MAX_FOLDERS = 200
