package dev.niccc2007.filet.perms

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.nearby.BootMark
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader

/**
 * The one way to ask for starting after a restart, for every door that offers it: Settings'
 * permissions, the introduction slides, Settings > Network and Network check. The permission
 * asker's [Perms.Way.MAKER] goes through here too.
 *
 * The returned action opens the maker's own page at once when this phone has one. When it
 * doesn't (an unknown version, or a maker with no list), it shows the steps instead, with a
 * button to Filet's app settings, so the action always leads somewhere.
 *
 * The page is opened for a result so that [onDone] runs when it is closed: the introduction
 * slides' "Grant all" waits on that to move to the next entry. Opening it also marks this boot
 * as asked ([BootMark.noteAsked]); whether it was really allowed can only be read after the next
 * restart.
 */
@Composable
fun rememberAutoStartAsk(onDone: () -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val maker = remember { AutoStart.here() }
    val finished by rememberUpdatedState(onDone)
    var steps by remember { mutableStateOf(false) }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { finished() }
    if (steps && maker != null) {
        AutoStartSteps(maker) {
            steps = false
            finished()
        }
    }
    return ask@{
        if (maker == null) {
            finished()
            return@ask
        }
        BootMark.noteAsked(context)
        val intent = AutoStart.pageOn(context, maker)
        // Some versions list a page they then refuse to open for another app.
        val opened = intent != null && try {
            page.launch(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!opened) steps = true
    }
}

/**
 * Whether the start after a restart is working, re-read each time Filet comes back to the front
 * (the maker's page is the only place it changes, and leaving for it pauses Filet). See
 * PermissionWatch for why a resume read is enough.
 */
@Composable
fun rememberBootState(): BootMark.State {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    // did we start after the reboot or not
    fun read(): BootMark.State = runCatching {
        BootMark.state(context, dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext).prefs)
    }.getOrDefault(BootMark.State.UNKNOWN)
    var state by remember { mutableStateOf(read()) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state = read()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return state
}

/** [maker]'s steps, with Filet's app settings one tap away. */
@Composable
fun AutoStartSteps(maker: AutoStart.Maker, onDismiss: () -> Unit) {
    val context = LocalContext.current
    Dlg(onDismiss = onDismiss) {
        DlgHeader(FiletIcons.Refresh, "Starting after a restart", sub = maker.label, onClose = onDismiss)
        DlgBody {
            maker.steps.forEachIndexed { i, step ->
                Text("${i + 1}. $step", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, lineHeight = 18.sp)
                Spacer(Modifier.height(6.dp))
            }
            DlgCaption("Names differ a little between versions of ${maker.label}'s software.")
        }
        DlgFooter {
            DlgBtn("Close") { onDismiss() }
            DlgBtn("Open Filet's settings", BtnKind.PRIMARY) {
                AutoStart.open(context, maker)
                onDismiss()
            }
        }
    }
}
