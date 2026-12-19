package dev.niccc2007.filet.browser

import androidx.compose.ui.draw.clipToBounds
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import dev.niccc2007.filet.ui.SwipeEdge
import dev.niccc2007.filet.ui.clearOfHoles
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import dev.niccc2007.filet.ui.swipeAway
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.niccc2007.filet.data.TabSize
import dev.niccc2007.filet.icons.drawFolder
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.ui.HScroll
import dev.niccc2007.filet.ui.Motion
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgAction
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import dev.niccc2007.filet.ui.scrollDown

/** Below this, the rail is a drawer rather than a permanent column. */
private const val RAIL_AT_DP = 720

/** A pane narrower than this stops being a pane (mock round 5). */
private const val MIN_PANE_DP = 132

/**
 * The browser, with the pick's chosen set published around all of it.
 *
 * The provider is here rather than in the pane because a pick is answerable from anywhere a
 * file can be seen - Home, a category, the gallery, the history screen, a dialogue - and every
 * one of those is drawn somewhere under this. See [LocalPickChosen].
 */
@Composable
fun BrowserScreen(vm: BrowserViewModel) {
    val paths = remember(vm) {
        vm.pickChosen.map { chosen -> chosen.map { it.path }.toSet() }
    }.collectAsState(emptySet())
    // One-handed mode, decided once for every screen under here: see OneHand.
    val hand = rememberHand(vm.prefs)
    androidx.compose.runtime.CompositionLocalProvider(LocalPickChosen provides paths, LocalHand provides hand) {
        BrowserBody(vm)
    }
}

@Composable
private fun BrowserBody(vm: BrowserViewModel) {
    val app by vm.state.collectAsState()
    val tabs by vm.tabs.collectAsState()
    val colors = Filet.colors
    val registry = remember { DropRegistry() }
    var ghost by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(Unit) { vm.start() }

    val paneA = tabs.getOrNull(app.activeA)
    val paneB = tabs.getOrNull(app.activeB)
    // Once in the whole app's life. It exists because "Home is not what it was" is alarming
    // and the way back is not discoverable, so the one thing it must do is name the place.
    val homeHint by vm.homeHint.collectAsState()
    if (homeHint) {
        Dlg(onDismiss = { vm.dismissHomeHint() }) {
            DlgHeader(FiletIcons.Home, HomeTarget.REMINDER_TITLE, onClose = { vm.dismissHomeHint() })
            DlgBody {
                Text(
                    HomeTarget.REMINDER_BODY,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = Filet.colors.fg2,
                )
            }
            DlgFooter {
                DlgSpacer()
                DlgBtn("Got it", kind = BtnKind.PRIMARY) { vm.dismissHomeHint() }
            }
        }
    }

    val active = if (app.focused == Side.A || app.split == SplitMode.OFF) paneA else paneB
    val activeState = active?.state?.collectAsState()?.value

    // ONE back, for the phone's gesture and the on-screen arrow alike. Bug identified here: the
    // arrow called the pane's history alone, so everything this chain learnt first - an open
    // playlist, search, the selection, a tree fold - was the phone's Back only, and every change
    // to one had to be made twice. The arrow passes `exit = false`: with nothing left to undo,
    // the phone's Back leaves the app and the arrow does nothing.
    val backPress: (Boolean) -> Unit = { exit ->
        when {
            app.switcherOpen -> vm.openSwitcher(false)
            // A screen INSIDE the pane that has a level to close gets the press before the
            // pane's own history does. See `BrowserViewModel.claimInnerBack` - without this,
            // backing out of an open playlist left the Music tab altogether.
            vm.consumeInnerBack() -> Unit
            activeState?.search?.open == true -> active.openSearch(false)
            activeState?.selecting == true -> active.clearSelection()
            // BEFORE the history, and before going up. In a tree, the innermost thing a back
            // press can undo is an open branch - issue #12 - and a tree four deep otherwise
            // takes four taps on four chevrons to put away while the one gesture a thumb
            // reaches for without looking leaves the folder entirely.
            // The focus a tap moved comes back first - the smallest undo there is. See
            // PaneController.stepFocusBack.
            active?.stepFocusBack() == true -> Unit
            active?.collapseDeepest() == true -> Unit
            active?.goBack() == true -> Unit
            // push = false: see PaneController.goUp. Pushing here makes back and up fight each
            // other and the screen never closes.
            active?.goUp(push = false) == true -> Unit
            exit -> vm.requestExit()
        }
    }
    BackHandler(enabled = true) { backPress(true) }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val wide = maxWidth.value >= RAIL_AT_DP
        val pushed = app.switcherOpen
        val windowDp = maxWidth.value

        // Each surface's width as drawn: the live one while its edge is being dragged, else the
        // stored one, clamped to this window either way. See SideWidth.
        val drawerStored by vm.prefs.drawerWidth.collectAsState()
        var drawerLive by remember { mutableStateOf<Float?>(null) }
        val drawerDp = SideWidth.clamp(drawerLive ?: drawerStored.toFloat(), SideWidth.Surface.DRAWER, windowDp)
        val railStored by vm.prefs.railWidth.collectAsState()
        var railLive by remember { mutableStateOf<Float?>(null) }
        val railDp = SideWidth.clamp(railLive ?: railStored.toFloat(), SideWidth.Surface.RAIL, windowDp)

        // The switcher pushes the whole app card away: scale .78, radius 26, 500 ms on Trawl's
        // PushEasing, its left edge ending a fixed gap past the drawer. No 3D rotation - upstream
        // rejected it, and the comment in TrawlSwitcher.kt says why.
        val push by animateFloatAsState(
            targetValue = if (pushed) 1f else 0f,
            animationSpec = androidx.compose.animation.core.tween(Motion.SWITCHER, easing = Motion.Push),
            label = "switcherPush",
        )

        if (push > 0f) {
            Switcher(vm, tabs, drawerDp) {
                SideEdge(
                    widthDp = drawerDp,
                    bounds = { SideWidth.clamp(it, SideWidth.Surface.DRAWER, windowDp) },
                    onLive = { drawerLive = it },
                    onCommit = { vm.prefs.setDrawerWidth(it) },
                    onReset = { drawerLive = null; vm.prefs.setDrawerWidth(SideWidth.DEFAULT_DP) },
                )
            }
        }

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = SideWidth.cardShift(push, drawerDp, windowDp).dp.toPx()
                    scaleX = SideWidth.cardScale(push)
                    scaleY = SideWidth.cardScale(push)
                    shape = RoundedCornerShape((26 * push).dp)
                    clip = push > 0f
                }
                .background(MaterialTheme.colorScheme.background),
        ) {
            // Reach mode moves the app's own bars UNDER the listing. A list that starts low
            // while the tabs, back, up and the path bar stay along the top is still a
            // two-handed screen, so moving the rows alone would have been half an answer.
            // See `ThumbReach` in RowViews.kt for why the rows move by a gap rather than by
            // reversing the list.
            val hand = LocalHand.current
            val reach = hand.on
            // A new place shows the bars again, and picking a tab puts the slid-in strip away.
            LaunchedEffect(activeState?.cwd, activeState?.kind) { hand.barsHidden = false }
            LaunchedEffect(app.activeA, app.activeB, tabs.size) { hand.stripOpen = false }
            // Hide bars while scrolling: what the lists actually scrolled, read on its way out.
            val hideAfterPx = with(LocalDensity.current) { OneHand.HIDE_AFTER_DP.dp.toPx() }
            val hideBars = remember(hand, hideAfterPx) {
                object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
                    var state = OneHand.Hide()
                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
                    ): Offset {
                        if (!hand.on || !hand.hideBars) return Offset.Zero
                        state = OneHand.hideAfter(state, consumed.y, hideAfterPx)
                        if (hand.barsHidden != state.hidden) hand.barsHidden = state.hidden
                        return Offset.Zero
                    }
                }
            }
            // Clear of the sides: sideways, three-key navigation is a strip along one long edge,
            // and the whole column stays clear of it. The camera hole is NOT cleared here: each
            // surface below steps aside only where the hole sits beside it (`clearOfHoles`), so
            // landscape uses the whole screen. The bottom is the strip at the end of this column,
            // not padding here - see there.
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal))) {
                if (!reach) {
                    Box(Modifier.clearOfHoles()) { TabStrip(vm, tabs, app, showMenu = !wide) }
                    Box(Modifier.clearOfHoles()) { TopBar(vm, app, active, wide) { backPress(false) } }
                    HorizontalDivider(color = colors.seam)
                }

                // The pick's chrome is NOT a bar here any more.
                //
                // It was a strip under the toolbar, which is a LAYER OVER the browser - and
                // most callers that ask for a file are themselves a sheet or a full-screen
                // handler, so the real stack was a bar, under a sheet, over a browser, with
                // nothing reachable. It is a floating card inside the pane now, belonging to
                // the listing it is asking about the way the dock's paste pill does. See
                // `PickDock`, drawn by `PaneView`.
                //
                // Logged at both ends because every fault in this subsystem presents as "a tab
                // opened and nothing happened", whether the pick never started, started and
                // was replaced, or started and was never drawn.
                val livePick = vm.inAppPick.collectAsState().value
                androidx.compose.runtime.LaunchedEffect(livePick, vm.picking) {
                    dev.niccc2007.filet.log.FiletLog.i(
                        "pick",
                        "browser sees live=${livePick != null} external=${vm.picking}",
                    )
                }

                // Not during a pick. The pick card is the bottom control then and it carries
                // the confirm; drawing the selection bar as well put two bars over each other,
                // both claiming the same gesture, and the one on top was the one for the
                // operation nobody was doing.
                val selectionUp = activeState?.selecting == true && livePick == null && !vm.picking && active != null
                // Disk map keeps the foot for its basket while something is dragged: the basket is
                // the drop (D-192). Bug identified here: the pill stepped aside then but its room
                // stayed counted, so a drag in full view still shrank the boxes.
                val diskFoot = activeState?.diskMap == true && activeState.kind == PaneKind.FOLDER && app.drag != null
                val pillShown = selectionUp && !diskFoot
                // The pill's height as last measured, for the room the lists leave under their
                // last row. Only while it is shown: a stale height after it goes is harmless.
                var pillPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
                val pillInset = if (!pillShown) 0.dp else with(LocalDensity.current) { pillPx.toDp() } + PILL_GAP * 2 + PaneInsets.PILL_BREATH.dp
                // What the pill covers: itself and the gap under it, for the lists' scroll cues.
                val pillCover = if (!pillShown) 0.dp else with(LocalDensity.current) { pillPx.toDp() } + PILL_GAP

                // Where the bar goes beside the side bar in a window wider than tall, phone or
                // tablet; null where it is not drawn there (a window too narrow for the side bar,
                // where it is the bottom bar; one taller than wide, a tablet upright, which has none).
                val chosenPlace by vm.prefs.barPlace.collectAsState()
                val window = androidx.compose.ui.platform.LocalConfiguration.current
                val barPlace = LandscapeBar.placeFor(wide, window.screenWidthDp, window.screenHeightDp, chosenPlace)

                Row(Modifier.weight(1f).fillMaxWidth()) {
                    if (barPlace == BarPlace.DOCK_LEFT) LandscapeDock(vm, active)
                    if (wide) {
                        // The edge rides on the side bar's own right side and takes no width, so
                        // the side bar meets the list with nothing between them.
                        //
                        // Bug identified here: the edge was a 12 dp column of its own in this row.
                        // With its line gone, the column itself still showed as a strip of ground
                        // between the side bar and the list, which is the split it was meant to
                        // stop drawing. Overlaid, its touch area is the side bar's last 12 dp.
                        Box(Modifier.fillMaxHeight()) {
                            Rail(vm, app, railDp, barPlace, active)
                            SideEdge(
                                widthDp = railDp,
                                bounds = { SideWidth.clamp(it, SideWidth.Surface.RAIL, windowDp) },
                                onLive = { railLive = it },
                                onCommit = { vm.prefs.setRailWidth(it) },
                                onReset = { railLive = null; vm.prefs.setRailWidth(SideWidth.DEFAULT_DP) },
                                modifier = Modifier.align(Alignment.CenterEnd),
                            )
                        }
                    }
                    // The selection floats over the foot of the body as a pill. It used to be a
                    // bar in this column, under the body, so selecting the first row shrank the
                    // body by the bar's height and the list jumped; the nav bar stepping aside at
                    // the same moment made it a second jump. Now the body never changes size: the
                    // lists gain the pill's height as bottom room, through the same inset the pick
                    // card uses (see `LocalSelectionInset`), and the nav bar stays where it is.
                    Box(Modifier.weight(1f).fillMaxHeight().clearOfHoles().nestedScroll(hideBars)) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalSelectionInset provides pillInset, LocalSelectionCover provides pillCover) {
                            Body(vm, app, paneA, paneB, registry) { ghost = it }
                        }
                        // Not while Disk map's basket holds the foot (diskFoot above).
                        if (pillShown && activeState != null && active != null) {
                            // Off a folder - a category, New files - the rows are the ones its
                            // screen drew, and the writes are asked of the folders the files are in.
                            val shown by active.shown.collectAsState()
                            SelectionBar(
                                vm,
                                activeState.selected.size,
                                if (activeState.kind == PaneKind.FOLDER) activeState.visible.size else shown.size,
                                vm.selectionWriteBlock(),
                                Modifier.align(Alignment.BottomCenter).padding(PILL_GAP),
                            ) { pillPx = it }
                        }
                    }
                    if (barPlace == BarPlace.DOCK_RIGHT) LandscapeDock(vm, active)
                }

                if (reach) {
                    HorizontalDivider(color = colors.seam)
                    // What stands here is the chosen Bottom (OneHand.stack). The rows above the
                    // music strip and the bottom bar slide away together while a list scrolls,
                    // with "Hide bars while scrolling" on.
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !hand.barsHidden,
                        enter = androidx.compose.animation.expandVertically(expandFrom = Alignment.Top),
                        exit = androidx.compose.animation.shrinkVertically(shrinkTowards = Alignment.Top),
                    ) {
                        Column {
                            // The open tabs as a count in the path bar: the count slides the strip
                            // itself in, above the path bar, until a tab is picked.
                            if (!hand.stack.strip) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = hand.stripOpen,
                                    enter = androidx.compose.animation.expandVertically(expandFrom = Alignment.Bottom),
                                    exit = androidx.compose.animation.shrinkVertically(shrinkTowards = Alignment.Bottom),
                                ) { Box(Modifier.clearOfHoles()) { TabStrip(vm, tabs, app, showMenu = false) } }
                            }
                            Box(Modifier.clearOfHoles()) {
                                TopBar(
                                    vm, app, active, wide,
                                    stack = hand.stack,
                                    tabCount = tabs.size,
                                    tabsShown = hand.stripOpen,
                                    onTabs = { hand.stripOpen = !hand.stripOpen },
                                ) { backPress(false) }
                            }
                            if (hand.stack.strip) Box(Modifier.clearOfHoles()) { TabStrip(vm, tabs, app, showMenu = !wide) }
                        }
                    }
                }

                // Above the bottom bar and below everything else, so it is present on every
                // pane - Home, a folder, Settings, Remotes - rather than only where a file list
                // is. "Everywhere in the app" was the ask and this is the one row that satisfies
                // it without being pinned over the content.
                //
                // Outside the `wide` branch below on purpose: a tablet has no bottom bar, and
                // hanging the strip off it would make the player uncontrollable on exactly the
                // screens with room for it.
                Box(Modifier.clearOfHoles()) { dev.niccc2007.filet.playback.NowPlayingStrip(vm) }

                // The nav bar stays while a selection runs. It used to step aside for the
                // selection bar, and the two swapping places was the jump the pill was made to
                // end; the pill floats above it instead.
                val navUp = !wide
                if (navUp) Box(Modifier.clearOfHoles()) { BottomNav(vm, app, active) }

                // The navigation bar's own strip, ONE for the whole stack, in the colour of the
                // bar above it.
                //
                // Bug identified here: only BottomNav cleared the navigation bar, so whenever it
                // stepped aside - for a selection, on a tablet - the bar that was last instead sat
                // under the three keys. The selection bar's Copy, Move and Delete were behind
                // Back, Home and Recents. Inset on every bar, two of them would pad twice when
                // stacked; here it is one strip after whichever is last, and none of them does it.
                val edge = when {
                    navUp || dev.niccc2007.filet.playback.nowPlayingShown(vm) -> colors.raised
                    reach -> colors.sunken
                    else -> MaterialTheme.colorScheme.background
                }
                Spacer(Modifier.fillMaxWidth().background(edge).windowInsetsBottomHeight(WindowInsets.navigationBars))
            }

            // Tapping the pushed-away app closes the sidebar.
            //
            // An overlay that CONSUMES input, not a `pointerInput` on the parent Box: Compose
            // hands pointer events to children first, and every row, tab and button in there
            // is clickable - so the parent gesture never fired and tapping the window did
            // nothing. Inside the same Box as the content, so it is clipped and transformed
            // with it and covers exactly the visible card.
            if (pushed) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.18f * push))
                        .pointerInput(Unit) {
                            detectTapGestures { vm.openSwitcher(false) }
                        }
                )
            }
        }

        // Overlays ride above the pushed card so a sheet is never sliced by the transform.
        ghost?.let { pos -> DragGhost(vm, pos) }

        // A Filet link opened from outside: the scanner's own sheet, over whatever tab is open.
        val link by vm.linkFound.collectAsState()
        link?.let { text ->
            dev.niccc2007.filet.qr.QrDialog(dev.niccc2007.filet.qr.QrParse.parse(text), vm, fromPicture = false) {
                vm.linkClosed()
            }
        }

        // The Locker's password, asked over whatever is on screen when something is moved into
        // it while it is locked.
        dev.niccc2007.filet.locker.LockerAskDialog(vm)

        // Tools › Disk map's drive picker.
        DiskPickerHost(vm)

        // Work that has just started: one card per job, the moment it is in Activity, in the
        // corner Settings > Activity chose. A full-size box that takes no touches itself, so only
        // the cards can be tapped. At the bottom it sits above the finished message's lane, so a
        // card and the message that ends its job never cover each other.
        val notices by vm.prefs.notices.collectAsState()
        val low = notices.place == dev.niccc2007.filet.jobs.CardPlace.BOTTOM_END ||
            notices.place == dev.niccc2007.filet.jobs.CardPlace.BOTTOM_START
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = if (low) 76.dp else 0.dp),
            contentAlignment = when (notices.place) {
                dev.niccc2007.filet.jobs.CardPlace.TOP_END -> Alignment.TopEnd
                dev.niccc2007.filet.jobs.CardPlace.TOP_START -> Alignment.TopStart
                dev.niccc2007.filet.jobs.CardPlace.BOTTOM_END -> Alignment.BottomEnd
                dev.niccc2007.filet.jobs.CardPlace.BOTTOM_START -> Alignment.BottomStart
            },
        ) {
            dev.niccc2007.filet.jobs.StartedCardStack(
                vm.ledger, notices, onScreen = vm.appJobs.work::isShowing, onOpen = vm::openActivityAt,
            )
        }

        // The short message is drawn by the activity, above the viewers: see BrowserToast.

        // The bin's Undo, after a delete: the app's one note with Undo, where the toast stands.
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp, end = 12.dp, bottom = 70.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            dev.niccc2007.filet.ui.UndoNote(
                message = app.binUndo?.message,
                detail = app.binUndo?.detail,
                onUndo = vm::undoBin,
                onGone = vm::dropBinUndo,
                key = app.binUndo,
            )
        }
    }
}

