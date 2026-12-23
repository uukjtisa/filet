package dev.niccc2007.filet.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.niccc2007.filet.browser.FiletIcons
import dev.niccc2007.filet.browser.humanSize
import dev.niccc2007.filet.ui.dialogs.BtnKind
import dev.niccc2007.filet.ui.dialogs.Dlg
import dev.niccc2007.filet.ui.dialogs.DlgBody
import dev.niccc2007.filet.ui.dialogs.DlgBtn
import dev.niccc2007.filet.ui.dialogs.DlgCaption
import dev.niccc2007.filet.ui.dialogs.DlgChip
import dev.niccc2007.filet.ui.dialogs.DlgFooter
import dev.niccc2007.filet.ui.dialogs.DlgHeader
import dev.niccc2007.filet.ui.dialogs.DlgSection
import dev.niccc2007.filet.ui.dialogs.DlgSegments
import dev.niccc2007.filet.ui.dialogs.DlgStatus
import dev.niccc2007.filet.ui.dialogs.StatusTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "Not changed for at least": the Filter's ages, in days. */
enum class MapAge(val label: String, val days: Int) {
    ANY("Any time", 0),
    MONTH("1 month", 30),
    HALF_YEAR("6 months", 182),
    YEAR("1 year", 365),
    TWO_YEARS("2 years", 730),
}

/** "Bigger than": the Filter's sizes, binary as every size Filet shows ([humanSize]). */
enum class MapSize(val label: String, val bytes: Long) {
    ANY("Any size", 0),
    MB_10("10 MB", 10L shl 20),
    MB_100("100 MB", 100L shl 20),
    GB_1("1 GB", 1L shl 30),
}

/** What the Filter dialogue holds while it is open: nothing applies until Show. */
data class MapFilterChoice(
    val age: MapAge = MapAge.ANY,
    val size: MapSize = MapSize.ANY,
    val kinds: Set<SizeKind> = emptySet(),
) {
    /** Whether anything narrows. */
    val on: Boolean get() = age != MapAge.ANY || size != MapSize.ANY || kinds.isNotEmpty()
}

/**
 * The Filter's decisions, pure: its choices to and from a [FileQuery] (which is already the
 * filter; there is no second one), and every sentence it and the strip say about one.
 *
 * Decision: the dialogue edits a draft and only Show applies it. A filter that applies as each
 * chip is tapped rewrote the map under the dialogue at every tap, which read as the map breaking
 * rather than narrowing.
 */
object MapFilter {
    // 86 million of these little bastards per day
    const val DAY = 86_400_000L

    /** The kinds as the Filter lists them: the mock's order, under SizeKind's own names. */
    val KINDS = listOf(
        SizeKind.VIDEOS, SizeKind.PICTURES, SizeKind.AUDIO, SizeKind.DOCUMENTS,
        SizeKind.ARCHIVES, SizeKind.PACKAGES, SizeKind.OTHER,
    )

    /** The choices [q] stands for, [now] being when the dialogue opened. */
    fun choiceOf(q: FileQuery, now: Long): MapFilterChoice {
        val age = q.changedBefore?.let { before ->
            val days = (now - before) / DAY.toDouble()
            // The nearest offered age: a hint's "a year" is 365 days, and a filter applied
            // yesterday and opened today is a day older but the same choice.
            MapAge.entries.filter { it != MapAge.ANY }.minBy { kotlin.math.abs(it.days - days) }
        } ?: MapAge.ANY
        val size = if (q.atLeast <= 0) MapSize.ANY
        else MapSize.entries.filter { it != MapSize.ANY }.minBy { kotlin.math.abs(it.bytes - q.atLeast) }
        return MapFilterChoice(age, size, q.kinds)
    }

    /**
     * [base] with [c] in force. The folder, By type's extension and a hint's named files stay as
     * they were: the dialogue shows none of them, so it never takes them away.
     */
    fun query(base: FileQuery, c: MapFilterChoice, now: Long): FileQuery = base.copy(
        changedBefore = if (c.age == MapAge.ANY) null else now - c.age.days * DAY,
        atLeast = c.size.bytes,
        kinds = c.kinds,
    )

    /** Clear: nothing of the dialogue's, and no hint's set either. */
    fun cleared(base: FileQuery): FileQuery = FileQuery(base.under, ext = base.ext)

    /** The live answer at the top of the dialogue. */
    fun status(match: FileCount, hereBytes: Long, on: Boolean): String =
        if (!on) "No filter yet: everything shows."
        else "${files(match.files)} match · ${humanSize(match.bytes)} of the ${humanSize(hereBytes)} here"

    /** The filled button: what Show will show. */
    fun showLabel(match: FileCount, on: Boolean): String =
        if (!on) "Show everything" else "Show ${files(match.files)}"

    /** The status bar's share: the matching bytes of everything here, never quite empty. */
    fun share(match: FileCount, hereBytes: Long, on: Boolean): Float = when {
        !on -> 1f
        hereBytes <= 0 -> 0f
        match.bytes <= 0 -> 0f
        else -> (match.bytes.toFloat() / hereBytes).coerceIn(0.01f, 1f)
    }

    /** What applies on the strip, as one chip per part (B4); a chip's × drops its [Part.key]. */
    enum class PartKey { AGE, SIZE, KINDS, ONLY }

