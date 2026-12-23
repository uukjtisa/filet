package dev.niccc2007.filet.perms

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * What Filet actually holds right now, kept current for free.
 *
 * ## The watcher does not poll, and that is not a shortcut
 *
 * The ask was for a watcher that re-checks "every 1 second or every time a perm is fixed",
 * at no cost. Those two are the same thing here, and the second one is free:
 *
 * **A permission can only change while Filet is not the app you are looking at.** Every
 * grant and every revoke happens either in a system dialogue or on a Settings page, and both
 * of those stop this activity. So the moment that can possibly matter is `ON_RESUME`, and
 * re-reading there catches every change with no timer running at all.
 *
 * A one-second poll would do the same job, a thousand times an hour, and still only ever
 * notice on the tick after a resume. The exception is a change made over adb while the screen
 * is up, which is not a path anybody using the app is on.
 *
 * ## Reading, not remembering
 *
 * Nothing here caches to disk. A stored "granted" that the system has since revoked is worse
 * than no record at all, and every read below is a cheap in-process call.
 */

/**
 * The ids currently granted, re-read whenever the app comes back to the front, and whenever
 * [answers] changes: a count of answers from [PermissionAsker], so a reply is read even on a
 * phone whose permission dialogue does not pause the screen behind it.
 */
@Composable
fun rememberGrantedPermissions(answers: Int = 0): Set<String> {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var granted by remember { mutableStateOf(grantedNow(context)) }
    androidx.compose.runtime.LaunchedEffect(answers) { granted = grantedNow(context) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = grantedNow(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return granted
}

/**
 * One pass over the catalogue.
 *
 * The three special cases do not go through `checkSelfPermission` at all, and asking it about
 * them returns DENIED however granted they are - which is exactly the bug that had Settings
 * offering "Grant all files" to somebody who already had it.
 */
fun grantedNow(context: Context): Set<String> {
    // which android ruined it this time
    val sdk = Build.VERSION.SDK_INT
    return Perms.shownOn(sdk, makerGatesHere()).filter { entry ->
        when (entry.id) {
            // Nothing on the phone can be asked; what happened after the last restart is read
            // instead. Allowed in this boot counts until the next restart says otherwise.
            Perms.AUTO_START -> runCatching {
                val prefs = dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext).prefs
                dev.niccc2007.filet.nearby.BootMark.counted(dev.niccc2007.filet.nearby.BootMark.state(context, prefs))
            }.getOrDefault(false)

            // Asked of the provider layer, not of `Environment` directly. R3: storage APIs
            // live behind a provider, and `StorageAccess` already owns this question for the
            // request side - two answers to "do we have all-files access" is one too many.
            Perms.ALL_FILES ->
                dev.niccc2007.filet.vfs.provider.StorageAccess.hasAllFiles()

            Perms.INSTALL_APPS -> runCatching {
                context.packageManager.canRequestPackageInstalls()
            }.getOrDefault(false)

            Perms.BATTERY -> runCatching {
                context.getSystemService(PowerManager::class.java)
                    ?.isIgnoringBatteryOptimizations(context.packageName) == true
            }.getOrDefault(false)

            Perms.OVERLAY ->
                Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

            // On means the service runs now, as last asked (its state flow, never a socket here).
            Perms.ELEVATED -> runCatching {
                dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext).elevated.running
            }.getOrDefault(false)

            else -> when (entry.kind) {
                // Install-time permissions are in the manifest and therefore held. Asking the
                // package manager would also answer yes; this skips the call.
                Perms.Kind.INSTALL -> true
                else -> ContextCompat.checkSelfPermission(context, entry.id) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }
    }.map { it.id }.toSet()
}

/** Whether this phone's maker keeps a switch of its own for starting after a restart. */
fun makerGatesHere(): Boolean = AutoStart.here()?.gates == true

/**
 * The Settings pages that grant one special permission, best first; empty when there are none.
 * Which pages, and why each has a fallback, is decided in [Perms.pages].
 */
fun grantIntentFor(context: Context, id: String): List<Intent> {
    val pkg = Uri.parse("package:" + context.packageName)
    return Perms.pages(id).map { p -> if (p.withPackage) Intent(p.action, pkg) else Intent(p.action) }
}

/** Filet's own page in system Settings: the only place anything can be revoked. */
fun appSettingsIntent(context: Context): Intent =
    Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:" + context.packageName),
    )
