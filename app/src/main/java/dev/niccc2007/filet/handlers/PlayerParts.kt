package dev.niccc2007.filet.handlers

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.CompositionLocalProvider
import dev.niccc2007.filet.playback.FaceShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Slider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.playback.Medium
import dev.niccc2007.filet.playback.NowPlaying
import dev.niccc2007.filet.playback.Repeat
import dev.niccc2007.filet.playback.Track
import dev.niccc2007.filet.playback.marqueeFade
import dev.niccc2007.filet.playback.rememberMarquee
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.dialogs.PanelHeading
import dev.niccc2007.filet.ui.dialogs.PanelPopover
import dev.niccc2007.filet.ui.dialogs.PanelRow
import dev.niccc2007.filet.ui.dialogs.PanelRule
import dev.niccc2007.filet.ui.dialogs.PanelSide
import dev.niccc2007.filet.ui.theme.Filet
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.border
import dev.niccc2007.filet.browser.movedItem
import dev.niccc2007.filet.browser.liftedIn
import dev.niccc2007.filet.browser.liftOnHold
import kotlinx.coroutines.launch
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.browser.ListName
import dev.niccc2007.filet.browser.spec
import dev.niccc2007.filet.browser.drawFitted
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.drawText

/**
 * The pieces every player face is built from.
 *
 * ## Why this file exists
 *
 * There are four faces. Four faces written as four screens is four transports, four scrub
 * bars and four queue panels, and the fourth copy of a control is the one that silently stops
 * matching the others - the player ends up with a repeat button that cycles the wrong way on
 * one layout and nobody notices for a month.
 *
 * So a face is only an ARRANGEMENT. Every control in it comes from here, and the only thing
 * `AudioScreen` does per face is decide what goes where and how big. That is also what keeps a
 * face cheap enough to be worth having: adding one is a layout, not a player.
 *
 * Measurements are the mock's, taken off the CSS rather than matched by eye - see
 * `filet-bar-dock-mock.html` section 3. Where a number appears here with no comment it is that
 * file's value at `423dp`.
 */

// ── the top bar ───────────────────────────────────────────────────────────────

/**
 * The bar across the top: close, where this is playing from, and the overflow.
 *
 * Replaces `ViewerBar` on the ambient faces. The difference is not decoration: a `ViewerBar`
 * states the FILE, and on a player the file's name is already the title in the middle of the
 * screen. What is missing there - and what the mock promotes to the bar - is the CONTEXT: which
 * folder this queue came from.
 *
 * `.pltop{display:flex;align-items:center;gap:10px;padding:12px 12px 2px}` with 36dp icons.
 *
 * Nothing in the bar says Uninterruptible is on. It was a shield beside the overflow, and a
 * mark beside the overflow is the language of notifications - "something new in here" - which
 * is the wrong thing to say about a setting that is simply on. The switch in the overflow shows
 * its state, as every switch there does.
 *
 * @param eyebrow the small upper line, which says what the line under it is.
 * @param context the line under it: the folder, as a path tail.
 * @param eyebrowColour the eyebrow's colour: the track's, made readable on the face's ground.
 *   See `FaceTopBar`.
 * @param contextColour the line under it.
 */
@Composable
fun PlayerTopBar(
    eyebrow: String,
    context: String,
    onClose: () -> Unit,
    eyebrowColour: Color,
    contextColour: Color,
    overflow: @Composable () -> Unit,
) {
    CentredBar(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp),
        gap = 10.dp,
        // A chevron DOWN, not a back arrow. The player is a thing that comes up over the app
        // and goes back down to a strip; an arrow pointing left promises the file list.
        start = { BarIcon(FiletIcons.Down, "Minimise the player", onClick = onClose) },
        end = { overflow() },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                eyebrow,
                fontSize = 8.5.sp,
                letterSpacing = 1.5.sp,
                color = eyebrowColour,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                context,
                fontSize = 11.5.sp,
                color = contextColour,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Classic's bar: close, the track's title and its place in the queue, and [end].
 *
 * Classic wore `ViewerBar`, which every other viewer wears and which starts its title at the
 * left, so the title sat wherever the close button left it rather than over the centred face
 * under it. Centred here by [CentredBar], like the ambient faces' bar: the icons at either end
 * cannot push it sideways.
 */
@Composable
fun ClassicTopBar(
    title: String,
    line: String,
    onClose: () -> Unit,
    end: @Composable () -> Unit,
) {
    val colors = Filet.colors
    CentredBar(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
        gap = 8.dp,
        start = { ViewerAction(FiletIcons.Back, "Close", onClick = onClose) },
        end = { Row(verticalAlignment = Alignment.CenterVertically) { end() } },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The track's name, so never dotted: it gives up size, then fades. See ListName.
            dev.niccc2007.filet.browser.ListNameText(
                title,
                MaterialTheme.colorScheme.onSurface,
                startSp = 13f,
                fontWeight = FontWeight.Medium,
                align = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (line.isNotEmpty()) {
                Text(line, fontSize = 9.5.sp, color = colors.fg2, maxLines = 1)
            }
        }
    }
}

/**
 * A bar with its middle centred on the BAR, not on the room between its two ends.
 *
 * Bug identified here: the player's top bar was a row - one button, the words, two buttons - so
 * the words were centred in what the buttons left, a button's width off to the left of the
 * screen's middle and of the title under it. Here each end takes its own width and the middle
 * gets the widest room that keeps it centred clear of the WIDER end, by [CentreSlot].
 */
@Composable
internal fun CentredBar(
    modifier: Modifier,
    gap: Dp,
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
    middle: @Composable () -> Unit,
) {
    androidx.compose.ui.layout.Layout(contents = listOf(start, middle, end), modifier = modifier) { (s, m, e), c ->
        val loose = c.copy(minWidth = 0, minHeight = 0)
        val sp = s.map { it.measure(loose) }
        val ep = e.map { it.measure(loose) }
        val total = c.maxWidth
        val room = CentreSlot.room(total, sp.maxOfOrNull { it.width } ?: 0, ep.maxOfOrNull { it.width } ?: 0, gap.roundToPx())
        val mp = m.map { it.measure(loose.copy(maxWidth = room)) }
        val height = (sp + mp + ep).maxOfOrNull { it.height }?.coerceAtLeast(c.minHeight) ?: c.minHeight
        layout(total, height) {
            sp.forEach { it.place(0, (height - it.height) / 2) }
            mp.forEach { it.place(CentreSlot.x(total, it.width), (height - it.height) / 2) }
            ep.forEach { it.place(total - it.width, (height - it.height) / 2) }
        }
    }
}

/** Where the middle of a [CentredBar] goes. Pure, so the arithmetic is tested. */
internal object CentreSlot {

    /** The widest the middle may be in a bar [total] wide: centred, it stays [gap] clear of the wider end. */
    fun room(total: Int, start: Int, end: Int, gap: Int): Int =
        (total - 2 * (maxOf(start, end) + gap)).coerceAtLeast(0)

    /** The middle's left edge, for a middle [width] wide: centred on the whole bar. */
    fun x(total: Int, width: Int): Int = (total - width) / 2
}

/** One 36dp round button in the top bar. `.pltop .ico{width:36px;height:36px;border-radius:18px}` */
@Composable
fun BarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    lit: Boolean = false,
    tint: Color = Filet.colors.accent,
    /** Something behind this button is working. See `ActivityDots`. */
    dot: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            // `.ico.mode.on{color:var(--pal);background:var(--palSoft)}`
            .background(if (lit) tint.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, label,
            tint = if (lit) tint else colors.fg2,
            modifier = Modifier.size(19.dp),
        )
        if (dot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(tint),
            )
        }
    }
}

