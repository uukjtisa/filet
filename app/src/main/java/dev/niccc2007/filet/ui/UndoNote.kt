package dev.niccc2007.filet.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** How long a note with Undo stays: long enough to read it and reach the button. */
const val UNDO_MS = 5_000L

/**
 * What was just done, with Undo, in the app's message pill, for [UNDO_MS]. Timed out or swiped
 * off, what was done stands. Null [message] hides it; the words stay while it fades.
 *
 * The one note with Undo. Carry on's forget, a folder's new icon and the queue's Apply and Save
 * each had, or would have had, a hand-built bar of their own, in two different looks; a new Undo
 * goes through this. Where it stands is the caller's: over a list, or above the navigation bar.
 *
 * [key] restarts the timer when a second note has the same words as the first.
 */
@Composable
fun UndoNote(
    message: String?,
    onUndo: () -> Unit,
    onGone: () -> Unit,
    modifier: Modifier = Modifier,
    key: Any? = message,
    /** A second, quieter line: the bin's "2.0 GB is still on the phone, in the bin". */
    detail: String? = null,
) {
    val gone = rememberUpdatedState(onGone)
    LaunchedEffect(key, message != null) {
        if (message == null) return@LaunchedEffect
        delay(UNDO_MS)
        gone.value()
    }
    var last by remember { mutableStateOf(message) }
    var lastDetail by remember { mutableStateOf(detail) }
    if (message != null) { last = message; lastDetail = detail }
    val rise = with(LocalDensity.current) { 4.dp.roundToPx() }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier,
        enter = fadeIn(tween(160, easing = EaseOut)) + slideInVertically(tween(160, easing = EaseOut)) { rise },
        exit = fadeOut(tween(160, easing = EaseOut)),
    ) {
        Row(
            Modifier
                .swipeAway(SwipeEdge.EITHER) { gone.value() }
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.inverseSurface)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f, fill = false).padding(vertical = 7.dp)) {
                Text(last ?: "", fontSize = 12.sp, color = MaterialTheme.colorScheme.inverseOnSurface)
                lastDetail?.let {
                    Text(it, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.72f))
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                "Undo",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.inversePrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) {
                        onUndo()
                        gone.value()
                    }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            )
        }
    }
}