// ────────────────────────────────── tabs ──────────────────────────────────

@Composable
private fun TabStrip(
    vm: BrowserViewModel,
    tabs: List<PaneController>,
    app: AppState,
    showMenu: Boolean,
) {
    val colors = Filet.colors
    val scroll = rememberScrollState()
    val size by vm.prefs.tabSize.collectAsState()
    // The + follows the tabs while they fit and stays at the end once they do not. #26; see
    // `TabStripScroll`.
    val pinned = TabStripScroll.pinned(scroll.maxValue)
    Row(
        Modifier.fillMaxWidth().background(colors.sunken),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The menu button sits ON the tab row, pinned, not on the line below it. It is the
        // top-left corner of the app and it should read as one row with the tabs.
        if (showMenu) {
            Icon(
                FiletIcons.Menu, "Menu", tint = colors.fg2,
                modifier = Modifier
                    .size(32.dp)
                    .clickable { vm.openSwitcher(true) }
                    .padding(8.dp),
            )
        }

        Box(Modifier.weight(1f)) {
            // The shared cue, same as every other sideways-scrolling row in the app. It
            // pointed out the tab strip had been left out, and asked for it anywhere something
            // scrolls horizontally. It had been exempted on the grounds that
            // the strip auto-scrolls to the active tab and a static chevron would contradict
            // that - which was a reason, and not a good one. A chevron that says "there are more
            // tabs that way" is true whether or not the strip moved on its own.
            HScroll(state = scroll) {
                TabStripContent(vm, tabs, app, scroll, plus = !pinned)
            }
        }
        // Outside the scroller, so it never scrolls away and the cue's chevron never sits on it.
        if (pinned) NewTabButton(vm, size)
    }
}

/**
 * The new-tab button. It scales with the tabs: leaving it at one size is how a Huge strip ends
 * up with a target beside it that is harder to hit than the tabs were before.
 */
@Composable
private fun NewTabButton(vm: BrowserViewModel, size: TabSize) {
    Icon(
        FiletIcons.Plus, "New tab", tint = Filet.colors.fg2,
        modifier = Modifier
            .size(size.plus.dp)
            .clickable { vm.addTab() }
            .padding((size.plus / 3.75f).dp),
    )
}