/** The overflow, with the actions that are neither modes nor frequent. */
@Composable
fun PlayerOverflow(
    face: dev.niccc2007.filet.playback.PlayerFace,
    onFace: (dev.niccc2007.filet.playback.PlayerFace) -> Unit,
    onExternal: () -> Unit,
    onShare: () -> Unit,
    onProperties: () -> Unit,
    /**
     * The file's own rows, the ones its hold menu has, for the track playing now. Given, they
     * take a page of their own in place of the three written out at the foot of the main one,
     * which were a few of them.
     */
    file: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onSaveQueue: (() -> Unit)? = null,
    /** Whether anything may pause the music, with its switch. See [PlayerTopBar]. */
    uninterrupted: Boolean? = null,
    onUninterrupted: (() -> Unit)? = null,
    /** Aurora's own switch. Null on every other face, where it does nothing. */
    scratch: Boolean? = null,
    onScratch: (() -> Unit)? = null,
    /** How much track a turn of the disc is worth, 0 to 1, with its own readout. */
    travel: Float? = null,
    travelLabel: String? = null,
    onTravel: ((Float) -> Unit)? = null,
    /** The background glow, which every face has. */
    glow: Boolean? = null,
    onGlow: (() -> Unit)? = null,
    /** How bright the mist round the DISC is, 0 to 1. Null on a face with no disc. */
    glowStrength: Float? = null,
    onGlowStrength: ((Float) -> Unit)? = null,
    /**
     * How vibrant the coloured background is, 0 to 1. Null on Classic, which has none.
     *
     * A separate control from [glowStrength] on purpose - see `Prefs.vibrancy`. They were one
     * number, and that is why a slider called "glow strength" appeared on looks where nothing
     * it changed was visible.
     */
    vibrancy: Float? = null,
    onVibrancy: ((Float) -> Unit)? = null,
    /** The glow answering the music. Null when the glow is off - it is its sub-switch. */
    pulse: Boolean? = null,
    onPulse: (() -> Unit)? = null,
    /**
     * This track's own beat correction in ms, positive is later, with its step and its reset.
     * Null when there is no pulse to correct. See `BeatNudge`.
     */
    nudge: Int? = null,
    onNudge: ((Int) -> Unit)? = null,
    onNudgeReset: (() -> Unit)? = null,
    /** What counts as a beat, 0 to 1 across the allowed gain. Null when the pulse is off. */
    sense: Float? = null,
    onSense: ((Float) -> Unit)? = null,
    /** How far a beat swings the glow, 0 to 1. Null when the pulse is off. */
    depth: Float? = null,
    onDepth: ((Float) -> Unit)? = null,
    /**
     * How far the beat wave sits off the artwork, and how deep its peaks are.
     *
     * Null on any face with no wave on it, which is every face except Aurora. These were
     * offered everywhere and did nothing on four looks out of five.
     */
    waveGap: Float? = null,
    onWaveGap: ((Float) -> Unit)? = null,
    waveSize: Float? = null,
    onWaveSize: ((Float) -> Unit)? = null,
    waveRest: Float? = null,
    onWaveRest: ((Float) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(PanelPage.MAIN) }
    val colors = Filet.colors
    // The beat map's readout lives only where there is a wave to show for it - see
    // `PlayerFace.hasWave`. A bar and a button on a look that draws no wave would be a control
    // that does nothing visible, and the dot with them: a dot for work this panel cannot show.
    val beatShown = face.hasWave
    val beat by dev.niccc2007.filet.playback.BeatWork.progress.collectAsState()
    val working by dev.niccc2007.filet.playback.BeatWork.dot.collectAsState()
    // Opening the panel while it runs is having seen it, and the dot goes.
    if (open && beatShown) {
        LaunchedEffect(beat.run) { dev.niccc2007.filet.playback.BeatWork.panelSeen() }
    }
    Box {
        BarIcon(FiletIcons.More, "More", dot = beatShown && working) { open = true; page = PanelPage.MAIN }
        if (open) {
            // The kit's panel: the same card as the mini player's Background glow. It was a private
            // copy, whose hairlines vanished in dark palettes (lineSoft on raised) and whose glow page
            // had no height cap, so it ran off a short screen with no way to scroll.
            PanelPopover(
                side = PanelSide.BELOW,
                onDismiss = { open = false; page = PanelPage.MAIN },
                gap = 8.dp,
            ) {
                when (page) {
                    PanelPage.FACES -> {
                        PanelBack("THE LOOK") { page = PanelPage.MAIN }
                        for (f in dev.niccc2007.filet.playback.PlayerFace.entries) {
                            FaceRow(f, f == face) {
                                open = false
                                page = PanelPage.MAIN
                                onFace(f)
                            }
                        }
                    }

                    // ── the light, on its own page ──────────────────────────────
                    //
                    // Seven sliders used to sit on the panel's front page, under two
                    // switches, on a 254dp popup over the thing they were changing. Every
                    // one of them earns its place and all of them together are a wall -
                    // and the two controls somebody opens this panel for most often, the
                    // look and the queue, were below the wall.
                    //
                    // The panel already knew how to be two pages: the look picker has
                    // worked that way from the start. This is the same mechanism, so it
                    // costs no new concept, and the front page is now six rows.
                    PanelPage.GLOW -> {
                        PanelBack("GLOW AND BEAT") { page = PanelPage.MAIN }
                        // Three independent things, drawn as three. They were nested
                        // under one switch, which is how the strength control came to be
                        // hidden on four of the five faces and to disappear on the fifth
                        // whenever the disc's glow was turned off - the backdrop it
                        // governs is on every face and has no switch at all.
                        // The background first: it is the thing the whole player sits
                        // on, and it is the one every look here has.
                        if (vibrancy != null && onVibrancy != null) {
                            PanelSlider(
                                "Background colour", vibrancy, onChange = onVibrancy,
                            )
                        }
                        // Then the disc's own light - switch, then how strong it is,
                        // in that order so the slider reads as belonging to the switch
                        // above it rather than to the background above that.
                        if (glow != null && onGlow != null) {
                            PanelRow("Glow around the disc", colors.accent, glow, onClick = onGlow)
                        }
                        if (glowStrength != null && onGlowStrength != null) {
                            PanelSlider(
                                "How far the disc glows", glowStrength,
                                onChange = onGlowStrength,
                            )
                        }
                        if (pulse != null && onPulse != null) {
                            PanelRow("Pulse on the beat", colors.accent, pulse, onClick = onPulse)
                            // First under the switch: it is the one row here that is about
                            // this record rather than every record.
                            if (pulse && nudge != null && onNudge != null && onNudgeReset != null) {
                                PanelNudge(nudge, onNudge, onNudgeReset)
                            }
                            if (pulse && sense != null && onSense != null) {
                                // Which beats fire, as against how far they move.
                                // Both exist because neither can do the other's job.
                                PanelSlider("Sensitivity", sense, onChange = onSense)
                            }
                            if (pulse && depth != null && onDepth != null) {
                                PanelSlider("How much it reacts", depth, onChange = onDepth)
                            }
                            if (pulse && waveGap != null && onWaveGap != null) {
                                PanelSlider("Wave distance", waveGap, onChange = onWaveGap)
                            }
                        }
                    }

                    // And the record's two, which only exist on a face that has one.
                    PanelPage.DISC -> {
                        PanelBack("THE RECORD") { page = PanelPage.MAIN }
                        if (travel != null && onTravel != null) {
                            PanelSlider(
                                "Disc travel", travel, travelLabel, sub = false, onTravel,
                            )
                        }
                        if (scratch != null && onScratch != null) {
                            PanelRow("Sound follows the disc", colors.accent, scratch, onClick = onScratch)
                        }
                    }

                    PanelPage.MAIN -> {
                        PanelHeading("Now playing")
                        if (beatShown) {
                            PanelBeatMap(beat) { dev.niccc2007.filet.playback.BeatWork.requestRebuild() }
                            PanelRule()
                        }
                        // The face switcher is here rather than only in Settings. Five
                        // looks are worth nothing if changing them means leaving the thing
                        // you are looking at - this is the one screen where it shows.
                        PanelRow(
                            "Look", colors.accent, null,
                            icon = FiletIcons.Eye, value = face.label, chevron = true,
                        ) { page = PanelPage.FACES }
                        if (onAddToPlaylist != null) {
                            PanelRow("Add to a playlist", colors.accent, null, icon = FiletIcons.Rows) {
                                open = false
                                onAddToPlaylist()
                            }
                        }
                        if (onSaveQueue != null) {
                            // "Save the queue" rather than "new playlist": the queue is
                            // already a list somebody arranged by playing it, and this
                            // keeps THAT rather than opening an empty one to fill in.
                            PanelRow("Save the queue", colors.accent, null, icon = FiletIcons.Save) {
                                open = false
                                onSaveQueue()
                            }
                        }
                        // A switch, so the panel stays open: its own state is the answer.
                        if (uninterrupted != null && onUninterrupted != null) {
                            PanelRule()
                            PanelRow("Uninterruptible", colors.accent, uninterrupted, onClick = onUninterrupted)
                        }
                        // One row each for the two groups of settings, with the state in
                        // the trailing label so the panel still says what is on without
                        // being opened.
                        // Reachable whenever the page has anything on it, which is not
                        // the same as "this face has a disc glow".
                        //
                        // Bug identified here: the switch on this page became the DISC's
                        // glow, which only Halo has, and the row was gated on that switch
                        // being offered - so on Ambient, Editorial and Immersive the whole
                        // page vanished, taking the pulse, the sensitivity and the
                        // strength with it. Those faces all pulse; they simply have no
                        // disc to ring. Strength applies to every face there is.
                        if (glow != null || pulse != null || onGlowStrength != null || onVibrancy != null) {
                            PanelRule()
                            PanelRow(
                                "Glow and beat", colors.accent, null,
                                icon = FiletIcons.Eye, chevron = true,
                                value = when {
                                    pulse == true -> "beat"
                                    glow == false -> "no disc glow"
                                    else -> "on"
                                },
                            ) { page = PanelPage.GLOW }
                        }
                        if (travel != null || scratch != null) {
                            PanelRow(
                                "The record", colors.accent, null,
                                icon = FiletIcons.Audio, value = travelLabel, chevron = true,
                            ) { page = PanelPage.DISC }
                        }
                        PanelRule()
                        // Bug identified here: with a This file page, this panel drew only the way to
                        // it, while the page left out Share, Details and Open with as this panel's own
                        // rows, so the player had none of the three. Share is here either way; the page
                        // has the other two. PLAYER_PANEL_HAS is what the page leaves out.
                        PanelRow("Share", colors.accent, null, icon = FiletIcons.Share) { open = false; onShare() }
                        if (file != null) {
                            PanelRow("This file", colors.accent, null, icon = FiletIcons.Folder, chevron = true) { page = PanelPage.FILE }
                        } else {
                            PanelRow("Open with", colors.accent, null, icon = FiletIcons.Open) {
                                open = false
                                onExternal()
                            }
                            PanelRow("Details", colors.accent, null, icon = FiletIcons.Info) {
                                open = false
                                onProperties()
                            }
                        }
                    }

                    PanelPage.FILE -> {
                        PanelBack("THIS FILE") { page = PanelPage.MAIN }
                        if (file != null) file(this) { open = false }
                    }
                }
            }
        }
    }
}

/**
 * Which page of the player's panel is showing.
 *
 * The panel was one page with two switches and seven sliders on it, which is a wall of controls
 * over the very thing they change - and the two rows somebody opens it for most, the look and
 * the queue, sat above that wall and got lost in it. It already knew how to be two pages for
 * the look picker; this is the same mechanism with two more.
 */
private enum class PanelPage { MAIN, FACES, GLOW, DISC, FILE }

/**
 * A page's heading, with the way back out of it.
 *
 * The look picker had no way back: it was reached by tapping Look and left by dismissing the
 * whole panel, which with two more pages would mean three dead ends. One row, at the top, where
 * a heading already was.
 */
@Composable
private fun PanelBack(text: String, onBack: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onBack)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            FiletIcons.Back,
            null,
            tint = colors.fg3,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.3.sp,
            color = colors.fg3,
        )
    }
}

/**
 * A labelled slider, sized for the panel rather than for a settings page.
 *
 * Indented to the sub-switch's margin, because that is what it belongs to, and drawn with
 * the thumb small: at 254dp wide a Material slider's default furniture is most of the row.
 */
@Composable
private fun PanelSlider(
    label: String,
    value: Float,
    /** What the current value actually means, where that is not obvious from the name. */
    detail: String? = null,
    /** False for a control that is not a sub-setting of the switch above it. */
    sub: Boolean = true,
    onChange: (Float) -> Unit,
) {
    val colors = Filet.colors
    Column(
        Modifier.padding(start = if (sub) 31.dp else 17.dp, end = 17.dp, top = 2.dp, bottom = 4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 10.5.sp, color = colors.fg3, modifier = Modifier.weight(1f))
            if (detail != null) Text(detail, fontSize = 10.5.sp, color = colors.accent)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.height(22.dp),
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = colors.sunken,
            ),
        )
    }
}

/**
 * The beat map: what it is doing, how far it has got, and a way to make it again.
 *
 * Every figure here is read from the work itself - see `BeatProgress`. Decoding shows a bar only
 * when the decoder reports how far through the file it is; without that it says so in words.
 * A bar that moved on a timer would be worse than none, because this row exists for somebody
 * who does not trust that the work is happening.
 */
