package dev.niccc2007.filet.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.TileGrid
import dev.niccc2007.filet.ui.LocalPaneWidth

/**
 * How many cards go across a Music grid: albums, artists, genres and playlists, on See all, the
 * Switch, search and Edit Music alike.
 *
 * Bug identified here: every grid was two across whatever the width, each card's cover sized to
 * half the screen, so a tablet held sideways drew covers of six hundred dp. Decision: a card
 * keeps about the size it has on a phone held upright, and a wider screen fits more of them.
 * The alternative, a column number per surface or per kind of device, fails because the next
 * width nobody listed (a split pane, a foldable) gets the wrong one.
 */
object CardGrid {

    /**
     * The narrowest a card gets: a 360 dp phone held upright, the commonest width, gives two
     * cards of exactly this, and anything wider shares out the rest until a third fits.
     */
    const val MIN_CARD = 160f

    /** The grid's inset from each side of the page. */
    const val SIDE = 14f

    /** The gap between two cards. */
    const val GAP = 12f

    /**
     * Cards across a page [widthDp] wide. Pure; see `CardGridTest`.
     *
     * The arithmetic is the file grid's ([TileGrid.columns], never fewer than two): a gap counts
     * against the fit, so the width gains one gap and each card is measured with its gap.
     */
    fun columns(widthDp: Float): Int =
        TileGrid.columns(widthDp - 2 * SIDE + GAP, MIN_CARD + GAP)
}

/**
 * [CardGrid.columns] for the page being drawn: the pane's width, held to the screen's, since
 * outside a pane the width reads as unbounded (`LocalPaneWidth`'s default) and a sheet would
 * otherwise get dozens of columns.
 */
@Composable
internal fun rememberCardColumns(): Int {
    val pane = LocalPaneWidth.current
    val screen = LocalConfiguration.current.screenWidthDp
    // as many as fit. minus one if it's ugly
    return CardGrid.columns(minOf(pane, screen).toFloat())
}

/** One row of a card grid: [row]'s cards, and empty columns after a short last row. */
@Composable
internal fun <T> CardRow(row: List<T>, columns: Int, card: @Composable (T, Modifier) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = CardGrid.SIDE.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(CardGrid.GAP.dp),
    ) {
        for (x in row) card(x, Modifier.weight(1f))
        // A short last row keeps its columns' width rather than stretching across.
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/**
 * Cards [columns] across, a lazy item a row. [columns] comes from [rememberCardColumns] in the
 * composable that builds the list: a list scope cannot read the width itself.
 */
internal fun <T> LazyListScope.cardRows(
    items: List<T>,
    columns: Int,
    key: (T) -> String,
    card: @Composable (T, Modifier) -> Unit,
) {
    val across = columns.coerceAtLeast(1)
    items(items.chunked(across), key = { row -> row.joinToString("|") { key(it) } }) { row ->
        CardRow(row, across, card)
    }
}
