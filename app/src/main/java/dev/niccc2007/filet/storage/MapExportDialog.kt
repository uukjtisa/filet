package dev.niccc2007.filet.storage

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgChoice
import dev.niccc2007.filet.ui.dialogs.DlgChoiceGrid
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgGroup
import dev.niccc2007.filet.ui.dialogs.DlgGroupRow
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgRowAction
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgTickBox
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Export the map (K1): the rows the map shows, as CSV, a text tree or JSON, saved to a folder or
 * handed to another app. It follows Compress's dialogue: the formats as cards, the choices under
 * them, where it is saved with Change, and what it will weigh.
 *
 * Decision: the text is written here, before Save, and its size is the size of that text. The
 * mock's "about 40–60 KB" is a range because a mock cannot know; this can, from the map already
 * read, so the line says the measured size, and Save and Share hand over the same text the line
 * measured. A range here would be a guess about a number on screen a moment later.
 *
 * Rows come from the files [query] matches, a page at a time ([MapExport.tally]): "as shown,
 * filters included". The tally for 3 levels is made at once and gives "This folder" and the row
 * count for "Every folder"; the whole drive's files are kept only when Every folder is picked.
 *
 * @param query the map's folder and the filter in force.
 * @param root what the paths start with: the drive's name and the folder's path below it,
 *   "Internal storage/DCIM".
 * @param hereName the folder's name when it is not the drive's top, for the file's name.
 * @param draft the form as it was before Change went to pick a folder; null opens it fresh.
 * @param place the folder it saves to, in words: "Download › Filet exports".
 * @param onChangePlace Change: the host keeps [ExportDraft] and opens the dialogue again with it.
 * @param onSave Save, with the file's name and its text; the host writes it and closes this.
 * @param onShare Share, with the same; the host hands it to another app and closes this.
 */
@Composable
fun MapExportDialog(
    files: MapFiles,
    query: FileQuery,
    driveName: String,
    root: String,
    hereName: String?,
    draft: ExportDraft?,
    place: String,
    onChangePlace: (ExportDraft) -> Unit,
    onSave: (fileName: String, text: String) -> Unit,
    onShare: (text: String, fileName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Filet.colors
    val now = remember { System.currentTimeMillis() }
    var form by remember(draft) { mutableStateOf(draft ?: ExportDraft()) }
    var tally3 by remember(query) { mutableStateOf<ExportTally?>(null) }
    var tallyAll by remember(query) { mutableStateOf<ExportTally?>(null) }
    var three by remember(query) { mutableStateOf<List<ExportRow>>(emptyList()) }
    // The text and its size in bytes; null while it is being written.
    var out by remember { mutableStateOf<Pair<String, Long>?>(null) }

    LaunchedEffect(query) {
        val t = withContext(Dispatchers.IO) { MapExport.tally(files, query, ExportDepth.THREE.levels) }
        three = withContext(Dispatchers.Default) { t.rows(ExportDepth.THREE.levels) }
        tally3 = t
    }
    LaunchedEffect(query, form.depth) {
        if (form.depth == ExportDepth.ALL && tallyAll == null) {
            tallyAll = withContext(Dispatchers.IO) { MapExport.tally(files, query, ExportDepth.ALL.levels) }
        }
    }
    LaunchedEffect(tally3, tallyAll, form) {
        out = null
        val t = (if (form.depth == ExportDepth.ALL) tallyAll else tally3) ?: return@LaunchedEffect
        out = withContext(Dispatchers.Default) {
            val rows = if (form.depth == ExportDepth.THREE) three else t.rows(form.depth.levels)
            val text = MapExport.write(rows, form.format, form.columns, root)
            text to MapExport.utf8Size(text)
        }
    }

    val fileName = MapExport.fileName(driveName, hereName, form.format, now)
    val total = three.firstOrNull()?.bytes
    val sub = buildString {
        append(hereName ?: driveName)
        if (total != null) append(" · ").append(humanSize(total))
        append(if (query.everything) " · as shown." else " · as shown, filters included.")
    }

    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Share, "Export the map", sub = sub, onClose = onDismiss)
        DlgBody {
            DlgSection("Format")
            DlgChoiceGrid(
                label = "",
                options = ExportFormat.entries.map { DlgChoice(it.label, note = ".${it.ext} · ${it.note}") },
                selected = ExportFormat.entries.indexOf(form.format),
            ) { form = form.copy(format = ExportFormat.entries[it]) }

            DlgSection("How deep")
            DlgSegments(ExportDepth.entries.map { it.label }, ExportDepth.entries.indexOf(form.depth)) {
                form = form.copy(depth = ExportDepth.entries[it])
            }
            DlgCaption(
                if (tally3 == null && form.depth != ExportDepth.HERE) "Counting the rows…"
                else MapExport.depthCaption(form.depth, three, tally3?.everyRow ?: 0),
            )

            val allOn = form.columns.size == ExportColumn.entries.size
            DlgSection(
                "Columns",
                action = if (allOn) "all" else "All",
                onAction = if (allOn) null else ({ form = form.copy(columns = ExportColumn.entries.toSet()) }),
            )
            val example = MapExport.examplePath(three, root)
            DlgGroup(ExportColumn.entries) { c ->
                val on = c in form.columns
                DlgGroupRow(
                    title = c.label,
                    end = (if (c == ExportColumn.PATH) example else c.note).ifEmpty { null },
                    lead = { DlgTickBox(on) },
                    onClick = { form = form.copy(columns = if (on) form.columns - c else form.columns + c) },
                )
            }

            DlgSection("Save in")
            DlgGroup(listOf(place)) { p ->
                DlgGroupRow(
                    title = p,
                    sub = "$fileName · " + (out?.let { humanSize(it.second) } ?: "measuring…"),
                    lead = { Icon(FiletIcons.Folder, null, tint = colors.accent, modifier = Modifier.size(16.dp)) },
                    endAction = DlgRowAction("Change") { onChangePlace(form) },
                )
            }
        }
        DlgFooter {
            val ready = out
            DlgBtn("Share", enabled = ready != null) { ready?.let { onShare(it.first, fileName) } }
            DlgBtn("Save", kind = BtnKind.PRIMARY, enabled = ready != null) { ready?.let { onSave(fileName, it.first) } }
        }
    }
}
