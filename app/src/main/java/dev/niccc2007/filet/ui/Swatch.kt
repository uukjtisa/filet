package dev.niccc2007.filet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.ui.theme.Filet

/** A small square of a colour that can be chosen, edged so it shows on a ground of the same colour. */
@Composable
internal fun Swatch(color: Color) {
    val shape = RoundedCornerShape(3.dp)
    Box(Modifier.size(12.dp).clip(shape).background(color).border(1.dp, Filet.colors.fg3.copy(alpha = 0.5f), shape))
}
