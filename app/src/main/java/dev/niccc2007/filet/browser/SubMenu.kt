package dev.niccc2007.filet.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import kotlin.math.roundToInt
import dev.niccc2007.filet.ui.downCue

/**
 * Submenus that open beside the menu they came from, the way a context submenu does on Windows.
 *
 * A row with [SelectionAction.children] opens one. It sits beside its menu, level with the row,
 * overlapping the menu's edge a little so the two read as one: right of the menu where there is
 * room, left where there is not, and over the panels behind it when there is room on neither
 * side, never off the screen at any depth (see [MenuPlace.land]). It moves up rather than run off
 * the bottom, and scrolls when it is taller than the screen. A row inside a submenu can open
 * another by the same rules.
 *
 * Closing: the submenu's own back row, Back (newest first, then the menu), or the row that opened
 * it. A tap outside every menu closes them all.
 *
 * The hold menu draws everything in one full-window layer, so every menu and every row is measured
 * in the same coordinates and placing one beside another is arithmetic rather than a guess about
 * where another window ended up. A menu that is a popup of its own - a viewer's ⋮ - measures in
 * screen coordinates instead ([onScreen]) and opens each submenu as a popup beside it; see
 * [SideMenuCards].
 *
 * @param onScreen bounds are the screen's rather than the layer's.
 */
@Stable
internal class SubMenus(val onScreen: Boolean = false) {
    /** One open submenu: what opened it, and that row's bounds in the layer. */
    class Level(val action: SelectionAction, val row: Rect)

    /** `levels[i]` was opened from a row of panel `i`; panel 0 is the menu itself. */
    val levels = mutableStateListOf<Level>()

    /** Where each panel is in the layer, by panel number. */
    val panels = mutableStateMapOf<Int, Rect>()

    /** A row's or a panel's bounds, in whichever coordinates these menus are placed in. */
    fun measure(c: LayoutCoordinates): Rect =
        if (onScreen) Rect(c.positionOnScreen(), c.size.toSize()) else c.boundsInRoot()

    fun isOpen(level: Int, id: String): Boolean = levels.getOrNull(level)?.action?.id == id

    /**
     * Open [action]'s submenu from panel [level], or close it if it is the one open there.
     *
     * A submenu that a touch outside it has just closed is not opened again by the same tap. A
     * popup submenu closes when a finger goes down anywhere else, which includes the row that
     * opened it, and that row's tap lands a moment later: without this, tapping the row to close
     * its submenu would close it and open it again.
     */
    fun toggle(level: Int, action: SelectionAction, row: Rect, now: Long = System.nanoTime() / 1_000_000L) {
        val was = isOpen(level, action.id)
        // you just closed that. i saw you
        if (!was && action.id == shutId && now - shutAt < REOPEN_GUARD_MS) {
            shutId = null
            return
        }
        close(level)
        if (!was) levels.add(Level(action, row))
    }

    private var shutId: String? = null
    private var shutAt = 0L

    /** A touch landed outside the submenu opened from panel [level]: close it and those above it. */
    fun shutFromOutside(level: Int, now: Long = System.nanoTime() / 1_000_000L) {
        shutId = levels.getOrNull(level)?.action?.id ?: return
        shutAt = now
        close(level)
    }

    /** Close every submenu opened from panel [level] or above it. */
    /**
     * The open card at [level] drawn again from [action] when its rows changed - a choice's tick
     * moved - so a pick that keeps the menu open shows the new choice. Only the same row (by id),
     * and only when an id, a label or a tick differs, so a parent recomposing does not loop.
     */
    fun refresh(level: Int, action: SelectionAction) {
        val at = levels.getOrNull(level) ?: return
        if (at.action.id != action.id || at.action === action) return
        fun rows(a: SelectionAction) = a.children.map { Triple(it.id, it.label, it.checked) }
        if (rows(at.action) != rows(action)) levels[level] = Level(action, at.row)
    }

    fun close(level: Int) {
        // close them all from the end
        while (levels.size > level) levels.removeAt(levels.lastIndex)
        panels.keys.filter { it > level }.forEach { panels.remove(it) }
    }

    /** Close the newest submenu; false when there is none, so Back closes the menu instead. */
    fun back(): Boolean {
        if (levels.isEmpty()) return false
        close(levels.lastIndex)
        return true
    }
}

/** How long after a touch outside closed a submenu its own row's tap is taken as that touch. */
private const val REOPEN_GUARD_MS = 500L

@Composable
internal fun rememberSubMenus(): SubMenus = remember { SubMenus() }

