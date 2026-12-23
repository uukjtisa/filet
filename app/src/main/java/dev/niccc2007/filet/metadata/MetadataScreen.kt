package dev.niccc2007.filet.metadata

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import dev.niccc2007.filet.handlers.rememberLeaveGuard
import dev.niccc2007.filet.browser.BrowserViewModel
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.handlers.ViewerAction
import dev.niccc2007.filet.handlers.ViewerBar
import dev.niccc2007.filet.ui.dialogs.DlgTick
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgOption
import dev.niccc2007.filet.ui.dialogs.DlgPick
import dev.niccc2007.filet.music.MusicFill
import dev.niccc2007.filet.music.OnlineTags
import dev.niccc2007.filet.music.Relabel
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import dev.niccc2007.filet.ui.theme.Filet
import dev.niccc2007.filet.vfs.VNode
import dev.niccc2007.filet.ui.downCue

/**
 * Read and write a file's own metadata.
 *
 * ## What this is, and why it took a round to appear
 *
 * The engine - `MetadataStore`, `MetadataSupport` - has been built and tested for several rounds
 * with nothing reaching it, which `REDESIGN-SPEC.md` has listed as outstanding the whole time.
 * This is the surface, built to the mock rather than designed again: the support banner, the
 * standard fields, the arbitrary ones, the backup tick and the collapsible format matrix are all
 * the mock's, in its order.
 *
 * ## The cover art block, which took a second round to earn
 *
 * The mock draws **cover art** with Replace, Extract and Remove, and the first version of this
 * screen left it out: the store wrote string values and had no binary path at all, so three
 * buttons would have been drawn, enabled, and dead. That was the right call then and the wrong
 * state to leave it in - the block is the part somebody actually opens a metadata editor for.
 *
 * The engine now carries pictures in five containers, so the block is here. Extract and Remove
 * appear only when there is something to extract or remove, which is the same R1 rule that kept
 * the whole block out before.
 *
 * ## Look up online
 *
 * A song's tags can be filled from MusicBrainz, Deezer or iTunes ([OnlineTags]), by the same match
 * code Clean up music library uses ([MusicFill.forWriter]). What a lookup finds is put in the
 * fields as unsaved edits, each one it changed marked, and nothing is written until Save. "Not this
 * one" lists the other releases found. A missing or thumbnail cover is replaced with the release's;
 * a full-size one is kept unless "Use its cover" is tapped. Only the title and artist are sent.
 */
