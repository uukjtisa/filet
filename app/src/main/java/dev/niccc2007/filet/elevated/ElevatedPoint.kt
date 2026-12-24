package dev.niccc2007.filet.elevated

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
    val graph = androidx.compose.runtime.remember { dev.niccc2007.filet.FiletApp.graphOf(context.applicationContext) }
    val state by graph.elevated.state.collectAsState()
    val stoppedWhy by graph.elevated.stoppedWhy.collectAsState()
    val starting = state as? Elevated.State.Starting
    val stopped = (state as? Elevated.State.Stopped)?.takeIf { !it.atRestart && stoppedWhy != null }
    Column(
        modifier.padding(horizontal = 22.dp, vertical = 38.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            // Starting, by itself after an unplug or from a Start (mock filet-elevated-start-mock P2):
            // what it is doing, a bar, and Cancel. The folder lists by itself once it is on.
            starting != null && starting.route != Elevated.Route.DESKTOP -> {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(26.dp), color = colors.accent, strokeWidth = 2.5.dp)
                Spacer(Modifier.height(10.dp))
                Title(if (starting.again) "Elevated access is starting again" else "Elevated access is starting")
                Spacer(Modifier.height(4.dp))
                Text(
                    (ElevatedWords.over(starting.route) + " · " + starting.step).replaceFirstChar { it.uppercase() },
                    fontSize = 11.sp,
                    color = colors.fg3,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.LinearProgressIndicator(
                    Modifier.width(170.dp).height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = colors.accent,
                    trackColor = colors.sunken,
                )
                if (starting.route == Elevated.Route.WIRELESS) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Cancel",
                        fontSize = 11.sp,
                        color = colors.fg2,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(colors.high)
                            .clickable { graph.elevated.cancel(Elevated.Route.WIRELESS) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            // Stopped and couldn't start again by itself: why, and the way back.
            stopped != null -> {
                Icon(FiletIcons.Lock, null, tint = colors.fg3.copy(alpha = 0.4f), modifier = Modifier.size(30.dp))
                Spacer(Modifier.height(10.dp))
                Title("Elevated access stopped")
                Spacer(Modifier.height(4.dp))
                Text(if (stopped.waiting) stoppedWhy.orEmpty() + ". " + ElevatedWords.ON_WIFI + "." else stoppedWhy.orEmpty(), fontSize = 11.sp, color = colors.fg3, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                // The PC where Wi-Fi can't help here; else Set up, on the tab last used.
                if (stoppedWhy == ElevatedWords.PLUG_IN || stoppedWhy == WifiPlan.Why.NOT_SET_UP.short) {
                    Action(FiletIcons.Usb, "Start from your PC") { ElevatedSetup.show(Elevated.Route.DESKTOP) }
                } else {
                    Action(null, "Open with elevated access") { ElevatedSetup.startOrSetUp(context) }
                }
            }
            else -> {
                Icon(FiletIcons.Shield, null, tint = colors.fg3.copy(alpha = 0.4f), modifier = Modifier.size(30.dp))
                Spacer(Modifier.height(10.dp))
                Title("Android keeps this folder closed")
                Spacer(Modifier.height(12.dp))
                Action(null, "Open with elevated access") { ElevatedSetup.startOrSetUp(context) }
            }
        }
    }
}

@Composable
private fun Title(text: String) = Text(
    text,
    fontSize = 12.5.sp,
    color = Filet.colors.fg2,
    fontWeight = FontWeight.Medium,
    textAlign = TextAlign.Center,
)

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector?, label: String, onClick: () -> Unit) {
    val colors = Filet.colors
    androidx.compose.foundation.layout.Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.accent)
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimary)
    }
}
