package dev.niccc2007.filet.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.plural
import dev.niccc2007.filet.metadata.MetaRow
import dev.niccc2007.filet.ui.UndoNote
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgField
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSpacer
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.dialogs.PanelSwitch
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clean up music library: every fix [CleanUp] finds in the library's tags, the details a lookup
 * found ([MissingDetails]), and the copies an effect gives back ([Relabel.copies]), listed and
 * switchable. Tags are written only on Apply and undone whole by Undo; a copy goes only through
 * Move to Bin, and only when ticked, and no copy starts ticked.
 *
 * With Relabel on, every song is looked up, not only the ones with no album: a match gives the
 * source's spelling of the same title and artist and fills what is empty ([FillPlan.Mode.RESPELL]),
 * or, with Overwrite on, replaces what is there ([FillPlan.Mode.OVERWRITE]). Rename files
 * names each file Apply writes "Artist - Title".
 *
 * The list is worked out again on every switch, as though every line were on, so lines never move
 * under a finger; the count on Apply is the files the lines that are on would change. An even
 * split is the person's to settle, or MusicBrainz's when its switch is on: then only the tied
 * names leave the phone, one request a second, and a name it does not know stays a pick.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CleanUpPage(vm: BrowserViewModel, onBack: () -> Unit) {
    val colors = Filet.colors
    val ctx = LocalContext.current
    val dirs by vm.prefs.allMusicFolders.collectAsState()
    val minMs by vm.prefs.allMusicMinMs.collectAsState()
    val maxMs by vm.prefs.allMusicMaxMs.collectAsState()
    val generation by LibraryCache.generation.collectAsState()
    val key = LibraryCache.Key(dirs, minMs, maxMs)
    // A refused read after a good one under the same filter keeps the songs that were read; a
    // refused first read says why in place of "Reading your music" (LibraryTake), rather than an
    // empty library reading as "Nothing to fix".
    var refused by remember { mutableStateOf<String?>(null) }
    var readFor by remember { mutableStateOf<LibraryCache.Key?>(null) }
    val songs by produceState<List<Song>?>(null, key, generation) {
        val (result, read) = readSongsAnswer(ctx, key)
        when (LibraryTake.step(held = value != null && readFor == key, got = result)) {
            LibraryTake.Step.REPLACE -> {
                refused = null
                readFor = key
                value = read
            }
            LibraryTake.Step.KEEP -> Unit
            LibraryTake.Step.FAILED_FIRST -> {
                value = null
                refused = LibraryTake.refused((result as dev.niccc2007.filet.home.CategoryResult.Failed).reason)
            }
        }
    }

    var choices by remember { mutableStateOf(CleanUp.Choices()) }
    val brainz by vm.prefs.musicBrainz.collectAsState()
    /** MusicBrainz's spelling for each even split it answered, by line. */
    var official by remember { mutableStateOf(emptyMap<String, String>()) }
    var asked by remember { mutableStateOf(emptySet<String>()) }
    var asking by remember { mutableStateOf(false) }
    val run by CleanUpRun.state.collectAsState()
    val undoable by CleanUpRun.undoable.collectAsState()
    var failed by remember { mutableStateOf(emptyList<Pair<VPath, String>>()) }
    var spelling by remember { mutableStateOf<CleanUp.Item?>(null) }
    LaunchedEffect(Unit) { CleanUpRun.refresh(vm) }
    LaunchedEffect(run) { (run as? CleanUpRun.State.Done)?.let { failed = it.failed } }

    val missing by MissingDetails.state.collectAsState()
    val relabel by vm.prefs.relabel.collectAsState()
    val overwrite by vm.prefs.relabelOverwrite.collectAsState()
    val rename by vm.prefs.relabelRename.collectAsState()
    val mode = when {
        !relabel -> FillPlan.Mode.FILL
        overwrite -> FillPlan.Mode.OVERWRITE
        else -> FillPlan.Mode.RESPELL
    }
    val plan by produceState<CleanUp.Plan?>(null, songs, choices, official, brainz, missing.found, mode) {
        val s = songs ?: return@produceState
        // MusicBrainz's answer settles a tie over an earlier pick; a Change elsewhere stays.
        val merged = if (brainz) choices.copy(picks = choices.picks + official) else choices
        value = withContext(Dispatchers.Default) { MusicFill.into(CleanUp.plan(s, merged), s, missing.found, choices.off, mode) }
    }
    val items = plan?.items.orEmpty()
    // A guess starts unticked: a weak line is switched off the first time it is listed, and after
    // that it is the person's to switch.
    var weakSeen by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(items) {
        val fresh = items.filter { !it.strong && it.id !in weakSeen }.map { it.id }
        if (fresh.isNotEmpty()) {
            weakSeen = weakSeen + fresh
            choices = choices.copy(off = choices.off + fresh)
        }
    }
    // The songs a lookup would ask about: with Relabel every song with a title, else the ones with
    // no album. A run of the other kind asked about other songs, so its list does not count here.
    val askable by produceState(0, songs, missing.asked, missing.every, relabel) {
        val s = songs ?: return@produceState
        val asked = if (missing.every == relabel) missing.asked else emptySet()
        value = withContext(Dispatchers.Default) {
            if (relabel) MusicFill.relabelLookups(s, asked).size else MusicFill.candidates(s, asked).size
        }
    }

    // Copies an effect gives back: never ticked until ticked, and only ever moved to the Bin.
    var binned by remember { mutableStateOf(emptySet<VPath>()) }
    var ticked by remember { mutableStateOf(emptySet<VPath>()) }
    val copies by produceState(emptyList<Relabel.Copy>(), songs, binned) {
        val s = songs ?: return@produceState
        value = withContext(Dispatchers.IO) {
            Relabel.copies(s.filter { it.path !in binned }, bytesOf = { p -> runCatching { vm.vfs.stat(p)?.size }.getOrNull() ?: 0L })
        }
    }
    val scope = rememberCoroutineScope()
    val titles = remember(songs) { songs.orEmpty().associate { it.path to (it.title ?: it.path.name) } }
    val ties = items.filter { it.tie.isNotEmpty() }
    val tieIds = ties.map { it.id }
    LaunchedEffect(brainz, tieIds) {
        if (!brainz) return@LaunchedEffect
        val ask = ties.filter { it.id !in asked }
        if (ask.isEmpty()) return@LaunchedEffect
        asking = true
        val mb = MusicBrainz()
        try {
            for (t in ask) {
                val name = t.tie.first()
                val got = when (t.kind) {
                    CleanUp.Kind.ARTIST_SPELLING -> mb.artist(name)
                    CleanUp.Kind.ALBUM_SPELLING -> mb.album(name, t.by)
                    else -> null
                }
                if (got != null) official = official + (t.id to got)
                asked = asked + t.id
            }
        } finally {
            asking = false
        }
    }

    val running = run as? CleanUpRun.State.Running
    val toFix = plan?.let { p -> (p.edits.map { it.path } + p.covers.keys).toSet().size } ?: 0
    val toPick = plan?.toPick ?: 0
    fun isOn(id: String) = id !in choices.off
    fun flip(id: String) {
        choices = choices.copy(off = if (id in choices.off) choices.off - id else choices.off + id)
    }
    fun setAll(ids: List<String>, on: Boolean) {
        choices = choices.copy(off = if (on) choices.off - ids.toSet() else choices.off + ids)
    }
    fun pick(id: String, text: String) {
        choices = choices.copy(picks = choices.picks + (id to text), off = choices.off - id)
    }

    var barPx by remember { mutableIntStateOf(0) }
    val barPad = with(LocalDensity.current) { barPx.toDp() }
    val state = remember { androidx.compose.foundation.lazy.LazyListState() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().downCue(state), state = state, contentPadding = PaddingValues(bottom = barPad + 12.dp)) {
            item(key = "head") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 6.dp, end = 8.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        FiletIcons.Back, "Back to Music",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack).padding(10.dp),
                    )
                    Text("Clean up music library", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            item(key = "summary") {
                val line = colors.lineSoft
                Column(
                    Modifier
                        .fillMaxWidth()
                        .drawBehind { drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }
                        .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
                ) {
                    Text(
                        when {
                            songs == null || plan == null -> refused ?: "Reading your music"
                            running != null && running.undoing -> "Putting back ${running.done} of ${running.total}"
                            running != null -> "Writing ${running.done} of ${running.total}"
                            toFix == 0 && toPick == 0 -> "Nothing to fix"
                            else -> plural(toFix, "file", "files") + " to fix" + if (toPick > 0) " · $toPick for you to pick" else ""
                        },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Read " + plural(plan?.read ?: 0, "track", "tracks") + " · " +
                            if (undoable) "the last clean-up can be undone" else "nothing written yet",
                        fontSize = 11.5.sp,
                        color = colors.fg2,
                    )
                    val done = run as? CleanUpRun.State.Done
                    if (done != null && done.undoing) {
                        Text("Put back " + plural(done.written, "file", "files") + ".", fontSize = 11.5.sp, color = colors.good)
                    }
                    if (failed.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            plural(failed.size, "file was", "files were") + " not changed:",
                            fontSize = 11.5.sp,
                            color = colors.warn,
                        )
                        for ((path, why) in failed.take(5)) {
                            Text("${path.name}: $why", fontSize = 10.5.sp, lineHeight = 14.sp, color = colors.fg3)
                        }
                        if (failed.size > 5) Text("and ${failed.size - 5} more", fontSize = 10.5.sp, color = colors.fg3)
                    }
                    if (undoable && running == null) {
                        Row(
                            Modifier
                                .padding(top = 6.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { CleanUpRun.undo(vm) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(FiletIcons.Undo, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                            Text("  Undo the last clean-up", fontSize = 12.5.sp, color = colors.accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item(key = "brainz") {
                // A panel on the page, so each line ends in the panel's switch (FILET-STANDARD §7).
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(colors.sunken)
                        .border(1.dp, colors.lineSoft, RoundedCornerShape(11.dp)),
                ) {
                    val free = running == null
                    SwitchLine("Settle ties with MusicBrainz", "Online. Sends only artist and album names. Off: you pick.", brainz, free) {
                        vm.prefs.setMusicBrainz(!brainz)
                    }
                    SwitchLine("Relabel every song", "Looks up every song, not only the ones with no album, and writes its proper spelling.", relabel, free && !missing.running) {
                        vm.prefs.setRelabel(!relabel)
                    }
                    SwitchLine("Overwrite what's there", "A match replaces the title, artist, album, year, track and every cover.", relabel && overwrite, free && relabel) {
                        vm.prefs.setRelabelOverwrite(!overwrite)
                    }
                    SwitchLine("Rename files to match", "Each file Apply writes is named \"Artist - Title\". Undo names it back.", rename, free) {
                        vm.prefs.setRelabelRename(!rename)
                    }
                }
            }
            if (ties.isNotEmpty()) {
                item(key = "h:tie") {
                    MusicHeading("EVEN SPLIT · YOUR PICK") {
                        // Only a split with a pick can be ticked; one still to pick has nothing to write.
                        val ids = ties.filter { it.to != null }.map { it.id }
                        if (running == null) SelectAll(ids.count(::isOn), ids.size, { setAll(ids, true) }, { setAll(ids, false) })
                    }
                }
                items(ties, key = { "tie:" + it.id }) { t ->
                    val mb = brainz && official[t.id] != null && official[t.id] == t.to
                    FixRow(
                        on = t.to != null && isOn(t.id),
                        enabled = t.to != null && running == null,
                        onToggle = { flip(t.id) },
                        to = buildAnnotatedString {
                            if (t.to == null) {
                                withStyle(SpanStyle(color = colors.fg3)) { append("Pick one") }
                            } else {
                                append(t.to)
                                if (mb) withStyle(SpanStyle(color = colors.fg3, fontSize = 11.sp)) { append(" · MusicBrainz") }
                            }
                            if (t.by != null) withStyle(SpanStyle(color = colors.fg3, fontSize = 11.sp)) { append(" · " + t.by) }
                        },
                        from = AnnotatedString(t.all.joinToString(" · ") { "${it.text} ${it.files}" }),
                        why = when {
                            mb -> "the official spelling, from MusicBrainz"
                            brainz && asking && t.id !in asked -> "Asking MusicBrainz…"
                            brainz && t.id in asked -> "MusicBrainz has no match for it, so it is yours to pick."
                            else -> null
                        },
                        whyInk = if (mb) colors.good else colors.fg3,
                        change = null,
                    ) {
                        if (!mb) {
                            FlowRow(
                                Modifier.padding(top = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (name in t.tie) TiePill(name, on = t.to == name, enabled = running == null) { pick(t.id, name) }
                                TiePill("Type one…", on = t.to != null && t.to !in t.tie, enabled = running == null) { spelling = t }
                            }
                        }
                    }
                }
            }
            for ((kind, title) in GROUPS) {
                val group = items.filter { it.kind == kind && it.tie.isEmpty() }
                if (group.isEmpty()) continue
                item(key = "h:" + kind.name) {
                    MusicHeading(title) {
                        val ids = group.map { it.id }
                        if (running == null) SelectAll(ids.count(::isOn), ids.size, { setAll(ids, true) }, { setAll(ids, false) })
                    }
                }
                items(group, key = { it.id }) { item ->
                    FixLine(item, on = isOn(item.id), enabled = running == null, picked = item.id in choices.picks, onToggle = { flip(item.id) }) {
                        spelling = item
                    }
                }
            }

            // Missing details: songs with no album, or with Relabel every song, looked up online only
            // when asked.
            val fills = items.filter { it.kind == CleanUp.Kind.MISSING_DETAILS }
            item(key = "h:missing") {
                MusicHeading(if (relabel) "RELABEL · EVERY SONG" else "MISSING DETAILS") {
                    val ids = fills.map { it.id }
                    if (running == null) SelectAll(ids.count(::isOn), ids.size, { setAll(ids, true) }, { setAll(ids, false) })
                }
            }
            item(key = "missing") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 4.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(colors.sunken)
                        .border(1.dp, colors.lineSoft, RoundedCornerShape(11.dp))
                        .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                missing.running && missing.total > 0 -> "Looking up ${missing.done} of ${missing.total}"
                                missing.running -> "Getting ready"
                                askable > 0 && relabel -> "Look up every song"
                                askable > 0 -> "Find the album, year, numbers and cover"
                                missing.asked.isNotEmpty() -> "Looked up " + plural(missing.asked.size, "song", "songs") + ", found " + missing.found.size
                                relabel -> "Every song is looked up"
                                else -> "Every song has an album"
                            },
                            fontSize = 13.sp,
                        )
                        Text(
                            when {
                                (askable > 0 || missing.running) && relabel ->
                                    plural(askable, "song", "songs") + " to ask about. Sends only titles, artists and ids to " + SOURCES + "."
                                askable > 0 || missing.running ->
                                    plural(askable, "song has", "songs have") + " no album. Sends only titles and artists to " + SOURCES + "."
                                relabel -> "A song no source knows is left as it is."
                                else -> "Only empty tags are filled. A song with an album is left as it is."
                            },
                            fontSize = 11.sp,
                            color = colors.fg3,
                        )
                    }
                    when {
                        missing.running -> HeadingAction("Stop") { MissingDetails.stop() }
                        askable > 0 && running == null -> HeadingAction("Look up") { songs?.let { MissingDetails.start(vm, it, every = relabel) } }
                    }
                }
            }
            items(fills, key = { it.id }) { item ->
                FixLine(item, on = isOn(item.id), enabled = running == null, picked = false, onToggle = { flip(item.id) }) {}
            }

            // Copies an effect gives back: only those whose original is in All Music, none ticked
            // until the person ticks it, and moved only through the Bin's own question.
            if (copies.isNotEmpty()) {
                item(key = "h:copies") {
                    MusicHeading("COPIES AN EFFECT GIVES BACK") {
                        if (running == null) {
                            val all = copies.map { it.path }
                            SelectAll(all.count { it in ticked }, all.size, { ticked = ticked + all }, { ticked = ticked - all.toSet() })
                            if (ticked.isNotEmpty()) {
                                HeadingAction("Move to Bin") {
                                    val paths = ticked.toList()
                                    vm.statPaths(paths) { nodes ->
                                        vm.confirmDeleteOf(nodes) {
                                            // Only what really left: a row unticked in the question,
                                            // or a file the Bin refused, stays listed and ticked.
                                            scope.launch {
                                                // which ones did you delete behind my back
                                                val gone = Relabel.whatLeft(paths, exists = { p -> runCatching { vm.vfs.stat(p) != null }.getOrDefault(true) })
                                                binned = binned + gone
                                                ticked = ticked - gone
                                                LibraryCache.changed()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                items(copies, key = { Relabel.copyId(it.path) }) { c ->
                    FixRow(
                        on = c.path in ticked,
                        enabled = running == null,
                        onToggle = { ticked = if (c.path in ticked) ticked - c.path else ticked + c.path },
                        to = AnnotatedString(titles[c.path] ?: c.path.name),
                        from = AnnotatedString("a copy of " + (titles[c.original] ?: c.original.name) + " · " + c.path.name),
                        why = Relabel.describe(c),
                        whyInk = colors.fg3,
                        change = null,
                    )
                }
            }
        }

        // Over the list's foot, the one action and what it promises. No mini player here: the
        // page is a task, and Apply is its one button.
        val line = colors.lineSoft
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { barPx = it.height }
                .background(MaterialTheme.colorScheme.surface)
                .drawBehind { drawLine(line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (rename) "Old tags and names are kept; Undo restores every file." else "Old tags are kept; Undo restores every file.", fontSize = 11.sp, color = colors.fg2, modifier = Modifier.weight(1f))
            val can = toFix > 0 && running == null
            Box(
                Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (can) colors.accent else colors.high)
                    .clickable(enabled = can) { plan?.let { CleanUpRun.apply(vm, it.edits, it.covers, rename = rename) } }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when {
                        running != null -> "Writing…"
                        toFix == 0 -> "Apply"
                        else -> "Apply to " + plural(toFix, "file", "files")
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (can) MaterialTheme.colorScheme.onPrimary else colors.fg3,
                )
            }
        }

        val done = run as? CleanUpRun.State.Done
        UndoNote(
            message = done?.takeIf { !it.undoing && it.written > 0 }?.let { "Changed " + plural(it.written, "file", "files") },
            onUndo = { CleanUpRun.undo(vm) },
            onGone = { CleanUpRun.seen() },
            undone = null,
        )
    }

    spelling?.let { item ->
        SpellingDialog(
            item = item,
            current = item.to,
            onDismiss = { spelling = null },
        ) { text ->
            pick(item.id, text)
            spelling = null
        }
    }
}

/** The page's groups, in its order, each under its heading. Even splits come first, on their own. */
private val GROUPS = listOf(
    CleanUp.Kind.ARTIST_SPELLING to "ARTISTS SPELLED MORE THAN ONE WAY",
    CleanUp.Kind.ALBUM_SPELLING to "ALBUMS SPELLED MORE THAN ONE WAY",
    CleanUp.Kind.TITLE_REPAIR to "DOWNLOAD STAMPS AND JUNK IN TITLES",
    CleanUp.Kind.ARTIST_FROM_TITLE to "ARTIST IN THE TITLE, NOT IN ITS TAG",
    CleanUp.Kind.TITLE_JUNK to "JUNK IN TITLES",
    CleanUp.Kind.ARTIST_IN_TITLE to "ARTIST ONLY IN THE TITLE",
    CleanUp.Kind.FANCY_LETTERS to "STYLED LETTERS WRITTEN PLAIN",
)

/** Where a lookup asks, in the order it asks ([OnlineTags]). */
private const val SOURCES = "MusicBrainz, Deezer and iTunes"

/**
 * A list's Select all and Unselect all, at the end of its heading: each shows while it would
 * change something, so a list with some lines ticked shows both. [on] of [total] are ticked.
 */
@Composable
private fun SelectAll(on: Int, total: Int, select: () -> Unit, unselect: () -> Unit) {
    if (total == 0) return
    if (on < total) HeadingAction("Select all", onClick = select)
    if (on > 0) HeadingAction("Unselect all", onClick = unselect)
}

/** One line of the page's panel: what it does, a line on what it means, and its switch. */
@Composable
private fun SwitchLine(title: String, sub: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = if (enabled) Color.Unspecified else colors.fg3)
            Text(sub, fontSize = 11.sp, color = colors.fg3)
        }
        PanelSwitch(on, if (enabled) colors.accent else colors.fg3)
    }
}

/** One fix that is not an even split: what it becomes, what it was (struck through), and why. */
@Composable
private fun FixLine(
    item: CleanUp.Item,
    on: Boolean,
    enabled: Boolean,
    picked: Boolean,
    onToggle: () -> Unit,
    onChange: () -> Unit,
) {
    val colors = Filet.colors
    val struck = SpanStyle(color = colors.bad, textDecoration = TextDecoration.LineThrough)
    val quiet = SpanStyle(color = colors.fg3, fontSize = 11.sp)
    val spelling = item.kind == CleanUp.Kind.ARTIST_SPELLING || item.kind == CleanUp.Kind.ALBUM_SPELLING
    // A lookup line names the song as it is now, then each key it writes with its old and new value.
    val keys = item.kind == CleanUp.Kind.MISSING_DETAILS && item.changes.isNotEmpty()
    val to = if (keys) {
        buildAnnotatedString {
            append(item.from.firstOrNull().orEmpty())
            item.artist?.takeIf { it.isNotBlank() }?.let { a -> withStyle(quiet) { append(" · $a") } }
        }
    } else buildAnnotatedString {
        append(item.to.orEmpty())
        when {
            (item.kind == CleanUp.Kind.ARTIST_IN_TITLE || item.kind == CleanUp.Kind.ARTIST_FROM_TITLE) && item.artist != null -> append(" · " + item.artist)
            item.kind == CleanUp.Kind.ALBUM_SPELLING && item.by != null -> withStyle(quiet) { append(" · " + item.by) }
            item.kind == CleanUp.Kind.TITLE_JUNK && item.track > 0 -> withStyle(quiet) { append(" · track ${item.track}") }
        }
    }
    val from = if (keys) null else buildAnnotatedString {
        if (spelling) {
            item.from.forEachIndexed { i, text ->
                if (i > 0) append(" · ")
                withStyle(struck) { append(text) }
                item.all.firstOrNull { it.text == text }?.let { append(" ${it.files}") }
            }
        } else if (item.kind == CleanUp.Kind.MISSING_DETAILS) {
            // The song the details are for; its title stays as it is.
            append(item.from.firstOrNull().orEmpty())
        } else {
            withStyle(struck) { append(item.from.firstOrNull().orEmpty()) }
            if (item.kind == CleanUp.Kind.ARTIST_IN_TITLE) append(", no artist")
        }
    }
    val why = if (spelling) {
        val total = item.all.sumOf { it.files }
        val kept = item.all.firstOrNull { it.text == item.to }?.files
        when {
            picked && kept != null -> "your pick; $kept of $total tracks say this"
            picked -> "your spelling; no track says it yet"
            else -> "$kept of $total tracks already say this"
        }
    } else {
        item.why
    }
    FixRow(
        on = on,
        enabled = enabled,
        onToggle = onToggle,
        to = to,
        from = from,
        why = why.ifEmpty { null },
        // A guess says so in the warning colour; it starts unticked as well.
        whyInk = if (item.strong) colors.good else colors.warn,
        change = if (spelling && enabled) onChange else null,
    ) {
        if (keys) {
            Column(Modifier.padding(top = 4.dp, bottom = 2.dp)) {
                for (c in item.changes) {
                    MetaRow(c.key, c.new, onRemove = null, found = true, was = c.old.orEmpty(), inset = 0.dp, onChange = null)
                }
            }
        }
    }
}

/**
 * A line on the page: the round check, what the tag becomes, what it says now, and why; Change at
 * the end where the spelling kept can be another. [extra] sits under the words (a tie's pills).
 */
@Composable
private fun FixRow(
    on: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    to: AnnotatedString,
    from: AnnotatedString?,
    why: String?,
    whyInk: Color,
    change: (() -> Unit)?,
    extra: @Composable () -> Unit = {},
) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .padding(top = 2.dp)
                .size(18.dp)
                .clip(CircleShape)
                .then(if (on) Modifier.background(colors.accent) else Modifier.border(1.5.dp, colors.fg3, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(FiletIcons.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(to, fontSize = 14.sp)
            if (from != null) Text(from, fontSize = 11.5.sp, color = colors.fg3, modifier = Modifier.padding(top = 1.dp))
            if (why != null) Text(why, fontSize = 10.5.sp, color = whyInk, modifier = Modifier.padding(top = 1.dp))
            extra()
        }
        if (change != null) {
            Text(
                "Change",
                fontSize = 12.sp,
                color = colors.accent,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = change).padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

/** One spelling to settle an even split with, or "Type one…". */
@Composable
private fun TiePill(text: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(8.dp)
    Text(
        text,
        fontSize = 12.sp,
        color = if (on) colors.accent else colors.fg2,
        modifier = Modifier
            .clip(shape)
            .border(1.dp, if (on) colors.accent else colors.lineSoft, shape)
            .background(if (on) colors.accent.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/** Change, or Type one: the spellings the files use, each with its count, or one typed in. */
@Composable
private fun SpellingDialog(item: CleanUp.Item, current: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val colors = Filet.colors
    var typed by remember { mutableStateOf(current.orEmpty()) }
    Dlg(onDismiss = onDismiss, dismissOnScrim = false) {
        DlgHeader(
            icon = FiletIcons.Rename,
            title = "Spell it",
            sub = if (item.kind == CleanUp.Kind.ALBUM_SPELLING) listOfNotNull("An album", item.by).joinToString(" by ") else "An artist",
            onClose = onDismiss,
        )
        DlgBody {
            DlgSection("Spellings here")
            for (s in item.all) {
                val on = typed == s.text
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { typed = s.text }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        if (on) FiletIcons.Check else FiletIcons.Circle, null,
                        tint = if (on) colors.accent else colors.fg3,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(s.text, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                    Text(plural(s.files, "track", "tracks"), fontSize = 11.sp, color = colors.fg3)
                }
            }
            DlgField(label = "Or type one", value = typed, onValue = { typed = it })
            DlgCaption("The files in this line that spell it another way take this spelling.")
        }
        DlgFooter {
            DlgBtn("Cancel", onClick = onDismiss)
            DlgSpacer()
            DlgBtn("Use it", kind = BtnKind.PRIMARY) { if (typed.isNotBlank()) onPick(typed.trim()) }
        }
    }
}
