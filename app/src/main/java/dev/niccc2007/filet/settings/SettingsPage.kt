package dev.niccc2007.filet.settings

import dev.niccc2007.filet.data.PrefKeys
import dev.niccc2007.filet.browser.TapView
import dev.niccc2007.filet.data.Prefs
import dev.niccc2007.filet.ui.tabs.HintInfo
import dev.niccc2007.filet.ui.tabs.HoldHint
import dev.niccc2007.filet.browser.ago
import dev.niccc2007.filet.data.SettingsHome
import androidx.compose.material3.OutlinedTextField
import dev.niccc2007.filet.home.FeedExclusions
import androidx.compose.material3.LocalTextStyle
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import dev.niccc2007.filet.data.FiletStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import dev.niccc2007.filet.ui.dialogs.CopiedCheck
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SectionLabel
import dev.niccc2007.filet.data.AccentChoice
import dev.niccc2007.filet.data.TabSize
import dev.niccc2007.filet.data.ThemeChoice
import dev.niccc2007.filet.data.ViewStep
import dev.niccc2007.filet.handlers.OpenerPicker
import dev.niccc2007.filet.handlers.defaultOpenersSection
import dev.niccc2007.filet.handlers.eqName
import dev.niccc2007.filet.index.CrawlEnd
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.theme.seam
import dev.niccc2007.filet.ui.downCue
import kotlinx.coroutines.launch

/**
 * Settings.
 *
 * Every row here changes something observable immediately. Rule R1 forbids a toggle whose
 * handler is a TODO, so a setting that is not wired is simply absent from this file.
 */
/**
 * A section heading that actually separates.
 *
 * Settings were packed, with no visual distinction between the interface options, the general
 * ones and the rest. The old heading was 9.5sp grey micro-caps with 7dp of padding -
 * technically a label, visually a row like any other, so eleven controls read as one
 * undifferentiated list.
 *
 * Three changes, and the first is the one that does the work: **space above**. A group is
 * defined by the gap before it far more than by its title. Then a title at reading size rather
 * than caption size, and a sentence saying what the group is for, which doubles as the answer
 * to "which section is this setting in".
 *
 * 20dp above rather than the 26 it was. The rows under it were slimmed (see [CompactSwitch]),
 * and a gap sized for 66dp rows read as a missing row once they were 44.
 */
@Composable
internal fun SettingsSection(title: String, subtitle: String, first: Boolean = false) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(top = if (first) 8.dp else 20.dp)) {
        Text(
            title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.fg2,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp),
        )
        if (subtitle.isNotEmpty()) {
            Text(
                subtitle,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = colors.fg3,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 9.dp),
            )
        } else {
            Spacer(Modifier.height(9.dp))
        }
        HorizontalDivider(color = colors.seam)
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * A group heading inside a section: accent, small capitals, letter-spaced.
 *
 * For a section that answers more than one question - Row details asks what goes on the line,
 * what goes in the column and how a date is written - so its controls read as three short groups
 * instead of one long stack. Accent rather than grey so it cannot be mistaken for a row's label.
 */
