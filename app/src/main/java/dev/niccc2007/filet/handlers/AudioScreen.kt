package dev.niccc2007.filet.handlers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.withContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.playback.Medium
import dev.niccc2007.filet.playback.PlayerFace
import dev.niccc2007.filet.playback.Playlists
import dev.niccc2007.filet.playback.Repeat
import dev.niccc2007.filet.playback.BeatMap
import dev.niccc2007.filet.playback.ScratchEngine
import dev.niccc2007.filet.playback.tracksOf
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The music player, in four faces.
 *
 * The cover art is the screen, the track has a name and an artist rather than a filename, the
 * bar can be scrubbed, and the folder it was opened from is a queue you can see and move
 * around in.
 *
 * ## This screen does not own the player
 *
 * It used to. Eleven `remember(node.path)` variables and a `MediaPlayer` held in a
 * `DisposableEffect` that released it - so closing the screen stopped the music and there was
 * no way to put a queue in the background. The player is now `graph.playback`, which outlives
 * every composition, and this file draws it.
 *
 * What that changes about reading the code: nothing here decides anything. A press calls a
 * method on the player and the new state arrives back through the flow, which is also what the
 * strip above the bottom bar and the notification do. Three surfaces, one source, no copies to
 * fall out of step.
 *
 * The one piece of state that stays local is the scrub handle. A drag in progress belongs to
 * the finger doing it, and committing every intermediate value would make the player chase it.
 *
 * ## And it does not own its own controls either
 *
 * Every piece a face draws - the top bar, the artwork, the title block, the scrub, the
 * transport, the chips, the queue - is a composable in `PlayerParts.kt`. A face here is a
 * dozen lines of arrangement. That is the only thing that makes four of them affordable: the
 * fourth copy of a transport row is the one that silently stops matching the other three.
 */

/**
 * The player stands on the dark side of the palette in every theme. Its backdrop, mist and glow
 * are drawn for a dark ground: over the light theme's ground they read as a grey haze. Only the
 * backdrop and what is drawn on it change; the queue sheet, the save dialog and the continue
 * card are the app's own surfaces and keep the app's theme.
 */
@Composable
fun AudioScreen(vm: BrowserViewModel, node: VNode) {
    val app = dev.niccc2007.filet.ui.theme.rememberKeptTheme()
    dev.niccc2007.filet.ui.theme.DarkGround(
        dev.niccc2007.filet.ui.theme.LocalPaletteSpec.current.dark.scheme.background,
    ) { AudioScreenOnDark(vm, node, app) }
}

