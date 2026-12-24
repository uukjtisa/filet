package dev.niccc2007.filet.handlers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SelectionAction
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator

/**
 * An editor's Save: one button, and a menu of where the edit goes - over the file, or into a new
 * one chosen with Filet's picker. One menu for the picture editor, the hex editor and the text
 * editor, so the saves cannot drift into several shapes.
 *
 * What one tap does is [editor]'s When saving ([SaveWay], [SavePlan]): the menu (Ask, the
 * default), Replace at once, or Save as new at once. The menu carries Remember my choice, which
 * sets this editor's way to the row picked with it ticked. Ticking it leaves the menu open.
 *
 * @param editor whose choice is remembered, or null where it is asked every time: the menu then has no
 *   Remember my choice, since nothing would show it or take it back.
 * @param quiet drawn dim while there is nothing new to write, still pressed for Save as new.
 * @param replaceDetail what replacing would do, or null where it is not offered: a folder that
 *   cannot be written to, a format Android cannot write back, or nothing changed. A new file can
 *   still be saved anywhere else, so the menu always opens. A remembered Replace that cannot
 *   replace opens this menu too ([SavePlan]).
 */
@Composable
internal fun SaveChoice(
    vm: BrowserViewModel,
    editor: SaveEditor?,
    label: String,
    enabled: Boolean,
    replaceDetail: String?,
    newDetail: String,
    onReplace: () -> Unit,
    onNew: () -> Unit,
    quiet: Boolean = false,
    replaceLabel: String = "Replace original",
    newLabel: String = "Save as new",
) {
    val way = if (editor == null) SaveWay.ASK else vm.prefs.saveWay(editor).collectAsState().value
    var open by remember { mutableStateOf(false) }
    var keep by remember { mutableStateOf(false) }
    fun picked(w: SaveWay, act: () -> Unit) {
        open = false
        if (keep && editor != null) {
            vm.prefs.setSaveWay(editor, w)
            vm.toast(SavePlan.rememberedWord(editor, w) + " · More › When saving")
        }
        act()
    }
    Box {
        ViewerAction(FiletIcons.Save, label, enabled = enabled, quiet = quiet) {
            // save over it, save beside it, or bother them
            when (SavePlan.of(way, canReplace = replaceDetail != null)) {
                SavePlan.Step.MENU -> {
                    keep = false
                    open = true
                }
                SavePlan.Step.REPLACE -> onReplace()
                SavePlan.Step.NEW -> onNew()
            }
        }
        PopMenu(expanded = open, onDismiss = { open = false }, below = 44.dp) {
            if (replaceDetail != null) {
                PopRow(FiletIcons.Save, replaceLabel, detail = replaceDetail) { picked(SaveWay.REPLACE, onReplace) }
            }
            PopRow(FiletIcons.Copy, newLabel, detail = newDetail) { picked(SaveWay.NEW, onNew) }
            if (editor != null) {
                PopSeparator()
                // A switch, so it stays open when ticked; the next row picked is what it remembers.
                PopRow(null, "Remember my choice", checked = keep) { keep = !keep }
            }
        }
    }
}

/**
 * The editor's When saving, as a row of its More panel ("When saving  Ask ›") opening the three
 * ways beside it, the chosen one ticked. A pick keeps the panel open and moves the tick.
 */
@Composable
internal fun ColumnScope.SaveWayRow(vm: BrowserViewModel, editor: SaveEditor, close: () -> Unit) {
    val way by vm.prefs.saveWay(editor).collectAsState()
    val row = SelectionAction(
        id = "saveway:" + editor.key,
        label = "When saving",
        icon = FiletIcons.Save,
        detail = null,
        children = SaveWay.entries.map { w ->
            SelectionAction(
                id = "saveway:" + editor.key + ":" + w.name,
                label = w.label,
                icon = when (w) {
                    SaveWay.ASK -> FiletIcons.Info
                    SaveWay.REPLACE -> FiletIcons.Save
                    SaveWay.NEW -> FiletIcons.Copy
                },
                checked = w == way,
                run = { vm.prefs.setSaveWay(editor, w) },
            )
        },
        run = {},
    )
    PanelChoiceEntry(row, value = way.short, close = close, say = vm::toast)
}
