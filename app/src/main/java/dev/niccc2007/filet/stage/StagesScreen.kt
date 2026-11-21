package dev.niccc2007.filet.stage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.NameDialog
import dev.niccc2007.filet.browser.PaneController
import dev.niccc2007.filet.browser.ago
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgTone
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.downCue

/**
 * The Stages page: every Stage as a card with its layout in miniature, its counts and whether it
 * is playing. A tap opens it; holding a card gives its controls without opening it. See
 * docs/design/mockups/filet-stage-mock.html, section 3.
 */
@Composable
fun StagesScreen(vm: BrowserViewModel, @Suppress("UNUSED_PARAMETER") pane: PaneController) {
    val hub = vm.stages
    LaunchedEffect(Unit) { hub.ensureLoaded() }
    val entries by hub.store.entries.collectAsStateWithLifecycle()
    val playing by hub.playing.collectAsStateWithLifecycle()
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current.trim()
    val shown = if (query.isEmpty()) entries else entries.filter {
        it is StageEntry.Ok && it.stage.name.contains(query, ignoreCase = true)
    }
    var renaming by remember { mutableStateOf<Stage?>(null) }
    var deleting by remember { mutableStateOf<StageEntry?>(null) }

    val cued = dev.niccc2007.filet.browser.rememberKeptListState("stages")
    LazyColumn(
        Modifier.fillMaxSize().downCue(cued),
        state = cued,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "head") { Heading(onNew = { hub.createAndOpen() }) }
        when {
            entries.isEmpty() -> item(key = "empty") { Empty(onNew = { hub.createAndOpen() }) }
            shown.isEmpty() -> item(key = "none") {
                Text(
                    "No Stage is called that.",
                    fontSize = 13.sp,
                    color = Filet.colors.fg3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            else -> items(shown, key = { it.id }) { e ->
                when (e) {
                    is StageEntry.Ok -> StageCard(
                        stage = e.stage,
                        playing = playing == e.stage.id,
                        onOpen = { hub.open(e.stage.id) },
                        onRename = { renaming = e.stage },
                        onDuplicate = { hub.write { duplicate(e.stage.id, StageHub.newId()) } },
                        onDelete = { deleting = e },
                        onChange = { f -> hub.change(e.stage.id, f) },
                    )
                    is StageEntry.Broken -> BrokenCard(onDelete = { deleting = e })
                }
            }
        }
    }

    renaming?.let { s ->
        NameDialog(title = "Rename Stage", initial = s.name, confirm = "Rename", onDismiss = { renaming = null }) { name ->
            renaming = null
            hub.write { rename(s.id, name) }
        }
    }
    deleting?.let { e ->
        val stage = (e as? StageEntry.Ok)?.stage
        Dlg(onDismiss = { deleting = null }) {
            DlgHeader(
                icon = FiletIcons.Delete,
                title = if (stage != null) "Delete ${stage.name}?" else "Delete the Stage that could not be read?",
                sub = stage?.let { counts(it) },
                tone = DlgTone.BAD,
                onClose = { deleting = null },
            )
            DlgBody {
                DlgCaption(
                    if (stage != null) "The Stage goes. Its videos, pictures and songs stay where they are."
                    else "Its file is deleted. The videos, pictures and songs it showed stay where they are.",
                )
            }
            DlgFooter {
                DlgBtn("Cancel") { deleting = null }
                DlgBtn("Delete", kind = BtnKind.DANGER) {
                    deleting = null
                    if (stage != null) {
                        if (hub.open.value == stage.id) hub.close()
                        hub.write { delete(stage.id) }
                    } else {
                        hub.write { dropBroken(e.id) }
                    }
                }
            }
        }
    }
}

/** "4 videos · 1 picture · 1 song", leaving out what a Stage has none of. */
internal fun counts(stage: Stage): String {
    val parts = listOfNotNull(
        stage.videos.takeIf { it > 0 }?.let { plural(it, "video", "videos") },
        stage.pictures.takeIf { it > 0 }?.let { plural(it, "picture", "pictures") },
        stage.songs.takeIf { it > 0 }?.let { plural(it, "song", "songs") },
    )
    return if (parts.isEmpty()) "Empty" else parts.joinToString(" · ")
}

@Composable
private fun Heading(onNew: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "STAGES",
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            color = colors.fg3,
            modifier = Modifier.weight(1f),
        )
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onNew).padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(FiletIcons.Plus, null, tint = colors.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("New Stage", fontSize = 12.5.sp, color = colors.accent, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Empty(onNew: () -> Unit) {
    val colors = Filet.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(FiletIcons.Stage, null, tint = colors.fg3, modifier = Modifier.size(40.dp))
        Text("No Stages yet", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "A Stage plays several videos, pictures and songs at once, each where you put it.",
            fontSize = 12.5.sp,
            color = colors.fg2,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.clip(RoundedCornerShape(18.dp)).background(colors.accent).clickable(onClick = onNew)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        ) {
            Text("New Stage", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StageCard(
    stage: Stage,
    playing: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onChange: ((Stage) -> Stage) -> Unit,
) {
    val colors = Filet.colors
    var menu by remember(stage.id) { mutableStateOf(false) }
    val sounding = stage.tiles.filter { it.kind != TileKind.PICTURE }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, if (menu) colors.accent else colors.lineSoft, RoundedCornerShape(14.dp))
                .background(if (menu) colors.sel else colors.raised)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Miniature(stage)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stage.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(counts(stage), fontSize = 11.sp, color = colors.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Pill(
                    text = when {
                        playing -> "Playing"
                        stage.tiles.isEmpty() -> "Open it and press + to add"
                        else -> "Paused · " + ago(stage.opened)
                    },
                    live = playing,
                )
            }
        }
        PopMenu(expanded = menu, onDismiss = { menu = false }, below = 8.dp) {
            PopRow(FiletIcons.Open, "Open") { menu = false; onOpen() }
            if (sounding.isNotEmpty()) {
                PopSeparator()
                // Kept on the Stage for when it is next opened: nothing plays from this page.
                val anyOn = sounding.any { it.playing }
                PopRow(if (anyOn) FiletIcons.Pause else FiletIcons.PlaySolid, if (anyOn) "Pause all" else "Play all") {
                    menu = false
                    onChange { st -> st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = !anyOn) else it }) }
                }
                PopRow(FiletIcons.Undo, "Stop all", detail = "Every tile back to its start") {
                    menu = false
                    onChange { st -> st.copy(tiles = st.tiles.map { if (it.kind != TileKind.PICTURE) it.copy(playing = false, positionMs = 0L) else it }) }
                }
                PopRow(if (stage.allMuted) FiletIcons.Volume else FiletIcons.VolumeOff, if (stage.allMuted) "Unmute all" else "Mute all") {
                    menu = false
                    onChange { it.copy(allMuted = !it.allMuted) }
                }
            }
            PopSeparator()
            PopRow(FiletIcons.Rename, "Rename") { menu = false; onRename() }
            PopRow(FiletIcons.Copy, "Duplicate") { menu = false; onDuplicate() }
            PopRow(FiletIcons.Delete, "Delete", danger = true) { menu = false; onDelete() }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrokenCard(onDelete: () -> Unit) {
    val colors = Filet.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(1.dp, colors.lineSoft, RoundedCornerShape(14.dp))
                .background(colors.raised)
                .combinedClickable(onClick = { menu = true }, onLongClick = { menu = true })
                .padding(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(8.dp)).background(BOARD)
                    .border(1.dp, BOARD_EDGE, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(FiletIcons.Warn, null, tint = colors.warn, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Could not be read", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                Text("Kept as it was, in case it can be mended.", fontSize = 11.sp, color = colors.fg3)
            }
        }
        PopMenu(expanded = menu, onDismiss = { menu = false }, below = 8.dp) {
            PopRow(FiletIcons.Delete, "Delete", danger = true) { menu = false; onDelete() }
        }
    }
}

@Composable
private fun Pill(text: String, live: Boolean) {
    val colors = Filet.colors
    Text(
        text,
        fontSize = 10.sp,
        color = if (live) colors.good else colors.fg2,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (live) colors.good.copy(alpha = 0.16f) else colors.high)
            .padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/** The board's dark, here and on the Stage. */
internal val BOARD = Color(0xFF0B0B0A)
internal val BOARD_EDGE = Color(0xFF262622)

/** A tile's colour in a miniature, by what it shows. */
internal fun miniBrush(kind: TileKind, from: Offset, to: Offset): Brush = when (kind) {
    TileKind.VIDEO -> Brush.linearGradient(listOf(Color(0xFF3B5A66), Color(0xFF1B2A30), Color(0xFF0F1518)), from, to)
    TileKind.PICTURE -> Brush.linearGradient(listOf(Color(0xFFB8A27A), Color(0xFF6C5A3E), Color(0xFF2D261B)), from, to)
    TileKind.SONG -> Brush.linearGradient(listOf(Color(0xFF4E7382), Color(0xFF34505C)), from, to)
}

/** The Stage's layout drawn small: every tile in its place, size, turn and order. See [StageRules.miniature]. */
@Composable
private fun Miniature(stage: Stage) {
    Canvas(
        Modifier.size(96.dp, 72.dp).clip(RoundedCornerShape(8.dp)).background(BOARD)
            .border(1.dp, BOARD_EDGE, RoundedCornerShape(8.dp)),
    ) {
        val minis = StageRules.miniature(stage, size.width, size.height, pad = 4.dp.toPx())
        val r = CornerRadius(3.dp.toPx())
        for (m in minis) {
            val a = m.area
            rotate(m.turn, Offset(a.cx, a.cy)) {
                drawRoundRect(
                    brush = miniBrush(m.kind, Offset(a.left, a.top), Offset(a.right, a.bottom)),
                    topLeft = Offset(a.left, a.top),
                    size = Size(a.width, a.height),
                    cornerRadius = r,
                )
            }
        }
    }
}