@Composable
private fun AudioScreenOnDark(vm: BrowserViewModel, node: VNode, app: dev.niccc2007.filet.ui.theme.KeptTheme) {
    val playback = vm.playback
    // Without the position - see `Playback.status`. This screen and every face under it used
    // to recompose five times a second off the position ticker, to move one bar and two
    // clocks. Those read [position] themselves now; everything else changes on a real event.
    val state by dev.niccc2007.filet.playback.rememberStatus(playback)
    val position = dev.niccc2007.filet.playback.rememberPosition(playback)
    val art by playback.art.collectAsStateWithLifecycle()
    val source by playback.source.collectAsStateWithLifecycle()
    val colors = Filet.colors
    // The music player opened full keeps the screen on while a song plays. The small player and
    // playing in the background are not this screen, so they leave the phone's timeout alone.
    dev.niccc2007.filet.ui.KeepScreenOn(
        dev.niccc2007.filet.ui.ScreenAwake.wanted(dev.niccc2007.filet.ui.ScreenAwake.Where.MEDIA_PLAYER, state.playing),
    )
    // Inside a run - a video of the run held as sound - the disc's and the bar's drags are this
    // screen's own, so the run's swipe is held while it is up. It was the run's to hold before
    // the video screen held its own; see HoldRunSwipe.
    HoldRunSwipe(true)

    // Opening the folder as a queue, once.
    //
    // Keyed on the node, and `play` itself is a no-op when it is already on this track - so
    // coming back to the screen from the strip does not restart what is playing. That matters:
    // a view that reloads the player when it opens would have reproduced the reported bug
    // through a different door.
    LaunchedEffect(node.path) {
        if (playback.isCurrent(node.path.toString())) return@LaunchedEffect
        val siblings = vm.siblingsOf(node)
        val q = audioQueue(siblings, node, vm.sortAt(node.path))
        playback.play(tracksOf(q.items), q.index, from = folderContext(node.path))
    }

    val face = PlayerFace.of(vm.prefs.playerFace.collectAsStateWithLifecycle().value)
    val uninterrupted by vm.prefs.musicUninterrupted.collectAsStateWithLifecycle()
    // The background glow has no switch any more - it is what the player looks like, and
    // `glowStrength` is the question worth asking about it. Kept as a named constant rather
    // than inlined at thirty call sites, so the places that still ASK about it stay findable.
    val glow = true
    // The disc's own glow does have one, and only a face with a disc offers it. See
    // `PlayerFace.hasDiscGlow`.
    val discGlow by vm.prefs.discGlow.collectAsStateWithLifecycle()
    val scratchAudio by vm.prefs.scratchAudio.collectAsStateWithLifecycle()
    // The pulse belongs to the glow and is read through it.
    //
    // The pulse IS the glow answering the music, so with the glow off there is nothing for a
    // beat to move - and a switch left on while doing nothing is worse than one that is not
    // offered. It is therefore a sub-setting rather than a sibling, here and in the panel
    // and in Settings.
    // And on the FACE. Classic is deliberately the flat one, and the other three ambient
    // faces each have something for a beat to move - see `PlayerFace.pulses`. A switch that
    // is on while the face it is looking at cannot answer it is the ambiguity this removes.
    val beatPulse = vm.prefs.beatPulse.collectAsStateWithLifecycle().value &&
        glow && face.pulses
    // ONE number for how bright the glow is. The three named steps are stops on it -
    // see `glowScale` for why this is not the same question as how hard a beat swings it.
    val glowStrength by vm.prefs.glowStrength.collectAsStateWithLifecycle()
    val glowScale = dev.niccc2007.filet.playback.glowScale(glowStrength)
    // The coloured background's own strength, which is a DIFFERENT question from how bright
    // the mist round the disc is. One slider used to answer both, which is why it appeared on
    // looks that draw no disc and changed something nobody could point at.
    val vibrancyPos = vm.prefs.vibrancy.collectAsStateWithLifecycle().value
    val vibrance = dev.niccc2007.filet.playback.vibranceScale(vibrancyPos)
    val discTurn by vm.prefs.discTurnMs.collectAsStateWithLifecycle()
    val speed by playback.speed.collectAsStateWithLifecycle()
    val sleepAt by playback.sleepAt.collectAsStateWithLifecycle()
    // The player's, not the setting's: a remembered track plays at its own pitch.
    val pitch by playback.pitch.collectAsStateWithLifecycle()
    val maxSpeed by playback.maxSpeedFlow.collectAsStateWithLifecycle()
    // The heart's list. It used to be Bookmarks, which is a list of PLACES shown beside
    // folders and shortcuts - so hearting a song put a file somewhere you cannot press
    // play. Favourites is a playlist, which is the thing a heart is for.
    val lists by vm.playlists.items.collectAsStateWithLifecycle()

    val track = state.current
    val isVideo = track?.medium == Medium.VIDEO

    /**
     * The path of what is playing NOW, which after one press of next is not [node].
     *
     * Everything on this screen that acts on "this track" - the heart, add to a playlist -
     * has to read this and not the node the screen was opened with. A track id IS its path;
     * see `tracksOf`.
     */
    val livePath = remember(track?.id, node.path) {
        track?.id?.let { id ->
            runCatching { dev.niccc2007.filet.vfs.VPath.parse(id) }.getOrNull()
        } ?: node.path
    }

    /** Where the handle is while it is being dragged, or null when it is not. */
    var scrubTo by remember { mutableStateOf<Long?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var saveQueue by remember { mutableStateOf(false) }
    // Apply's question, when songs would leave or join the playlist; an order alone applies at once.
    var applyAsk by remember { mutableStateOf<dev.niccc2007.filet.playback.QueueEdit.Plan?>(null) }
    // The playlist the queue came from, by its name now: renamed since, it still says the right one.
    val queueList = remember(state.fromId, lists) { state.fromId?.let { id -> lists.firstOrNull { it.id == id } } }
    val queueNote by vm.queueNote.collectAsStateWithLifecycle()
    // A function, read by the bar that draws it. See `PlayerScrub`.
    val shownPosition: () -> Long = remember { { scrubTo ?: position.value } }
    val queuePosition: () -> Long = remember { { position.value } }
    val parts = rememberMusicParts(vm, livePath, state.repeat, queuePosition)

    /**
     * The colour borrowed from the artwork, and the one to draw on top of it.
     *
     * The theme accent whenever the artwork has no colour worth taking - see `ArtPalette`
     * for why a sampled colour has a contrast floor forced onto it before it gets here.
     * Classic keeps the theme accent on purpose: a face whose whole point is that it does
     * not react to the artwork should not have reacting controls.
     */
    val artTint = dev.niccc2007.filet.playback.rememberArtPalette(
        art = if (face.ambient) art else null,
        fallback = colors.accent,
        onFallback = MaterialTheme.colorScheme.onPrimary,
    )
    val (tint, onTint, tintFromArt) = artTint

    // Recomputed once a minute, not once a frame: the chip shows whole minutes and the player
    // already recomposes five times a second off the position ticker.
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(sleepAt) {
        while (sleepAt > 0L) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(5_000L)
        }
    }
    val sleepLeft = sleepMinutesLeft(sleepAt, now)

    /**
     * The track's samples, read once for the whole screen.
     *
     * Hoisted out of the Halo face, which is where it used to live - and that was why the
     * pulse did nothing on the other faces: the glow on all five was wired to answer a beat,
     * and only one of them ever loaded one. See `rememberTrackBeat`.
     */
    val beat = dev.niccc2007.filet.playback.rememberTrackBeat(
        source = source,
        pulse = beatPulse,
        record = scratchAudio && face.hasDisc,
    )
    /**
     * ONE envelope for the whole screen.
     *
     * So the backdrop, the ring, the veil and the strip beat together rather than each
     * keeping its own clock a frame apart. See `rememberBeatSignal`.
     */
    // Which beats fire. Not the same control as depth: see `PULSE_SENSE`.
    val pulseSenseGain by vm.prefs.pulseSense.collectAsStateWithLifecycle()
    // This track's own beat correction, 0 unless it was set for it. See `BeatNudge`.
    val nudgeContext = LocalContext.current
    val nudges = dev.niccc2007.filet.playback.BeatNudges.of(nudgeContext)
    // Kept under the song's sound, as its beat map is, so a rename does not lose it.
    val nudgeKey by androidx.compose.runtime.produceState<String?>(null, source, track?.id) {
        value = null // not the last song's while this one's is worked out
        value = withContext(kotlinx.coroutines.Dispatchers.IO) { nudges.keyFor(nudgeContext, source, track?.id) }
    }
    val nudge by remember(nudgeKey) { nudges.of(nudgeKey) }
        .collectAsStateWithLifecycle(nudges.nudgeOf(nudgeKey))
    val signal = dev.niccc2007.filet.playback.rememberBeatSignal(
        beats = beat.map,
        playback = playback,
        on = beatPulse,
        playing = state.playing,
        sensitivity = pulseSenseGain,
        nudgeMs = nudge,
    )
    val beating = if (beatPulse && beat.map != null) signal else null

    val folderLine = remember(node.path) { folderContext(node.path) }

    val title = track?.title ?: node.name
    val sub = buildString {
        val tags = listOfNotNull(track?.artist, track?.album).joinToString("  ·  ")
        append(tags.ifEmpty { node.path.parent?.name.orEmpty() })
        // Said out loud, because the screen otherwise claims to be a music player holding a
        // video. The way back to the picture is in the same breath - this screen is the one
        // thing that cannot show it, and the file list is no longer on screen to go through.
        if (isVideo) {
            if (isNotEmpty()) append("  ·  ")
            append("playing as audio")
        }
    }

    val ctx = PlayerCtx(
        vm = vm,
        node = node,
        playback = playback,
        state = state,
        art = art,
        source = source,
        isVideo = isVideo,
        livePath = livePath,
        face = face,
        tint = tint,
        onTint = onTint,
        tintFromArt = tintFromArt,
        artTint = artTint,
        uninterrupted = uninterrupted,
        glow = glow,
        discGlow = discGlow,
        glowScale = glowScale,
        vibrance = vibrance,
        vibrancyPos = vibrancyPos,
        glowStrength = glowStrength,
        discTurn = discTurn,
        scratch = scratchAudio,
        pulse = beatPulse,
        nudge = nudge,
        onNudge = { delta -> nudgeKey?.let { nudges.add(it, delta) } },
        onNudgeReset = { nudgeKey?.let { nudges.set(it, 0) } },
        signal = beating,
        ready = beat.ready,
        pulseSense = dev.niccc2007.filet.playback.sensePosition(pulseSenseGain),
        pulseDepth = vm.prefs.pulseDepth.collectAsStateWithLifecycle().value,
        waveGap = vm.prefs.waveGap.collectAsStateWithLifecycle().value,
        speed = speed,
        sleepLeft = sleepLeft,
        maxSpeed = maxSpeed,
        pitch = pitch,
        bookmarked = lists.firstOrNull { it.id == Playlists.FAVOURITES }
            ?.contains(livePath) == true,
        title = title,
        sub = sub,
        folderLine = folderLine,
        shownPosition = shownPosition,
        parts = parts,
        onScrub = { scrubTo = it },
        onScrubEnd = { target -> scrubTo = null; playback.seekTo(target) },
        onQueue = { showQueue = !showQueue },
        onWatch = { vm.openVideoOfTrack(track) },
        onSaveQueue = { saveQueue = true },
    )

    // The status bar goes, the navigation bar stays. A player is a screen you leave from, so
    // hiding the way out to gain a clock's worth of height is a bad trade - but the top strip
    // is worth having, because the artwork's light should reach the corner instead of
    // stopping under a black bar.
    ImmersiveViewer(active = face.ambient, statusOnly = true)

    // The ground follows the cover: a black sleeve takes it deeper than the theme's own, so the
    // sleeve's black is the ground itself. Everything drawn on the ground reads it from here.
    val sideScheme = MaterialTheme.colorScheme
    val coverGround = remember(artTint.reading, sideScheme.background) {
        dev.niccc2007.filet.playback.coverColour(
            dev.niccc2007.filet.playback.CoverShade.ground(sideScheme.background.toArgb() and 0xFFFFFF, artTint.reading),
        )
    }
    MaterialTheme(colorScheme = sideScheme.copy(background = coverGround), typography = MaterialTheme.typography) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (face == PlayerFace.CLASSIC) {
            // No pulse here, and not by omission - see `PlayerFace.pulses`. Classic's whole
            // identity is that it does not react to what is playing, including its colour,
            // so a beating background would be the one thing about it that was not flat.
            dev.niccc2007.filet.playback.LivingGlow(
                base = colors.accent,
                on = glow,
                running = state.playing,
                strength = dev.niccc2007.filet.playback.GLOW_OVER_ART * glowScale,
            )
        }

        when (face) {
            PlayerFace.CLASSIC -> ClassicFace(ctx)
            PlayerFace.AMBIENT -> AmbientFace(ctx)
            PlayerFace.EDITORIAL -> EditorialFace(ctx)
            PlayerFace.IMMERSIVE -> ImmersiveFace(ctx)
            PlayerFace.HALO -> HaloFace(ctx)
        }

        // The continue card, top right under the top bar, on every face: a track that started
        // at 0:00 with a place saved offers it. Only for an opening that arrives while this
        // screen is up - its own open, Next, a row of the queue - not the one already there when
        // the screen came back from the strip, minutes later. Under the sheets. See
        // MediaResume.forTrack.
        val opened by playback.opened.collectAsStateWithLifecycle()
        val openedBefore = remember { playback.opened.value }
        val trackOffer = remember(opened) { opened?.takeIf { it !== openedBefore }?.let(MediaResume::forTrack) }
        // The app's own surfaces, on the app's theme: see AudioScreen.
        dev.niccc2007.filet.ui.theme.OnKeptTheme(app) {
            dev.niccc2007.filet.ui.ContinueCard(
                key = opened.takeIf { trackOffer != null },
                title = trackOffer?.title.orEmpty(),
                detail = null,
                closeLabel = trackOffer?.closeLabel.orEmpty(),
                modifier = Modifier.align(Alignment.TopEnd).belowPlayerBar(MUSIC_BAR),
            ) { trackOffer?.let { playback.seekTo(it.atMs) } }

            // One sheet for all four, drawn last so it is over everything. It covers rather than
            // rearranging: the old panel pushed the artwork and the transport up by 190dp every
            // time it opened, which moved the Play button out from under the thumb about to press
            // it.
            if (saveQueue) {
                // Named from the playlist or the folder the queue came from, which is almost
                // always the name somebody was going to type anyway.
                SaveQueueDialog(
                    suggested = queueList?.name ?: folderLine.substringAfterLast(" / "),
                    onDismiss = { saveQueue = false },
                ) { name -> saveQueue = false; vm.saveQueueAsPlaylist(name) }
            }

            QueueSheet(
                tracks = state.queue,
                index = state.index,
                tint = tint,
                visible = showQueue && state.queue.isNotEmpty(),
                onPick = { i -> playback.play(state.queue, i, by = dev.niccc2007.filet.playback.OpenedBy.QUEUE) },
                onClose = { showQueue = false },
                from = state.from.ifBlank { folderLine },
                positionMs = queuePosition,
                durationMs = state.durationMs,
                shuffle = state.shuffle,
                onShuffle = { playback.setShuffle(!state.shuffle) },
                repeat = state.repeat,
                onRepeat = { playback.cycleRepeat() },
                parts = parts,
                onDrop = { i -> playback.dropFromQueue(i) },
                cards = vm.trackCards,
                // Clearing closes the sheet first: the alternative is a sheet that stays open
                // over an empty player with nothing in it.
                onClear = { showQueue = false; playback.stop() },
                onMove = { from, to -> playback.moveInQueue(from, to) },
                changes = if (state.offersChanges) {
                    QueueChanges(
                        playlist = queueList?.name,
                        onApply = {
                            val plan = vm.queuePlan()
                            if (plan != null && plan.asks) applyAsk = plan else vm.applyQueueToPlaylist(takeOut = false, add = false)
                        },
                        onSave = { saveQueue = true },
                        onDismiss = { vm.dismissQueueChanges() },
                    )
                } else {
                    null
                },
            )
            PartSheet(parts)
            applyAsk?.let { plan ->
                // Songs by their titles where they are known, else their file names.
                fun title(id: String): String = state.queue.firstOrNull { it.id == id }?.title
                    ?: runCatching { vm.trackCards.cached(dev.niccc2007.filet.vfs.VPath.parse(id)).title }.getOrDefault(id.substringAfterLast('/'))
                ApplyQueueDialog(
                    playlist = queueList?.name.orEmpty(),
                    takenOut = plan.takenOut.map(::title),
                    added = plan.added.map(::title),
                    onDismiss = { applyAsk = null },
                ) { takeOut, add ->
                    applyAsk = null
                    vm.applyQueueToPlaylist(takeOut, add)
                }
            }
            // After Apply or Save: what was done, with Undo.
            dev.niccc2007.filet.ui.UndoNote(
                message = queueNote?.message,
                onUndo = { queueNote?.undo?.invoke() },
                onGone = { queueNote?.let(vm::clearQueueNote) },
                key = queueNote,
            )
        }
    }
    }
}