@Composable
private fun TabStripContent(
    vm: BrowserViewModel,
    tabs: List<PaneController>,
    app: AppState,
    scroll: androidx.compose.foundation.ScrollState,
    /** Whether the + is the row's last item. False once it is pinned outside. */
    plus: Boolean,
) {
    val colors = Filet.colors
    val size by vm.prefs.tabSize.collectAsState()
    // Where each chip sits, filled in as they lay out. A drag needs the resting centres and
    // Compose is the only thing that knows them.
    val centres = remember(tabs.size) { mutableStateMapOf<Int, Float>() }
    val widths = remember(tabs.size) { mutableStateMapOf<Int, Float>() }
    var dragging by remember { mutableStateOf(-1) }
    var dragX by remember { mutableFloatStateOf(0f) }
    // A drag stays inside its block: pinned tabs among the pinned, the rest after them (PinnedTabs).
    val pinnedCount = tabs.count { it.pinned.value }
    val target = if (dragging < 0) -1 else PinnedTabs.clampMove(
        dragging, dragTarget(dragging, dragX, (0 until tabs.size).map { centres[it] ?: 0f }), pinnedCount, tabs.size,
    )
    // The tab whose hold menu is up, and where the finger was, in the window.
    var tabMenu by remember { mutableStateOf<Pair<PaneController, Offset>?>(null) }
    // Held against either end, the strip brings the tabs past it, and the held tab stays under the
    // finger while it does: a long strip is rearranged end to end in one drag.
    EdgeAutoScroll(active = dragging >= 0, scroll = scroll, heldAt = { dragX }, moved = { dragX += it })
    // True for the frame a drop is committed. See `settle` below.
    var landing by remember { mutableStateOf(false) }
    LaunchedEffect(landing) {
        if (landing) {
            withFrameNanos { }
            landing = false
        }
    }

    // The tab being shown stays in view, as near the middle as the ends allow, every time it
    // changes: a tap, a swipe of the list, a new tab, a close, a drop, the + pinning. Issue #26:
    // a swipe used to move the highlight to a chip off the edge and leave the strip where it
    // was. Only on a change, so a thumb scrolling the strip is never pulled back.
    val shown = TabStripScroll.shown(app.activeA, app.activeB, app.split, app.focused)
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(shown, tabs.size, plus) {
        // Two frames, so the layout the change caused has happened: until then the chips'
        // centres and the scroller's extent are the ones from before it.
        withFrameNanos { }
        withFrameNanos { }
        val centre = snapshotFlow { centres[shown] }.first { it != null } ?: return@LaunchedEffect
        val extent = snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE }
        val to = TabStripScroll.centreOn(centre, scroll.viewportSize, extent)
        // Straight there when the strip first appears; a glide after, so the eye follows it.
        if (placed) scroll.animateScrollTo(to) else scroll.scrollTo(to)
        placed = true
    }

    run {
        tabs.forEachIndexed { i, pane ->
            // Keyed by the tab, not the slot. Bug identified here: the chips were positional, so
            // on a drop the reorder handed every slot a different tab while each slot kept the
            // step-aside offset it had animated to - and every chip then slid back from where
            // the previous occupant had been. The order had already been shown during the drag;
            // the second slide read as the tabs being reordered again.
            key(pane) {
                val s by pane.state.collectAsState()
                val pinned by pane.pinned.collectAsState()
                val onA = i == app.activeA
                val onB = app.split != SplitMode.OFF && i == app.activeB
                TabChip(
                    title = s.title,
                    icon = tabIcon(s),
                    art = chipArt(s),
                    active = onA || onB,
                    side = when {
                        app.split == SplitMode.OFF -> null
                        onA -> "A"
                        onB -> "B"
                        else -> null
                    },
                    size = size,
                    dragging = i == dragging,
                    insertHere = target == i && dragging >= 0 && dragging != i,
                    // How far this chip is from where it lives. The one being dragged follows
                    // the finger; the ones it is passing step aside to open the gap it will land
                    // in, so the order is settled on screen before anybody lifts their thumb.
                    //
                    // It all worked before this and none of it was visible: the chip stayed put,
                    // changed colour, and the tabs reordered on lift. Reported as "dragging a tab
                    // should change its ordering" by somebody who could not tell that it already
                    // did.
                    offsetX = when {
                        dragging < 0 -> 0f
                        i == dragging -> dragX - (centres[i] ?: dragX)
                        target < 0 -> 0f
                        dragging < target && i > dragging && i <= target -> -(widths[dragging] ?: 0f)
                        dragging > target && i >= target && i < dragging -> widths[dragging] ?: 0f
                        else -> 0f
                    },
                    // Not on the frame the drop lands: the reorder moves each chip exactly as far as
                    // its step-aside offset had, so the offsets snap to zero and nothing visibly moves.
                    settle = i != dragging && !landing,
                    pinned = pinned,
                    onClick = { vm.focusTab(i) },
                    onClose = { vm.closeTab(i) },
                    onHold = { at -> tabMenu = pane to at },
                    onCentre = { c, w -> centres[i] = c; widths[i] = w },
                    onDragStart = { dragging = i; dragX = centres[i] ?: 0f },
                    onDrag = { dx -> dragX += dx },
                    onDragEnd = {
                        // Committed on lift rather than per frame: rebuilding the list sixty times
                        // a second re-keys every chip and makes the drag stutter.
                        if (dragging >= 0 && target >= 0 && target != dragging) {
                            landing = true
                            vm.moveTab(dragging, target)
                        }
                        dragging = -1
                    },
                )
            }
        }
        if (plus) NewTabButton(vm, size)
    }
    tabMenu?.let { (pane, at) -> TabHoldMenu(vm, pane, tabs, at) { tabMenu = null } }
}

/**
 * A tab's hold menu: the standard hold menu (FILET-STANDARD §4), headed by the tab's name, where it
 * is and which tab it is, with Pin or Unpin and Close. Opened by holding a tab and lifting without
 * moving; holding and moving drags it, as before. The only way to close a pinned tab.
 */
@Composable
private fun TabHoldMenu(
    vm: BrowserViewModel,
    pane: PaneController,
    tabs: List<PaneController>,
    at: Offset,
    onDismiss: () -> Unit,
) {
    val s by pane.state.collectAsState()
    val pinned by pane.pinned.collectAsState()
    val index = tabs.indexOf(pane)
    // The tab went while its menu was up (closed by something else): the menu goes too.
    if (index < 0) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val rows = listOf(
        SelectionAction(
            "pin", if (pinned) "Unpin tab" else "Pin tab", if (pinned) FiletIcons.PinFilled else FiletIcons.Pin,
            run = { vm.setTabPinned(tabs.indexOf(pane), !pinned) },
        ),
        SelectionAction("close", "Close tab", FiletIcons.Close, run = { vm.closeTab(tabs.indexOf(pane)) }),
    )
    ContextMenu(
        title = s.title,
        subtitle = s.cwd?.let { if (it.scheme == "local") it.path else it.toString() },
        meta = "Tab ${index + 1} of ${tabs.size}" + if (pinned) " · pinned" else "",
        thumb = null,
        quick = emptyList(),
        rest = rows,
        onDismiss = onDismiss,
        onBlocked = vm::toast,
        offsetX = at.x.roundToInt(),
        offsetY = at.y.roundToInt(),
    )
}

@Composable
private fun TabChip(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    /** The tab's drawn icon, at the size it is given; null where only the line glyph exists. */
    art: (@Composable (androidx.compose.ui.unit.Dp) -> Unit)? = null,
    active: Boolean,
    side: String?,
    size: TabSize,
    dragging: Boolean = false,
    insertHere: Boolean = false,
    offsetX: Float = 0f,
    settle: Boolean = true,
    /** Pinned: a pin where the close button is, and no way to close it but its hold menu. */
    pinned: Boolean = false,
    onClick: () -> Unit,
    onClose: () -> Unit,
    /** Held and lifted without moving: the tab's hold menu, at this point in the window. */
    onHold: (Offset) -> Unit = {},
    onCentre: (Float, Float) -> Unit = { _, _ -> },
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val colors = Filet.colors
    // See the note on the drag detector below: these must be read live, not captured.
    val liveDragStart = rememberUpdatedState(onDragStart)
    val liveDrag = rememberUpdatedState(onDrag)
    val liveDragEnd = rememberUpdatedState(onDragEnd)
    val liveHold = rememberUpdatedState(onHold)
    // Where the chip is in the window, for the hold menu; and the press and how far it has moved.
    val inWindow = remember { floatArrayOf(0f, 0f) }
    val press = remember { floatArrayOf(0f, 0f, 0f) }
    // The chip being dragged tracks the finger exactly - an animation there is a chip that
    // lags behind the thumb holding it. The ones stepping aside DO animate, because a gap
    // that appears in one frame reads as the row twitching rather than as making room.
    val shift by animateFloatAsState(
        offsetX,
        animationSpec = tween(if (settle) 160 else 0),
        label = "tab-shift",
    )
    val travel = if (settle) shift else offsetX
    Row(
        Modifier
            .padding(horizontal = 2.dp, vertical = 3.dp)
            .onGloballyPositioned {
                onCentre(
                    it.positionInParent().x + it.size.width / 2f,
                    it.size.width.toFloat(),
                )
                val w = it.positionInWindow()
                inWindow[0] = w.x
                inWindow[1] = w.y
            }
            .graphicsLayer {
                translationX = travel
                // Lifted off the strip while it is held: a little bigger, and over the top of
                // its neighbours rather than sliding under them.
                if (dragging) {
                    scaleX = 1.06f
                    scaleY = 1.06f
                    shadowElevation = 14f
                    shape = RoundedCornerShape(7.dp)
                    clip = false
                }
            }
            .zIndex(if (dragging) 1f else 0f)
            .clip(RoundedCornerShape(7.dp))
            .background(
                when {
                    dragging -> colors.sel
                    insertHere -> colors.drop
                    active -> MaterialTheme.colorScheme.background
                    else -> Color.Transparent
                }
            )
            .clickable(onClick = onClick)
            // A long press to start, so an ordinary tap still switches tabs. Last in the
            // chain so it wins the main pass over the click above.
            //
            // The callbacks are read through `rememberUpdatedState`, and that is the whole
            // reason tab dragging did nothing. `pointerInput(Unit)` launches its block ONCE and
            // never again, so it holds the callback instances from the very first composition -
            // and `onDragEnd` closes over `target`, which in `TabStripContent` is a plain `val`
            // recomputed every composition. The frozen copy therefore saw `target == -1`
            // forever, `vm.moveTab` was never reached, and the chip animated under the finger
            // and sprang back. Everything underneath - `movedItem`, `dragTarget`,
            // `indexAfterMove`, `moveTab` - already existed and was already tested, which is
            // why this read as "the feature was never built" when it was only never connected.
            //
            // Exactly the same mistake as the image viewer's pinch-to-zoom in this round.
            // `tools/check-deadswitch.mjs` now fails the build on the pattern rather than on
            // these two instances of it.
            //
            // A hold that lifts without moving opens the tab's hold menu instead: the drag that
            // began at the long press ends where it started, so nothing moves, and the menu opens
            // at the finger. Less than the touch slop of travel counts as not moving.
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { at ->
                        press[0] = at.x
                        press[1] = at.y
                        press[2] = 0f
                        liveDragStart.value()
                    },
                    onDragEnd = {
                        liveDragEnd.value()
                        if (press[2] < viewConfiguration.touchSlop) {
                            liveHold.value(Offset(inWindow[0] + press[0], inWindow[1] + press[1]))
                        }
                    },
                    onDragCancel = { liveDragEnd.value() },
                ) { change, drag ->
                    change.consume()
                    press[2] += kotlin.math.abs(drag.x) + kotlin.math.abs(drag.y)
                    liveDrag.value(drag.x)
                }
            }
            .padding(horizontal = size.padH.dp, vertical = size.padV.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The drawn icon wherever there is room for one to read; Compact keeps the line glyph,
        // since a drawing at 12dp is a smudge where the glyph is still a shape.
        if (art != null && size != TabSize.COMPACT) {
            art((size.icon * CHIP_ART).dp)
        } else {
            Icon(
                icon, null, tint = if (active) colors.accent else colors.fg3,
                modifier = Modifier.size(size.icon.dp),
            )
        }
        Spacer(Modifier.width(5.dp))
        Text(
            title,
            fontSize = size.fontSize.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (active) MaterialTheme.colorScheme.onSurface else colors.fg2,
            modifier = Modifier.widthIn(max = size.maxTitle.dp),
        )
        // In a split, the badge says which pane this tab is showing in. Without it, two
        // highlighted tabs is just confusing.
        if (side != null) {
            Spacer(Modifier.width(4.dp))
            Text(
                side,
                fontSize = (size.fontSize * 0.72f).sp,
                color = colors.accent,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(3.dp))
        if (pinned) {
            Icon(
                FiletIcons.PinFilled, "Pinned", tint = colors.accent,
                modifier = Modifier.size(size.close.dp).padding(2.dp),
            )
        } else {
            Icon(
                FiletIcons.Close, "Close tab", tint = colors.fg3,
                modifier = Modifier.size(size.close.dp).clickable(onClick = onClose).padding(2.dp),
            )
        }
    }
}

