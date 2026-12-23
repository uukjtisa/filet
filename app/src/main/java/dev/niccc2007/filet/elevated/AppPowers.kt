package dev.niccc2007.filet.elevated

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import dev.niccc2007.filet.FiletApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The Apps tab's powers (mock P6), each a command Elevated access's service runs, each leaving an
 * Activity line. Null when it worked, else why not in words.
 */
object AppPowers {

    private fun elevated(context: Context) = FiletApp.graphOf(context.applicationContext).elevated

    private suspend fun run(context: Context, argv: List<String>, done: String, label: String, record: Boolean = true): String? = withContext(Dispatchers.IO) {
        val e = elevated(context)
        if (!e.running) return@withContext "Elevated access isn't running."
        // ask nicely with adb powers
        val ran = runCatching { e.client.exec(argv) }.getOrElse { return@withContext it.message ?: "It didn't answer." }
        val ok = ran.ok && !ran.out.contains("Error", ignoreCase = false) && !ran.out.contains("Failure")
        if (record) if (ok) e.record(done, label, false) else e.record("Couldn't: $done", ran.why, true)
        if (ok) null else ran.why
    }

    suspend fun forceStop(context: Context, pkg: String, label: String) =
        run(context, listOf("am", "force-stop", pkg), "Force stopped $label", pkg)

    /** [record] false where the job has a row of its own in Activity. */
    suspend fun clearData(context: Context, pkg: String, label: String, record: Boolean = true) =
        run(context, listOf("pm", "clear", pkg), "Cleared $label's data", pkg, record)

    /**
     * The app's cache. `pm clear --cache-only` from Android 14; before it, root clears the app's
     * own cache folders, and the shell user only the part on shared storage, said so.
     */
    suspend fun clearCache(context: Context, pkg: String, label: String): String? = withContext(Dispatchers.IO) {
        val e = elevated(context)
        if (!e.running) return@withContext "Elevated access isn't running."
        // new android, new excuse
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            val ran = e.client.exec(listOf("pm", "clear", "--cache-only", pkg))
            if (ran.ok && PmWords.success(ran.out)) {
                e.record("Cleared $label's cache", pkg, false)
                return@withContext null
            }
        }
        val root = e.state.value.let { it is Elevated.State.On && it.root }
        val line = buildString {
            if (root) append("rm -rf /data/data/$pkg/cache/* /data/data/$pkg/code_cache/* ; ")
            append("rm -rf /storage/emulated/0/Android/data/$pkg/cache/*")
        }
        val ran = e.client.shell(line)
        if (!ran.ok) {
            e.record("Couldn't clear $label's cache", ran.why, true)
            return@withContext ran.why
        }
        e.record("Cleared $label's cache", if (root) pkg else "$pkg, on shared storage only", false)
        null
    }

    suspend fun freeze(context: Context, pkg: String, label: String, frozen: Boolean): String? =
        if (frozen) run(context, listOf("pm", "enable", pkg), "Unfroze $label", pkg)
        else run(context, listOf("pm", "disable-user", "--user", "0", pkg), "Froze $label", pkg)

    suspend fun permission(context: Context, pkg: String, label: String, row: PermRow, give: Boolean): String? {
        var why: String? = null
        for (p in row.permissions) {
            why = run(
                context,
                listOf("pm", if (give) "grant" else "revoke", pkg, p),
                if (give) "Gave $label ${row.name}" else "Took ${row.name} from $label",
                pkg,
            ) ?: why
        }
        return why
    }

    /** Frozen: disabled by the user (`pm disable-user`). */
    fun frozen(context: Context, pkg: String): Boolean = runCatching {
        context.packageManager.getApplicationEnabledSetting(pkg) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    }.getOrDefault(false)

    /** One row of the Permissions submenu: a plain name for one or more runtime permissions. */
    data class PermRow(val name: String, val permissions: List<String>, val granted: Boolean)

    /** The app's runtime permissions as rows, named as Android's own app page names them. */
    fun permissions(context: Context, pkg: String): List<PermRow> {
        val pm = context.packageManager
        val info: PackageInfo = runCatching { pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS) }.getOrNull() ?: return emptyList()
        val names = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: IntArray(names.size)
        val rows = LinkedHashMap<String, Pair<MutableList<String>, Boolean>>()
        for ((i, p) in names.withIndex()) {
            val pi = runCatching { pm.getPermissionInfo(p, 0) }.getOrNull() ?: continue
            if (pi.protection != PermissionInfo.PROTECTION_DANGEROUS) continue
            val name = PermNames.of(p) ?: pi.loadLabel(pm).toString().replaceFirstChar { it.uppercase() }
            val granted = flags.getOrElse(i) { 0 } and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            val at = rows.getOrPut(name) { mutableListOf<String>() to true }
            at.first += p
            rows[name] = at.first to (at.second && granted)
        }
        return rows.map { (name, v) -> PermRow(name, v.first, v.second) }.sortedBy { it.name }
    }
}

/** Plain names for the runtime permissions people know by name. Pure, for the test. */
object PermNames {
    fun of(permission: String): String? = when (permission.substringAfterLast('.')) {
        "CAMERA" -> "Camera"
        "RECORD_AUDIO" -> "Microphone"
        "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "ACCESS_BACKGROUND_LOCATION" -> "Location"
        "READ_CONTACTS", "WRITE_CONTACTS", "GET_ACCOUNTS" -> "Contacts"
        "READ_CALENDAR", "WRITE_CALENDAR" -> "Calendar"
        "READ_PHONE_STATE", "CALL_PHONE", "READ_CALL_LOG", "WRITE_CALL_LOG", "ANSWER_PHONE_CALLS", "READ_PHONE_NUMBERS", "ADD_VOICEMAIL", "USE_SIP" -> "Phone"
        "SEND_SMS", "RECEIVE_SMS", "READ_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH" -> "SMS"
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_VISUAL_USER_SELECTED" -> "Photos and videos"
        "READ_MEDIA_AUDIO" -> "Music and audio"
        "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "BLUETOOTH_ADVERTISE", "NEARBY_WIFI_DEVICES", "UWB_RANGING" -> "Nearby devices"
        "POST_NOTIFICATIONS" -> "Notifications"
        "BODY_SENSORS", "BODY_SENSORS_BACKGROUND" -> "Body sensors"
        "ACTIVITY_RECOGNITION" -> "Physical activity"
        else -> null
    }
}