/**
 * Where the queue came from, as a human would say it.
 *
 * The last two segments of the path, minus the ones that are plumbing. `/storage/emulated/0`
 * is three segments of Android bookkeeping that mean "this phone", so a track in
 * `/storage/emulated/0/Music` rendered as "0 / Music" - which names a directory nobody has
 * ever typed and reads as a bug.
 *
 * Pure, so the cases can be pinned: the emulated-storage prefix, a one-deep folder, a track
 * sitting at the root of a volume, and a remote path with no local shape at all.
 */
fun folderContext(path: dev.niccc2007.filet.vfs.VPath): String {
    val parts = path.path.split('/')
        .dropLast(1)
        .filter { it.isNotEmpty() }
        // The bookkeeping. `0` is the user id, and on a multi-user phone it can be `10` or
        // `11`, so it is matched as a number rather than as the literal.
        .filterNot { it == "storage" || it == "emulated" || it.toIntOrNull() != null }
    return when {
        parts.isEmpty() -> path.scheme
        parts.size == 1 -> parts.last()
        else -> parts.takeLast(2).joinToString(" / ")
    }
}

/**
 * Everything a face needs, in one value.
 *
 * Not a style choice: a face took twenty-one parameters when they were spelled out, and a
 * twenty-one parameter call site is where the fourth face gets one of them wrong. Collecting
 * them also makes the contract explicit - a face may READ all of this and may call these
 * lambdas, and it may not reach for the ViewModel to do anything else.
 */
private class PlayerCtx(
    val vm: BrowserViewModel,
    val node: VNode,
    val playback: dev.niccc2007.filet.playback.Playback,
    val state: dev.niccc2007.filet.playback.NowPlaying,
    val art: android.graphics.Bitmap?,
    val source: android.net.Uri?,
    val isVideo: Boolean,
    val livePath: dev.niccc2007.filet.vfs.VPath,
    val face: PlayerFace,
    val tint: androidx.compose.ui.graphics.Color,
    val onTint: androidx.compose.ui.graphics.Color,
    /** Whether [tint] is the artwork's, rather than the theme accent standing in for it. */
    val tintFromArt: Boolean,
    /** What the cover read as, for the lights and the words. See `CoverShade`. */
    val artTint: dev.niccc2007.filet.playback.ArtTint,
    val uninterrupted: Boolean,
    val glow: Boolean,
    /** Whether the Halo disc wears a glow of its own. See `Prefs.discGlow`. */
    val discGlow: Boolean,
    /** The glow's own brightness as a multiplier, and as the 0-to-1 control position. */
    val glowScale: Float,
    /** The coloured background's multiplier. See `vibranceScale`. */
    val vibrance: Float,
    /** The same as the slider's own 0-to-1 position, so the control needs no inverse. */
    val vibrancyPos: Float,
    val glowStrength: Float,
    /** How much of the track one turn of the disc is worth, in milliseconds. */
    val discTurn: Float,
    /** Halo's two switches, read here so the overflow does not reach for the prefs. */
    val scratch: Boolean,
    val pulse: Boolean,
    /** This track's beat correction in ms, positive is later, and its two buttons. See `BeatNudge`. */
    val nudge: Int,
    val onNudge: (Int) -> Unit,
    val onNudgeReset: () -> Unit,
    /** The beat itself, or null when nothing is driving it. See `BeatSignal`. */
    val signal: dev.niccc2007.filet.playback.BeatSignal?,
    /** How far along the reading of the track is, so a face can say so. */
    val ready: dev.niccc2007.filet.playback.TrackReady,
    /** The pulse's knobs, all as 0-to-1 slider positions. */
    val pulseSense: Float,
    val pulseDepth: Float,
    val waveGap: Float,
    val speed: Float,
    val sleepLeft: Int,
    val maxSpeed: Float,
    val pitch: dev.niccc2007.filet.playback.PitchMode,
    val bookmarked: Boolean,
    val title: String,
    val sub: String,
    val folderLine: String,
    /** Where the playhead is drawn. Read by the bar, not by the face. See `PlayerScrub`. */
    val shownPosition: () -> Long,
    /** Repeating a part, chapters and favourite parts of this track. */
    val parts: PartControls,
    val onScrub: (Long) -> Unit,
    val onScrubEnd: (Long) -> Unit,
    val onQueue: () -> Unit,
    val onWatch: () -> Unit,
    val onSaveQueue: () -> Unit,
)

/**
 * The bar the ambient faces share, wired to this screen's actions.
 *
 * The eyebrow is in the track's colour, the same one the play button wears, made readable as a
 * word on the ground it sits on (`ArtPalette.readableOn`); with no colour in the artwork it
 * keeps the quiet grey it always had. The line under it is near-white over a dark ground.
 *
 * @param overDark the face darkens the top of the screen itself whatever the theme, as
 *   Immersive's band does. Otherwise the ground is the theme's background, which is what the
 *   artwork is laid over at under half strength. Under that blend no colour can be promised
 *   against every cover; the theme's background is what the words are measured against.
 */
@Composable
private fun FaceTopBar(c: PlayerCtx, overDark: Boolean = false) {
    val colors = Filet.colors
    val palette = dev.niccc2007.filet.playback.ArtPalette
    val ground = if (overDark) {
        palette.panel()
    } else {
        MaterialTheme.colorScheme.background.toArgb() and 0xFFFFFF
    }
    val dark = palette.contrast(0xFFFFFF, ground) >= palette.contrast(0x000000, ground)
    val plain = if (c.tintFromArt) {
        dev.niccc2007.filet.playback.coverColour(palette.readableOn(c.tint.toArgb() and 0xFFFFFF, ground))
    } else {
        colors.fg3
    }
    // Over the face's own ground, the eyebrow is checked against what is behind it at the bar's
    // height, the nearest light included, at rest and on a beat. Immersive's band is its own.
    if (overDark) {
        FaceTopBarWith(c, plain, dark)
    } else {
        InkedWords(c, halo = c.face == PlayerFace.HALO, guess = 0.02f..0.10f) { inks ->
            val eyebrow = inks?.let { dev.niccc2007.filet.playback.coverColour(it.eyebrow) } ?: plain
            FaceTopBarWith(c, eyebrow, dark)
        }
    }
}