/**
 * Submenus for a menu that is a popup of its own: a viewer's ⋮, drawn by `PopMenu` or
 * `PanelPopover`. The menu provides one through [LocalSideMenu]; a row inside it with children
 * calls [open], and the card opens beside the menu by the hold menu's rules ([MenuPlace.land]),
 * drawn by the hold menu's own [SubMenuPanel].
 *
 * Why not inside the menu: the plan for the viewers' This file › is a card BESIDE the menu, the
 * same one the hold menu opens, so every level stays on screen whatever the menu's height. A row
 * that unfolded under itself made the menu longer, which is the fault being fixed.
 */
@Stable
internal class SideMenuHost {
    val subs = SubMenus(onScreen = true)

    /** Says why a dim row cannot run: the toast of whichever screen opened the card. */
    var onBlocked: (String) -> Unit = {}
        private set

    /** From a row of the menu itself: open [action]'s card beside the menu, or close it. */
    fun open(action: SelectionAction, row: Rect, onBlocked: (String) -> Unit) {
        this.onBlocked = onBlocked
        subs.toggle(0, action, row)
    }
}

/** The submenu host of the popup menu this is drawn in, or null outside one. */
internal val LocalSideMenu = staticCompositionLocalOf<SideMenuHost?> { null }

/** Records the menu's own card as the panel its submenus open beside. */
internal fun Modifier.sideMenuParent(host: SideMenuHost): Modifier =
    onGloballyPositioned { host.subs.panels[0] = host.subs.measure(it) }

/**
 * [host]'s open submenus, each a popup beside the panel it came from.
 *
 * Called inside the menu's own popup, so each card is a popup nested in it and Compose places it
 * in screen coordinates - which is what [SubMenus.onScreen] measures in, so the arithmetic is
 * [MenuPlace.land]'s, unchanged, against the part of the screen the system bars leave.
 *
 * Not focusable, which is what makes it behave like the hold menu's: a touch on the menu below
 * reaches the menu (and closes the card, being outside it), a touch outside everything reaches the
 * menu's own popup and closes the lot, and Back stays with the menu.
 *
 * @param onDone a row ran: close the whole menu.
 */
@Composable
internal fun SideMenuCards(host: SideMenuHost, onDone: () -> Unit) {
    val subs = host.subs
    if (subs.levels.isEmpty()) return
    val view = LocalView.current
    val density = LocalDensity.current
    val margin = with(density) { MENU_MARGIN.roundToPx() }
    val overlap = with(density) { OVERLAP.roundToPx() }
    val frame = android.graphics.Rect().also(view::getWindowVisibleDisplayFrame)
    val room = MenuRoom(frame.left + margin, frame.top + margin, frame.right - margin, frame.bottom - margin)
    val tallest = with(density) { room.height.coerceAtLeast(0).toDp() }
    subs.levels.toList().forEachIndexed { i, level ->
        key(i, level.action.id) {
            val place = remember(i, room, overlap) {
                object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset {
                        // Read here, not captured: both arrive after the card is first measured,
                        // and reading them is what places it again when they do.
                        val open = subs.levels.getOrNull(i) ?: return IntOffset.Zero
                        val parent = subs.panels[i] ?: open.row
                        return MenuPlace.land(
                            parent = IntRect(
                                parent.left.roundToInt(), parent.top.roundToInt(),
                                parent.right.roundToInt(), parent.bottom.roundToInt(),
                            ),
                            rowTop = open.row.top.roundToInt(),
                            size = popupContentSize,
                            room = room,
                            overlap = overlap,
                        ).topLeft
                    }
                }
            }
            Popup(
                popupPositionProvider = place,
                onDismissRequest = { subs.shutFromOutside(i) },
                properties = PopupProperties(focusable = false),
            ) {
                SubMenuPanel(
                    panel = i + 1,
                    action = level.action,
                    subs = subs,
                    onBlocked = host.onBlocked,
                    onDone = onDone,
                    modifier = Modifier
                        .heightIn(max = tallest)
                        .onGloballyPositioned { subs.panels[i + 1] = subs.measure(it) },
                )
            }
        }
    }
}

