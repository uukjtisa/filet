package dev.niccc2007.filet.stage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.handlers.AnimatedFrame
import dev.niccc2007.filet.handlers.AnimatedPicture
import dev.niccc2007.filet.handlers.FfmpegDecoders
import dev.niccc2007.filet.handlers.VideoEngine
import dev.niccc2007.filet.handlers.VideoEngines
import dev.niccc2007.filet.handlers.VideoLadder
import dev.niccc2007.filet.media.JpegOrientation
import dev.niccc2007.filet.media.Thumbnails
import dev.niccc2007.filet.media.upright
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The file behind a tile, read once per path: null while reading, [Found.node] null when it is gone. */
internal class Found(val node: VNode?)

@Composable
internal fun rememberFound(vm: BrowserViewModel, path: String): Found? {
    var found by remember(path) { mutableStateOf<Found?>(null) }
    LaunchedEffect(path) {
        val node = withContext(Dispatchers.IO) {
            runCatching { vm.vfs.stat(VPath.parse(path)) }.getOrNull()?.takeIf { !it.isDir }
        }
        found = Found(node)
    }
    return found
}

/**
 * A video on the Stage. While [live] it plays through a texture engine (see
 * [VideoEngine.Output.TEXTURE]); otherwise it shows the frame it stopped on, or its thumbnail,
 * and when it is [waiting] for the phone's limit it says so.
 */