@Composable
private fun FaceTopBarWith(c: PlayerCtx, eyebrow: androidx.compose.ui.graphics.Color, dark: Boolean) {
    val colors = Filet.colors
    PlayerTopBar(
        eyebrow = "PLAYING FROM",
        context = c.state.from.ifBlank { c.folderLine },
        onClose = { c.vm.closeHandler() },
        eyebrowColour = eyebrow,
        contextColour = if (dark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.9f) else colors.fg2,
    ) {
        PlayerOverflow(
            face = c.face,
            onFace = { c.vm.prefs.setPlayerFace(it.id) },
            onExternal = { c.vm.openTrackExternally(c.state.current, c.node) },
            onShare = { c.vm.shareTrack(c.state.current, c.node) },
            onProperties = { c.vm.propertiesOfTrack(c.state.current, c.node) },
            // The track playing now, which is the opened one only until the queue moves on.
            file = { close -> ViewerFileRows(c.vm, c.vm.nodeOfTrack(c.state.current) ?: c.node, close) },
            onAddToPlaylist = { c.vm.askAddToPlaylistPath(c.livePath) },
            onSaveQueue = c.onSaveQueue.takeIf { c.state.canStep },
            uninterrupted = c.uninterrupted,
            onUninterrupted = { c.vm.prefs.setMusicUninterrupted(!c.uninterrupted) },
            // Halo's own two, and only Halo's. This bar is shared by the ambient faces,
            // so the gate is on the face rather than on which bar it is - and it has to be
            // here rather than on Classic's copy of the overflow, which is where they were
            // first wired and therefore where they were never seen.
            scratch = c.scratch.takeIf { c.face.hasDisc },
            onScratch = { c.vm.prefs.setScratchAudio(!c.scratch) }.takeIf { c.face.hasDisc },
            travel = dev.niccc2007.filet.playback.Scratch.turnPosition(c.discTurn)
                .takeIf { c.face.hasDisc },
            travelLabel = dev.niccc2007.filet.playback.Scratch.travelLabel(c.discTurn)
                .takeIf { c.face.hasDisc },
            onTravel = if (!c.face.hasDisc) null else { v: Float ->
                c.vm.prefs.setDiscTurnMs(dev.niccc2007.filet.playback.Scratch.turnMsFor(v))
            },
            // The glow round the DISC, which is the only part of the glow that is a switch.
            // It used to be one row over the whole background, on every face - so asking for
            // the record's halo and getting a grey player was one control doing two jobs. The
            // background's own drift is always on and has a strength instead.
            glow = c.discGlow.takeIf { c.face.hasDiscGlow },
            onGlow = { c.vm.prefs.setDiscGlow(!c.discGlow) }.takeIf { c.face.hasDiscGlow },
            // Gated like the switch above it, and this was the reported confusion: the
            // switch carried `hasDiscGlow` and the slider under it did not, so a look with no
            // record in it still offered a strength for the light around the record.
            glowStrength = c.glowStrength.takeIf { c.face.hasDiscGlow },
            onGlowStrength = { v: Float -> c.vm.prefs.setGlowStrength(v) }
                .takeIf { c.face.hasDiscGlow },
            // The background's vibrancy, on every look that HAS a coloured background - which
            // is all of them but Classic, whose whole identity is that it is flat.
            vibrancy = c.vibrancyPos.takeIf { c.face.ambient },
            onVibrancy = { v: Float -> c.vm.prefs.setVibrancy(v) }.takeIf { c.face.ambient },
            // The pulse is offered on the faces that can answer it. Classic cannot, by
            // decision rather than omission - see `PlayerFace.pulses`.
            pulse = c.pulse.takeIf { c.face.pulses },
            onPulse = { c.vm.prefs.setBeatPulse(!c.pulse) }.takeIf { c.face.pulses },
            // The record's own nudge, under the switch it corrects, while there is a track.
            nudge = c.nudge.takeIf { c.face.pulses && c.state.current != null },
            onNudge = c.onNudge.takeIf { c.face.pulses && c.state.current != null },
            onNudgeReset = c.onNudgeReset,
            // The slider runs 0 to 1 and is mapped to its real gain here, so the control does
            // not have to know what a gain of 0.4 means.
            sense = c.pulseSense.takeIf { c.face.pulses },
            onSense = if (!c.face.pulses) null else { v: Float ->
                c.vm.prefs.setPulseSense(dev.niccc2007.filet.playback.senseFor(v))
            },
            depth = c.pulseDepth.takeIf { c.face.pulses },
            onDepth = if (!c.face.pulses) null else { v: Float ->
                c.vm.prefs.setPulseDepth(v)
            },
            // And the wave's distance only where there IS a wave, which is Halo alone. Its
            // size and resting depth are fixed now - see `WAVE_SIZE` in PlayerFace.kt.
            waveGap = c.waveGap.takeIf { c.face.hasWave },
            onWaveGap = if (!c.face.hasWave) null else { v: Float ->
                c.vm.prefs.setWaveGap(v)
            },
        )
    }
}

/**
 * The error line and the progress line, in the one place every face puts them.
 *
 * ## Why there is a progress line at all
 *
 * Both of the things that need the track's samples take a moment to get them, and both used to
 * be silent about it: the wave simply was not there, and the disc made no sound when a finger
 * turned it. Neither is a failure and both look exactly like one - so both were reported as
 * broken rather than as slow, which is the correct reading of a control that does nothing and
 * says nothing.
 *
 * It is one line, under the title, and it leaves as soon as there is an answer. An indicator
 * that stays is furniture.
 */