@Composable
internal fun SettingsSubHead(title: String, hint: String? = null) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 4.dp)) {
        Text(
            title.uppercase(java.util.Locale.US),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp,
            color = colors.accent,
        )
        if (hint != null) {
            Text(
                hint,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                color = colors.fg3,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Settings, in seven rooms named for what somebody is trying to change.
 *
 * ## Why the rooms are named for the reader's goal and not for the code
 *
 * The first version grouped the rows by where they already sat, and the result had a room called
 * Files holding gestures, one-handed layout, both bar editors and the tree view - things a person
 * looking for "how do I change the swipe" would never open Files to find. Android's own settings
 * guidance asks for titles that are brief and meaningful rather than a vague catch-all, and for a
 * screen of more than 10-15 items to be split. Firefox's 2017 preferences redesign reported a 30%
 * gain in task success from fewer, task-named categories, and a later one removed a "General"
 * page for the reason Files failed here: unrelated controls under a label that predicts none of
 * them. So each room has to pass one test - given only the label, would somebody guess what is
 * inside it?
 *
 *  - **Appearance** - how it looks: theme, palette, sizes, how much of a name shows.
 *  - **Browsing** - how folders behave: where it opens, tabs coming back, the tree, folders
 *    first, which app opens which file.
 *  - **Controls** - what a finger does: swipes, one-handed layout, and which buttons sit on the
 *    two bars.
 *  - **Playback** - the music and video players: their look, the beat, the disc, and how
 *    playback behaves.
 *  - **Reading** - how documents read: text size, the column, tables, and web pictures. The same
 *    values the Aa panel on a document moves, for every document at once.
 *  - **Search** - the index and its state.
 *  - **Storage and access** - what Filet may see: Android's grants, root and
 *    Termux, which are both ways of reaching storage that is otherwise closed.
 *  - **Maintenance** - looking after the app itself: updates, logs, and moving the setup to
 *    another phone.
 *
 * Every control is in exactly one room. A setting that seems to belong in two is a setting whose
 * label is wrong, and duplicating it would give "where did I change that" two answers.
 *
 * ## Why this is a tab strip and not a longer list
 *
 * There are over forty controls and they were one scroll. Settings is ONE place somebody goes,
 * so the rooms are tabs inside it rather than seven destinations in the navigation, and the tab
 * is remembered for the session so coming back lands where you were.
 */
enum class SettingsGroup(val label: String) {
    APPEARANCE("Appearance"),
    BROWSING("Browsing"),
    CONTROLS("Controls"),
    /**
     * Every viewer and player: how they open, play, sound and read. Playback and Reading were
     * two tabs, and Reading held four rows; a tab that thin is a tap that finds almost nothing.
     */
    VIEWERS("Viewers"),
    STORAGE("Storage"),

    /**
     * How this phone talks to others: what it does when another phone sends something. The
     * transfer settings join it here, so networking has one room rather than rows in three.
     */
    NETWORK("Network"),

    /** Filet itself: permissions, its own work in Activity and the cards, updates, logs. */
    MAINTENANCE("System"),

    /**
     * Debug builds only - see [DeveloperCard]. Filtered out of the tab strip in a release,
     * rather than shown and empty, because a tab that opens onto nothing reads as a fault.
     */
    DEVELOPER("Developer"),
    ;

    companion object {
        /** The groups this build actually has. */
        val shown: List<SettingsGroup>
            get() = entries.filter { it != DEVELOPER || dev.niccc2007.filet.BuildConfig.DEBUG }

        /**
         * Where a tab kept from an earlier version now lives. Playback and Reading became Viewers,
         * Search went into Browsing, and Activity into System (its Nearby rows into Network).
         * Bug avoided here: the kept name of a tab that no longer exists matched nothing, and the
         * page fell back to Appearance, so a return to Settings opened somewhere unexplained.
         */
        private val MOVED = mapOf(
            "PLAYBACK" to VIEWERS,
            "READING" to VIEWERS,
            "SEARCH" to BROWSING,
            "ACTIVITY" to MAINTENANCE,
        )

        /** The tab saved as [name], following a tab that moved; null for a name never used. */
        fun kept(name: String): SettingsGroup? = entries.firstOrNull { it.name == name } ?: MOVED[name]
    }
}

/**
 * The parts a tab is split into, each its own page under a row of segments below the tab strip.
 * Only Viewers has them: General, then each player with its own Sound, then Documents and Ebooks,
 * because one page of every viewer's rows ran long and put a player's sound away from the player.
 *
 * The page writes each part as `if (part == SettingsPart.X)`, which the settings index reads
 * (tools/make-settings-index.mjs), so a search result opens its part before it scrolls.
 */
enum class SettingsPart(val tab: SettingsGroup, val label: String) {
    GENERAL(SettingsGroup.VIEWERS, "General"),
    MUSIC(SettingsGroup.VIEWERS, "Music"),
    VIDEO(SettingsGroup.VIEWERS, "Video"),
    DOCUMENTS(SettingsGroup.VIEWERS, "Documents"),
    EBOOKS(SettingsGroup.VIEWERS, "Ebooks");

    companion object {
        /** [tab]'s parts, in order; empty for a tab of one page. */
        fun of(tab: SettingsGroup): List<SettingsPart> = entries.filter { it.tab == tab }

        /** The part [kept] if it is one of [tab]'s, else the tab's first; null for a tab with none. */
        fun shown(tab: SettingsGroup, kept: SettingsPart): SettingsPart? =
            of(tab).let { parts -> if (kept in parts) kept else parts.firstOrNull() }
    }
}


@Composable
fun SettingsPage(vm: BrowserViewModel) {
    val prefs = vm.prefs
    val theme by prefs.theme.collectAsState()
    val accent by prefs.accent.collectAsState()
    val step by prefs.viewStep.collectAsState()
    val notices by prefs.notices.collectAsState()
    var openNotices by remember { mutableStateOf(emptySet<dev.niccc2007.filet.jobs.NoticeGroup>()) }
    val restoreTabs by prefs.restoreTabs.collectAsState()
    val pagesInNewTab by prefs.pagesInNewTab.collectAsState()
    val newTabBeside by prefs.newTabBeside.collectAsState()
    val upRow by prefs.upRow.collectAsState()
    val storedBar by prefs.bottomBar.collectAsState()
    val sort by prefs.sort.collectAsState()
    val indexOn by prefs.indexEnabled.collectAsState()
    val indexAuto by prefs.indexAuto.collectAsState()
    val searchReveals by prefs.searchReveals.collectAsState()
    val listenMinutes by prefs.listenMinutes.collectAsState()
    val stopConfirm by prefs.stopConfirm.collectAsState()
    val verboseLogs by prefs.verboseLogs.collectAsState()
    val updatesOn by vm.updateNotificationsOn.collectAsState()
    val selectionBar by prefs.selectionBar.collectAsState()
    val barPlace by prefs.barPlace.collectAsState()
    val pillButtons by prefs.pillButtons.collectAsState()
    val musicUninterrupted by prefs.musicUninterrupted.collectAsState()
    val videoUninterrupted by prefs.videoUninterrupted.collectAsState()
    val videoNextPlays by prefs.videoNextPlays.collectAsState()
    val videoSkip by prefs.videoSkipSeconds.collectAsState()
    val videoPip by prefs.videoPipOnHome.collectAsState()
    val pipOnLeave = dev.niccc2007.filet.handlers.pipOnLeaveOffered(LocalContext.current)
    val playerFace by prefs.playerFace.collectAsState()
    // Hoisted out of the look-picker row below: the beat settings are scoped to the
    // look that is selected, and a LazyColumn's items cannot see a value declared
    // inside one of their siblings.
    val face = dev.niccc2007.filet.playback.PlayerFace.of(playerFace)
    val pitchMode by prefs.pitchMode.collectAsState()
    val musicSound by prefs.soundOf(dev.niccc2007.filet.playback.SoundTarget.MUSIC).collectAsState()
    val videoSound by prefs.soundOf(dev.niccc2007.filet.playback.SoundTarget.VIDEO).collectAsState()
    // What this phone has, for the effects it can be offered: no reverb, no Reverb row.
    val soundOffers = dev.niccc2007.filet.playback.Sound.of(LocalContext.current).offers
    val resumePlayback by prefs.resumePlayback.collectAsState()
    val rootVolumes by prefs.rootVolumes.collectAsState()
    val nameLines by prefs.nameLines.collectAsState()
    val discGlow by prefs.discGlow.collectAsState()
    val beatPulse by prefs.beatPulse.collectAsState()
    val pulseDepth by prefs.pulseDepth.collectAsState()
    val waveGap by prefs.waveGap.collectAsState()
    val glowSpill by prefs.glowSpill.collectAsState()
    val treeView by prefs.treeView.collectAsState()
    val treeBackFolds by prefs.treeBackFolds.collectAsState()
    val listIconScale by prefs.listIconScale.collectAsState()
    val reachMode by prefs.reachMode.collectAsState()
    val reachSpace by prefs.reachSpace.collectAsState()
    val reachBottom by prefs.reachBottom.collectAsState()
    val reachHideBars by prefs.reachHideBars.collectAsState()
    val reachSideways by prefs.reachSideways.collectAsState()
    val reachLockup by prefs.reachLockup.collectAsState()
    val splitFit by prefs.splitFit.collectAsState()
    val deviceTier by prefs.deviceTier.collectAsState()
    val scratchAudio by prefs.scratchAudio.collectAsState()
    val discTurn by prefs.discTurnMs.collectAsState()
    val glowStrength by prefs.glowStrength.collectAsState()
    val paneSwipe by prefs.paneSwipe.collectAsState()
    val paneSwipeAt by prefs.paneSwipeAt.collectAsState()
    val tabSize by prefs.tabSize.collectAsState()
    val scrollCues by prefs.scrollCues.collectAsState()
    val entry by prefs.entry.collectAsState()
    // Read once per visit. The line goes on the next visit after the first hint, never during
    // this one: it sits above the list, and taking it away while somebody is scrolling moved
    // every row by its height under their finger.
    val hintLine = remember { !prefs.settingsHintsSeen.value }
    val hintOpened = remember(prefs) { { prefs.setSettingsHintsSeen(true) } }
    var pickingOpenerFor by remember { mutableStateOf<String?>(null) }
    val colors = Filet.colors

    // Kept with the tab, through a switch to another tab and through a restart, and each page
    // keeps its own scroll.
    //
    // Bug identified here: the page was held in a plain `remember`, so it lasted only as long
    // as the composition - and switching to another tab disposes it. Every return to Settings
    // landed on Appearance, whichever page had been open seconds before. The page was once left
    // out of the saved state on purpose, on the theory that a page restored a week later would
    // open somewhere unexplained; in use, a tab coming back exactly as it was left is the
    // expected behaviour, and Settings is a tab like any other.
    var group by dev.niccc2007.filet.browser.rememberKept(
        "settings.group", SettingsGroup.APPEARANCE, save = { it.name }, load = SettingsGroup::kept,
    )
    // Which part of a tab with parts is open (SettingsPart). Kept like the tab.
    var keptPart by dev.niccc2007.filet.browser.rememberKeptEnum("settings.part", SettingsPart.GENERAL)
    val part = SettingsPart.shown(group, keptPart)

    // The pane's search box. While it has letters in it the page is the settings that match -
    // see SettingsResults - and a tap goes to that setting's tab, brings its row into view and
    // marks it.
    val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
    val listState = dev.niccc2007.filet.browser.rememberKeptListState("settings:" + group.name + (part?.let { ":" + it.name } ?: ""))
    val marks = remember { HashMap<String, Int>() }
    var target by remember { mutableStateOf<Pair<String, Long>?>(null) }
    // A row asked for from elsewhere in Filet: its tab, then the row, as a search result is.
    val jump by SettingsJump.to.collectAsState()
    androidx.compose.runtime.LaunchedEffect(jump) {
        val wanted = jump ?: return@LaunchedEffect
        SETTINGS_INDEX.firstOrNull { it.key == wanted }?.let { e ->
            group = e.tab
            e.part?.let { keptPart = it }
            target = e.key to System.nanoTime()
        }
        SettingsJump.taken()
    }
    androidx.compose.runtime.LaunchedEffect(target) {
        val (key, _) = target ?: return@LaunchedEffect
        // The tab's list is rebuilt for its part on the next frame, and its anchors with it.
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        marks[key]?.let { listState.animateScrollToItem(it) }
        // glow a bit longer so they notice
        kotlinx.coroutines.delay(dev.niccc2007.filet.ui.PULSE_MS + 200L)
        target = null
    }

    androidx.compose.runtime.CompositionLocalProvider(
        dev.niccc2007.filet.ui.tabs.LocalHintOpened provides hintOpened,
        dev.niccc2007.filet.ui.tabs.LocalSettingPulse provides target,
    ) {
    Column(Modifier.fillMaxSize()) {
        // The strip scrolls, because seven labels do not fit across a narrow phone and shrinking
        // them to fit is how a tab strip becomes unreadable. `HScroll` so the edge says there
        // is more - which is the whole rule the scroll-cue checker enforces.
        dev.niccc2007.filet.ui.HScroll(
            contentPadding = 12.dp,
            spacing = 6.dp,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        ) {
            for (g in SettingsGroup.shown) {
                val on = g == group
                Text(
                    g.label,
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else colors.fg2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (on) colors.accent else colors.sunken)
                        .clickable { group = g }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }
        // A tab's parts, under its name: segments, so they read as inside the tab, not as tabs.
        if (part != null && query.isBlank()) SettingsParts(SettingsPart.of(group), part) { keptPart = it }
        // The seam: the strip above is raised, which lineSoft equals in every dark palette.
        HorizontalDivider(color = colors.seam)
        // Until the first hint has been opened and closed. The descriptions stopped being
        // printed, and nothing else on the page says a hold does anything.
        if (hintLine) {
            Text(
                "Tap ⓘ or hold a setting for details.",
                fontSize = 11.sp,
                color = colors.fg3,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.sunken)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
        if (query.isNotBlank()) {
            SettingsResults(query) { e ->
                group = e.tab
                e.part?.let { keptPart = it }
                target = e.key to System.nanoTime()
                vm.focusedPane()?.openSearch(false)
            }
        } else
    LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
    // Counted, so a search result can be scrolled to: see AnchoredList and each anchor() below.
    marks.clear()
    with(AnchoredList(this, marks)) {
        if (group == SettingsGroup.APPEARANCE) {
        item { SettingsSection("Appearance", "", first = true) }
        anchor(Prefs.K_THEME)
        item {
            SegmentRow("Theme", ThemeChoice.entries.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }, theme.ordinal, key = Prefs.K_THEME) {
                prefs.setTheme(ThemeChoice.entries[it])
            }
        }
        anchor(Prefs.K_ACCENT)
        item {
            SegmentRow("Palette", listOf("Slate", "Ember", "Moss", "Ink"), accent.ordinal, key = Prefs.K_ACCENT) {
                prefs.setAccent(AccentChoice.entries[it])
            }
        }
        anchor(dev.niccc2007.filet.signet.LaunchIntro.KEY_INTRO)
        item {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var intro by remember { mutableStateOf(dev.niccc2007.filet.signet.LaunchIntro.enabled(ctx)) }
            ToggleRow(
                "Opening animation",
                hint = "Your app icon, animated, as Filet opens from the home screen. A tap skips it.",
                checked = intro,
                key = dev.niccc2007.filet.signet.LaunchIntro.KEY_INTRO,
            ) {
                intro = it
                dev.niccc2007.filet.signet.LaunchIntro.setEnabled(ctx, it)
            }
        }
        item {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row {
                    Text("View", fontSize = 12.sp, color = colors.fg2, modifier = Modifier.weight(1f))
                    Text(ViewStep.of(step).label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                }
                Slider(
                    value = step.toFloat(),
                    onValueChange = { prefs.setViewStep(it.toInt()) },
                    valueRange = 1f..6f,
                    steps = 4,
                )
            }
        }

        anchor(Prefs.K_TAB_SIZE)
        item {
            SegmentRow("Tab size", TabSize.entries.map { it.label }, tabSize.ordinal, hint = "Size of the tabs along the top.", key = Prefs.K_TAB_SIZE) {
                prefs.setTabSize(TabSize.entries[it])
            }
        }
        anchor(Prefs.K_NAME_LINES)
        item {
            // Issue #11, and the request was specific: show the whole name by letting it wrap,
            // NOT by scrolling it past. A marquee does show all of it eventually, and
            // "eventually" is the objection - a list is read by scanning, and a name that has
            // to be waited for cannot be scanned.
            Column {
                SegmentRow(
                    "Name lines",
                    listOf("1", "2", "3", "4"),
                    (nameLines - 1).coerceIn(0, 3),
                    hint = if (nameLines <= 1) "Long names end in an ellipsis." else "Long names wrap onto $nameLines lines.",
                    key = Prefs.K_NAME_LINES,
                ) { prefs.setNameLines(it + 1) }
            }
        }

        // ── scroll cues: how a list or a strip shows there is more of it (ui/ScrollCue.kt) ──
        item { SettingsSection("Scroll cues", "") }
        anchor(Prefs.K_SCROLL_SIDE)
        item {
            val all = dev.niccc2007.filet.ui.SideCue.entries
            SegmentRow(
                "Sideways", all.map { it.label }, scrollCues.side.ordinal, fresh = true,
                hint = "How the end of a strip that scrolls sideways shows there is more.", key = Prefs.K_SCROLL_SIDE,
            ) { prefs.setScrollSide(all[it]) }
        }
        anchor(Prefs.K_SCROLL_DOWN)
        item {
            val all = dev.niccc2007.filet.ui.DownCue.entries
            SegmentRow(
                "Down", all.map { it.label }, scrollCues.down.ordinal, fresh = true,
                hint = "Lists, dialogues, menus and pickers that scroll down.", key = Prefs.K_SCROLL_DOWN,
            ) { prefs.setScrollDown(all[it]) }
        }
        anchor(Prefs.K_SCROLL_TOP)
        item {
            val all = dev.niccc2007.filet.ui.TopCue.entries
            SegmentRow(
                "Back to the top", all.map { it.label }, scrollCues.top.ordinal, sub = true, fresh = true,
                // Said for the choice that is on, in full: the one-line version ("grown from a
                // small arrow or alone") read as a riddle to anyone who had not seen both.
                hint = when (scrollCues.top) {
                    dev.niccc2007.filet.ui.TopCue.MORPH ->
                        "Once you scroll down, a small up arrow sits at the top of the list. On a long list it turns " +
                            "into a Top button after the first screen: tap it to go back to the start."
                    dev.niccc2007.filet.ui.TopCue.PILL ->
                        "On a long list, a Top button shows at the top once you scroll past the first screen: tap it " +
                            "to go back to the start. No arrow shows before it."
                },
                key = Prefs.K_SCROLL_TOP,
            ) { prefs.setScrollTop(all[it]) }
        }
        anchor(Prefs.K_SCROLL_FILES)
        item {
            val all = dev.niccc2007.filet.ui.FileListCue.entries
            SegmentRow(
                "File list", all.map { it.label }, scrollCues.fileList.ordinal, sub = true, fresh = true,
                hint = "When the file list shows its down arrow: always, or until the folder is first scrolled.", key = Prefs.K_SCROLL_FILES,
            ) { prefs.setScrollFileList(all[it]) }
        }
        item { ScrollCuePreview() }

        // Legacy icons, place by place, and the app icon. See LegacyIconsSection.kt.
        legacyIconsSection()

        // ── what a row says besides its name ──
        //
        // Bug identified here: the row display was a stored preference that every listing read
        // and nothing could change. Its control had gone in an earlier rework, so the date
        // format, the folder counts and the date column were fixed at their defaults with the
        // code for all of it still in place. Found by the test that every preference read by the
        // app has something that writes it.
        //
        // Three groups under one title, because the section answers three different questions -
        // what goes on the line, what goes in the column, how a date is written - and as one
        // undivided stack of eight controls it read as a wall rather than as those three.
        item {
            SettingsSection(
                "Row details",
                "What a row in a file list says besides its name.",
            )
        }
        anchor(Prefs.K_E_PARTS)
        item {
            RowDetailCard(
                entry = entry,
                viewStep = step,
                onViewStep = { prefs.setViewStep(it) },
            ) { prefs.setEntry(it) }
        }
        // ── the column beside the name ──
        //
        // One choice per side rather than the two switches this replaced ("Count what is in
        // folders", "Date column"). The pair could put two columns on the right of a row - the
        // duplication that started this rework - and still could not say "the folder total
        // instead of the count". See `SideColumn`.
        //
        // Each side is offered only what can answer for it, from `SideColumn.optionsFor`, so
        // there is no chip here that would leave the column empty on every row it applies to.
        item { SettingsSubHead("Beside the name") }
        anchor(Prefs.K_E_SIDE_FILE)
        item {
            val options = remember { dev.niccc2007.filet.browser.SideColumn.optionsFor(isDir = false) }
            SegmentRow(
                "Files",
                options.map(dev.niccc2007.filet.browser.SideColumn::labelOf),
                options.indexOf(entry.sideFile),
                hint = "What sits on the right of a file's row, lined up down the list.",
                key = Prefs.K_E_SIDE_FILE,
            ) { prefs.setEntry(entry.copy(sideFile = options[it])) }
        }
        anchor(Prefs.K_E_SIDE_FOLDER)
        item {
            val options = remember { dev.niccc2007.filet.browser.SideColumn.optionsFor(isDir = true) }
            // Printed under the second of the pair whichever side chose the date, so the reason a
            // date vanishes in a split screen can be read without holding the row.
            val dateBeside = entry.sideFile == dev.niccc2007.filet.browser.DetailPart.DATE ||
                entry.sideFolder == dev.niccc2007.filet.browser.DetailPart.DATE
            SegmentRow(
                "Folders",
                options.map(dev.niccc2007.filet.browser.SideColumn::labelOf),
                options.indexOf(entry.sideFolder),
                hint = "What sits on the right of a folder's row, lined up down the list.",
                status = if (dateBeside) "A date needs a wide pane, so it hides when two panes share a phone screen." else null,
                key = Prefs.K_E_SIDE_FOLDER,
            ) { prefs.setEntry(entry.copy(sideFolder = options[it])) }
        }
        item { SettingsSubHead("Dates") }
        anchor(Prefs.K_E_REL)
        item {
            // Bug identified here: this hint promised "Today, Yesterday and weekday names", and
            // the list has never written a weekday - `EntryFormat.relativeDay` writes "today",
            // "yesterday" and "3 days ago". Printed as a status now, in the words the list uses.
            ToggleRow(
                "Relative dates",
                null,
                entry.relative,
                status = "today, yesterday, 3 days ago: for the last week",
                key = Prefs.K_E_REL,
            ) { prefs.setEntry(entry.copy(relative = it)) }
        }
        anchor(Prefs.K_E_STYLE)
        item {
            // The chips are a sample date written each way, not the names of the ways: "Named
            // month" asks the reader to imagine the result, and the result is the whole question.
            val styles = dev.niccc2007.filet.browser.DateStyle.entries
            val sampleAt = remember { System.currentTimeMillis() - 12L * 86_400_000L }
            SegmentRow(
                "Written as",
                styles.map { dev.niccc2007.filet.browser.EntryFormat.absolute(sampleAt, entry.copy(style = it)) },
                entry.style.ordinal,
                hint = styles.joinToString(" · ") { it.label },
                key = Prefs.K_E_STYLE,
            ) { prefs.setEntry(entry.copy(style = styles[it])) }
        }
        anchor(Prefs.K_E_ORDER)
        item {
            SegmentRow(
                "Order",
                dev.niccc2007.filet.browser.DateOrder.entries.map { it.label },
                entry.order.ordinal,
                key = Prefs.K_E_ORDER,
            ) { prefs.setEntry(entry.copy(order = dev.niccc2007.filet.browser.DateOrder.entries[it])) }
        }
        // Only where it does anything: a named month is joined with spaces whatever this says.
        if (entry.style == dev.niccc2007.filet.browser.DateStyle.NUMERIC) {
            anchor(Prefs.K_E_SEP)
            item {
                val seps = listOf("-", "/", ".")
                SegmentRow("Separator", seps, seps.indexOf(entry.separator).coerceAtLeast(0), sub = true, key = Prefs.K_E_SEP) {
                    prefs.setEntry(entry.copy(separator = seps[it]))
                }
            }
        }
        anchor(Prefs.K_E_TIME)
        item {
            // The two clocks are offered as what they print, for the reason "Written as" is.
            val times = dev.niccc2007.filet.browser.TimeOfDay.entries
            val sample = remember {
                java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 14)
                    set(java.util.Calendar.MINUTE, 32)
                }.timeInMillis
            }
            SegmentRow(
                "Time of day",
                times.map { t ->
                    t.pattern?.let { java.text.SimpleDateFormat(it, java.util.Locale.US).format(java.util.Date(sample)) } ?: "Off"
                },
                entry.time.ordinal,
                fresh = true,
                hint = "The time the file was last changed, after its date.",
                status = if (entry.time == dev.niccc2007.filet.browser.TimeOfDay.OFF) null else "When the file was last changed, beside its date.",
                key = Prefs.K_E_TIME,
            ) { prefs.setEntry(entry.copy(time = times[it])) }
        }
        }
        if (group == SettingsGroup.BROWSING) {
        item { SettingsSection("Browsing", "", first = true) }
        // First under Browsing, because the folder Filet opens on is where browsing starts.
        // It sat under Appearance on the reasoning that Home is what the app looks like when it
        // opens; that is true of the overview and false of a folder set as Home, which is the
        // case this row exists for.
        item {
            val home by prefs.homeFolder.collectAsState()
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Home folder", fontSize = 12.sp, color = colors.fg2)
                        Text(
                            home ?: "Home overview",
                            fontSize = 10.5.sp,
                            color = colors.fg3,
                            maxLines = 2,
                        )
                    }
                    // Only offered when there is something to undo. A reset button on a
                    // default is a control that does nothing.
                    if (home != null) SmallButton("Reset") { prefs.setHomeFolder(null) }
                }
            }
        }
        anchor(Prefs.K_RESTORE_TABS)
        item {
            ToggleRow(
                "Restore tabs",
                "Reopens the last session's tabs on start.",
                restoreTabs,
                key = Prefs.K_RESTORE_TABS,
            ) {
                prefs.setRestoreTabs(it)
            }
        }
        // A page already open in a tab is switched to whatever this says (PageTabs, #81).
        anchor(Prefs.K_PAGES_IN_NEW_TAB)
        item {
            ToggleRow(
                "Open pages in a new tab",
                "Settings, Tools and the other pages open beside the current tab instead of in it.",
                pagesInNewTab,
                key = Prefs.K_PAGES_IN_NEW_TAB,
            ) { prefs.setPagesInNewTab(it) }
        }
        anchor(Prefs.K_NEW_TAB_BESIDE)
        item {
            ToggleRow(
                "New tab beside the current one",
                "A tab made with + opens right after the tab you're in, not at the end of the strip.",
                newTabBeside,
                key = Prefs.K_NEW_TAB_BESIDE,
            ) { prefs.setNewTabBeside(it) }
        }
        anchor(Prefs.K_UP_ROW)
        item {
            ToggleRow(
                "Up row",
                "A folder named .. at the top of a folder's list goes up one folder. Hold it to select everything in the folder.",
                upRow,
                key = Prefs.K_UP_ROW,
            ) { prefs.setUpRow(it) }
        }
        anchor(Prefs.K_SHOW_GONE_FILES)
        item {
            val showGone by prefs.showGoneFiles.collectAsState()
            ToggleRow(
                "Show files of drives that are off",
                if (showGone) "Dimmed in the lists while their drive can't be reached." else "Left out of the lists until their drive is back.",
                showGone,
                key = Prefs.K_SHOW_GONE_FILES,
            ) { prefs.setShowGoneFiles(it) }
        }
        item { SettingsSection("Viewing options", "") }
        anchor(Prefs.K_TREE_VIEW)
        item {
            ToggleRow(
                "Tree view",
                "Shows folders as an expandable tree.",
                treeView,
                key = Prefs.K_TREE_VIEW,
            ) { prefs.setTreeView(it) }
        }
        // Disk map is a view like the tree: on in every file tab until it is switched off.
        anchor(dev.niccc2007.filet.storage.DiskLookPrefs.K_DISK_ON)
        item {
            val diskOn by vm.diskLook.on.collectAsState()
            ToggleRow(
                "Disk map",
                "Shows what each folder and file takes, over List, Grid or Tree.",
                diskOn,
                key = dev.niccc2007.filet.storage.DiskLookPrefs.K_DISK_ON,
            ) { vm.setDiskMapView(it, at = null) }
        }
        anchor(Prefs.K_LIST_ICON_SCALE)
        item {
            // The slider runs 0..1; the scale it stands for runs from LIST_ICON_MIN to MAX.
            val span = Prefs.LIST_ICON_MAX - Prefs.LIST_ICON_MIN
            SliderRow(
                "Icon size",
                "How big icons and thumbnails are in the compact, list and comfortable views. Grids keep their own sizes.",
                (listIconScale - Prefs.LIST_ICON_MIN) / span,
                status = "${(listIconScale * 100).toInt()}%",
                key = Prefs.K_LIST_ICON_SCALE,
            ) { prefs.setListIconScale(Prefs.LIST_ICON_MIN + it * span) }
        }
        anchor(Prefs.K_FOLDERS_FIRST)
        item {
            ToggleRow("Folders first", "Lists folders above files in every sort order.", sort.foldersFirst, key = Prefs.K_FOLDERS_FIRST) {
                prefs.setSort(sort.copy(foldersFirst = it))
            }
        }
        // Disk map's two look choices, also in the view menu while it is on.
        anchor(dev.niccc2007.filet.storage.DiskLookPrefs.K_DISK_SHOW)
        item {
            val show by vm.diskLook.show.collectAsState()
            SegmentRow(
                "Disk map shows",
                dev.niccc2007.filet.storage.DiskShow.entries.map { it.label },
                show.ordinal,
                fresh = true,
                hint = "How a row shows its share: lit up to it, a bar under it, or the size alone.",
                key = dev.niccc2007.filet.storage.DiskLookPrefs.K_DISK_SHOW,
            ) { vm.diskLook.setShow(dev.niccc2007.filet.storage.DiskShow.entries[it]) }
        }
        anchor(dev.niccc2007.filet.storage.DiskLookPrefs.K_DISK_LAYOUT)
        item {
            val layout by vm.diskLook.layout.collectAsState()
            SegmentRow(
                "Disk map layout",
                dev.niccc2007.filet.storage.DiskLayout.entries.map { it.label },
                layout.ordinal,
                fresh = true,
                hint = "Rows, or cards lit from the bottom. With Tree view on it is always rows.",
                key = dev.niccc2007.filet.storage.DiskLookPrefs.K_DISK_LAYOUT,
            ) { vm.diskLook.setLayout(dev.niccc2007.filet.storage.DiskLayout.entries[it]) }
        }
        item { SettingsSection("New files", "") }
        anchor(Prefs.K_FEED_RULES)
        item { FeedRulesCard(vm) }
        // Hidden by pointing, not by typing. A row in New files can be held to hide its folder,
        // and the two buttons here open the picker for a folder or for files - so the box above
        // is for patterns that have not appeared yet, and an exact place is never typed, where
        // it could be mistyped into a different real one. What is hidden is listed, with a way
        // back for each.
        item {
            val blocked by prefs.blockedFolders.collectAsState()
            val shown = remember(blocked) { blocked.sortedBy { it.lowercase() } }
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(
                    "Hidden folders and files",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("Choose a folder") { vm.pickNewFilesExclusion(folder = true) }
                    SmallButton("Choose files") { vm.pickNewFilesExclusion(folder = false) }
                }
                Spacer(Modifier.height(4.dp))
                if (shown.isEmpty()) {
                    Text(
                        "Nothing hidden here yet. Holding a row in New files hides its folder too.",
                        fontSize = 10.5.sp,
                        color = colors.fg3,
                    )
                } else {
                    for (path in shown) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    path.substringAfterLast('/').ifEmpty { path },
                                    fontSize = 12.sp,
                                    color = colors.fg2,
                                )
                                // The whole path, because two folders called "cache" is the
                                // normal case and the name alone cannot tell them apart.
                                Text(path, fontSize = 10.sp, color = colors.fg3, maxLines = 2)
                            }
                            SmallButton("Show") { vm.unblockHomeFolder(path) }
                        }
                    }
                }
            }
        }
        // Send to native index, done for the files nobody pressed it on: after each pass of the
        // index, what Android's own index is missing in these folders is sent to it
        // (media/NativeSweep.kt). Here because what it fixes shows in New files first.
        anchor(Prefs.K_NATIVE_SWEEP)
        item {
            val on by prefs.nativeSweep.collectAsState()
            val indexOn by prefs.indexEnabled.collectAsState()
            val auto by prefs.indexAuto.collectAsState()
            ToggleRow(
                "Send missed files to the native index",
                "As the index updates, files Android's own index is missing in the folders below are sent to it, " +
                    "so your apps can see them too. Hidden files, folders with a .nomedia, app folders and files " +
                    "still downloading are never sent. A run that sends something leaves a line in Activity.",
                on,
                status = if (on && !(indexOn && auto)) "Runs with the index's automatic updates, which are off." else null,
                key = Prefs.K_NATIVE_SWEEP,
            ) { prefs.setNativeSweep(it) }
        }
        anchor(Prefs.K_NATIVE_FOLDERS)
        item {
            val on by prefs.nativeSweep.collectAsState()
            val chosen by prefs.nativeFolders.collectAsState()
            val folders by androidx.compose.runtime.produceState<List<String>>(emptyList(), chosen) {
                // ask which folders the phone cares about. slowly
                value = runCatching { vm.nativeFolders() }.getOrDefault(emptyList())
            }
            var all by remember { mutableStateOf(false) }
            if (on) {
                Column(Modifier.padding(start = SUB_INDENT, end = 14.dp, top = 2.dp, bottom = 6.dp)) {
                    HoldHint(
                        "The folders it sends from. Out of the box, Android's standard folders on this phone and " +
                            "its SD card, Android/media and Filet/Received.",
                        key = Prefs.K_NATIVE_FOLDERS,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Folders it sends from", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                            HintInfo()
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallButton("Add a folder") { vm.pickNativeFolder() }
                        if (chosen != null) SmallButton("Reset") { vm.resetNativeFolders() }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (chosen == null) {
                            "The standard folders on this phone and its SD card, Android/media and Filet/Received."
                        } else {
                            "Your own list. Reset brings back the standard folders."
                        },
                        fontSize = 10.5.sp,
                        color = colors.fg3,
                    )
                    val shown = if (all || folders.size <= NATIVE_FOLDERS_SHOWN) folders else folders.take(NATIVE_FOLDERS_SHOWN)
                    for (path in shown) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(path.substringAfterLast('/').ifEmpty { path }, fontSize = 12.sp, color = colors.fg2)
                                Text(path, fontSize = 10.sp, color = colors.fg3, maxLines = 2)
                            }
                            SmallButton("Remove") { vm.removeNativeFolder(path) }
                        }
                    }
                    if (folders.size > NATIVE_FOLDERS_SHOWN) {
                        Text(
                            if (all) "Show fewer" else "Show all ${folders.size}",
                            fontSize = 11.5.sp,
                            color = colors.accent,
                            modifier = Modifier.clickable { all = !all }.padding(vertical = 6.dp),
                        )
                    }
                }
            }
        }
        // The search index, beside the native index rows above, so all indexing is in one place.
        // It was a tab of three rows; you go looking for it from search, and Browsing is where
        // Filet's search lives.
        item { SettingsSection("Search", "") }
        anchor(Prefs.K_SEARCH_REVEALS)
        item {
            SegmentRow(
                "Tapping a result",
                listOf("Show in folder", "Open it"),
                if (searchReveals) 0 else 1,
                hint = if (searchReveals) "Opens its folder and lights it. Tap it again to open it." else "Opens it at once.",
                key = Prefs.K_SEARCH_REVEALS,
            ) { i -> prefs.setSearchReveals(i == 0) }
        }
        anchor(Prefs.K_INDEX)
        item {
            ToggleRow(
                "Index files",
                "Makes whole-device search instant.",
                indexOn,
                key = Prefs.K_INDEX,
            ) {
                prefs.setIndexEnabled(it)
                vm.onIndexToggled(it)
            }
        }
        // Only with an index to keep. A switch for how the index updates, drawn while there is
        // no index, is a control with nothing behind it.
        if (indexOn) {
            anchor(Prefs.K_INDEX_AUTO)
            item {
                ToggleRow(
                    "Update automatically",
                    if (indexAuto) {
                        "Updates on open and while charging."
                    } else {
                        "Updates only when started manually."
                    },
                    indexAuto,
                    key = Prefs.K_INDEX_AUTO,
                ) {
                    prefs.setIndexAuto(it)
                    vm.onIndexAutoToggled(it)
                }
            }
            // Under "on its own", because it is one of the ways it is on its own - and only while
            // that is on, since Manual means nothing runs unasked, a listener included.
            if (indexAuto) {
                anchor(Prefs.K_LISTEN_MINUTES)
                item {
                    SegmentRow(
                        "Watch after leaving",
                        dev.niccc2007.filet.index.ListenWindow.CHOICES.map(dev.niccc2007.filet.index.ListenWindow::label),
                        dev.niccc2007.filet.index.ListenWindow.CHOICES.indexOf(listenMinutes).coerceAtLeast(0),
                        sub = true,
                        hint = dev.niccc2007.filet.index.ListenWindow.describe(listenMinutes),
                        key = Prefs.K_LISTEN_MINUTES,
                    ) { i -> prefs.setListenMinutes(dev.niccc2007.filet.index.ListenWindow.CHOICES[i]) }
                }
            }
        }
        item { IndexStatusCard(vm) }
        // Directly under Browsing, not at the bottom. Buried at the end of the page,
        // "where is that?" was the result.
        defaultOpenersSection(vm) { pickingOpenerFor = it }
        }
        if (group == SettingsGroup.CONTROLS) {
        item { SettingsSection("Gestures", "", first = true) }
        // The way back from the stop sheet's own "Don't ask again". Without it, the tick could be
        // undone only on the next stop that happened to interrupt a copy - which for most people
        // is never, so one tap would have been permanent with nowhere to see it.
        anchor(Prefs.K_STOP_CONFIRM)
        item {
            ToggleRow(
                "Confirm Shutdown Filet",
                if (stopConfirm) {
                    "Shows running work before Filet stops."
                } else {
                    "Stops at once unless work would be cut short."
                },
                stopConfirm,
                key = Prefs.K_STOP_CONFIRM,
            ) { prefs.setStopConfirm(it) }
        }
        anchor(Prefs.K_REACH_MODE)
        item {
            ToggleRow(
                "One-handed mode",
                if (reachMode) {
                    "Lists start low, and the bars are at the bottom."
                } else {
                    "Tabs, path and toolbar stay at the top."
                },
                reachMode,
                key = Prefs.K_REACH_MODE,
            ) { prefs.setReachMode(it) }
        }
        // Its choices, one step in and only while it is on: off, they would be four rows about a
        // mode nobody is using (browser/OneHand.kt).
        if (reachMode) {
            anchor(Prefs.K_REACH_SPACE)
            item {
                val spaces = dev.niccc2007.filet.browser.ReachSpace.entries
                SegmentRow(
                    "Space above lists",
                    spaces.map { it.label },
                    spaces.indexOf(reachSpace),
                    sub = true,
                    fresh = true,
                    hint = when (reachSpace) {
                        dev.niccc2007.filet.browser.ReachSpace.HEADER -> "The page's title and actions over half the screen, the rows low under them."
                        dev.niccc2007.filet.browser.ReachSpace.COMPACT -> "The page's title and actions at their own height, the rows higher."
                        dev.niccc2007.filet.browser.ReachSpace.PULL -> "Pull down at the top of a list to bring it within reach. Pull at the bottom to refresh."
                    },
                    key = Prefs.K_REACH_SPACE,
                ) { i -> prefs.setReachSpace(spaces[i]) }
            }
            // Only where there is a space above the list to fill: Compact has none.
            if (reachSpace != dev.niccc2007.filet.browser.ReachSpace.COMPACT) {
                anchor(Prefs.K_REACH_LOCKUP)
                item {
                    ToggleRow(
                        "Filet in the space",
                        if (reachLockup) "Filet's icon and name, moving a little. Tap the icon or a letter." else "The space above a list stays empty.",
                        reachLockup,
                        sub = true,
                        key = Prefs.K_REACH_LOCKUP,
                    ) { prefs.setReachLockup(it) }
                }
            }
            anchor(Prefs.K_REACH_BOTTOM)
            item {
                val bottoms = dev.niccc2007.filet.browser.ReachBottom.entries
                SegmentRow(
                    "Bottom",
                    bottoms.map { it.label },
                    bottoms.indexOf(reachBottom),
                    sub = true,
                    fresh = true,
                    hint = when (reachBottom) {
                        dev.niccc2007.filet.browser.ReachBottom.TABS_IN_PATH -> "Your tabs are a count in the path bar; tap it to show them."
                        dev.niccc2007.filet.browser.ReachBottom.ONE_BAR -> "Tabs in the path bar, and the pane's own row folded into the bar."
                        dev.niccc2007.filet.browser.ReachBottom.FOUR_ROWS -> "Tabs, toolbar and the pane's own row, each a row of its own."
                    },
                    key = Prefs.K_REACH_BOTTOM,
                ) { i -> prefs.setReachBottom(bottoms[i]) }
            }
            anchor(Prefs.K_REACH_HIDE_BARS)
            item {
                ToggleRow(
                    "Hide bars while scrolling",
                    "Scrolling down a list slides the toolbar away; scrolling up brings it back.",
                    reachHideBars,
                    sub = true,
                    key = Prefs.K_REACH_HIDE_BARS,
                ) { prefs.setReachHideBars(it) }
            }
            anchor(Prefs.K_REACH_SIDEWAYS)
            item {
                ToggleRow(
                    "Sideways too",
                    if (reachSideways) "Applies with the phone or tablet held sideways as well." else "Held sideways, a phone or tablet keeps the usual layout.",
                    reachSideways,
                    sub = true,
                    key = Prefs.K_REACH_SIDEWAYS,
                ) { prefs.setReachSideways(it) }
            }
        }
        anchor(Prefs.K_SPLIT_FIT)
        item {
            Column {
                SegmentRow(
                    "Split view",
                    dev.niccc2007.filet.browser.SplitFit.Mode.entries.map { it.label },
                    dev.niccc2007.filet.browser.SplitFit.Mode.entries
                        .indexOfFirst { it.id == splitFit }.coerceAtLeast(0),
                    hint = "Shrinks each pane to fit half the screen.",
                    key = Prefs.K_SPLIT_FIT,
                ) {
                    prefs.setSplitFit(dev.niccc2007.filet.browser.SplitFit.Mode.entries[it].id)
                }
            }
        }
        anchor(Prefs.K_PANE_SWIPE)
        item {
            ToggleRow(
                "Swipe between tabs",
                if (paneSwipe) {
                    "A sideways swipe changes the tab in that pane."
                } else {
                    "Tabs change only from the tab strip."
                },
                paneSwipe,
                key = Prefs.K_PANE_SWIPE,
            ) { prefs.setPaneSwipe(it) }
        }
        if (paneSwipe) {
            // Its own row under the gesture it changes, shown only while that gesture is on.
            anchor(Prefs.K_SWIPE_HOME)
            item {
                val swipeHome by prefs.swipeHome.collectAsState()
                ToggleRow(
                    "Swipe past the end for a new Home tab",
                    "Swiping on past the last tab, or back past the first, opens a new Home tab there.",
                    swipeHome,
                    key = Prefs.K_SWIPE_HOME,
                ) { prefs.setSwipeHome(it) }
            }
            anchor(Prefs.K_PANE_SWIPE_AT)
            item {
                val at = dev.niccc2007.filet.browser.PaneSwipe.Sensitivity.of(paneSwipeAt)
                Column {
                    SegmentRow(
                        "Swipe sensitivity",
                        dev.niccc2007.filet.browser.PaneSwipe.Sensitivity.entries.map { it.label },
                        dev.niccc2007.filet.browser.PaneSwipe.Sensitivity.entries.indexOf(at),
                        hint = "Firmer needs a longer swipe.",
                        key = Prefs.K_PANE_SWIPE_AT,
                    ) {
                        prefs.setPaneSwipeAt(
                            dev.niccc2007.filet.browser.PaneSwipe.Sensitivity.entries[it].id,
                        )
                    }
                }
            }
        }
        // What a tap, two, three and a hold do, per view (#34). One table, `TapPlan`, which every
        // list, grid, tree and the gallery read; a row here per view, folded until opened.
        item { SettingsSection("Tap actions", "") }
        anchor(Prefs.K_TAP_LISTS)
        item {
            HoldHint("List, dated list and grid. Presets: Filet, Windows-like.", key = Prefs.K_TAP_LISTS) {
                TapSetRow("Lists", TapView.LISTS, prefs)
            }
        }
        anchor(Prefs.K_TAP_GALLERY)
        item {
            HoldHint("The picture and video gallery in a category.", key = Prefs.K_TAP_GALLERY) {
                TapSetRow("Gallery", TapView.GALLERY, prefs)
            }
        }
        anchor(Prefs.K_TAP_TREE)
        // The tree's Back is drawn inside the tree's set, so a search for it lands on the set.
        anchor(Prefs.K_TREE_BACK_FOLDS)
        item {
            HoldHint("The tree view. Presets: Filet, Windows-like, Xplorer.", key = Prefs.K_TAP_TREE) {
                TapSetRow("Tree view", TapView.TREE, prefs) {
                    // The tree's own Back (#12) lives with the tree's taps.
                    ToggleRow(
                        "Back closes the folder you leave",
                        "In the tree view. Folders open inside it close with it.",
                        treeBackFolds,
                        sub = true,
                        key = Prefs.K_TREE_BACK_FOLDS,
                    ) { prefs.setTreeBackFolds(it) }
                }
            }
        }
        item {
            val bar = dev.niccc2007.filet.browser.BottomBarConfig.normalise(storedBar)
            SettingsSection(
                "Bottom bar",
                if (dev.niccc2007.filet.browser.BottomBarConfig.scrolls(bar.size))
                    "${bar.size} on the bar · scrolls sideways"
                else
                    "${bar.size} on the bar",
            )
        }
        // The bar itself, rearranged by dragging along it; the list of what is on it with a grip,
        // its position and a remove; then everything else, in the side bar's groups. See BarPicker.
        //
        // The order used to be whatever order things were ticked in, which is an order nobody
        // chose: adding one put it at the end whatever it was for, and moving it meant unticking
        // everything after it and ticking them back.
        anchor(Prefs.K_BOTTOM_BAR)
        item {
            val bar = dev.niccc2007.filet.browser.BottomBarConfig.normalise(storedBar)
            // No hint text: a hint opens on a hold, and a hold here lifts a bar entry to drag it.
            // The key still marks it for Settings search and its highlight.
            HoldHint(null, key = Prefs.K_BOTTOM_BAR) {
                dev.niccc2007.filet.browser.BarPicker(bar) { items ->
                    prefs.setBottomBar(dev.niccc2007.filet.browser.BottomBarConfig.encode(items))
                }
            }
        }
        // Where the same bar goes where the side bar shows. Four places, so a segment row
        // (FILET-STANDARD §7, a choice of two to four); no Off, because the side bar's foot
        // already costs the list nothing and Off would only hide Activity's ring again.
        anchor(Prefs.K_BAR_PLACE)
        item {
            val places = dev.niccc2007.filet.browser.BarPlace.entries
            SegmentRow(
                "In landscape",
                places.map { it.label },
                barPlace.ordinal,
                fresh = true,
                hint = "A dock at either edge, or pinned to the top or foot of the side bar.",
                key = Prefs.K_BAR_PLACE,
            ) { prefs.setBarPlace(places[it]) }
        }
        item {
            val bar = dev.niccc2007.filet.browser.SelectionBarConfig.normalise(selectionBar)
            SettingsSection(
                "Selection bar",
                if (bar.size == 1) "1 on the bar" else "${bar.size} on the bar",
            )
        }
        // The bottom bar's editor, not a second kind: the pill as it will look, the buttons on it
        // with their icons and a grip to slide them, then everything behind More with an add. The
        // list of up and down buttons this replaces had no icons, and moving a button to the front
        // took one press per place. See SelectionBarPicker.
        anchor(Prefs.K_SELECTION_BAR)
        item {
            val sel = dev.niccc2007.filet.browser.SelectionBarConfig
            val bar = sel.normalise(selectionBar)
            // No hint text: a hint opens on a hold, and a hold on a grip lifts a row to slide it.
            HoldHint(null, key = Prefs.K_SELECTION_BAR) {
                dev.niccc2007.filet.browser.SelectionBarPicker(bar, pillButtons) { ids -> prefs.setSelectionBar(sel.encode(ids)) }
            }
        }
        // Off leaves the slim pill. For people whose taps select (the Windows-like preset), where
        // the pill comes up on every tap and its buttons repeat the hold menu. More then holds
        // every action, from the same list, so nothing becomes unreachable.
        anchor(Prefs.K_PILL_BUTTONS)
        item {
            ToggleRow(
                "Action buttons",
                "Copy, Move, Rename, Delete and the rest on the selection bar. Off leaves the count, the size, Select all, Invert, More and Clear, and keeps every action in More.",
                pillButtons,
                key = Prefs.K_PILL_BUTTONS,
            ) { prefs.setPillButtons(it) }
        }
        }
        if (group == SettingsGroup.VIEWERS) {
        // What both players do. Each player's own is its own part, with its Sound after it.
        if (part == SettingsPart.GENERAL) {
        item { SettingsSection("General", "") }
        anchor(Prefs.K_RESUME)
        item {
            ToggleRow(
                "Resume playback",
                if (resumePlayback) {
                    "Tracks and videos open where they stopped."
                } else {
                    "Tracks and videos open at the start and offer where they stopped."
                },
                resumePlayback,
                key = Prefs.K_RESUME,
            ) { prefs.setResumePlayback(it) }
        }
        anchor(Prefs.K_PITCH_MODE)
        item {
            val mode = dev.niccc2007.filet.playback.PitchMode.of(pitchMode)
            Column {
                SegmentRow(
                    "Pitch when slowed",
                    dev.niccc2007.filet.playback.PitchMode.entries.map { it.label },
                    dev.niccc2007.filet.playback.PitchMode.entries.indexOf(mode),
                    hint = mode.about,
                    key = Prefs.K_PITCH_MODE,
                ) {
                    prefs.setPitchMode(dev.niccc2007.filet.playback.PitchMode.entries[it].id)
                }
            }
        }
        }
        if (part == SettingsPart.MUSIC) {
        // Each player with everything about it: the look, what the look offers indented under
        // it, what interrupts it, the glow and the beat, and how much of that the phone draws.
        item { SettingsSection("Music", "") }
        anchor(Prefs.K_PLAYER_FACE)
        item {
            Column {
                SegmentRow(
                    "Music player",
                    dev.niccc2007.filet.playback.PlayerFace.entries.map { it.label },
                    dev.niccc2007.filet.playback.PlayerFace.entries.indexOf(face),
                    hint = face.about,
                    key = Prefs.K_PLAYER_FACE,
                ) { prefs.setPlayerFace(dev.niccc2007.filet.playback.PlayerFace.entries[it].id) }
            }
        }
        // The background glow has no switch here any more, and that is the correction rather
        // than an omission. It used to be "Living background", and turning it off removed the
        // colour from the full player, the minimised strip and the notification card at once -
        // which is not an effect being disabled, it is the player becoming a grey rectangle.
        // How much of it there is was always the real question, and "Glow strength" below
        // answers it down to nearly nothing for anybody who wants that.
        //
        // The switch that remains is over the DISC's glow, which is what the old one was
        // usually reached for, and it is offered only on a look that has a disc to ring,
        // indented under the look that has it.
        if (face.hasDiscGlow) {
            anchor(Prefs.K_DISC_GLOW)
            item {
                ToggleRow(
                    "Disc glow",
                    if (discGlow) {
                        "Casts the cover's colour around the disc."
                    } else {
                        "The disc keeps only a thin rim of light."
                    },
                    discGlow,
                    sub = true,
                    key = Prefs.K_DISC_GLOW,
                ) { prefs.setDiscGlow(it) }
            }
        }
        // Halo's own: only Halo has a disc to turn (PlayerFace.hasDisc), so these sit under the
        // look that has them and show only on it. They were a section of their own, shown on
        // every look, where on four of the five they did nothing.
        if (face.hasDisc) {
            anchor(Prefs.K_SCRATCH)
            item {
                ToggleRow(
                    "Scratch audio",
                    if (scratchAudio) {
                        "Turning the disc plays the audio, backwards too."
                    } else {
                        "Turning the disc seeks in silence."
                    },
                    scratchAudio,
                    beta = true,
                    sub = true,
                    key = Prefs.K_SCRATCH,
                ) { prefs.setScratchAudio(it) }
            }
            anchor(Prefs.K_DISC_TURN)
            item {
                // Not under the switch above. The disc moves through the track whether or not
                // anything is audible, so how far a turn goes is its own question.
                SliderRow(
                    "Disc travel",
                    "How much of the track one full turn covers.",
                    dev.niccc2007.filet.playback.Scratch.turnPosition(discTurn),
                    beta = true,
                    sub = true,
                    status = dev.niccc2007.filet.playback.Scratch.travelLabel(discTurn),
                    key = Prefs.K_DISC_TURN,
                ) { prefs.setDiscTurnMs(dev.niccc2007.filet.playback.Scratch.turnMsFor(it)) }
            }
        }
        anchor(Prefs.K_MUSIC_UNINTERRUPTED)
        item {
            ToggleRow(
                "Uninterruptible music",
                if (musicUninterrupted) {
                    "Plays over other apps; only calls pause it."
                } else {
                    "Pauses for calls and other audio."
                },
                musicUninterrupted,
                key = Prefs.K_MUSIC_UNINTERRUPTED,
            ) { prefs.setMusicUninterrupted(it) }
        }
        anchor(Prefs.K_GLOW_STRENGTH)
        item {
            SliderRow(
                "Glow strength",
                "How bright the glow is.",
                glowStrength,
                beta = true,
                key = Prefs.K_GLOW_STRENGTH,
            ) { prefs.setGlowStrength(it) }
        }
        anchor(Prefs.K_GLOW_SPILL)
        item {
            ToggleRow(
                "Glow over the list",
                if (glowSpill) {
                    "The mini player's glow spreads over the list."
                } else {
                    "The glow stays inside the mini player."
                },
                glowSpill,
                key = Prefs.K_GLOW_SPILL,
            ) { prefs.setGlowSpill(it) }
        }
        anchor(Prefs.K_BEAT_PULSE)
        item {
            // The glow answering the music. Its own sliders are indented under it.
            ToggleRow(
                "Beat pulse",
                if (!face.pulses) {
                    null
                } else if (beatPulse) {
                    "The glow swells on each drum."
                } else {
                    "The glow drifts slowly."
                },
                beatPulse && face.pulses,
                status = if (!face.pulses) "Not available on Classic" else null,
                beta = true,
                key = Prefs.K_BEAT_PULSE,
            ) { prefs.setBeatPulse(it) }
        }
        // Two of the five beat sliders remain: how much the beat moves things, and where
        // Aurora's wave sits.
        //
        // Sensitivity, Wave at rest and Wave on a beat were each a real control over a real
        // term, and with these two they made five sliders for one effect - a mixing desk
        // rather than a setting. The three that went are constants at the values they
        // defaulted to, so a player nobody tuned looks exactly as it did. Beat intensity
        // stays, renamed for what it answers, because it is the one that changes how much
        // the beat shows on every look that pulses. Distance stays because where a ring sits
        // against the artwork is taste rather than tuning.
        //
        // Only the controls that do something on the look that is selected: a control that
        // is visible and inert reads as the feature being broken. See `PlayerFace.pulses`
        // and `PlayerFace.hasWave`.
        if (beatPulse && face.pulses) {
            anchor(Prefs.K_PULSE_DEPTH)
            item {
                SliderRow(
                    "Beat strength",
                    "How far each beat moves the glow and wave.",
                    pulseDepth,
                    beta = true,
                    sub = true,
                    key = Prefs.K_PULSE_DEPTH,
                ) { prefs.setPulseDepth(it) }
            }
            if (face.hasWave) {
                anchor(Prefs.K_WAVE_GAP)
                item {
                    SliderRow(
                        "Wave distance",
                        "Gap between the artwork and the wave.",
                        waveGap,
                        beta = true,
                        sub = true,
                        key = Prefs.K_WAVE_GAP,
                    ) { prefs.setWaveGap(it) }
                }
            }
        }
        anchor(Prefs.K_DEVICE_TIER)
        item {
            Column {
                SegmentRow(
                    "Player detail",
                    listOf("Automatic", "Full", "Light"),
                    dev.niccc2007.filet.data.PLAYER_TIERS.indexOf(deviceTier)
                        .coerceAtLeast(0),
                    hint = "Light updates the beat and glow less often.",
                    key = Prefs.K_DEVICE_TIER,
                ) { prefs.setDeviceTier(dev.niccc2007.filet.data.PLAYER_TIERS[it]) }
            }
        }
        }
        if (part == SettingsPart.VIDEO) {
        item { SettingsSection("Video", "") }
        // The same choice as the PLAYER group in the video player's menu, which is where it is
        // usually made: it switches there at the same moment of the video.
        anchor(Prefs.K_VIDEO_ENGINE)
        item {
            val context = androidx.compose.ui.platform.LocalContext.current
            var engine by remember { mutableStateOf(dev.niccc2007.filet.handlers.VideoEngines.chosen(context)) }
            val filets = engine == dev.niccc2007.filet.handlers.EngineKind.MEDIA3
            SegmentRow(
                "Video player",
                listOf("Filet's", "The phone's"),
                if (filets) 0 else 1,
                hint = if (filets) {
                    "Plays the most kinds of video. Uses FFmpeg where the phone has no decoder."
                } else {
                    "The phone's own decoder. Lightest on battery."
                },
                key = Prefs.K_VIDEO_ENGINE,
            ) {
                engine = if (it == 0) dev.niccc2007.filet.handlers.EngineKind.MEDIA3 else dev.niccc2007.filet.handlers.EngineKind.PLATFORM
                dev.niccc2007.filet.handlers.VideoEngines.choose(context, engine)
            }
        }
        anchor(Prefs.K_VIDEO_UNINTERRUPTED)
        item {
            ToggleRow(
                "Uninterruptible video",
                if (videoUninterrupted) {
                    "Plays over other apps, and they do not pause it."
                } else {
                    "Pauses for calls and other audio."
                },
                videoUninterrupted,
                key = Prefs.K_VIDEO_UNINTERRUPTED,
            ) { prefs.setVideoUninterrupted(it) }
        }
        // Every video opens under its silent preview; this is what one reached by a gallery's
        // arrows or swipe does. The same switch as the viewer's menu.
        anchor(Prefs.K_VIDEO_NEXT_PLAYS)
        item {
            SegmentRow(
                "Next video",
                listOf("Tap to play", "Start playing"),
                if (videoNextPlays) 1 else 0,
                hint = if (videoNextPlays) {
                    "A video you swipe or step to in a gallery starts playing."
                } else {
                    "A video you swipe or step to in a gallery waits for a tap, like one you open."
                },
                key = Prefs.K_VIDEO_NEXT_PLAYS,
            ) { prefs.setVideoNextPlays(it == 1) }
        }
        anchor(Prefs.K_VIDEO_SKIP)
        item {
            SegmentRow(
                "Double-tap skip",
                listOf("2s", "5s", "10s"),
                Prefs.VIDEO_SKIP_CHOICES.indexOf(videoSkip),
                hint = "How far a double tap on either side moves the video. The buttons beside Play skip 5s.",
                key = Prefs.K_VIDEO_SKIP,
            ) { prefs.setVideoSkipSeconds(Prefs.VIDEO_SKIP_CHOICES[it]) }
        }
        // Only where leaving can go into the window on its own: Android 12 on, and a phone with it.
        if (pipOnLeave) {
            anchor(Prefs.K_VIDEO_PIP_HOME)
            item {
                ToggleRow(
                    "Picture-in-picture on leaving",
                    "A playing video goes on in a small window when you leave Filet, instead of stopping.",
                    videoPip,
                    key = Prefs.K_VIDEO_PIP_HOME,
                ) { prefs.setVideoPipOnHome(it) }
            }
        }
        }
        // Each player's Sound, on its part after the player's own rows: the same controls as in
        // the player's sheet, which is where they are usually set. Here so they can be found by
        // searching, and reset without a file open; a file remembered from its sheet keeps its own.
        // Both sets stay written out: the settings index reads each row's literal key, and a key
        // passed through a parameter would leave the other player's rows unsearchable.
        if (part == SettingsPart.MUSIC) {
        item { SettingsSection("Sound", "") }
        anchor(Prefs.K_SOUND_MUSIC_VOLUME)
        item {
            val top = dev.niccc2007.filet.playback.SoundMaths.MAX_VOLUME.toFloat()
            Column {
                SliderRow(
                    "App volume",
                    "Of the phone's own volume, for every track. Above 100% a limiter keeps " +
                        "the loud parts under full scale.",
                    musicSound.volume / top,
                    beta = true,
                    status = volumeStatus(musicSound.volume),
                    key = Prefs.K_SOUND_MUSIC_VOLUME,
                ) { f ->
                    prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) {
                        it.copy(volume = dev.niccc2007.filet.playback.SoundMaths.snapVolume(f * top))
                    }
                }
                // Only offered when there is something to undo, like the Home folder's.
                if (musicSound.volume != 100) {
                    Row(Modifier.padding(start = 14.dp, bottom = 6.dp)) {
                        SmallButton("Reset to 100%") {
                            prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { it.copy(volume = 100) }
                        }
                    }
                }
            }
        }
        // The effects, each its own switch and strength as in the sheet; none under the equalizer's.
        if (dev.niccc2007.filet.playback.SoundPart.SPACE in soundOffers) {
            anchor(Prefs.K_SOUND_MUSIC_SPACE)
            item {
                val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.REVERB
                val level = fx.of(musicSound)
                val sizes = dev.niccc2007.filet.playback.SoundMaths.Space.SIZES
                Column {
                    ToggleRow(
                        "Reverb",
                        "A room around the sound, for every track: from a small room to a large hall.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_SPACE,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                    SegmentRow(
                        "Size",
                        sizes.map { it.label },
                        sizes.indexOf(dev.niccc2007.filet.playback.SoundMaths.Space.sized(level.amount)),
                        sub = true,
                        beta = true,
                        hint = "Set while the reverb is off, it is the size heard when it is switched on.",
                        key = Prefs.K_SOUND_MUSIC_SPACE,
                    ) { i ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.withAmount(it, sizes[i].amount) }
                    }
                }
            }
        }
        // Every effect but the reverb shares the filter key, so the first title is the search's.
        anchor(Prefs.K_SOUND_MUSIC_FILTER)
        item {
            Column {
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.MUFFLED
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Muffled",
                        "Through a wall: the top goes and the bass stays.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                    SliderRow(
                        "Muffled strength",
                        "How thick the wall is. Set while off, it is heard when Muffled is on.",
                        level.amount / 100f,
                        beta = true,
                        sub = true,
                        status = fx.amountLabel(level.amount),
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { f ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.withAmount(it, fx.snap(f * 100f)) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.RADIO
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Radio",
                        "A small speaker or a phone line: the middle, with both ends cut.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                    SliderRow(
                        "Radio strength",
                        "How small the speaker is. Set while off, it is heard when Radio is on.",
                        level.amount / 100f,
                        beta = true,
                        sub = true,
                        status = fx.amountLabel(level.amount),
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { f ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.withAmount(it, fx.snap(f * 100f)) }
                    }
                }
                // The effects that came after: a switch each, their strengths on the sheet.
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.UNDERWATER
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Underwater",
                        "Under the surface: the low end swells and the rest goes dull. Its strength is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                }
                if (dev.niccc2007.filet.playback.SoundPart.WIDE in soundOffers) run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.WIDE
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Wide",
                        "Spreads the sound past your ears, on headphones. Its strength is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.EVEN_OUT
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Even out",
                        "Brings the loud parts down toward the quiet ones. Its strength is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.NIGHTCORE
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Nightcore",
                        "Faster and higher together, on top of the speed. Switches Vaporwave off.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.VAPORWAVE
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "Vaporwave",
                        "Slower and lower together, on top of the speed. Switches Nightcore off.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.ORBIT
                    val level = fx.of(musicSound)
                    ToggleRow(
                        "8D",
                        "The sound sweeps from ear to ear every 8 seconds, on headphones. Its swing is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_MUSIC_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { fx.switched(it, on) }
                    }
                }
            }
        }
        anchor(Prefs.K_SOUND_MUSIC_EQ_ON)
        item {
            ToggleRow(
                "Equalizer",
                "The five bands and the bass boost, for every track. It never raises the level.",
                musicSound.eqOn,
                beta = true,
                status = if (musicSound.eqOn) eqName(musicSound) else null,
                key = Prefs.K_SOUND_MUSIC_EQ_ON,
            ) { on -> prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { it.copy(eqOn = on) } }
        }
        anchor(Prefs.K_SOUND_MUSIC_BANDS)
        item {
            val presets = dev.niccc2007.filet.playback.SoundMaths.EqPreset.entries
            val preset = dev.niccc2007.filet.playback.SoundMaths.EqPreset.of(musicSound)
            SegmentRow(
                "EQ preset",
                presets.map { it.label },
                if (preset == null) -1 else presets.indexOf(preset),
                sub = true,
                beta = true,
                hint = "The equalizer's curves, the same seventeen as the sheet. Picking one turns it on.",
                status = if (preset == null) "Custom, from the music player's sheet" else null,
                key = Prefs.K_SOUND_MUSIC_BANDS,
            ) { i -> prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) { presets[i].on(it) } }
        }
        anchor(Prefs.K_SOUND_MUSIC_BASS)
        item {
            SliderRow(
                "Bass boost",
                "Lifts what is under 250 Hz, by up to 9 dB. Part of the equalizer, so it is off when that is.",
                musicSound.bass / 100f,
                beta = true,
                sub = true,
                status = "${musicSound.bass}%",
                key = Prefs.K_SOUND_MUSIC_BASS,
            ) { f ->
                prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.MUSIC) {
                    it.copy(bass = kotlin.math.round(f * 20f).toInt() * 5, eqOn = true)
                }
            }
        }
        }
        if (part == SettingsPart.VIDEO) {
        item { SettingsSection("Sound", "") }
        anchor(Prefs.K_SOUND_VIDEO_VOLUME)
        item {
            val top = dev.niccc2007.filet.playback.SoundMaths.MAX_VOLUME.toFloat()
            Column {
                SliderRow(
                    "App volume",
                    "Of the phone's own volume, for every video. Above 100% a limiter keeps " +
                        "the loud parts under full scale.",
                    videoSound.volume / top,
                    beta = true,
                    status = volumeStatus(videoSound.volume),
                    key = Prefs.K_SOUND_VIDEO_VOLUME,
                ) { f ->
                    prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) {
                        it.copy(volume = dev.niccc2007.filet.playback.SoundMaths.snapVolume(f * top))
                    }
                }
                // Only offered when there is something to undo, like the Home folder's.
                if (videoSound.volume != 100) {
                    Row(Modifier.padding(start = 14.dp, bottom = 6.dp)) {
                        SmallButton("Reset to 100%") {
                            prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { it.copy(volume = 100) }
                        }
                    }
                }
            }
        }
        // The effects, each its own switch and strength as in the sheet; none under the equalizer's.
        if (dev.niccc2007.filet.playback.SoundPart.SPACE in soundOffers) {
            anchor(Prefs.K_SOUND_VIDEO_SPACE)
            item {
                val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.REVERB
                val level = fx.of(videoSound)
                val sizes = dev.niccc2007.filet.playback.SoundMaths.Space.SIZES
                Column {
                    ToggleRow(
                        "Reverb",
                        "A room around the sound, for every video: from a small room to a large hall.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_SPACE,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                    SegmentRow(
                        "Size",
                        sizes.map { it.label },
                        sizes.indexOf(dev.niccc2007.filet.playback.SoundMaths.Space.sized(level.amount)),
                        sub = true,
                        beta = true,
                        hint = "Set while the reverb is off, it is the size heard when it is switched on.",
                        key = Prefs.K_SOUND_VIDEO_SPACE,
                    ) { i ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.withAmount(it, sizes[i].amount) }
                    }
                }
            }
        }
        // Every effect but the reverb shares the filter key, so the first title is the search's.
        anchor(Prefs.K_SOUND_VIDEO_FILTER)
        item {
            Column {
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.MUFFLED
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Muffled",
                        "Through a wall: the top goes and the bass stays.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                    SliderRow(
                        "Muffled strength",
                        "How thick the wall is. Set while off, it is heard when Muffled is on.",
                        level.amount / 100f,
                        beta = true,
                        sub = true,
                        status = fx.amountLabel(level.amount),
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { f ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.withAmount(it, fx.snap(f * 100f)) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.RADIO
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Radio",
                        "A small speaker or a phone line: the middle, with both ends cut.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                    SliderRow(
                        "Radio strength",
                        "How small the speaker is. Set while off, it is heard when Radio is on.",
                        level.amount / 100f,
                        beta = true,
                        sub = true,
                        status = fx.amountLabel(level.amount),
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { f ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.withAmount(it, fx.snap(f * 100f)) }
                    }
                }
                // The effects that came after: a switch each, their strengths on the sheet.
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.UNDERWATER
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Underwater",
                        "Under the surface: the low end swells and the rest goes dull. Its strength is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                }
                if (dev.niccc2007.filet.playback.SoundPart.WIDE in soundOffers) run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.WIDE
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Wide",
                        "Spreads the sound past your ears, on headphones. Its strength is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.EVEN_OUT
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Even out",
                        "Brings the loud parts down toward the quiet ones. Its strength is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.NIGHTCORE
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Nightcore",
                        "Faster and higher together, on top of the speed. Switches Vaporwave off.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.VAPORWAVE
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "Vaporwave",
                        "Slower and lower together, on top of the speed. Switches Nightcore off.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                }
                run {
                    val fx = dev.niccc2007.filet.playback.SoundMaths.Overlay.ORBIT
                    val level = fx.of(videoSound)
                    ToggleRow(
                        "8D",
                        "The sound sweeps from ear to ear every 8 seconds, on headphones. Its swing is on the sheet.",
                        level.on,
                        beta = true,
                        status = if (level.on) fx.amountLabel(level.amount) else null,
                        key = Prefs.K_SOUND_VIDEO_FILTER,
                    ) { on ->
                        prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { fx.switched(it, on) }
                    }
                }
            }
        }
        anchor(Prefs.K_SOUND_VIDEO_EQ_ON)
        item {
            ToggleRow(
                "Equalizer",
                "The five bands and the bass boost, for every video. It never raises the level.",
                videoSound.eqOn,
                beta = true,
                status = if (videoSound.eqOn) eqName(videoSound) else null,
                key = Prefs.K_SOUND_VIDEO_EQ_ON,
            ) { on -> prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { it.copy(eqOn = on) } }
        }
        anchor(Prefs.K_SOUND_VIDEO_BANDS)
        item {
            val presets = dev.niccc2007.filet.playback.SoundMaths.EqPreset.entries
            val preset = dev.niccc2007.filet.playback.SoundMaths.EqPreset.of(videoSound)
            SegmentRow(
                "EQ preset",
                presets.map { it.label },
                if (preset == null) -1 else presets.indexOf(preset),
                sub = true,
                beta = true,
                hint = "The equalizer's curves, the same seventeen as the sheet. Picking one turns it on.",
                status = if (preset == null) "Custom, from the video player's sheet" else null,
                key = Prefs.K_SOUND_VIDEO_BANDS,
            ) { i -> prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) { presets[i].on(it) } }
        }
        anchor(Prefs.K_SOUND_VIDEO_BASS)
        item {
            SliderRow(
                "Bass boost",
                "Lifts what is under 250 Hz, by up to 9 dB. Part of the equalizer, so it is off when that is.",
                videoSound.bass / 100f,
                beta = true,
                sub = true,
                status = "${videoSound.bass}%",
                key = Prefs.K_SOUND_VIDEO_BASS,
            ) { f ->
                prefs.editSound(dev.niccc2007.filet.playback.SoundTarget.VIDEO) {
                    it.copy(bass = kotlin.math.round(f * 20f).toInt() * 5, eqOn = true)
                }
            }
        }
        }
        if (part == SettingsPart.DOCUMENTS) {
        item { SettingsSection("Documents", "") }
        anchor(ViewerOption.WORD_OPENS.key)
        item { ViewerOptionRow(prefs, ViewerOption.WORD_OPENS) }
        anchor(ViewerOption.PAGE_PAPER.key)
        item { ViewerOptionRow(prefs, ViewerOption.PAGE_PAPER) }
        anchor(ViewerOption.SHEET_OPENS.key)
        item { ViewerOptionRow(prefs, ViewerOption.SHEET_OPENS) }
        anchor(ViewerOption.DOC_SIZE.key)
        item { ViewerOptionRow(prefs, ViewerOption.DOC_SIZE) }
        anchor(ViewerOption.DOC_COLUMN.key)
        item { ViewerOptionRow(prefs, ViewerOption.DOC_COLUMN) }
        anchor(ViewerOption.DOC_TABLES.key)
        item { ViewerOptionRow(prefs, ViewerOption.DOC_TABLES) }
        anchor(ViewerOption.DOC_PICTURES.key)
        item { ViewerOptionRow(prefs, ViewerOption.DOC_PICTURES) }
        }
        if (part == SettingsPart.EBOOKS) {
        item { SettingsSection("Books", "") }
        anchor(ViewerOption.BOOK_SIZE.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_SIZE) }
        anchor(ViewerOption.BOOK_FONT.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_FONT) }
        anchor(ViewerOption.BOOK_LINES.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_LINES) }
        anchor(ViewerOption.BOOK_MARGINS.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_MARGINS) }
        anchor(ViewerOption.BOOK_PAPER.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_PAPER) }
        anchor(ViewerOption.BOOK_TURNING.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_TURNING) }
        anchor(ViewerOption.BOOK_EDGES.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_EDGES) }
        anchor(ViewerOption.BOOK_EVEN.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_EVEN) }
        anchor(ViewerOption.BOOK_VOLUME.key)
        item { ViewerOptionRow(prefs, ViewerOption.BOOK_VOLUME) }
        item { SettingsSection("Comics", "") }
        anchor(ViewerOption.COMIC_TURNING.key)
        item { ViewerOptionRow(prefs, ViewerOption.COMIC_TURNING) }
        }
        }
        if (group == SettingsGroup.STORAGE) {
        item {
            SettingsSection(
                "Filet storage",
                "",
                first = true,
            )
        }
        anchor(PrefKeys.CACHE_LOCATION, PrefKeys.APK_WORK_SHARED, Prefs.K_CACHE_REMIND)
        item { CacheCard(vm) }
        // Every setting as one text file, for somebody who would rather type than tap. The view
        // model writes it if it is missing and opens it in Filet's own editor.
        item {
            HoldHint(
                "Every setting as text. Saving applies it while Filet is open; a value it cannot " +
                    "use is skipped and named with its line.",
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Settings file", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                            HintInfo()
                        }
                        Text(
                            "filet.json in the Filet folder. Save it to apply.",
                            fontSize = 10.5.sp,
                            color = colors.fg3,
                        )
                    }
                    SmallButton("Edit") { vm.editSettingsFile() }
                }
            }
        }
        // Between Filet's own storage and the access Filet has: what the bin holds and the way in,
        // then how long it keeps things, then its limits, then what a delete says.
        item { SettingsSection("Bin", "") }
        anchor(Prefs.K_BIN_KEEP, Prefs.K_BIN_CAP, Prefs.K_BIN_GUARD, Prefs.K_BIN_SAY)
        item { BinCard(vm) }
        item { SettingsSection("Storage access", "") }
        item { StorageAccessCard(vm) }
        item { SettingsSection("File picker", "") }
        anchor(dev.niccc2007.filet.pick.SystemPicker.SETTINGS_KEY)
        item {
            val context = LocalContext.current
            val picker by dev.niccc2007.filet.pick.SystemPicker.state.collectAsState()
            val access by remember { dev.niccc2007.filet.FiletApp.graphOf(context).elevated }.state.collectAsState()
            val running = access is dev.niccc2007.filet.elevated.Elevated.State.On
            val granted = dev.niccc2007.filet.perms.rememberGrantedPermissions()
            var asking by remember { mutableStateOf(false) }
            // On each return too: Android's own App info can switch its picker back on.
            LaunchedEffect(running, granted) { dev.niccc2007.filet.pick.SystemPicker.look(context) }
            val scope = rememberCoroutineScope()
            ToggleRow(
                "Replace Android's file picker",
                "Android's picker is switched off, and Filet opens when an app asks for a file, a folder or a place to save.",
                picker.on,
                status = when {
                    picker.busy -> if (picker.on) "Switching Android's picker on…" else "Switching Android's picker off…"
                    picker.why != null -> picker.why
                    picker.on && running -> "Filet opens when an app asks for a file"
                    picker.on -> "On. Turning it off needs elevated access"
                    running -> "Off"
                    else -> "Needs elevated access"
                },
                statusWarns = picker.why != null || (picker.on && !running),
                key = dev.niccc2007.filet.pick.SystemPicker.SETTINGS_KEY,
                instead = if (running) null else { { SmallButton("Set up") { dev.niccc2007.filet.elevated.ElevatedSetup.show() } } },
            ) { on ->
                when {
                    picker.busy -> Unit
                    !running -> dev.niccc2007.filet.elevated.ElevatedSetup.show()
                    on -> asking = true
                    else -> scope.launch { dev.niccc2007.filet.pick.SystemPicker.restore(context) }
                }
            }
            if (asking) {
                dev.niccc2007.filet.pick.ReplacePickerDialog(onDismiss = { asking = false }) {
                    asking = false
                    scope.launch { dev.niccc2007.filet.pick.SystemPicker.replace(context) }
                }
            }
        }
        // Only on a phone that has actually granted root: Elevated access running on root, or
        // root given before it. Offering it anywhere else would be a switch over three volumes
        // that cannot exist - and those volumes appearing without root is the bug this setting
        // arrived with. See `RootProvider.roots`.
        val elevatedRoot = vm.elevatedOnRoot
        if (elevatedRoot || dev.niccc2007.filet.vfs.provider.RootProvider.isGranted()) {
            anchor(Prefs.K_ROOT_VOLUMES)
            item {
                ToggleRow(
                    "Root storage on Home",
                    if (rootVolumes) {
                        "Shows root, /data and /system on Home."
                    } else {
                        "Keeps root, /data and /system off Home."
                    },
                    rootVolumes,
                    key = Prefs.K_ROOT_VOLUMES,
                ) { prefs.setRootVolumes(it) }
            }
        }
        // Only when Termux is actually on the phone. An integration section advertising an
        // app somebody does not have is the definition of a dead switch.
        if (vm.termuxInstalled) {
            item {
                SettingsSection(
                    "Termux",
                    "",
                )
            }
            item {
                HoldHint("Android asks once for access to Termux's files.") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmallButton("Connect home") { vm.connectTermux(home = true) }
                    SmallButton("Connect files") { vm.connectTermux(home = false) }
                    SmallButton("Open Termux") { vm.launchTermux() }
                }
                }
            }
        }
        // The Locker: one line that opens it. Decision: its settings are inside it, from its ⋮,
        // and only while it is open, so what it does is set where its files are. The line is
        // what a search for "locker" or "fingerprint" lands on.
        item { SettingsSection("Locker", "") }
        anchor(dev.niccc2007.filet.locker.LOCKER_SETTINGS_KEY)
        item { dev.niccc2007.filet.locker.LockerSettingsPointer(vm) }
        }
        if (group == SettingsGroup.NETWORK) {
        // ── a send from another Filet ──
        //
        // Decision: in Network, under Receiving, rather than on the Share page. How this phone takes
        // a send is networking; it sat in Activity, beside the other things that pop up, until
        // Settings was regrouped. The Share page and Network check keep rows that jump here
        // (see SettingsJump); a jump goes by key, so it followed the move by itself.
        //
        // Three rows, one question each: whether a send asks, how it asks, and how a file looks
        // before it is taken. What only refines a row is a line inside it. See PopupRows.
        item {
            SettingsSection(
                "Receiving",
                "When another phone with Filet sends you something.",
                first = true,
            )
        }
        anchor(dev.niccc2007.filet.nearby.PushInbox.KEY_POPUPS)
        anchor(dev.niccc2007.filet.nearby.IncomingStore.KEY_READY)
        anchor(dev.niccc2007.filet.nearby.IncomingStore.KEY_BOOT_START)
        item {
            val inbox = vm.nearby.inbox
            val popups by inbox.popups.collectAsState()
            val store = vm.nearby.incoming
            val s by store.settings.collectAsState()
            Column {
                SegmentRow(
                    "Sends ask you",
                    listOf("On", "Off for an hour", "Off"),
                    popups.ordinal,
                    hint = "On: a send pops up and asks before anything arrives. Off: nothing pops up; " +
                        "sends wait on the Share page until you look.",
                    status = if (popups == dev.niccc2007.filet.nearby.Popups.OFF_HOUR) {
                        "Back on at " + dev.niccc2007.filet.nearby.backAt(inbox.popupsBackAt())
                    } else {
                        null
                    },
                    key = dev.niccc2007.filet.nearby.PushInbox.KEY_POPUPS,
                ) { inbox.setPopups(dev.niccc2007.filet.nearby.Popups.entries[it]) }
                TickLine(
                    "Also while Filet is closed",
                    s.ready,
                    hint = "Filet keeps listening in the background, so a send can ask even when Filet " +
                        "is not open, and other phones can see this one. A quiet notification says it " +
                        "is listening; swipe it away any time.",
                    key = dev.niccc2007.filet.nearby.IncomingStore.KEY_READY,
                ) { store.setReady(it) }
                // What on this phone can stop the listening, each with the way to allow it: the
                // battery line, and one line for the maker's app-launch list (background and restart).
                if (s.ready) dev.niccc2007.filet.nearby.ReadyLines(bootStart = s.bootStart)
                if (s.ready) {
                    TickLine(
                        "Also after the phone restarts",
                        s.bootStart,
                        hint = "Filet starts listening when the phone turns on, so other phones can see " +
                            "this one before Filet is opened.",
                        key = dev.niccc2007.filet.nearby.IncomingStore.KEY_BOOT_START,
                    ) { store.setBootStart(it) }
                }
            }
        }
        anchor(dev.niccc2007.filet.nearby.IncomingStore.KEY_ASK)
        anchor(dev.niccc2007.filet.nearby.IncomingStore.KEY_OVER_APPS)
        anchor(ActivityKeys.OVERLAY)
        item {
            val ctx = LocalContext.current
            val store = vm.nearby.incoming
            val s by store.settings.collectAsState()
            val overlay = dev.niccc2007.filet.nearby.rememberOverlayAllowed()
            Column {
                SegmentRow(
                    "How a send asks",
                    dev.niccc2007.filet.nearby.AskStyle.entries.map { it.label },
                    s.ask.ordinal,
                    hint = "Side card: a card in the corner, and you can keep using the screen; one " +
                        "file shows large on it. Full dialog: in the middle, with every file shown.",
                    key = dev.niccc2007.filet.nearby.IncomingStore.KEY_ASK,
                ) { store.setAsk(dev.niccc2007.filet.nearby.AskStyle.entries[it]) }
                TickLine(
                    "Ask over other apps",
                    s.overApps,
                    hint = "Outside Filet, the card is drawn over the app you are in. Off: a " +
                        "notification with Accept and Decline asks instead, and nothing is drawn " +
                        "over other apps. Inside Filet the card always asks.",
                    key = dev.niccc2007.filet.nearby.IncomingStore.KEY_OVER_APPS,
                ) { store.setOverApps(it) }
                if (!overlay) {
                    ActionLine(
                        "Android has not let Filet show over other apps yet, so outside Filet a send " +
                            "asks with a notification.",
                        "Allow",
                    ) { dev.niccc2007.filet.nearby.openOverlaySettings(ctx) }
                }
            }
        }
        anchor(dev.niccc2007.filet.nearby.IncomingStore.KEY_VIEW)
        anchor(dev.niccc2007.filet.nearby.IncomingStore.KEY_MUTED)
        item {
            val store = vm.nearby.incoming
            val s by store.settings.collectAsState()
            Column {
                SegmentRow(
                    "Looking before you accept",
                    dev.niccc2007.filet.nearby.ViewStyle.entries.map { it.label },
                    s.view.ordinal,
                    hint = "Tap View on a send to see a file before taking it. Full screen covers the " +
                        "screen. Floating window can be dragged and resized while the app under it " +
                        "stays in use.",
                    key = dev.niccc2007.filet.nearby.IncomingStore.KEY_VIEW,
                ) { store.setView(dev.niccc2007.filet.nearby.ViewStyle.entries[it]) }
                TickLine(
                    "Start videos and sounds muted",
                    s.muted,
                    hint = "A video or a song looked at before accepting starts with no sound. A tap " +
                        "turns the sound on.",
                    key = dev.niccc2007.filet.nearby.IncomingStore.KEY_MUTED,
                ) { store.setMuted(it) }
            }
        }
        }
        if (group == SettingsGroup.DEVELOPER) {
            item {
                SettingsSection(
                    "Developer",
                    "",
                    first = true,
                )
            }
            item { DeveloperCard(vm) }
        }
        if (group == SettingsGroup.MAINTENANCE) {
        // First on System rather than inside Storage. Most of the list is not about storage at
        // all - notifications, the camera, installing packages - and under Storage it read as
        // a storage setting that had wandered. What the system lets Filet do is this tab.
        item { SettingsSection("Permissions", "", first = true) }
        item {
            // Re-read whenever the app comes back to the front, which is the only moment a
            // permission can have changed - see PermissionWatch for why that beats a timer.
            dev.niccc2007.filet.perms.PermissionsCard(say = { vm.toast(it) })
        }
        // How long Activity keeps what finished. The history survives a restart; this is where
        // it stops. See JobHistory.prune. In System since Activity stopped being a tab: the job
        // history and the cards are how Filet reports its own work.
        item { SettingsSection("Activity", "") }
        anchor(Prefs.K_JOBS_KEEP_DAYS)
        item {
            val keep by prefs.jobsKeepDays.collectAsState()
            val choices = dev.niccc2007.filet.jobs.JobHistory.KEEP_CHOICES
            SegmentRow(
                "Keep finished jobs",
                choices.map(dev.niccc2007.filet.jobs.JobHistory::keepLabel),
                choices.indexOf(keep).takeIf { it >= 0 } ?: choices.indexOf(dev.niccc2007.filet.jobs.JobHistory.DEFAULT_KEEP_DAYS),
                hint = "How long a finished copy, download or other job stays in the Activity list. " +
                    "Jobs still running always stay.",
                key = Prefs.K_JOBS_KEEP_DAYS,
            ) { i -> prefs.setJobsKeepDays(choices[i]) }
        }
        // ── what pops up ──
        //
        // Read from the one list of job kinds (`Notices`), so a kind cannot exist without its
        // switches here. A failure's message shows whatever its Ends switch says - see
        // `Notices.showsEnd` for why.
        item {
            SettingsSection(
                "Cards and messages",
                "When a job starts, a small card says so. When it ends, the same card says how it went.",
            )
        }
        anchor(Prefs.K_NOTICES)
        item {
            HoldHint(
                "Switch the card or the message off for any kind of job. The job still runs and is " +
                    "still listed in Activity. If something fails, the message shows anyway.",
                key = Prefs.K_NOTICES,
            ) {
                NoticeColumns("Kinds of work")
            }
        }
        for (g in dev.niccc2007.filet.jobs.NoticeGroup.entries) {
            item(key = "notice-" + g.name) {
                NoticeGroupRow(
                    group = g,
                    prefs = notices,
                    open = g in openNotices,
                    onFold = { openNotices = if (g in openNotices) openNotices - g else openNotices + g },
                ) { prefs.setNotices(it) }
            }
        }
        // The three started-card settings are one row: they all tune the same card.
        anchor(ActivityKeys.LIFE)
        anchor(ActivityKeys.PLACE)
        anchor(ActivityKeys.STACK)
        item {
            val life = dev.niccc2007.filet.jobs.Notices.LIFE_CHOICES
            val places = dev.niccc2007.filet.jobs.CardPlace.entries
            val stacks = dev.niccc2007.filet.jobs.Notices.STACK_CHOICES
            HoldHint(
                "The cards Filet's messages come on. Stays: how long it shows before sliding away, " +
                    "with a line along its bottom counting down; one with Undo stays 5 seconds or more. " +
                    "Corner: where it appears. At the bottom, cards stack upward. At once: how " +
                    "many show together; one more pushes the oldest out early.",
                key = ActivityKeys.LIFE,
            ) {
                ChoiceGroups(
                    "Cards",
                    listOf(
                        ChoiceGroup("Stays", life.map { "${it / 1000} s" }, life.indexOf(notices.lifeMs).coerceAtLeast(0)) {
                            prefs.setNotices(notices.copy(lifeMs = life[it]))
                        },
                        ChoiceGroup(
                            "Corner",
                            places.map {
                                when (it) {
                                    dev.niccc2007.filet.jobs.CardPlace.TOP_END -> "Top right"
                                    dev.niccc2007.filet.jobs.CardPlace.TOP_START -> "Top left"
                                    dev.niccc2007.filet.jobs.CardPlace.BOTTOM_END -> "Bottom right"
                                    dev.niccc2007.filet.jobs.CardPlace.BOTTOM_START -> "Bottom left"
                                }
                            },
                            notices.place.ordinal,
                        ) { prefs.setNotices(notices.copy(place = places[it])) },
                        ChoiceGroup("At once", stacks.map { it.toString() }, stacks.indexOf(notices.stack).coerceAtLeast(0)) {
                            prefs.setNotices(notices.copy(stack = stacks[it]))
                        },
                    ),
                )
            }
        }
        // Only on the flavour that has an updater at all. R1, no dead switches: on F-Droid
        // this would be a control over something that is compiled out.
        if (dev.niccc2007.filet.BuildConfig.UPDATER_ENABLED) {
            item { SettingsSection("Updates", "") }
            anchor(Prefs.K_UPD_OFF)
            item {
                ToggleRow(
                    "Update notifications",
                    "Checks GitHub twice a day for a new version.",
                    updatesOn,
                    key = Prefs.K_UPD_OFF,
                ) { vm.setUpdateNotifications(it) }
            }
            item {
                // ── when it last asked, said out loud ──
                //
                // Without this, "there is no update" and "nothing has been checked" look
                // identical, which is how a silent updater gets reported as a broken one and
                // cannot be argued with. Two facts, both already stored: the version running,
                // and when GitHub last answered.
                val checkedAt by prefs.updateLastCheckedAt.collectAsState()
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(
                        "Running " + dev.niccc2007.filet.update.Updater.installed.toString() +
                            if (checkedAt <= 0L) {
                                "  ·  not checked yet"
                            } else {
                                "  ·  checked " + dev.niccc2007.filet.playback.agoOf(
                                    System.currentTimeMillis() - checkedAt,
                                )
                            },
                        fontSize = 10.5.sp,
                        color = Filet.colors.fg3,
                    )
                    Spacer(Modifier.height(6.dp))
                    SmallButton("Check now") { vm.checkForUpdates() }
                }
            }
        }
        item {
            SettingsSection(
                "Logs",
                "",
            )
        }
        anchor(dev.niccc2007.filet.log.FiletLog.PREF_VERBOSE)
        item {
            ToggleRow(
                "Detailed logging",
                "Logs every step, not only warnings and failures.",
                verboseLogs,
                key = dev.niccc2007.filet.log.FiletLog.PREF_VERBOSE,
            ) { prefs.setVerboseLogs(it) }
        }
        item { LogFileRow(vm) }
        item {
            SettingsSection(
                "Settings transfer",
                "",
            )
        }
        item {
            HoldHint("A plain text file, with nothing that identifies this phone.") {
                Row(Modifier.padding(horizontal = 15.dp, vertical = 4.dp)) {
                    SmallButton("Export") { vm.openSettingsExport() }
                    Spacer(Modifier.width(8.dp))
                    SmallButton("Import") { vm.openSettingsImport() }
                }
            }
        }
        }
        }
    }
    }
    }

    pickingOpenerFor?.let { ext ->
        OpenerPicker(vm, ext) { pickingOpenerFor = null }
    }
}

