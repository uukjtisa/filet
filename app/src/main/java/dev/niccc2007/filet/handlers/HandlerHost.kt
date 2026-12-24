package dev.niccc2007.filet.handlers

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.theme.Filet

/**
 * Hosts whatever handler is open, over the browser.
 *
 * A viewer is not a destination in a nav graph: it is a layer over the pane you opened it
 * from, so closing it puts you back exactly where you were with your selection intact. That
 * is the behaviour a file manager needs and the one a nav graph makes awkward.
 */
@Composable
fun HandlerHost(vm: BrowserViewModel, content: @Composable () -> Unit) {
    val request by vm.openRequest.collectAsState()
    val chooser by vm.chooserFor.collectAsState()
    val appPick by vm.appPickerFor.collectAsState()
    val update by vm.update.collectAsState()

    Box(Modifier.fillMaxSize()) {
        content()

        val r = request
        val parked = vm.inAppPick.collectAsState().value != null

        // A Stage, over the browser as a viewer is. Drawn before the viewer, so one opened from a
        // tile (Open in the player) is over it and Back closes that first; the Stage meanwhile
        // pauses and lets its decoders go. Parked like a viewer while a pick it started runs, so
        // its tiles and players are kept.
        val stageOpen by vm.stages.open.collectAsState()
        stageOpen?.let { id ->
            Box(
                if (parked) Modifier.requiredSize(0.dp)
                else Modifier.fillMaxSize().background(dev.niccc2007.filet.stage.BOARD).swallowPointers(),
            ) {
                dev.niccc2007.filet.stage.StageScreen(vm, id, parked = parked, covered = r != null)
            }
        }

        // A Locker's file is covered as soon as its Locker locks, whatever viewer it is in.
        val locked = dev.niccc2007.filet.locker.rememberLockedView(vm, r?.node?.path)
        androidx.compose.runtime.LaunchedEffect(locked) {
            if (locked == dev.niccc2007.filet.locker.LockedView.GONE) vm.leaveHandlers()
        }
        val unsaved = remember(r?.node?.path, r?.handler) { mutableStateOf(false) }
        val covered = locked != dev.niccc2007.filet.locker.LockedView.CLEAR
        // Covered, a viewer is let go: its readers were cut by the lock, and a dialogue it had up
        // would stand over the Locked screen. Only one holding unsaved changes is kept, out of
        // sight, since those are nowhere else.
        if (r != null && (!covered || unsaved.value)) {
            val parked = parked || covered
            BackHandler(enabled = !parked) { vm.closeHandler() }
            ParkWhilePicking(parked)
            // Every viewer but the players, whose screens hold it themselves while playing.
            val where = dev.niccc2007.filet.ui.ScreenAwake.whereFor(r.handler)
            if (where != dev.niccc2007.filet.ui.ScreenAwake.Where.MEDIA_PLAYER) {
                dev.niccc2007.filet.ui.KeepScreenOn(
                    !parked && dev.niccc2007.filet.ui.ScreenAwake.wanted(where, playing = false),
                )
            }
            // Parked, not removed, while a pick it started is running in the browser.
            //
            // A viewer that asks for a file - the metadata writer wanting cover art - has to get
            // out of the way of the browser, and closing it would throw away everything typed
            // into it. So it stays COMPOSED, keeping every `remember`, but is laid out at zero
            // size (nothing to see, nothing to touch) and its back handlers are pointed at a
            // dispatcher nobody calls, so back cancels the pick instead of reaching a hidden
            // "discard changes?". The tree is the same shape parked or not; only the modifier and
            // the provided value change, which is what keeps the state.
            Box(
                if (parked) {
                    Modifier.requiredSize(0.dp)
                } else {
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .swallowPointers()
                },
            ) {
                val parkedBack = rememberParkedBackOwner()
                val liveBack = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides
                        (if (parked || liveBack == null) parkedBack else liveBack),
                    dev.niccc2007.filet.docs.LocalViewerReturn provides r.returning,
                    dev.niccc2007.filet.locker.LocalUnsaved provides unsaved,
                ) {
                val run = r.run
                // A picture or video opened from a list with others beside it swipes through
                // them. See ViewerRunHost; alone, each opens as it always did.
                val fullBleed = r.handler == HandlerId.IMAGE || r.handler == HandlerId.MEDIA
                // A book's pages must not be laid out again each time the bars come and go, so its
                // screen clears the navigation bar itself, by where the bar would be.
                val ownEdges = fullBleed || r.handler == HandlerId.BOOK
                if (run != null && fullBleed) {
                    ViewerRunHost(vm, run)
                } else Box(
                    // Every viewer but the picture and the player stops at the navigation bar.
                    // Bug identified here: they all ran to the screen's bottom edge, so with
                    // three-key navigation their last lines, the PDF's page counter and any
                    // bottom row sat under Back, Home and Recents. Pictures and video run edge
                    // to edge on purpose and clear the bar with their own controls.
                    Modifier.fillMaxSize().then(
                        if (ownEdges) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                    ),
                ) {
                    when (r.handler) {
                        HandlerId.TEXT -> TextEditorScreen(vm, r.node)
                        HandlerId.IMAGE -> ImageViewerScreen(vm, r.node)
                        HandlerId.MEDIA -> MediaScreen(vm, r.node)
                        HandlerId.HEX -> HexViewerScreen(vm, r.node)
                        HandlerId.APK -> dev.niccc2007.filet.apk.ApkInspectorScreen(vm, r.node)
                        HandlerId.METADATA ->
                            dev.niccc2007.filet.metadata.MetadataScreen(vm, r.node)
                        HandlerId.MANIFEST -> dev.niccc2007.filet.apk.ManifestEditorScreen(vm, r.node)
                        HandlerId.PDF -> dev.niccc2007.filet.docs.PdfScreen(vm, r.node)
                        HandlerId.DOC -> dev.niccc2007.filet.docs.DocumentScreen(vm, r.node)
                        HandlerId.BOOK -> dev.niccc2007.filet.readers.book.BookScreen(vm, r.node)
                        // One screen for a page and its source, as Markdown already is. A page
                        // too large to hold as text keeps the page-only viewer, which streams it.
                        HandlerId.WEB -> if (r.node.size <= MAX_EDIT_BYTES) {
                            TextEditorScreen(vm, r.node, startRendered = true)
                        } else {
                            dev.niccc2007.filet.docs.HtmlScreen(vm, r.node)
                        }
                        else -> Unit
                    }
                }
                }
            }
        }
        if (r != null && covered && !parked) {
            var asking by remember(r.node.path) { mutableStateOf(false) }
            val back = { if (unsaved.value) asking = true else vm.closeHandler() }
            BackHandler { back() }
            Box(Modifier.fillMaxSize().swallowPointers()) { dev.niccc2007.filet.locker.LockedOver(vm, r.node.path, back) }
            if (asking) dev.niccc2007.filet.locker.LockedLeaveAsk(onStay = { asking = false }) { vm.closeHandler() }
        }

        AnimatedVisibility(
            visible = chooser != null,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
        ) {
            // The merged dialogue, in its open-a-file mode. There used to be a second
            // Open With in Settings with the same list and a different layout; see
            // OpenWith.kt for why one composable does both jobs.
            chooser?.let { node ->
                dev.niccc2007.filet.handlers.OpenWithDialog(
                    vm = vm,
                    file = node,
                    extension = node.extension,
                    onDismiss = vm::dismissChooser,
                )
            }
        }

        // The one share dialogue, for every Share with no submenu beside it: the viewers, the
        // categories, New files and the selection bar. Only shown when there is a real choice -
        // see shareTargets and BrowserViewModel.share.
        val shareFor by vm.shareChoice.collectAsState()
        AnimatedVisibility(
            visible = shareFor != null,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
        ) {
            shareFor?.let { ask -> dev.niccc2007.filet.browser.ShareSheet(ask, vm::shareVia, vm::dismissShareChoice) }
        }

        // The second dialogue: not "what can Filet do with this" but "which installed app".
        // Two questions rather than one list, because mixing Filet's own viewers with thirty
        // third-party apps makes both harder to scan - but ONE shape, drawn by the dialogue
        // kit like everything else. See AppPicker.kt for the sheet it replaced.
        //
        // No AnimatedVisibility round it: Dlg is its own window and animates itself, and
        // wrapping a Dialog in one only animates a zero-size placeholder in this layout.
        appPick?.let { pick ->
            BackHandler(enabled = true) { vm.dismissAppPicker() }
            AppPickerDialog(vm, pick)
        }

        // Hosted here rather than in the pane, because it is raised from the selection bar,
        // from the player's overflow and from a Home row - three surfaces, one dialogue.
        dev.niccc2007.filet.playback.AddToPlaylistDialog(vm)

        AnimatedVisibility(
            visible = update != null,
            enter = fadeIn() + slideInVertically { it / 3 },
            exit = fadeOut() + slideOutVertically { it / 3 },
        ) {
            update?.let { u ->
                BackHandler(enabled = true) { vm.dismissUpdate() }
                dev.niccc2007.filet.update.UpdateSheet(vm, u)
            }
        }
    }
}

