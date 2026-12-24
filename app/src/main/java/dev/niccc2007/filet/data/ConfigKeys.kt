package dev.niccc2007.filet.data

/**
 * Every preference Filet keeps in its main store, and what each one is.
 *
 * ## Why one registry
 *
 * Three things need the same facts about a key: the settings file Filet keeps in its own folder
 * (`filet.json`, see [ConfigSync]), the export that carries a setup to another phone
 * ([SettingsTransfer]), and anything that reads a value it did not write - a hand-edited file, an
 * import from an older build. Before this they were three lists. The export's lists had already
 * drifted: thirteen settings added since it was written were in none of its sections, and its
 * encoder returned null for a string set, so the custom extensions and the blocked folders were
 * listed for export and silently never written.
 *
 * So a key is declared here once, with its type and the export section it belongs to, and the
 * other two read it. `ConfigKeysTest` scans the sources for preference keys and fails on any that
 * is neither registered nor [EXCLUDED] with a reason - a new setting cannot be added without
 * deciding whether it travels.
 *
 * ## Why the type is declared rather than read off the stored value
 *
 * A key that has never been written has no stored value to read a type from, and a hand-edited
 * file says `18080` without saying whether that is an Int or a Long. `SharedPreferences` throws
 * on the next read of a key written with the wrong putter, at some unrelated moment later. The
 * declared type is what lets a value from a file be refused at the door instead.
 */
enum class ConfigType { BOOL, INT, LONG, FLOAT, STRING, STRING_SET, JSON }

/**
 * One preference.
 *
 * @param values the only strings it accepts, for a key that stores an enum's name. Null where
 *   the getter normalises anything it is given.
 * @param inFile whether `filet.json` carries it. False for what must not sit in a file any app
 *   with storage access can read - share access codes - and for a superseded key.
 * @param legacy a key a later key replaced, still read for old exports. See
 *   [SettingsTransfer.SUPERSEDED].
 */
data class ConfigKey(
    val key: String,
    val type: ConfigType,
    val section: SettingsTransfer.Section,
    val values: List<String>? = null,
    val inFile: Boolean = true,
    val legacy: Boolean = false,
)

object ConfigKeys {

    private fun names(entries: List<Enum<*>>) = entries.map { it.name }

    private fun look(key: String, type: ConfigType, values: List<String>? = null, inFile: Boolean = true, legacy: Boolean = false) =
        ConfigKey(key, type, SettingsTransfer.Section.LOOK, values, inFile, legacy)

    private fun act(key: String, type: ConfigType, values: List<String>? = null, inFile: Boolean = true, legacy: Boolean = false) =
        ConfigKey(key, type, SettingsTransfer.Section.BEHAVIOUR, values, inFile, legacy)

    private fun opener(key: String, type: ConfigType) =
        ConfigKey(key, type, SettingsTransfer.Section.OPENERS)

    private fun sharing(key: String, type: ConfigType, inFile: Boolean = true) =
        ConfigKey(key, type, SettingsTransfer.Section.SHARING, inFile = inFile)

