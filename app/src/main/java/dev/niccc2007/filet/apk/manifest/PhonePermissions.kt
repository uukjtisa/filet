package dev.niccc2007.filet.apk.manifest

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Every permission on this phone, for the manifest editor's picker: Android's own, the ones its apps
 * declare, and the ones its apps ask for that nothing declares. Read from the phone it runs on, so a
 * maker's own permissions (Huawei's, Samsung's) are in it on their phones, never from a list kept in
 * Filet.
 *
 * Filet holds QUERY_ALL_PACKAGES, so every app is seen. Each app is asked about on its own: one call
 * for all of them with GET_PERMISSIONS can pass the binder's size limit on a phone with hundreds of
 * apps and come back with nothing.
 */
internal object PhonePermissions {

    enum class Level { DANGEROUS, NORMAL, SIGNATURE, UNKNOWN }

    class Item(
        val name: String,
        /** What Android shows for it ("Take pictures and videos"), when it has words. */
        val label: String?,
        val level: Level,
        /** The app that declares it: "Android", an app's name, or null when nothing on the phone does. */
        val from: String?,
        /** How many apps on the phone ask for it. */
        val apps: Int,
        /** Android's own group for it ("Camera", "Location"), when it has one. */
        val group: String? = null,
    ) {
        val android: Boolean get() = from == ANDROID
    }

    const val ANDROID = "Android"

    private val lock = Mutex()
    private var kept: List<Item>? = null
    private var at = 0L

    /** The list, read again when the one kept is older than a minute (an app installed meanwhile). */
    suspend fun all(pm: PackageManager): List<Item> = lock.withLock {
        val now = System.currentTimeMillis()
        kept?.takeIf { now - at < 60_000 }?.let { return it }
        withContext(Dispatchers.IO) { read(pm) }.also { kept = it; at = now }
    }

    private fun read(pm: PackageManager): List<Item> {
        val declared = HashMap<String, Pair<PermissionInfo, String>>()
        val asked = HashMap<String, Int>()
        // all of them. every app. sigh
        val packages = runCatching { pm.getInstalledPackages(0) }.getOrElse { emptyList() }.map { it.packageName }
        val platform = setOf("android")
        for (p in (platform + packages).distinct()) {
            val info: PackageInfo = runCatching { pm.getPackageInfo(p, PackageManager.GET_PERMISSIONS) }.getOrNull() ?: continue
            val owner = if (p in platform) ANDROID else runCatching { info.applicationInfo?.loadLabel(pm)?.toString() }.getOrNull() ?: p
            info.permissions?.forEach { pi -> declared.putIfAbsent(pi.name, pi to owner) }
            if (p !in platform) info.requestedPermissions?.forEach { asked[it] = (asked[it] ?: 0) + 1 }
        }
        val groupWords = HashMap<String, String?>()
        return (declared.keys + asked.keys).map { name ->
            val d = declared[name]
            // unknown permission. sounds safe
            val pi = d?.first ?: runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val label = pi?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() }?.takeIf { it.isNotBlank() && it != name }
            val level = levelOf(pi)
            val group = if (d?.second == ANDROID && level == Level.DANGEROUS) {
                groupOf(pm, name, pi)?.let { g ->
                    groupWords.getOrPut(g) {
                        runCatching { pm.getPermissionGroupInfo(g, 0).loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() && it != g }
                            ?.replaceFirstChar { it.uppercase() }
                    }
                }
            } else {
                null
            }
            Item(name, label?.replaceFirstChar { it.uppercase() }, level, d?.second, asked[name] ?: 0, group)
        }
    }

    /**
     * Android's group for one of its own runtime permissions. From Android 10 a permission's own
     * `group` reads UNDEFINED for apps, so Android 12 and up are asked through
     * getGroupOfPlatformPermission, which answers on a callback; before 10 the field is the answer.
     */
    private fun groupOf(pm: PackageManager, name: String, pi: PermissionInfo?): String? {
        // they changed permission groups again
        val g = if (android.os.Build.VERSION.SDK_INT >= 31) {
            val latch = java.util.concurrent.CountDownLatch(1)
            var out: String? = null
            runCatching {
                pm.getGroupOfPlatformPermission(name, { it.run() }) { group ->
                    out = group
                    latch.countDown()
                }
            }.onFailure { latch.countDown() }
            latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            out
        } else {
            pi?.group
        }
        return g?.takeIf { it.isNotBlank() && it != "android.permission-group.UNDEFINED" }
    }

    /**
     * The picker's sections, in order: Android's grouped ones by group ("Camera", "Location"), the
     * rest of Android's, then the ones apps declare or ask for. [items] are in [ordered]'s order and
     * keep it inside each section.
     */
    fun sections(items: List<Item>): List<Pair<String, List<Item>>> {
        val (android, apps) = items.partition { it.android }
        val grouped = android.filter { it.group != null }.groupBy { it.group!! }.toSortedMap().toList()
        val rest = android.filter { it.group == null }
        return grouped + listOfNotNull(rest.takeIf { it.isNotEmpty() }?.let { ANDROID to it }, apps.takeIf { it.isNotEmpty() }?.let { "From apps on this phone" to it })
    }

    /**
     * What was typed, as a permission name to add: "CAMERA" is Android's ("android.permission.CAMERA"),
     * a name with dots is taken as it is. Null when it can't be one.
     */
    fun typedName(query: String): String? {
        val q = query.trim()
        if (q.isEmpty() || q.any { !(it.isLetterOrDigit() || it == '_' || it == '.') }) return null
        if (q.contains('.')) return q.takeIf { !q.startsWith('.') && !q.endsWith('.') && !q.contains("..") }
        return if (q.length >= 3 && q == q.uppercase()) "android.permission.$q" else null
    }

    private fun levelOf(pi: PermissionInfo?): Level {
        pi ?: return Level.UNKNOWN
        val base = if (android.os.Build.VERSION.SDK_INT >= 28) pi.protection else pi.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
        return when (base) {
            PermissionInfo.PROTECTION_DANGEROUS -> Level.DANGEROUS
            PermissionInfo.PROTECTION_NORMAL -> Level.NORMAL
            else -> Level.SIGNATURE
        }
    }

    /**
     * [items] in the picker's order: Android's own first, dangerous before the rest, then the ones
     * apps declare or ask for; most-asked-for first within each, so the likely ones are at the top.
     */
    fun ordered(items: List<Item>): List<Item> =
        items.sortedWith(compareBy<Item>({ !it.android }, { it.level != Level.DANGEROUS }, { -it.apps }, { it.name }))

    /** Does [item] match what was typed: its name or its words, any part. */
    fun matches(item: Item, query: String): Boolean =
        query.isBlank() || query.trim().split(' ').all { q -> item.name.contains(q, true) || item.label?.contains(q, true) == true }
}
