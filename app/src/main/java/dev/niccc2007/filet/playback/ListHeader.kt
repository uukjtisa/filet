package dev.niccc2007.filet.playback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.ListNameText
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath

/** The cover at the head of a list's page. */
private val HEAD_COVER = 168.dp

/**
 * The top of every song list that is one thing: a playlist, an album, an artist. The wash in the
 * cover's colour, Back, the cover centred, the name and the count, Shuffle (and Rearrange where the
 * list can be rearranged), and the one big Play.
 *
 * One builder for the three pages. An album's and an artist's page once had a head of their own (a
 * banner with the name over its fade), which made them a second design of the same thing and read
 * as the plainer one; a fix to one head never reached the other.
 *
 * The wash behind it is painted from the sampled colour rather than from a blurred copy of the
 * cover. A blurred cover behind a tile of the same cover is the same picture twice, and the colour
 * was the part doing the work - the player's own Ambient face can afford the blur because there
 * the artwork is 320dp and the backdrop is the whole screen.
 */
@Composable
internal fun ListHeader(
    vm: BrowserViewModel,
    name: String,
    /** What [PlaylistCover] draws: the list itself, or an album's or artist's first few songs. */
    cover: Playlist,
    /** An artist's cover is a circle, as their card's is. */
    round: Boolean = false,
    /** Every song, in order: the moving wall's covers, and whether there is anything to play. */
    tracks: List<VPath>,
    tint: Color,
    onTint: Color,
    onBack: () -> Unit,
    onShuffle: () -> Unit,
    onPlay: () -> Unit,
    /** The count and running time under the name. */
    countLine: String,
    /** The one-handed band shows the name and the count, so the header leaves them out. */
    banded: Boolean,
    /** Opens Rearrange mode; null where there is nothing to rearrange. */
    onRearrange: (() -> Unit)? = null,
    /** Across from Back: a playlist's Rename and Delete. */
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = Filet.colors
    val wallOn by vm.prefs.musicWall.collectAsState()
    val moving by vm.prefs.musicWallMoving.collectAsState()
    val covered = vm.openRequest.collectAsStateWithLifecycle().value != null
    val shape = if (round) CircleShape else RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxWidth()) {
        // With the banner moving (Edit Music › All Music › Style), the list's own covers drift
        // behind its header as All Music's do. Still is the header as it always was. No song
        // slides in here: the list's own cover sits where the card would land, and its songs are
        // the rows right below. An album's songs share one cover, so it never has a wall. A list
        // with a few covers (CoverMosaic.PAGE_WALL_MIN) has its gaps drawn in; fewer, no wall.
        if (wallOn && moving && tracks.isNotEmpty()) {
            val wall = rememberMosaicOf(vm, tracks)
            if (wall.full) MosaicBanner(wall, Modifier.fillMaxWidth().height(MOSAIC_BANNER + 28.dp), moving = true, live = !covered)
        }
        Canvas(Modifier.fillMaxWidth().height(250.dp)) {
            drawRect(
                Brush.verticalGradient(
                    0f to tint.copy(alpha = 0.24f),
                    0.62f to tint.copy(alpha = 0.06f),
                    1f to Color.Transparent,
                ),
            )
        }
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    FiletIcons.Back, "Back to Music",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(onClick = onBack)
                        .padding(7.dp),
                )
                Spacer(Modifier.weight(1f))
                actions()
            }
            Spacer(Modifier.height(2.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.shadow(26.dp, shape)) {
                    PlaylistCover(vm.trackCards, cover, HEAD_COVER, radius = if (round) HEAD_COVER / 2 else 10.dp)
                }
            }
            // Left-aligned from here down, which is the shape every music app settled on:
            // the cover is the centred object and the words hang off the left margin under
            // it, so the name, the count and the buttons all start on one line of their own.
            if (banded) {
                Spacer(Modifier.height(6.dp))
            } else {
                Spacer(Modifier.height(18.dp))
                ListNameText(
                    text = AnnotatedString(name),
                    color = LocalContentColor.current,
                    startSp = 23f,
                    lines = 2,
                    isDir = true,
                    fontWeight = FontWeight.Bold,
                    lineHeightFor = { it + 5f },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    countLine,
                    fontSize = 11.5.sp,
                    color = colors.fg3,
                    modifier = Modifier.padding(horizontal = 18.dp),
                )
            }
            if (tracks.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShufflePill(tint, onShuffle)
                    if (onRearrange != null) {
                        Spacer(Modifier.width(8.dp))
                        HeaderPill(FiletIcons.Sort, "Rearrange", tint, onRearrange)
                    }
                    Spacer(Modifier.weight(1f))
                    // The one big round filled button, on the right, where a thumb is.
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(tint)
                            .clickable(onClick = onPlay),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(FiletIcons.PlaySolid, "Play $name", tint = onTint, modifier = Modifier.size(22.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

/** The quieter of the two: an outline pill, beside the filled circle. */
@Composable
internal fun ShufflePill(tint: Color, onClick: () -> Unit) = HeaderPill(FiletIcons.Shuffle, "Shuffle", tint, onClick)

/** A pill in a list's header: Shuffle, Rearrange. */
@Composable
private fun HeaderPill(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(colors.high)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = colors.fg2)
    }
}
