package dev.niccc2007.filet.locker

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A tap on a Locker backup (`.filetlocker`). It is a zip underneath, and opened as one it shows
 * only numbered sealed parts, which is where "a file that sits on disk and can't be looked at"
 * came from (hub 6a05f1fc116b8019). A tap offers Look inside instead, and says how backups work.
 */
object LockerBackupTap {
    /** The backup tapped, until its sheet is put away. */
    val tapped = MutableStateFlow<VPath?>(null)

    /** Whether a tap on [node] is a backup's to answer. */
    fun claims(node: VNode): Boolean = !node.isDir && node.name.endsWith("." + LockerBackup.EXT, ignoreCase = true)
}

/** Over the screen while a backup tap is answered: Look inside, or how backups work. */
@Composable
fun LockerBackupSheet(vm: BrowserViewModel) {
    val path by LockerBackupTap.tapped.collectAsState()
    val at = path ?: return
    val close = { LockerBackupTap.tapped.value = null }
    var how by remember(at) { mutableStateOf(false) }
    val colors = Filet.colors
    Dlg(onDismiss = close) {
        DlgHeader(FiletIcons.Lock, "Locker backup", sub = at.name, onClose = close)
        DlgBody {
            DlgPick(FiletIcons.Open, "Look inside", detail = "Read only, with the backup's own password.") {
                close()
                LockerBackupPick.file.value = at
            }
            DlgPick(FiletIcons.Info, "How backups work", selected = how) { how = !how }
            if (how) {
                Column(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp)) {
                    for (line in HOW) {
                        Text(line, fontSize = 12.sp, color = colors.fg2, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
            }
        }
    }
}

/** The explainer: three short paragraphs. */
private val HOW = listOf(
    "A backup holds every file in your Locker, sealed with the password it was saved with.",
    "Look inside opens it where it is. Nothing in it changes, and nothing is copied until you ask.",
    "From inside, Copy to Locker or Import all brings files into your Locker, sealed with its own password.",
)