@Composable
private fun PanelBeatMap(p: dev.niccc2007.filet.playback.BeatProgress, onBuild: () -> Unit) {
    val colors = Filet.colors
    val pct = p.fraction?.let { (it * 100).toInt().coerceIn(0, 100) }
    val status = when (p.phase) {
        dev.niccc2007.filet.playback.BeatPhase.IDLE -> "not running"
        dev.niccc2007.filet.playback.BeatPhase.DECODING -> if (pct == null) "reading the file" else "reading the file $pct%"
        dev.niccc2007.filet.playback.BeatPhase.MEASURING -> "measuring ${pct ?: 0}%"
        dev.niccc2007.filet.playback.BeatPhase.DONE -> if (p.cached) "ready, from the cache" else "ready"
    }
    Column(Modifier.padding(horizontal = 17.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Beat map", fontSize = 12.5.sp, color = colors.fg2)
            Spacer(Modifier.width(8.dp))
            Text(
                status,
                fontSize = 10.5.sp,
                color = if (p.working) colors.accent else colors.fg3,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (p.working) "Building" else "Build",
                fontSize = 11.sp,
                color = if (p.working) colors.fg3 else colors.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (p.working) colors.sunken else colors.accent.copy(alpha = 0.12f))
                    .clickable(enabled = !p.working, onClick = onBuild)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
        val shown = p.fraction
        if (p.working && shown != null) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = { shown },
                color = colors.accent,
                trackColor = colors.sunken,
                modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp),
            )
        }
        if (p.working) {
            Text(
                "This process can be canceled in the activity list.",
                fontSize = 9.5.sp,
                color = colors.fg3,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * "This song · − +30 ms later + · ↺": the pulse earlier or later for this record alone.
 *
 * 10 ms a tap, quicker the longer a button is held ([BeatNudge.holdDelay]). The reset is drawn
 * only when there is something to reset. Steps are handed on as a difference rather than a new
 * value, so a held button stepping faster than the panel redraws still counts every step.
 */
@Composable
private fun PanelNudge(nudge: Int, onNudge: (Int) -> Unit, onReset: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 31.dp, end = 13.dp, top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("This song", fontSize = 10.5.sp, color = colors.fg3, maxLines = 1, modifier = Modifier.weight(1f))
        NudgeButton("−", "Pulse 10 ms earlier") { onNudge(-dev.niccc2007.filet.playback.BeatNudge.STEP_MS) }
        Text(
            dev.niccc2007.filet.playback.BeatNudge.label(nudge),
            fontSize = 10.sp,
            color = if (nudge != 0) colors.accent else colors.fg3,
            maxLines = 1,
            softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.width(80.dp),
        )
        NudgeButton("+", "Pulse 10 ms later") { onNudge(dev.niccc2007.filet.playback.BeatNudge.STEP_MS) }
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            if (nudge != 0) {
                Icon(
                    FiletIcons.Undo,
                    "Back to 0 ms for this song",
                    tint = colors.fg3,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onReset)
                        .padding(5.dp),
                )
            }
        }
    }
}

/** A step button for [PanelNudge] that repeats while held, faster the longer it is. */
@Composable
private fun NudgeButton(glyph: String, label: String, onStep: () -> Unit) {
    val colors = Filet.colors
    val step by rememberUpdatedState(onStep)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (down) colors.accent.copy(alpha = 0.24f) else colors.sunken)
            .semantics {
                contentDescription = label
                role = androidx.compose.ui.semantics.Role.Button
                onClick(label) { step(); true }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    down = true
                    step()
                    val run = scope.launch {
                        var repeat = 0
                        while (true) {
                            // the longer you press the faster it goes. classic
                            kotlinx.coroutines.delay(dev.niccc2007.filet.playback.BeatNudge.holdDelay(repeat))
                            step()
                            repeat++
                        }
                    }
                    tryAwaitRelease()
                    run.cancel()
                    down = false
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.fg2)
    }
}

/** One look, with the sentence that says what it is. */
@Composable
private fun FaceRow(
    f: dev.niccc2007.filet.playback.PlayerFace,
    picked: Boolean,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 17.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                f.label,
                fontSize = 12.5.sp,
                fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                color = if (picked) colors.accent else colors.fg2,
            )
            Text(f.about, fontSize = 9.5.sp, lineHeight = 12.sp, color = colors.fg3)
        }
        if (picked) {
            Spacer(Modifier.width(10.dp))
            Icon(
                FiletIcons.Check, null,
                tint = colors.accent, modifier = Modifier.size(14.dp),
            )
        }
    }
}

// ── the artwork ───────────────────────────────────────────────────────────────

/**
 * The square: cover art, a looping peek of the video, or the placeholder.
 *
 * Shrinks when paused, and the shadow goes with it - the only feedback a player screen can
 * give about its own state without words. The shadow is animated rather than fixed because a
 * card that changes size under a constant shadow reads as a scaling bitmap rather than as an
 * object lifting.
 *
 * `.art{border-radius:20px;box-shadow:0 22px 50px rgba(0,0,0,.6)}`,
 * `.art.paused{transform:scale(.885)}`.
 */
/**
 * The outer column of a player face: measures the screen once and tells everything inside it
 * what shape it is.
 *
 * ## Why the measuring is here and not in [FaceLayout]
 *
 * Three groups need the answer and only one of them is the art-and-controls pair: the bar at the
 * top drops a label sideways, the queue handle at the bottom is dropped entirely because the
 * strip of height it needs is the room the transport is using, and [artSizing] caps the picture
 * on the axis that is scarce. Measured inside the layout, the parts outside it would have to
 * measure for themselves, from a different box, and could disagree. One measurement, one local.
 */
@Composable
fun FaceFrame(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Inside the safe area: clear of the navigation bar along the bottom (or a side, sideways)
    // and of a camera cutout. The faces draw their backdrops as siblings BEFORE this frame, so
    // the picture still runs edge to edge; only the controls move. And the shape is measured
    // from what is left, which is the room the controls actually have.
    //
    // Bug identified here: only Immersive was inset. On the other four, three-key navigation
    // covered the queue handle - Up next and the track count - and a look that hides the status
    // bar put the top bar's buttons under a punch-hole camera.
    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        CompositionLocalProvider(
            LocalFaceLandscape provides FaceShape.sideBySide(maxWidth.value, maxHeight.value),
        ) {
            Column(Modifier.fillMaxSize(), content = content)
        }
    }
}

/**
 * The two halves of a player - the picture, and everything done to it - arranged for the shape
 * of the screen.
 *
 * ## Why one primitive and not five landscape layouts
 *
 * There are five faces and each was a single vertical `Column`, so sideways each of them broke
 * the same way and would have been fixed the same way five times. Written once, a sixth face
 * gets a working landscape layout by construction rather than by somebody remembering. The
 * decision itself is not here - [FaceShape] owns it and is tested - so the five faces cannot
 * disagree about when to switch.
 *
 * ## What each face still decides
 *
 * Everything that makes it that face. This only says where the two groups GO: the artwork block
 * is whatever that face draws for a picture, halo and pulse and all, and the controls block is
 * its own title, scrubber, transport and chips in its own order. Nothing here draws anything.
 *
 * In two columns the artwork is sized by HEIGHT rather than width - `fillMaxHeight` with a
 * square ratio - because in landscape height is the scarce axis, and sizing a square by the
 * wide axis is what made the picture overflow the screen it was meant to fit inside.
 *
 * Reads the shape rather than measuring it. [FaceFrame] measures once, at the top of the face,
 * so the bar and the queue handle outside this layout get the same answer - measuring again
 * here would give a second answer from a smaller box and the parts would disagree.
 */
@Composable
fun FaceLayout(
    modifier: Modifier = Modifier,
    /** Padding inside the controls half, so a face keeps its own margins. */
    controlsPadding: Dp = 0.dp,
    art: @Composable () -> Unit,
    controls: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalFaceLandscape.current) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            // WEIGHTED, and that is the load-bearing part.
            //
            // Compose measures the unweighted children first, so the controls below claim the
            // height they need and the artwork is handed whatever is left. Without this the
            // picture sizes itself against the full screen and the controls are pushed off the
            // bottom - which is precisely the fault this layout was written to fix, reproduced
            // in the other orientation.
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { art() }
            controls()
        }
        return
    }
    // Already clear of the navigation bar, which sideways is a strip along the bottom (gestures)
    // or a side (buttons): [FaceFrame] takes the safe area for the whole face. Before it did,
    // this row was inset itself, because the picture was centred in a box that ran under the
    // gesture bar and sat low.
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.weight(FaceShape.ART_SHARE).fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) { art() }
        Box(
            Modifier
                .weight(1f - FaceShape.ART_SHARE)
                .fillMaxHeight()
                .padding(horizontal = controlsPadding),
            contentAlignment = Alignment.Center,
        ) {
            // Capped, so on a tablet the scrubber is a length a thumb can travel rather than the
            // width of half the screen.
            Column(
                Modifier.widthIn(max = FaceShape.CONTROLS_MAX_DP.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                content = controls,
            )
        }
    }
}

/**
 * The artwork's own modifier: the largest square that fits, whichever way up the screen is.
 *
 * ## Why it names no axis
 *
 * The first cut of this said `fillMaxWidth().aspectRatio(1f)` stacked and `fillMaxHeight(...)`
 * side by side. The stacked half is the shape the faces already had and it is WRONG, which is
 * how a round of "landscape support" broke portrait: `fillMaxWidth` pins the width to the
 * maximum, so the square's height becomes the full width of the screen, and on a tall phone
 * that pushed the title, the scrubber, the transport and the chips off the bottom. The
 * original faces got away with it only because each one also carried a `weight(1f, fill =
 * false)` in the same modifier chain, which is the part that bounded it - and that is exactly
 * what was dropped when the chains were replaced.
 *
 * `aspectRatio` on its own is the whole answer. Given a container that bounds both axes it
 * tries the full width first and falls back to the full height when that would not fit, which
 * is "the largest square that fits" in one call and in either orientation. Nothing here has to
 * know which way up the screen is; [FaceLayout] bounds the container and this fills it.
 */
@Composable
fun artSizing(inset: Dp = 0.dp): Modifier = Modifier.padding(inset).aspectRatio(1f)

