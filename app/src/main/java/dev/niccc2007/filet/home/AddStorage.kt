package dev.niccc2007.filet.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.remotes.ConnectionDialog
import dev.niccc2007.filet.remotes.RemoteKind
import dev.niccc2007.filet.remotes.RemoteKinds
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.provider.net.NetConnection

/**
 * What can be added to Home as a storage card by hand (hub 6a2003dd41690a06). One list, so the
 * next kind - a virtual drive, a partition - is one more entry and one more branch below, not a
 * second way in. Each reuses the flow that already makes that kind of volume: a saved remote is
 * a drive in every file tab and a card once it answers; a granted folder is a volume as it is.
 */
enum class StorageAdd(val title: String, val detail: String) {
    NETWORK("Network drive", "A PC, a NAS or another phone: SMB, WebDAV, FTP or SFTP."),
    FOLDER("A folder or USB drive", "Through Android's folder picker."),
}

/** Add storage: what can become a card, then that kind's own form. */
@Composable
fun AddStorageSheet(vm: BrowserViewModel, onDismiss: () -> Unit) {
    var connecting by remember { mutableStateOf<NetConnection?>(null) }
    connecting?.let { c ->
        // A blank connection opens on the "what are you connecting to" chooser, as Remotes' Add does.
        ConnectionDialog(
            vm = vm,
            initial = c,
            isNew = true,
            onDismiss = onDismiss,
            onDelete = onDismiss,
            onSave = { vm.saveConnection(it); onDismiss() },
        )
        return
    }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Storage, "Add storage", sub = "Each becomes a card here, and a drive in every file tab.", onClose = onDismiss)
        DlgBody {
            // a card, a drive or somebody's nas
            for (kind in StorageAdd.entries) when (kind) {
                StorageAdd.NETWORK -> DlgPick(FiletIcons.Wifi, kind.title, detail = kind.detail) {
                    connecting = RemoteKinds.blank(RemoteKind.WINDOWS_PC, vm.connections.newId())
                }
                StorageAdd.FOLDER -> DlgPick(FiletIcons.Folder, kind.title, detail = kind.detail) {
                    onDismiss()
                    vm.requestFolderGrant()
                }
            }
        }
    }
}

/** While Home is being arranged: the way to add a card, dashed like a drive put away is. */
@Composable
fun AddStorageTile(onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 15.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .drawBehind {
                val w = 1.5.dp.toPx()
                drawRoundRect(
                    colors.fg3,
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(14.dp.toPx() - w / 2),
                    style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FiletIcons.Plus, null, tint = colors.accent, modifier = Modifier.size(16.dp).padding(end = 0.dp))
        Text("  Add storage", fontSize = 13.sp, color = colors.accent)
    }
}
