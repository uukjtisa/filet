package dev.niccc2007.filet.locker

import androidx.lifecycle.viewModelScope
import dev.niccc2007.filet.browser.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Whether set-up has opened the Locker and is still showing its last step, the recovery key.
 *
 * Bug identified here, before it shipped: the pane draws the Home the moment the Locker opens, and
 * a recovery key can only be made while it is open, so the key would have been made and never
 * seen. The pane keeps the gate on screen while this is true; see [finishLockerSetUp].
 */
object LockerSetupRun {
    val finishing = MutableStateFlow(false)
}

/**
 * Sets the Locker up, tied to this phone's secure chip when [tie], and leaves it open. What an
 * unlock sets off (lists relisted, a waiting move carried out, the ask closed) waits for
 * [finishLockerSetUp], so the recovery key step stays on screen until it is done with.
 */
fun BrowserViewModel.setUpLocker(vault: LockerVault, password: CharArray, tie: Boolean, done: (String?) -> Unit) {
    LockerSetupRun.finishing.value = true
    viewModelScope.launch {
        // make the locker. don't tell anyone
        val error = withContext(Dispatchers.Default) { runCatching { vault.create(password, tie) }.exceptionOrNull() }
        password.fill(' ')
        if (error != null) LockerSetupRun.finishing.value = false
        done(error?.let { "The Locker could not be set up: " + (it.message ?: "unknown") })
    }
}

/** The end of set-up: the Home, or the move set-up was asked for, takes over. */
fun BrowserViewModel.finishLockerSetUp() {
    if (!LockerSetupRun.finishing.value) return
    LockerSetupRun.finishing.value = false
    afterUnlock()
}

/**
 * A forgotten password: opens the Locker with the recovery key [code] and sets [password] in its
 * place, tied to this phone when [tie]. False when [code] is not this Locker's.
 */
fun BrowserViewModel.resetLockerPassword(vault: LockerVault, code: String, password: CharArray, tie: Boolean, done: (Boolean) -> Unit) {
    viewModelScope.launch {
        // forgot the password on day one. classic
        val ok = withContext(Dispatchers.Default) { runCatching { vault.resetPassword(code, password, tie) }.getOrDefault(false) }
        password.fill(' ')
        if (ok) {
            // The same as a password unlock: files a crash left half in are tidied, and what the
            // open had to mend is said once.
            withContext(Dispatchers.IO) { runCatching { vault.sweep() } }
            vault.takeNotice()?.let { toast(it) }
            afterUnlock()
        }
        done(ok)
    }
}
