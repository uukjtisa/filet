package dev.niccc2007.filet.pick

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.theme.Filet

/** Asked each time Filet is made the picker: what its picker lacks, and what to do before Filet goes. */
@Composable
fun ReplacePickerDialog(onDismiss: () -> Unit, onReplace: () -> Unit) {
    Dlg(onDismiss = onDismiss, elevated = true) {
        DlgHeader(
            FiletIcons.FolderOpen,
            "Replace Android's file picker?",
            sub = "Filet opens when an app asks for a file, a folder or a place to save.",
            onClose = onDismiss,
        )
        DlgBody {
            Point("Drive, Termux and other apps' places aren't in Filet's picker. Folders you already added to Filet stay.")
            Point("Turn this off before you uninstall Filet, or the phone is left without a picker.")
            Point("If Android asks which app to use, choose Filet, then Always.")
        }
        DlgFooter {
            DlgSpacer()
            DlgBtn("Cancel", fill = false, onClick = onDismiss)
            DlgBtn("Replace it", BtnKind.PRIMARY, fill = false, onClick = onReplace)
        }
    }
}

@Composable
private fun Point(text: String) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Box(Modifier.padding(top = 6.dp, end = 10.dp).size(5.dp).clip(CircleShape).background(colors.fg3))
        Text(text, fontSize = 12.sp, lineHeight = 17.sp, color = colors.fg2, modifier = Modifier.weight(1f))
    }
}