    data class Part(val key: PartKey, val label: String)

    fun parts(q: FileQuery, now: Long): List<Part> {
        val c = choiceOf(q, now)
        val out = ArrayList<Part>()
        if (q.only != null) out += Part(PartKey.ONLY, q.label ?: files(q.only.size))
        if (c.age != MapAge.ANY) out += Part(PartKey.AGE, "Not changed for ${c.age.label}")
        if (c.size != MapSize.ANY) out += Part(PartKey.SIZE, "Over ${c.size.label}")
        if (c.kinds.isNotEmpty()) out += Part(PartKey.KINDS, KINDS.filter { it in c.kinds }.joinToString(", ") { it.label })
        return out
    }

    /** [q] without the part [key]. */
    fun drop(q: FileQuery, key: PartKey): FileQuery = when (key) {
        PartKey.AGE -> q.copy(changedBefore = null)
        PartKey.SIZE -> q.copy(atLeast = 0)
        PartKey.KINDS -> q.copy(kinds = emptySet())
        PartKey.ONLY -> q.copy(only = null, label = null)
    }

    /** The strip's line while a filter applies (B5): "X of Y match · N files". */
    fun matchLine(match: FileCount, hereBytes: Long): String =
        "${humanSize(match.bytes)} of ${humanSize(hereBytes)} match · ${files(match.files)}"

    /** A row's meta while a filter applies (G2). */
    fun rowMeta(matching: Int, isDir: Boolean): String = when {
        !isDir -> "matches"
        matching == 1 -> "1 matching file inside"
        else -> "${MapFilter.count(matching)} matching files inside"
    }

    fun files(n: Int): String = if (n == 1) "1 file" else "${count(n)} files"

    /** A count with thousands grouped, as every figure Filet shows ([humanSize]'s locale). */
    fun count(n: Int): String = String.format(java.util.Locale.US, "%,d", n)
}

/**
 * Filter the map (G1): which files the map counts, by age, size and kind. A draft until Show;
 * the count at the top is live, read from [files] as the choices change.
 *
 * @param start the filter in force (or a hint's), which the dialogue opens on.
 * @param onShow the filter to apply; the dialogue is closed by the host.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapFilterDialog(
    files: MapFiles,
    under: String,
    start: FileQuery,
    onDismiss: () -> Unit,
    onShow: (FileQuery) -> Unit,
) {
    val now = remember { System.currentTimeMillis() }
    val base = remember(start, under) { start.copy(under = under) }
    var choice by remember(base) { mutableStateOf(MapFilter.choiceOf(base, now)) }
    var keepOnly by remember(base) { mutableStateOf(base.only != null) }
    val draft = MapFilter.query(if (keepOnly) base else base.copy(only = null, label = null), choice, now)
    val on = choice.on || draft.only != null
    var match by remember { mutableStateOf<FileCount?>(null) }
    var here by remember { mutableStateOf(0L) }
    LaunchedEffect(under) { here = withContext(Dispatchers.IO) { files.count(FileQuery(under)).bytes } }
    LaunchedEffect(draft) { match = withContext(Dispatchers.IO) { files.count(draft) } }
    val counted = match ?: FileCount.NONE

    Dlg(onDismiss = onDismiss) {
        DlgHeader(
            FiletIcons.Filter,
            "Filter the map",
            sub = "Shows only the files that match. Nothing is moved or deleted.",
            onClose = onDismiss,
        )
        DlgBody {
            DlgStatus(
                if (on) StatusTone.ACCENT else StatusTone.QUIET,
                MapFilter.status(counted, here, on),
                bar = MapFilter.share(counted, here, on),
            )
            if (draft.only != null) {
                DlgCaption("Within “${draft.label ?: MapFilter.files(draft.only.size)}”. Clear shows everything again.")
            }
            DlgSection("Not changed for at least")
            DlgSegments(MapAge.entries.map { it.label }, MapAge.entries.indexOf(choice.age)) {
                choice = choice.copy(age = MapAge.entries[it])
            }
            DlgCaption(
                "Counted from the day the file last changed. Android keeps no “last opened” date, " +
                    "so a song played every day but never edited still counts as old.",
            )
            DlgSection("Bigger than")
            DlgSegments(MapSize.entries.map { it.label }, MapSize.entries.indexOf(choice.size)) {
                choice = choice.copy(size = MapSize.entries[it])
            }
            DlgSection(
                "Kinds",
                action = if (choice.kinds.isEmpty()) "any kind" else "Any kind",
                onAction = if (choice.kinds.isEmpty()) null else ({ choice = choice.copy(kinds = emptySet()) }),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (k in MapFilter.KINDS) {
                    DlgChip(k.label, on = k in choice.kinds) {
                        choice = choice.copy(kinds = if (k in choice.kinds) choice.kinds - k else choice.kinds + k)
                    }
                }
            }
        }
        DlgFooter {
            DlgBtn("Clear") {
                choice = MapFilterChoice()
                keepOnly = false
            }
            DlgBtn(MapFilter.showLabel(counted, on), kind = BtnKind.PRIMARY, enabled = match != null) {
                onShow(if (on) draft else MapFilter.cleared(base))
            }
        }
    }
}
