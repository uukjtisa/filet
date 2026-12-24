package dev.niccc2007.filet.hive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgKv
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.provider.net.NetConnection

/** Another Filet's files here: the lists they are shown in, and the copy of their names that is kept. */
@Composable
fun HiveSheet(vm: BrowserViewModel, c: NetConnection, onDismiss: () -> Unit) {
    val hive = vm.hive
    val chosen by hive.prefs.all.collectAsState()
    val copies by hive.copies.collectAsState()
    val gone by vm.standing.gone.collectAsState()
    val whenOff by vm.prefs.showGoneFiles.collectAsState()
    val lists = chosen[c.id]?.lists ?: HivePrefs.DEFAULT
    val copy = copies[c.id]
    val here = HiveHub.rootOf(c) !in gone
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Wifi,
            title = HiveHub.nameOf(c),
            sub = if (here) "On this network" else "Can't be reached now",
            onClose = onDismiss,
        )
        DlgBody {
            DlgSection("Show its files in")
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ListCell(HiveList.NEW, HiveList.NEW in lists, Modifier.fillMaxWidth()) { hive.prefs.toggle(c.id, HiveList.NEW) }
                HiveList.entries.drop(1).chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (l in row) ListCell(l, l in lists, Modifier.weight(1f)) { hive.prefs.toggle(c.id, l) }
                    }
                }
            }
            DlgSection("When it is off")
            // The switch Settings has, for every drive: a device of its own mind would be one more thing to remember.
            DlgTick(on = whenOff, label = "Show files of drives that are off") { vm.prefs.setShowGoneFiles(!whenOff) }
            DlgSection("Saved copy", busy = copy?.busy == true)
            DlgKv("File names", copy?.let { "%,d".format(it.files) } ?: "None")
            if (copy != null) {
                DlgKv("Size", dev.niccc2007.filet.browser.humanSize(copy.bytes))
                DlgKv("Refreshed", dev.niccc2007.filet.browser.ago(copy.at))
            }
        }
        DlgFooter {
            DlgBtn("Delete copy", kind = BtnKind.DANGER, enabled = copy != null) { hive.delete(c.id) }
            DlgBtn("Refresh now", kind = BtnKind.PRIMARY, enabled = copy?.busy != true) {
                hive.refresh(c.id) { out ->
                    when (out) {
                        HiveHub.Outcome.DONE -> Unit
                        HiveHub.Outcome.AWAY -> vm.toast("${HiveHub.nameOf(c)} can't be reached")
                        HiveHub.Outcome.NONE -> vm.toast("${HiveHub.nameOf(c)} has no list to give. Update Filet there.")
                    }
                }
            }
        }
    }
}

/** One list, on or off. */
@Composable
private fun ListCell(list: HiveList, on: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(8.dp)
    val ink = if (on) colors.accent else colors.fg2
    Row(
        modifier.heightIn(min = 40.dp).clip(shape)
            .background(if (on) colors.sel else colors.sunken)
            .border(1.dp, if (on) colors.accent else MaterialTheme.colorScheme.outline, shape)
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(list.category?.icon ?: FiletIcons.Download, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(list.label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = ink, maxLines = 1)
    }
}