/**
 * How much bigger a drawn chip icon is than the glyph it replaces. The drawing has depth and
 * several tones, which need the room: the icon mock draws it at 20dp beside 12.5dp text.
 */
private const val CHIP_ART = 1.45f

/** The top of the phone's own storage or of a card: `/storage/emulated/0`, `/storage/1A2B-3C4D`. */
private val DRIVE_TOP = Regex("""^/storage/(emulated/\d+|(?!self/?$|emulated/?$)[^/]+)/?$""")

/**
 * The drawn icon for a tab's chip: its tab's art, or for a folder the folder as it is dressed,
 * holding pages. Null for what has no drawing (an archive being browsed, About).
 */
@Composable
private fun chipArt(s: PaneState): (@Composable (androidx.compose.ui.unit.Dp) -> Unit)? {
    // Null is the line glyph: what a chip wears where the tabs asked for the plainer icons.
    if (dev.niccc2007.filet.icons.LocalIconStyles.current.tabs == dev.niccc2007.filet.icons.IconStyle.LEGACY) return null
    val tab = dev.niccc2007.filet.shortcuts.tabOfPane(s.kind, s.category)
    if (tab != null) return { d -> dev.niccc2007.filet.shortcuts.TabArt(tab.art, d) }
    val cwd = s.cwd
    if (s.kind != PaneKind.FOLDER || cwd == null || cwd.scheme == "zip") return null
    // The top of a drive is the Storage tab, not a folder in it.
    if (cwd.scheme == "local" && DRIVE_TOP.matches(cwd.path)) {
        return { d -> dev.niccc2007.filet.shortcuts.TabArt(TabTarget.FILES.art, d) }
    }
    val look = dev.niccc2007.filet.shortcuts.rememberFolderLook(cwd)
    // A chip is always drawn: its colour all over from the folder's own paint, else the lists'.
    val whole = dev.niccc2007.filet.icons.wholeFor(dev.niccc2007.filet.icons.LocalIconStyles.current.files.folders, look)
    return { d ->
        androidx.compose.foundation.Canvas(Modifier.size(d)) {
            drawFolder(dev.niccc2007.filet.icons.Inside.Pages, look, ground = false, whole = whole)
        }
    }
}

private fun tabIcon(s: PaneState) = when (s.kind) {
    PaneKind.HOME -> FiletIcons.Home
    PaneKind.ABOUT -> FiletIcons.Info
    PaneKind.SETTINGS -> FiletIcons.Cog
    PaneKind.BOOKMARKS -> FiletIcons.Star
    PaneKind.MUSIC -> FiletIcons.Audio
    PaneKind.STAGES -> FiletIcons.Stage
    PaneKind.BIN -> FiletIcons.Delete
    PaneKind.RESUME -> FiletIcons.Clock
    PaneKind.CATEGORY -> FiletIcons.Image
    PaneKind.RECENT -> FiletIcons.Clock
    PaneKind.HISTORY -> FiletIcons.Clock
    PaneKind.SHORTCUTS -> FiletIcons.Home
    PaneKind.ACTIVITY -> FiletIcons.Jobs
    PaneKind.SCRIPTS -> FiletIcons.Script
    PaneKind.APPS -> FiletIcons.Apk
    PaneKind.NEARBY -> FiletIcons.Wifi
    PaneKind.PORTAL -> FiletIcons.Link
    PaneKind.REMOTES -> FiletIcons.Device
    PaneKind.SCAN -> FiletIcons.Scan
    PaneKind.QR_MAKER -> FiletIcons.QrMake
    PaneKind.NETCHECK -> FiletIcons.Wifi
    PaneKind.TOOLS -> FiletIcons.Tools
    PaneKind.FOLDER -> if (s.cwd?.scheme == "zip") FiletIcons.Zip else FiletIcons.Folder
}

// ────────────────────────────────── top bar ──────────────────────────────────

@Composable
private fun TopBar(
    vm: BrowserViewModel,
    app: AppState,
    active: PaneController?,
    wide: Boolean,
    /** One-handed mode's Bottom: what this bar carries for the rows it replaces (OneHand.Stack). */
    stack: OneHand.Stack = OneHand.stack(false, ReachBottom.DEFAULT),
    tabCount: Int = 0,
    tabsShown: Boolean = false,
    onTabs: () -> Unit = {},
    onBack: () -> Unit,
) {
    val colors = Filet.colors
    var viewPopup by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val s = active?.state?.collectAsState()?.value

    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The menu button lives on the tab row, level with the tabs; here only when one-handed
        // mode has put the tab row away. A wide screen has the side bar and no menu button.
        if (stack.menuInBar && !wide) {
            NavButton(FiletIcons.Menu, "Menu", if (wide) 32.dp else 28.dp, enabled = true) { vm.openSwitcher(true) }
        }
        NavCluster(vm, active, s, wide, onBack, refresh = stack.refreshInBar)
        PathBar(
            vm, active, s, Modifier.weight(1f),
            tabCount = if (stack.tabCount) tabCount else null,
            tabsShown = tabsShown,
            onTabs = onTabs,
        )
        // One bar: the pane header's search, which this bar now stands in for.
        if (stack.searchInBar && s != null && searchOffered(s.kind)) {
            BarButton(FiletIcons.Search, "Search this pane") { active?.openSearch(true) }
        }

        Box {
            BarButton(FiletIcons.Grid, "View") { viewPopup = true }
            if (viewPopup) ViewPopover(vm) { viewPopup = false }
        }
        BarButton(
            when (app.split) {
                SplitMode.OFF, SplitMode.SIDE -> FiletIcons.SplitH
            },
            "Split panes",
            tint = if (app.split != SplitMode.OFF) colors.accent else colors.fg2,
        ) { vm.cycleSplit() }
        Box {
            BarButton(FiletIcons.More, "More") { moreMenu = true }
            MoreMenu(vm, active, s, moreMenu) { moreMenu = false }
        }
    }
}

/**
 * Back, forward, up, refresh. The cluster every desktop file manager puts left of the path.
 *
 * ## Why they are disabled rather than hidden
 *
 * The set has to keep its width. If Forward vanished whenever there was nothing to go forward
 * to, every navigation would shuffle the other three sideways and the breadcrumb would jump
 * with them - so the button you were aiming at moves out from under your thumb. Greyed and in
 * place, which is what Explorer does and for the same reason.
 *
 * ## Why it narrows instead of dropping one
 *
 * Four buttons plus a breadcrumb plus three existing tools is a lot for a phone width, and
 * this row is already the densest in the app. The first cut shed Forward on a narrow pane;
 * measured on a 1080px phone the row had room to spare and all that did was make the set
 * incomplete on the device it matters most on. So all four stay at every width and the
 * targets shrink instead - 32dp wide, 28dp narrow, both above the 24dp floor where a
 * fingertip starts missing.
 */
@Composable
private fun NavCluster(
    vm: BrowserViewModel,
    active: PaneController?,
    s: PaneState?,
    wide: Boolean,
    /** The same back the phone fires, without the final exit. See `backPress` in [BrowserScreen]. */
    onBack: () -> Unit,
    /** False in one-handed mode's One bar, where Refresh leaves for Search (it is in More and on both pulls). */
    refresh: Boolean = true,
) {
    val colors = Filet.colors
    val folder = s?.kind == PaneKind.FOLDER
    val size = if (wide) 32.dp else 28.dp

    // Always live: what it undoes is decided by the chain at the press, which can be an open
    // playlist or a selection with no history behind them. Greyed by history alone, it was off
    // in exactly the places the phone's Back still had something to do.
    NavButton(FiletIcons.Back, "Back", size, enabled = s != null) { onBack() }
    NavButton(FiletIcons.Forward, "Forward", size, enabled = s?.canGoForward == true) {
        active?.goForward()
    }
    NavButton(
        FiletIcons.Up, "Up one folder", size,
        // Where Up goes is UpTarget's, the same answer the up row and Back read.
        enabled = folder && s?.cwd?.let { active?.upFrom(it) } != null,
    ) { active?.goUp() }
    // One turn per press: the acknowledgement the refresh toast used to give, given by the
    // thing that was pressed. The same turn the pull's indicator makes when it fires.
    val turn = remember { androidx.compose.animation.core.Animatable(0f) }
    val spinScope = androidx.compose.runtime.rememberCoroutineScope()
    if (refresh) NavButton(FiletIcons.Refresh, "Refresh", size, enabled = active != null, turn = { turn.value }) {
        active?.let { vm.refreshPane(it) }
        spinScope.launch {
            turn.snapTo(0f)
            turn.animateTo(360f, androidx.compose.animation.core.tween(450))
        }
    }
    Spacer(Modifier.width(2.dp))
}

@Composable
private fun NavButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    size: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    /** Degrees, read in the draw phase so a spinning icon does not recompose the bar. */
    turn: (() -> Float)? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    Icon(
        icon, label,
        tint = if (enabled) colors.fg2 else colors.fg3.copy(alpha = 0.3f),
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(size * 0.22f)
            .then(if (turn != null) Modifier.graphicsLayer { rotationZ = turn() } else Modifier),
    )
}

