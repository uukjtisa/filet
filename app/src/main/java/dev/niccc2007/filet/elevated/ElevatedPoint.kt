package dev.niccc2007.filet.elevated

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath
import dev.niccc2007.filet.vfs.elevated.ClosedFolders

/**
 * At the point of need (mock P5): a closed folder, Android/data or obb, while Elevated access is
 * off. The standard's empty state: the glyph, what is wrong in a few words, the one way out.
 */
object ElevatedPoint {
    /**
     * Whether [cwd]'s refusal is one Elevated access opens: any phone folder Android [refused] to
     * Filet (the service reads what it may), and Android/data and obb, which Android hides rather
     * than refuses.
     */
    fun opens(cwd: VPath?, own: String, refused: Boolean = false): Boolean =
        cwd != null && cwd.scheme == "local" && (refused || ClosedFolders.isClosed(cwd.path, own))

    /**
     * Whether Elevated access runs now. A folder still refused while it runs is closed to the
     * service too (as the shell user, /acct or /cache), so the note offering it isn't shown.
     */
    @Composable
    fun rememberOn(): Boolean {
        val context = androidx.compose.ui.platform.LocalContext.current
        val graph = androidx.compose.runtime.remember { dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext) }
        val state by graph.elevated.state.collectAsState()
        return state is Elevated.State.On
    }

    /** What a power says while Elevated access is off, as a hold menu's blocked reason. */
    const val NEEDS = "Needs elevated access · Set up"
}

@Composable
fun ElevatedClosedNote(modifier: Modifier = Modifier) {
    val colors = Filet.colors
    val context = LocalContext.current
    Column(
        modifier.padding(horizontal = 22.dp, vertical = 38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(FiletIcons.Shield, null, tint = colors.fg3.copy(alpha = 0.4f), modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(10.dp))
        Text(
            "Android keeps this folder closed",
            fontSize = 12.5.sp,
            color = colors.fg2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Open with elevated access",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.accent)
                .clickable { ElevatedSetup.startOrSetUp(context) }
                .padding(horizontal = 15.dp, vertical = 9.dp),
        )
    }
}