@Composable
fun MetadataScreen(vm: BrowserViewModel, node: VNode) {
    val colors = Filet.colors
    // From the name until the file has been read, then from its bytes. A song named .mp3 that is
    // really MP4 audio is written as MP4, with MP4's fields - see MetadataStore.kindOf.
    val byName = remember(node.path) { MetadataSupport.writerFor(node.extension) }
    val readableByName = remember(node.path) { MetadataSupport.forExtension(node.extension).firstOrNull() }
    var kind by remember(node.path) { mutableStateOf<MetadataStore.Kind?>(null) }
    val format = kind.let { if (it != null) it.format else byName }
    val readable = kind?.misnamed ?: readableByName

    var loading by remember(node.path) { mutableStateOf(true) }
    var backup by remember(node.path) { mutableStateOf(true) }
    var matrixOpen by remember(node.path) { mutableStateOf(false) }
    var band by remember(node.path) { mutableStateOf(MetadataSupport.Tier.FULL) }
    var busy by remember(node.path) { mutableStateOf(false) }

    // Edits are held until Save, like every other writer in the app: writing metadata rewrites
    // the file, and a field that commits as you type would rewrite it per keystroke.
    val fields = remember(node.path) { mutableStateListOf<Pair<String, String>>() }
    var dirty by remember(node.path) { mutableStateOf(false) }
    // What the file said when it was opened, so Save can send only what actually changed. The
    // store rewrites the whole container once per field, so saving eight untouched fields
    // rewrites the file eight times to no purpose.
    val asOpened = remember(node.path) { mutableStateListOf<Pair<String, String>>() }

    var cover by remember(node.path) { mutableStateOf<Cover?>(null) }
    var coverPass by remember(node.path) { mutableStateOf(0) }
    // A picture replaced or removed, held until Save like the fields: null for no change, a
    // change of null for a removal. Shown in place of the file's own until then.
    var coverEdit by remember(node.path) { mutableStateOf<CoverEdit?>(null) }

    LaunchedEffect(node.path, coverPass) {
        // cover art or grey square
        cover = runCatching { vm.readCover(node) }.getOrNull()
    }

    // Look up online: what was found, which release is in the fields, and which fields it filled.
    val scope = rememberCoroutineScope()
    val online = remember { OnlineTags() }
    var looked by remember(node.path) { mutableStateOf<Looked?>(null) }
    var asking by remember(node.path) { mutableStateOf(false) }
    var lookNote by remember(node.path) { mutableStateOf<String?>(null) }
    var filled by remember(node.path) { mutableStateOf(emptySet<String>()) }
    var coverFound by remember(node.path) { mutableStateOf(false) }
    var coverOffer by remember(node.path) { mutableStateOf<Cover?>(null) }
    var othersOpen by remember(node.path) { mutableStateOf(false) }

    LaunchedEffect(node.path) {
        val found = runCatching { vm.metadataKind(node) }.getOrNull()
        kind = found
        fields.clear()
        fields.addAll(runCatching { vm.readMetadata(node) }.getOrDefault(emptyList()))
        asOpened.clear()
        asOpened.addAll(fields)
        // Every field the format declares, shown whether or not the file carries it yet - an
        // empty Title is a thing to fill in, and a writer that only lists what is already there
        // can never add anything.
        (if (found != null) found.format else byName)?.fields?.forEach { key ->
            if (fields.none { it.first.equals(key, ignoreCase = true) }) fields.add(key to "")
        }
        loading = false
    }

    fun save(then: () -> Unit = {}) {
        busy = true
        val changed = fields.filter { (key, value) ->
            asOpened.none { it.first.equals(key, ignoreCase = true) && it.second == value }
        }
        val picture = coverEdit
        vm.writeMetadata(node, changed, backup, coverChanged = picture != null, cover = picture?.cover) {
            busy = false
            dirty = false
            asOpened.clear()
            asOpened.addAll(fields)
            if (picture != null) {
                coverEdit = null
                coverPass++
            }
            then()
        }
    }

    fun setField(key: String, value: String) {
        val i = fields.indexOfFirst { it.first.equals(key, ignoreCase = true) }
        if (i >= 0) fields[i] = fields[i].first to value else fields.add(key to value)
    }

    // A release into the fields: what an earlier pick filled goes back to what the file said first,
    // so a field the new release leaves alone does not keep the old release's value.
    fun use(l: Looked, at: Int) {
        val keys = format?.fields ?: return
        for (k in filled) setField(k, asOpened.firstOrNull { it.first.equals(k, ignoreCase = true) }?.second.orEmpty())
        if (coverFound) coverEdit = null
        coverFound = false
        coverOffer = null
        val m = l.matches[at]
        val values = MusicFill.forWriter(fields.toList(), keys, m, l.version, l.fromTitle)
        for ((k, v) in values) setField(k, v)
        filled = values.keys
        looked = l.copy(at = at)
        dirty = coverEdit != null || fields.any { (k, v) -> asOpened.firstOrNull { it.first.equals(k, ignoreCase = true) }?.second.orEmpty() != v }
        val ref = m.coverRef.takeIf { it.isNotBlank() && format?.binary == true } ?: return
        scope.launch {
            // download it, look at it, reject it
            val bytes = runCatching { online.cover(ref) }.getOrNull() ?: return@launch
            if (looked?.at != at || looked?.matches !== l.matches) return@launch
            val got = Cover.of(bytes)
            val own = cover
            val thumb = own?.bytes?.let(Relabel::imageSize)?.let { (w, h) -> Relabel.thumbnail(w, h) } ?: false
            if (own == null || thumb) {
                coverEdit = CoverEdit(got)
                coverFound = true
                dirty = true
            } else {
                coverOffer = got
            }
        }
    }

    fun lookUp() {
        val title = fields.firstOrNull { it.first.equals("Title", ignoreCase = true) }?.second?.takeIf { it.isNotBlank() }
            ?: node.name.substringBeforeLast('.')
        val artist = fields.firstOrNull { it.first.equals("Artist", ignoreCase = true) }?.second?.takeIf { it.isNotBlank() }
        val ask = MusicFill.ask(dev.niccc2007.filet.music.Song(node.path, title = title, artist = artist)) { false }
        if (ask == null) {
            lookNote = "An artist is needed to ask with: fill in Artist, or name the file \"Artist - Title\"."
            return
        }
        asking = true
        lookNote = null
        scope.launch {
            try {
                for ((lookup, fromTitle) in ask.lookups) {
                    val all = runCatching { online.all(lookup) }.getOrDefault(emptyList())
                    if (all.isEmpty()) continue
                    use(Looked(all, 0, ask.version, fromTitle), 0)
                    return@launch
                }
                lookNote = "No source knows this song by that title and artist."
            } finally {
                asking = false
            }
        }
    }

    // Leaving with edits not written asks, by the top bar's close and by Back alike.
    val leave = rememberLeaveGuard(
        dirty = dirty && !busy,
        name = node.name,
        leave = vm::closeHandler,
        save = if (format != null) { after -> save(after) } else null,
        saveLabel = "Apply",
    )

    Column(Modifier.fillMaxSize()) {
        ViewerBar(
            title = node.name,
            subtitle = (format ?: readable)?.name?.let { "$it container" } ?: "unknown format",
            onClose = leave,
        ) {
            ViewerAction(FiletIcons.Check, "Save", enabled = dirty && !busy && format != null) { save() }
            // An editor: no Delete, since the tags being written are in that file.
            dev.niccc2007.filet.handlers.ViewerMore(vm, node, dev.niccc2007.filet.handlers.ViewerKind.METADATA, unsaved = dirty)
        }


        if (loading) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            }
            return@Column
        }

        val cued = androidx.compose.foundation.lazy.rememberLazyListState()
        LazyColumn(Modifier.fillMaxSize().downCue(cued), state = cued) {
            // Above the fields, as the mock has it: a picture is the first thing anyone looks for
            // in a music file's metadata, and the one part of it that is not a line of text.
            if (format?.binary == true) {
                item {
                    CoverBlock(
                        cover = coverEdit.let { if (it != null) it.cover else cover },
                        busy = busy,
                        onReplace = {
                            busy = true
                            vm.pickCover(node) { picked ->
                                busy = false
                                if (picked != null) {
                                    coverEdit = CoverEdit(picked)
                                    dirty = true
                                }
                            }
                        },
                        onExtract = {
                            busy = true
                            vm.extractCover(node) { busy = false }
                        },
                        onRemove = {
                            coverEdit = CoverEdit(null)
                            dirty = true
                        },
                    )
                }
            }

            if (format != null && MusicFill.writerLooksUp(node.extension, format.fields)) {
                item {
                    LookupStrip(
                        looked = looked,
                        asking = asking,
                        note = lookNote,
                        enabled = !busy,
                        coverOffer = coverOffer != null,
                        onLookUp = ::lookUp,
                        onOthers = { othersOpen = true },
                        onUseCover = {
                            coverOffer?.let {
                                coverEdit = CoverEdit(it)
                                coverFound = true
                                dirty = true
                            }
                            coverOffer = null
                        },
                    )
                }
            }

            if (format != null) {
                item { FieldGroup("Standard fields") }
                items(fields.size) { i ->
                    val (key, value) = fields[i]
                    val standard = format.fields.any { it.equals(key, ignoreCase = true) }
                    if (standard) {
                        val before = asOpened.firstOrNull { it.first.equals(key, ignoreCase = true) }?.second.orEmpty()
                        val found = key in filled && before != value
                        MetaRow(key, value, onRemove = null, found = found, was = before.takeIf { found }) { fields[i] = key to it; dirty = true }
                    }
                }

                if (format.custom) {
                    item {
                        FieldGroup(
                            "Your own fields",
                            "Any name, any value. This container takes arbitrary keys natively.",
                        )
                    }
                    items(fields.size) { i ->
                        val (key, value) = fields[i]
                        val standard = format.fields.any { it.equals(key, ignoreCase = true) }
                        if (!standard) {
                            MetaRow(
                                key,
                                value,
                                onRemove = {
                                    // Emptied rather than dropped from the list: an empty value is
                                    // how the store removes a key, and a row that simply vanishes
                                    // would leave the old value in the file.
                                    fields[i] = key to ""
                                    dirty = true
                                },
                            ) { fields[i] = key to it; dirty = true }
                        }
                    }
                    item {
                        AddFieldRow { name ->
                            if (name.isNotBlank() && fields.none { it.first == name }) {
                                fields.add(name to "")
                                dirty = true
                            }
                        }
                    }
                }

                item {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        DlgTick(
                            on = backup,
                            label = "Back up the file before writing",
                            sub = "Copied beside it as ${node.name}.bak.",
                        ) { backup = !backup }
                    }
                }
            }

            // What the format can hold, at the bottom beside the table of every format: the fields
            // and the picture come first, the notes about them after.
            item { SupportBanner(format, readable, node.extension) { matrixOpen = !matrixOpen } }
            kind?.misnamed?.let { real ->
                item {
                    Text(
                        "Its name ends in .${node.extension}, but it is really ${real.name}, " +
                            "so that is how its tags are written.",
                        fontSize = 10.5.sp,
                        color = colors.fg2,
                        lineHeight = 14.5.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }

            item {
                FormatMatrix(
                    open = matrixOpen,
                    band = band,
                    onBand = { band = it },
                    onToggle = { matrixOpen = !matrixOpen },
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    val l = looked
    if (othersOpen && l != null) {
        Dlg(onDismiss = { othersOpen = false }) {
            DlgHeader(FiletIcons.Search, "Other releases", sub = "The one this file is from fills the fields.", onClose = { othersOpen = false })
            DlgBody {
                l.matches.forEachIndexed { i, m ->
                    DlgOption(on = i == l.at, label = m.album.ifBlank { m.title.orEmpty() }, sub = releaseLine(m)) {
                        use(l, i)
                        othersOpen = false
                    }
                }
            }
        }
    }
}

/** What a lookup found: every release, the one in the fields ([at]), and how the song was asked. */
private data class Looked(val matches: List<MusicFill.Match>, val at: Int, val version: Boolean, val fromTitle: Boolean)

/** A release's second line: "2019 · track 5 · Post Malone · from MusicBrainz". */
private fun releaseLine(m: MusicFill.Match): String = listOfNotNull(
    m.year?.toString(),
    m.track?.let { "track $it" },
    m.albumArtist ?: m.artist?.takeIf { it.isNotBlank() },
    "from " + m.source.label,
).joinToString(" · ")

/**
 * Look up online, under the cover: the button and what it sends before a lookup; what it found,
 * "Not this one" and, when the file's own cover is kept, "Use its cover" after.
 */
@Composable
private fun LookupStrip(
    looked: Looked?,
    asking: Boolean,
    note: String?,
    enabled: Boolean,
    coverOffer: Boolean,
    onLookUp: () -> Unit,
    onOthers: () -> Unit,
    onUseCover: () -> Unit,
) {
    val colors = Filet.colors
    val m = looked?.let { it.matches[it.at] }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(
            when {
                asking -> "Asking…"
                m != null -> "Found: " + m.album.ifBlank { m.title.orEmpty() } + " · " + releaseLine(m)
                else -> "Look up this song online"
            },
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            when {
                note != null -> note
                m != null && m.confidence != MusicFill.Confidence.STRONG -> "A near match: a single, an EP or not an album. Nothing is written until Save."
                m != null -> "The fields it changed are marked. Nothing is written until Save."
                else -> "Sends only the title and artist to MusicBrainz, Deezer and iTunes."
            },
            fontSize = 10.5.sp,
            color = if (note != null) colors.warn else colors.fg3,
            lineHeight = 14.5.sp,
        )
        Spacer(Modifier.height(7.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Chip(if (m == null) "Look up online" else "Look up again", enabled && !asking, onLookUp)
            if (looked != null && looked.matches.size > 1) Chip("Not this one", enabled && !asking, onOthers)
            if (coverOffer) Chip("Use its cover", enabled && !asking, onUseCover)
        }
    }
}

/**
 * The attached picture, and the three things worth doing to it.
 *
 * The thumbnail is decoded from the bytes in the tag rather than taken from a thumbnail cache,
 * because the question this block answers is "what picture is actually inside this file" - and a
 * cached answer to that is the one thing that would make it untrustworthy.
 */
/** A picture change held until Save: [cover] attached, or null for removed. */
private data class CoverEdit(val cover: Cover?)

@Composable
private fun CoverBlock(
    cover: Cover?,
    busy: Boolean,
    onReplace: () -> Unit,
    onExtract: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = Filet.colors
    val bitmap = remember(cover) {
        cover?.let {
            runCatching {
                android.graphics.BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size)
            }.getOrNull()
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(colors.sunken)
                .border(1.dp, colors.lineSoft, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                androidx.compose.foundation.Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "The attached picture",
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(FiletIcons.Image, null, tint = colors.fg3, modifier = Modifier.size(26.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Cover art",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (cover == null) {
                    "Nothing attached yet. A picture added here lives inside the file, so it " +
                        "travels with it rather than sitting beside it."
                } else {
                    buildString {
                        append(cover.mime.substringAfterLast('/').uppercase())
                        if (bitmap != null) {
                            append(" · ")
                            append(bitmap.width)
                            append('×')
                            append(bitmap.height)
                        }
                        append(" · ")
                        append(humanSize(cover.bytes.size.toLong()))
                        if (cover.description.isNotBlank()) {
                            append(" · ")
                            append(cover.description)
                        }
                    }
                },
                fontSize = 10.5.sp,
                color = colors.fg3,
                lineHeight = 14.5.sp,
            )
            Spacer(Modifier.height(9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Chip(if (cover == null) "Attach…" else "Replace…", !busy, onReplace)
                // Only when there is something to act on. Three buttons of which two can do
                // nothing is the dead control this screen already refused once.
                if (cover != null) {
                    Chip("Extract", !busy, onExtract)
                    Chip("Remove", !busy, onRemove)
                }
            }
        }
    }
}

@Composable
private fun Chip(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = Filet.colors
    Text(
        label,
        fontSize = 11.sp,
        color = if (enabled) colors.fg2 else colors.fg3,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.sunken)
            .border(1.dp, colors.lineSoft, RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/**
 * What this file's format can actually hold.
 *
 * At the bottom, beside the table of what every format holds, with the other notes about the
 * file: the fields and the picture are what the screen is for, and come first.
 */
@Composable
private fun SupportBanner(
    format: MetadataSupport.Format?,
    readable: MetadataSupport.Format?,
    extension: String,
    onMore: () -> Unit,
) {
    val colors = Filet.colors
    val tier = format?.tier ?: readable?.tier
    val tone = when (tier) {
        MetadataSupport.Tier.FULL -> colors.good
        MetadataSupport.Tier.PARTIAL -> colors.warn
        MetadataSupport.Tier.READ_ONLY -> colors.bad
        null -> colors.fg3
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(tone.copy(alpha = 0.12f))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(tone))
            Spacer(Modifier.width(8.dp))
            Text(
                when (tier) {
                    MetadataSupport.Tier.FULL -> "Fully supported."
                    MetadataSupport.Tier.PARTIAL -> "About half of it survives."
                    MetadataSupport.Tier.READ_ONLY -> "Filet can read this, not write it."
                    null -> "Filet does not know this format."
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            format?.caveat ?: if (format != null) {
                "This container takes " +
                    (if (format.custom) "tags and arbitrary fields" else "a fixed set of fields") +
                    (if (format.binary) ", and a real attached picture." else ".")
            } else {
                MetadataSupport.refusalFor(extension)
            },
            fontSize = 10.5.sp,
            color = colors.fg2,
            lineHeight = 14.5.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "What about other formats?",
            fontSize = 10.5.sp,
            color = colors.accent,
            modifier = Modifier.clickable(onClick = onMore),
        )
    }
}

@Composable
private fun FieldGroup(label: String, hint: String? = null) {
    val colors = Filet.colors
    Column(Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, top = 12.dp, bottom = 4.dp)) {
        Text(
            label.uppercase(),
            fontSize = 9.sp,
            letterSpacing = 0.9.sp,
            color = colors.fg3,
        )
        if (hint != null) {
            Spacer(Modifier.height(4.dp))
            Text(hint, fontSize = 10.sp, color = colors.fg3, lineHeight = 14.sp)
        }
    }
}

/**
 * One key and its value: the one way a tag's key:value is drawn, here and on Clean up music
 * library's lookup lines. The key is fixed; only the value is typed into. A value a lookup [found]
 * says so in the accent, and [was] (the file's value before, "" for none) shows under it, struck
 * through, so the old and the new are never guessed at. With no [onChange] the value is read-only
 * and wraps rather than being cut.
 */
@Composable
internal fun MetaRow(
    key: String,
    value: String,
    onRemove: (() -> Unit)?,
    found: Boolean = false,
    was: String? = null,
    inset: androidx.compose.ui.unit.Dp = 12.dp,
    onChange: ((String) -> Unit)?,
) {
    val colors = Filet.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            // A field Look up online changed says so in the accent until it is saved.
            Text(
                if (found) "$key · found" else key,
                fontSize = 9.5.sp,
                color = if (found) colors.accent else colors.fg3,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(3.dp))
            if (onChange == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(colors.sunken)
                        .border(1.dp, colors.lineSoft, RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (value.isEmpty()) Text("not set", fontSize = 12.sp, color = colors.fg3) else Text(value, fontSize = 12.5.sp)
                }
            } else androidx.compose.foundation.text.BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                decorationBox = { inner ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(colors.sunken)
                            .border(1.dp, colors.lineSoft, RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        if (value.isEmpty()) {
                            Text("not set", fontSize = 12.sp, color = colors.fg3)
                        }
                        inner()
                    }
                },
            )
            if (was != null) {
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        append("was ")
                        if (was.isEmpty()) {
                            append("not set")
                        } else {
                            this.withStyle(androidx.compose.ui.text.SpanStyle(color = colors.bad, textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough)) { append(was) }
                        }
                    },
                    fontSize = 10.5.sp,
                    color = colors.fg3,
                    modifier = Modifier.padding(start = 10.dp, top = 2.dp),
                )
            }
        }
        if (onRemove != null) {
            Spacer(Modifier.width(6.dp))
            Icon(
                FiletIcons.Delete,
                "Clear this field",
                tint = colors.fg3,
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onRemove)
                    .padding(7.dp),
            )
        }
    }
}

