package dev.niccc2007.filet.nearby

import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import dev.niccc2007.filet.browser.FileKind
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import dev.niccc2007.filet.ui.scrollDown

/**
 * The full dialog: the send in the middle of the screen with each file previewed before anything
 * is saved - pictures shown, video and sound played (without sound at first when that is on), text
 * and Markdown readable. Any other file shows its kind. The strip and a sideways swipe move between
 * files. `.fd` in the incoming mock.
 *
 * Nothing seen here is saved: every look streams from the sending phone and is gone with the
 * dialog. Accept is what brings the files to Filet/Received.
 */
@Composable
internal fun FullDialog(
    offer: PushOffer,
    settings: IncomingSettings,
    thumbs: Map<String, ImageBitmap>,
    onAccept: (always: Boolean) -> Unit,
    onDecline: () -> Unit,
    onClose: () -> Unit,
    onView: (Int) -> Unit,
    skipped: Set<Int> = emptySet(),
    onTick: (Int) -> Unit = {},
) {
    val colors = Filet.colors
    var always by remember(offer.id) { mutableStateOf(false) }
    val chosen = PushRules.taken(offer.files.size, skipped).size
    // Ticks only where there is a choice, and only for files the send itself listed.
    val tickable = { i: Int -> offer.files.size > 1 && i < offer.files.size }
    val peeked by rememberPeek(offer)
    val files = peeked?.map { it.file } ?: offer.files
    var index by remember(offer.id) { mutableIntStateOf(0) }
    val at = index.coerceIn(0, (files.size - 1).coerceAtLeast(0))
    var muted by remember(offer.id) { mutableStateOf(settings.muted) }
    // `.full{background:#000b}` - a tap on it declines the send, as the card's close does.
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xBB000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(280.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                // Taps on the dialog stay in it.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            val f = files.getOrNull(at)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .background(Color.Black),
            ) {
                StagePager(files.size, at, { index = it }, Modifier.fillMaxSize()) { i, current ->
                    val pf = files[i]
                    if (current) {
                        Stage(
                            offer, pf, peeked?.getOrNull(i)?.token, thumbs[pf.name], muted,
                            onView = { onView(i) },
                            modifier = Modifier.fillMaxSize(),
                            controls = true,
                        )
                    } else {
                        Still(pf, thumbs[pf.name], Modifier.fillMaxSize())
                    }
                }
                if (files.size > 1) Badge(IncomingRules.pager(at, files.size), Modifier.align(Alignment.TopStart).padding(8.dp)) {}
                if (f != null && IncomingRules.preview(f.name, f.dir).let { it == PreviewKind.VIDEO || it == PreviewKind.SOUND }) {
                    Badge(if (muted) "Muted" else "Sound on", Modifier.align(Alignment.TopEnd).padding(8.dp)) { muted = !muted }
                }
            }
            if (files.size > 1) {
                // The strip keeps the file on the stage in view as the stage moves.
                val strip = rememberLazyListState()
                LaunchedEffect(at) { strip.animateScrollToItem((at - 2).coerceAtLeast(0)) }
                LazyRow(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    state = strip,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(files) { i, file ->
                        Box {
                            PreviewTile(
                                file, thumbs[file.name],
                                Modifier
                                    .size(46.dp)
                                    .then(if (i == at) Modifier.border(2.dp, colors.accent, RoundedCornerShape(10.dp)) else Modifier)
                                    .clickable { index = i },
                            )
                            if (tickable(i)) {
                                if (i in skipped) Box(Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x77000000)))
                                ChooseTick(i !in skipped, Modifier.align(Alignment.TopStart), small = true) { onTick(i) }
                            }
                        }
                    }
                }
            }
            if (f != null) {
                Row(
                    Modifier.padding(start = 14.dp, end = 14.dp, top = if (files.size > 1) 2.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tickable(at)) {
                        ChooseTick(at !in skipped, Modifier) { onTick(at) }
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            f.name + if (f.dir) ".zip" else "",
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(IncomingRules.detail(offer.name, f) { humanSize(it) }, fontSize = 11.sp, color = colors.fg2, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogButton("Decline", primary = false, Modifier.weight(1f), onClick = onDecline)
                DialogButton(
                    IncomingRules.acceptLabel(chosen, offer.files.size, if (files.size == 1) "Accept" else "Accept all"),
                    primary = true, Modifier.weight(1f), enabled = chosen > 0,
                ) { onAccept(always) }
            }
            AlwaysTick(offer, always, Modifier.padding(start = 14.dp, top = 9.dp)) { always = it }
            Spacer(Modifier.height(14.dp))
        }
    }
}

