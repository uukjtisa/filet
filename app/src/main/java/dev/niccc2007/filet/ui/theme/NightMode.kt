package dev.niccc2007.filet.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import dev.niccc2007.filet.data.AccentChoice
import dev.niccc2007.filet.data.ThemeChoice

/**
 * Filet's own light or dark, handed to Android so the first thing it draws for Filet matches.
 *
 * The splash and the window behind the first frame are drawn by the system from the manifest
 * theme, before any of Filet runs, so they can only follow the phone's dark mode through
 * `values-night`. Bug identified here: a dark Filet on a light phone opened on a white splash and
 * then cut to its dark opening. From Android 12, `UiModeManager.setApplicationNightMode` records
 * the app's own choice, and the system resolves this app's night resources by it from the next
 * start on, the splash included.
 *
 * Decision: the record is written whenever the choice is read or changed, not only on change. It
 * is one call, it changes nothing when it already matches, and a record that was lost (a restore,
 * a cleared app) puts itself right on the next start instead of waiting for a theme change.
 *
 * Before Android 12 there is no such record; the splash follows the phone and the window is set
 * to the right ground as soon as the activity exists ([groundOf]).
 */
object NightMode {

    fun modeOf(choice: ThemeChoice): Int = when (choice) {
        ThemeChoice.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        ThemeChoice.LIGHT -> UiModeManager.MODE_NIGHT_NO
        ThemeChoice.DARK -> UiModeManager.MODE_NIGHT_YES
    }

    fun apply(context: Context, choice: ThemeChoice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val ui = context.getSystemService(UiModeManager::class.java) ?: return
        // tell android we're dark now
        runCatching { ui.setApplicationNightMode(modeOf(choice)) }
    }

    /** The ground colour (ARGB) to open on, for [choice] on a phone that is [phoneDark]. */
    fun groundOf(choice: ThemeChoice, phoneDark: Boolean, accent: AccentChoice): Int {
        val dark = when (choice) {
            ThemeChoice.SYSTEM -> phoneDark
            ThemeChoice.LIGHT -> false
            ThemeChoice.DARK -> true
        }
        val spec = PaletteSpec.of(accent)
        val side = if (dark) spec.dark else spec.light
        return side.scheme.background.toArgb()
    }
}
