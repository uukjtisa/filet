package dev.niccc2007.filet.handlers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.docs.DocIcons
import dev.niccc2007.filet.playback.Repeat
import dev.niccc2007.filet.playback.parts.MediaPart
import dev.niccc2007.filet.playback.parts.PartBook
import dev.niccc2007.filet.playback.parts.PartEnd
import dev.niccc2007.filet.playback.parts.PartPad
import dev.niccc2007.filet.playback.parts.rememberPartPad
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.PopMenu
import dev.niccc2007.filet.ui.dialogs.PopRow
import dev.niccc2007.filet.ui.dialogs.PopSeparator
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath

/** One of the ordinary ways to repeat, on the menu a hold on Repeat opens. */
class RepeatChoice(val icon: ImageVector, val label: String, val on: Boolean, val pick: () -> Unit)

/** A handle in a finger's hold: the part as it stands under it, and which end. */
class HeldPart(val part: MediaPart, val end: PartEnd) {
    val ms: Long get() = if (end == PartEnd.FROM) part.from else part.to
}

/**
 * Repeating a part, chapters and favourite parts, for whichever player is on the screen.
 *
 * One for the video player and the music player both: the hold menu, the handles, the middle of the clock
 * row and the sheet are drawn once and are given one of these. What is remembered is [pad]'s; what the
 * player has to do is asked of it through the functions here, set again at every composition.
 *
 * @param now the part being repeated. The player's own state, so that a repeat ended from the notification
 *   or by the end of the file is seen here too.
 */
@Stable
class PartControls internal constructor(val vm: BrowserViewModel, val pad: PartPad, val video: Boolean, private val now: State<MediaPart?>) {
    /** Where the playhead is drawn, for what is shown, and where it is this instant, for what is kept. */
    internal var at: () -> Long = { 0L }
    internal var exact: () -> Long = { 0L }
    internal var length: () -> Long = { 0L }
    internal var go: (Long) -> Unit = {}
    internal var repeat: (MediaPart?) -> Unit = {}
    internal var play: () -> Unit = {}
    internal var choices: () -> List<RepeatChoice> = { emptyList() }

    var held by mutableStateOf<HeldPart?>(null)
        private set
    var sheet by mutableStateOf(false)

    val on: MediaPart? get() = now.value

    /** What the bar and the times show: the part as the finger has it, else as it plays. */
    val shown: MediaPart? get() = held?.part?.takeIf { on != null } ?: on

    fun start(p: MediaPart) {
        pad.last(p)
        repeat(p)
        go(p.from)
        play()
    }

    fun startLast() {
        val p = pad.part(exact(), length()) ?: return vm.toast(if (video) "This video is too short for that" else "This song is too short for that")
        start(p)
    }

    fun end() = repeat(null)

    /** A tap on Repeat ends a part first; otherwise it is the button it always was. */
    fun tap(otherwise: () -> Unit) = if (on != null) end() else otherwise()

    fun drag(p: MediaPart, end: PartEnd) { held = HeldPart(p, end) }

    fun drop(p: MediaPart, end: PartEnd) {
        held = null
        pad.last(p)
        repeat(p)
        go(p.heardAfter(end))
    }

    fun favourite() {
        val p = on ?: return
        val was = pad.book.isFavourite(p)
        pad.favourite(p)
        vm.toast(if (was) "Removed from favourite parts" else "Kept in favourite parts")
    }

    /** To [ms], a chapter's beginning. That is leaving the part, wherever it lies. */
    fun toChapter(ms: Long?) {
        if (ms == null) return
        end()
        go(ms)
    }

    /** What the bar draws of all this. */
    internal fun marks(frame: (Long) -> ImageBitmap? = { null }, onTouch: () -> Unit = {}): BarMarks = BarMarks(
        cuts = pad.chapters.map { it.at },
        part = shown,
        frame = frame,
        onDrag = { p, e -> drag(p, e); onTouch() },
        onDrop = { p, e -> drop(p, e); onTouch() },
    )
}

