package dev.niccc2007.filet.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.data.Kept
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.DlgWarn
import dev.niccc2007.filet.ui.theme.Filet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The last readout, kept outside the card so a scrolled-away row comes back with the same numbers. */
private object RememberedReadout {
    @Volatile var kept: Map<Remembered, Kept> = emptyMap()
}

@Composable
fun RememberedRows() {
    val colors = Filet.colors
    val context = LocalContext.current
    val graph = remember { FiletApp.graphOf(context.applicationContext) }
    var tick by remember { mutableIntStateOf(0) }
    val kept by produceState(RememberedReadout.kept, tick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                mapOf(Remembered.PLAYER to graph.parts.kept(), Remembered.MARKS to graph.marks.kept())
            }.getOrDefault(RememberedReadout.kept)
        }
        RememberedReadout.kept = value
    }
    var asking by remember { mutableStateOf<Remembered?>(null) }

    for (what in Remembered.entries) {
        val k = kept[what] ?: continue
        if (!RememberedWords.shown(k)) continue
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(what.title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Text(
                RememberedWords.line(k, humanSize(k.bytes)),
                fontSize = 12.sp,
                fontFamily = null,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                color = colors.fg2,
            )
            Spacer(Modifier.width(10.dp))
            SmallButton("Clear") { asking = what }
        }
    }

    asking?.let { what ->
        val k = kept[what] ?: Kept(0, 0)
        Dlg(onDismiss = { asking = null }) {
            DlgHeader(
                FiletIcons.Delete, what.askTitle,
                sub = RememberedWords.line(k, humanSize(k.bytes)) + ".",
                tone = DlgTone.BAD,
            )
            DlgBody {
                DlgWarn(what.loses, bad = true)
                DlgCaption(what.kept)
            }
            DlgFooter {
                DlgBtn("Cancel") { asking = null }
                DlgBtn("Clear", kind = BtnKind.DANGER) {
                    when (what) {
                        Remembered.PLAYER -> graph.parts.clear()
                        Remembered.MARKS -> graph.marks.clear()
                    }
                    asking = null
                    tick++
                }
            }
        }
    }
}
