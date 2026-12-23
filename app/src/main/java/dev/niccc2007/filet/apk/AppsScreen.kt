package dev.niccc2007.filet.apk

import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.PaneInsets
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.ui.downCue

/**
 * Installed apps, and getting their APK back out.
 *
 * ## Why this is a tool rather than a curiosity
 *
 * The APK of an installed app is on the device and world-readable; what is missing is a way to
 * reach it. Backing up an app before an update breaks it, keeping a copy of something that has
 * left the store, moving an app to a phone with no network - all of them need the file, and
 * none of them need root.
 *
 * ## What it refuses to pretend
 *
 * An app made of several APKs is saved as one bundle, never as its base alone: the base lacks the
 * density and processor pieces that live in the splits, so on its own it looks like a complete
 * package and fails at install time, later, elsewhere, and with nothing pointing back here. The row
 * says how many parts before it is tapped, rather than after.
 */
@Composable
fun AppsScreen(vm: BrowserViewModel, pane: dev.niccc2007.filet.browser.PaneController) {
    val colors = Filet.colors
    val context = LocalContext.current
    // The list as last read, on the first frame: from memory when this process has read it,
    // else from the copy on disk. Then it is checked against the package manager, which is
    // quick now (see InstalledApps.list), and any change replaces it in place.
    var apps by remember { mutableStateOf(InstalledApps.inMemory()) }
    var showSystem by dev.niccc2007.filet.browser.rememberKept("apps.system", false, save = { it.toString() }, load = { it.toBooleanStrictOrNull() })

    // Keyed on the revision the refresh bumps, so pulling to refresh re-reads the list rather
    // than redrawing the same one.
    val revision = vm.state.collectAsState().value.revision
    LaunchedEffect(revision) {
        if (apps == null) InstalledApps.saved(context)?.let { if (apps == null) apps = it }
        apps = vm.installedApps()
    }

    // The query lives on the pane state and each special screen narrows its own rows from it -
    // see PaneController. A list that can run to four hundred entries is where that matters
    // most, and a search box that did nothing here would be a dead switch.
    val query by pane.state.collectAsState()
    val needle = query.search.query.trim()
    val shown = apps
        ?.filter { showSystem || !it.system }
        ?.filter {
            needle.isEmpty() ||
                it.label.contains(needle, ignoreCase = true) ||
                it.packageName.contains(needle, ignoreCase = true)
        }
        .orEmpty()

    // Picked by a tap on the icon, as a folder's rows are, and acted on from the same bar.
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    androidx.activity.compose.BackHandler(picked.isNotEmpty()) { picked = emptySet() }
    val chosen = apps.orEmpty().filter { it.packageName in picked }
    fun toggle(app: InstalledApp) { picked = if (app.packageName in picked) picked - app.packageName else picked + app.packageName }

    // A held app's menu (mock P6). Clear data asks, clears and answers in the app work dialogue.
    var held by remember { mutableStateOf<Pair<InstalledApp, androidx.compose.ui.geometry.Offset>?>(null) }
    held?.let { (app, at) ->
        AppHoldMenu(vm, app, at, onClearData = { vm.appJobs.clearData(app.packageName, app.label) }) { held = null }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Installed apps",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    when {
                        apps == null -> "reading…"
                        // 300 apps and you use four
                        needle.isNotEmpty() -> "${shown.size} matching · saved to ${InstalledApps.FOLDER}"
                        else -> "${shown.size} shown · saved to ${InstalledApps.FOLDER}"
                    },
                    fontSize = 10.5.sp,
                    color = colors.fg3,
                )
            }
            // The answer to "where did it go", one tap from the thing that put it there.
            Pill("Open folder", FiletIcons.FolderOpen) { vm.openExtractedApksFolder() }
            Spacer(Modifier.width(6.dp))
            Pill(
                if (showSystem) "Hide system" else "System",
                FiletIcons.Cog,
                on = showSystem,
            ) { showSystem = !showSystem }
        }

        when {
            apps == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            }

            shown.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Text(
                    if (needle.isNotEmpty()) "Nothing matches \"$needle\"."
                    else "No apps are visible to Filet.",
                    fontSize = 13.sp,
                    color = colors.fg2,
                )
            }

            else -> {
                val cued = dev.niccc2007.filet.browser.rememberKeptListState(if (showSystem) "apps:system" else "apps")
                LazyColumn(
                Modifier.fillMaxSize().downCue(cued),
                state = cued,
                contentPadding = PaddingValues(bottom = PaneInsets.bottom(false).dp + if (chosen.isEmpty()) 0.dp else BAR_ROOM),
            ) {
                items(shown, key = { it.packageName }) { app ->
                    AppRow(
                        app, context, picked = app.packageName in picked,
                        onPick = { toggle(app) },
                        onHold = { at -> held = app to at },
                    ) { if (picked.isEmpty()) vm.extractInstalled(app) else toggle(app) }
                }
            }
            }
        }
    }
    if (chosen.isNotEmpty()) {
        AppsBar(
            chosen, all = shown.all { it.packageName in picked },
            onAll = { picked = picked + shown.map { it.packageName } },
            onInvert = { picked = shown.map { it.packageName }.toSet() - picked },
            onClear = { picked = emptySet() },
            modifier = Modifier.align(Alignment.BottomCenter).padding(dev.niccc2007.filet.browser.PILL_GAP),
        ) {
            vm.extractInstalled(chosen)
            picked = emptySet()
        }
    }
    }
}

