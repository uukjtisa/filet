package dev.niccc2007.filet.locker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.vfs.VPath

/**
 * What a viewer shows for the file it has open, by the Locker that file is in.
 *
 * Bug identified here: the lock covered the panes and nothing else. A viewer is a layer over the
 * browser that never asked about the Locker, so a video open when Filet went to the background was
 * still on screen, on its last frame, after the Locker had locked behind it.
 */
enum class LockedView {
    /** Not a Locker's file, or its Locker is open. */
    CLEAR,

    /** The Locked screen, in place of the file. */
    LOCKED,

    /** Its Locker is no longer on this phone: erased, or a backup that was only looked inside. */
    GONE,
    ;

    companion object {
        /** @param there whether the Locker the file names is on this phone and set up. */
        fun of(private: Boolean, there: Boolean, open: Boolean): LockedView = when {
            !private || (there && open) -> CLEAR
            there -> LOCKED
            else -> GONE
        }
    }
}

/** [LockedView] for [path], redrawn as its Locker opens and locks. */
@Composable
fun rememberLockedView(vm: BrowserViewModel, path: VPath?): LockedView {
    val raw = path?.toString() ?: return LockedView.CLEAR
    if (!LockerPaths.isPrivate(raw)) return LockedView.CLEAR
    val vault = vm.lockers.ofRaw(raw) ?: return LockedView.GONE
    return key(vault) {
        val open by vault.open.collectAsState()
        // Moved by an erase, after which there is nothing left to unlock.
        val rev by vault.revision.collectAsState()
        val there = androidx.compose.runtime.remember(open, rev) { open || vault.health() != LockerVault.Health.NONE }
        LockedView.of(private = true, there = there, open = open)
    }
}

/** Set by the editor on screen while it holds changes its file does not. See `rememberLeaveGuardTo`. */
val LocalUnsaved = staticCompositionLocalOf<MutableState<Boolean>?> { null }

/** The Locked screen over a viewer, with the way back out of it. Never names the file. */
@Composable
fun LockedOver(vm: BrowserViewModel, path: VPath, onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(
                WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal),
            )
            .imePadding(),
    ) {
        androidx.compose.foundation.layout.Box(Modifier.padding(start = 4.dp, top = 4.dp)) {
            ViewerAction(FiletIcons.Back, "Close", onClick = onBack)
        }
        ProvideLocker(vm.lockers.ofRaw(path.toString())) { LockerGate(vm) }
    }
}

/** Asked before Back drops a locked file with unsaved changes in it. Never names the file. */
@Composable
fun LockedLeaveAsk(onStay: () -> Unit, onLeave: () -> Unit) {
    Dlg(onDismiss = onStay) {
        DlgHeader(FiletIcons.Lock, "Leave without your changes?", sub = "They are not saved. Unlock to save them.", tone = DlgTone.BAD)
        DlgFooter {
            DlgSpacer()
            DlgBtn("Stay", onClick = onStay)
            DlgBtn("Discard", kind = BtnKind.DANGER, onClick = onLeave)
        }
    }
}