@Composable
private fun ColumnScope.FaceError(c: PlayerCtx) {
    c.state.error?.let { message ->
        Spacer(Modifier.height(12.dp))
        Text(
            message,
            fontSize = 12.sp,
            color = Filet.colors.warn,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    // One line at most, and only while it is true. See `TitleNote`.
    val note = dev.niccc2007.filet.playback.TitleNote.note(pulse = c.pulse, ready = c.ready)
    if (note != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            note,
            fontSize = 10.5.sp,
            color = Filet.colors.fg3,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ── A: classic ────────────────────────────────────────────────────────────────

/**
 * What the player looked like before: flat ground, art in a box, everything centred.
 *
 * Kept whole rather than expressed as "Ambient without the backdrop". It is the fallback for
 * somebody who does not want the artwork deciding the colours, and a fallback assembled out of
 * the thing it is a fallback FROM is one shared bug away from not being one.
 */
@Composable
private fun ClassicFace(c: PlayerCtx) {
    val colors = Filet.colors
    FaceFrame {
        ClassicTopBar(
            title = c.title,
            line = if (c.state.canStep) "${c.state.position} of ${c.state.size}" else "",
            onClose = { c.vm.closeHandler() },
        ) {
            ViewerAction(FiletIcons.Rows, "Queue", enabled = c.state.canStep, onClick = c.onQueue)
            // The SAME overflow the other three faces carry, and it is not a tidying
            // exercise: it holds the face switcher. Classic's bar had the three actions
            // spelled out and no overflow, so choosing Classic was a one-way door - the
            // only control that changes the look was on the looks it was not.
            PlayerOverflow(
                face = c.face,
                onFace = { c.vm.prefs.setPlayerFace(it.id) },
                onExternal = { c.vm.openTrackExternally(c.state.current, c.node) },
                onShare = { c.vm.shareTrack(c.state.current, c.node) },
                onProperties = { c.vm.propertiesOfTrack(c.state.current, c.node) },
                file = { close -> ViewerFileRows(c.vm, c.vm.nodeOfTrack(c.state.current) ?: c.node, close) },
                onAddToPlaylist = { c.vm.askAddToPlaylistPath(c.livePath) },
                onSaveQueue = c.onSaveQueue.takeIf { c.state.canStep },
                uninterrupted = c.uninterrupted,
                onUninterrupted = { c.vm.prefs.setMusicUninterrupted(!c.uninterrupted) },
            )
        }
        FaceLayout(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            controlsPadding = 26.dp,
            art = {
                PlayerArt(
                    art = c.art,
                    isVideo = c.isVideo,
                    playing = c.state.playing,
                    source = c.source,
                    plain = true,
                    // Square, capped on whichever axis is scarce. The old
                    // `fillMaxWidth().aspectRatio(1f)` is right in portrait and overflows a
                    // sideways phone, which is how the picture became a stamp.
                    modifier = artSizing(inset = if (LocalFaceLandscape.current) 0.dp else 26.dp),
                )
            },
        ) {
            if (c.isVideo) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Playing as audio", fontSize = 11.sp, color = colors.fg3)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Watch",
                        fontSize = 11.sp,
                        color = colors.accent,
                        modifier = Modifier
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(7.dp))
                            .clickable(onClick = c.onWatch)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Spacer(Modifier.height(22.dp))
            // Whole, never dotted: a title gives up size before it gives up letters. See ListName.
            dev.niccc2007.filet.browser.ListNameText(
                c.title,
                MaterialTheme.colorScheme.onSurface,
                startSp = 19f,
                lines = 2,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                align = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            dev.niccc2007.filet.browser.ListNameText(
                c.sub,
                colors.fg2,
                startSp = 12.5f,
                align = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            FaceError(c)
            Spacer(Modifier.height(16.dp))
            PlayerScrub(c.shownPosition, c.state, c.tint, c.parts, c.onScrub, c.onScrubEnd)
            Spacer(Modifier.height(10.dp))
            PlayerTransport(c.state, c.tint, c.onTint, scale = 0.94f, playback = c.playback, parts = c.parts)
            Spacer(Modifier.height(PlayerMetrics.CHIPS_TOP))
            // The chips are here too, even though "Classic" means what the player looked
            // like before and the row did not exist then. Leaving them off would make the
            // speed and the sleep timer unreachable on one of the four looks, and a control
            // that exists on three screens out of four is a control somebody will think
            // they imagined.
            PlayerChips(
                c.speed, c.maxSpeed, c.sleepLeft, c.pitch, c.tint, c.onTint, c.playback,
            ) { c.vm.prefs.setPitchMode(it.id) }
            Spacer(Modifier.height(14.dp))
        }
    }
}

/** Where a face's words sit before the first layout says: the foot of the screen. */
private val FOOT_GUESS = 0.55f..0.97f

/**
 * What a face draws behind its words, for `CoverShade.inks`, or null with no cover to read, where
 * the words keep the side's own colours.
 */
private fun sceneOf(c: PlayerCtx, ground: Int, halo: Boolean): dev.niccc2007.filet.playback.CoverShade.Scene? {
    val reading = c.artTint.reading
    if (!reading.read) return null
    val shade = dev.niccc2007.filet.playback.CoverShade
    // The lights at the strength the face draws them: Halo's are its whole background.
    val strength = if (halo) c.vibrance.coerceIn(0.3f, 1.5f) else dev.niccc2007.filet.playback.GLOW_OVER_ART * c.vibrance
    val set = c.artTint.lights(halo) ?: dev.niccc2007.filet.playback.haloTints(c.tint)
    val lights = if (!c.glow) {
        emptyList()
    } else {
        dev.niccc2007.filet.playback.glowTints(set, strength).map { dev.niccc2007.filet.playback.CoverShade.Light(it.toArgb() and 0xFFFFFF, it.alpha) }
    }
    return dev.niccc2007.filet.playback.CoverShade.Scene(
        ground = ground,
        mean = reading.mean,
        backdrop = if (halo) 0.0 else shade.BACKDROP * shade.backdropShare(reading),
        lights = lights,
        halo = halo,
        beat = c.signal != null,
    )
}

/**
 * Words that take the inks that read where they sit.
 *
 * The block measures the band of the screen it covers, and the title, the second line and the
 * quiet words in it are given colours that clear their ratios against what is behind that band,
 * at rest and at a beat's peak (`CoverShade.inks`), through the theme the parts already read.
 * Bug identified here: the words kept the theme's greys over whatever the cover and the lights put
 * behind them, so a bright light under a grey line could take it below readable. [guess] is the
 * band before the first layout reports the real one.
 */
@Composable
private fun InkedWords(
    c: PlayerCtx,
    halo: Boolean,
    guess: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    content: @Composable (dev.niccc2007.filet.playback.CoverShade.Inks?) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = Filet.colors
    val ground = scheme.background.toArgb() and 0xFFFFFF
    var span by remember { mutableStateOf(guess) }
    val beat = c.signal != null
    val scene = remember(c.artTint, c.tint, ground, halo, c.vibrance, c.glow, beat) { sceneOf(c, ground, halo) }
    val eyebrowBase = if (c.tintFromArt) c.tint else colors.fg3
    val inks = remember(scene, span, scheme.onSurface, colors.fg2, colors.fg3, eyebrowBase) {
        scene?.let {
            dev.niccc2007.filet.playback.CoverShade.inks(
                it, span.start, span.endInclusive,
                title = scheme.onSurface.toArgb() and 0xFFFFFF,
                sub = colors.fg2.toArgb() and 0xFFFFFF,
                quiet = colors.fg3.toArgb() and 0xFFFFFF,
                eyebrow = eyebrowBase.toArgb() and 0xFFFFFF,
            )
        }
    }
    Box(
        modifier.onGloballyPositioned { at ->
            val whole = at.findRootCoordinates().size.height.toFloat()
            if (whole <= 0f) return@onGloballyPositioned
            val box = at.boundsInRoot()
            // To a fiftieth of the screen, so a block that has settled does not ask again for a
            // pixel's move.
            fun step(v: Float) = kotlin.math.round(v / whole * 50f) / 50f
            val next = step(box.top)..step(box.bottom)
            if (next != span) span = next
        },
    ) {
        if (inks == null) {
            content(null)
        } else {
            fun ink(rgb: Int) = dev.niccc2007.filet.playback.coverColour(rgb)
            androidx.compose.runtime.CompositionLocalProvider(
                dev.niccc2007.filet.ui.theme.LocalFiletColors provides colors.copy(fg2 = ink(inks.sub), fg3 = ink(inks.quiet)),
            ) {
                MaterialTheme(
                    colorScheme = scheme.copy(onSurface = ink(inks.title), onBackground = ink(inks.title)),
                    typography = MaterialTheme.typography,
                ) { content(inks) }
            }
        }
    }
}

// ── B: ambient ────────────────────────────────────────────────────────────────

/**
 * The approved face: the artwork lights the room, and the type sits under it, left-aligned.
 *
 * The first cut of this was Classic with a wash behind it, which is what "you just added an
 * ambient colouring to the old one" meant and it was fair. The arrangement is the face: an
 * eyebrow that names where the queue came from, a big shadowed square, a title block with the
 * heart in it, a chip row, and a queue you pull up rather than one that shoves the player up.
 */
@Composable
private fun BoxScope.AmbientFace(c: PlayerCtx) {
    dev.niccc2007.filet.playback.AmbientBackdrop(
        c.art,
        share = dev.niccc2007.filet.playback.CoverShade.backdropShare(c.artTint.reading),
    )
    // Over the blurred artwork and under the veil: the lights have to be on top of the colour
    // they are moving, and under the ground that the text sits on.
    dev.niccc2007.filet.playback.LivingGlow(
        base = c.tint,
        on = c.glow,
        running = c.state.playing,
        strength = dev.niccc2007.filet.playback.GLOW_OVER_ART * c.vibrance,
        pulse = c.signal?.swing,
        pulseDepth = c.pulseDepth,
        tints = c.artTint.lights(halo = false),
    )
    dev.niccc2007.filet.playback.AmbientVeil(
        MaterialTheme.colorScheme.background,
        pulse = c.signal?.swing,
        pulseDepth = c.pulseDepth,
    )
    FaceFrame {
        FaceTopBar(c)
        // `.artwrap{padding:14px 28px 0;flex:1;place-items:center}`
        FaceLayout(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            art = {
                Box(artSizing(inset = 14.dp)) {
                    PlayerArt(
                        art = c.art,
                        isVideo = c.isVideo,
                        playing = c.state.playing,
                        source = c.source,
                        plain = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (c.isVideo) VideoBadge(onWatch = c.onWatch)
                }
            },
        ) {
            InkedWords(c, halo = false, guess = FOOT_GUESS) {
            Column(Modifier.padding(horizontal = PlayerMetrics.GUTTER)) {
                // Sideways there is no room for the gap that separates the picture from the
                // type when they are stacked, and the two are side by side so nothing needs
                // separating.
                Spacer(Modifier.height(if (LocalFaceLandscape.current) 0.dp else 24.dp))
                PlayerTitleBlock(
                    title = c.title,
                    sub = c.sub,
                    isVideo = c.isVideo,
                    centred = false,
                    bookmarked = c.bookmarked,
                    tint = c.tint,
                    onHeart = { c.vm.toggleFavourite(c.livePath) },
                    scrolling = c.state.playing,
                )
                FaceError(c)
                Spacer(Modifier.height(PlayerMetrics.SCRUB_TOP))
                PlayerScrub(c.shownPosition, c.state, c.tint, c.parts, c.onScrub, c.onScrubEnd)
                Spacer(Modifier.height(PlayerMetrics.TRANSPORT_TOP))
                PlayerTransport(c.state, c.tint, c.onTint, playback = c.playback, parts = c.parts)
                Spacer(Modifier.height(PlayerMetrics.CHIPS_TOP))
                PlayerChips(
                    c.speed, c.maxSpeed, c.sleepLeft, c.pitch, c.tint, c.onTint, c.playback,
                ) { c.vm.prefs.setPitchMode(it.id) }
            }
            }
        }
        // The pull-up handle is dropped in two columns: it needs a strip of height at the
        // bottom of the whole screen, and sideways that strip is the room the transport is
        // using. The queue is still reachable from the bar.
        if (!LocalFaceLandscape.current) {
            Spacer(Modifier.height(16.dp))
            if (c.state.canStep) QueueHandle(c.state, c.onQueue) else Spacer(Modifier.height(16.dp))
        }
    }
}

// ── C: editorial ──────────────────────────────────────────────────────────────

/**
 * Type carries the screen; the art drops to 44% of the width beside it.
 *
 * Buys a lot of vertical room, which is worth most on a short phone and on a video - a 9:16
 * clip in a square box is mostly letterbox, and here the box is small enough that the waste
 * does not dominate.
 */
@Composable
private fun BoxScope.EditorialFace(c: PlayerCtx) {
    val colors = Filet.colors
    dev.niccc2007.filet.playback.AmbientBackdrop(
        c.art,
        share = dev.niccc2007.filet.playback.CoverShade.backdropShare(c.artTint.reading),
    )
    // Over the blurred artwork and under the veil: the lights have to be on top of the colour
    // they are moving, and under the ground that the text sits on.
    dev.niccc2007.filet.playback.LivingGlow(
        base = c.tint,
        on = c.glow,
        running = c.state.playing,
        strength = dev.niccc2007.filet.playback.GLOW_OVER_ART * c.vibrance,
        pulse = c.signal?.swing,
        pulseDepth = c.pulseDepth,
        tints = c.artTint.lights(halo = false),
    )
    dev.niccc2007.filet.playback.AmbientVeil(
        MaterialTheme.colorScheme.background,
        pulse = c.signal?.swing,
        pulseDepth = c.pulseDepth,
    )
    // The two groups, declared once and arranged twice below. Editorial's portrait design is
    // already art-beside-type, so sideways it does not want the shared two-column layout - it
    // wants its own halves to stop competing for the scarce axis. Writing the blocks as values
    // keeps that from meaning two copies of the face.
    val artBlock: @Composable (Modifier) -> Unit = { m ->
        Box(m) {
            PlayerArt(
                art = c.art,
                isVideo = c.isVideo,
                playing = c.state.playing,
                source = c.source,
                plain = false,
                radius = 14.dp,
                modifier = Modifier.fillMaxSize(),
            )
            if (c.isVideo) VideoBadge(onWatch = c.onWatch, inset = 7.dp)
        }
    }
    val titleBlock: @Composable () -> Unit = {
        Text("NOW PLAYING", fontSize = 9.sp, letterSpacing = 1.4.sp, color = colors.fg3)
        Spacer(Modifier.height(6.dp))
        // 18sp, not the ambient face's 22: the column is 56% of the width here and the same
        // size would scroll on almost every name rather than on long ones.
        PlayerTitleBlock(
            title = c.title,
            sub = c.sub,
            isVideo = c.isVideo,
            centred = false,
            titleSize = 18.sp,
            bookmarked = c.bookmarked,
            tint = c.tint,
            onHeart = { c.vm.toggleFavourite(c.livePath) },
            scrolling = c.state.playing,
        )
    }
    val controlsBlock: @Composable ColumnScope.() -> Unit = {
        FaceError(c)
        Spacer(Modifier.height(8.dp))
        PlayerScrub(c.shownPosition, c.state, c.tint, c.parts, c.onScrub, c.onScrubEnd)
        Spacer(Modifier.height(PlayerMetrics.TRANSPORT_TOP))
        PlayerTransport(c.state, c.tint, c.onTint, playback = c.playback, parts = c.parts)
        Spacer(Modifier.height(PlayerMetrics.CHIPS_TOP))
        PlayerChips(
            c.speed, c.maxSpeed, c.sleepLeft, c.pitch, c.tint, c.onTint, c.playback,
        ) { c.vm.prefs.setPitchMode(it.id) }
    }

    FaceFrame {
        FaceTopBar(c)
        if (LocalFaceLandscape.current) {
            // One row holding everything, given `weight(1f)` so it has a bounded height of its
            // own - which is what `fillMaxHeight` on the picture needs. Sized by width instead,
            // a square at 44% of a 780dp screen is 343dp tall and does not fit in the 300dp
            // left under the bar, which is how the artwork came to overflow sideways.
            Row(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = PlayerMetrics.GUTTER),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                artBlock(Modifier.fillMaxHeight(0.82f).aspectRatio(1f))
                InkedWords(c, halo = false, guess = 0.15f..0.95f, modifier = Modifier.weight(1f)) {
                    Column {
                        titleBlock()
                        controlsBlock()
                    }
                }
            }
        } else {
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = PlayerMetrics.GUTTER),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                artBlock(Modifier.fillMaxWidth(0.44f).aspectRatio(1f))
                InkedWords(c, halo = false, guess = 0.35f..0.55f, modifier = Modifier.weight(1f)) {
                    Column(Modifier.padding(bottom = 4.dp)) { titleBlock() }
                }
            }
            InkedWords(c, halo = false, guess = 0.55f..0.85f) {
                Column(Modifier.padding(horizontal = PlayerMetrics.GUTTER)) { controlsBlock() }
            }
            // Weighted on BOTH sides, so the block sits in the middle of what is left rather
            // than against the queue handle. With only the leading spacer the whole top half of
            // a tall phone was empty and the face read as having fallen down the screen.
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.height(16.dp))
            if (c.state.canStep) QueueHandle(c.state, c.onQueue) else Spacer(Modifier.height(16.dp))
        }
    }
}

// ── E: halo ───────────────────────────────────────────────────────────────────

/**
 * A drifting gradient, and the artwork as a disc that turns while it plays.
 *
 * The one face whose background is NOT the artwork, which is the point of it: the other three
 * ambient looks all resolve to "that picture, softened", and on a track with no embedded art
 * they resolve to nothing at all. This one is built from the sampled colour rather than from
 * the pixels, so a tagless recording still gets a face instead of a dark rectangle.
 *
 * Centred rather than left-aligned, because a disc is a circle and a circle with its text
 * ranged left looks like it slipped.
 */
@Composable
private fun BoxScope.HaloFace(c: PlayerCtx) {
    val context = LocalContext.current
    val depth = c.pulseDepth
    // The track is read at the screen now, not here. See `rememberTrackBeat` for why: this
    // face owning the read is what left the glow on the other four wired to a beat that was
    // never loaded.
    val beating = c.signal

    dev.niccc2007.filet.playback.HaloBackdrop(
        base = c.tint,
        ground = MaterialTheme.colorScheme.background,
        on = c.glow,
        running = c.glow && c.state.playing,
        pulse = beating?.swing,
        pulseDepth = depth,
        strength = c.vibrance,
        tints = c.artTint.lights(halo = true),
    )
    // The turn. A full revolution every 24 seconds - a 33rpm record is 1.8, which at this
    // size is a blur and makes the artwork unreadable. This is slow enough to look still
    // until you watch it.
    //
    // It turns like a deck rather than like a clock: see [Platter]. The angle is integrated
    // from a rate that spins up when play starts, coasts down when it stops and snaps back
    // after a scratch, so it never jumps and never stops dead.
    //
    // The loop runs only while the face is on screen AND the platter is moving or being driven:
    // once a coast-down reaches rest it ends, and nothing integrates in the background. The
    // angle is a state read inside the graphicsLayer below, so a step redraws the layer and
    // recomposes nothing. Rate: every display frame on a capable phone, `PlayerDials.discFps`
    // below it - the same turn, sampled less often.
    var scratching by remember(c.node.path) { mutableStateOf(false) }
    val onScreen = dev.niccc2007.filet.playback.rememberOnScreen()
    val discFps = dev.niccc2007.filet.playback.rememberPlayerDials().discFps
    val platter = remember { Platter() }
    val discAngle = remember { mutableFloatStateOf(0f) }
    val playingNow = c.state.playing
    LaunchedEffect(onScreen, playingNow, scratching, discFps) {
        if (!onScreen) return@LaunchedEffect
        if (scratching) {
            // The hand has it. The motor's part stops; the finger's turn is `scratched`.
            platter.grab()
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (true) {
            // slow the disc down, the battery is crying
            if (discFps > 0L) delay(1000L / discFps)
            val now = withFrameNanos { it }
            val moving = platter.step((now - last) / 1_000_000_000f, playingNow)
            last = now
            discAngle.floatValue = platter.angle
            if (!moving) break
        }
    }
    // Coasts rather than stopping dead. A disc that halts the instant the sound does reads as
    // a dropped frame; one that eases out reads as a platter.
    val turning by animateFloatAsState(
        if (c.state.playing) 1f else 0f,
        animationSpec = tween(1400),
        label = "coast",
    )

    /**
     * How far the finger has turned the record, on top of whatever the platter was doing.
     *
     * Kept as its own number rather than folded into [held] so letting go does not snap: the
     * disc keeps the turn it was given and carries on spinning from there.
     */
    var scratched by remember(c.node.path) { mutableFloatStateOf(0f) }

    /**
     * The sound following the hand, when that is switched on.
     *
     * Held here rather than inside the gesture so it can be torn down if the screen goes
     * while a finger is still on the disc - an `AudioTrack` and a thread outliving their
     * composition is the kind of leak that is only noticed as a phone getting warm.
     */
    val dj by c.vm.prefs.scratchAudio.collectAsStateWithLifecycle()
    // The track is read BEFORE a finger lands on it, which is the difference between the
    // first spin being instant and it being the one that waits for a decode. That read is
    // the screen's now and is shared with the beat map - see `rememberTrackBeat` - so there
    // is no second effect here asking for the same samples.
    val scope = rememberCoroutineScope()
    val engine = remember(c.node.path) { mutableStateOf<ScratchEngine?>(null) }
    /** Whether the track was playing when the finger landed. See [endScratch]. */
    val resumeAfter = remember(c.node.path) { mutableStateOf(false) }

    /**
     * Whether a finger is on the record RIGHT NOW.
     *
     * The engine is built in a coroutine, and until the track was already decoded that took
     * longer than a short spin - so the gesture ended, `endScratch` found no engine and
     * returned, and the thing arrived afterwards with nobody to use it and nobody to close
     * it. Meanwhile every move had gone down the silent seeking path, which is exactly the
     * report: the record makes no sound but the pulse follows the drag, because the pulse
     * follows the PLAYER and the player was the thing being seeked.
     */
    val armed = remember(c.node.path) { mutableStateOf(false) }
    DisposableEffect(c.node.path) {
        onDispose {
            engine.value?.close()
            engine.value = null
        }
    }

    FaceFrame {
        FaceTopBar(c)
        FaceLayout(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            art = {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(
                            // Sideways the column the disc sits in is already narrow, so the
                            // 40dp that frames it on a tall phone would eat the radius.
                            start = if (LocalFaceLandscape.current) 14.dp else 40.dp,
                            end = if (LocalFaceLandscape.current) 14.dp else 40.dp,
                            // More below than above when sideways. The top bar above the disc
                            // is mostly empty space at its ends, so a disc centred under it
                            // reads as sitting low; this lifts it to the middle of the screen
                            // as the eye measures it, with room under the ring's outer wave.
                            top = if (LocalFaceLandscape.current) 4.dp else 14.dp,
                            bottom = if (LocalFaceLandscape.current) 26.dp else 14.dp,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        // Square, capped on whichever axis is scarce. `fillMaxWidth` is right
                        // on a tall phone and sideways it made the disc taller than the screen,
                        // so the record was cropped top and bottom and the transport under it
                        // was pushed off entirely.
                        artSizing()
                            .graphicsLayer {
                                rotationZ = discAngle.floatValue + scratched
                            }
                            // Turn the record to move through the track.
                            //
                            // It PLAYS while it moves, which is the whole point and the thing the
                            // scrub bar cannot do: the handle moves and the sound arrives when you
                            // let go. Here you hear where you are going, so you stop when you hear
                            // the place rather than guessing at a bar. See `Scratch` for the
                            // geometry and for why the decoder is told twelve times a second rather
                            // than sixty.
                            // KEYED ON `dj` as well as the track.
                            //
                            // `pointerInput` launches its block once per key and keeps everything it
                            // closed over. Keyed on the path alone, turning the sound on or off did
                            // not reach this code until the next song - so the gesture ran with one
                            // setting while the engine ran with the other. See `Scratch.MS_PER_TURN`
                            // for what that did.
                            .pointerInput(c.node.path, dj, c.discTurn) {
                                val centre = androidx.compose.ui.geometry.Offset(
                                    size.width / 2f,
                                    size.height / 2f,
                                )
                                var at = 0L
                                // The same position without the rounding, so a slow turn adds up.
                                var atExact = 0.0
                                var told = 0L
                                // `awaitEachGesture` would be the wrong tool here: this must
                                // consume everything from the first move onwards, or a fast
                                // back-and-forth leaks into whatever is behind the disc and the
                                // player reacts to a gesture that was meant for the record.
                                detectDragGestures(
                                    onDragStart = {
                                        scratching = true
                                        armed.value = true
                                        // Read from the PLAYER, not from `c`.
                                        //
                                        // This is why the record was confusing rather than simply
                                        // wrong. `pointerInput` launches its block once and keeps the
                                        // `c` it was handed, so `c.state` was a snapshot from whenever
                                        // the gesture modifier was last keyed - usually the moment the
                                        // track opened, hence "it starts from the start" - and after a
                                        // recomposition that did re-key it, from some other arbitrary
                                        // moment. Same stale-capture family as the tab drag, which
                                        // `tools/check-deadswitch.mjs` exists for. The player's own
                                        // StateFlow is live by construction.
                                        at = c.playback.state.value.positionMs
                                        atExact = at.toDouble()
                                        told = 0L
                                        // The handle under the scrub bar follows the record from the
                                        // first frame. Without this the bar sat where it was when the
                                        // finger landed and only jumped at the end, so the two halves
                                        // of the same gesture disagreed on where the track was.
                                        c.onScrub(at)
                                        if (!dj) return@detectDragGestures
                                        // Everything the engine costs starts HERE, on touch, and ends
                                        // on release. Nothing is decoded or allocated while a track is
                                        // simply playing - which was the condition this was built
                                        // under. See `ScratchEngine`.
                                        val source = c.source ?: return@detectDragGestures
                                        val wasPlaying = c.playback.state.value.playing
                                        resumeAfter.value = wasPlaying
                                        scope.launch {
                                            val made = ScratchEngine(context, source)
                                            if (!made.open(at)) {
                                                dev.niccc2007.filet.data.Diag.log("scratch", "open failed at $at")
                                                return@launch
                                            }
                                            // The finger may already be gone. Nothing is started,
                                            // the player is left alone, and what was built is freed.
                                            if (!armed.value) {
                                                made.close()
                                                return@launch
                                            }
                                            c.playback.pause()
                                            if (!made.start()) {
                                                dev.niccc2007.filet.data.Diag.log("scratch", "start failed")
                                                made.close()
                                                // Falls back to silent seeking rather than taking the
                                                // sound away. An effect that cannot work must not
                                                // leave the player worse than it found it.
                                                if (wasPlaying) c.playback.resume()
                                                return@launch
                                            }
                                            if (!armed.value) {
                                                made.close()
                                                if (wasPlaying) c.playback.resume()
                                                return@launch
                                            }
                                            // Where the finger is NOW, not where it was when this
                                            // began: a spin does not wait for a decoder.
                                            made.seekToward(at)
                                            engine.value = made
                                        }
                                    },
                                    onDragEnd = {
                                        scratching = false
                                        armed.value = false
                                        // Landed on a whole second. Asked for as a one-second jump,
                                        // and it is the half of the ask the disc owes: while the
                                        // finger is down the record is continuous, which is the whole
                                        // point of it, so the quantisation belongs at the moment the
                                        // hand comes off rather than during the spin.
                                        val landed = dev.niccc2007.filet.playback.Scrub.wholeSecond(
                                            atExact, c.playback.state.value.durationMs,
                                        ) ?: at
                                        endScratch(c, engine, resumeAfter, scope, landed)
                                    },
                                    onDragCancel = {
                                        scratching = false
                                        armed.value = false
                                        endScratch(c, engine, resumeAfter, scope, at)
                                    },
                                ) { change, _ ->
                                    change.consume()
                                    val turned = dev.niccc2007.filet.playback.Scratch.turn(
                                        change.previousPosition.x, change.previousPosition.y,
                                        change.position.x, change.position.y,
                                        centre.x, centre.y,
                                    )
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    val duration = c.playback.state.value.durationMs
                                    val was = at
                                    // Accumulated as a DOUBLE and rounded only to report.
                                    //
                                    // Bug identified here: `Scratch.msFor` truncates each frame's
                                    // degrees to whole milliseconds, and one frame of a slow drag is a
                                    // fraction of one - so every frame of a careful movement truncated
                                    // to zero and the disc would not budge until the hand sped up.
                                    // Turning a record slowly is precisely how somebody lands on a
                                    // moment, which is the thing being asked for here.
                                    atExact = dev.niccc2007.filet.playback.Scrub.discMove(
                                        atExact, turned, c.discTurn, duration,
                                    ) ?: atExact
                                    at = atExact.toLong().coerceIn(0L, duration.coerceAtLeast(0L))
                                    // The disc stops when the track does.
                                    //
                                    // It used to keep turning under the finger after the position had
                                    // run into 0 or the end, which reads as the gesture having come
                                    // loose - a record that spins while the needle is at the label is
                                    // a record that is not attached to anything. The picture only
                                    // turns by as much as the TRACK actually moved, so at either end
                                    // it simply stops and waits for the hand to come back.
                                    val moved = at != was || (duration <= 0L)
                                    if (moved) scratched += turned
                                    // ONE position drives all three: the picture turns by it, the
                                    // handle sits on it, and the engine plays toward it. They cannot
                                    // disagree because there is nothing to disagree with.
                                    c.onScrub(at)
                                    val live = engine.value
                                    if (live != null) {
                                        // One call, one number. There is nothing to refill and
                                        // nothing to decode: the whole track is already in memory.
                                        // See `TrackPcm`.
                                        live.seekToward(at)
                                    } else if (now - told >= dev.niccc2007.filet.playback.Scratch.SEEK_EVERY_MS) {
                                        told = now
                                        c.playback.seekTo(at)
                                    }
                                }
                            },
                    ) {
                        PlayerArt(
                            art = c.art,
                            isVideo = c.isVideo,
                            playing = c.state.playing,
                            source = c.source,
                            plain = false,
                            radius = 1000.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // The vinyl rim was tried here and reverted. It was a faithful record -
                        // label, grooves, lead-in - and it cost the artwork more than half its
                        // radius, which on the one face whose whole subject is the artwork is the
                        // wrong trade. The picture stays big; the disc is said with a ring of light
                        // instead of with a rim of black.
                        //
                        // The ring ANSWERS the sound: it brightens and widens with the level coming
                        // out of the decoder, so it beats rather than pulses on a timer. See
                        // `BeatRing`.
                        dev.niccc2007.filet.playback.BeatRing(
                            tint = c.tint,
                            playback = c.playback,
                            signal = beating,
                            pulseDepth = depth,
                            glow = c.discGlow,
                            glowScale = c.glowScale,
                            waveGap = c.waveGap,
                            waveSize = dev.niccc2007.filet.playback.WAVE_SIZE,
                            waveRest = dev.niccc2007.filet.playback.WAVE_REST,
                            turning = turning,
                            modifier = Modifier.fillMaxSize(),
                        )
                        // The spindle. Small and dim: enough that the turn has a centre to be about,
                        // not so much that there is a hole in the middle of the picture.
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(30.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(c.tint.copy(alpha = 0.55f + 0.45f * turning)),
                            )
                        }
                    }
                    if (c.isVideo) VideoBadge(onWatch = c.onWatch, inset = 0.dp)
                }
            },
        ) {
            InkedWords(c, halo = true, guess = FOOT_GUESS) {
            Column(Modifier.padding(horizontal = PlayerMetrics.GUTTER)) {
                PlayerTitleBlock(
                    title = c.title,
                    sub = c.sub,
                    isVideo = c.isVideo,
                    centred = true,
                    bookmarked = c.bookmarked,
                    tint = c.tint,
                    onHeart = { c.vm.toggleFavourite(c.livePath) },
                    scrolling = c.state.playing,
                )
                FaceError(c)
                Spacer(Modifier.height(PlayerMetrics.SCRUB_TOP))
                PlayerScrub(c.shownPosition, c.state, c.tint, c.parts, c.onScrub, c.onScrubEnd)
                Spacer(Modifier.height(PlayerMetrics.TRANSPORT_TOP))
                PlayerTransport(c.state, c.tint, c.onTint, playback = c.playback, parts = c.parts)
                Spacer(Modifier.height(PlayerMetrics.CHIPS_TOP))
                PlayerChips(
                    c.speed, c.maxSpeed, c.sleepLeft, c.pitch, c.tint, c.onTint, c.playback,
                    centred = true,
                ) { c.vm.prefs.setPitchMode(it.id) }
            }
            }
            // The pull-up handle is dropped in two columns: it needs a strip of height at
            // the bottom of the whole screen, and sideways that strip is the room the
            // transport is using. The queue is still reachable from the bar.
            if (!LocalFaceLandscape.current) {
                Spacer(Modifier.height(16.dp))
                if (c.state.canStep) QueueHandle(c.state, c.onQueue)
                else Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// ── D: immersive ──────────────────────────────────────────────────────────────

/**
 * The picture is the screen, and the controls tap away.
 *
 * Two background layers, not one: filling a tall screen with a square image crops it to a
 * band, worst of all for a 9:16 video frame, so the blurred copy fills and the sharp one is
 * contained on top of it. Nothing is stretched and nothing is lost - which was the specific
 * objection to the first version of this face.
 *
 * The controls FADE rather than unmount, so a tap always lands on something: a control that is
 * gone cannot be brought back by pressing where it was.
 */
@Composable
private fun BoxScope.ImmersiveFace(c: PlayerCtx) {
    var chrome by remember { mutableStateOf(true) }
    ImmersiveBackdrop(
        c.art, c.isVideo, c.state.playing, c.source,
        pulse = c.signal?.swing,
        pulseDepth = c.pulseDepth,
    )
    dev.niccc2007.filet.playback.LivingGlow(
        base = c.tint,
        on = c.glow,
        running = c.state.playing,
        strength = dev.niccc2007.filet.playback.GLOW_OVER_ART * c.vibrance,
        pulse = c.signal?.swing,
        pulseDepth = c.pulseDepth,
        tints = c.artTint.lights(halo = false),
    )
    ImmersiveVeil()
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { chrome = !chrome }
        },
    )
    // Framed like the other four, though this face needs no two-column arrangement: its
    // artwork IS the screen and its controls are already pinned to the bottom, which is
    // correct sideways. The frame is here so the shape is declared on every face rather than
    // on four of them - a shared part that reads it would otherwise get `false` on this one
    // and be drawing for a portrait that is not there.
    //
    // The frame takes the safe area itself now, on every face, so the shape is measured from the
    // space actually available with the navigation bar already taken off.
    FaceFrame {
        AnimatedVisibility(visible = chrome, enter = fadeIn(), exit = fadeOut()) {
            // Over the band that darkens the top of the artwork, in either theme.
            FaceTopBar(c, overDark = true)
        }
        Spacer(Modifier.weight(1f))
        AnimatedVisibility(visible = chrome, enter = fadeIn(), exit = fadeOut()) {
            Column {
                if (c.state.error != null) {
                    Text(
                        c.state.error.orEmpty(),
                        fontSize = 12.sp,
                        color = Filet.colors.warn,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    )
                }
                if (c.isVideo) {
                    // The one thing this face could not do. Every other face puts a WATCH
                    // badge on its artwork; here the artwork IS the screen, so the way back
                    // to the picture goes in the chrome with everything else.
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WatchChip(onWatch = c.onWatch)
                    }
                }
                MiniControls(
                    state = c.state,
                    title = c.title,
                    sub = c.sub,
                    shownPosition = c.shownPosition,
                    tint = c.tint,
                    onTint = c.onTint,
                    playback = c.playback,
                    parts = c.parts,
                    onQueue = c.onQueue,
                    onScrub = c.onScrub,
                    onScrubEnd = c.onScrubEnd,
                )
            }
        }
    }
}

/**
 * Put the record down: stop the engine, hand the position back, carry on.
 *
 * The player is seeked to where the scratch left it rather than to where it was paused, or
 * letting go would undo the whole gesture - and it resumes only if it was playing when the
 * finger landed, because scratching a paused track should leave it paused.
 */
private fun endScratch(
    c: PlayerCtx,
    engine: androidx.compose.runtime.MutableState<ScratchEngine?>,
    resumeAfter: androidx.compose.runtime.MutableState<Boolean>,
    scope: kotlinx.coroutines.CoroutineScope,
    /** Where the FINGER left the record. */
    landedAt: Long,
) {
    val live = engine.value
    // The handle goes down where the finger left it, whether or not the sound was
    // following - that is also what takes the scrub bar off its override.
    c.onScrubEnd(landedAt)
    if (live == null) return
    engine.value = null
    live.seekToward(landedAt)
    scope.launch {
        live.close()
        // The finger's position, not the engine's. They are within a few tens of
        // milliseconds of each other by construction, and the one the player should
        // continue from is the one the picture and the handle are both showing.
        c.playback.seekTo(landedAt)
        // Only if it was playing when the finger landed. Scratching a paused track and
        // having it start is the player deciding something nobody asked it to.
        if (resumeAfter.value) c.playback.resume()
    }
}

/**
 * The Halo disc as a turntable platter: a rate, and an angle integrated from it. Pure.
 *
 * Modelled on a belt-drive deck, which is what a spinning record is read as. Three time
 * constants, each a distinct physical situation:
 *
 * - **Spin-up**, [SPIN_UP_S]: play from a stop - the motor pulling against the platter's mass.
 * - **Coast-down**, [SPIN_DOWN_S]: pause - no motor, only bearing friction, so slower.
 * - **Scratch recovery**, [RECOVER_S]: letting go of a scratch while playing - the motor yanks
 *   the platter back to speed, much faster than a cold start.
 *
 * Bug identified here: the turn was a wall-clock angle that froze on pause and jumped to
 * wherever the clock had got to on resume, so the record stopped dead and then teleported.
 * Integrating a rate cannot jump; every change of speed is a curve.
 *
 * The speed itself is unchanged: one turn in [DISC_TURN_MS], slow enough that the artwork
 * stays readable.
 */
class Platter {
    /** Where the platter has turned to, in degrees, 0 to 360. */
    var angle = 0f
        private set

    /** How fast it turns, as a fraction of full speed. */
    var rate = 0f
        private set

    private var recovering = false

    /** A finger is holding it: the motor's turn stops, and on release it recovers. */
    fun grab() {
        rate = 0f
        recovering = true
    }

    /**
     * Advance by [dtSec] seconds. Returns false once it has come to rest with nothing driving
     * it, which is the signal for the caller's loop to end.
     */
    fun step(dtSec: Float, playing: Boolean): Boolean {
        // Clamped like the reference deck's frame step: a long gap is a pause in sampling, not
        // a reason to fling the platter.
        val dt = dtSec.coerceIn(0f, 0.05f)
        val target = if (playing) 1f else 0f
        val tau = when {
            !playing -> SPIN_DOWN_S
            recovering -> RECOVER_S
            else -> SPIN_UP_S
        }
        rate += (target - rate) * (1f - kotlin.math.exp(-dt / tau))
        if (recovering && kotlin.math.abs(rate - target) < 0.03f) recovering = false
        if (!playing && rate < REST_RATE) rate = 0f
        // the record goes round. that's the job
        angle = (angle + rate * 360f * 1000f / DISC_TURN_MS * dt) % 360f
        return playing || rate > 0f
    }

    companion object {
        const val SPIN_UP_S = 1.1f
        const val SPIN_DOWN_S = 2.2f
        const val RECOVER_S = 0.133f

        /** Below this it is at rest: a fiftieth of a degree a second. */
        const val REST_RATE = 0.002f
    }
}

/** One turn of the Halo disc, in milliseconds. */
const val DISC_TURN_MS = 24_000L