/**
 * The file viewed over the whole screen before it is accepted: Back returns to the app. Save is
 * Accept; Open in Filet brings Filet up on the same question; Decline turns the send away.
 * `.viewer` in the incoming mock.
 */
@Composable
internal fun FullViewer(
    offer: PushOffer,
    start: Int,
    settings: IncomingSettings,
    thumbs: Map<String, ImageBitmap>,
    onClose: () -> Unit,
    onSave: () -> Unit,
    /** Null inside Filet, where there is nothing to bring up. */
    onOpenFilet: (() -> Unit)?,
    onDecline: () -> Unit,
) {
    val colors = Filet.colors
    val peeked by rememberPeek(offer)
    val files = peeked?.map { it.file } ?: offer.files
    var index by remember(offer.id, start) { mutableIntStateOf(start) }
    val at = index.coerceIn(0, (files.size - 1).coerceAtLeast(0))
    var muted by remember(offer.id) { mutableStateOf(settings.muted) }
    val f = files.getOrNull(at)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        StagePager(files.size, at, { index = it }, Modifier.fillMaxSize()) { i, current ->
            val pf = files[i]
            val room = Modifier.fillMaxSize().padding(top = 60.dp, bottom = 90.dp)
            if (current) {
                Stage(
                    offer, pf, peeked?.getOrNull(i)?.token, thumbs[pf.name], muted,
                    onView = null,
                    modifier = room,
                    controls = true,
                )
            } else {
                Still(pf, thumbs[pf.name], room)
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopStart)
                .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Back, "Back", tint = Color.White, modifier = Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onClose).padding(4.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(f?.name.orEmpty(), color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("From ${offer.name} · not saved yet", color = colors.fg2, fontSize = 11.sp)
            }
            if (files.size > 1) Text("${at + 1} / ${files.size}", color = Color.White, fontSize = 12.sp)
            if (f != null && IncomingRules.preview(f.name, f.dir).let { it == PreviewKind.VIDEO || it == PreviewKind.SOUND }) {
                Icon(
                    if (muted) FiletIcons.VolumeOff else FiletIcons.Volume, if (muted) "Sound on" else "Mute",
                    tint = Color.White,
                    modifier = Modifier.padding(start = 10.dp).size(28.dp).clip(CircleShape).clickable { muted = !muted }.padding(4.dp),
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                .navigationBarsPadding()
                .padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            ViewerAction(FiletIcons.Download, "Save", onSave)
            if (onOpenFilet != null) ViewerAction(FiletIcons.Folder, "Open in Filet", onOpenFilet)
            ViewerAction(FiletIcons.Close, "Decline", onDecline)
        }
    }
}

/**
 * The file in a small window over the app in use, so a video keeps playing while the app beneath
 * is used. Dragged by its body, resized by its corner; ✕ closes it and the square opens it full
 * screen. `.float` in the incoming mock. The window itself is moved and sized by the overlay.
 */
@Composable
internal fun FloatViewer(
    offer: PushOffer,
    start: Int,
    settings: IncomingSettings,
    thumbs: Map<String, ImageBitmap>,
    onClose: () -> Unit,
    onFull: () -> Unit,
    onMove: (dx: Float, dy: Float) -> Unit,
    onResize: (dx: Float, dy: Float) -> Unit,
) {
    val peeked by rememberPeek(offer)
    val files = peeked?.map { it.file } ?: offer.files
    val f = files.getOrNull(start.coerceIn(0, (files.size - 1).coerceAtLeast(0)))
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp))
            .dragBy(onMove),
    ) {
        if (f != null) {
            Stage(
                offer, f, peeked?.getOrNull(start)?.token, thumbs[f.name], settings.muted,
                onView = null,
                modifier = Modifier.fillMaxSize(),
                controls = false,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopStart)
                .background(Brush.verticalGradient(listOf(Color(0xBB000000), Color.Transparent)))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Close, "Close", tint = Color.White, modifier = Modifier.size(22.dp).clip(CircleShape).clickable(onClick = onClose).padding(3.dp))
            Text(f?.name.orEmpty(), color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
            Icon(FiletIcons.Expand, "Full screen", tint = Color.White, modifier = Modifier.size(22.dp).clip(CircleShape).clickable(onClick = onFull).padding(3.dp))
        }
        // `.grip`: the corner that sizes the window.
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(26.dp)
                .dragBy(onResize),
            contentAlignment = Alignment.BottomEnd,
        ) {
            Box(Modifier.padding(4.dp).size(12.dp).border(2.dp, Color(0x88FFFFFF), RoundedCornerShape(bottomEnd = 4.dp)))
        }
    }
}

