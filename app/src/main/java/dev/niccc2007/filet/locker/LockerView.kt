package dev.niccc2007.filet.locker

import dev.niccc2007.filet.data.SortKey
import dev.niccc2007.filet.data.SortSpec
import org.json.JSONObject

/**
 * How one Locker's files are shown: everything in the View panel, its own. Hub
 * 476721a4a13a25d0: the Locker's file view kept the rest of Filet's settings, so a layout chosen
 * inside it showed up everywhere and the other way round.
 *
 * Decision: each Locker has its own, kept in its sealed record ([LockerMeta.view]), as "everything
 * its own" asks. A backup carries it, and a Locker added from one brings it. Nothing about how a
 * Locker is laid out is readable while it is locked.
 *
 * Every field unset means Filet's default, not Filet's current setting: a new Locker starts from
 * the defaults (the mock), and the defaults are read where they are kept rather than copied here,
 * where they could drift apart (see [SortSpec]'s own note on that).
 */
data class LockerView(
    /** Show as: the view step, 1 (compact list) to 6 (large grid). */
    val step: Int? = null,
    val sort: SortSpec? = null,
    /** Disk map's own order, as Filet keeps one apart from the list's. */
    val diskSort: SortSpec? = null,
    val diskMap: Boolean? = null,
    val showHidden: Boolean? = null,
    val tree: Boolean? = null,
    /** Disk map's "shows" (a DiskShow name) and its layout (a DiskLayout name). */
    val diskShow: String? = null,
    val diskLayout: String? = null,
) {

    /** Sort for the list or for Disk map, as Filet's `sortFor` picks. */
    fun sortFor(diskMap: Boolean): SortSpec? = if (diskMap) diskSort else sort

    fun encode(): String = JSONObject().apply {
        step?.let { put(STEP, it) }
        sort?.let { put(SORT, sortJson(it)) }
        diskSort?.let { put(DISK_SORT, sortJson(it)) }
        diskMap?.let { put(DISK_MAP, it) }
        showHidden?.let { put(HIDDEN, it) }
        tree?.let { put(TREE, it) }
        diskShow?.let { put(DISK_SHOW, it) }
        diskLayout?.let { put(DISK_LAYOUT, it) }
    }.toString()

    companion object {
        val DEFAULT = LockerView()

        private const val STEP = "step"
        private const val SORT = "sort"
        private const val DISK_SORT = "diskSort"
        private const val DISK_MAP = "diskMap"
        private const val HIDDEN = "hidden"
        private const val TREE = "tree"
        private const val DISK_SHOW = "diskShow"
        private const val DISK_LAYOUT = "diskLayout"

        /** What [json] holds; anything unreadable is left at the default, never thrown. */
        fun decode(json: String?): LockerView {
            val o = runCatching { JSONObject(json ?: return DEFAULT) }.getOrNull() ?: return DEFAULT
            return LockerView(
                step = o.optInt(STEP, 0).takeIf { it in 1..6 },
                sort = o.optJSONObject(SORT)?.let(::sortOf),
                diskSort = o.optJSONObject(DISK_SORT)?.let(::sortOf),
                diskMap = if (o.has(DISK_MAP)) o.optBoolean(DISK_MAP) else null,
                showHidden = if (o.has(HIDDEN)) o.optBoolean(HIDDEN) else null,
                tree = if (o.has(TREE)) o.optBoolean(TREE) else null,
                diskShow = o.optString(DISK_SHOW).takeIf { it.isNotEmpty() },
                diskLayout = o.optString(DISK_LAYOUT).takeIf { it.isNotEmpty() },
            )
        }

        /** The view kept in [meta], the Locker's record. */
        fun of(meta: LockerMeta): LockerView = decode(meta.view)

        private fun sortJson(s: SortSpec) = JSONObject().apply {
            put("key", s.key.name)
            put("desc", s.descending)
            put("foldersFirst", s.foldersFirst)
            s.folderKey?.let { put("folderKey", it.name) }
            s.folderDescending?.let { put("folderDesc", it) }
        }

        private fun sortOf(o: JSONObject): SortSpec? {
            val key = SortKey.entries.firstOrNull { it.name == o.optString("key") } ?: return null
            val d = SortSpec()
            return SortSpec(
                key = key,
                descending = o.optBoolean("desc", d.descending),
                foldersFirst = o.optBoolean("foldersFirst", d.foldersFirst),
                folderKey = SortKey.entries.firstOrNull { it.name == o.optString("folderKey") },
                folderDescending = if (o.has("folderDesc")) o.optBoolean("folderDesc") else null,
            )
        }
    }
}

/** [meta] with [view] as its Locker's view; the record drops the entry when it is all defaults. */
fun LockerMeta.withView(view: LockerView): LockerMeta = withView(if (view == LockerView.DEFAULT) null else view.encode())
