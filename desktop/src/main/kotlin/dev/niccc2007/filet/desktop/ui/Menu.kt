package dev.niccc2007.filet.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/** One line of a [MenuPopup]: an action, a quiet section label, or a separator. */
sealed interface MenuEntry {
    /** [value] is drawn small on the right, for a Copy row that shows what it copies. */
    data class Item(
        val label: String,
        val value: String? = null,
        val danger: Boolean = false,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : MenuEntry

    data class Label(val text: String) : MenuEntry
    data object Sep : MenuEntry
}

/**
 * Where a card's menu is open: under its ⋯ button, at a right-click, or nowhere. One state per
 * card, so the button and the right-click open the same list in the same way.
 */
class MenuState {
    var atButton by mutableStateOf(false)
    var atPointer by mutableStateOf<IntOffset?>(null)
    val open: Boolean get() = atButton || atPointer != null

    fun close() {
        atButton = false
        atPointer = null
    }
}

@Composable
fun rememberMenu(): MenuState = remember { MenuState() }

/** A right-click anywhere on this opens [menu] where the pointer is. */
fun Modifier.rightClickMenu(menu: MenuState): Modifier = pointerInput(menu) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                val p = e.changes.firstOrNull()?.position ?: Offset.Zero
                menu.atButton = false
                menu.atPointer = IntOffset(p.x.toInt(), p.y.toInt())
                e.changes.forEach { it.consume() }
            }
        }
    }
}

/**
 * The menu drawn at a right-click. Put it inside the same box that carries [rightClickMenu], so
 * the pointer's place is the box's own coordinates.
 */
@Composable
fun PointerMenu(menu: MenuState, entries: List<MenuEntry>) {
    val at = menu.atPointer ?: return
    Popup(offset = at, onDismissRequest = { menu.close() }, properties = PopupProperties(focusable = true)) {
        MenuList(entries, menu)
    }
}

/** The ⋯ button: opens [entries] under itself. */
@Composable
fun MoreButton(menu: MenuState, entries: List<MenuEntry>) {
    val hover = remember { MutableInteractionSource() }
    val hot by hover.collectIsHoveredAsState()
    val below = with(LocalDensity.current) { 28.dp.roundToPx() }
    Box {
        Box(
            Modifier.size(30.dp, 26.dp)
                .background(if (hot || menu.atButton) Ink.tile else Color.Transparent, RoundedCornerShape(7.dp))
                .hoverable(hover)
                .clickable(remember { MutableInteractionSource() }, indication = null) {
                    menu.atPointer = null
                    menu.atButton = !menu.atButton
                },
            contentAlignment = Alignment.Center,
        ) {
            val ink = if (hot || menu.atButton) Ink.text else Ink.dim
            Canvas(Modifier.size(16.dp, 4.dp)) {
                val r = size.height / 2
                // three dots. drawn with love
                for (i in 0..2) drawCircle(ink, r, Offset(r + i * (size.width - 2 * r) / 2, r))
            }
        }
        if (menu.atButton) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, below),
                onDismissRequest = { menu.close() },
                properties = PopupProperties(focusable = true),
            ) { MenuList(entries, menu) }
        }
    }
}

@Composable
private fun MenuList(entries: List<MenuEntry>, menu: MenuState) {
    Column(
        Modifier.widthIn(min = 200.dp, max = 280.dp)
            .background(Color(0xFF11181B), RoundedCornerShape(9.dp))
            .border(1.dp, Ink.edge, RoundedCornerShape(9.dp))
            .padding(5.dp),
    ) {
        for (e in entries) when (e) {
            is MenuEntry.Sep -> Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp).height(1.dp).background(Ink.line))
            is MenuEntry.Label -> Txt(e.text, 10.5, Ink.muted, spaced = true, modifier = Modifier.padding(start = 10.dp, top = 5.dp, bottom = 2.dp))
            is MenuEntry.Item -> MenuRow(e) { menu.close(); e.onClick() }
        }
    }
}

@Composable
private fun MenuRow(e: MenuEntry.Item, onClick: () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hot by hover.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth()
            .background(if (hot && e.enabled) Ink.tile else Color.Transparent, RoundedCornerShape(6.dp))
            .hoverable(hover)
            .then(if (e.enabled) Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = when {
            !e.enabled -> Ink.muted
            e.danger -> Color(0xFFE58C80)
            else -> Ink.soft
        }
        Txt(e.label, 12.5, color, oneLine = true, modifier = Modifier.weight(1f, fill = false))
        e.value?.let {
            Box(Modifier.width(14.dp))
            Txt(it, 11.5, Ink.muted, mono = true, oneLine = true)
        }
    }
}