/** What one file shows before it is accepted. */
@Composable
private fun Stage(
    offer: PushOffer,
    f: PushFile,
    token: String?,
    thumb: ImageBitmap?,
    muted: Boolean,
    onView: (() -> Unit)?,
    modifier: Modifier,
    controls: Boolean,
) {
    val colors = Filet.colors
    val kind = IncomingRules.preview(f.name, f.dir)
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            token == null && kind != PreviewKind.NONE -> {
                // Still asking the other phone for its files: the thumbnail, if there is one.
                if (thumb != null) Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
            kind == PreviewKind.PICTURE -> {
                val px = (LocalContext.current.resources.displayMetrics.widthPixels).coerceAtMost(2048)
                val big by produceState<ImageBitmap?>(null, offer.id, token) {
                    value = withContext(Dispatchers.IO) { IncomingPeek.picture(offer.base, offer.key, token!!, px) }
                }
                val shown = big ?: thumb
                if (shown != null) {
                    Image(
                        shown, f.name,
                        Modifier.fillMaxSize().then(if (onView != null) Modifier.clickable(onClick = onView) else Modifier),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            kind == PreviewKind.VIDEO || kind == PreviewKind.SOUND ->
                Playing(IncomingPeek.url(offer.base, offer.key, token!!), video = kind == PreviewKind.VIDEO, muted, controls, onView, art = thumb)
            kind == PreviewKind.TEXT -> {
                val text by produceState<String?>(null, offer.id, token) {
                    value = withContext(Dispatchers.IO) { IncomingPeek.text(offer.base, offer.key, token!!) }
                }
                TextPreview(text, IncomingRules.isMarkdown(f.name))
            }
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(colors.raised),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(kindIcon(f), null, tint = colors.fg2, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (f.dir) "A folder: it arrives as a zip" else "No preview for this kind of file",
                    color = colors.fg2, fontSize = 12.sp,
                )
            }
        }
    }
}

/**
 * Video or sound streamed from the sending phone, looping; without sound while [muted]. With
 * [controls], a bar that seeks by a tap or a drag, and ten-second skips either side of play.
 *
 * @param art a sound's cover, the same picture its tile shows. Bug identified here: a sound drew
 *   a note glyph on the stage while its tile in the strip showed the album art, because the art
 *   was read for the tiles and never handed to the stage.
 */
@Composable
private fun Playing(
    url: String,
    video: Boolean,
    muted: Boolean,
    controls: Boolean,
    onView: (() -> Unit)?,
    art: ImageBitmap? = null,
) {
    val context = LocalContext.current
    val colors = Filet.colors
    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            prepare()
        }
    }
    var aspect by remember(url) { mutableFloatStateOf(16f / 9f) }
    var playing by remember(url) { mutableStateOf(true) }
    var position by remember(url) { mutableLongStateOf(0L) }
    var duration by remember(url) { mutableLongStateOf(0L) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) aspect = size.width * size.pixelWidthHeightRatio / size.height
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, muted) { player.volume = if (muted) 0f else 1f }
    // Four times a second, and only while this is on screen: the track and the time.
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition.coerceAtLeast(0)
            duration = player.duration.takeIf { it > 0 } ?: 0
            playing = player.isPlaying
            delay(250)
        }
    }
    Box(
        Modifier.fillMaxSize().clickable { if (player.isPlaying) player.pause() else player.play() },
        contentAlignment = Alignment.Center,
    ) {
        if (video) {
            // Keyed on the file. Bug identified here: the view was made once and stayed attached
            // to the first file's player, so the next file's player had nowhere to draw and the
            // stage held the first file's last frame.
            androidx.compose.runtime.key(url) {
                AndroidView(
                    factory = { TextureView(it).also { v -> player.setVideoTextureView(v) } },
                    modifier = Modifier.aspectRatio(aspect),
                    onRelease = { v -> player.clearVideoTextureView(v) },
                )
            }
        } else if (art != null) {
            Image(art, null, Modifier.fillMaxSize(0.62f).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
        } else {
            Text("♫", fontSize = 44.sp, color = colors.accent)
        }
        if (controls) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                fun skip(by: Long) {
                    val to = (player.currentPosition + by).coerceIn(0L, (duration - 500L).coerceAtLeast(0L))
                    player.seekTo(to)
                    position = to
                }
                SkipButton("−10") { skip(-SKIP_MS) }
                Icon(
                    if (playing) FiletIcons.Pause else FiletIcons.Play, if (playing) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(28.dp).clip(CircleShape)
                        .clickable { if (player.isPlaying) player.pause() else player.play() }
                        .padding(6.dp),
                )
                SkipButton("+10") { skip(SKIP_MS) }
                Spacer(Modifier.width(6.dp))
                SeekBar(
                    fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                    onSeek = { share ->
                        if (duration > 0) {
                            val to = (share * duration).toLong()
                            player.seekTo(to)
                            position = to
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text("${clock(position)} / ${clock(duration)}", color = Color.White, fontSize = 11.sp)
                if (onView != null) {
                    Icon(
                        FiletIcons.Expand, "View", tint = Color.White,
                        modifier = Modifier.padding(start = 8.dp).size(20.dp).clickable(onClick = onView).padding(2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TextPreview(text: String?, markdown: Boolean) {
    val colors = Filet.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF121210))
            .scrollDown()
            .padding(12.dp),
    ) {
        if (text == null) return@Column
        for (line in IncomingRules.previewLines(text, markdown)) {
            when (line.style) {
                PreviewLine.Style.HEADING -> Text(line.text, color = Color(0xFFD9D6CF), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                PreviewLine.Style.BULLET -> Text("•  " + line.text, color = Color(0xFFD9D6CF), fontSize = 11.sp)
                PreviewLine.Style.PLAIN -> Text(line.text, color = Color(0xFFD9D6CF), fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Read only - nothing is saved until Accept.", color = colors.fg3, fontSize = 10.5.sp)
    }
}

/** A tile in the dialog's strip: the picture, or the file's kind. */
@Composable
internal fun PreviewTile(f: PushFile, art: ImageBitmap?, modifier: Modifier) {
    val colors = Filet.colors
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(colors.high), contentAlignment = Alignment.Center) {
        if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(kindIcon(f), null, tint = colors.fg2, modifier = Modifier.size(18.dp))
        if (IncomingRules.isVideo(f.name)) Icon(FiletIcons.Play, null, tint = Color.White, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier, onClick: () -> Unit) {
    Text(
        text, color = Color.White, fontSize = 11.sp,
        modifier = modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xAA000000)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun DialogButton(label: String, primary: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Filet.colors
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) colors.accent else colors.raised)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 13.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
            color = if (primary) Color(0xFF0E1418) else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ViewerAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, color = Filet.colors.fg2, fontSize = 12.sp)
    }
}

/** The offer's files with the tokens the other phone serves them by; null until it has answered. */
@Composable
private fun rememberPeek(offer: PushOffer) = produceState<List<IncomingPeek.Peeked>?>(null, offer.id) {
    value = withContext(Dispatchers.IO) { IncomingPeek.files(offer.base, offer.key) }
}

/**
 * The files of a send side by side, each on its own page: the stage follows the finger and
 * slides to the next file, and a tile tapped in the strip slides there too.
 *
 * Bug identified here: the stage was one view whose file changed when a swipe ended past a
 * threshold. Nothing moved under the finger, so a swipe read as ignored until it suddenly jumped,
 * and the view was reused across files, which is what froze the picture on the first one.
 *
 * Decision: only the settled page plays ([page] gets `current`); the page sliding in shows its
 * still until it lands. Two pages playing at once would be two sounds over each other mid-swipe.
 */
@Composable
private fun StagePager(
    count: Int,
    index: Int,
    onIndex: (Int) -> Unit,
    modifier: Modifier,
    page: @Composable (i: Int, current: Boolean) -> Unit,
) {
    if (count <= 0) return
    val pager = rememberPagerState(initialPage = index.coerceIn(0, count - 1)) { count }
    val latest by rememberUpdatedState(onIndex)
    LaunchedEffect(index) { if (index != pager.currentPage) pager.animateScrollToPage(index) }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { latest(it) } }
    HorizontalPager(state = pager, modifier = modifier, pageSpacing = 8.dp) { i ->
        page(i, i == pager.settledPage)
    }
}

/** A page that is not playing: its picture, or its kind. */
@Composable
private fun Still(f: PushFile, thumb: ImageBitmap?, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (thumb != null) {
            Image(thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Icon(kindIcon(f), null, tint = Filet.colors.fg2, modifier = Modifier.size(36.dp))
        }
    }
}

/** A ten-second step either side of play. */
@Composable
private fun SkipButton(label: String, onClick: () -> Unit) {
    Text(
        label, color = Color.White, fontSize = 11.sp,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 6.dp),
    )
}

/**
 * The preview's track: a tap seeks there, a drag seeks where it lets go and shows where it is on
 * the way. Tall enough to land a finger on, drawn thin. Its drag is its own, so the stage's
 * sideways swipe does not start from the bar.
 */
@Composable
private fun SeekBar(fraction: Float, onSeek: (Float) -> Unit, modifier: Modifier) {
    val colors = Filet.colors
    var dragging by remember { mutableStateOf<Float?>(null) }
    val latest by rememberUpdatedState(onSeek)
    val shown = dragging ?: fraction
    Box(
        modifier
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { o -> latest((o.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = (o.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        dragging?.let { latest(it) }
                        dragging = null
                    },
                    onDragCancel = { dragging = null },
                ) { change, _ ->
                    change.consume()
                    dragging = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x40FFFFFF)))
        Box(Modifier.fillMaxWidth(shown).height(3.dp).clip(RoundedCornerShape(2.dp)).background(colors.accent))
        Box(
            Modifier
                .fillMaxWidth(shown)
                .wrapContentWidth(Alignment.End),
        ) {
            Box(Modifier.size(if (dragging != null) 12.dp else 9.dp).clip(CircleShape).background(Color.White))
        }
    }
}

/** Drags reported as they happen, for the floating window's move and resize. */
private fun Modifier.dragBy(onDrag: (Float, Float) -> Unit): Modifier = composed {
    val latest = rememberUpdatedState(onDrag)
    pointerInput(Unit) {
        detectDragGestures { change, amount ->
            change.consume()
            latest.value(amount.x, amount.y)
        }
    }
}

@Composable
internal fun SideCard(
    offer: PushOffer,
    onAccept: (Boolean) -> Unit,
    onDecline: () -> Unit,
    onClose: () -> Unit,
    onView: (Int) -> Unit,
    skipped: Set<Int> = emptySet(),
    onTick: (Int) -> Unit = {},
    onChoose: () -> Unit = {},
) {
    val colors = Filet.colors
    var always by remember(offer.id) { mutableStateOf(false) }
    val thumbs = rememberThumbs(offer)
    val chosen = PushRules.taken(offer.files.size, skipped).size
    Column(
        Modifier
            .padding(end = CARD_END, bottom = cardBottom(AskLook.CARD), start = 16.dp)
            .width(CARD_W)
            .shadow(14.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(CARD_TOP, CARD_BOTTOM)))
            .border(1.dp, CARD_LINE, RoundedCornerShape(20.dp))
            .padding(12.dp),
    ) {
        CardHeading(offer, onClose)
        Row(Modifier.padding(top = 10.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val n = IncomingRules.tiles(offer.files.size)
            for (i in 0 until n) {
                val more = if (i == n - 1) IncomingRules.moreOnLast(offer.files.size) else 0
                Tile(
                    offer.files[i], thumbs[offer.files[i].name], more, Modifier.weight(1f),
                    ticked = if (offer.files.size > 1 && more == 0) i !in skipped else null,
                    onTick = { onTick(i) },
                ) { onView(i) }
            }
            // One or two files keep their tiles the size three would have.
            for (i in n until 3) Spacer(Modifier.weight(1f))
        }
        Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                IncomingRules.chosenLine(chosen, offer.files.size) ?: IncomingRules.summary(offer.files) { humanSize(it) },
                fontSize = 11.sp, color = colors.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Every file, to tick: the card shows three.
            Text(
                "Choose", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accent,
                modifier = Modifier
                    .padding(start = 6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onChoose)
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CardButton("Decline", primary = false, Modifier.weight(1f), onClick = onDecline)
            CardButton(
                IncomingRules.acceptLabel(chosen, offer.files.size, "Accept"),
                primary = true, Modifier.weight(1f), enabled = chosen > 0,
            ) { onAccept(always) }
        }
        AlwaysTick(offer, always, Modifier.padding(top = 9.dp)) { always = it }
    }
}

/**
 * "Always accept from this phone", under the buttons of every look that asks: the side card, the
 * file card and the full dialog. One composable, so the three cannot drift. Only the side card
 * had it, so a single file - which asks with the file card - could never be trusted from its ask.
 * A phone that has not paired cannot be trusted by name, so the tick is not offered for one.
 */
@Composable
internal fun AlwaysTick(offer: PushOffer, always: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    if (!offer.paired) return
    val colors = Filet.colors
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).clickable { onChange(!always) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(14.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (always) colors.accent else Color.Transparent)
                .border(1.5.dp, if (always) colors.accent else colors.fg3, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (always) Icon(FiletIcons.Check, null, tint = Color(0xFF10100F), modifier = Modifier.size(10.dp))
        }
        Spacer(Modifier.width(7.dp))
        Text("Always accept from this phone", fontSize = 11.sp, color = colors.fg2)
    }
}

/** The sender's badge and name over what it wants to send, with a close that declines: the top of both cards. */
@Composable
private fun CardHeading(offer: PushOffer, onClose: () -> Unit) {
    val colors = Filet.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0xFF9CC3D2), Color(0xFF4E7787)))),
            contentAlignment = Alignment.Center,
        ) {
            // first letter of a phone. deep
            Text(IncomingRules.initial(offer.name), color = Color(0xFF0E1418), fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(offer.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(IncomingRules.wants(offer.files.size), fontSize = 11.sp, color = colors.fg2)
        }
        Icon(
            FiletIcons.Close, "Close and decline",
            tint = colors.fg3,
            modifier = Modifier.align(Alignment.Top).size(22.dp).clip(CircleShape).clickable(onClick = onClose).padding(4.dp),
        )
    }
}