/**
 * This run's log file, and the way to it.
 *
 * A setting that writes a file somebody cannot find is a setting that does nothing for them. The
 * row names the file this run is writing and opens the folder in Filet itself - which is the whole
 * reason the logs are in shared storage rather than app-private storage.
 */
@Composable
private fun LogFileRow(vm: BrowserViewModel) {
    val colors = Filet.colors
    val file = dev.niccc2007.filet.log.FiletLog.file
    Column(
        Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 2.dp, bottom = 6.dp),
    ) {
        Text(
            if (file == null) "No log file yet" else "Writing " + file.name,
            fontSize = 10.5.sp,
            color = colors.fg3,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.height(7.dp))
        SmallButton("Open logs") { vm.openLogsFolder() }
    }
}

/**
 * Says that a setting governs something still being worked out.
 *
 * On the setting rather than only in the release notes: notes are read once, by whoever
 * happens to read them, and this is the screen somebody is on when the thing misbehaves.
 * It is the difference between "the app is broken" and "that part is new".
 */
@Composable
fun BetaTag() {
    val colors = Filet.colors
    Text(
        "BETA",
        fontSize = 8.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = colors.accent,
        modifier = Modifier
            .padding(start = 7.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(colors.accent.copy(alpha = 0.15f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * A setting new in this release: filled, where [BetaTag] is tinted, because it says "look here"
 * rather than "this may change".
 */
@Composable
fun NewTag() {
    val colors = Filet.colors
    Text(
        "NEW",
        fontSize = 8.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
            .padding(start = 7.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(colors.good)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** A labelled slider with the sentence that says what moving it does. */
/**
 * How far in a dependent row sits.
 *
 * ## Why these rows needed an indent at all
 *
 * The player's settings are two levels deep - the glow, then the pulse under it, then the
 * pulse's own four controls - and every one of them was drawn at the same 14dp margin. Read
 * top to bottom that is eight equal siblings, so nothing says that turning the glow off takes
 * seven of them with it, and the list reads as a pile of unrelated switches rather than as one
 * feature with its settings. The panel inside the player already indents its sub-rows; this
 * brings the two into line.
 *
 * One step, not two. A second level of indent on the pulse's children would cost 28dp of a
 * phone's width to say something the enclosing switch already says.
 */
private val SUB_INDENT = 30.dp

/** The text sizes Settings offers. The document's Aa panel steps through every ten between. */

@Composable
fun SliderRow(
    title: String,
    /** What it does, shown on hold rather than printed. See [HoldHint]. */
    hint: String?,
    value: Float,
    beta: Boolean = false,
    /** True for a row that only applies while the row above it is on. See [SUB_INDENT]. */
    sub: Boolean = false,
    /** A live value or a warning, which stays printed under the title. */
    status: String? = null,
    /** The preference this row writes, shown last in its hint. */
    key: String? = null,
    onChange: (Float) -> Unit,
) = HoldHint(hint, key) {
    val colors = Filet.colors
    Column(
        Modifier.padding(
            start = if (sub) SUB_INDENT else 14.dp,
            end = 14.dp,
            top = 4.dp,
            bottom = 4.dp,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            HintInfo()
            if (beta) BetaTag()
        }
        if (status != null) Text(status, fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp)
        CompactSlider(value, onChange)
    }
}

/**
 * Material's slider and switch at the size of the text beside them.
 *
 * Bug identified here: the rows were slimmed to 13sp titles with the hint moved behind a hold,
 * but the controls kept Material's full size. A Switch reserves a 48dp touch square however small
 * it draws, and the 1.4 Slider draws a 44dp thumb, so a one-line toggle stood 66dp tall and a
 * slider row 74 - each row read as if a second line of text were still under its title, with
 * nothing there.
 *
 * The touch target does not shrink with the drawing. A toggle row is clickable end to end, so
 * its target is the whole 44dp row rather than the switch; a slider keeps a 32dp band to drag in.
 */
@Composable
internal fun CompactSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Box(Modifier.size(42.dp, 26.dp), contentAlignment = Alignment.Center) {
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                modifier = Modifier.requiredSize(52.dp, 32.dp).scale(0.8f),
            )
        }
    }
}

/** See [CompactSwitch]. The kit's slider, the one a dialogue's `DlgSlider` draws as well. */
@Composable
private fun CompactSlider(value: Float, onChange: (Float) -> Unit) =
    dev.niccc2007.filet.ui.dialogs.FiletSlider(value, onChange)

@Composable
fun ToggleRow(
    title: String,
    /** What it does, shown on hold rather than printed. See [HoldHint]. */
    hint: String?,
    checked: Boolean,
    beta: Boolean = false,
    /** True for a row that only applies while the row above it is on. See [SUB_INDENT]. */
    sub: Boolean = false,
    /** A live value or a warning, which stays printed under the title. */
    status: String? = null,
    /** The preference this row writes, shown last in its hint. */
    key: String? = null,
    /** True when [status] is something to act on. */
    statusWarns: Boolean = false,
    /** Drawn where the switch is, while something else has to be done before it can be one. */
    instead: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) = HoldHint(hint, key) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(
                start = if (sub) SUB_INDENT else 14.dp,
                end = 14.dp,
                top = 9.dp,
                bottom = 9.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                HintInfo()
                if (beta) BetaTag()
            }
            if (status != null) Text(status, fontSize = 10.5.sp, color = if (statusWarns) colors.warn else colors.fg3, lineHeight = 14.sp)
        }
        Spacer(Modifier.width(10.dp))
        if (instead != null) instead() else CompactSwitch(checked, onChange)
    }
}

/**
 * A row of mutually exclusive choices.
 *
 * ## It wraps, and that is the whole fix
 *
 * A plain [Row] lays its children out side by side whether or not there is room, so in a
 * split pane the fourth palette came out as "I / n / k" standing outside the control's own
 * border, and the selected "Large" chip grew into a two-line block that pushed the row to
 * twice its height. Neither was a styling problem; the control was being asked for a width
 * it did not have and had no way to say so.
 *
 * [FlowRow] moves what does not fit onto a second line. At full width nothing moves - it
 * measures identically to the Row it replaced, border still hugging the chips - so this
 * costs nothing on a phone held in one hand and is the whole of the repair in a split.
 *
 * The chips themselves never wrap internally (`softWrap = false`): a chip is one word for
 * one choice, and a choice broken across two lines is unreadable at this size.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SegmentRow(
    label: String,
    options: List<String>,
    selected: Int,
    /** True for a row that only applies while the row above it is on. See [SUB_INDENT]. */
    sub: Boolean = false,
    beta: Boolean = false,
    /** A setting that did not exist in the last release. See [NewTag]. */
    fresh: Boolean = false,
    /** What it, or the chosen option, does - shown on hold. See [HoldHint]. */
    hint: String? = null,
    /** A live value or a warning, which stays printed under the chips. */
    status: String? = null,
    /** The preference this row writes, shown last in its hint. */
    key: String? = null,
    /** A colour for each option, drawn as a small square before its name. */
    swatches: List<Color>? = null,
    onPick: (Int) -> Unit,
) = HoldHint(hint, key) {
    val colors = Filet.colors
    Column(Modifier.padding(start = if (sub) 14.dp + SUB_INDENT else 14.dp, end = 14.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, color = colors.fg2)
            if (beta) BetaTag()
            if (fresh) NewTag()
            HintInfo()
        }
        Spacer(Modifier.height(5.dp))
        FlowRow(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, colors.lineSoft, RoundedCornerShape(8.dp)),
        ) {
            options.forEachIndexed { i, opt ->
                val on = i == selected
                Row(
                    Modifier
                        .background(if (on) colors.accent else Color.Transparent)
                        .clickable { onPick(i) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    swatches?.getOrNull(i)?.let {
                        dev.niccc2007.filet.ui.Swatch(it)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        opt,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else colors.fg2,
                    )
                }
            }
        }
        if (status != null) {
            Spacer(Modifier.height(5.dp))
            Text(status, fontSize = 11.5.sp, color = colors.fg3, lineHeight = 15.sp)
        }
    }
}

