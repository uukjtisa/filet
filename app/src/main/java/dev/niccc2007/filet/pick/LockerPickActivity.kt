package dev.niccc2007.filet.pick

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.niccc2007.filet.FiletApp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.locker.HoldMode
import dev.niccc2007.filet.locker.ProvideLocker
import dev.niccc2007.filet.locker.UnlockFields
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.theme.FiletTheme

/**
 * The Locker's password card, drawn over Android's file picker when its row for the Locker is
 * opened while it is locked. See [FiletDocuments].
 *
 * Once open it is kept open for [PICK_MS] wherever the phone goes, the way Keep unlocked
 * everywhere does, with that notice and its Lock now. The Locker would otherwise lock as this card
 * closes, since Filet has left the screen, and the picker would be back at a locked one. A longer
 * hold already running is left as it is.
 */
class LockerPickActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val graph = FiletApp.graphOf(this)
        val vault = graph.lockers.of(intent?.getStringExtra(EXTRA_LOCKER))
        if (vault == null || !vault.made) {
            Toast.makeText(applicationContext, "That Locker is gone", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        // A password is typed here, whatever the Locker's own rule for screenshots of its files.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            FiletTheme(theme = graph.prefs.theme.value, accent = graph.prefs.accent.value) {
                val vm: BrowserViewModel = viewModel(factory = factoryFor(graph))
                vm.ownTabs = true
                val open by vault.open.collectAsState()
                LaunchedEffect(open) {
                    if (!open) return@LaunchedEffect
                    if (vault.hold.value?.mode != HoldMode.EVERYWHERE) vault.keepUnlocked(HoldMode.EVERYWHERE, PICK_MS)
                    setResult(RESULT_OK)
                    finish()
                }
                ProvideLocker(vault) {
                    Dlg(onDismiss = ::finish, dismissOnScrim = false) {
                        DlgHeader(
                            FiletIcons.Lock,
                            "Open ${graph.lockers.nameOf(vault.id)}",
                            sub = "It stays open for ${PICK_MS / 60_000} minutes, so you can pick from it.",
                            onClose = ::finish,
                        )
                        DlgBody { UnlockFields(vm, onCancel = ::finish) }
                    }
                }
            }
        }
    }

    private fun factoryFor(graph: dev.niccc2007.filet.FiletGraph) = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = BrowserViewModel(graph) as T
    }

    companion object {
        const val EXTRA_LOCKER = "dev.niccc2007.filet.pick.LOCKER"

        /** Long enough to find a file and for the app to read it, short enough to forget about. */
        const val PICK_MS = 5 * 60_000L
    }
}