/**
 * The card for one file: the side card's frame and heading, with the file large beside its
 * name and size, and Decline or Accept.
 *
 * Decision: it replaces a one-line card that held a 40 dp tile and a lone Get. That was too small
 * to see what was coming and offered no way to say no except putting it off, while the side card
 * for several files showed both. One file now gets the same frame and the same two answers, with
 * room for the picture.
 */
@Composable
internal fun MiniCard(offer: PushOffer, onGet: (always: Boolean) -> Unit, onDecline: () -> Unit, onClose: () -> Unit, onView: (Int) -> Unit) {
    val colors = Filet.colors
    var always by remember(offer.id) { mutableStateOf(false) }
    val f = offer.files.first()
    val thumbs = rememberThumbs(offer)
    Column(
        Modifier
            .padding(end = CARD_END, bottom = cardBottom(AskLook.MINI), start = 12.dp)
            .width(CARD_W)
            .shadow(14.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(CARD_TOP, CARD_BOTTOM)))
            .border(1.dp, CARD_LINE, RoundedCornerShape(20.dp))
            .padding(12.dp),
    ) {
        CardHeading(offer, onClose)
        Row(Modifier.padding(top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Tile(f, thumbs[f.name], 0, Modifier.size(84.dp)) { onView(0) }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                // Bug identified here: a long name was cut with dots after three lines, and the line
                // under it was the name again, cut too, so the size and kind were the part lost.
                // The name now shrinks to fit and then fades, keeping its extension, as names do in
                // the lists; the line under it says how big and what kind.
                dev.niccc2007.filet.browser.ListNameText(
                    f.name + if (f.dir) ".zip" else "",
                    MaterialTheme.colorScheme.onSurface,
                    startSp = 13f,
                    lines = 3,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    IncomingRules.detail(offer.name, f) { humanSize(it) },
                    fontSize = 11.sp, color = colors.fg2, maxLines = 2,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CardButton("Decline", primary = false, Modifier.weight(1f), onClick = onDecline)
            CardButton("Accept", primary = true, Modifier.weight(1f)) { onGet(always) }
        }
        AlwaysTick(offer, always, Modifier.padding(top = 9.dp)) { always = it }
    }
}

@Composable
internal fun CardButton(label: String, primary: Boolean, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Filet.colors
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) colors.accent else colors.raised)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 13.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
            color = if (primary) Color(0xFF0E1418) else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** `.th`: the picture when the sender gave one, else the file's kind; ▶ on a video, "+N" for the rest. */
