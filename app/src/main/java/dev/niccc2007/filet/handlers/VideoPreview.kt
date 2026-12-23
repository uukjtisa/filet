package dev.niccc2007.filet.handlers

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * A video before it plays, and after Back stops it: the picture under a play button, silent.
 * See [VideoStart] for when a video opens here and when it plays at once.
 *
 * ## Opened
 *
 * A glimpse of the whole video, the same one a held tile plays - [GlimpsePlan]'s five clips from
 * its opening to its ending - muted, round and round, over the video's poster. Its own small
 * player on a texture, not the video screen's: that one is made only once Play is pressed, so a
 * video looked at and left costs no decoder set up for sound, no sound effects on a session and
 * no audio focus. Nothing here asks for focus at all, so music playing elsewhere carries on
 * until Play.
 *
 * On a drive in the local network it plays too, reading only the parts it shows. On one reached
 * over the internet the poster stays and nothing plays, as on a held tile; Play still plays it.
 * The poster says "Waiting for preview" while it comes; see RunPoster.
 *
 * ## Stopped
 *
 * Back while the video plays comes here instead of leaving, with the picture it stopped on and
 * the time it carries on from. So does a video stopped before, opened again or scrolled back to,
 * with Resume playback on: every stop of a video is saved. Play carries on from there; the menu
 * has Play from the start. Not the glimpse again: a glimpse of other parts of the video above a
 * Play that goes back to the middle of it would show one thing and do another.
 *
 * The Play from pill under the play button goes to the saved place whatever the setting, so with
 * Resume playback off - Play at 0:00 over the glimpse - the place is still one tap away. The
 * continue card is the playing screen's, never this one's. See [MediaResume.preview].
 *
 * A tap anywhere on the picture plays, as the button does: the button is where the eye goes, the
 * picture is where the thumb already is. A swipe still moves through the run.
 *
 * @param preview where Play and the pill start. See [MediaResume.preview].
 * @param still the frame it stopped on, read off the screen as it stopped; null to read it from
 *   the file instead.
 * @param onPlay play with sound, from this position; `chosen` when a place was picked - the pill
 *   or Play from the start - rather than Play taking the setting's, so there is nothing to offer.
 */