/**
 * The Music | Video switch at the top of the Sound section: which player's set is shown.
 * It writes no preference (it only picks which rows are shown), so it names none.
 */
/**
 * A tab's parts as one row of segments the width of the page (FILET-STANDARD §7, a choice of
 * two to four), under the tab strip: the same cells as a [SegmentRow], stretched to share the row.
 */
@Composable
private fun SettingsParts(parts: List<SettingsPart>, on: SettingsPart, pick: (SettingsPart) -> Unit) {
    val colors = Filet.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(8.dp)),
    ) {
        for (p in parts) {
            val chosen = p == on
            dev.niccc2007.filet.ui.FitLabel(
                p.label,
                sp = 11.5f,
                floor = 8.5f,
                weight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                color = if (chosen) MaterialTheme.colorScheme.onPrimary else colors.fg2,
                modifier = Modifier
                    .weight(1f)
                    .background(if (chosen) colors.accent else Color.Transparent)
                    .clickable { pick(p) }
                    .padding(vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun IndexStatusCard(vm: BrowserViewModel) {
    val colors = Filet.colors
    val status by vm.indexStatus.collectAsState()
    val run by vm.indexRun.collectAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(10.dp))
            .background(colors.raised)
            .padding(12.dp),
    ) {
        // SEARCH.md §7.11: the controls are only honest if the readout beside them is real.
        Text(status.headline, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(3.dp))
        Text(status.detail, fontSize = 10.5.sp, color = colors.fg3, lineHeight = 14.sp)

        // A run the user started, and why it is or is not still going. The complaint this
        // answers was "why did it stop?" - so a finished run keeps its reason on screen
        // instead of vanishing and leaving the readout looking identical to a run that never
        // happened.
        if (run.line.isNotEmpty()) {
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (run.active) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = colors.accent,
                    )
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    run.line,
                    fontSize = 11.sp,
                    color = when {
                        run.active -> colors.accent
                        run.endedBecause == CrawlEnd.DONE -> colors.fg2
                        run.endedBecause == CrawlEnd.FAILED -> colors.bad
                        else -> colors.warn
                    },
                )
            }
            run.endedBecause?.takeIf { !run.active }?.let { end ->
                Spacer(Modifier.height(3.dp))
                Text(end.explanation, fontSize = 10.sp, color = colors.fg3, lineHeight = 13.5.sp)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // R1, no dead switches: while a crawl is running, the button that starts one is a
            // button that does nothing, so it becomes the one that stops it.
            // One button, three states, decided by IndexRun.action - Chosen over two
            // separate buttons: "if the user wants to rebuild from scratch then press the
            // clear button that already exists". So there is no rebuild control to press by
            // accident, and clearing is the deliberate act it should be.
            if (run.active) SmallButton(run.action) { vm.stopIndexing() }
            else SmallButton(run.action) { vm.reindexNow() }
            SmallButton("Clear index") { vm.clearIndex() }
        }
        Spacer(Modifier.height(6.dp))
        // Was one 442-character paragraph. Nothing in it was wrong and none of it was needed
        // before pressing the button, which is the definition of something that belongs shut.
        dev.niccc2007.filet.ui.tabs.NoteStack(
            "About indexing",
            listOf(
                "Updates add new files and drop removed ones.",
                "Runs when Filet opens, and continues while locked.",
                "Stops from the notification, or by itself below 15% battery.",
                "Clear index deletes it; the next run rebuilds it.",
            ),
        )
    }
}