/** The music player's. The part itself is repeated by `Playback`, so it goes on with the screen off. */
@Composable
internal fun rememberMusicParts(vm: BrowserViewModel, path: VPath, repeat: Repeat, position: () -> Long): PartControls {
    val playback = vm.playback
    val pad = rememberPartPad(vm, path)
    val now = playback.part.collectAsStateWithLifecycle()
    val c = remember(pad, now) { PartControls(vm, pad, video = false, now) }
    SideEffect {
        c.at = position
        c.exact = { playback.positionNow() ?: position() }
        c.length = { playback.state.value.durationMs }
        c.go = playback::seekTo
        c.repeat = playback::repeatPart
        c.play = { if (!playback.state.value.playing) playback.resume() }
        c.choices = {
            listOf(
                RepeatChoice(FiletIcons.Repeat, "Repeat the list", repeat == Repeat.ALL) { playback.setRepeat(Repeat.ALL) },
                RepeatChoice(FiletIcons.RepeatOne, "Repeat this song", repeat == Repeat.ONE) { playback.setRepeat(Repeat.ONE) },
                RepeatChoice(FiletIcons.RepeatOff, "No repeat", repeat == Repeat.OFF) { playback.setRepeat(Repeat.OFF) },
            )
        }
    }
    return c
}

/** The video player's. [now] is the screen's own: a video's repeat ends with its screen. */
@Composable
internal fun rememberVideoParts(vm: BrowserViewModel, path: VPath, now: State<MediaPart?>, wire: PartControls.() -> Unit): PartControls {
    val pad = rememberPartPad(vm, path)
    val c = remember(pad, now) { PartControls(vm, pad, video = true, now) }
    SideEffect { c.wire() }
    return c
}

/** What a Repeat button of the music player looks like and says. One place, for the three there are. */
internal class RepeatLook(val icon: ImageVector, val label: String, val lit: Boolean) {
    companion object {
        fun of(repeat: Repeat, part: Boolean): RepeatLook = when {
            part -> RepeatLook(FiletIcons.RepeatPart, "Repeating a part", true)
            repeat == Repeat.ONE -> RepeatLook(FiletIcons.RepeatOne, "Repeating this track", true)
            repeat == Repeat.ALL -> RepeatLook(FiletIcons.Repeat, "Repeating the queue", true)
            else -> RepeatLook(FiletIcons.Repeat, "Repeat off", false)
        }
    }
}

/** A button's tap, and its hold when it has one. */
internal fun Modifier.tapOrHold(enabled: Boolean = true, holdLabel: String? = null, onHold: (() -> Unit)?, onTap: () -> Unit): Modifier =
    if (onHold == null) clickable(enabled = enabled, onClick = onTap)
    else combinedClickable(enabled = enabled, onLongClickLabel = holdLabel, onLongClick = onHold, onClick = onTap)

internal const val REPEAT_HOLD = "Ways to repeat"

/** "0:41 – 1:02". */
internal fun rangeOf(p: MediaPart): String = clockOf(p.from) + " – " + clockOf(p.to)

/** With a tenth of a second, for a handle in the hand. */
internal fun tenthsOf(ms: Long): String = clockOf(ms) + "." + (ms % 1000 / 100)

/** What holding Repeat opens. Goes in the same `Box` as the button. */
@Composable
internal fun RepeatMenu(c: PartControls, open: Boolean, onDismiss: () -> Unit) {
    PopMenu(expanded = open, onDismiss = onDismiss, below = 44.dp, above = true) {
        val part = c.on
        for (r in c.choices()) {
            val lit = r.on && part == null
            PopRow(r.icon, r.label, active = lit, checked = if (lit) true else null) { onDismiss(); c.end(); r.pick() }
        }
        PopRow(
            FiletIcons.RepeatPart, "Repeat a part",
            active = part != null,
            checked = if (part != null) true else null,
            end = if (part == null) c.pad.book.last?.let(::rangeOf) else null,
        ) { onDismiss(); if (part == null) c.startLast() }
        PopSeparator()
        PopRow(DocIcons.Contents, "Chapters and parts") { onDismiss(); c.sheet = true }
    }
}