@Composable
private fun BarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = Filet.colors.fg2,
    onClick: () -> Unit,
) {
    Icon(
        icon, label, tint = tint,
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(7.dp),
    )
}

/**
 * The open tabs as a count, at the start of the path bar, when one-handed mode has put the tab
 * strip away. A tap slides the strip itself in above the path bar (the same tabs, close buttons,
 * + and dragging) rather than opening a second list of tabs that would have to keep up with it.
 * Lit while the strip is out.
 */
@Composable
private fun TabCount(count: Int, shown: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Box(
        Modifier
            .height(22.dp)
            .widthIn(min = 22.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(
                if (shown) Modifier.background(colors.sel)
                else Modifier.border(1.5.dp, colors.fg2, RoundedCornerShape(6.dp))
            )
            .clickable(onClickLabel = "Show tabs", onClick = onClick)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$count",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (shown) colors.accent else colors.fg2,
            maxLines = 1,
        )
    }
}

/**
 * The path bar: a breadcrumb until you tap it, then the raw path, selected.
 *
 * Both, because both are wanted at different moments - tapping an ancestor is the common
 * case, and typing a path is the escape hatch when it is not reachable by tapping.
 */
@Composable
private fun PathBar(
    vm: BrowserViewModel,
    active: PaneController?,
    s: PaneState?,
    modifier: Modifier,
    /** One-handed mode with the tab strip put away: how many tabs are open, or null. */
    tabCount: Int? = null,
    tabsShown: Boolean = false,
    onTabs: () -> Unit = {},
) {
    val colors = Filet.colors

    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.sunken)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tabCount != null) {
            TabCount(tabCount, tabsShown, onTabs)
            Spacer(Modifier.width(6.dp))
        }
        if (s == null) {
            Text("Filet", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            return@Row
        }
        if (s.editingPath) {
            // A typed line is a path, a page or a drive (TypedPlace). The bar stays open when it
            // names nothing, so the line can be fixed rather than typed again.
            PathField(TypedPlace.shown(s.cwd), Modifier.weight(1f)) { typed ->
                if (vm.goTyped(typed, active)) active?.startEditingPath(false)
            }
            Icon(
                FiletIcons.Close, "Cancel", tint = colors.fg3,
                modifier = Modifier.size(20.dp).clickable { active?.startEditingPath(false) }.padding(3.dp),
            )
        } else {
            // walking: a breadcrumb is a step back up the pane's own path.
            Breadcrumb(s, vm, Modifier.weight(1f)) { active?.crumbTo(it) }
            Icon(
                FiletIcons.Copy, "Copy path", tint = colors.fg3,
                // The path the bar names, which in a tree is the focused branch.
                modifier = Modifier.size(21.dp).clickable { vm.copyPathToClipboard(s.target) }.padding(4.dp),
            )
            Icon(
                FiletIcons.Rename, "Edit path", tint = colors.fg3,
                modifier = Modifier.size(21.dp).clickable { active?.startEditingPath(true) }.padding(4.dp),
            )
        }
    }
}

/**
 * The folded Merge note (archive tools mock §3): "4 parts" in the pane's own path row, before the
 * count, while inside a whole split archive. A tap puts the note back above the listing for every
 * split archive.
 *
 * In the pane's row, not the path bar: the bar is the address, and a pill wedged between the name
 * and the copy and edit icons read as part of it and cut the crumbs short. The row under it is
 * where what this folder holds is said, and each pane has its own, so it stays right with two.
 */
@Composable
internal fun PartsPill(vm: BrowserViewModel, s: PaneState) {
    val cwd = s.cwd ?: return
    if (cwd.scheme != dev.niccc2007.filet.vfs.provider.ArchiveProvider.SCHEME) return
    val folded by vm.splitNoteFolded.collectAsState()
    if (!folded) return
    val root = remember(cwd) { dev.niccc2007.filet.vfs.provider.ArchiveProvider.split(cwd).first }
    val set by androidx.compose.runtime.produceState<dev.niccc2007.filet.vfs.provider.SplitSet?>(null, root) {
        value = vm.splitSetAt(cwd)
    }
    val whole = set ?: return
    SearchPill("${whole.parts.size} parts", on = false, modifier = Modifier.padding(start = 6.dp)) {
        vm.setSplitNoteFolded(false)
    }
}

/** One clickable piece of the breadcrumb. */
private class Crumb(val label: String, val target: VPath?)

/**
 * Break a location into crumbs that go where they say they go.
 *
 * The subtle case is a **container**. Inside `apk:///storage/emulated/0/Download/x.apk!/…`
 * the segments before the `!` are not part of the archive at all - they are the local path of
 * the file the archive lives in. Building an `apk:` path out of them produces
 * `apk:///storage/emulated/0/Download`, which no provider can list, so tapping "Download"
 * did nothing and left you stuck inside the APK.
 *
 * Those outer crumbs therefore navigate with the **host** scheme, and the archive's own name
 * is a crumb that returns to its root.
 *
 * A drive somebody has renamed is one crumb under its name: everything up to and including
 * its root folds into it, so a card reads `My SD / DCIM` rather than `storage / 1234-ABCD /
 * DCIM`. [rootName] answers for renamed roots only - an unrenamed drive keeps its segments.
 */
private fun crumbsOf(
    cwd: VPath,
    nameForId: (String, String) -> String? = { _, _ -> null },
    rootName: (VPath) -> String? = { null },
): List<Crumb> {
    val crumbs = segmentCrumbs(cwd, nameForId)
    // The deepest renamed root, so a drive mounted inside another drive is named by its own.
    val at = crumbs.indexOfLast { c -> c.target?.let(rootName) != null }
    if (at < 0) return crumbs
    val root = crumbs[at].target!!
    return listOf(Crumb(rootName(root)!!, root)) + crumbs.drop(at + 1)
}

private fun segmentCrumbs(cwd: VPath, nameForId: (String, String) -> String?): List<Crumb> {
    val cut = cwd.path.indexOf('!')
    if (cut < 0) {
        val segs = cwd.segments
        return segs.mapIndexed { i, seg ->
            // On a network scheme the FIRST segment is a connection id, not a folder - the path
            // shape every net provider shares is `scheme:///<id>/<remote>`. Drawn raw it put a
            // string like `nmuknmxy0` at the head of the breadcrumb, which names nothing a person
            // has ever seen. It navigates to exactly the same place either way; only the label
            // changes.
            val label = if (i == 0) nameForId(cwd.scheme, seg) ?: seg else seg
            Crumb(label, VPath.of(cwd.scheme, "/" + segs.take(i + 1).joinToString("/")))
        }
    }

    val outer = cwd.path.substring(0, cut)
    val inner = cwd.path.substring(cut + 1).trim('/')
    val outerSegs = outer.split('/').filter { it.isNotEmpty() }
    val out = ArrayList<Crumb>(outerSegs.size + 4)

    // Everything up to and including the archive's parent folder is ordinary local storage.
    outerSegs.dropLast(1).forEachIndexed { i, seg ->
        out += Crumb(seg, VPath.of(HOST_SCHEME, "/" + outerSegs.take(i + 1).joinToString("/")))
    }
    // The archive itself: tapping it returns to the root of the container.
    outerSegs.lastOrNull()?.let { out += Crumb(it, VPath.of(cwd.scheme, "$outer!/")) }

    val innerSegs = inner.split('/').filter { it.isNotEmpty() }
    innerSegs.forEachIndexed { i, seg ->
        out += Crumb(seg, VPath.of(cwd.scheme, "$outer!/" + innerSegs.take(i + 1).joinToString("/")))
    }
    return out
}

/** Containers always sit on a real file, and a real file is `local:`. */
private const val HOST_SCHEME = "local"

/**
 * Turn whatever the user typed into a location.
 *
 * They type `/storage/emulated/0/Download`, not `local:///storage/emulated/0/Download` -
 * requiring the scheme is why the path box used to reject everything a human would write.
 * A bare absolute path keeps the pane's current scheme; `~` and `sdcard` are the two
 * shorthands worth knowing.
 */

