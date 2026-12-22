package dev.niccc2007.filet.apk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.SectionLabel
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.ui.downCue
import dev.niccc2007.filet.ui.theme.seam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * The APK inspector.
 *
 * Reads first and offers work second, in that order: everything on this screen is a fact
 * about the file before any button is pressed. The buttons that rewrite the APK are grouped
 * and named for what they do to it.
 */
@Composable
fun ApkInspectorScreen(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    var info by remember(node.path) { mutableStateOf<ApkInfo?>(null) }
    var error by remember(node.path) { mutableStateOf<String?>(null) }
    // How many of its permissions are runtime grants, asked of PackageManager. What installing it
    // would do is ApkInstallPanel's, from the same source the installer itself consults.
    var dangerous by remember(node.path) { mutableStateOf<Int?>(null) }

    // The names as well as the count: one puts a number on the summary line, the other puts the
    // dangerous permissions at the top of the list and marks them. Same single query.
    var dangerousNames by remember(node.path) { mutableStateOf<Set<String>?>(null) }
    var icon by remember(node.path) { mutableStateOf<android.graphics.Bitmap?>(null) }

    // Decided once, as the screen opens: a Locker's file being installed isn't read (see apkScreenReads).
    val reads = remember(node.path) { vm.apkScreenReads(node) }
    val install = rememberApkInstall(vm, node, reads)

    // Back to this APK comes back to the same place in it: the scroll and the open sections.
    // Bug identified here: leaving for the manifest editor or a dex and coming back put the
    // inspector at its first row with every section shut. The list is drawn whole once the facts
    // arrive, so a position handed to its state at creation is honoured on the first layout.
    val place = remember(node.path) { InspectorPlace.of(node.path) }
    val listState = remember(node.path) {
        androidx.compose.foundation.lazy.LazyListState(place.index, place.offset)
    }
    val workState = remember(node.path) {
        androidx.compose.foundation.lazy.LazyListState(place.workIndex, place.workOffset)
    }
    androidx.compose.runtime.DisposableEffect(node.path) {
        onDispose {
            place.index = listState.firstVisibleItemIndex
            place.offset = listState.firstVisibleItemScrollOffset
            place.workIndex = workState.firstVisibleItemIndex
            place.workOffset = workState.firstVisibleItemScrollOffset
        }
    }
    if (BundleRoute.isBundle(node.name)) {
        MergeQuestion(vm, node) {
            // The Tools are the last row: of the list beside the facts on a wide screen, else of the
            // one list, which is laid out only once the facts are read.
            androidx.compose.runtime.snapshotFlow { maxOf(workState.layoutInfo.totalItemsCount, listState.layoutInfo.totalItemsCount - 1) }.first { it > 1 }
            val tools = if (workState.layoutInfo.totalItemsCount > 0) workState else listState
            tools.animateScrollToItem(tools.layoutInfo.totalItemsCount - 1)
        }
    }

    LaunchedEffect(node.path) {
        if (!reads) return@LaunchedEffect
        // The name, version and contents show as soon as they are read; who signed it follows.
        runCatching { vm.inspectApk(node) { first -> withContext(Dispatchers.Main) { info = first } } }
            .onSuccess { info = it }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else error = it.message ?: "Could not read this APK." }
    }
    LaunchedEffect(node.path) { if (reads) icon = runCatching { vm.apkIcon(node) }.getOrNull() }
    LaunchedEffect(info?.permissions) {
        val asked = info?.permissions ?: return@LaunchedEffect
        val risky = vm.dangerousPermissions(asked)
        dangerousNames = risky
        dangerous = risky.size
    }

    Column(Modifier.fillMaxSize()) {
        ViewerBar(
            title = info?.label ?: node.name,
            subtitle = info?.packageName ?: humanSize(node.size),
            onClose = { vm.closeHandler() },
        ) {
            ViewerAction(FiletIcons.Zip, "Browse inside") { vm.browseApk(node) }
            ViewerAction(FiletIcons.Share, "Share") { vm.share(node) }
            // It had none, so Open location, Details and Rename could not be reached from it.
            // Install stays the button in its panel.
            dev.niccc2007.filet.handlers.ViewerMore(vm, node, dev.niccc2007.filet.handlers.ViewerKind.APK, skip = setOf("share"))
        }

        val jobs by vm.appJobs.work.state.collectAsState()
        val installing = jobs.runs.values.any { it.inline && it.from == install.from }
        when {
            // A Locker's file being installed, or an install begun before the APK was read or that
            // can't be read: its question and steps are on screen from the start, never behind the
            // spinner. The facts join it once they are in.
            !reads || (installing && (info == null || error != null)) ->
                LazyColumn(Modifier.fillMaxSize().downCue(listState), state = listState) {
                    item(key = "install") {
                        ApkInstallPanel(vm, node, install, unsigned = false) { NameBlock(vm, node) }
                    }
                }
            error != null -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Text(error!!, fontSize = 13.sp, color = colors.fg2)
            }
            info == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            }
            else -> {
                val i = info!!
                androidx.compose.runtime.CompositionLocalProvider(LocalInspectorPlace provides place) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                // Sideways and on a tablet the facts and the work stand side by side. One column
                // there was a phone's page with the width wasted and the buttons a screen away.
                val sideBySide = maxWidth >= 600.dp
                val workWidth = if (maxWidth >= 800.dp) 400.dp else maxWidth / 2
                Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight().downCue(listState), state = listState) {
                    // `.insp .ih` - the identity block. The screen used to open with six
                    // sections of key-values and no summary, so the question everybody actually
                    // has (what happens if I install this) was somewhere below the fold, spelled
                    // as a subject DN and a hex digest for the reader to compare themselves.
                    // An install of it asks, runs and answers here.
                    item(key = "install") {
                        ApkInstallPanel(vm, node, install, unsigned = i.signerRead && i.signerSha256 == null) { IdentityBlock(i, icon) }
                    }

                    if (i.warnings.isNotEmpty()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.warn.copy(alpha = 0.14f))
                                    .padding(11.dp),
                            ) {
                                i.warnings.forEach { Text(it, fontSize = 11.5.sp, color = colors.warn) }
                            }
                        }
                    }

                    // `dl.kv` - four lines that each answer something, rather than fifteen that
                    // restate the file. The raw subject and digest stay, below, for the reader
                    // who wants them.
                    // `dl.kv` - one framed block of lines that each answer something, rather
                    // than three headed sections restating the file. Signature folded in: who
                    // signed it is a summary fact, and the digest nobody reads by eye is behind
                    // the fold with the rest of the detail.
                    item { SectionLabel("Summary") }
                    item {
                        FactBlock {
                            Fact(
                                "Permissions",
                                when {
                                    i.permissions.isEmpty() -> "none"
                                    dangerous == null -> "${i.permissions.size}"
                                    dangerous == 0 -> "${i.permissions.size} · none dangerous"
                                    else -> "${i.permissions.size} · $dangerous of them dangerous"
                                },
                            )
                            Fact(
                                "Size",
                                humanSize(i.sizeBytes) + " · ${i.dexEntries.size} dex · " +
                                    if (i.classCount >= 0) "${i.classCount} classes" else "classes not counted",
                            )
                            Fact(
                                "Signed by",
                                if (!i.signerRead) "reading…" else i.signerSubject?.let { subject ->
                                    // The common name alone. A full X.500 subject is six fields
                                    // of which one is read, and printing all six is how this line
                                    // became three wrapped rows.
                                    Regex("CN=([^,]+)").find(subject)?.groupValues?.get(1)?.trim()
                                        ?: subject
                                } ?: "nothing — this APK will not install as-is",
                            )
                            if (i.debuggable) Fact("Debuggable", "yes — not a release build")
                        }
                    }

                    i.bundle?.let { b ->
                        item(key = "pieces") {
                            val used = b.used.size
                            Fold(title = "Pieces", detail = "${apks(b.pieces.size)} · $used for this phone", startOpen = true) {
                                b.pieces.forEach { PieceRow(it) }
                            }
                        }
                        if (b.gameData.isNotEmpty()) {
                            item(key = "gamedata") {
                                Fold(title = "Game data", detail = humanSize(b.gameData.sumOf { it.size.coerceAtLeast(0) }) + " · goes to Android/obb") {
                                    b.gameData.forEach { Fact(humanSize(it.size), it.entry.substringAfterLast('/')) }
                                }
                            }
                        }
                    }

                    // Everything below is a LIST, and a list is what made this screen unusable on
                    // a real app: sixty permission chips and a dex row each, all open, before the
                    // actions. Folded shut, with the count on the header so the fold still answers
                    // the question without being opened.
                    if (i.permissions.isNotEmpty()) {
                        item {
                            Fold(
                                title = "Permissions",
                                detail = when {
                                    dangerous == null -> "${i.permissions.size}"
                                    dangerous == 0 -> "${i.permissions.size} · none dangerous"
                                    else -> "${i.permissions.size} · $dangerous dangerous"
                                },
                                tone = if ((dangerous ?: 0) > 0) FoldTone.WARN else FoldTone.PLAIN,
                            ) {
                                // Dangerous first. In declaration order the reader is asked to
                                // know which of sixty names matter, which is the question they
                                // opened the inspector to have answered.
                                val risky = dangerousNames.orEmpty()
                                val ordered = i.permissions.sortedByDescending { it in risky }
                                ordered.forEach { p ->
                                    PermissionRow(p, dangerous = p in risky)
                                }
                            }
                        }
                    }

                    item {
                        Fold(
                            title = "Contents",
                            detail = buildList {
                                add("${i.dexEntries.size} dex")
                                if (i.nativeAbis.isNotEmpty()) add(i.nativeAbis.joinToString(", "))
                            }.joinToString(" · "),
                        ) {
                            if (i.nativeAbis.isNotEmpty()) {
                                Fact("Native", i.nativeAbis.joinToString(", "))
                            }
                            i.dexEntries.forEach { dex ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { vm.browseDex(node, dex) }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        FiletIcons.Dex, null, tint = colors.accent,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        dex,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text("open as smali", fontSize = 10.sp, color = colors.fg3)
                                }
                            }
                        }
                    }

                    if (i.signerSubject != null) {
                        item {
                            Fold(title = "Signature", detail = "certificate") {
                                Fact("Subject", i.signerSubject)
                                Fact("SHA-256", i.signerSha256 ?: "")
                            }
                        }
                    }

                    if (!sideBySide) {
                        item { SectionLabel("Tools") }
                        item { ApkWorkSection(vm, node) }
                    }
                }
                if (sideBySide) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(colors.seam))
                    LazyColumn(Modifier.width(workWidth).fillMaxHeight().downCue(workState), state = workState) {
                        item { SectionLabel("Tools") }
                        item { ApkWorkSection(vm, node) }
                    }
                }
                }
                }
                }
            }
        }
    }
}