@Composable
internal fun Tile(
    f: PushFile,
    art: ImageBitmap?,
    more: Int,
    modifier: Modifier,
    eye: Boolean = true,
    /** Whether the file is ticked to be taken; null where there is nothing to choose. */
    ticked: Boolean? = null,
    onTick: () -> Unit = {},
    onView: () -> Unit,
) {
    val colors = Filet.colors
    // A tap views the file before anything is saved (`.th .eye` in the mock). A folder has
    // nothing to show until it arrives; the tile standing for the rest opens on its own file,
    // and the viewer swipes on from there.
    val viewable = IncomingRules.preview(f.name, f.dir) != PreviewKind.NONE || more > 0
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.high)
            .then(if (viewable) Modifier.clickable(onClick = onView) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val icon = if (f.dir) FiletIcons.Folder else FileKind.of(VNode(VPath.of("local", "/" + f.name), isDir = false, size = f.size, mtime = 0)).icon
            Icon(icon, null, tint = colors.fg2, modifier = Modifier.size(18.dp))
        }
        if (more == 0 && IncomingRules.isVideo(f.name)) {
            Icon(FiletIcons.Play, null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        if (ticked == false) Box(Modifier.fillMaxSize().background(Color(0x77000000)))
        if (ticked != null) ChooseTick(ticked, Modifier.align(Alignment.TopStart), small = true, onToggle = onTick)
        if (more > 0) {
            Box(Modifier.fillMaxSize().background(Color(0xAA000000)), contentAlignment = Alignment.Center) {
                Text("+$more", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 13.sp)
            }
        } else if (eye && viewable) {
            Text(
                "View",
                fontSize = 9.sp, color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/**
 * A file's tick in a send: the ticked files are the ones Accept takes. Every file starts ticked,
 * so a send nobody touched is taken whole. [small] is the corner of a tile, with the touch area
 * kept larger than the circle drawn.
 */
@Composable
internal fun ChooseTick(on: Boolean, modifier: Modifier, small: Boolean = false, onToggle: () -> Unit) {
    val colors = Filet.colors
    val dot = if (small) 17.dp else 20.dp
    Box(
        modifier
            .clip(CircleShape)
            .clickable(onClick = onToggle)
            .padding(if (small) 4.dp else 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(dot)
                .clip(CircleShape)
                .background(if (on) colors.accent else Color(0x99000000))
                .border(1.5.dp, if (on) colors.accent else Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(FiletIcons.Check, "Ticked", tint = Color(0xFF10100F), modifier = Modifier.size(dot * 0.65f))
        }
    }
}

/** Thumbnails asked of the sending phone, by file name; empty until they arrive. */
@Composable
internal fun rememberThumbs(offer: PushOffer): Map<String, ImageBitmap> {
    val px = (64 * LocalContext.current.resources.displayMetrics.density).roundToInt()
    // Bug identified here: the first three files were asked for once, all together, when the card
    // came up. An ask that failed - the sending phone a moment behind its own offer, or the network
    // waking - left every tile bare until View, which asked again and found them. Now each file the
    // sender can preview is asked for in the order shown and appears as it arrives, and the asks
    // that did not get through are made again; a file the sender has no preview of is not.
    val state = produceState<Map<String, ImageBitmap>>(emptyMap(), offer.id) {
        var left = offer.files.filter { !it.dir && IncomingRules.hasThumb(it.name) }.map { it.name }.distinct().take(MAX_THUMBS)
        // the thumbnail might come. it might not
        for (wait in THUMB_RETRY_MS) {
            if (left.isEmpty()) break
            delay(wait)
            val tokens = withContext(Dispatchers.IO) { IncomingPeek.files(offer.base, offer.key) }
                ?.associate { it.file.name to it.token } ?: continue
            val failed = ArrayList<String>()
            for (name in left) {
                val token = tokens[name] ?: continue
                when (val a = withContext(Dispatchers.IO) { IncomingPeek.thumb(offer.base, offer.key, token, px) }) {
                    is IncomingPeek.Thumb.Got -> value = value + (name to a.bitmap)
                    IncomingPeek.Thumb.NONE -> Unit
                    IncomingPeek.Thumb.FAILED -> failed += name
                }
            }
            left = failed
        }
    }
    return state.value
}

/** Asked again after these waits when an ask did not get through; the first is at once. */
private val THUMB_RETRY_MS = longArrayOf(0, 1_500, 4_000)

/** A send of hundreds of pictures is not asked for hundreds of thumbnails before any answer. */
private const val MAX_THUMBS = 30

/** The cards' width and the room they leave around them, shared with where a floating viewer opens. */
internal val CARD_W = 256.dp
internal val CARD_END = 8.dp
internal fun cardBottom(look: AskLook) = if (look == AskLook.MINI) 12.dp else 16.dp

/** The card's ground: drawn dark whatever the theme, since it floats over apps of any colour. */
internal val CARD_TOP = Color(0xFF22262A)
internal val CARD_BOTTOM = Color(0xFF1C1F21)
internal val CARD_LINE = Color(0xFF39444A)

private fun kindIcon(f: PushFile) =
    if (f.dir) FiletIcons.Folder else FileKind.of(VNode(VPath.of("local", "/" + f.name), isDir = false, size = f.size, mtime = 0)).icon

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private const val SKIP_MS = 10_000L
