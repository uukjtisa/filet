package dev.niccc2007.filet.playback

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.theme.Filet

/**
 * A track's cover in a list row: its art cropped into a rounded well, or the audio or video glyph
 * while it has none. A playlist's rows and the player's Up next both draw it, so a track looks the
 * same in both, and [overlay] lays a row's own marks (selection, the playing bars) over the art.
 */
@Composable
fun CoverWell(
    card: TrackCard,
    size: Dp,
    corner: Dp,
    glyph: Dp = 16.dp,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val colors = Filet.colors
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(colors.sunken),
        contentAlignment = Alignment.Center,
    ) {
        val art = card.art
        if (art != null) {
            Image(
                art.asImageBitmap(), null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                if (card.video) FiletIcons.Video else FiletIcons.Audio, null,
                tint = colors.fg3, modifier = Modifier.size(glyph),
            )
        }
        overlay()
    }
}
