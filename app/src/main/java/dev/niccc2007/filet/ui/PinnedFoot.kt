package dev.niccc2007.filet.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * The height of what is pinned at a list's foot, set by the pinned thing as it measures, so the
 * room the list leaves under its last row follows its real size.
 */
@Stable
class PinnedFoot {
    /** The pinned thing's height with its margins, in px; 0 until it has measured. */
    var height by mutableIntStateOf(0)
}