    /** In the order `filet.json` lists them: the look, then behaviour, then the rest. */
    val ALL: List<ConfigKey> = listOf(
        // ── appearance and layout ──
        look("ui.theme", ConfigType.STRING, names(ThemeChoice.entries)),
        look("ui.accent", ConfigType.STRING, names(AccentChoice.entries)),
        look("browse.viewStep", ConfigType.INT),
        look("browse.tabSize", ConfigType.STRING, names(TabSize.entries)),
        look("ui.scrollSide", ConfigType.STRING, names(dev.niccc2007.filet.ui.SideCue.entries)),
        look("ui.scrollDown", ConfigType.STRING, names(dev.niccc2007.filet.ui.DownCue.entries)),
        look("ui.scrollTop", ConfigType.STRING, names(dev.niccc2007.filet.ui.TopCue.entries)),
        look("ui.scrollFileList", ConfigType.STRING, names(dev.niccc2007.filet.ui.FileListCue.entries)),
        look("browse.bottomBar", ConfigType.STRING),
        look("browse.selectionBar", ConfigType.STRING),
        look("browse.barPlace", ConfigType.STRING, names(dev.niccc2007.filet.browser.BarPlace.entries)),
        look("browse.pillButtons", ConfigType.BOOL),
        look("browse.split", ConfigType.FLOAT),
        look("browse.restoreTabs", ConfigType.BOOL),
        look("browse.pagesInNewTab", ConfigType.BOOL),
        look("browse.newTabBeside", ConfigType.BOOL),
        look("browse.upRow", ConfigType.BOOL),
        look("entry.parts", ConfigType.STRING),
        look("entry.sideFile", ConfigType.STRING),
        look("entry.sideFolder", ConfigType.STRING),
        look("entry.dateStyle", ConfigType.STRING, names(dev.niccc2007.filet.browser.DateStyle.entries)),
        look("entry.dateOrder", ConfigType.STRING, names(dev.niccc2007.filet.browser.DateOrder.entries)),
        look("entry.dateSeparator", ConfigType.STRING),
        look("entry.relativeDates", ConfigType.BOOL),
        look("entry.timeOfDay", ConfigType.STRING, names(dev.niccc2007.filet.browser.TimeOfDay.entries)),
        look("entry.subtitle", ConfigType.BOOL, inFile = false, legacy = true),
        look("entry.measure", ConfigType.BOOL, inFile = false, legacy = true),
        look("entry.dateColumn", ConfigType.BOOL, inFile = false, legacy = true),
        look("files.nameLines", ConfigType.INT),
        look("home.order", ConfigType.STRING),
        look("home.hiddenSections", ConfigType.STRING_SET),
        look("home.hiddenCards", ConfigType.STRING_SET),
        look("home.folds", ConfigType.STRING),
        look("home.arrived.count", ConfigType.INT),
        look("home.arrived.density", ConfigType.FLOAT),
        look("home.opened.count", ConfigType.INT),
        look("home.bin.count", ConfigType.INT),
        look("home.opened.density", ConfigType.FLOAT),
        look("home.feedLinked", ConfigType.BOOL),
        look("home.storage.layout", ConfigType.STRING, listOf("flow", "grouped")),
        look("home.storage.perApp", ConfigType.STRING, listOf("each", "app")),
        look("home.storage.bars", ConfigType.BOOL),
        look("home.look", ConfigType.STRING, listOf("cards", "lines")),
        look("home.look.foldedCards", ConfigType.STRING, listOf("small", "split", "pills", "line", "each")),
        look("home.look.foldedLines", ConfigType.STRING, listOf("small", "split", "pills", "line", "each")),
        look("home.drives.order", ConfigType.STRING),
        look("home.drives.groups", ConfigType.STRING),
        look("home.categories.hidden", ConfigType.STRING_SET),
        look("playlists.grid", ConfigType.BOOL),
        look("music.order", ConfigType.STRING),
        look("music.hidden", ConfigType.STRING_SET),
        look("music.layout", ConfigType.STRING, listOf("SHELVES", "SWITCH")),
        look("music.wall", ConfigType.BOOL),
        look("music.wall.moving", ConfigType.BOOL),
        look("music.wall.songs", ConfigType.BOOL),
        look("music.albums.sort", ConfigType.STRING, listOf("NAME", "ARTIST", "YEAR", "ADDED")),
        look("music.artists.sort", ConfigType.STRING, listOf("NAME", "SONGS")),
        look("drawer.order", ConfigType.STRING),
        // Filet's pages in Quick access, by tab id (browser/QuickPages.kt).
        look("drawer.quickPages", ConfigType.STRING),
        look("shortcuts.menu.v1", ConfigType.STRING),
        look("drawer.width", ConfigType.INT),
        look("rail.width", ConfigType.INT),
        look("viewer.grey", ConfigType.BOOL),
        look("editor.wrap", ConfigType.BOOL),
        // What Save does in each editor (handlers/SaveWay.kt).
        act("editor.saveWay.text", ConfigType.STRING, names(dev.niccc2007.filet.handlers.SaveWay.entries)),
        act("editor.saveWay.hex", ConfigType.STRING, names(dev.niccc2007.filet.handlers.SaveWay.entries)),
        act("editor.saveWay.picture", ConfigType.STRING, names(dev.niccc2007.filet.handlers.SaveWay.entries)),
        act("editor.saveWay.marks", ConfigType.STRING, names(dev.niccc2007.filet.handlers.SaveWay.entries)),
        // The editor's suggestions: on or off, what they learn from, and the other folders they
        // learn from - storage paths, which read the same on the next phone.
        act("editor.suggest", ConfigType.BOOL),
        act("editor.suggest.scope", ConfigType.STRING, values = listOf("FILE", "FOLDER")),
        act("editor.suggest.extra", ConfigType.STRING),
        // How documents read: the same for every document, so they travel with the look.
        look("read.size", ConfigType.INT),
        look("read.column", ConfigType.BOOL),
        look("read.tables", ConfigType.STRING, names(dev.niccc2007.filet.docs.TableMode.entries)),
        // How books look: the Reading sheet of a book (readers/book/BookLook.kt).
        look("read.book", ConfigType.JSON),
        look("read.comics", ConfigType.STRING, names(dev.niccc2007.filet.readers.book.Turning.PAGED)),
        look("read.paper", ConfigType.STRING, names(dev.niccc2007.filet.readers.book.BookLook.Paper.entries)),
        look("read.word", ConfigType.STRING, names(dev.niccc2007.filet.readers.word.WordOpens.entries)),
        look("read.sheets", ConfigType.STRING, names(dev.niccc2007.filet.readers.sheet.SheetOpens.entries)),
        look("drawer.hidden", ConfigType.STRING_SET),
        look("drawer.quick", ConfigType.BOOL),
        look("drawer.recent", ConfigType.BOOL),
        look("drawer.recentNew", ConfigType.BOOL),
        look("drawer.storage", ConfigType.BOOL),
        look("drawer.places", ConfigType.BOOL),
        look("drawer.tools", ConfigType.BOOL),
        look("drawer.toolPins", ConfigType.STRING),
        look("drives.names", ConfigType.JSON),
        look("folder.styles.v1", ConfigType.JSON),
        look("look.legacy.v1", ConfigType.JSON),
        // The app icon. Android holds which one is on, so it is never stored; Export reads it
        // and Import asks before switching. Not in filet.json: a file could only drift from it.
        look(dev.niccc2007.filet.icons.AppIconSwitch.EXPORT_KEY, ConfigType.STRING, inFile = false),
        // The opening that animates that icon. A look choice, so it travels with it.
        look(dev.niccc2007.filet.signet.LaunchIntro.KEY_INTRO, ConfigType.BOOL),
        look("details.memory", ConfigType.BOOL),

        // ── sorting and behaviour ──
        act("sort.key", ConfigType.STRING, names(SortKey.entries)),
        act("sort.desc", ConfigType.BOOL),
        act("sort.foldersFirst", ConfigType.BOOL),
        act("sort.folderKey", ConfigType.STRING, names(SortKey.entries)),
        act("sort.folderDesc", ConfigType.BOOL),
        // Disk map's own order, kept apart from the list's (Prefs.diskSort).
        act("disk.sort.key", ConfigType.STRING, names(SortKey.entries)),
        act("disk.sort.desc", ConfigType.BOOL),
        act("disk.sort.foldersFirst", ConfigType.BOOL),
        act("disk.sort.folderKey", ConfigType.STRING, names(SortKey.entries)),
        act("disk.sort.folderDesc", ConfigType.BOOL),
        // The drive Tools › Disk map opens without asking; a path, so it stays on this phone.
        look("disk.straight", ConfigType.STRING, inFile = false),
        act("browse.hidden", ConfigType.BOOL),
        // The Merge note folded into the path bar's pill (Prefs.splitNoteFolded).
        look("browse.splitNoteFolded", ConfigType.BOOL),
        act("files.rootVolumes", ConfigType.BOOL),
        act("view.tree", ConfigType.BOOL),
        act("view.tree.backFolds", ConfigType.BOOL),
        // How the Locker protects itself. Never in the file: its settings are reached only with
        // the Locker open, and a settings file any app with storage access can write must not be
        // a way to switch them off without the password. The password and the files are in the
        // Locker's own folder, never here.
        act("locker.lockOnLeave", ConfigType.BOOL, inFile = false),
        act("locker.lockInBackground", ConfigType.BOOL, inFile = false),
        act("locker.blockScreens", ConfigType.BOOL, inFile = false),
        act("locker.showCountLocked", ConfigType.BOOL, inFile = false),
        act("locker.holdMode", ConfigType.STRING, names(dev.niccc2007.filet.locker.HoldMode.entries), inFile = false),
        act("locker.holdMs", ConfigType.LONG, inFile = false),
        // Every Locker on this phone: its id, its name, and whether its card counts what is in it
        // while locked - what a card shows before its Locker opens. Each Locker's own rules are
        // sealed in its record; the locker.* switches above are read once, as the first Locker's,
        // when it first opens after the update. Never in the file: no other phone has these.
        act(dev.niccc2007.filet.locker.Lockers.KEY, ConfigType.STRING, inFile = false),
        // What taps do, per view: what a finger does, so it travels with the config.
        act("view.tap.lists", ConfigType.STRING),
        act("view.tap.gallery", ConfigType.STRING),
        act("view.tap.tree", ConfigType.STRING),
        look("view.list.iconScale", ConfigType.FLOAT),
        // Disk map: how a row's share is drawn, and List or Grid. See storage/DiskLook.kt.
        look("view.disk.show", ConfigType.STRING),
        look("view.disk.layout", ConfigType.STRING),
        // Disk map on or off: a view every file tab follows, like view.tree.
        act("view.disk.on", ConfigType.STRING, values = listOf("on", "off")),
        // Whether a document fetches its pictures from the web: what the phone does, not how it looks.
        act("read.webPictures", ConfigType.BOOL),
        act("view.reachMode", ConfigType.BOOL),
        // The choices under One-handed mode (browser/OneHand.kt).
        act("view.reachSpace", ConfigType.STRING, values = listOf("HEADER", "COMPACT", "PULL")),
        act("view.reachBottom", ConfigType.STRING, values = listOf("TABS_IN_PATH", "ONE_BAR", "FOUR_ROWS")),
        act("view.reachHideBars", ConfigType.BOOL),
        act("view.reachSideways", ConfigType.BOOL),
        act("view.reachLockup", ConfigType.BOOL),
        act("view.splitFit", ConfigType.STRING),
        act("panes.swipe", ConfigType.BOOL),
        act("panes.swipeHome", ConfigType.BOOL),
        act("panes.swipeAt", ConfigType.STRING),
        act("home.folder", ConfigType.STRING),
        act("home.hideStorage", ConfigType.BOOL),
        act("home.newFilesOrder", ConfigType.STRING),
        act("home.categoryLayout", ConfigType.STRING),
        act("home.blockedFolders", ConfigType.STRING_SET),
        act("home.feedRules", ConfigType.STRING_SET),
        act("home.feedPrefixes", ConfigType.STRING_SET, inFile = false, legacy = true),
        act("index.enabled", ConfigType.BOOL),
        act("index.auto", ConfigType.BOOL),
        act("index.native", ConfigType.BOOL),
        act("index.nativeFolders", ConfigType.STRING_SET),
        act("index.listenMinutes", ConfigType.INT),
        act("search.hidden", ConfigType.BOOL),
        act("search.reveals", ConfigType.BOOL),
        act("lists.showGoneFiles", ConfigType.BOOL),
        act("stop.confirm", ConfigType.BOOL),
        act("cache.location", ConfigType.STRING, names(FiletStore.Location.entries)),
        act("cache.remindPast", ConfigType.LONG),
        act("bin.keepDays", ConfigType.INT),
        act("bin.capPercent", ConfigType.INT),
        act("bin.guard", ConfigType.LONG),
        act("bin.sayHolds", ConfigType.BOOL),
        act("logs.verbose", ConfigType.BOOL),
        act("update.notificationsOff", ConfigType.BOOL),
        act("update.notesFraction", ConfigType.FLOAT),
        act("music.brainz", ConfigType.BOOL),
        act("music.relabel", ConfigType.BOOL),
        act("music.relabel.overwrite", ConfigType.BOOL),
        act("music.relabel.rename", ConfigType.BOOL),
        act("play.uninterrupted", ConfigType.BOOL),
        act("play.videoUninterrupted", ConfigType.BOOL),
        act("play.videoNext", ConfigType.BOOL),
        act("play.videoLoop", ConfigType.BOOL),
        act("play.videoSkip", ConfigType.INT),
        act("viewer.onlyKind", ConfigType.BOOL),
        act("play.videoPip", ConfigType.BOOL),
        // Each player's own sound, music and video apart. The volume travels as set; reading it
        // back holds it at 100% or under, so an imported boost does not arrive at full blast.
        act("sound.music.eqOn", ConfigType.BOOL),
        act("sound.music.bands", ConfigType.STRING),
        act("sound.music.bass", ConfigType.INT),
        act("sound.music.volume", ConfigType.INT),
        act("sound.music.space", ConfigType.STRING),
        act("sound.music.filter", ConfigType.STRING),
        act("sound.video.eqOn", ConfigType.BOOL),
        act("sound.video.bands", ConfigType.STRING),
        act("sound.video.bass", ConfigType.INT),
        act("sound.video.volume", ConfigType.INT),
        act("sound.video.space", ConfigType.STRING),
        act("sound.video.filter", ConfigType.STRING),
        // The one sound both shared before the split: read from older files, never written.
        act("sound.eqOn", ConfigType.BOOL, inFile = false, legacy = true),
        act("sound.bands", ConfigType.STRING, inFile = false, legacy = true),
        act("sound.bass", ConfigType.INT, inFile = false, legacy = true),
        act("sound.volume", ConfigType.INT, inFile = false, legacy = true),
        act("sound.space", ConfigType.STRING, inFile = false, legacy = true),
        act("sound.filter", ConfigType.STRING, inFile = false, legacy = true),
        act("play.resume", ConfigType.BOOL),
        act("play.face", ConfigType.STRING),
        act("play.pitch", ConfigType.STRING),
        act("play.deviceTier", ConfigType.STRING, PLAYER_TIERS),
        act("play.discGlow", ConfigType.BOOL),
        act("play.glowLevel", ConfigType.STRING),
        act("play.glowStrength", ConfigType.FLOAT),
        act("play.glowSpill", ConfigType.BOOL),
        act("play.stripLook", ConfigType.STRING),
        act("play.vibrancy", ConfigType.FLOAT),
        act("play.discTurnMs", ConfigType.FLOAT),
        act("play.scratch", ConfigType.BOOL),
        act("play.pulse", ConfigType.BOOL),
        act("play.pulseSense", ConfigType.FLOAT),
        act("play.pulseDepth", ConfigType.FLOAT),
        act("play.waveGap", ConfigType.FLOAT),
        act("play.allMusicFolders", ConfigType.STRING_SET),
        act("play.allMusicMinMs", ConfigType.LONG),
        act("play.allMusicMaxMs", ConfigType.LONG),
        act("allmusic.sort", ConfigType.STRING),
        act("jobs.keepDays", ConfigType.INT),
        act("jobs.notices", ConfigType.JSON),

        // ── openers ──
        opener("handlers.v1", ConfigType.JSON),
        opener("handlers.external.v1", ConfigType.JSON),
        opener("openers.customExtensions", ConfigType.STRING_SET),

        // ── lists with files of their own ──
        // In the export, and not in filet.json: bookmarks.json is theirs.
        ConfigKey("bookmarks", ConfigType.JSON, SettingsTransfer.Section.BOOKMARKS, inFile = false),

        // ── what this phone shares ──
        sharing("dav.port", ConfigType.INT),
        sharing("nearby.uploads", ConfigType.BOOL),
        sharing("nearby.idle", ConfigType.LONG),
        sharing("nearby.grant.lifetime", ConfigType.LONG),
        sharing("nearby.grant.idle", ConfigType.LONG),
        // The share lists carry each share's access code. An export is a file somebody chose
        // to write; filet.json sits in a folder any app with storage access can read.
        sharing("dav.shares", ConfigType.STRING, inFile = false),
        sharing("nearby.shares", ConfigType.STRING, inFile = false),
        // Whether another Filet's push pops up: on, off, or off until a time.
        sharing("nearby.popups", ConfigType.STRING),
        // Share › Incoming files: ready with Filet closed, and how a send asks.
        sharing("nearby.incoming.whileClosed", ConfigType.BOOL),
        sharing("nearby.incoming.ask", ConfigType.STRING),
        sharing("nearby.incoming.overApps", ConfigType.BOOL),
        sharing("nearby.incoming.muted", ConfigType.BOOL),
        sharing("nearby.incoming.view", ConfigType.STRING),
        sharing("nearby.incoming.bootStart", ConfigType.BOOL),
        sharing("portal.hosts", ConfigType.STRING),
        sharing("portal.hosts.off", ConfigType.STRING),
        sharing("portal.hosts.in", ConfigType.STRING),
        sharing("portal.scatter", ConfigType.STRING),
    )