@Composable
private fun Breadcrumb(
    s: PaneState,
    vm: BrowserViewModel,
    modifier: Modifier,
    onNavigate: (VPath) -> Unit,
) {
    val colors = Filet.colors
    val cwd = s.cwd
    if (cwd == null) {
        Text(s.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = modifier)
        return
    }
    // Read through a derived state, so the bar recomposes when a drive is renamed and not on
    // every other change to the app's state.
    val app = vm.state.collectAsState()
    val renamed by remember {
        androidx.compose.runtime.derivedStateOf(androidx.compose.runtime.structuralEqualityPolicy()) {
            app.value.volumes.filter { it.label != it.systemLabel }
                .associate { dev.niccc2007.filet.data.DriveNames.idOf(it.node.path) to it.label }
        }
    }
    // The focused branch, in a tree: the bar names where New folder and Paste will land, which
    // is what it is read for. It named the tree's root before, four levels above the branch
    // being worked in. Crumbs inside the tree move the focus rather than re-rooting it - see
    // `PaneController.crumbTo`.
    val shown = s.target ?: cwd
    val crumbs = remember(shown, renamed) {
        crumbsOf(
            shown,
            nameForId = { scheme, id -> vm.connectionName(scheme, id) },
            rootName = { renamed[dev.niccc2007.filet.data.DriveNames.idOf(it)] },
        )
    }
    val scroll = rememberScrollState()
    LaunchedEffect(shown) { scroll.scrollTo(scroll.maxValue) }
    // Deliberately NOT HScroll, and this is the exception the checker records. Rejected:
    // the scroll cue here specifically and asked for the plain version back. He is right -
    // the breadcrumb already auto-scrolls to the deepest crumb on every navigation, so a
    // chevron sits there pointing back at a path you just came from, in the densest strip
    // on the screen.
    Row(modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        Text(
            cwd.scheme,
            fontSize = 10.sp,
            color = colors.fg3,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable { onNavigate(VPath(cwd.scheme, "/")) }
                .padding(horizontal = 3.dp),
        )
        crumbs.forEachIndexed { i, crumb ->
            Text("/", color = colors.fg3, fontSize = 12.sp)
            val last = i == crumbs.lastIndex
            Text(
                text = crumb.label,
                fontSize = 12.5.sp,
                maxLines = 1,
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                color = if (last) MaterialTheme.colorScheme.onSurface else colors.fg2,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .then(
                        if (last || crumb.target == null) Modifier
                        else Modifier.clickable { onNavigate(crumb.target) }
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

// ────────────────────────────────── body ──────────────────────────────────

@Composable
private fun Body(
    vm: BrowserViewModel,
    app: AppState,
    paneA: PaneController?,
    paneB: PaneController?,
    registry: DropRegistry,
    onGhost: (Offset?) -> Unit,
) {
    val colors = Filet.colors
    val ratio by vm.prefs.splitRatio.collectAsState()
    var live by remember { mutableStateOf(ratio) }
    LaunchedEffect(ratio) { live = ratio }

    if (paneA == null) {
        EmptyNote("Loading…", Modifier.fillMaxSize())
        return
    }

    val swipeOn by vm.prefs.paneSwipe.collectAsState()
    val swipeHome by vm.prefs.swipeHome.collectAsState()
    val swipeAt = PaneSwipe.Sensitivity.of(vm.prefs.paneSwipeAt.collectAsState().value)
    // Where the swiping pane is and which tab it would land on. See TabSwipe.kt.
    val motion = rememberSwipeMotion()

    // Single pane gets the gesture too.
    //
    // It was dual-pane-only when it switched panes, which made sense then: with one pane
    // there was nothing to switch to. Switching TABS has somewhere to go in either layout,
    // and one pane is how the app is used most of the time, so withholding it there would
    // have left the gesture in the mode that needs it least.
    if (app.split == SplitMode.OFF || paneB == null) {
        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .then(tabSwipe(vm, app, swipeOn, swipeAt, splitAt = null, motion, swipeHome)),
        ) {
            SwipePanes(motion, Side.A, vm, paneA) { p, current, m ->
                PaneView(p, vm, Side.A, current, registry, if (current) onGhost else ({}), m)
            }
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Always side by side now - see SplitMode. The flag stays because the divider's
        // drag maths reads it, and a layout that hard-codes an axis is a layout that cannot
        // be given one back.
        val horizontal = true
        val totalDp = if (horizontal) maxWidth.value else maxHeight.value
        val minFrac = (MIN_PANE_DP / totalDp).coerceIn(0.05f, 0.45f)
        val f = live.coerceIn(minFrac, 1f - minFrac)
        val density = LocalDensity.current

        val dividerDrag = Modifier.pointerInput(horizontal, totalDp) {
            // One gesture loop, not two. A separate tap detector alongside the drag detector
            // races it: whichever consumes the down event first wins, so the tap fires on
            // some drags and never on others depending on composition order. Reading the
            // pointer here means the same press decides once.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val startedAt = System.currentTimeMillis()
                val origin = down.position
                var furthest = 0f
                var dragged = false
                val totalPx = with(density) { totalDp.dp.toPx() }
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUp()) break
                    val travelPx = (change.position - origin).getDistance()
                    furthest = maxOf(furthest, with(density) { travelPx.toDp().value })
                    val delta = change.positionChange()
                    val px = if (horizontal) delta.x else delta.y
                    if (px != 0f) {
                        dragged = true
                        change.consume()
                        // Work in FRACTIONS of the body, not pixels: the same maths then
                        // behaves identically at every density and in every scaled preview.
                        live = (live + px / totalPx).coerceIn(minFrac, 1f - minFrac)
                    }
                }
                val heldMs = System.currentTimeMillis() - startedAt
                if (DividerTap.isTap(heldMs, furthest)) {
                    // A tap swaps the panes. The thresholds are in DividerTap with tests:
                    // getting this wrong the other way resizes the split every time somebody
                    // meant to swap.
                    vm.swapPanes()
                } else if (dragged) {
                    vm.prefs.setSplitRatio(live)
                }
            }
        }.pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { live = 0.5f; vm.prefs.setSplitRatio(0.5f) })
        }

        val paneSwipe = tabSwipe(vm, app, swipeOn, swipeAt, splitAt = f, motion, swipeHome)

        // Bug identified here: SplitFitted was written, tested and offered in Settings, and no
        // pane was ever drawn inside it, so "Shrink to fit" was a switch connected to nothing and
        // a split pane laid a phone-width design into half a phone. Each half is now drawn at the
        // density its own width calls for. See SplitFit.
        val fitMode = vm.prefs.splitFit.collectAsState().value
            .let { id -> SplitFit.Mode.entries.firstOrNull { it.id == id } ?: SplitFit.Mode.SHRINK }
        val panesDp = totalDp - DIVIDER_DP

        // Each pane in its own clipped box, so the one being swiped slides inside its half and
        // never over the divider or the other pane.
        Row(Modifier.fillMaxSize().then(paneSwipe)) {
            Box(Modifier.weight(f).fillMaxHeight().clipToBounds()) {
                SplitFitted((panesDp * f).dp, fitMode) {
                    SwipePanes(motion, Side.A, vm, paneA) { p, current, m ->
                        PaneView(p, vm, Side.A, current && app.focused == Side.A, registry, if (current) onGhost else ({}), m)
                    }
                }
            }
            Divider(vertical = true, modifier = dividerDrag)
            Box(Modifier.weight(1f - f).fillMaxHeight().clipToBounds()) {
                SplitFitted((panesDp * (1f - f)).dp, fitMode) {
                    SwipePanes(motion, Side.B, vm, paneB) { p, current, m ->
                        PaneView(p, vm, Side.B, current && app.focused == Side.B, registry, if (current) onGhost else ({}), m)
                    }
                }
            }
        }
    }
}

/** The divider's thickness. The panes share what is left, which is what [SplitFitted] is given. */
private const val DIVIDER_DP = 6f

/** The grip is always faintly visible: a drag handle nobody can see is not a drag handle. */
@Composable
private fun Divider(vertical: Boolean, modifier: Modifier) {
    val colors = Filet.colors
    Box(
        modifier
            .then(if (vertical) Modifier.width(DIVIDER_DP.dp).fillMaxHeight() else Modifier.height(DIVIDER_DP.dp).fillMaxWidth())
            .background(colors.seam),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(if (vertical) Modifier.width(2.dp).height(26.dp) else Modifier.height(2.dp).width(26.dp))
                .clip(RoundedCornerShape(2.dp))
                .background(colors.fg3.copy(alpha = 0.32f))
        )
    }
}

// ────────────────────────────────── chrome ──────────────────────────────────

/**
 * The side bar of a wide window, with the bar at its top or foot when [bar] says so.
 *
 * Runs to the screen's edge. Bug identified here: the whole column stepped aside for a camera
 * hole, leaving a strip of bare ground the full height of the screen for a hole beside one row.
 * Now each line steps past the hole only while the hole is beside it (`clearOfHolesByLine`, fed
 * by [LocalLineHoles] here and nowhere else, so the portrait drawer's same folds never move).
 */
@Composable
private fun Rail(vm: BrowserViewModel, app: AppState, widthDp: Float, bar: BarPlace?, active: PaneController?) {
    val colors = Filet.colors
    val holes = dev.niccc2007.filet.ui.rememberHoles()

    // The portrait drawer's folds, not a second design of them. The rail used to be flat
    // sections of its own - on a phone with no history yet, three plain headings that looked
    // nothing like the drawer it is the landscape version of. See SideFolds.
    androidx.compose.runtime.CompositionLocalProvider(
        LocalSideBarWidth provides widthDp,
        dev.niccc2007.filet.ui.LocalLineHoles provides holes,
    ) {
        Column(
            Modifier
                .width(widthDp.dp)
                .fillMaxHeight()
                .background(colors.raised),
        ) {
            if (bar == BarPlace.SIDE_TOP) SideBarBar(vm, active, atTop = true)
            Column(
                Modifier
                    .weight(1f)
                    .scrollDown()
                    .padding(vertical = 8.dp),
            ) {
                // The Filet card is the last fold, inside the scroll - see SideFolds.
                SideFolds(vm, app, reduced = true) {}
            }
            if (bar == BarPlace.SIDE_FOOT) SideBarBar(vm, active, atTop = false)
        }
    }
}

@Composable
private fun BottomNav(
    vm: BrowserViewModel,
    app: AppState,
    active: PaneController?,
    /** Icons only, no captions. The form the bar takes under a selection bar. */
    compact: Boolean = false,
) {
    val colors = Filet.colors
    val jobs by vm.ledger.jobs.collectAsState()
    val items = rememberBarItems(vm)

    val row: @Composable () -> Unit = {
        for (item in items) key(item) { BarEntry(item, vm, active, jobs, compact) }
    }

    val base = Modifier
        .fillMaxWidth()
        .background(colors.raised)
        // No inset of its own: the strip after the last bar clears the navigation bar for the
        // whole stack. See BrowserScreen.
        .padding(vertical = if (compact) 1.dp else 4.dp)

    // Past six the labels stop being readable on a narrow phone, so the bar takes its natural
    // width and scrolls rather than squeezing every entry thinner. HScroll and not a bare
    // horizontalScroll: a row that scrolls with no sign that it does is the thing
    // tools/check-scrollcue.mjs exists to prevent.
    if (BottomBarConfig.scrolls(items.size)) {
        HScroll(modifier = base, contentPadding = 6.dp) { row() }
    } else {
        Row(base, horizontalArrangement = Arrangement.SpaceEvenly) { row() }
    }
}

/** The bar's entries in the order they were set, the one list every placement of the bar reads. */
@Composable
internal fun rememberBarItems(vm: BrowserViewModel): List<BarItem> {
    val stored by vm.prefs.bottomBar.collectAsState()
    return remember(stored) { BottomBarConfig.normalise(stored) }
}

/**
 * One entry of the bar, wired: its icon and name, Activity's count and ring, the tap and the hold.
 *
 * The one builder for every placement of the bar: the bottom bar, the landscape dock and the side
 * bar's bar differ only in how they lay these out. A placement that wired its own entries would be
 * the copy that drifts, an entry or its ring missing from one of them.
 */
@Composable
internal fun BarEntry(
    item: BarItem,
    vm: BrowserViewModel,
    active: PaneController?,
    jobs: List<dev.niccc2007.filet.jobs.Job>,
    compact: Boolean,
    dock: Boolean = false,
) {
    val activity = item == BarItem.ACTIVITY
    val badge = if (activity) jobs.count { it.running } else 0
    val ring = if (activity) dev.niccc2007.filet.jobs.JobRate.overall(jobs) else null
    NavItem(barIcon(item), item.label, badge, compact, ring, onLongClick = pinFromBar(item, vm), dock = dock) {
        runBarItem(item, vm, active)
    }
}

/**
 * What each bar entry does.
 *
 * A tab opens through [BrowserViewModel.openTab], the one place every tab is opened from, so the
 * bar, a home-screen shortcut and the hold menu cannot open one tab three ways. An entry that is
 * neither a tab nor one of the actions below would be a button that does nothing, which is rule
 * R1; `TabTargetsTest` fails on one, since the `else` keeps the compiler from saying so.
 */
private fun runBarItem(item: BarItem, vm: BrowserViewModel, active: PaneController?) {
    item.tab?.let { vm.openTab(it, active); return }
    when (item) {
        // R1: offering search on a pane where it can do nothing is a dead control.
        BarItem.SEARCH -> active?.let { if (searchOffered(it.state.value.kind)) it.openSearch(true) }
        BarItem.SPLIT -> vm.cycleSplit()
        BarItem.NEW_TAB -> vm.addTab()
        BarItem.CLOSE_TABS -> vm.closeAllTabs()
        else -> Unit
    }
}

/**
 * What holding a bar entry does: a tab, or Search, is offered for the home screen through the
 * naming sheet, which is where it can still be cancelled. Split, New tab and Close all tabs act
 * on the tabs open now, so as a home-screen icon they would have nothing to act on.
 */
