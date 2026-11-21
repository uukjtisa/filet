package dev.niccc2007.filet.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.scrollDown
import dev.niccc2007.filet.ui.theme.Filet

/**
 * The Scroll cues section's preview: a strip that scrolls sideways and a short list that scrolls
 * down, both the real components, so a chip tapped above redraws them at once.
 *
 * Decision: the real `HScroll` and `scrollDown`, not pictures of them. Read through the same
 * `LocalScrollCues` every list in the app reads, the preview cannot show a style the app does not
 * draw. A tab's Top pill is not in it: that only appears on a tab's long list, and is said in a
 * line instead.
 */
@Composable
internal fun ScrollCuePreview() {
    val colors = Filet.colors
    val card = RoundedCornerShape(10.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(card)
            .background(colors.raised)
            .padding(vertical = 10.dp),
    ) {
        Text(
            "Preview: scroll both",
            fontSize = 10.5.sp,
            color = colors.fg3,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        )
        HScroll(contentPadding = 10.dp, spacing = 6.dp) {
            for (label in STRIP) {
                Text(
                    label,
                    fontSize = 11.sp,
                    color = colors.fg2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(colors.high)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier
                .padding(horizontal = 10.dp)
                .fillMaxWidth()
                .height(132.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.sunken)
                .scrollDown(),
        ) {
            for ((i, name) in ROWS.withIndex()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(
                        Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (i < 3) colors.accent.copy(alpha = 0.35f) else colors.high),
                    )
                    Text(name, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
        Text(
            "On a tab's long list, the up arrow becomes Top once you are a screen down.",
            fontSize = 10.5.sp,
            color = colors.fg3,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp),
        )
    }
}

private val STRIP = listOf("Open", "Share", "Copy", "Move", "Rename", "Compress", "Details", "Delete")

private val ROWS = listOf(
    "Camera", "Documents", "Download", "Music", "Pictures", "Podcasts", "Recordings", "Screenshots", "Videos",
)
