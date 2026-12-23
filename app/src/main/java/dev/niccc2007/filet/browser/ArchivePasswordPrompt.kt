package dev.niccc2007.filet.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.niccc2007.filet.ops.ArchiveKeyring
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgWarn

/**
 * An encrypted archive's password, asked for by [ArchiveKeyring] the first time a file in it is
 * opened, extracted, copied out or changed (FILET-STANDARD §2, "A password asked for").
 *
 * Drawn with the app's other dialogues, above every screen, so a viewer opening a file can ask
 * too. A wrong password comes back here saying so, with the field emptied. Typed input lives in
 * this dialogue, so a stray tap on the scrim does not throw it away.
 */
@Composable
fun ArchivePasswordPrompt() {
    // if you leave, you leave
    DisposableEffect(Unit) {
        ArchiveKeyring.attach()
        onDispose { ArchiveKeyring.detach() }
    }
    val ask by ArchiveKeyring.ask.collectAsState()
    val q = ask ?: return
    var entry by remember(q) { mutableStateOf("") }
    val cancel = { ArchiveKeyring.answer(null) }
    Dlg(onDismiss = cancel, dismissOnScrim = false) {
        DlgHeader(FiletIcons.Lock, "Password needed", sub = q.archiveName, onClose = cancel)
        DlgBody {
            if (q.wrong) DlgWarn("That password did not open it.", bad = true)
            DlgField("Password", entry, { entry = it }, password = true, reveal = true)
            DlgCaption("${q.archiveName} is encrypted. Its password is needed ${q.reason}. Filet keeps it until you leave the archive.")
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", onClick = cancel)
            DlgBtn("Unlock", kind = BtnKind.PRIMARY, enabled = entry.isNotEmpty()) {
                ArchiveKeyring.answer(entry.toCharArray())
                entry = ""
            }
        }
    }
}
