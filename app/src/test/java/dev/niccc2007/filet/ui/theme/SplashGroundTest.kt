package dev.niccc2007.filet.ui.theme

import android.app.UiModeManager
import androidx.compose.ui.graphics.toArgb
import dev.niccc2007.filet.data.AccentChoice
import dev.niccc2007.filet.data.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The ground the system draws before Filet runs is the ground Filet then draws, light and dark,
 * and the splash shows no icon. The colours are written twice, once as resources the system
 * reads and once in the palette, so this is what keeps the two from drifting into a flash.
 */
class SplashGroundTest {

    private fun res(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    private fun ground(folder: String): Int {
        val text = File(res(), "$folder/ground.xml").readText()
        val hex = Regex("""<color name="filet_ground">#([0-9A-Fa-f]{8})</color>""").find(text)!!.groupValues[1]
        return hex.toLong(16).toInt()
    }

    @Test fun `the opening ground is the default palette's background, light and dark`() {
        assertEquals(PaletteSpec.SLATE.light.scheme.background.toArgb(), ground("values"))
        assertEquals(PaletteSpec.SLATE.dark.scheme.background.toArgb(), ground("values-night"))
    }

    @Test fun `the window and the splash use the ground, and the splash has no icon`() {
        val base = File(res(), "values/themes.xml").readText()
        val v31 = File(res(), "values-v31/themes.xml").readText()
        assertTrue(base.contains("""<item name="android:windowBackground">@color/filet_ground</item>"""))
        assertTrue(v31.contains("""<item name="android:windowBackground">@color/filet_ground</item>"""))
        assertTrue(v31.contains("""<item name="android:windowSplashScreenBackground">@color/filet_ground</item>"""))
        assertTrue(v31.contains("""<item name="android:windowSplashScreenAnimatedIcon">@drawable/splash_blank</item>"""))
        assertTrue(File(res(), "drawable/splash_blank.xml").readText().contains("@android:color/transparent"))
    }

    @Test fun `the app's own theme choice is what Android is told`() {
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, NightMode.modeOf(ThemeChoice.SYSTEM))
        assertEquals(UiModeManager.MODE_NIGHT_NO, NightMode.modeOf(ThemeChoice.LIGHT))
        assertEquals(UiModeManager.MODE_NIGHT_YES, NightMode.modeOf(ThemeChoice.DARK))
    }

    @Test fun `the window opens on the ground of the theme and accent picked`() {
        val dark = PaletteSpec.EMBER.dark.scheme.background.toArgb()
        val light = PaletteSpec.EMBER.light.scheme.background.toArgb()
        assertEquals(dark, NightMode.groundOf(ThemeChoice.DARK, phoneDark = false, accent = AccentChoice.WARM))
        assertEquals(light, NightMode.groundOf(ThemeChoice.LIGHT, phoneDark = true, accent = AccentChoice.WARM))
        assertEquals(dark, NightMode.groundOf(ThemeChoice.SYSTEM, phoneDark = true, accent = AccentChoice.WARM))
        assertEquals(light, NightMode.groundOf(ThemeChoice.SYSTEM, phoneDark = false, accent = AccentChoice.WARM))
    }
}