@Composable
internal fun VideoTile(
    vm: BrowserViewModel,
    tile: StageTile,
    players: StagePlayers,
    live: Boolean,
    waiting: Boolean,
    limit: Int,
    volume: Float,
    modifier: Modifier = Modifier,
    onEnded: () -> Unit = {},
) {
    val context = LocalContext.current
    val found = rememberFound(vm, tile.path)
    val node = found?.node
    var uri by remember(tile.path) { mutableStateOf<Uri?>(null) }
    var failed by remember(tile.path) { mutableStateOf(false) }
    LaunchedEffect(node) {
        if (node != null) uri = runCatching { vm.localUriFor(node) }.getOrNull() ?: run { failed = true; null }
    }
    val now by rememberUpdatedState(tile)
    val vol by rememberUpdatedState(volume)
    val ended by rememberUpdatedState(onEnded)

    Box(modifier.background(Color.Black)) {
        val u = uri
        when {
            found != null && node == null -> MissingFace()
            failed -> NoteFace("This video could not be played here.")
            live && u != null -> {
                var rung by remember(tile.id) { mutableStateOf(VideoEngines.firstRung(context)) }
                val tried = remember(tile.id) { HashSet<dev.niccc2007.filet.handlers.VideoRung>() }
                var prepared by remember(tile.id, rung) { mutableStateOf(false) }
                key(rung) {
                    AndroidView(
                        factory = { ctx ->
                            tried += rung
                            lateinit var engine: VideoEngine
                            val events = object : VideoEngine.Events {
                                override fun onPrepared(info: VideoEngine.Prepared) {
                                    val t = now
                                    players.durations[t.id] = info.durationMs
                                    engine.looping = t.loop
                                    engine.setFill(t.fill)
                                    engine.setVolume(vol, vol)
                                    if (t.speed != 1f) runCatching { engine.setSpeed(t.speed, 1f) }
                                    val at = players.positions[t.id] ?: t.positionMs
                                    if (at > 0) engine.seekExactly(at)
                                    if (t.playing) engine.start()
                                    prepared = true
                                }

                                override fun onCompletion() {
                                    if (!now.loop) ended()
                                }

                                override fun onError(what: Int, extra: Int) {
                                    val next = VideoLadder.offers(rung, FfmpegDecoders.available, engine.pictureByFfmpeg)
                                        .firstOrNull { it !in tried }
                                    if (next != null) rung = next else failed = true
                                }

                                override fun onFirstFrame() {
                                    players.frames.remove(now.id)
                                }

                                override fun onSeekDone() {}
                            }
                            engine = VideoEngines.open(ctx, u, events, rung, VideoEngine.Output.TEXTURE)
                            players.engines[tile.id] = engine
                            engine.picture
                        },
                        onRelease = { view -> players.release(tile.id, view as? TextureView) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                LaunchedEffect(prepared, tile.playing) {
                    if (!prepared) return@LaunchedEffect
                    val e = players.engines[tile.id] ?: return@LaunchedEffect
                    if (tile.playing) e.start() else e.pause()
                }
                LaunchedEffect(prepared, volume) {
                    if (prepared) players.engines[tile.id]?.setVolume(volume, volume)
                }
                LaunchedEffect(prepared, tile.loop) {
                    if (prepared) players.engines[tile.id]?.looping = tile.loop
                }
                LaunchedEffect(prepared, tile.fill) {
                    if (prepared) players.engines[tile.id]?.setFill(tile.fill)
                }
                LaunchedEffect(prepared, tile.speed) {
                    if (prepared) runCatching { players.engines[tile.id]?.setSpeed(tile.speed, 1f) }
                }
                // A frame kept from before is shown until the engine draws its own.
                players.frames[tile.id]?.let { StillFace(it, tile.fill) }
            }
            else -> {
                val frame = players.frames[tile.id]
                if (frame != null) StillFace(frame, tile.fill)
                else if (node != null) ThumbFace(vm, node, tile.fill)
                if (waiting) WaitingFace(limit)
            }
        }
    }
}

/** A picture on the Stage, decoded at about the size it is shown; a GIF or WebP that moves, moves. */
@Composable
internal fun PictureTile(vm: BrowserViewModel, tile: StageTile, modifier: Modifier = Modifier) {
    val found = rememberFound(vm, tile.path)
    val node = found?.node
    val density = LocalDensity.current.density
    // Decoded again only when the tile's size crosses a power of two, not on every frame of a pinch.
    val want = (maxOf(tile.w, tile.h) * density * 1.5f).toInt().coerceIn(256, 2048)
    val edge = Integer.highestOneBit(want).coerceAtLeast(256) * 2
    var still by remember(tile.path) { mutableStateOf<ImageBitmap?>(null) }
    var moving by remember(tile.path) { mutableStateOf<android.graphics.drawable.Drawable?>(null) }
    var failed by remember(tile.path) { mutableStateOf(false) }
    LaunchedEffect(node, edge) {
        if (node == null) return@LaunchedEffect
        // decode it small. it's one tile
        val bmp = withContext(Dispatchers.IO) { runCatching { decodePicture(vm, node, edge.coerceAtMost(2048)) }.getOrNull() }
        if (bmp != null) still = bmp.asImageBitmap() else if (still == null) failed = true
    }
    LaunchedEffect(node) {
        if (node == null) return@LaunchedEffect
        if (!AnimatedPicture.wanted(node.path.name.substringAfterLast('.', ""), android.os.Build.VERSION.SDK_INT, node.size)) return@LaunchedEffect
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return@LaunchedEffect
        moving = withContext(Dispatchers.IO) {
            runCatching { AnimatedPicture.decode(vm.openRead(node).use { it.readBytes() }, 1024) }.getOrNull()
        }
    }
    Box(modifier.background(Color.Black)) {
        val m = moving
        val s = still
        when {
            found != null && node == null -> MissingFace()
            m != null -> AnimatedFrame(m, Modifier.fillMaxSize())
            s != null -> Image(s, null, Modifier.fillMaxSize(), contentScale = if (tile.fill) ContentScale.Crop else ContentScale.Fit)
            failed -> NoteFace("This picture could not be read.")
        }
    }
}

/** The picture at [node], its long edge at most [edge], turned upright. */
private suspend fun decodePicture(vm: BrowserViewModel, node: VNode, edge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val orientation = vm.openRead(node).use { input ->
        val head = JpegOrientation.head(input)
        BitmapFactory.decodeStream(java.io.SequenceInputStream(head.inputStream(), input), null, bounds)
        JpegOrientation.read(head)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= edge || bounds.outHeight / (sample * 2) >= edge) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return vm.openRead(node).use { BitmapFactory.decodeStream(it, null, opts) }?.upright(orientation)
}

/** Width over height of a picture or video, for a new tile's shape. Null when it cannot be read. */
internal suspend fun aspectOf(vm: BrowserViewModel, node: VNode, kind: TileKind): Float? = withContext(Dispatchers.IO) {
    runCatching {
        when (kind) {
            TileKind.PICTURE -> {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val orientation = vm.openRead(node).use { input ->
                    val head = JpegOrientation.head(input)
                    BitmapFactory.decodeStream(java.io.SequenceInputStream(head.inputStream(), input), null, bounds)
                    JpegOrientation.read(head)
                }
                val sideways = JpegOrientation.transformOf(orientation).sideways
                val w = if (sideways) bounds.outHeight else bounds.outWidth
                val h = if (sideways) bounds.outWidth else bounds.outHeight
                if (w > 0 && h > 0) w.toFloat() / h else null
            }
            TileKind.VIDEO -> {
                val uri = vm.localUriFor(node) ?: return@runCatching null
                val r = android.media.MediaMetadataRetriever()
                try {
                    if (uri.scheme == "http" || uri.scheme == "https") r.setDataSource(uri.toString(), HashMap())
                    else r.setDataSource(vm.vfs.osPath(node.path) ?: uri.path)
                    val w = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    val h = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val turn = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    val sideways = turn % 180 != 0
                    val sw = if (sideways) h else w
                    val sh = if (sideways) w else h
                    if (sw > 0 && sh > 0) sw.toFloat() / sh else null
                } finally {
                    runCatching { r.release() }
                }
            }
            TileKind.SONG -> null
        }
    }.getOrNull()
}

@Composable
private fun StillFace(frame: ImageBitmap, fill: Boolean) {
    Image(frame, null, Modifier.fillMaxSize(), contentScale = if (fill) ContentScale.Crop else ContentScale.FillBounds)
}

@Composable
private fun ThumbFace(vm: BrowserViewModel, node: VNode, fill: Boolean) {
    val context = LocalContext.current
    var thumb by remember(node.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(node.path) {
        thumb = Thumbnails.load(context, vm.vfs, node.path, node.size, node.mtime, 512, shape = Thumbnails.Shape.WHOLE)?.asImageBitmap()
    }
    thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = if (fill) ContentScale.Crop else ContentScale.Fit) }
}

/** A dimmed cover over a video that is waiting for the phone's limit. Drawn at the tile's size. */
@Composable
private fun WaitingFace(limit: Int) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).padding(8.dp), contentAlignment = Alignment.Center) {
        Text(
            "Paused. This phone plays $limit videos at once. Tap to play this one instead.",
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** A tile whose file was moved or deleted: kept in place, dimmed, never dropped. */
@Composable
internal fun MissingFace() {
    Column(
        Modifier.fillMaxSize().background(Color(0xFF151513)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(FiletIcons.Warn, null, tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
        Text("Missing", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
    }
}

@Composable
private fun NoteFace(text: String) {
    Box(Modifier.fillMaxSize().background(Color(0xFF151513)).padding(8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, textAlign = TextAlign.Center)
    }
}

/**
 * A song on the Stage: the slim bar, with its cover, its name, a seek line, play, Loop, Mute and
 * its ⋮. It plays through the same engine as the videos, with no picture, and never through the
 * music player's queue, notification or mini player (the spec's decision 14). It never counts
 * against the phone's limit: sound is not decoded by the video decoders.
 *
 * While not [live] (the Stage is paused as a whole, or covered) its engine is let go and where it
 * had got to is kept, as a video's is.
 */
@Composable
internal fun SongTile(
    vm: BrowserViewModel,
    tile: StageTile,
    players: StagePlayers,
    live: Boolean,
    volume: Float,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit = {},
    onLoop: () -> Unit = {},
    onMute: () -> Unit = {},
    onMenu: () -> Unit = {},
    onEnded: () -> Unit = {},
) {
    val context = LocalContext.current
    val found = rememberFound(vm, tile.path)
    val node = found?.node
    var uri by remember(tile.path) { mutableStateOf<Uri?>(null) }
    LaunchedEffect(node) { if (node != null) uri = runCatching { vm.localUriFor(node) }.getOrNull() }
    val now by rememberUpdatedState(tile)
    val vol by rememberUpdatedState(volume)
    val ended by rememberUpdatedState(onEnded)
    val u = uri
    if (u != null && live) {
        var prepared by remember(tile.id) { mutableStateOf(false) }
        androidx.compose.runtime.DisposableEffect(u) {
            lateinit var engine: VideoEngine
            val events = object : VideoEngine.Events {
                override fun onPrepared(info: VideoEngine.Prepared) {
                    val t = now
                    players.durations[t.id] = info.durationMs
                    engine.looping = t.loop
                    engine.setVolume(vol, vol)
                    if (t.speed != 1f) runCatching { engine.setSpeed(t.speed, 1f) }
                    val at = players.positions[t.id] ?: t.positionMs
                    if (at > 0) engine.seekExactly(at)
                    if (t.playing) engine.start()
                    prepared = true
                }

                override fun onCompletion() {
                    if (!now.loop) ended()
                }

                override fun onError(what: Int, extra: Int) {}
                override fun onFirstFrame() {}
                override fun onSeekDone() {}
            }
            engine = VideoEngines.open(context, u, events, dev.niccc2007.filet.handlers.VideoRung.MEDIA3, VideoEngine.Output.TEXTURE)
            players.engines[tile.id] = engine
            onDispose {
                prepared = false
                players.release(tile.id, null)
            }
        }
        LaunchedEffect(prepared, tile.playing) {
            if (!prepared) return@LaunchedEffect
            players.engines[tile.id]?.let { if (tile.playing) it.start() else it.pause() }
        }
        LaunchedEffect(prepared, volume) { if (prepared) players.engines[tile.id]?.setVolume(volume, volume) }
        LaunchedEffect(prepared, tile.loop) { if (prepared) players.engines[tile.id]?.looping = tile.loop }
        LaunchedEffect(prepared, tile.speed) { if (prepared) runCatching { players.engines[tile.id]?.setSpeed(tile.speed, 1f) } }
    }
    var cover by remember(tile.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(node) {
        if (node != null) {
            cover = runCatching { Thumbnails.load(context, vm.vfs, node.path, node.size, node.mtime, 128) }.getOrNull()?.asImageBitmap()
        }
    }
    val position = rememberPosition(players, tile.id, tile.playing && live)
    val duration = players.durations[tile.id] ?: 0L
    val ink = Color.White.copy(alpha = 0.92f)
    Box(modifier.background(Color(0xFF1C2328))) {
        if (found != null && node == null) {
            MissingFace()
        } else {
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxSize().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(32.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).background(Color(0xFF34505C)),
                    contentAlignment = Alignment.Center,
                ) {
                    val c = cover
                    if (c != null) {
                        Image(c, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(FiletIcons.Audio, null, tint = ink.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                    }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        VPath.parse(tile.path).name.substringBeforeLast("."),
                        color = ink,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    SeekLine(
                        fraction = if (duration > 0) position / duration.toFloat() else 0f,
                        onSeek = { f -> if (duration > 0) players.seek(tile.id, (f * duration).toLong()) },
                    )
                }
                SmallButton(if (tile.playing) FiletIcons.Pause else FiletIcons.PlaySolid, if (tile.playing) "Pause" else "Play", ink, onToggle)
                SmallButton(FiletIcons.Repeat, "Loop", if (tile.loop) dev.niccc2007.filet.ui.theme.Filet.colors.accent else ink.copy(alpha = 0.45f), onLoop)
                SmallButton(if (tile.muted) FiletIcons.VolumeOff else FiletIcons.Volume, if (tile.muted) "Unmute" else "Mute", ink, onMute)
                SmallButton(FiletIcons.More, "More", ink, onMenu)
            }
        }
    }
}

/** Where [id] is now, read four times a second while it plays. */
@Composable
internal fun rememberPosition(players: StagePlayers, id: String, playing: Boolean): Float {
    var at by remember(id) { mutableStateOf((players.position(id) ?: 0L).toFloat()) }
    LaunchedEffect(id, playing) {
        while (true) {
            at = (players.position(id) ?: 0L).toFloat()
            if (!playing) break
            kotlinx.coroutines.delay(250)
        }
    }
    return at
}

/** A thin line showing how far through, that a tap or a drag along it moves. */
@Composable
internal fun SeekLine(fraction: Float, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    val accent = dev.niccc2007.filet.ui.theme.Filet.colors.accent
    val seek = rememberUpdatedState(onSeek)
    androidx.compose.foundation.Canvas(
        modifier
            .fillMaxWidth()
            .height(14.dp)
            .pointerInput(Unit) {
                detectTapGestures { p -> seek.value((p.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    seek.value((change.position.x / size.width).coerceIn(0f, 1f))
                }
            },
    ) {
        val y = size.height / 2f
        val h = 3.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(h / 2f)
        drawRoundRect(Color.White.copy(alpha = 0.25f), androidx.compose.ui.geometry.Offset(0f, y - h / 2f), androidx.compose.ui.geometry.Size(size.width, h), r)
        drawRoundRect(
            accent,
            androidx.compose.ui.geometry.Offset(0f, y - h / 2f),
            androidx.compose.ui.geometry.Size(size.width * fraction.coerceIn(0f, 1f), h),
            r,
        )
    }
}

/** One of a tile control row's buttons. */
@Composable
internal fun SmallButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Icon(
        icon,
        label,
        tint = tint,
        modifier = Modifier.size(30.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onClick).padding(6.dp),
    )
}

/** "0:41 / 1:48". */
internal fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