/**
 * Whether the face being drawn is in its two-column arrangement.
 *
 * A composition local rather than a parameter threaded through every part, because the parts
 * that need to know are several layers down - the artwork, and whichever of the chips a face
 * drops for room - and most of the layers in between have no business carrying it.
 */
val LocalFaceLandscape = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun PlayerArt(
    art: android.graphics.Bitmap?,
    isVideo: Boolean,
    playing: Boolean,
    source: android.net.Uri?,
    plain: Boolean,
    modifier: Modifier = Modifier,
    radius: Dp = 20.dp,
    badge: Boolean = true,
) {
    val colors = Filet.colors
    val lift by animateFloatAsState(
        if (playing || plain) 1f else 0.885f,
        animationSpec = tween(380),
        label = "art lift",
    )
    val still: @Composable () -> Unit = {
        val picture = art
        if (picture != null) {
            Image(
                picture.asImageBitmap(), "Cover art",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            // No embedded art is normal, not a failure, so the placeholder is a piece of the
            // design rather than an error state.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    if (isVideo) FiletIcons.Video else FiletIcons.Audio, null,
                    tint = colors.accent.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxSize(0.32f),
                )
            }
        }
    }
    Box(
        modifier
            .then(
                if (plain) Modifier
                else Modifier
                    .graphicsLayer { scaleX = lift; scaleY = lift }
                    .shadow(
                        elevation = (34 * lift * lift).dp,
                        shape = RoundedCornerShape(radius),
                        clip = false,
                    ),
            )
            .clip(RoundedCornerShape(if (plain) 14.dp else radius))
            .background(colors.raised),
        contentAlignment = Alignment.Center,
    ) {
        if (isVideo) {
            dev.niccc2007.filet.playback.VideoPeekView(
                source = source,
                playing = playing,
                modifier = Modifier.fillMaxSize(),
                placeholder = still,
            )
        } else {
            still()
        }
    }
}

/**
 * The VIDEO pill on the artwork.
 *
 * Said on the picture rather than in a sentence under it, because the picture is the thing
 * that looks wrong: a music player holding a video is confusing until something names it.
 */
@Composable
fun BoxScope.VideoBadge(onWatch: () -> Unit, inset: Dp = 10.dp) {
    Row(
        Modifier
            .align(Alignment.TopStart)
            .padding(inset)
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onWatch)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FiletIcons.Video, null, tint = Color.White, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            "WATCH",
            fontSize = 9.sp,
            letterSpacing = 0.9.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
        )
    }
}

// ── the title block ───────────────────────────────────────────────────────────

/**
 * The title, what it came from, and the heart.
 *
 * Left-aligned on the ambient faces and centred on Classic. A centred title under a centred
 * square is a poster; a left-aligned one beside an action is a player, and the mock chose the
 * second because the row then has somewhere for the heart to live that is not a floating
 * button.
 *
 * `.meta{padding:24px 28px 0}`, `.ttl{font-size:22px;font-weight:750;letter-spacing:-.5px}`.
 *
 * ## There is no Watch here any more
 *
 * There used to be, and it meant Ambient, Editorial and Aurora each carried TWO - a badge on
 * the artwork and a chip beside the artist - which is what got reported. The badge is the one
 * that stays: it is on the thing it acts on, so pressing the picture to get the picture moving
 * is the obvious gesture, and it also marks the artwork as a still frame rather than a cover.
 * [WatchChip] exists for Immersive alone, where the artwork is the whole screen and has no
 * corner to put a badge in, and Classic keeps its own "playing as audio - Watch" line because
 * that face explains itself in words. One per face, and this block does one job.
 */
@Composable
fun PlayerTitleBlock(
    title: String,
    sub: String,
    isVideo: Boolean,
    centred: Boolean,
    titleSize: androidx.compose.ui.unit.TextUnit = 22.sp,
    bookmarked: Boolean,
    tint: Color,
    onHeart: () -> Unit,
    /** Whether a title too long to fit may scroll. False holds it at its start. */
    scrolling: Boolean = true,
) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // A centred title with a 38dp button only on its right is not centred: the text sits
        // half a button to the left of the middle, which is just enough to read as a mistake
        // rather than as a choice. An empty one of the same size on the other side fixes it
        // with no control nobody asked for.
        if (centred) Spacer(Modifier.size(38.dp))
        Column(
            Modifier.weight(1f),
            horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            MarqueeTitle(title, centred = centred, size = titleSize, running = scrolling)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isVideo) {
                    Icon(
                        FiletIcons.Video, null,
                        tint = colors.fg3, modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    sub,
                    fontSize = 13.sp,
                    color = colors.fg2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        // Bookmarks, not a second list of favourites. Filet already has one place that means
        // "keep this where I can find it", and a heart that fed a different one would be two
        // answers to the same question - with the second invisible everywhere else in the app.
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .clickable(onClick = onHeart),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (bookmarked) FiletIcons.HeartFilled else FiletIcons.Heart,
                if (bookmarked) "In Favourites \u2014 tap to remove" else "Add to Favourites",
                tint = if (bookmarked) tint else colors.fg3,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

/**
 * A title that scrolls only when it does not fit.
 *
 * A filename is not a song title: it is long, it has no spaces and it cannot wrap, so ellipsis
 * always lost the end of it - which on `VID_20261009_120104` is the only part that differs
 * from its neighbours. Measured off the laid-out text rather than estimated from a character
 * count, because the answer depends on the font and on how wide the phone is.
 */
@Composable
fun MarqueeTitle(
    text: String,
    centred: Boolean,
    size: androidx.compose.ui.unit.TextUnit,
    colour: Color = MaterialTheme.colorScheme.onSurface,
    /**
     * Whether it may move at all. The callers pass "playing, and on screen": a marquee is a
     * frame-rate clock with an offscreen layer under it, and it ran on every screen the strip
     * is on - including underneath the full player and with the track paused.
     */
    running: Boolean = true,
    /** A soft shadow under the words, for a title standing over a bright ground (the strip's wash). */
    shadow: androidx.compose.ui.graphics.Shadow? = null,
) {
    var overflow by remember(text) { mutableFloatStateOf(0f) }
    val travel = rememberMarquee(overflow, running)
    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .marqueeFade(overflow > 2f),
        contentAlignment = if (centred) Alignment.Center else Alignment.CenterStart,
    ) {
        Text(
            text,
            fontSize = size,
            fontWeight = FontWeight.Bold,
            // Tightening overlaps joined letters: none for Arabic and its kin.
            letterSpacing = if (dev.niccc2007.filet.text.Clusters.joins(text)) 0.sp else (-0.5).sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            color = colour,
            style = if (shadow == null) androidx.compose.material3.LocalTextStyle.current else androidx.compose.material3.LocalTextStyle.current.copy(shadow = shadow),
            // Read INSIDE the graphicsLayer block, so a moving title invalidates the draw
            // phase rather than recomposing this text on every frame. Same fault as the glow
            // had, and it has been here longer - a title that does not fit is the common
            // case, not the rare one. See `rememberMarquee`.
            modifier = Modifier.graphicsLayer { translationX = travel.value },
            onTextLayout = { layout ->
                overflow = maxOf(
                    0f,
                    layout.multiParagraph.maxIntrinsicWidth - layout.size.width,
                )
            },
        )
    }
}

// ── scrub and transport ───────────────────────────────────────────────────────

/** The bar and its two clocks. `.bar{margin:22px 28px 0}` + `.times{margin:6px 28px 0}`. */
@Composable
fun PlayerScrub(
    /**
     * Where the playhead is drawn, read HERE. A function rather than a value, so the five
     * ticks a second recompose this bar and its two clocks and not the face around them.
     */
    shownPosition: () -> Long,
    state: NowPlaying,
    tint: Color,
    parts: PartControls,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
) {
    val colors = Filet.colors
    val shownPosition = shownPosition()
    ScrubBar(
        positionMs = shownPosition,
        durationMs = state.durationMs,
        enabled = state.durationMs > 0,
        fill = tint,
        marks = parts.marks(),
        onScrub = onScrub,
        onScrubEnd = onScrubEnd,
    )
    Row(Modifier.fillMaxWidth()) {
        Text(
            clockOf(shownPosition),
            fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = colors.fg3,
        )
        PartMiddle(parts, tint, MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
        Text(
            remainingOf(shownPosition, state.durationMs),
            fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = colors.fg3,
        )
    }
}

/** Shuffle, previous, play, next, repeat. `.tb.sm 40 / .tb.mid 48 / .tb.big 68`. */
@Composable
fun PlayerTransport(
    state: NowPlaying,
    tint: Color,
    onTint: Color,
    scale: Float = 1f,
    playback: dev.niccc2007.filet.playback.Playback,
    parts: PartControls,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TransportButton(
            FiletIcons.Shuffle, "Shuffle", size = (40 * scale).dp,
            active = state.shuffle, enabled = state.size > 2,
            fill = tint, onFill = onTint,
        ) { playback.setShuffle(!state.shuffle) }

        // Restart-then-jump is the player's rule, not the screen's. It used to be a
        // `position > 3_000L` branch written here, which meant the notification's Previous
        // button and this one behaved differently.
        TransportButton(FiletIcons.Prev, "Previous", size = (48 * scale).dp) { playback.previous() }

        TransportButton(
            if (state.playing) FiletIcons.Pause else FiletIcons.PlaySolid,
            if (state.playing) "Pause" else "Play",
            filled = true,
            size = (68 * scale).dp,
            enabled = state.current != null,
            // Borrowed from the artwork with a contrast floor forced onto it, so a dark track
            // cannot produce an invisible button. See ArtPalette.
            fill = tint,
            onFill = onTint,
        ) { playback.toggle() }

        TransportButton(FiletIcons.Next, "Next", size = (48 * scale).dp) { playback.next() }

        Box {
            // The glyph carries the state. See FiletIcons.RepeatOne.
            val look = RepeatLook.of(state.repeat, part = parts.on != null)
            var menu by remember { mutableStateOf(false) }
            TransportButton(
                look.icon, look.label,
                size = (40 * scale).dp,
                active = look.lit,
                fill = tint, onFill = onTint,
                onHold = { menu = true },
            ) {
                // The cycle lives on the player, because the notification's repeat button runs
                // the same one. Two copies of off-all-one-off is two places for the order to drift.
                parts.tap(playback::cycleRepeat)
            }
            RepeatMenu(parts, menu) { menu = false }
        }
    }
}

// ── the chip row ──────────────────────────────────────────────────────────────

/**
 * The sound sheet and the sleep timer.
 *
 * The genuinely secondary switches, and the row exists so they are not in the transport. Both
 * are real: the speed is `MediaPlayer.playbackParams` on the shared player, the volume and the
 * equaliser are `Sound`, and the timer pauses it. A chip that only looks like a control is
 * worse than no chip.
 *
 * `.chip{font-size:10.5px;padding:6px 11px;border-radius:50px}`.
 */
@Composable
fun PlayerChips(
    speed: Float,
    maxSpeed: Float,
    sleepMinutesLeft: Int,
    pitch: dev.niccc2007.filet.playback.PitchMode,
    tint: Color,
    onTint: Color,
    playback: dev.niccc2007.filet.playback.Playback,
    /**
     * Whether the row centres itself.
     *
     * Aurora centres its title, its scrub bar and its transport, and this row was the one
     * thing on that face still ranged left - two small chips hugging the left gutter under a
     * centred stack, which is what "off placed" meant and it was right. The left-aligned
     * faces pass false and are unchanged.
     */
    centred: Boolean = false,
    onPitch: (dev.niccc2007.filet.playback.PitchMode) -> Unit,
) {
    var speedOpen by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val sound by remember {
        dev.niccc2007.filet.playback.SoundState.of(context).sound(dev.niccc2007.filet.playback.SoundTarget.MUSIC)
    }.collectAsStateWithLifecycle()
    Row(
        modifier = if (centred) Modifier.fillMaxWidth() else Modifier,
        horizontalArrangement = if (centred) {
            Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(7.dp)
        },
    ) {
        // Weighted without filling, so it is measured after the Sleep chip and gets only the
        // width that chip leaves; the label then says as much as fits. See soundChipLadder.
        PlayerChip(
            SoundSheetGlyph,
            soundChipLabel(speed, sound),
            lit = soundChipLit(speed, sound),
            tint = tint,
            modifier = Modifier.weight(1f, fill = false),
            ladder = soundChipLadder(speed, sound),
        ) {
            // A sheet with sliders, not a cycle.
            //
            // The first cut cycled through five speed presets on tap, on the reasoning that
            // the values anybody uses fit in one button. Tapping a chip four times to go from
            // 1.0 to 0.75 is a control that makes you count, so a speed is SET on a rail -
            // and the volume and the equaliser joined it there, as the rest of "how it sounds".
            speedOpen = true
        }
        PlayerChip(
            FiletIcons.Timer,
            if (sleepMinutesLeft > 0) "${sleepMinutesLeft}m" else "Sleep",
            lit = sleepMinutesLeft > 0,
            tint = tint,
        ) {
            // 15, 30, 60, off. Same reasoning as the speed chip, and the same reason there is
            // no "end of track": a queue of two-second clips makes that meaningless.
            val next = when (sleepMinutesLeft) {
                0 -> 15
                in 1..15 -> 30
                in 16..30 -> 60
                else -> 0
            }
            playback.setSleepTimer(next)
        }
    }
    if (speedOpen) {
        // The pitch switch lives inside the sheet rather than beside the speed chip: it is a
        // question ABOUT the speed and is meaningless without one, since at 1.0x all three
        // modes leave the audio untouched. Where the speed is set is also where somebody
        // notices the warble and goes looking for the reason.
        SoundSheet(
            speed = speed,
            maxSpeed = maxSpeed,
            pitch = pitch,
            tint = tint,
            onTint = onTint,
            onSpeed = { playback.setSpeed(it) },
            onPitch = onPitch,
            onDismiss = { speedOpen = false },
            target = dev.niccc2007.filet.playback.SoundTarget.MUSIC,
        )
    }
}

/**
 * One chip of the row: a glyph and a word, on one line.
 *
 * @param ladder the label's shorter spellings, longest first, for a chip that has to fit the
 *   width it is given rather than take the width it wants. Null for a chip whose [label] is
 *   always short.
 */
@Composable
private fun PlayerChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    lit: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    ladder: List<String>? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val color = if (lit) tint else colors.fg2
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (lit) tint.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClickLabel = label, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon, null,
            tint = if (lit) tint else colors.fg3,
            modifier = Modifier.size(13.dp),
        )
        if (ladder == null) {
            Spacer(Modifier.width(6.dp))
            // Never wrapped. Bug identified here: squeezed by the chip beside it, "Sleep" broke
            // into "Sl / ee / p", a column of letter pairs.
            Text(label, fontSize = 10.5.sp, color = color, maxLines = 1, softWrap = false)
        } else {
            FittedText(
                ladder,
                androidx.compose.material3.LocalTextStyle.current.merge(
                    androidx.compose.ui.text.TextStyle(fontSize = 10.5.sp),
                ),
                color,
                gap = 6.dp,
            )
        }
    }
}

