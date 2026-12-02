package dev.niccc2007.filet.locker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import dev.niccc2007.filet.browser.BrowserViewModel

/**
 * The Locker the screen being drawn is about: the one the pane is in, or the one a card is for.
 * Every Locker screen reads it, so one screen serves every Locker and none reaches for "the"
 * Locker. Provided where a Locker's page, gate or strip is drawn (the pane), and by each card.
 */
val LocalLocker = staticCompositionLocalOf<LockerVault?> { null }

/** The Locker this screen is about; the first one where none was provided. */
@Composable
fun currentLocker(vm: BrowserViewModel): LockerVault = LocalLocker.current ?: vm.lockers.first

/** Draws [content] as being about [vault] ([currentLocker] gives it there). */
@Composable
fun ProvideLocker(vault: LockerVault?, content: @Composable () -> Unit) =
    androidx.compose.runtime.CompositionLocalProvider(LocalLocker provides vault, content = content)

/** [vault]'s own rules as they stand, redrawn as they change (see [Lockers.rulesOf]). */
@Composable
fun rememberRules(vm: BrowserViewModel, vault: LockerVault): LockerMeta.Rules {
    val all by vm.lockers.rulesNow.collectAsState()
    return all[vault.id] ?: LockerMeta.Rules()
}

/** Whether Erase asks for [vault]'s password before the typed word. */
@Composable
fun rememberEraseAsks(vm: BrowserViewModel, vault: LockerVault): Boolean {
    val roster by vm.lockers.roster.collectAsState()
    return roster.of(vault.id)?.eraseAsks == true
}

/** Whether [vault]'s card and locked screen count what is in it while it is locked. */
@Composable
fun rememberShowCount(vm: BrowserViewModel, vault: LockerVault): Boolean {
    val roster by vm.lockers.roster.collectAsState()
    return roster.of(vault.id)?.showCount == true
}