/**
 * Where Filet's derived files live, how big they have become, and the way into the folder.
 *
 * ## Why this is a setting at all
 *
 * The default moved out of Android's cache directory, and that is a real trade rather than a
 * straight win. What was gained: beat maps survive, because the system empties `cacheDir`
 * whenever the phone wants room and does not say so - which quietly threw away work that cost
 * two seconds of spectrum analysis per track. What was lost: nothing empties it for you any
 * more. Somebody who would rather have the old behaviour should be able to have it, so the
 * choice is here and the consequence of each option is written next to it rather than implied.
 *
 * ## Why the sizes are per folder
 *
 * A single "Clear cache" button tells somebody nothing about what they are about to lose. Ten
 * megabytes of decoded samples and seventy kilobytes of beat maps are both "cache", and only
 * one of them is worth keeping - so the folders are listed with what each holds and what it
 * costs, and the row that cannot be made again is not offered for deletion at all.
 */
/** How many of the native index sweep's folders show before "Show all". */
private const val NATIVE_FOLDERS_SHOWN = 5

/**
 * The name rules New files leaves out, and the folders anything matching them contains.
 *
 * ## Why this one IS a text field when the folder list deliberately is not
 *
 * The folder list next to it is read-and-undo on purpose: a folder gets hidden from the row it
 * was noisy on, where the thing being hidden is in front of you, and a path typed into a
 * settings box is a second way to do it that can be wrong and cannot be checked.
 *
 * A prefix is the opposite. It is short, it is not a path so there is nothing to mistype into
 * a different real place, and - crucially - it is a rule about things that have not appeared
 * yet. `.trashed-1699`, `.trashed-1700`: blocking those one folder at a time is a losing game
 * because the next one has a different number on the end. That is the whole reason to have
 * prefixes at all, and it cannot be done by pointing at a row.
 *
 * The suggestions are chips rather than a default value. A feed that hid things from the first
 * launch would be impossible to tell apart from a feed that was not working.
 */