/**
 * `.insp .ih` - a 44dp rounded icon tile, the label, and the package in a mono line under it,
 * with a wrapping chip row for the facts that are one word each.
 *
 * Chips rather than rows because minSdk, targetSdk and an ABI list are three short facts that
 * cost three full-width rows apiece in a key-value list and read as a wall.
 */
@Composable
private fun IdentityBlock(i: ApkInfo, icon: android.graphics.Bitmap?) {
    val colors = Filet.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppTile(icon)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    i.label,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    i.packageName + " · " + i.versionName + " (" + i.versionCode + ")",
                    fontSize = 10.5.sp,
                    color = colors.fg3,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            i.bundle?.let { Chip("." + it.type, tone = ChipTone.ACCENT) }
            Chip("minSdk ${i.minSdk}")
            Chip("targetSdk ${i.targetSdk}")
            i.compileSdk?.let { Chip("compileSdk $it") }
            i.nativeAbis.forEach { Chip(it) }
            if (i.debuggable) Chip("debuggable", tone = ChipTone.WARN)
        }
    }
}

/** The app's icon at 44 dp, or a glyph on the tinted tile. */
@Composable
private fun AppTile(icon: android.graphics.Bitmap?) {
    val colors = Filet.colors
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(11.dp))
            // The tinted tile is the ground the glyph needs and the wrong ground for a
            // real icon, which brings its own. It is drawn only when there is no icon.
            .background(if (icon == null) colors.accent.copy(alpha = 0.18f) else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            androidx.compose.foundation.Image(
                bitmap = icon.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(40.dp),
            )
        } else {
            Icon(FiletIcons.Apk, null, tint = colors.accent, modifier = Modifier.size(23.dp))
        }
    }
}