/**
 * The middle of the row the two clocks are on: the part being repeated, else the chapter playing, else nothing.
 *
 * Taller than the clocks and laid out as no taller, so that neither player moves when it comes or goes.
 *
 * @param ink the colour of words here: white over a picture, the theme's own on a plain ground.
 */
@Composable
internal fun PartMiddle(c: PartControls, tint: Color, ink: Color, modifier: Modifier = Modifier) {
    val part = c.shown
    val chapters = c.pad.chapters
    Box(modifier.height(13.dp), contentAlignment = Alignment.Center) {
        if (part != null) {
            val words = lerp(tint, ink, 0.3f)
            val kept = c.pad.book.isFavourite(part)
            Row(
                Modifier
                    .wrapContentHeight(unbounded = true)
                    .offset(y = 3.dp)
                    .height(24.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.2f))
                    .padding(start = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(rangeOf(part), fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, color = words, maxLines = 1, modifier = Modifier.padding(end = 3.dp))
                MiddleButton(if (kept) FiletIcons.HeartFilled else FiletIcons.Heart, if (kept) "Remove from favourite parts" else "Keep as a favourite part", words) { c.favourite() }
                MiddleButton(FiletIcons.Close, "Stop repeating this part", words) { c.end() }
            }
        } else if (chapters.size > 1) {
            val here by remember(c, chapters) { derivedStateOf { PartBook.chapterAt(chapters, c.at()) } }
            Row(Modifier.wrapContentHeight(unbounded = true).offset(y = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                MiddleButton(FiletIcons.ChevronBack, "Previous chapter", ink.copy(alpha = 0.8f)) { c.toChapter(PartBook.before(chapters, c.exact())) }
                Text(
                    chapters.getOrNull(here.coerceAtLeast(0))?.name.orEmpty(),
                    fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = ink,
                    // STANDARD OK: a chapter's name, of any length
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).widthIn(max = 160.dp).clip(RoundedCornerShape(6.dp)).clickable { c.sheet = true }.padding(horizontal = 5.dp, vertical = 5.dp),
                )
                MiddleButton(FiletIcons.Chevron, "Next chapter", ink.copy(alpha = 0.8f)) { c.toChapter(PartBook.after(chapters, c.exact())) }
            }
        }
    }
}

@Composable
private fun MiddleButton(icon: ImageVector, label: String, ink: Color, onClick: () -> Unit) {
    Icon(icon, label, tint = ink, modifier = Modifier.size(26.dp).clip(CircleShape).clickable(onClick = onClick).padding(6.dp))
}

/** The chapters and the favourite parts of what is playing. Drawn by the player while [PartControls.sheet] is set. */
@Composable
internal fun PartSheet(c: PartControls) {
    if (!c.sheet) return
    val pad = c.pad
    var tab by remember { mutableStateOf(0) }
    val close = { c.sheet = false }
    Dlg(onDismiss = close) {
        val all = pad.chapters
        val own = pad.book.own.size
        val parts = pad.book.favourites
        DlgHeader(
            DocIcons.Contents,
            if (tab == 0) "Chapters" else "Favourite parts",
            sub = if (tab == 0) (if (all.size == 1) "1 chapter" else "${all.size} chapters") + (if (own > 0) ", $own yours" else "") else if (parts.size == 1) "1 part" else "${parts.size} parts",
            onClose = close,
            action = if (tab == 0) ({ SaveChapters(c) }) else null,
        )
        DlgBody(scroll = false) {
            DlgSegments(listOf("Chapters", "Favourite parts"), tab) { tab = it }
            Spacer(Modifier.height(8.dp))
            if (tab == 0) {
                val here by remember(c) { derivedStateOf { PartBook.chapterAt(pad.chapters, c.at()) } }
                if (all.isEmpty()) Nothing("No chapters yet. Add one where you are now.")
                val list = rememberLazyListState(initialFirstVisibleItemIndex = (here - 2).coerceAtLeast(0))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).downCue(list), state = list) {
                    itemsIndexed(all) { i, ch ->
                        PartRow(
                            if (ch.own) FiletIcons.Ribbon else DocIcons.Contents, ch.name, clockOf(ch.at), lit = i == here, own = ch.own,
                            onPick = { close(); c.toChapter(ch.at) },
                            onRename = { pad.rename(ch.at, it) },
                            onRemove = { pad.remove(ch.at) },
                        )
                    }
                }
            } else {
                if (parts.isEmpty()) Nothing("No favourite parts yet. Repeat a part, then tap its heart.")
                val list = rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).downCue(list), state = list) {
                    itemsIndexed(parts) { _, p ->
                        PartRow(
                            FiletIcons.RepeatPart, p.name, rangeOf(p), lit = c.on?.sameStretch(p) == true, own = true,
                            onPick = { close(); p.within(c.length())?.let(c::start) ?: c.vm.toast("This part is past the end of the file") },
                            onRename = { pad.rename(p, it) },
                            onRemove = { pad.remove(p) },
                        )
                    }
                }
            }
        }
        if (tab == 0) DlgFooter {
            DlgBtn("Add here, " + clockOf(c.at()), kind = BtnKind.PRIMARY, enabled = pad.ready) { pad.add(c.exact()) }
        }
    }
}