@Composable
private fun FeedRulesCard(vm: BrowserViewModel) {
    val colors = Filet.colors
    val saved by vm.prefs.feedRules.collectAsState()
    // The text is the field's own state while it is being typed; the SET is the authority.
    // Rebuilt whenever the stored value changes from elsewhere - a chip, another screen - so
    // the box can never show a rule that is not in force.
    // Exactly what is in force, never a placeholder standing in for it. The defaults live in
    // the preference - see `FeedExclusions.DEFAULT_RULES` for what went wrong when they
    // lived here.
    var text by remember(saved) { mutableStateOf(FeedExclusions.format(saved)) }

    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
        HoldHint("Hides files and folders from New files by name. A hidden folder hides everything in it.", key = Prefs.K_FEED_RULES) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Content exclusion list",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                HintInfo()
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                // Applied as it is typed rather than behind a Save. There is nothing to
                // commit - the feed re-reads the rule on its next page - and a Save button
                // is one more thing to forget to press.
                vm.prefs.setFeedRules(FeedExclusions.parse(it))
            },
            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
            placeholder = { Text("Nothing hidden", fontSize = 12.sp, color = colors.fg3) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in FeedExclusions.SUGGESTED) {
                val on = p in saved
                SmallButton(if (on) "✓ $p" else p) {
                    val next = if (on) saved - p else saved + p
                    vm.prefs.setFeedRules(next)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        // One line per kind of rule, the example first. Printed rather than behind a hold,
        // because the star is the whole syntax and somebody typing a rule needs it in view.
        FeedRuleLegend()
    }
}

