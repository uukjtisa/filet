package dev.niccc2007.filet.apk.manifest

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.dialogs.DlgSegments

/**
 * Code | Form, in a row of its own under a viewer's bar: the APK manifest editor and a workspace's
 * AndroidManifest.xml in the code editor. Code is on the left in both, Form on the right, and the
 * bar above it is never changed by it.
 */
@Composable
internal fun CodeFormSwitch(form: Boolean, onPick: (form: Boolean) -> Unit) {
    DlgSegments(
        listOf("Code", "Form"),
        if (form) 1 else 0,
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) { i -> if ((i == 1) != form) onPick(i == 1) }
}