@Composable
internal fun VideoPreview(
    vm: BrowserViewModel,
    node: VNode,
    preview: MediaResume.Preview,
    still: Bitmap?,
    onPlay: (fromMs: Long, chosen: Boolean) -> Unit,
) {
    val playFrom = preview.playFromMs
    val grey by vm.prefs.viewerGrey.collectAsState()
    var menu by remember(node.path) { mutableStateOf(false) }
    var more by remember(node.path) { mutableStateOf(false) }
    // Held here rather than in the glimpse, so its segments can sit above the action bar.
    val progress = remember(node.path) { GlimpseProgress() }
    val runPage = LocalViewerRun.current
    val canDelete = remember(node.path) { vm.writeBlockReason(node.path.parent) == null }
    dev.niccc2007.filet.ui.theme.DarkGround(ViewerGround.of(grey)) {
        // The viewer's ground, black or grey by the More menu's switch, as the picture viewer's is.
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            if (playFrom > 0L) {
                StoppedStill(vm, node, playFrom, still)
            } else {
                RunPoster(node, video = false, preview = true, covered = progress.showing)
                GlimpseLoop(vm, node, progress)
            }
            // The tap, on a layer of its own over the picture: the glimpse is a view of its own
            // under it, and a view can keep a touch from what is around it.
            Box(Modifier.matchParentSize().clickable(onClickLabel = "Play") { onPlay(playFrom, false) })
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Previous and next video either side of the mark, as on the playing screen.
                // Over the picture's tap, so pressing one does not play this one.
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RunSkip(-1, 48.dp)
                    PlayMark()
                    RunSkip(1, 48.dp)
                }
                val pill = preview.pillMs
                if (pill != null) {
                    Spacer(Modifier.height(10.dp))
                    // On a dark disc of its own, like the mark: it sits on a photograph. A button
                    // of its own, over the picture's tap, for when Play starts somewhere else.
                    Text(
                        preview.pillLabel.orEmpty(),
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable { onPlay(pill, true) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            // The playing screen's own bar, not a copy of it, so pressing Play does not move a
            // thing at the top. See VideoTopBar. The rows are this state's.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                VideoTopBar(
                    name = node.name,
                    onBack = { vm.closeHandler() },
                    menuOpen = menu,
                    onMenu = { menu = it },
                ) {
                    if (playFrom > 0L) {
                        PopRow(FiletIcons.Play, "Play from the start") { menu = false; onPlay(0L, true) }
                        PopSeparator()
                    }
                    if (runPage != null) {
                        NextVideoRow(vm) { menu = false }
                        RunKindsRow(vm, node) { menu = false }
                        PopSeparator()
                    }
                    // The file's actions: the rows of its hold menu, bound to this video.
                    dev.niccc2007.filet.ui.dialogs.PopGroup("File")
                    ViewerFilePopRows(
                        vm,
                        node,
                        close = { menu = false },
                        onGone = { if (runPage != null) runPage.drop() else vm.closeHandler() },
                        // The bar along the bottom carries both, as the picture viewer's does.
                        skip = setOf("share", "delete"),
                    )
                }
            }
            // The picture viewer's bottom bar, from the same pieces: what is done TO the file,
            // where the thumb already is. See ViewerActionBar. The glimpse's segments ride on top
            // of it rather than under it.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (playFrom == 0L && progress.showing && progress.segments > 0) {
                        GlimpseBar(progress, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                    }
                    ViewerActionBar {
                        ViewerBarButton(FiletIcons.Share, "Share") { vm.share(node) }
                        if (canDelete) {
                            ViewerBarButton(FiletIcons.Delete, "Delete") {
                                // As the picture viewer does: confirmed, then the next in the
                                // run, or out when this was the only one.
                                vm.confirmDeleteOf(listOf(node)) {
                                    if (runPage != null) runPage.drop() else vm.closeHandler()
                                }
                            }
                        }
                        Box {
                            ViewerBarButton(FiletIcons.More, "More") { more = true }
                            PopMenu(expanded = more, onDismiss = { more = false }, below = 52.dp, above = true) {
                                // Open location is with the file's rows in the top menu now.
                                ViewerGroundRow(grey) {
                                    more = false
                                    vm.prefs.setViewerGrey(!grey)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The Next video setting as a menu row, lit while a video stepped or swiped to plays at once.
 * The same preference as Settings > Video. See [VideoStart].
 */
@Composable
internal fun NextVideoRow(vm: BrowserViewModel, close: () -> Unit) {
    val plays by vm.prefs.videoNextPlays.collectAsState()
    PopRow(
        FiletIcons.Next,
        "Play the next video at once",
        detail = if (plays) {
            "A video you swipe or step to starts playing."
        } else {
            "A video you swipe or step to waits for a tap."
        },
        active = plays,
    ) {
        vm.prefs.setVideoNextPlays(!plays)
        close()
    }
}

/**
 * The frame Back stopped on: [still] when the screen gave one, else read from the file at [at],
 * with the poster under it until then.
 */
@Composable
private fun StoppedStill(vm: BrowserViewModel, node: VNode, at: Long, still: Bitmap?) {
    val context = LocalContext.current
    var frame by remember(node.path, at) { mutableStateOf(still) }
    if (frame == null) {
        LaunchedEffect(node.path, at) {
            val source = VideoSource.of(vm, node) ?: return@LaunchedEffect
            // Counted, so Play pressed while it is being read waits for its decoder.
            val reads = source.reads(context)
            frame = dev.niccc2007.filet.media.DriveLane.untilLetGo(
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO), stop = { reads?.cancel() },
            ) {
                dev.niccc2007.filet.media.Thumbnails.frameReads.reading { frameAt(context, source, at, reads) }
            }
        }
    }
    val shown = frame
    if (shown == null) {
        RunPoster(node, video = false, preview = true)
    } else {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Image(shown.asImageBitmap(), node.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

/** The frame at [atMs], exactly there rather than at the keyframe before it; null if it will not decode. */
private fun frameAt(
    context: android.content.Context, source: VideoSource, atMs: Long, reads: dev.niccc2007.filet.stream.CarefulReads?,
): Bitmap? {
    val r = MediaMetadataRetriever()
    // Timed in the log: on a big file this is a decoding session of its own, and the player's
    // decoder starting while it still runs is one way the picture falls to a software decoder.
    val began = android.os.SystemClock.uptimeMillis()
    dev.niccc2007.filet.log.FiletLog.i("video") { "preview still at $atMs ms: reading" }
    return try {
        if (!r.setSource(context, source, reads)) return null
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            r.getScaledFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, STILL_PX, STILL_PX)
        } else {
            r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        }
    } catch (e: RuntimeException) {
        null
    } finally {
        // bye retriever, thanks for the memory leaks
        runCatching { r.release() }
        dev.niccc2007.filet.log.FiletLog.i("video") { "preview still read in ${android.os.SystemClock.uptimeMillis() - began} ms" }
    }
}

/**
 * The picture on [view] now, at up to [STILL_PX] on its long side, or null when it cannot be
 * read - no surface yet, or a copy refused or slower than a few frames.
 *
 * What Back shows: the frame that was on the screen, not the nearest one a decoder finds, so the
 * picture does not jump as the player goes.
 */
internal suspend fun captureStill(view: SurfaceView): Bitmap? {
    if (!view.holder.surface.isValid || view.width <= 0 || view.height <= 0) return null
    val scale = minOf(1f, STILL_PX.toFloat() / maxOf(view.width, view.height))
    val bitmap = Bitmap.createBitmap(
        (view.width * scale).toInt().coerceAtLeast(1),
        (view.height * scale).toInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    return withTimeoutOrNull(STILL_WAIT_MS) {
        suspendCancellableCoroutine { c ->
            try {
                PixelCopy.request(view, bitmap, { result ->
                    if (c.isActive) c.resume(if (result == PixelCopy.SUCCESS) bitmap else null)
                }, Handler(Looper.getMainLooper()))
            } catch (e: IllegalArgumentException) {
                c.resume(null)
            }
        }
    }
}

/**
 * The glimpse: [GlimpsePlan]'s clips played by [GlimpsePlayer], over whatever is under it, telling
 * [progress] where it is for the bar the preview draws. Not over the internet; see [VideoSource].
 */
@Composable
private fun GlimpseLoop(vm: BrowserViewModel, node: VNode, progress: GlimpseProgress) {
    var found by remember(node.path) { mutableStateOf<VideoSource?>(null) }
    var aspect by remember(node.path) { mutableFloatStateOf(0f) }
    LaunchedEffect(node.path) { found = VideoSource.of(vm, node) }
    val source = found ?: return

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        GlimpsePlayer(
            source,
            progress,
            if (aspect > 0f) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize(),
        ) { aspect = it }
    }
    // Its segments are drawn by the preview, above the action bar: see VideoPreview.
}

/** The stopped frame's longest edge: sharp on a phone, and one of them held at a time. */
private const val STILL_PX = 1600

/** How long Back waits for the screen's picture before reading the frame from the file instead. */
private const val STILL_WAIT_MS = 300L
