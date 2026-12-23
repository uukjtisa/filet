package dev.niccc2007.filet.apk.manifest

import androidx.compose.runtime.Composable
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader

/**
 * Switching Code and Form on a workspace's AndroidManifest.xml with edits not saved: the other
 * editor reads the file, so the edits are saved into it first, or dropped. With nothing unsaved the
 * switch just happens and this isn't asked.
 *
 * @param toForm the switch is from Code to Form.
 * @param changes how many changes the form holds, when switching from it.
 */
@Composable
internal fun SwitchAsk(toForm: Boolean, changes: Int, onCancel: () -> Unit, onDrop: () -> Unit, onSave: () -> Unit) {
    Dlg(onDismiss = onCancel) {
        DlgHeader(
            FiletIcons.Code,
            if (toForm) "Save the code first?" else "Save the form first?",
            sub = if (toForm) {
                "Your edits to AndroidManifest.xml aren't saved yet. The form reads the saved file."
            } else {
                (if (changes == 1) "1 change" else "$changes changes") + " in the form aren't in AndroidManifest.xml yet."
            },
            onClose = onCancel,
        )
        DlgFooter {
            // chicken button
            DlgBtn("Cancel", onClick = onCancel)
            DlgBtn("Don't save", kind = BtnKind.DANGER, onClick = onDrop)
            DlgBtn(if (toForm) "Save and open form" else "Save and open code", kind = BtnKind.PRIMARY, onClick = onSave)
        }
    }
}