/**
 * The longest of [ladder] that fits the width this is given, measured in the [style] it is
 * drawn in, on one line. Nothing at all when even the shortest does not fit: a word cut in half
 * says less than no word.
 *
 * @param gap room before the text, drawn only when there is text.
 */
@Composable
internal fun FittedText(
    ladder: List<String>,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    gap: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val gapPx = with(androidx.compose.ui.platform.LocalDensity.current) { gap.roundToPx() }
    BoxWithConstraints(modifier) {
        val room = constraints.maxWidth - gapPx
        val text = fitLadder(ladder) { s ->
            measurer.measure(s, style, maxLines = 1, softWrap = false).size.width <= room
        }
        if (text.isNotEmpty()) {
            Text(
                text,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = gap),
            )
        }
    }
}

// ── the queue ─────────────────────────────────────────────────────────────────

/** The strip that pulls the queue up. `.qhandle{padding:13px 22px 16px}`. */
@Composable
fun QueueHandle(state: NowPlaying, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 22.dp, end = 22.dp, top = 13.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FiletIcons.Rows, null, tint = colors.fg2, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(10.dp))
        Text("Up next", fontSize = 12.5.sp, color = colors.fg2)
        Spacer(Modifier.weight(1f))
        Text(
            "${state.position} of ${state.size}",
            fontSize = 11.sp, color = colors.fg3,
        )
    }
}

/**
 * The queue, as a sheet that comes up over the player rather than a panel that pushes it.
 *
 * It used to be an `AnimatedVisibility` Column at the bottom of the layout, which shoved the
 * artwork and the transport up by 190dp every time it opened - so opening the queue moved the
 * Play button out from under the thumb that was about to press it. A sheet covers; it does not
 * rearrange.
 *
 * `.qsheet{top:30%;border-radius:20px 20px 0 0}`.
 */
@Composable
fun BoxScope.QueueSheet(
    tracks: List<Track>,
    index: Int,
    tint: Color,
    visible: Boolean,
    onPick: (Int) -> Unit,
    onClose: () -> Unit,
    /** What the queue is, in words - a playlist's name or the folder. See `NowPlaying.from`. */
    from: String = "",
    /**
     * Milliseconds into the current track, for the time left in the header. A function, read
     * where the header is built, so a closed sheet costs nothing per tick.
     */
    positionMs: () -> Long = { 0L },
    durationMs: Long = 0L,
    shuffle: Boolean = false,
    onShuffle: (() -> Unit)? = null,
    repeat: Repeat = Repeat.OFF,
    onRepeat: (() -> Unit)? = null,
    /** What a hold on Repeat opens, and whether a part repeats. Null where there is no player behind the list. */
    parts: PartControls? = null,
    /** Take one row out. Null where the queue cannot be edited. */
    onDrop: ((Int) -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    /** Where each row's cover comes from; null draws the rows without one. */
    cards: dev.niccc2007.filet.playback.TrackCards? = null,
    /** Move a song in the queue, as a drag ends. Null where the queue cannot be rearranged. */
    onMove: ((from: Int, to: Int) -> Unit)? = null,
    /** The chips once the queue differs from how it started; null hides them. See [QueueChanges]. */
    changes: QueueChanges? = null,
) {
    val colors = Filet.colors
    // The scrim first, so a tap outside closes it. Without indication: it is a dismiss target,
    // not a button.
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose,
                ),
        )
    }
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.7f)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(MaterialTheme.colorScheme.surface)
                // Swallows the scrim's tap. `clickable(enabled = false)` still consumes.
                .clickable(enabled = false) {}
                // After the background, so the sheet's surface runs under the navigation bar
                // and its last row stops above it. It is drawn over the face, not inside the
                // face's frame, so the frame's inset does not reach it.
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            // `.grab{width:36px;height:4px;margin:9px auto 4px}`
            Box(
                Modifier
                    .padding(top = 9.dp, bottom = 4.dp)
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.high),
            )
            // ── the header says what the queue IS ─────────────────────────────────
            //
            // It said "N in this folder", which is wrong whenever the queue came from a
            // playlist - and it is the queue's own `from` line that knows. The rest is the
            // two facts somebody opens this to find out: how much is left, and how it is
            // going to be played.
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Up next", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        queueShape(tracks, index, positionMs(), durationMs, from),
                        fontSize = 11.5.sp, color = colors.fg3,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "Close",
                    fontSize = 11.5.sp, color = colors.fg3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClose)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
            }
            // Apply changes to the playlist, or keep the queue as a new one: under the queue's
            // name, once it differs from how it started. Nothing is ever applied by itself.
            androidx.compose.animation.AnimatedVisibility(
                visible = changes != null,
                enter = androidx.compose.animation.expandVertically() + fadeIn(),
                exit = androidx.compose.animation.shrinkVertically() + fadeOut(),
            ) {
                // Kept while it folds away, so the words do not go blank on the way out.
                var last by remember { mutableStateOf(changes) }
                if (changes != null) last = changes
                last?.let { QueueChangeChips(it, tint) }
            }
            // Shuffle, repeat and Clear. They are also in the transport, deliberately: the
            // transport is the row that gets pressed without looking, and taking two controls
            // out of it to make a point about which object they belong to would be a worse
            // trade than one duplicate. They are facts about the QUEUE, so they are offered
            // where the queue is, as well as where the hand already is.
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onShuffle != null) {
                    QueueChip(
                        FiletIcons.Shuffle,
                        if (shuffle) "Shuffling" else "Shuffle",
                        lit = shuffle,
                        tint = tint,
                        onClick = onShuffle,
                    )
                    Spacer(Modifier.width(7.dp))
                }
                if (onRepeat != null) {
                    Box {
                        val part = parts?.on != null
                        var menu by remember { mutableStateOf(false) }
                        QueueChip(
                            RepeatLook.of(repeat, part).icon,
                            if (part) "A part" else when (repeat) {
                                Repeat.OFF -> "Repeat"
                                Repeat.ALL -> "Repeating"
                                Repeat.ONE -> "This track"
                            },
                            lit = part || repeat != Repeat.OFF,
                            tint = tint,
                            onHold = parts?.let { { menu = true } },
                            onClick = { parts?.tap(onRepeat) ?: onRepeat() },
                        )
                        parts?.let { RepeatMenu(it, menu) { menu = false } }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (onClear != null) {
                    // "Clear" alone did not say that the music stops and the player closes.
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClear)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(FiletIcons.Close, null, tint = colors.fg3, modifier = Modifier.size(11.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Stop and clear queue", fontSize = 11.5.sp, color = colors.fg3)
                    }
                }
            }
            QueueRows(tracks, index, tint, onPick, onDrop, cards, onMove)
        }
    }
}