@Composable
private fun AddFieldRow(onAdd: (String) -> Unit) {
    val colors = Filet.colors
    var name by remember { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = FontFamily.Monospace,
            ),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .border(1.dp, colors.lineSoft, RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (name.isEmpty()) Text("field name", fontSize = 12.sp, color = colors.fg3)
                    inner()
                }
            },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "+ Add a field",
            fontSize = 11.sp,
            color = if (name.isBlank()) colors.fg3 else colors.accent,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = name.isNotBlank()) { onAdd(name.trim()); name = "" }
                .padding(horizontal = 9.dp, vertical = 6.dp),
        )
    }
}

/**
 * Which formats support what, shut by default.
 *
 * The one piece of this screen that is reference rather than action, so it is behind a fold -
 * the same rule the APK inspector's lists follow. The counts are read from the support table
 * rather than written here, so the fold cannot drift from what the engine actually does.
 */
@Composable
private fun FormatMatrix(
    open: Boolean,
    band: MetadataSupport.Tier,
    onBand: (MetadataSupport.Tier) -> Unit,
    onToggle: () -> Unit,
) {
    val colors = Filet.colors
    val counts = remember { MetadataSupport.countByTier() }
    val shape = RoundedCornerShape(11.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(shape)
            .background(colors.sunken)
            .border(1.dp, colors.lineSoft, shape),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Which formats support what",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(if (open) "-" else "+", fontSize = 13.sp, color = colors.fg3)
        }
        if (!open) return@Column

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (t in MetadataSupport.Tier.entries) {
                val tone = when (t) {
                    MetadataSupport.Tier.FULL -> colors.good
                    MetadataSupport.Tier.PARTIAL -> colors.warn
                    MetadataSupport.Tier.READ_ONLY -> colors.bad
                }
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (t == band) tone.copy(alpha = 0.18f) else colors.raised)
                        .border(
                            1.dp,
                            if (t == band) tone else colors.lineSoft,
                            RoundedCornerShape(9.dp),
                        )
                        .clickable { onBand(t) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "${counts[t] ?: 0}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        when (t) {
                            MetadataSupport.Tier.FULL -> "Fully"
                            MetadataSupport.Tier.PARTIAL -> "About half"
                            MetadataSupport.Tier.READ_ONLY -> "Read only"
                        },
                        fontSize = 9.sp,
                        color = colors.fg3,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        for (f in MetadataSupport.FORMATS.filter { it.tier == band }) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    f.name,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.width(96.dp),
                )
                Text(
                    f.caveat ?: buildString {
                        append(if (f.custom) "any field" else "${f.fields.size} fields")
                        if (f.binary) append(", attached picture")
                    },
                    fontSize = 10.sp,
                    color = colors.fg3,
                    lineHeight = 14.sp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