/** The bar every viewer wears, so they all close and act the same way. */
@Composable
fun ViewerBar(
    title: String,
    subtitle: String,
    onClose: () -> Unit,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            // A gradient, not a filled strip.
            //
            // The bar floats over the picture now rather than sitting above it, and a solid panel
            // laid on a photograph reads as a lid on it. A scrim that is dense behind the text and
            // gone by the bottom edge keeps the words legible over anything - a white sky, a dark
            // frame - without drawing a shape of its own. The same reason a video player's top
            // chrome is a gradient everywhere it is done well.
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                    0.65f to MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                    1f to androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
            // Below the status bar rather than under it, now that the viewer draws behind the
            // system bars. Without this the title sits in the clock.
            //
            // Bug identified here: this padded for the status bar alone, and the picture viewer
            // hides the status bar while it is open. A hidden bar's inset is zero, so the padding
            // went with it and the bar's Back and title slid under a punch-hole camera. The
            // cutout is there whether the bar is shown or not, so the bar clears both: the
            // larger of the two at the top, and the cutout at the sides in landscape. The video
            // player's bar has carried the same pair since it hit the same fault.
            .windowInsetsPadding(
                WindowInsets.displayCutout.union(WindowInsets.statusBars)
                    .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            )
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            FiletIcons.Back, "Close", tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClose).padding(7.dp),
        )
        Column(Modifier.weight(1f)) {
            // The file's name, so never dotted: it gives up size, then fades before its
            // extension. See ListName.
            dev.niccc2007.filet.browser.ListNameText(
                title,
                MaterialTheme.colorScheme.onSurface,
                startSp = 13f,
                fontWeight = FontWeight.Medium,
            )
            // In a run the counter leads: where you are among the photos is what a swipe changes.
            val line = listOfNotNull(LocalViewerRun.current?.label, subtitle.takeIf { it.isNotEmpty() })
                .joinToString("  ·  ")
            if (line.isNotEmpty()) {
                Text(line, fontSize = 9.5.sp, color = colors.fg2, maxLines = 1)
            }
        }
        actions()
    }
}