/** The number column of Up next: four digits of the monospace number, so a long queue never wraps. */
private val QUEUE_NUMBER_WIDTH = 28.dp

/** A song's cover in Up next: a row's height less its padding, so the cover sets the row. */
private val QUEUE_COVER = 34.dp

@Composable
private fun QueueRows(
    tracks: List<Track>,
    index: Int,
    tint: Color,
    onPick: (Int) -> Unit,
    onDrop: ((Int) -> Unit)?,
    cards: dev.niccc2007.filet.playback.TrackCards?,
    onMove: ((from: Int, to: Int) -> Unit)?,
) {
    val colors = Filet.colors
    val listState = rememberLazyListState()
    val playingId = tracks.getOrNull(index)?.id
    // ── rearranging ──────────────────────────────────────────────────────────
    //
    // While a song is lifted the rows move in this draft, and the queue itself is moved once,
    // on drop (see ListDrag). The draft stays until the queue shows the move, so the rows never
    // flash back to the old order for the frame in between.
    var draft by remember { mutableStateOf<List<Track>?>(null) }
    val shown = draft ?: tracks
    val drag = dev.niccc2007.filet.browser.rememberListDrag(
        listState,
        lead = 0,
        rows = shown.size,
        onMove = { from, to -> draft = (draft ?: tracks).movedItem(from, to) },
        onDrop = { key ->
            val moved = draft
            val from = tracks.indexOfFirst { it.id == key }
            val to = moved?.indexOfFirst { it.id == key } ?: -1
            if (from >= 0 && to >= 0 && from != to) onMove?.invoke(from, to) else draft = null
        },
    )
    LaunchedEffect(tracks) { if (!drag.active) draft = null }
    val canMove = onMove != null && shown.size > 1
    LaunchedEffect(playingId) {
        // Keep the playing row on screen as the queue advances, without yanking the list when
        // it has been scrolled somewhere else on purpose. Keyed on the song, not its number: a
        // song moved past the playing one changes its number and must not scroll the list.
        if (drag.active) return@LaunchedEffect
        val seen = listState.layoutInfo.visibleItemsInfo
        if (seen.isNotEmpty() && index !in seen.first().index..seen.last().index) {
            runCatching { listState.animateScrollToItem(index) }
        }
    }
    // Flung fast, rows come in painted (LightQueueRow) and turn full once the list nearly stops, as
    // All Music's do (ScrubRow). Not while a song is lifted: the rows making room for it slide, and
    // a painted row does not.
    // Bug identified here: every Up next row is a swipe, a hold, a tap, a grip, a cover read and a
    // fitted name, and a fling brought in two or three of them a frame.
    val scrub = dev.niccc2007.filet.playback.rememberScrollBarHold()
    dev.niccc2007.filet.playback.WatchScrollSpeed(listState, scrub)
    val heights = remember { dev.niccc2007.filet.browser.RowHeights() }
    val grip = androidx.compose.ui.graphics.vector.rememberVectorPainter(FiletIcons.Grip)
    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().downCue(listState)) {
        itemsIndexed(shown, key = { _, t -> t.id }) { i, t ->
            val here = t.id == playingId
            val lifted = drag.key == t.id
            dev.niccc2007.filet.playback.ScrubRow(
                if (drag.active || here) null else scrub, i,
                light = { LightQueueRow(t, i, cards, canMove, grip, heights) },
            ) {
            // ── swipe a row away to take it out of the queue ──────────────────────
            //
            // Sideways, and only sideways: this list scrolls vertically, so a drag has to be
            // claimed on the axis the list does not want. `awaitEachGesture` with a drag
            // claimed after the slop is crossed is the shape that cooperates with a
            // LazyColumn - `detectHorizontalDragGestures` takes the touch before the list has
            // had a chance to decide and makes the sheet feel like it is fighting the thumb.
            //
            // Taking the row out is the player's call rather than the list's, because
            // removing the row that is PLAYING has to load the next track. See
            // `Playback.dropFromQueue`.
            var slide by remember(t.id) { mutableFloatStateOf(0f) }
            val away = with(LocalDensity.current) { DROP_AWAY.toPx() }
            Row(
                Modifier
                    // The others make room for a lifted song by sliding, not jumping.
                    .animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (drag.active && !lifted) tween(160) else null)
                    // Its painted form takes this height (LightQueueRow).
                    .onSizeChanged { heights.keep(t.id, it.width, it.height) }
                    .liftedIn(drag, t.id)
                    // Before the swipe and the tap: once a hold lifts the song, they see nothing.
                    .liftOnHold(drag, t.id, enabled = canMove)
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationX = slide
                        // Fading with the distance, so the row looks like it is leaving
                        // rather than like it has been nudged.
                        alpha = (1f - kotlin.math.abs(slide) / (away * 1.6f)).coerceIn(0.25f, 1f)
                    }
                    .background(
                        when {
                            lifted -> colors.raised
                            here -> tint.copy(alpha = 0.14f)
                            else -> Color.Transparent
                        },
                    )
                    .semantics {
                        if (canMove) {
                            customActions = listOfNotNull(
                                if (i > 0) CustomAccessibilityAction("Move up") { onMove?.invoke(i, i - 1); true } else null,
                                if (i < shown.lastIndex) CustomAccessibilityAction("Move down") { onMove?.invoke(i, i + 1); true } else null,
                            )
                        }
                    }
                    .then(
                        if (onDrop == null || tracks.size <= 1) {
                            Modifier
                        } else {
                            // READ LIVE. `pointerInput` launches its block once per key and
                            // keeps whatever it closed over, so a lambda captured here would
                            // be the one from the composition that started the gesture - and
                            // this list is rebuilt every time the queue changes underneath it.
                            // Caught by check-deadswitch, which exists for exactly this.
                            val drop = rememberUpdatedState(onDrop)
                            val at = rememberUpdatedState(i)
                            Modifier.pointerInput(t.id) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    var total = 0f
                                    var claimed = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: break
                                        if (change.changedToUp()) break
                                        val dx = change.positionChange().x
                                        val dy = change.positionChange().y
                                        total += dx
                                        if (!claimed) {
                                            // Horizontal INTENT, not just horizontal motion:
                                            // a thumb flicking the list up moves sideways by
                                            // a few pixels on the way and must not start a
                                            // removal.
                                            if (kotlin.math.abs(total) > DROP_SLOP_PX &&
                                                kotlin.math.abs(dx) > kotlin.math.abs(dy)
                                            ) {
                                                claimed = true
                                            } else if (kotlin.math.abs(dy) > DROP_SLOP_PX) {
                                                break
                                            }
                                        }
                                        if (claimed) {
                                            slide = total
                                            change.consume()
                                        }
                                    }
                                    if (claimed && kotlin.math.abs(slide) > away) {
                                        drop.value(at.value)
                                    }
                                    slide = 0f
                                }
                            }
                        },
                    )
                    .clickable { onPick(i) }
                    .padding(start = 12.dp, end = if (canMove) 2.dp else 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Bug identified here: the number sat in a 22 dp box with nothing to stop it
                // wrapping, so a queue past 99 drew "149" as "14" over "9" and every such row grew
                // a line. The box fits four digits, and the number stays on one line whatever the
                // text size, running into the gap rather than down.
                Box(Modifier.width(QUEUE_NUMBER_WIDTH), contentAlignment = Alignment.CenterEnd) {
                    if (here) {
                        Icon(
                            FiletIcons.PlaySolid, null,
                            tint = tint, modifier = Modifier.size(12.dp),
                        )
                    } else {
                        Text(
                            "${i + 1}",
                            fontSize = 10.5.sp, fontFamily = FontFamily.Monospace,
                            color = colors.fg3,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.width(9.dp))
                // The cover, as the playlist rows draw it, so a song is found by its art.
                if (cards != null) {
                    val path = remember(t.id) { runCatching { dev.niccc2007.filet.vfs.VPath.parse(t.id) }.getOrNull() }
                    if (path != null) {
                        val card by dev.niccc2007.filet.playback.rememberTrackCard(cards, path)
                        dev.niccc2007.filet.playback.CoverWell(card, size = QUEUE_COVER, corner = 7.dp, glyph = 14.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    dev.niccc2007.filet.browser.ListNameText(
                        t.title,
                        if (here) tint else MaterialTheme.colorScheme.onSurface,
                        startSp = 12.5f,
                        fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    // Which entry is the odd one out is the useful fact in a FOLDER queue, and
                    // a row of identical rows does not carry it.
                    if (t.medium == Medium.VIDEO) {
                        Text(
                            "video, playing as audio",
                            fontSize = 10.sp, color = colors.fg3,
                        )
                    }
                }
                // The grip drags at once; a hold anywhere on the row lifts it too. On the right,
                // where the thumb is: the left holds the number and the cover a song is found by.
                if (canMove) dev.niccc2007.filet.browser.DragGrip(drag, t.id, lifted)
            }
            }
        }
    }
}

/**
 * An Up next row painted as one element while the queue is flung ([QueueRows]): the full row's
 * number, cover well (the cover only when already read, [TrackCards.cached]), fitted title, the
 * video note and the grip, at the full row's places, with nothing to press. Its height is the full
 * row's measured one when there is one; else the full row's own sum. The playing row is never
 * painted.
 */
@Composable
private fun LightQueueRow(
    t: Track,
    i: Int,
    cards: dev.niccc2007.filet.playback.TrackCards?,
    canMove: Boolean,
    grip: androidx.compose.ui.graphics.painter.Painter,
    heights: dev.niccc2007.filet.browser.RowHeights,
) {
    val colors = Filet.colors
    val density = LocalDensity.current
    val glass = androidx.compose.ui.platform.LocalContext.current.resources.displayMetrics.density
    val fonts = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    val onSurface = MaterialTheme.colorScheme.onSurface
    val style = androidx.compose.material3.LocalTextStyle.current
    val path = remember(t.id) { runCatching { dev.niccc2007.filet.vfs.VPath.parse(t.id) }.getOrNull() }
    val art = if (cards != null && path != null) cards.cached(path).art else null
    val holder = remember(t.id, i, canMove, cards != null) { QueueHolder() }
    Spacer(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val width = constraints.maxWidth
                val plan = holder.plan?.takeIf { holder.width == width } ?: run {
                    val start = 12.dp.roundToPx()
                    val numberRight = start + QUEUE_NUMBER_WIDTH.roundToPx()
                    val coverX = numberRight + 9.dp.roundToPx()
                    val coverPx = if (cards != null && path != null) QUEUE_COVER.roundToPx() else 0
                    val nameX = if (coverPx > 0) coverX + coverPx + 10.dp.roundToPx() else coverX
                    val gripPx = if (canMove) 40.dp.roundToPx() else 0
                    val end = (if (canMove) 2.dp else 16.dp).roundToPx()
                    val nameW = (width - nameX - gripPx - end).coerceAtLeast(0)
                    val name = dev.niccc2007.filet.browser.NameFits.layoutFor(
                        ListName.spec(androidx.compose.ui.text.AnnotatedString(t.title), onSurface, 12.5f, 1),
                        nameW, density, glass, fonts, direction,
                    )
                    val note = if (t.medium == Medium.VIDEO) {
                        dev.niccc2007.filet.browser.LightText.line(
                            "video, playing as audio",
                            style.merge(androidx.compose.ui.text.TextStyle(fontSize = 10.sp, color = colors.fg3)),
                            nameW, density, fonts, direction,
                        )
                    } else {
                        null
                    }
                    val number = dev.niccc2007.filet.browser.LightText.line(
                        "${i + 1}",
                        style.merge(androidx.compose.ui.text.TextStyle(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = colors.fg3)),
                        // No limit, as the full row's number: it runs into the gap rather than cut.
                        androidx.compose.ui.unit.Constraints.Infinity, density, fonts, direction,
                    )
                    val column = name.heightPx + (note?.size?.height ?: 0)
                    val padV = 4.dp.roundToPx()
                    QueuePlan(
                        height = padV * 2 + maxOf(coverPx, column, gripPx, number.size.height),
                        numberRight = numberRight, number = number, coverX = coverX, coverPx = coverPx,
                        nameX = nameX, nameW = nameW, name = name, note = note,
                        gripX = width - end - gripPx, gripPx = gripPx,
                    ).also {
                        holder.width = width
                        holder.plan = it
                    }
                }
                val h = heights.of(t.id, width) ?: plan.height
                val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(width, h))
                layout(width, h) { placeable.place(0, 0) }
            }
            .drawBehind {
                val plan = holder.plan ?: return@drawBehind
                fun mid(h: Int) = (size.height - h) / 2f
                drawText(plan.number, topLeft = androidx.compose.ui.geometry.Offset((plan.numberRight - plan.number.size.width).toFloat(), mid(plan.number.size.height)))
                if (plan.coverPx > 0) {
                    val c = plan.coverPx.toFloat()
                    val top = mid(plan.coverPx)
                    val corner = androidx.compose.ui.geometry.CornerRadius(7.dp.toPx())
                    drawRoundRect(colors.sunken, androidx.compose.ui.geometry.Offset(plan.coverX.toFloat(), top), androidx.compose.ui.geometry.Size(c, c), corner)
                    if (art != null) {
                        val clip = androidx.compose.ui.graphics.Path().apply {
                            addRoundRect(androidx.compose.ui.geometry.RoundRect(plan.coverX.toFloat(), top, plan.coverX + c, top + c, corner))
                        }
                        clipPath(clip) {
                            val side = minOf(art.width, art.height)
                            drawImage(
                                art.asImageBitmap(),
                                srcOffset = androidx.compose.ui.unit.IntOffset((art.width - side) / 2, (art.height - side) / 2),
                                srcSize = androidx.compose.ui.unit.IntSize(side, side),
                                dstOffset = androidx.compose.ui.unit.IntOffset(plan.coverX, top.toInt()),
                                dstSize = androidx.compose.ui.unit.IntSize(plan.coverPx, plan.coverPx),
                            )
                        }
                    }
                }
                val column = plan.name.heightPx + (plan.note?.size?.height ?: 0)
                translate(plan.nameX.toFloat(), mid(column)) {
                    drawFitted(plan.name, plan.nameW.toFloat(), plan.name.heightPx.toFloat())
                    plan.note?.let { drawText(it, topLeft = androidx.compose.ui.geometry.Offset(0f, plan.name.heightPx.toFloat())) }
                }
                if (plan.gripPx > 0) {
                    val icon = 16.dp.toPx()
                    translate(plan.gripX + (plan.gripPx - icon) / 2f, (size.height - icon) / 2f) {
                        with(grip) { draw(androidx.compose.ui.geometry.Size(icon, icon), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(colors.fg3)) }
                    }
                }
            },
    )
}