/** Room under the last row while [AppsBar] is up: its height and the gaps round it. */
private val BAR_ROOM = 104.dp

/** The folder's selection pill, for apps: the count and what they weigh, All, Invert, and Extract. */
@Composable
private fun AppsBar(
    chosen: List<InstalledApp>,
    all: Boolean,
    onAll: () -> Unit,
    onInvert: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier,
    onExtract: () -> Unit,
) {
    val colors = Filet.colors
    val shape = dev.niccc2007.filet.browser.PillShape
    Column(
        modifier
            .widthIn(max = dev.niccc2007.filet.browser.PILL_MAX_WIDTH)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(colors.raised)
            .border(1.dp, colors.lineSoft, shape),
    ) {
        dev.niccc2007.filet.browser.SelectionStrip(humanSize(chosen.sumOf { it.sizeBytes }), canAll = !all, onAll = onAll, onInvert = onInvert)
        Row(Modifier.padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                chosen.size.toString(), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.accent, maxLines = 1, softWrap = false,
                modifier = Modifier.padding(start = 10.dp).semantics { contentDescription = "${chosen.size} selected" },
            )
            dev.niccc2007.filet.browser.BarGlyph(FiletIcons.Close, "Clear selection", onClear)
            dev.niccc2007.filet.browser.FootDivider()
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                dev.niccc2007.filet.browser.FootButton(FiletIcons.Apk, "Extract", onClick = onExtract)
            }
        }
    }
}

@Composable
private fun Pill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    on: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = Filet.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) colors.accent.copy(alpha = 0.18f) else colors.high)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (on) colors.accent else colors.fg2, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.sp, color = if (on) colors.accent else colors.fg2)
    }
}

@Composable
private fun AppRow(
    app: InstalledApp,
    context: android.content.Context,
    picked: Boolean,
    onPick: () -> Unit,
    onHold: (androidx.compose.ui.geometry.Offset) -> Unit,
    onExtract: () -> Unit,
) {
    val colors = Filet.colors
    // Loaded per row and only once: the icon is the fastest way to find an app in a list of
    // four hundred, and a list of identical glyphs is a list you have to read word by word.
    // Seeded from the cache so an already-decoded icon is there on the first frame, then
    // loaded off the main thread if it is not. The previous version decoded inside
    // `remember`, which runs during composition - so every row scrolling into view parsed an
    // APK's resource table before the frame could be drawn. See AppIcons.
    var icon by remember(app.packageName) { mutableStateOf(AppIcons.cached(app.packageName)) }
    LaunchedEffect(app.packageName) {
        if (icon == null) icon = AppIcons.of(context, app.packageName, 96)
    }

    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    Row(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { origin = it.positionInWindow() }
            .background(if (picked) colors.accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
            // A tap extracts, as it always has; a hold opens the app's menu; the icon picks it.
            .combinedClickable(
                onClick = onExtract,
                onLongClick = { onHold(origin + with(density) { androidx.compose.ui.geometry.Offset(48.dp.toPx(), 24.dp.toPx()) }) },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(if (picked) colors.accent else androidx.compose.ui.graphics.Color.Transparent)
                .clickable(onClick = onPick),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = icon
            if (picked) {
                Icon(FiletIcons.Check, "Selected", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(19.dp))
            } else if (bmp != null) {
                Image(bmp.asImageBitmap(), null, modifier = Modifier.size(32.dp))
            } else {
                Icon(FiletIcons.Apk, null, tint = colors.fg3, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            // Lit where the pane's search box matched, name or package.
            val query = dev.niccc2007.filet.ui.LocalPaneQuery.current
            dev.niccc2007.filet.browser.ListNameText(
                text = dev.niccc2007.filet.ui.highlighted(app.label, query, colors.accent),
                color = MaterialTheme.colorScheme.onSurface,
                startSp = 13f,
                lines = 1,
                isDir = true,
            )
            Spacer(Modifier.height(2.dp))
            dev.niccc2007.filet.browser.ListNameText(
                text = dev.niccc2007.filet.ui.highlighted(app.packageName, query, colors.accent),
                color = colors.fg3,
                startSp = 10f,
                lines = 1,
                isDir = true,
                fontFamily = FontFamily.Monospace,
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(humanSize(app.sizeBytes), fontSize = 11.sp, color = colors.fg2)
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (app.split) Tag("${app.parts} parts", colors.warn)
                if (app.system) Tag("system", colors.fg3)
                if (app.versionName.isNotBlank()) Tag(app.versionName, colors.fg3)
            }
        }
    }
}

@Composable
private fun Tag(text: String, ink: androidx.compose.ui.graphics.Color) {
    Text(
        text,
        fontSize = 9.sp,
        color = ink,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Filet.colors.sunken)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}