/** What each kind of line does, with an example of each. See `FeedExclusions.rule`. */
@Composable
private fun FeedRuleLegend() {
    val colors = Filet.colors
    val lines = listOf(
        ".thumbnails" to "that exact name",
        "log_*" to "names starting with log_",
        "*.ft_lnk" to "names ending in .ft_lnk",
        "*cache*" to "names with cache anywhere in them",
    )
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("One rule per line:", fontSize = 11.sp, color = colors.fg2)
        for ((example, meaning) in lines) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    example,
                    fontSize = 11.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.width(96.dp),
                )
                Text(meaning, fontSize = 11.sp, color = colors.fg3)
            }
        }
    }
}

/**
 * Settings › Storage › Bin (FILET-STANDARD §7 "The Bin's settings"): what the bin holds, with the
 * way into it, then Keep, then Limits (both clear the oldest first), then After a delete.
 */
@Composable
private fun BinCard(vm: BrowserViewModel) {
    val colors = Filet.colors
    val revision by vm.bins.revision.collectAsState()
    val shelves by produceState(emptyList<dev.niccc2007.filet.bin.Bins.Shelf>(), revision) {
        value = vm.bins.read(vm.binTops(), waitMs = 1_500)
    }
    val items = shelves.flatMap { it.items.orEmpty() }
    val drives = shelves.filter { !it.items.isNullOrEmpty() }.map { vm.binDriveName(it.top.toString()) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(colors.high),
            contentAlignment = Alignment.Center,
        ) { Icon(FiletIcons.Delete, null, tint = colors.fg2, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (items.isEmpty()) "Empty" else "${items.size} ${if (items.size == 1) "item" else "items"} · ${humanSize(items.sumOf { it.bytes })}",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                when (drives.size) {
                    0 -> "Deleted files wait here before they go for good."
                    1 -> "On ${drives[0]}"
                    else -> "On " + drives.dropLast(1).joinToString(", ") + " and " + drives.last()
                },
                fontSize = 10.5.sp,
                color = colors.fg3,
            )
        }
        SmallButton("Open the bin") {
            vm.openPage(dev.niccc2007.filet.browser.Page(dev.niccc2007.filet.browser.PaneKind.BIN, "Bin"))
        }
    }

    SettingsSubHead("Keep")
    val keep by vm.prefs.binKeepDays.collectAsState()
    val keepSteps = listOf(1, 3, 7, 14, 30, 60, 90, 0)
    val keepCustom = keep !in keepSteps
    var keepTyping by remember { mutableStateOf(false) }
    SegmentRow(
        "Keep deleted files for, in days",
        keepSteps.map { if (it == 0) "Never" else it.toString() } + (if (keepCustom) "Custom · $keep" else "Custom"),
        if (keepCustom) keepSteps.size else keepSteps.indexOf(keep),
        // PROSE OK: the one place that says what Never and Custom do, before a file is lost to the choice.
        hint = "How long a deleted file waits in the bin before it goes for good. Never keeps it until the bin is emptied or a limit clears it. Custom takes any number of days.",
        key = Prefs.K_BIN_KEEP,
    ) { i -> if (i == keepSteps.size) keepTyping = true else vm.prefs.setBinKeepDays(keepSteps[i]) }
    if (keepTyping) {
        CustomWholeDialog("Keep deleted files for", "Days", "days", if (keepCustom) keep else 0, max = 3650, onDismiss = { keepTyping = false }) {
            vm.prefs.setBinKeepDays(it)
            keepTyping = false
        }
    }

    SettingsSubHead("Limits", "Each clears the oldest first, a drive at a time.")
    val cap by vm.prefs.binCapPercent.collectAsState()
    val capSteps = listOf(0, 5, 10, 20)
    val capCustom = cap !in capSteps
    var capTyping by remember { mutableStateOf(false) }
    SegmentRow(
        "Cap each drive's bin",
        capSteps.map { if (it == 0) "Off" else "$it%" } + (if (capCustom) "Custom · $cap%" else "Custom"),
        if (capCustom) capSteps.size else capSteps.indexOf(cap),
        // PROSE OK: a file bigger than the cap is deleted for good, and that has to be read before the cap is set.
        hint = "The most a drive's bin may hold, as a share of the drive. Past it, the oldest go first. A file bigger than the cap can't go to the bin and is deleted for good, and the delete says so first.",
        key = Prefs.K_BIN_CAP,
    ) { i -> if (i == capSteps.size) capTyping = true else vm.prefs.setBinCapPercent(capSteps[i]) }
    if (capTyping) {
        CustomWholeDialog("Cap each drive's bin", "Share of the drive", "%", if (capCustom) cap else 0, max = 90, onDismiss = { capTyping = false }) {
            vm.prefs.setBinCapPercent(it)
            capTyping = false
        }
    }
    val guard by vm.prefs.binGuard.collectAsState()
    val guardSteps = listOf(0L, 500 * CustomSize.MB, CustomSize.GB, 5 * CustomSize.GB)
    val guardCustom = guard !in guardSteps
    var guardTyping by remember { mutableStateOf(false) }
    SegmentRow(
        "Free-space guard",
        guardSteps.map { if (it == 0L) "Off" else FiletStore.remindLabel(it) } + (if (guardCustom) "Custom · " + FiletStore.remindLabel(guard) else "Custom"),
        if (guardCustom) guardSteps.size else guardSteps.indexOf(guard),
        // PROSE OK: says the guard empties the bin on its own, oldest first, which nothing else on the page shows.
        hint = "Keeps at least this much of a drive free. When a drive runs shorter, its bin gives back space, oldest first. Custom takes any size.",
        key = Prefs.K_BIN_GUARD,
    ) { i -> if (i == guardSteps.size) guardTyping = true else vm.prefs.setBinGuard(guardSteps[i]) }
    if (guardTyping) {
        CustomSizeDialog("Free-space guard", start = if (guardCustom) guard else 0L, onDismiss = { guardTyping = false }) {
            vm.prefs.setBinGuard(it)
            guardTyping = false
        }
    }

    SettingsSubHead("After a delete")
    val say by vm.prefs.binSayHolds.collectAsState()
    ToggleRow(
        "Say what it holds",
        "The Undo message says how much is still in the bin, so a delete that freed nothing yet is plain.",
        say,
        key = Prefs.K_BIN_SAY,
    ) { vm.prefs.setBinSayHolds(it) }
}

