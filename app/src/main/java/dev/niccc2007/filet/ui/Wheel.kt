package dev.niccc2007.filet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import kotlinx.coroutines.launch

/** The arithmetic behind [Wheel] and a duration set on wheels, off Compose so it is tested on the JVM. */
object WheelMath {
    /**
     * The row in the middle of the window. A wheel's list is padded by one row above and below,
     * so the row whose top is at the list's scroll position is the middle one; past half a row it
     * is the next.
     */
    fun centred(firstIndex: Int, firstOffsetPx: Int, rowPx: Int, count: Int): Int {
        if (count <= 0 || rowPx <= 0) return 0
        val i = firstIndex + if (firstOffsetPx * 2 >= rowPx) 1 else 0
        return i.coerceIn(0, count - 1)
    }

    /** Hours, minutes and seconds, as a time set on three wheels shows them. */
    data class Hms(val h: Int, val m: Int, val s: Int) {
        val ms: Long get() = ((h * 3600L) + m * 60L + s) * 1000L
    }

    /**
     * [ms] on three wheels whose hours run 0 to [maxHours]. A time past the last hour shows as
     * the longest the wheels hold rather than wrapping round to a short one.
     */
    fun split(ms: Long, maxHours: Int): Hms {
        // 59 minutes 59 seconds. nobody picks that
        val s = (ms.coerceAtLeast(0L) / 1000L).coerceAtMost(maxHours * 3600L + 59 * 60 + 59)
        return Hms((s / 3600).toInt(), (s % 3600 / 60).toInt(), (s % 60).toInt())
    }
}

private val ROW = 40.dp

/**
 * One snapping wheel, as a clock app's timer has them: three rows showing, the middle one picked,
 * a tick under the finger as each row passes the middle.
 *
 * TalkBack reads the picked value with its [unit], and More and Less step it, since a wheel is
 * dragged and a screen reader does not drag.
 */
@Composable
fun Wheel(
    count: Int,
    value: Int,
    unit: String,
    onValue: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: (Int) -> String = { it.toString().padStart(2, '0') },
) {
    val colors = Filet.colors
    val state = rememberLazyListState(initialFirstVisibleItemIndex = value.coerceIn(0, count - 1))
    val fling = rememberSnapFlingBehavior(state, SnapPosition.Center)
    val rowPx = with(LocalDensity.current) { ROW.roundToPx() }
    val centred by remember(rowPx, count) {
        derivedStateOf { WheelMath.centred(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, rowPx, count) }
    }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(centred) {
        if (centred != value) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onValue(centred)
        }
    }
    // A value set from outside, such as the last time used arriving, turns the wheel to it.
    LaunchedEffect(value) {
        if (value != centred && !state.isScrollInProgress) state.scrollToItem(value.coerceIn(0, count - 1))
    }
    Column(modifier.width(72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .height(ROW * 3)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.sunken)
                .semantics {
                    contentDescription = "${label(value)} $unit"
                    customActions = listOf(
                        CustomAccessibilityAction("More") {
                            if (value < count - 1) scope.launch { state.animateScrollToItem(value + 1) }
                            true
                        },
                        CustomAccessibilityAction("Less") {
                            if (value > 0) scope.launch { state.animateScrollToItem(value - 1) }
                            true
                        },
                    )
                },
        ) {
            // The band the picked row sits in.
            Box(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(ROW)
                    .background(colors.seam.copy(alpha = 0.12f)),
            )
            LazyColumn(
                state = state,
                flingBehavior = fling,
                contentPadding = PaddingValues(vertical = ROW),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(count) { i ->
                    val on = i == centred
                    Box(Modifier.height(ROW).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            label(i),
                            fontSize = if (on) 20.sp else 15.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (on) MaterialTheme.colorScheme.onSurface else colors.fg3,
                        )
                    }
                }
            }
        }
        Text(unit, fontSize = 10.sp, color = colors.fg3, modifier = Modifier.padding(top = 4.dp))
    }
}