private fun pinFromBar(item: BarItem, vm: BrowserViewModel): (() -> Unit)? = when {
    item.tab != null -> ({ vm.askToPin(item.tab) })
    item == BarItem.SEARCH -> ({ vm.askToPin(dev.niccc2007.filet.shortcuts.AppAction.SEARCH) })
    else -> null
}

/**
 * One entry on the bottom bar. Internal so the bar picker in Settings draws the real thing rather
 * than a likeness of it.
 */
@Composable
internal fun NavItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    badge: Int = 0,
    /**
     * Drop the caption and tighten the box. The label becomes the icon's
     * `contentDescription` rather than disappearing, so the entry is still named to a screen
     * reader - the caption is what gets dropped, not the name.
     */
    compact: Boolean = false,
    /**
     * How far the running work has got, drawn as a ring round the icon: 0..1, a negative number
     * for work that cannot say, null for nothing running. See `JobRate.overall`.
     */
    ring: Float? = null,
    /** A hold: offers the entry as a home-screen icon. Null for an entry that has none. */
    onLongClick: (() -> Unit)? = null,
    /** Handling inside the entry, after its tap: the bar picker's hold-and-drag. */
    gesture: Modifier = Modifier,
    /**
     * The dock's form (FILET-STANDARD §6): a cell [DOCK_WIDTH] by [DOCK_SLOT], the label fitted
     * to it by [LabelFit] rather than cut.
     */
    dock: Boolean = false,
    /** Null where a tap does nothing, as in the bar picker's preview, so there is no ripple to promise it does. */
    onClick: (() -> Unit)?,
) {
    val colors = Filet.colors
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    // Turns only while there is work that cannot say how far it has got.
    val spin = if (ring != null && ring < 0f) {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "ring").animateFloat(
            0f, 360f,
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1_100, easing = androidx.compose.animation.core.LinearEasing)),
            label = "ring",
        ).value
    } else {
        0f
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            // A fixed slot, so the dock knows which slot a camera hole is beside without measuring.
            .then(if (dock) Modifier.size(DOCK_WIDTH, DOCK_SLOT) else Modifier)
            .clip(RoundedCornerShape(9.dp))
            .then(
                if (onClick == null) Modifier
                else Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick?.let { hold ->
                        {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            hold()
                        }
                    },
                )
            )
            .then(gesture)
            .padding(
                horizontal = if (dock) DOCK_SIDE else 14.dp,
                vertical = when {
                    compact -> 7.dp
                    dock -> 2.dp
                    else -> 4.dp
                },
            ),
    ) {
        Box {
            Icon(
                icon,
                if (compact) label else null,
                tint = colors.fg2,
                modifier = Modifier
                    .size(19.dp)
                    // Behind the icon and outside its bounds, inside the item's padding, so a
                    // job starting never changes the bar's height.
                    .drawBehind {
                        val r = ring ?: return@drawBehind
                        val stroke = 2.dp.toPx()
                        val radius = size.minDimension / 2f + 2.5.dp.toPx()
                        val topLeft = androidx.compose.ui.geometry.Offset(center.x - radius, center.y - radius)
                        val arc = androidx.compose.ui.geometry.Size(radius * 2, radius * 2)
                        val style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        drawArc(colors.lineSoft, 0f, 360f, false, topLeft, arc, style = style)
                        if (r < 0f) drawArc(colors.accent, spin - 90f, 90f, false, topLeft, arc, style = style)
                        else drawArc(colors.accent, -90f, 360f * r, false, topLeft, arc, style = style)
                    },
            )
            if (badge > 0) {
                // The number, not a dot: "two things running" and "one" are different answers
                // to whether the phone can be put down.
                Text(
                    badge.toString(),
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 7.dp, y = (-5).dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.accent)
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp),
                )
            }
        }
        when {
            compact -> Unit
            dock -> DockLabel(label)
            else -> Text(label, fontSize = 9.5.sp, color = colors.fg3)
        }
    }
}

/** The dock's width, each entry's least height, and the room either side of an entry's label. */
internal val DOCK_WIDTH = 56.dp
internal val DOCK_SLOT = 41.dp
private val DOCK_SIDE = 3.dp

/**
 * An entry's name in the dock's narrow cell: whole at 9.5 sp where it fits, smaller or on two
 * lines where it does not, never cut inside a word. The pill's rule ([LabelFit]), not a second one.
 */
@Composable
private fun DockLabel(label: String) {
    dev.niccc2007.filet.ui.FitLabel(
        label,
        color = Filet.colors.fg3,
        modifier = Modifier.width(DOCK_WIDTH - DOCK_SIDE * 2),
    )
}

/**
 * What you can do with the current selection.
 *
 * Two renderings of one list (`SelectionActions.kt`), chosen in Settings. The default is the
 * menu, the bar had to scroll to hold eleven actions, and an action that is
 * off the edge of a bar nobody knows scrolls does not exist. A menu is bounded by the screen
 * instead of by the width of a row, so it always fits and every action is readable at once.
 */
@Composable
private fun SelectionBar(
    vm: BrowserViewModel,
    count: Int,
    total: Int,
    readOnly: String?,
    modifier: Modifier,
    onHeight: (Int) -> Unit,
) {
    val colors = Filet.colors
    // With Action buttons off nothing is on the bar, so More holds every action: the same split
    // over the same list, never a second path round it (SelectionBarConfig.split's partition).
    val buttons by vm.prefs.pillButtons.collectAsState()
    val chosen = if (buttons) SelectionBarConfig.normalise(vm.prefs.selectionBar.collectAsState().value) else emptyList()
    // In Disk map the pill carries Add to basket too (E4): a filter over the one list, its place
    // after the buttons chosen in Settings.
    // A pane keeps the map on over Home and the pages, where there is no basket to add to.
    val inDiskMap = vm.focusedPane()?.state?.value?.let { it.diskMap && it.kind == PaneKind.FOLDER } == true
    val onBar = if (buttons && inDiskMap && BASKET_ID !in chosen) chosen + BASKET_ID else chosen
    var moreOpen by remember { mutableStateOf(false) }
    // A bar button with rows of its own (Share) opens them as a dialogue: a bar at the bottom of
    // the screen has no menu to sit beside.
    var choice by remember { mutableStateOf<SelectionAction?>(null) }
    var newInsideRow: SelectionAction? = null
    // Where the pill is on the screen: More's card opens just above it, wherever the bars under
    // it have put it.
    var pillOnScreen by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // Music ›'s beat-map gate and the gallery rows read the disk, so they are worked out as the
    // selection changes rather than as a menu opens. See BrowserViewModel.noteSelectionGates.
    val selected = vm.focusedPane()?.selectedNodes().orEmpty()
    LaunchedEffect(selected.map { it.path }) { vm.noteSelectionGates(selected) }
    // What the selection weighs, for the strip: files by their size, folders by what the folder
    // sizes already know, never by a walk started from here. See SelectionWeight.
    val context = androidx.compose.ui.platform.LocalContext.current
    var weight by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(selected.map { it.path }) {
        weight = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val engine = dev.niccc2007.filet.FiletApp.graphOf(context).sizes.engine
            val folders = selected.filter { it.isDir }.map { engine.total(it.path) }
            SelectionWeight.label(SelectionWeight.of(selected.filter { !it.isDir }.map { it.size }, folders))
        }
    }
    // The one list, built where the hold menu builds it too (paneSelectionActions).
    val actions = paneSelectionActions(vm, { vm.focusedPane() }, selected, count, readOnly).let { all ->
        // New inside › stands in the strip beside All and Invert, not among the bar's buttons.
        newInsideRow = all.firstOrNull { it.id == NewInside.ROW_ID }
        all.filterNot { it.id == NewInside.ROW_ID }
    }

    // A pill as wide as its actions, not a band across the screen: it floats, so it can be.
    Column(
        modifier
            .widthIn(max = PILL_MAX_WIDTH)
            .onGloballyPositioned { c ->
                onHeight(c.size.height)
                val at = c.positionOnScreen()
                pillOnScreen = androidx.compose.ui.geometry.Rect(
                    at.x, at.y, at.x + c.size.width, at.y + c.size.height,
                )
            }
            .shadow(6.dp, PillShape)
            .clip(PillShape)
            .background(colors.raised)
            .border(1.dp, colors.lineSoft, PillShape),
    ) {
        if (!buttons) {
            SlimPillRow(
                count = count,
                weight = weight,
                canAll = count < total,
                onAll = { vm.focusedPane()?.selectAll() },
                onInvert = { vm.focusedPane()?.invertSelection() },
                onMore = { moreOpen = true },
                onClear = { vm.focusedPane()?.clearSelection() },
            )
        } else {
        SelectionStrip(
            weight = weight,
            canAll = count < total,
            onAll = { vm.focusedPane()?.selectAll() },
            onInvert = { vm.focusedPane()?.invertSelection() },
            onNewInside = newInsideRow?.let { row -> { choice = row } },
        )
        // Everything not on the bar, behind one button. The bar cannot hold fifteen actions and
        // a menu puts the four anybody uses two taps away, so the split is the answer and WHICH
        // four is the setting. Taken out here because the trailing group needs it too: More is
        // drawn only when there is something behind it.
        val (barActions, more) = SelectionBarConfig.split(actions, onBar)
        // There was a "Use these" here while a pick was live, and it had to go.
        //
        // Bug identified here: it confirmed the PICK while standing in the bar that counts
        // the SELECTION, and those are two different sets now that a pick can be answered
        // from a surface with no selection. So a long press during a pick put "Use these"
        // above three highlighted rows, and pressing it answered "choose a file first" -
        // about the three files it was sitting on top of.
        //
        // One confirm, on the card, which is on screen for the whole of the pick and
        // follows the pane being looked at. See `PickDock`.
        // Three groups, in the order Android's contextual bars use everywhere: the way out and
        // the count at the start, what can be done in the middle, and More at the very edge of
        // the screen, which is where a thumb goes looking for an overflow.
        //
        // Bug identified here: More sat INSIDE the bar, between "All" and the cross, so the
        // three dots were in the one place nobody looks for them, and the cross at the edge was
        // where More should have been. Clear and More used to be pinned together on the right
        // because both had to stay reachable; they still are, one at each end.
        //
        // Decision: the count is the number alone, never "12 selected". The highlighted rows and
        // the bar being there at all already say that something is selected, so the word only
        // added width - and it was most of what pushed the actions into scrolling.
        Row(
            Modifier.padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The pill's own segment: how many, and the way out, then a rule before the actions.
            Text(
                count.toString(),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .padding(start = 10.dp)
                    // Read out as what it means, not as a bare number.
                    .semantics { contentDescription = "$count selected" },
            )
            BarGlyph(FiletIcons.Close, "Clear selection") { vm.focusedPane()?.clearSelection() }
            FootDivider()
            /**
             * Up to five actions squeeze into equal cells and past five they SCROLL (see
             * [PillFit]). They used to be inflexible children of a `fillMaxWidth` Row, and that
             * was the whole of the first fault.
             *
             * A Row with no room left does not stop laying out - it squeezes whatever cannot
             * flex. The buttons shrank, then `More` was handed a box narrower than the word,
             * and a `Text` with no line limit in a box that narrow breaks INSIDE the word:
             * "Mor" on one line and "e" on the next. `Clear` was pushed off the edge entirely.
             * Seen on a 320dp screen; it is a function of how many actions are on the bar, so
             * a wider phone with more of them reaches the same place.
             *
             * `HScroll` is the house component for sliding and carries the edge cue that
             * `check-scrollcue.mjs` requires, so the row says there is more of it. It takes
             * what the two ends leave, and the ends are never squeezed: they hold the way out.
             * Select all is not here any more: it changes the selection rather than acting on
             * it, so it is in the strip above, with Invert.
             */
            // Not filled: with few actions the pill closes up around them, and only past the
            // width it is allowed does the row take what is left.
            Box(Modifier.weight(1f, fill = false)) {
                PillButtons(barActions.map { it.label }) { i, cell, fit ->
                    val action = barActions[i]
                    FootButton(
                        action.icon,
                        action.label,
                        if (action.danger) colors.bad else colors.fg2,
                        blocked = action.blocked,
                        onBlocked = vm::toast,
                        cell = cell,
                        fit = fit,
                        onClick = when {
                            action.children.isEmpty() -> action.run
                            else -> action.opens ?: { choice = action }
                        },
                    )
                }
            }
            // Drawn only when there is something behind it.
            if (more.isNotEmpty()) {
                BarGlyph(FiletIcons.More, "More actions") { moreOpen = true }
            }
        }
        }
    }

    choice?.let { a ->
        ActionChoiceDialog(a, vm::toast) { choice = null }
    }

    if (moreOpen) {
        val (_, more) = SelectionBarConfig.split(actions, onBar)
        // The hold menu's header, as the hold menu words it: the one file, or how many.
        val one = selected.singleOrNull()
        SelectionMoreMenu(
            title = one?.name ?: "$count items",
            subtitle = one?.path?.path?.substringBeforeLast('/') ?: "",
            meta = when {
                one == null -> "$count selected" + (weight?.let { " · $it" } ?: "")
                one.isDir -> "Folder"
                else -> humanSize(one.size)
            },
            thumb = one,
            actions = more,
            pill = pillOnScreen,
            onBlocked = vm::toast,
            onDismiss = { moreOpen = false },
        )
    }
}