/** Who it is when the file isn't read: its own name and size, or the app's once the install has read it. */
@Composable
private fun NameBlock(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    val all by vm.appJobs.work.state.collectAsState()
    val app = all.runs.values.lastOrNull { it.from == node.path.toString() }?.app
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        AppTile(app?.icon)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            dev.niccc2007.filet.browser.ListNameText(node.name, MaterialTheme.colorScheme.onSurface, startSp = 14f, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(3.dp))
            Text(humanSize(node.size), fontSize = 10.5.sp, color = colors.fg3, fontFamily = FontFamily.Monospace)
        }
    }
}

private enum class ChipTone { PLAIN, OK, WARN, ACCENT }

/** `.chips span` */
@Composable
private fun Chip(text: String, tone: ChipTone = ChipTone.PLAIN) {
    val colors = Filet.colors
    val ink = when (tone) {
        ChipTone.PLAIN -> colors.fg3
        ChipTone.OK -> colors.good
        ChipTone.WARN -> colors.warn
        ChipTone.ACCENT -> colors.accent
    }
    Text(
        text,
        fontSize = 9.5.sp,
        color = ink,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.sunken)
            .border(
                1.dp,
                if (tone == ChipTone.PLAIN) colors.lineSoft else ink.copy(alpha = 0.4f),
                RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/** How a fold's header reads: plain, or carrying something worth noticing. */
internal enum class FoldTone { PLAIN, WARN }

/**
 * A section that is shut until it is asked for.
 *
 * The specific answer to this screen being unusable on a real app. An APK with sixty permissions
 * and four dexes rendered every one of them, open, above the actions - so a screen whose job is to
 * say what installing this file would do answered with four pages of inventory instead, and put
 * the buttons past the end of it.
 *
 * The count lives on the HEADER, so a shut fold still answers the question. Opening it is for the
 * reader who wants the names, which is the rarer case and is now the one that costs a tap rather
 * than the one that costs everybody else four pages.
 *
 * The screen's job is to say what installing this file would do. An inventory is not that answer,
 * and putting four pages of one above the actions buried the answer along with them.
 */
@Composable
internal fun Fold(
    title: String,
    detail: String,
    tone: FoldTone = FoldTone.PLAIN,
    /** What the fold is for, behind a circle after its name. */
    info: String? = null,
    /** Open until it is shut: the tools, which are what the screen is opened for. */
    startOpen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Filet.colors
    val place = LocalInspectorPlace.current
    var open by remember(title) {
        mutableStateOf(if (startOpen) place?.shut?.contains(title) != true else place?.open?.contains(title) == true)
    }
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, if (tone == FoldTone.WARN) colors.warn.copy(alpha = 0.45f) else colors.lineSoft, shape),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable {
                open = !open
                if (startOpen) place?.shut?.let { if (open) it -= title else it += title }
                else place?.open?.let { if (open) it += title else it -= title }
            }.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (info != null) {
                Spacer(Modifier.width(2.dp))
                dev.niccc2007.filet.ui.tabs.InfoDot(info)
            }
            Spacer(Modifier.width(9.dp))
            Text(
                detail,
                fontSize = 10.5.sp,
                color = if (tone == FoldTone.WARN) colors.warn else colors.fg3,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (open) FiletIcons.Up else FiletIcons.Sort,
                if (open) "Collapse" else "Expand",
                tint = colors.fg3,
                modifier = Modifier.size(14.dp),
            )
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), content = content)
        }
    }
}