private class QueueHolder {
    var width = -1
    var plan: QueuePlan? = null
}

/** Where a painted Up next row draws what, worked out once per width. */
private class QueuePlan(
    val height: Int,
    val numberRight: Int,
    val number: androidx.compose.ui.text.TextLayoutResult,
    val coverX: Int,
    val coverPx: Int,
    val nameX: Int,
    val nameW: Int,
    val name: dev.niccc2007.filet.browser.FittedLayout,
    val note: androidx.compose.ui.text.TextLayoutResult?,
    val gripX: Int,
    val gripPx: Int,
)

/**
 * The chips that come up in Up next once the queue differs from how it started: Apply changes to
 * the playlist it came from, and Save as new playlist. A queue from no playlist (a folder, All
 * Music) has only Save. The x puts them away until the queue changes again.
 */
class QueueChanges(
    /** The playlist Apply goes to, by its name now; null for a queue from no playlist. */
    val playlist: String?,
    val onApply: () -> Unit,
    val onSave: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
private fun QueueChangeChips(changes: QueueChanges, tint: Color) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Apply and Save together take every bit of the row the x leaves, and Apply is the one
        // weighted thing inside: a long name wraps only when it has used all of it.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        changes.playlist?.let { name ->
            val ink = if (tint.luminance() > 0.5f) Color.Black else Color.White
            // Takes what Save and the x leave. A name too long for one line goes onto a second;
            // only one longer than that ends in an ellipsis, and the note after Apply names it whole.
            // STANDARD OK: the label is two lines, and only the playlist's name (a name, any length) can be cut.
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    append("Apply changes to ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold))
                    append(name)
                    pop()
                },
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(shape)
                    .background(tint)
                    .clickable(onClick = changes.onApply)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(7.dp))
        }
        Row(
            Modifier
                .clip(shape)
                .border(1.dp, tint.copy(alpha = 0.7f), shape)
                .clickable(onClick = changes.onSave)
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Plus, null, tint = tint, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text("Save as new playlist", fontSize = 11.sp, lineHeight = 14.sp, color = tint)
        }
        }
        Icon(
            FiletIcons.Close,
            "Hide until the queue changes again",
            tint = colors.fg3,
            modifier = Modifier.size(30.dp).clip(CircleShape).clickable(onClick = changes.onDismiss).padding(8.dp),
        )
    }
}

/**
 * What the queue is, in one line: where it came from, how many are left, and how long.
 *
 * ## Why the time is "left" and not the total
 *
 * The total is a fact about a folder; the time remaining is a fact about the evening. It is
 * also the only one of the two that changes while you look at it, which is what makes it worth
 * the width. The current track's own remainder is counted, not its whole length - a queue with
 * four minutes left should not claim seven because the first track is half played.
 *
 * Pure, so the arithmetic can be tested without a sheet to look at. A duration of zero means
 * the track has not been opened yet, and those are simply not counted rather than guessed at -
 * naming a figure built out of unknowns is worse than naming none.
 */
fun queueShape(
    tracks: List<Track>,
    index: Int,
    positionMs: Long,
    durationMs: Long,
    from: String,
): String {
    val ahead = (tracks.size - index - 1).coerceAtLeast(0)
    val parts = ArrayList<String>(3)
    if (from.isNotBlank()) parts += from
    parts += when (ahead) {
        0 -> "last one"
        1 -> "1 more"
        else -> "$ahead more"
    }
    // Only the current track's remainder is knowable from here: the queue holds paths, and
    // the lengths of tracks nobody has opened are not read until they play. So the figure is
    // honest about being about this track rather than pretending to total the queue.
    if (durationMs > 0L) {
        val left = (durationMs - positionMs).coerceAtLeast(0L)
        parts += clockOf(left) + " left"
    }
    return parts.joinToString("  ·  ")
}

/** How far a row has to be dragged sideways before it is gone. */
private val DROP_AWAY = 96.dp

/** And how far it has to move before the drag is a removal rather than a scroll. */
private const val DROP_SLOP_PX = 14f

/** One of the queue header's little controls. */
@Composable
private fun QueueChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    lit: Boolean,
    tint: Color,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (lit) tint.copy(alpha = 0.16f) else colors.sunken)
            .tapOrHold(holdLabel = REPEAT_HOLD, onHold = onHold, onTap = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon, null,
            tint = if (lit) tint else colors.fg2,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 11.sp, color = if (lit) tint else colors.fg2)
    }
}

// ── the immersive face's retractable controls ────────────────────────────────

/**
 * "Watch", for a face whose artwork has no corner to put a badge in.
 *
 * Same words and same job as [VideoBadge], drawn as a standalone chip: the immersive face's
 * picture fills the screen, so a badge on it would be a label floating in the middle of a
 * photograph rather than attached to a card.
 */
@Composable
fun WatchChip(onWatch: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClick = onWatch)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FiletIcons.Video, null, tint = Color.White, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            "Watch",
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}

/**
 * The floating pill: title, transport, repeat, queue.
 *
 * A glass panel across the bottom is a second screen stuck to the first - it covers a third of
 * the picture permanently, which defeats the only thing the immersive face is for. These are
 * small, and tapping the picture retracts them.
 *
 * They FADE rather than unmount, so a tap always lands on something: a control that is gone
 * cannot be brought back by pressing where it was.
 *
 * `.minibar{padding:8px 10px;border-radius:50px}`, `.mb{34px}`, `.mb.pp{42px}`.
 */