/** The part of the layer a menu may use: the screen less the system bars and a margin. */
internal data class MenuRoom(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** Where menus go. Pure, so the edge rules are tested without a screen. */
internal object MenuPlace {

    /** A menu opened at a press: at the finger, pushed in from any edge it would cross. */
    fun atPress(x: Int, y: Int, width: Int, height: Int, room: MenuRoom): IntOffset = IntOffset(
        x.coerceIn(room.left, maxOf(room.left, room.right - width)),
        y.coerceIn(room.top, maxOf(room.top, room.bottom - height)),
    )

    /**
     * A menu opened from a control at the foot of the screen, the selection pill's More: its
     * right edge on the control's, its bottom [gap] above the control's top, pushed in from any
     * edge it would cross. Over the control rather than on it, so the control stays readable.
     */
    fun over(anchorTop: Int, anchorRight: Int, width: Int, height: Int, room: MenuRoom, gap: Int): IntOffset = IntOffset(
        (anchorRight - width).coerceIn(room.left, maxOf(room.left, room.right - width)),
        (minOf(anchorTop - gap, room.bottom) - height).coerceAtLeast(room.top),
    )

    /** How tall a menu opened by [over] may be: from the room's top to just above the control. */
    fun roomOver(anchorTop: Int, gap: Int, room: MenuRoom): Int =
        (minOf(anchorTop - gap, room.bottom) - room.top).coerceAtLeast(0)

    /**
     * The rect a submenu lands in: from its parent panel, the top of the row that opened it, its
     * own size and the room. Never off the screen, at any depth.
     *
     * Beside the parent when it fits, right first and then left, reaching over the parent's edge
     * by [overlap]. With room on neither side, as on a phone, it covers part of the panels behind
     * it, from whichever screen edge leaves more of its parent showing. So a third level lands
     * across from the second rather than on top of it, and every level keeps a strip in view.
     * Level with its row, moved up rather than past the bottom, and never taller or wider than
     * the room: past that it scrolls.
     */
    fun land(parent: IntRect, rowTop: Int, size: IntSize, room: MenuRoom, overlap: Int): IntRect {
        val w = minOf(size.width, room.width)
        val h = minOf(size.height, room.height)
        val right = parent.right - overlap
        val left = parent.left - w + overlap
        val x = when {
            right + w <= room.right -> right
            left >= room.left -> left
            else -> {
                val atRight = room.right - w
                // What of the parent stays in view either way: its strip left of a submenu at the
                // right edge, or right of one at the left edge.
                val showsIfRight = atRight - parent.left
                val showsIfLeft = parent.right - (room.left + w)
                if (showsIfLeft > showsIfRight) room.left else atRight
            }
        }
        val y = rowTop.coerceAtMost(room.bottom - h).coerceAtLeast(room.top)
        return IntRect(x, y, x + w, y + h)
    }
}

/** How far a submenu reaches over the edge of the menu it came from. */
private val OVERLAP = 4.dp

/** Between any menu and the edge of the room. */
private val MENU_MARGIN = 8.dp

/** [MenuRoom] for a layer of [width] by [height] pixels drawn under the system bars. */
@Composable
internal fun menuRoom(width: Int, height: Int): MenuRoom {
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val bars = WindowInsets.safeDrawing
    val m = with(density) { MENU_MARGIN.roundToPx() }
    return MenuRoom(
        left = bars.getLeft(density, dir) + m,
        top = bars.getTop(density) + m,
        right = width - bars.getRight(density, dir) - m,
        bottom = height - bars.getBottom(density) - m,
    )
}

/** Taps on a panel's own background stop there instead of reaching the layer, which closes all. */
@Composable
internal fun Modifier.keepTaps(): Modifier = clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = null,
    onClick = {},
)

/**
 * A full-window layer for a menu opened at a press, with its submenus.
 *
 * A dialogue window rather than a popup, because a popup is sized to its content and a submenu
 * has to be able to sit anywhere on the screen. Nothing is dimmed: it is still a menu.
 */
@Composable
internal fun MenuLayer(
    subs: SubMenus,
    onDismiss: () -> Unit,
    onBlocked: (String) -> Unit,
    content: @Composable BoxScope.(room: MenuRoom, onScreen: IntOffset) -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!subs.back()) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        // Where this window starts on the screen, so a press measured in the app's window lands
        // in the same place here. Usually the corner of the screen, but not where a window has
        // been kept clear of a cutout or the app shares the screen.
        var onScreen by remember { mutableStateOf(IntOffset.Zero) }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned {
                    val at = IntArray(2).also(view::getLocationOnScreen)
                    onScreen = IntOffset(at[0], at[1])
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            val room = menuRoom(constraints.maxWidth, constraints.maxHeight)
            content(room, onScreen)
            SubMenuStack(subs, onBlocked, onDismiss)
        }
    }
}

/** Place the menu over a control at the foot of the screen. See [MenuPlace.over]. */
internal fun Modifier.overAnchor(top: Int, right: Int, gap: Int, room: MenuRoom): Modifier = layout { m, c ->
    val p = m.measure(
        Constraints(maxWidth = room.width.coerceAtLeast(0), maxHeight = MenuPlace.roomOver(top, gap, room)),
    )
    layout(c.maxWidth, c.maxHeight) { p.place(MenuPlace.over(top, right, p.width, p.height, room, gap)) }
}