/**
 * The summary, as one framed block.
 *
 * Loose rows under a heading read as the start of a list that keeps going - which on this screen
 * it used to. A frame says where the summary ends.
 */
@Composable
private fun FactBlock(content: @Composable ColumnScope.() -> Unit) {
    val colors = Filet.colors
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, colors.lineSoft, shape)
            .padding(vertical = 5.dp),
        content = content,
    )
}

/**
 * One permission, with the part that matters said rather than implied.
 *
 * The prefix is stripped because `android.permission.` is on every line and carries nothing, and
 * the dangerous ones are marked because a reader cannot be expected to know which of sixty names
 * Android treats as dangerous - that is what the inspector is for.
 */
@Composable
private fun PermissionRow(permission: String, dangerous: Boolean) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(if (dangerous) colors.warn else colors.lineSoft),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            permission.removePrefix("android.permission."),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = if (dangerous) MaterialTheme.colorScheme.onSurface else colors.fg2,
            modifier = Modifier.weight(1f),
        )
        if (dangerous) Text("dangerous", fontSize = 9.5.sp, color = colors.warn)
    }
}

private fun apks(n: Int) = if (n == 1) "1 APK" else "$n APKs"

/** One APK of a bundle: what it is, its file, its size, and whether this phone installs it. */
@Composable
private fun PieceRow(p: AppBundle.Piece) {
    val colors = Filet.colors
    val mark = if (p.used) colors.accent else colors.fg3
    val shape = RoundedCornerShape(6.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(SplitPackage.title(p), fontSize = 12.sp, color = if (p.used) MaterialTheme.colorScheme.onSurface else colors.fg3)
            Text(p.fileName, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.fg3)
        }
        Text(humanSize(p.size), fontSize = 10.5.sp, color = colors.fg3)
        Text(
            if (p.used) "this phone" else "not used",
            fontSize = 9.5.sp,
            color = mark,
            modifier = Modifier
                .border(1.dp, if (p.used) colors.accent.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline, shape)
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    val colors = Filet.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Text(label, fontSize = 11.5.sp, color = colors.fg3, modifier = Modifier.width(92.dp))
        Text(
            value, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Where the inspector was left, per APK: the first row on screen and which sections were open.
 *
 * Kept for the session rather than saved: it answers "I went to the manifest and came back",
 * which happens inside one sitting. The sixteen most recent APKs, so it cannot grow.
 */
private object InspectorPlace {
    class Place(
        var index: Int = 0,
        var offset: Int = 0,
        var workIndex: Int = 0,
        var workOffset: Int = 0,
        val open: MutableSet<String> = HashSet(),
        /** Folds that start open and were shut. */
        val shut: MutableSet<String> = HashSet(),
    )

    private val byApk = object : LinkedHashMap<String, Place>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Place>?) = size > 16
    }

    fun of(path: dev.niccc2007.filet.vfs.VPath): Place = byApk.getOrPut(path.toString()) { Place() }
}

/** The place the sections of the inspector on screen read their open state from. */
private val LocalInspectorPlace = androidx.compose.runtime.staticCompositionLocalOf<InspectorPlace.Place?> { null }
