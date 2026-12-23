package dev.niccc2007.filet.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.niccc2007.filet.storage.SizeKind

/**
 * A colour per kind of file, for everything that colours space by kind: Disk map's boxes, its
 * named bar, legend and By type, and the tools inside it.
 *
 * Decision: categorical and the same in every palette. A kind's colour is how a person learns
 * the map ("the purple ones are videos"), so it can't move with the accent, and it can't borrow
 * good, warn or bad: a red box would read as a fault, not as Archives. Each kind has a dark side
 * and a light side (the light side deeper, so a box holds its edge on a pale ground) and the ink
 * its words take on it. The dark side's seven are the approved mock's.
 */
data class KindInk(val fill: Color, val word: Color)

object KindInks {
    private val ON_DARK_SIDE = Color(0xFF0F1416)
    private val ON_LIGHT_SIDE = Color(0xFFFFFFFF)

    /** The ink of [kind] on the dark side of a palette ([light] false) or its light side. */
    fun of(kind: SizeKind, light: Boolean): KindInk = if (light) {
        KindInk(Color(lightFill(kind)), ON_LIGHT_SIDE)
    } else {
        KindInk(Color(darkFill(kind)), ON_DARK_SIDE)
    }

    // colours for the night people
    private fun darkFill(kind: SizeKind): Long = when (kind) {
        SizeKind.VIDEOS -> 0xFFB48FB8
        SizeKind.PICTURES -> 0xFF8FB58A
        SizeKind.AUDIO -> 0xFFC9A36A
        SizeKind.ARCHIVES -> 0xFFC97F7F
        SizeKind.PACKAGES -> 0xFF8A9FC9
        SizeKind.DOCUMENTS -> 0xFF7FB8AE
        SizeKind.OTHER -> 0xFF7D7A72
    }

    // colours for the psychopaths
    private fun lightFill(kind: SizeKind): Long = when (kind) {
        SizeKind.VIDEOS -> 0xFF8E5F93
        SizeKind.PICTURES -> 0xFF5E8A58
        SizeKind.AUDIO -> 0xFF9C7434
        SizeKind.ARCHIVES -> 0xFFA24F4F
        SizeKind.PACKAGES -> 0xFF566FA3
        SizeKind.DOCUMENTS -> 0xFF3F8A7E
        SizeKind.OTHER -> 0xFF7F7B71
    }

    /** The ink of [kind] on the side of the palette in force here. */
    @Composable
    fun current(kind: SizeKind): KindInk = of(kind, light = MaterialTheme.colorScheme.background.luminance() > 0.5f)

    /**
     * A file's ink, where files and folders share a map (Disk map's boxes and named bar): its
     * kind's fill a step darker, with light words. Decision: a folder holds more than one kind and
     * a file is one thing, so the two must tell apart at a glance; the darker step does it without
     * a second colour per kind.
     */
    fun file(kind: SizeKind, light: Boolean): KindInk = KindInk(shade(of(kind, light).fill, FILE_SHADE), if (light) ON_LIGHT_SIDE else ON_FILE)

    @Composable
    fun currentFile(kind: SizeKind): KindInk = file(kind, light = MaterialTheme.colorScheme.background.luminance() > 0.5f)

    /** [c] darkened to [f] of itself, alpha kept: a kind's colour at another depth (By type's levels). */
    fun shade(c: Color, f: Float): Color = Color(c.red * f, c.green * f, c.blue * f, c.alpha)

    /** How dark a file's fill is against its kind's. */
    const val FILE_SHADE = 0.75f

    /** A file's words on the dark side: off-white, so they hold on the darker fill. */
    private val ON_FILE = Color(0xFFE8E5DE)
}