@Composable
private fun CacheCard(vm: BrowserViewModel) {
    val colors = Filet.colors
    val context = LocalContext.current
    val where by vm.prefs.cacheLocation.collectAsState()
    // Re-read after a change or a clear, off the main thread: it walks the folders.
    //
    // Bug identified here: this card is one item of the tab's LazyColumn, and an item that
    // scrolls out of view leaves composition. Coming back, produceState started again from an
    // empty list, so every folder row vanished and reappeared a moment later - the whole list
    // appeared to reload on each scroll up. It now starts from the last readout and the walk
    // only replaces it, so a scroll back shows the same numbers it left.
    var tick by remember { mutableIntStateOf(0) }
    val sizes by produceState(StorageReadout.sizes, where, tick) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                FiletStore.Area.entries.map { it to FiletStore.sizeOf(context, it) }
            }.getOrDefault(emptyList())
        }
        StorageReadout.sizes = value
    }

    SegmentRow(
        "App data location",
        FiletStore.Location.entries.map { it.label },
        FiletStore.Location.entries.indexOf(where),
        hint = "Settings, playlists and bookmarks always stay in the Filet folder.",
        key = PrefKeys.CACHE_LOCATION,
    ) { i -> vm.prefs.setCacheLocation(FiletStore.Location.entries[i]) }
    val apkWorkShared by vm.prefs.apkWorkShared.collectAsState()
    SegmentRow(
        "APK working copies",
        listOf("App folder", "Shared storage"),
        if (apkWorkShared) 1 else 0,
        fresh = true,
        key = PrefKeys.APK_WORK_SHARED,
    ) { i -> vm.prefs.setApkWorkShared(i == 1) }
    val remindPast by vm.prefs.cacheRemindPast.collectAsState()
    // A size typed in rather than picked: the last chip, which then says what it is.
    val remindCustom = remindPast !in FiletStore.REMIND_STEPS
    var remindTyping by remember { mutableStateOf(false) }
    SegmentRow(
        "Remind me past",
        FiletStore.REMIND_STEPS.map(FiletStore::remindLabel) +
            (if (remindCustom) "Custom · " + FiletStore.remindLabel(remindPast) else "Custom"),
        if (remindCustom) FiletStore.REMIND_STEPS.size else FiletStore.REMIND_STEPS.indexOf(remindPast),
        hint = "Home mentions the cache once it grows past this. Custom takes any size.",
        key = Prefs.K_CACHE_REMIND,
    ) { i ->
        if (i == FiletStore.REMIND_STEPS.size) remindTyping = true
        else vm.prefs.setCacheRemindPast(FiletStore.REMIND_STEPS[i])
    }
    if (remindTyping) {
        CustomSizeDialog(
            "Remind me past",
            start = if (remindCustom) remindPast else 0L,
            onDismiss = { remindTyping = false },
        ) { bytes ->
            vm.prefs.setCacheRemindPast(bytes)
            remindTyping = false
        }
    }
    // What the setting does not move is the hint on App data location, above the folder list.
    //
    // The setting moves the derived half - the things Filet can work out again. It does not
    // move what cannot be: settings, playlists and bookmarks live in the Filet folder whatever
    // this is set to, because a control worded about working files that could quietly put
    // somebody's playlists back somewhere a wipe deletes them is a trap. That is not
    // hypothetical - it is what was lost the day this was written.

    for ((area, bytes) in sizes) {
        if (bytes <= 0L) continue
        HoldHint(area.note) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(area.folder, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                HintInfo()
            }
            Text(
                humanSize(bytes),
                fontSize = 12.sp,
                fontFamily = null,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                color = colors.fg2,
            )
            // Only what can be made again. A button that deletes somebody's scripts does not
            // belong beside one that deletes a decoded copy of a song.
            if (area.disposable) {
                Spacer(Modifier.width(10.dp))
                SmallButton("Clear") {
                    FiletStore.clear(context, area)
                    vm.prefs.setCacheRemindDismissed(0L)
                    tick++
                }
            }
        }
        }
    }
    // Beside the folders, never among them: what cannot be made again has its own rows and its own question.
    RememberedRows()
    // Restoring, for the case the silent path cannot cover.
    //
    // A cleared app whose All-files access survived is put back before the first preference is
    // read, with nothing to decide - see `FiletApp.restoreSettingsIfLost`. A FRESH INSTALL has
    // no permission at startup and cannot see shared storage at all, so it reaches here
    // instead: the snapshot is found once permission exists, and applying it needs a restart
    // because the settings were already read into memory on the way to this screen.
    val savedAt by produceState(StorageReadout.savedAt, tick) {
        value = withContext(Dispatchers.IO) {
            runCatching { SettingsHome.newestAt(context) }.getOrNull()
        }
        StorageReadout.savedAt = value
    }
    savedAt?.let { stamp ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Settings backup", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "Saved " + ago(stamp),
                    fontSize = 10.5.sp,
                    color = colors.fg3,
                )
            }
            SmallButton("Restore") {
                if (SettingsHome.restore(context) > 0) vm.restartForRestoredSettings()
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SmallButton("Open folder") { vm.openFiletFolder() }
        SmallButton("Clear cache") {
            for (a in FiletStore.Area.entries) if (a.disposable) FiletStore.clear(context, a)
            // The size a dismissal measured is gone with it.
            vm.prefs.setCacheRemindDismissed(0L)
            tick++
        }
    }
}

/**
 * The cache card's last measurement, kept outside the card so it outlives the list item.
 * Only a starting point: the card measures again every time it is composed.
 */
private object StorageReadout {
    @Volatile var sizes: List<Pair<FiletStore.Area, Long>> = emptyList()
    @Volatile var savedAt: Long? = null
}

@Composable
private fun StorageAccessCard(vm: BrowserViewModel) {
    val colors = Filet.colors
    // Reads the actual state instead of assuming the worst.
    //
    // This card offered **Grant all files** whether or not all-files access was already
    // granted, which was the report: a button that offers something you already have makes
    // you doubt that the grant took. It knows now, and when it has the access it says so and
    // offers only the thing that is still useful - another folder on top.
    val granted = dev.niccc2007.filet.perms.rememberGrantedPermissions()
    val hasAll = dev.niccc2007.filet.perms.Perms.ALL_FILES in granted
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.lineSoft, RoundedCornerShape(10.dp))
            .background(colors.raised)
            .padding(12.dp),
    ) {
        Text(
            if (hasAll) {
                "All files access granted."
            } else {
                "Only granted folders are visible."
            },
            fontSize = 11.sp, color = colors.fg2, lineHeight = 15.sp,
        )
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!hasAll) SmallButton("All files access") { vm.requestAllFiles() }
            SmallButton("Add a folder") { vm.requestFolderGrant() }
        }
    }
}

/**
 * [copied]: null for a button that copies nothing; for one that does, whether its check shows.
 * [bad]: a button that destroys something (the Bin's Empty bin), in the danger ink.
 */
@Composable
fun SmallButton(text: String, copied: Boolean? = null, bad: Boolean = false, onClick: () -> Unit) {
    val colors = Filet.colors
    Box {
        Text(
            text,
            fontSize = 11.5.sp,
            color = if (bad) colors.bad else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .border(1.dp, if (bad) colors.bad.copy(alpha = 0.45f) else colors.lineSoft, RoundedCornerShape(7.dp))
                .background(if (bad) colors.bad.copy(alpha = 0.08f) else colors.high)
                .clickable(onClick = onClick)
                .padding(horizontal = 11.dp, vertical = 6.dp),
        )
        if (copied != null) CopiedCheck(copied)
    }
}

/** The app volume as the row says it, with the boost's read-back rule where there is a boost. */
private fun volumeStatus(volume: Int): String =
    if (volume > 100) "$volume%, back to 100% the next time Filet starts" else "$volume%"