@Composable
fun MiniControls(
    state: NowPlaying,
    title: String,
    sub: String,
    /** Read here, not by the caller. See [PlayerScrub]. */
    shownPosition: () -> Long,
    tint: Color,
    onTint: Color,
    playback: dev.niccc2007.filet.playback.Playback,
    parts: PartControls,
    onQueue: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
) {
    val shownPosition = shownPosition()
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp)) {
        // The clocks are at the bar's ends on this face, so the part or the chapter stands over it.
        if (parts.shown != null || parts.pad.chapters.size > 1) PartMiddle(parts, tint, Color.White, Modifier.fillMaxWidth().padding(horizontal = 40.dp))
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                clockOf(shownPosition),
                fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                color = Color.White.copy(alpha = 0.78f),
            )
            Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                ScrubBar(
                    positionMs = shownPosition,
                    durationMs = state.durationMs,
                    enabled = state.durationMs > 0,
                    fill = tint,
                    marks = parts.marks(),
                    onScrub = onScrub,
                    onScrubEnd = onScrubEnd,
                )
            }
            Text(
                remainingOf(shownPosition, state.durationMs),
                fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                color = Color.White.copy(alpha = 0.78f),
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                // Its own ground, because it floats over a photograph: white text on an
                // unknown picture is unreadable about half the time.
                .background(Color.Black.copy(alpha = 0.46f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                dev.niccc2007.filet.browser.ListNameText(title, Color.White, startSp = 12.5f, fontWeight = FontWeight.SemiBold)
                if (sub.isNotEmpty()) {
                    dev.niccc2007.filet.browser.ListNameText(sub, Color.White.copy(alpha = 0.62f), startSp = 10f)
                }
            }
            MiniButton(FiletIcons.Prev, "Previous") { playback.previous() }
            MiniButton(
                if (state.playing) FiletIcons.Pause else FiletIcons.PlaySolid,
                if (state.playing) "Pause" else "Play",
                size = 42.dp, ground = tint, ink = onTint,
            ) { playback.toggle() }
            MiniButton(FiletIcons.Next, "Next") { playback.next() }
            Box {
                val look = RepeatLook.of(state.repeat, part = parts.on != null)
                var menu by remember { mutableStateOf(false) }
                MiniButton(look.icon, look.label, ink = if (look.lit) tint else Color.White, onHold = { menu = true }) { parts.tap(playback::cycleRepeat) }
                RepeatMenu(parts, menu) { menu = false }
            }
            MiniButton(FiletIcons.Rows, "Up next", onClick = onQueue)
        }
    }
}

@Composable
private fun MiniButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: Dp = 34.dp,
    ground: Color = Color.Transparent,
    ink: Color = Color.White,
    onHold: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(ground)
            .tapOrHold(holdLabel = REPEAT_HOLD, onHold = onHold, onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = ink, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * The immersive background: a blurred copy filling the screen, the sharp one contained on it.
 *
 * Filling a tall screen with one image crops it to a band, worst of all for a 9:16 video
 * frame. Two layers means nothing is stretched and nothing is lost - the blur is wallpaper and
 * the sharp copy is the picture.
 */
@Composable
fun ImmersiveBackdrop(
    art: android.graphics.Bitmap?,
    isVideo: Boolean,
    playing: Boolean,
    source: android.net.Uri?,
    modifier: Modifier = Modifier,
    /** The beat, SIGNED, or null. See [IMMERSIVE_BREATH]. */
    pulse: androidx.compose.runtime.State<Float>? = null,
    /** How far a beat may move it. See `Prefs.pulseDepth`. */
    pulseDepth: Float = 1f,
) {
    val picture = art ?: return
    val bitmap = picture.asImageBitmap()
    Box(
        modifier
            .fillMaxSize()
            // The picture breathes with the beat. On this face the artwork IS the screen, so
            // there is no frame around it to brighten and nothing else large enough to move -
            // and a backdrop that answers the music while the controls stay still is the whole
            // reason this face exists.
            //
            // `graphicsLayer` with a lambda, not a value: the lambda runs in the draw phase, so
            // a beat re-rasterises the layer and recomposes nothing. Passing a scale as a
            // parameter would put a full-screen image's composition on the sixty-hertz clock.
            .graphicsLayer {
                val swing = if (pulse == null) 0f else pulse.value * pulseDepth
                val breath = 1f + swing.coerceIn(-1f, 1f) * IMMERSIVE_BREATH
                scaleX = breath
                scaleY = breath
            },
    ) {
        // The wallpaper: a blurred STILL, even for a video.
        //
        // A `VideoView` is a SurfaceView, and a surface is composited by the display rather
        // than drawn into this layer - so `Modifier.blur` has nothing to blur and a second
        // decoder would be running a clip nobody can see through 44dp of blur anyway. The
        // frame is the right colour, which is all this layer is for.
        Image(
            bitmap, null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { scaleX = 1.2f; scaleY = 1.2f }
                .androidBlur(44.dp)
                .alpha(0.55f),
        )
        // The picture itself, contained so nothing is cropped - and MOVING when it is a
        // video. The other three faces loop the clip in their artwork square; this one drew
        // a frozen frame, which on the face whose whole point is the picture is the one place
        // it is most obviously wrong.
        Box(
            Modifier.fillMaxSize().padding(top = 56.dp, bottom = 128.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isVideo) {
                dev.niccc2007.filet.playback.VideoPeekView(
                    source = source,
                    playing = playing,
                    modifier = Modifier.fillMaxSize(),
                    fit = true,
                    placeholder = {
                        Image(
                            bitmap, "Cover art",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    },
                )
            } else {
                Image(
                    bitmap, "Cover art",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/**
 * `Modifier.blur`, which is a no-op below API 31 rather than a crash.
 *
 * Filet's minimum is below that, and a backdrop that throws on an older phone would take the
 * whole player down. The unblurred fill is still a reasonable background - it is cropped and
 * dimmed - so the degradation is visual and not functional.
 */
private fun Modifier.androidBlur(radius: Dp): Modifier =
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
        this.then(Modifier.blur(radius))
    } else {
        this
    }

/**
 * The gradient the immersive face's chrome sits on.
 *
 * Top and bottom only: a veil across the whole frame would dim the picture, which is the one
 * thing this face is for. The two bands exist so white text has ground under it wherever the
 * picture happens to be pale.
 */
/**
 * How much the full-bleed artwork grows on a full-strength beat.
 *
 * Three quarters of one percent, which on a 1080-wide screen is eight pixels. Deliberately
 * below what can be measured by eye: a picture that visibly resizes on every drum reads as a
 * broken layout, where one that moves by a hair reads as the room breathing. The eye catches
 * motion far below the threshold at which it can name the amount.
 */
private const val IMMERSIVE_BREATH = 0.0075f

@Composable
fun ImmersiveVeil(modifier: Modifier = Modifier) {
    Box(
        // Built once per size. This sits in the same layer as the beat-driven backdrop, so
        // every redraw of that re-ran this lambda - and it built a new gradient each time.
        modifier.fillMaxSize().drawWithCache {
            val bands = androidx.compose.ui.graphics.Brush.verticalGradient(
                0.00f to Color.Black.copy(alpha = 0.55f),
                0.22f to Color.Transparent,
                0.62f to Color.Transparent,
                1.00f to Color.Black.copy(alpha = 0.72f),
            )
            onDrawWithContent {
                drawContent()
                drawRect(bands)
            }
        },
    )
}

/** How many whole minutes the sleep timer has left, or 0. Pure, so the chip can be tested. */
fun sleepMinutesLeft(deadline: Long, now: Long): Int =
    if (deadline <= 0L || deadline <= now) 0
    else (((deadline - now) + 59_999L) / 60_000L).toInt()

/** The row heights the faces share, so a change lands in all four. */
object PlayerMetrics {
    /** `.artwrap{padding:14px 28px 0}` and `.meta{padding:24px 28px 0}`. */
    val GUTTER = 28.dp
    val CHIPS_TOP = 16.dp
    val TRANSPORT_TOP = 18.dp
    val SCRUB_TOP = 22.dp
}

/**
 * Apply changes to the queue's playlist, asked only when songs would leave or join it: the order
 * always goes, and each of the other two goes only when ticked. Both start unticked, so Apply on
 * its own never takes a song out of a playlist somebody built.
 */
@Composable
fun ApplyQueueDialog(
    playlist: String,
    /** Titles of the songs taken out of the queue since it started, still in the playlist. */
    takenOut: List<String>,
    /** Titles of the songs added to the queue, not in the playlist. */
    added: List<String>,
    onDismiss: () -> Unit,
    onApply: (takeOut: Boolean, add: Boolean) -> Unit,
) {
    var takeOut by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            icon = FiletIcons.Rows,
            title = "Apply changes to “${playlist}”?",
            sub = "The playlist takes the queue’s new order.",
            onClose = onDismiss,
        )
        DlgBody {
            if (takenOut.isNotEmpty()) {
                DlgTick(
                    on = takeOut,
                    label = "Also take out the ${songs(takenOut.size)} taken out of the queue",
                    sub = names(takenOut),
                ) { takeOut = !takeOut }
            }
            if (added.isNotEmpty()) {
                DlgTick(
                    on = add,
                    label = "Also add the ${songs(added.size)} added to the queue",
                    sub = names(added),
                ) { add = !add }
            }
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgSpacer()
            DlgBtn("Apply", kind = BtnKind.PRIMARY) { onApply(takeOut, add) }
        }
    }
}

private fun songs(n: Int): String = if (n == 1) "song" else "$n songs"

/** Up to four titles, then how many more: the box says which songs without becoming a list. */
private fun names(titles: List<String>): String =
    titles.take(4).joinToString(", ") + if (titles.size > 4) ", and ${titles.size - 4} more" else ""

/**
 * Name the queue you are keeping.
 *
 * Its own small dialogue rather than the playlist picker, because the question is different:
 * the picker asks which existing list a track joins, and this one makes a list out of what is
 * already arranged. Offering the picker here would mean choosing "New playlist" every time,
 * which is a step that only ever has one answer.
 */
@Composable
fun SaveQueueDialog(
    suggested: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(suggested) }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(
            icon = FiletIcons.Rows,
            title = "Save the queue",
            sub = "Everything playing, in this order",
            onClose = onDismiss,
        )
        DlgBody {
            DlgField(
                label = "Name",
                value = text,
                onValue = { text = it },
            )
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgSpacer()
            DlgBtn(
                "Save",
                kind = BtnKind.PRIMARY,
            ) { onSave(text) }
        }
    }
}