@Composable
fun ViewerAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    /**
     * A MODE that is currently on, drawn lit on a tinted ground.
     *
     * A viewer bar holds two kinds of thing: actions, which happen and are over, and modes,
     * which are either on or off right now. An action never needs a state and a mode is
     * useless without one - a switch you have to toggle to find out where it was is not a
     * switch, it is a guess.
     */
    active: Boolean = false,
    /** Drawn dim like a disabled one, and still pressed: a button with nothing to do yet that still opens. */
    quiet: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    Icon(
        icon, label,
        // Brighter than the old fg2: these sit over a photograph now, not over a panel.
        tint = when {
            !enabled || quiet -> colors.fg3.copy(alpha = 0.4f)
            active -> colors.accent
            else -> MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) colors.accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(7.dp),
    )
}

/**
 * Eat every pointer event no child wanted.
 *
 * A viewer is drawn OVER the browser rather than instead of it, and a `background()` paints
 * pixels without taking input - Compose only routes a gesture to a node that asked for one.
 * So every part of a viewer with no clickable child was transparent to touch: a tap on the
 * song title in the player went through to the file list underneath and opened whatever
 * happened to be at that spot. Reported as the player; it was true of the text editor, the
 * image viewer, the hex viewer and the APK inspector as well.
 *
 * Consumed on [PointerEventPass.Main], which is the pass where children are offered the event
 * BEFORE their parent. A button inside the viewer still wins; only what nothing claimed ends
 * up here. Doing it on `Initial` would reverse that and make the whole viewer inert.
 *
 * A tap-only version of this (`detectTapGestures { }`) is not enough: a drag that starts on
 * empty space would still scroll the list behind.
 *
 * ## Why it leaves moves alone
 *
 * A press and a release are enough to stop anything behind reacting - a scroll cannot start
 * without a press. Consuming the MOVES as well is what risks the screen in front: the video
 * player tracks brightness, volume, scrub and pinch through long move sequences, and a
 * gesture that has already begun can be cancelled by someone else claiming a change it is
 * still reading. Taking the two events that matter and nothing else leaves every child
 * gesture exactly as it was.
 */
private fun Modifier.swallowPointers(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        // eating touches so nothing behind gets them
        while (true) {
            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
            val kind = event.type
            val worthEating =
                kind == androidx.compose.ui.input.pointer.PointerEventType.Press ||
                    kind == androidx.compose.ui.input.pointer.PointerEventType.Release
            if (worthEating) event.changes.forEach { if (!it.isConsumed) it.consume() }
        }
    }
}

/**
 * What parking does beyond hiding: take focus off whatever had it.
 *
 * A focused text field keeps its caret blinking - a frame every half second for as long as it
 * holds focus - and keeps the keyboard up over the picker. Clearing focus stops both. Nothing
 * else in the viewers that can start a pick (the metadata writer, the code editor) animates
 * while idle: their only progress indicators are shown while a file is loading, which is over
 * before any of their buttons can be pressed.
 */
@Composable
private fun ParkWhilePicking(parked: Boolean) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.LaunchedEffect(parked) {
        if (!parked) return@LaunchedEffect
        focus.clearFocus(force = true)
        // The code editor is an Android view inside Compose, and Compose's focus manager does
        // not reach a view's own focus.
        view.findFocus()?.clearFocus()
    }
}

/** A back dispatcher nobody calls, for a parked viewer's back handlers to register with. */
@Composable
private fun rememberParkedBackOwner(): androidx.activity.OnBackPressedDispatcherOwner {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    return remember(owner) {
        object : androidx.activity.OnBackPressedDispatcherOwner {
            override val onBackPressedDispatcher = androidx.activity.OnBackPressedDispatcher()
            override val lifecycle: androidx.lifecycle.Lifecycle get() = owner.lifecycle
        }
    }
}