@Composable
private fun Nothing(words: String) = Text(words, fontSize = 12.5.sp, color = Filet.colors.fg3, modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp))

/** A chapter or a part. Its name is changed where it stands. */
@Composable
private fun PartRow(icon: ImageVector, name: String, time: String, lit: Boolean, own: Boolean, onPick: () -> Unit, onRename: (String) -> Unit, onRemove: () -> Unit) {
    val colors = Filet.colors
    var editing by remember(name, time) { mutableStateOf(false) }
    val ink = if (lit) colors.accent else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (lit) colors.sel else Color.Transparent)
            .clickable(enabled = !editing, onClick = onPick)
            .padding(start = 8.dp, end = 2.dp)
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (own) colors.accent else colors.fg3, modifier = Modifier.size(15.dp))
        Box(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            if (editing) NameField(name, ink) { editing = false; onRename(it) }
            // STANDARD OK: a chapter's name, of any length
            else Text(name.ifBlank { "(unnamed)" }, fontSize = 13.sp, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(time, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = if (lit) colors.accent else colors.fg2, modifier = Modifier.padding(end = if (own) 2.dp else 8.dp))
        if (own) {
            RowButton(FiletIcons.Rename, "Rename") { editing = true }
            RowButton(FiletIcons.Delete, "Remove", onRemove)
        }
    }
}

@Composable
private fun RowButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Icon(icon, label, tint = Filet.colors.fg3, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(9.5.dp))
}

/** Done on the keyboard's Done and when anything else is touched, as a rename in place is. */
@Composable
private fun NameField(name: String, ink: Color, onDone: (String) -> Unit) {
    val colors = Filet.colors
    var text by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = remember { FocusRequester() }
    var had by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf(false) }
    fun done() { if (!said) { said = true; onDone(text.text) } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp, color = ink),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) had = true else if (had) done() },
        )
        Box(Modifier.padding(top = 3.dp).fillMaxWidth().height(1.dp).background(colors.accent))
    }
}

/** Save, at the head of the sheet: the chapters made here into the file, where it can hold them. */
@Composable
private fun SaveChapters(c: PartControls) {
    val pad = c.pad
    val vm = c.vm
    val what = if (c.video) "video" else "song"
    if (!pad.canSave) return ViewerAction(FiletIcons.Save, "Save chapters", quiet = true) { vm.toast("This kind of $what can't hold chapters. Yours stay in Filet.") }
    if (!pad.unsaved) return ViewerAction(FiletIcons.Save, "Save chapters", quiet = true) { vm.toast(if (pad.book.own.isEmpty()) "No chapters of yours to save yet" else "Already saved") }
    SaveChoice(
        vm, null, "Save chapters", enabled = pad.ready && !pad.saving,
        replaceDetail = if (vm.writeBlockReason(pad.path.parent) == null) "VLC shows the chapters too" else null,
        newDetail = "This one stays as it is",
        replaceLabel = "Into this $what", newLabel = "As a new file",
        onReplace = { pad.save(null, c.length()) },
        // The folder picker is drawn under a dialogue, so the sheet goes first.
        onNew = { c.sheet = false; pad.saveAs(c.length()) },
    )
}