/** Place the menu at a press inside [room], the press in this layer's own coordinates. */
internal fun Modifier.atPress(x: Int, y: Int, room: MenuRoom): Modifier = layout { m, c ->
    val p = m.measure(Constraints(maxWidth = room.width.coerceAtLeast(0), maxHeight = room.height.coerceAtLeast(0)))
    layout(c.maxWidth, c.maxHeight) { p.place(MenuPlace.atPress(x, y, p.width, p.height, room)) }
}

/**
 * Every open submenu, each beside the panel it came from. Goes last in a full-window box at the
 * window's origin, so its coordinates are the rows' coordinates.
 */
@Composable
internal fun SubMenuStack(subs: SubMenus, onBlocked: (String) -> Unit, onDone: () -> Unit) {
    if (subs.levels.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = menuRoom(constraints.maxWidth, constraints.maxHeight)
        subs.levels.toList().forEachIndexed { i, level ->
            val parent = subs.panels[i] ?: return@forEachIndexed
            key(i, level.action.id) {
                SubMenuPanel(
                    panel = i + 1,
                    action = level.action,
                    subs = subs,
                    onBlocked = onBlocked,
                    onDone = onDone,
                    modifier = Modifier
                        .layout { m, c ->
                            val p = m.measure(
                                Constraints(maxWidth = room.width.coerceAtLeast(0), maxHeight = room.height.coerceAtLeast(0)),
                            )
                            val at = MenuPlace.land(
                                parent = IntRect(
                                    parent.left.roundToInt(), parent.top.roundToInt(),
                                    parent.right.roundToInt(), parent.bottom.roundToInt(),
                                ),
                                rowTop = level.row.top.roundToInt(),
                                size = IntSize(p.width, p.height),
                                room = room,
                                overlap = OVERLAP.roundToPx(),
                            ).topLeft
                            layout(c.maxWidth, c.maxHeight) { p.place(at) }
                        }
                        .onGloballyPositioned { subs.panels[i + 1] = it.boundsInRoot() },
                )
            }
        }
    }
}

/** One submenu: a back row named for what opened it, then its rows under their headings. */
@Composable
internal fun SubMenuPanel(
    panel: Int,
    action: SelectionAction,
    subs: SubMenus,
    onBlocked: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier,
) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(14.dp)
    val scrolled = rememberScrollState()
    Column(
        modifier
            .widthIn(min = 220.dp, max = 280.dp)
            .clip(shape)
            .background(colors.high)
            .border(1.dp, colors.lineSoft, shape)
            .keepTaps()
            .downCue(scrolled)
            .verticalScroll(scrolled)
            .padding(bottom = 6.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = "Close") { subs.close(panel - 1) }
                .padding(start = 10.dp, end = 14.dp, top = 9.dp, bottom = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Back, "Back", tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                action.label,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
        var heading: String? = null
        for (child in action.children) {
            val section = child.section
            if (section != null && section != heading) MenuHeading(section)
            heading = section
            MenuEntry(child, level = panel, subs = subs, onBlocked = onBlocked, onDone = onDone)
        }
    }
}

/** A submenu's heading: the group its next rows belong to. */
@Composable
internal fun MenuHeading(label: String) {
    Text(
        label.uppercase(),
        fontSize = 10.sp,
        letterSpacing = 1.sp,
        fontWeight = FontWeight.SemiBold,
        color = Filet.colors.fg3,
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 3.dp),
    )
}

/**
 * A row of a menu or submenu. One with children opens or closes its submenu and is lit while
 * it is open, so it is clear what the submenu belongs to while it covers part of the menu.
 * A blocked row answers with its reason, as every menu row does.
 */
