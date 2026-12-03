package dev.niccc2007.filet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A wait over a picture or a video (FILET-STANDARD §7, "A wait over a picture"): the spinner, and
 * under it, small, what is being waited on ("Waiting for preview", "Buffering the stream"). White
 * on a dark chip, because it sits on a photograph or a frame; never over the controls.
 *
 * A spinner alone over a black or frozen picture does not say whether the file is still coming,
 * the player has hung, or nothing will ever show, so every one of them says which wait it is.
 * With animations turned off, the ring stands still at a quarter.
 */
@Composable
fun PictureWait(caption: String?, modifier: Modifier = Modifier, size: Dp = 30.dp, stroke: Dp = 2.5.dp) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        val ring = Modifier.size(size)
        if (reduceMotion()) {
            CircularProgressIndicator(progress = { 0.25f }, modifier = ring, color = Color.White, strokeWidth = stroke, trackColor = Color.White.copy(alpha = 0.2f))
        } else {
            CircularProgressIndicator(modifier = ring, color = Color.White, strokeWidth = stroke)
        }
        if (!caption.isNullOrEmpty()) {
            Text(
                caption,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.88f),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}