/** The selection pill's corners. */
internal val PILL_CORNER = 18.dp
internal val PillShape = RoundedCornerShape(PILL_CORNER)

/** Between the pill and the edges around it, and between it and the last row above it. */
internal val PILL_GAP = 8.dp

/** Wide enough for a tablet's row of actions, not so wide it reads as a band again. */
internal val PILL_MAX_WIDTH = 640.dp

/**
 * The room the selection pill takes over the foot of the lists, for their bottom padding: its
 * height and the gaps round it while it is up, nothing otherwise. Folded by `PaneView` into the
 * inset the pick card already gives every list, so no list pads for the pill on its own.
 */
val LocalSelectionInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** What the selection pill covers of the lists' foot: its height and the gap under it. See `LocalCoverInset`. */
val LocalSelectionCover = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** A glyph button at either end of the selection bar: Clear at the start, More at the edge. */
@Composable
internal fun BarGlyph(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Icon(
        icon,
        label,
        tint = Filet.colors.fg2,
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(9.dp),
    )
}

@Composable
internal fun FootDivider() {
    Box(
        Modifier
            .padding(horizontal = 5.dp)
            .width(1.dp)
            .height(26.dp)
            .background(Filet.colors.seam)
    )
}

/** The overflow cue: more that way. */
@Composable
private fun BoxScope.EdgeFade(ground: Color, side: Alignment) {
    // `matchParentSize` rather than `fillMaxHeight`, for the reason written out at the tab
    // strip: an overlay that fills the height can decide the parent's height instead of
    // following it, and the failure only shows once the row overflows.
    val stops = if (side == Alignment.CenterStart) {
        arrayOf(0f to ground, 0.07f to Color.Transparent, 1f to Color.Transparent)
    } else {
        arrayOf(0f to Color.Transparent, 0.93f to Color.Transparent, 1f to ground)
    }
    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(*stops)))
}

/**
 * @param blocked why this button cannot do its job right now, or null when it can.
 *
 * A blocked button is greyed **and still tappable**: it answers instead of acting. On a
 * desktop the answer would be a tooltip, but a phone has no hover, so a plain disabled
 * control leaves the user pressing a dead icon and guessing - which is exactly the failure
 * this is here to remove.
 */
@Composable
internal fun FootButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = Filet.colors.fg2,
    blocked: String? = null,
    onBlocked: (String) -> Unit = {},
    /** The width of a squeezed cell, or null for the button's own width. See [PillButtons]. */
    cell: androidx.compose.ui.unit.Dp? = null,
    /** How the name fits that cell. */
    fit: LabelFit.Fit? = null,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    val enabled = blocked == null
    val shown = if (enabled) tint else colors.fg3.copy(alpha = 0.38f)
    // The caption goes back UNDER the icon, on a chip.
    //
    // Three shapes have been through here and the arithmetic is the whole argument. The
    // original was a 30dp circle over a 9.5sp caption at about 56dp, and it was too thick -
    // but only because a full-height nav bar sat underneath it, two bands over the list at
    // the moment you most want to see the list. Replacing it with a side-by-side pill got
    // the bar to 39dp and lost the captions, which were the part worth keeping.
    //
    // So: the stack returns, the circle does not. A bare 19dp glyph with the chip's rounding
    // doing the work the circle used to do, 10sp of caption, and tighter padding, which
    // measures 49dp against the mock - 7dp over the pill, 7dp under the original, and with
    // the nav bar now stepping aside the total chrome is still well down on the complaint.
    //
    // Squeezed, every cell is one width and as tall as the tallest, so a name on two lines does
    // not leave one button standing taller than the rest.
    val size = if (cell != null) {
        Modifier.width(cell).fillMaxHeight().padding(start = SQUEEZED_SIDE, end = SQUEEZED_SIDE, top = 5.dp, bottom = 4.dp)
    } else {
        Modifier.widthIn(min = FOOT_BUTTON_MIN).padding(start = FOOT_BUTTON_SIDE, end = FOOT_BUTTON_SIDE, top = 5.dp, bottom = 4.dp)
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (enabled) colors.high else Color.Transparent)
            .clickable { if (enabled) onClick() else onBlocked(blocked!!) }
            .then(size),
    ) {
        Icon(icon, label, tint = shown, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(2.dp))
        val lines = fit?.lines ?: listOf(label)
        val sp = fit?.sp ?: LabelFit.BASE
        Text(
            lines.joinToString("\n"),
            fontSize = sp.sp,
            lineHeight = (sp + 1.5f).sp,
            color = if (enabled) colors.fg3 else shown,
            maxLines = lines.size,
            softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun DragGhost(vm: BrowserViewModel, pos: Offset) {
    val app by vm.state.collectAsState()
    val drag = app.drag ?: return
    val colors = Filet.colors
    val density = LocalDensity.current
    val plan = drag.drop
    val refused = plan?.refusal != null
    val edge = when {
        refused -> colors.bad
        plan != null -> colors.accent
        else -> colors.lineSoft
    }
    Column(
        Modifier
            .offset { IntOffset(pos.x.roundToInt() - 40, pos.y.roundToInt() - 110) }
            .clip(RoundedCornerShape(8.dp))
            .background(colors.high.copy(alpha = 0.94f))
            .border(1.dp, edge, RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            if (drag.items.size == 1) drag.items[0].name else "${drag.items.size} items",
            fontSize = 11.sp,
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // What releasing here would do, said BEFORE the release. A ghost that only carries a
        // filename tells you what you picked up, which you already know.
        Text(
            plan?.label ?: "Drop on a folder or the other pane",
            fontSize = 9.5.sp,
            maxLines = 1,
            color = if (refused) colors.bad else if (plan != null) colors.accent else colors.fg3,
        )
    }
}

/**
 * Filet's short message, drawn by the activity over everything, the viewers included.
 *
 * Bug identified here: it was drawn inside the browser, and an open viewer is drawn over the
 * browser, so a message raised while one was open (Sign, Rebuild and Install on the APK screen, a
 * PDF's password, the Locker) was hidden and the press looked as if it had done nothing.
 */
@Composable
fun BrowserToast(vm: BrowserViewModel) {
    val app by vm.state.collectAsState()
    app.toast?.let { msg -> Toast(msg) { vm.consumeToast() } }
}

@Composable
private fun Toast(message: String, onDone: () -> Unit) {
    LaunchedEffect(message) {
        kotlinx.coroutines.delay(1900)
        onDone()
    }
    val colors = Filet.colors
    // Measured from above the navigation bar: from the screen's edge, 70dp put a message over the
    // bottom bar whenever three-key navigation made that bar taller.
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 70.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            message,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier
                .swipeAway(SwipeEdge.EITHER, onDone)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.inverseSurface)
                .padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

/**
 * The path bar's text field: the platform's own, not Compose's.
 *
 * Bug identified here: Compose's field does not scroll when its cursor handle is dragged to either
 * edge, so a long path had to be dragged along by hand, a little at a time. The platform's field
 * follows the handle past the edge, as every browser's address bar does. Styled as the bar was:
 * monospace 12 sp, the app's text colour, the accent on the cursor, handles and selection.
 */
@Composable
private fun PathField(initial: String, modifier: Modifier, onGo: (String) -> Unit) {
    val colors = Filet.colors
    val text = MaterialTheme.colorScheme.onSurface.toArgb()
    val accent = colors.accent.toArgb()
    val go = androidx.compose.runtime.rememberUpdatedState(onGo)
    val holder = remember { arrayOfNulls<android.widget.EditText>(1) }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.widget.EditText(ctx).apply {
                background = null
                setPadding(0, 0, 0, 0)
                isSingleLine = true
                setHorizontallyScrolling(true)
                typeface = android.graphics.Typeface.MONOSPACE
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(text)
                highlightColor = (accent and 0x00FFFFFF) or 0x55000000
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_VARIATION_URI or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO or
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    textCursorDrawable?.mutate()?.setTint(accent)
                    textSelectHandle?.mutate()?.let { it.setTint(accent); setTextSelectHandle(it) }
                    textSelectHandleLeft?.mutate()?.let { it.setTint(accent); setTextSelectHandleLeft(it) }
                    textSelectHandleRight?.mutate()?.let { it.setTint(accent); setTextSelectHandleRight(it) }
                }
                setText(initial)
                setSelection(initial.length)
                // Every action a keyboard might send, not only Go: several send Done or Enter whatever was asked.
                setOnEditorActionListener { v, _, _ -> go.value(v.text.toString()); true }
                holder[0] = this
            }
        },
        modifier = modifier,
    )
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val field = holder[0] ?: return@LaunchedEffect
        field.requestFocus()
        val ime = field.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        field.post { ime.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
    }
}