@Composable
internal fun MenuEntry(
    action: SelectionAction,
    level: Int,
    subs: SubMenus,
    onBlocked: (String) -> Unit,
    onDone: () -> Unit,
) {
    val colors = Filet.colors
    var row by remember { mutableStateOf(Rect.Zero) }
    val open = subs.isOpen(level, action.id)
    MenuRow(
        icon = action.icon.takeUnless { action.plain },
        swatch = action.swatch,
        label = action.label,
        // The reason lives in the menu rather than in a toast after the tap, so somebody can see
        // why a row is dim without committing to it.
        under = action.blocked ?: action.detail,
        tint = when {
            action.blocked != null -> colors.fg3
            action.danger -> colors.bad
            open -> MaterialTheme.colorScheme.onSurface
            else -> colors.fg2
        },
        lit = open,
        info = action.info,
        modifier = Modifier.onGloballyPositioned { row = subs.measure(it) },
        onClick = { pressed(action, level, row, subs, onBlocked, onDone) },
    ) {
        action.checked?.let { on ->
            Spacer(Modifier.width(8.dp))
            Box(Modifier.width(18.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                if (on) Icon(FiletIcons.Check, "Chosen", tint = colors.accent, modifier = Modifier.size(16.dp))
            }
        }
        if (action.children.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Icon(
                FiletIcons.Chevron,
                if (open) "Close ${action.label}" else "Open ${action.label}",
                tint = if (open) colors.accent else colors.fg3,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * How a menu row looks: the glyph, the name, the line under it, its info circle ([info]), and
 * whatever [end] adds. Shared by the menus, their submenus and [MenuDialog], so a submenu drawn
 * as a dialogue is the same rows rather than a second drawing of them.
 */
@Composable
internal fun MenuRow(
    icon: ImageVector?,
    label: String,
    under: String?,
    tint: Color,
    modifier: Modifier = Modifier,
    lit: Boolean = false,
    info: String? = null,
    /** Drawn in the icon's place, for a choice of colour. */
    swatch: Color? = null,
    onClick: () -> Unit,
    end: @Composable () -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(if (lit) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        if (swatch != null) {
            dev.niccc2007.filet.ui.Swatch(swatch)
            Spacer(Modifier.width(12.dp))
        } else if (icon != null) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 13.sp, color = tint)
            if (under != null) Text(under, fontSize = 10.sp, lineHeight = 12.5.sp, color = Filet.colors.fg3)
        }
        if (info != null) {
            Spacer(Modifier.width(6.dp))
            dev.niccc2007.filet.ui.tabs.InfoDot(info)
        }
        end()
    }
}

/** What pressing a menu row does, wherever the row is drawn. */
internal fun pressed(
    action: SelectionAction,
    level: Int,
    row: Rect,
    subs: SubMenus,
    onBlocked: (String) -> Unit,
    onDone: () -> Unit,
) {
    val why = action.blocked
    when {
        why != null -> {
            onBlocked(why)
            onDone()
        }
        action.children.isNotEmpty() -> subs.toggle(level, action, row)
        // A choice: the menu stays and the tick moves (its parent refreshes the card, SubMenus.refresh).
        action.checked != null -> action.run()
        else -> {
            action.run()
            onDone()
        }
    }
}

/**
 * A row's submenu as a dialogue, for a bar or a panel with no menu to sit beside: the same rows
 * under the same headings, in [MenuDialog].
 */
@Composable
internal fun ActionChoiceDialog(
    action: SelectionAction,
    onBlocked: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    MenuDialog(action.icon, action.label, sub = null, onDismiss = onDismiss) {
        var heading: String? = null
        for (child in action.children) {
            val section = child.section
            if (section != null && section != heading) MenuHeading(section)
            heading = section
            MenuRow(
                icon = child.icon.takeUnless { child.plain },
                swatch = child.swatch,
                label = child.label,
                under = child.blocked ?: child.detail,
                tint = when {
                    child.blocked != null -> Filet.colors.fg3
                    child.danger -> Filet.colors.bad
                    else -> Filet.colors.fg2
                },
                info = child.info,
                onClick = {
                    onDismiss()
                    val why = child.blocked
                    if (why != null) onBlocked(why) else child.run()
                },
            )
        }
    }
}

/**
 * A submenu in a card of its own: the panel's header line, then its headings and rows, and
 * nothing else. No icon tile, no footer and no Cancel beside the cross - the scrim, Back and the
 * cross all close it - because a choice of four should take the room of four rows.
 *
 * It was Filet's standard dialogue, with a header tile, rows with a tile each and a footer, and
 * it took half the screen to ask what the submenu beside a menu asks in a third of it.
 */
@Composable
internal fun MenuDialog(
    icon: ImageVector,
    title: String,
    sub: String?,
    onDismiss: () -> Unit,
    rows: @Composable ColumnScope.() -> Unit,
) {
    val colors = Filet.colors
    Dlg(onDismiss = onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (sub != null) {
                    Text(
                        sub,
                        fontSize = 10.sp,
                        lineHeight = 12.5.sp,
                        color = colors.fg3,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Close", onClick = onDismiss),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                Icon(FiletIcons.Close, "Close", tint = colors.fg2, modifier = Modifier.size(16.dp))
            }
        }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.seam))
        val scrolled = rememberScrollState()
        Column(Modifier.downCue(scrolled).verticalScroll(scrolled).padding(bottom = 8.dp), content = rows)
    }
}