    /**
     * Keys in the main store that are deliberately in neither the file nor any export, and why.
     *
     * [SettingsTransfer.NEVER] is the part of this the export screen documents; the rest is
     * state this install keeps about itself.
     */
    val EXCLUDED: Map<String, String> = SettingsTransfer.NEVER + mapOf(
        "folderVisits" to "which folders were worked in on this phone",
        "drives.known" to "the SD cards and USB drives this phone has seen; another phone has seen others",
        "home.hint.shown" to "first-run help this phone has already seen",
        "store_migrated" to "a one-time move of this install's folders",
        "settings.hintsSeen" to "first-run help this phone has already seen",
        "home.editCoach" to "first-run help this phone has already seen",
        "read.wrongWay" to "which lines about a wrong page turn this phone has already shown",
        "play.videoEngine" to "a name for Settings search only; the choice itself is kept in VideoEngines' own store",
        "cache.remindDismissedAt" to "a reminder dismissed at this phone's cache size",
        "hive.places" to "which lists the files of this phone's saved devices are shown in; another phone has others saved",
        "bin.tops" to "the drives this phone's bins are on; another phone has other drives",
        "play.pulseLead" to "retired: the lateness is measured now, see BeatLatency",
        "play.screenAwake" to "retired: the players keep the screen on while they play, see ScreenAwake",
        "portal.keep" to "retired: there is no time to choose, each upload asks its host for the longest it keeps (PortalHost.keeps)",
        "view.screenAwake" to "retired: every viewer keeps the screen on while it is open, see ScreenAwake",
        "drag.behaviour" to "retired: dragging between panes always asks",
        "nearby.incoming.oneFile" to "retired: one file always asks with the file card",
        "nearby.incoming.ready" to "retired: superseded by nearby.incoming.whileClosed, on by default",
        "dav.root" to "superseded by dav.shares, which folds it in on upgrade",
        "nearby.fixedPin" to "this phone's pairing pin",
        "nearby.lockCode" to "this phone's lock code for locked shared files",
        "nearby.fast" to "the keys this phone's fast shares handed out",
        "nearby.blocked" to "phones this phone turns pushes away from, by their install id",
        "nearby.alwaysAccept" to "paired phones this phone takes pushes from without asking",
        "portal.sends.v1" to "every Portal link sent, keys included, which must not leave the phone",
        "portal.hosts.last" to "how each Portal host did on its last send: state the page draws, not a setting",
        "signing.defaultAlias" to "names a key in this phone's keystore, which never leaves it",
        "playlists.v1" to "kept in playlists.json, a file of its own",
        "stage.decoderLimit" to "how many videos this phone's decoders play at once, read from it",
        "shortcuts.reports.v1" to "whether this phone's launcher reports what is on its home screen",
        "shortcuts.folds.v1" to "which lists on this phone's Shortcuts tab are folded",
        "folder.styles.phone" to "marks which install made the file ids kept with chosen folder icons",
        "nearby.boot.seen" to "the last restart of this phone that Filet saw, see BootMark",
        "elevated.on" to "whether Elevated access was turned on on this phone; another phone starts its own",
        "elevated.source" to "how Elevated access was last started on this phone",
        "elevated.boot" to "the restart Elevated access last ran in, for Stopped at restart",
        "elevated.paired" to "whether this phone's Wireless debugging knows Filet's key, which never leaves it",
        "elevated.port" to "where this phone's Elevated access service answers, from its last start",
        "elevated.token" to "the secret this phone's Elevated access service gave Filet; it never leaves the phone",
        "elevated.selfWifi" to "whether Filet paired itself with this phone's hidden Wi-Fi adb; true only on this phone",
        "elevated.pc" to "whether Filet Desktop was said to be on a PC, for Set up's first step",
        "promo.since" to "when this install first used the card for the maker's other apps; the three days start there",
        "promo.next" to "the earliest time the card for the maker's other apps may come again on this phone",
        "promo.never" to "whether Don't show again was chosen on the card for the maker's other apps",
        "promo.peekSeen" to "whether Peek's See button was tapped on this phone, since a phone can't tell if a PC has it",
        "elevated.keepWirelessDebugging" to "whether switching Wireless debugging off stops this phone's Elevated access service, as measured on it",
        "elevated.wifiSeen" to "which Wi-Fis this phone's Elevated access has started on, as hashed marks, so a new one never brings up Android's question by itself",
        "nearby.boot.first" to "the restart Filet first ran in, see BootMark",
        "nearby.boot.asked" to "the restart in which the maker's auto-start page was opened, see BootMark",
        "nearby.inbox.held" to "the boot and time the listening service holds the inbox open, see InboxMark",
        "nearby.inbox.stopped" to "when the listening was last found stopped in the background, see InboxMark",
        "nearby.inbox.lived" to "when the listening was last found to outlive Filet being away, see InboxMark",
        "nearby.inbox.asked" to "when the maker's app-launch page was last opened for it, see InboxMark",
        "nearby.inbox.left" to "when Filet last left the screen, see InboxMark",
    )

    // look it up, don't loop like an idiot
    private val byKey: Map<String, ConfigKey> = ALL.associateBy { it.key }

    fun of(key: String): ConfigKey? = byKey[key]

    /** What `filet.json` carries, in file order. */
    val FILE: List<ConfigKey> = ALL.filter { it.inFile }

    /** The keys of one export section, in registry order. */
    fun keysOf(section: SettingsTransfer.Section): List<String> =
        ALL.filter { it.section == section }.map { it.key }
}
