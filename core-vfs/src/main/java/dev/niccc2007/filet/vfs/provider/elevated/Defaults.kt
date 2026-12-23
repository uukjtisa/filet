package dev.niccc2007.filet.vfs.provider.elevated

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter

/**
 * Making an app the one that answers, inside the service ([dev.niccc2007.filet.vfs.elevated.ElevatedWire.Op.DEFAULT]):
 * what "Always" in Android's chooser does.
 *
 * There is no shell command for it. The shell user holds SET_PREFERRED_APPLICATIONS, so the package
 * service is asked directly.
 */
internal object Defaults {

    /**
     * [args]: the user, the action, the type or an empty string, the component to answer, then every
     * component that could. Android keeps a default only while that last list is the whole list, so a
     * file manager installed later brings its chooser back.
     */
    fun set(args: List<String>): String {
        // which user. phones have users. yes really
        val user = args[0].toInt()
        val type = args[2]
        val chosen = ComponentName.unflattenFromString(args[3]) ?: error("no such component")
        val all = args.drop(4).mapNotNull { ComponentName.unflattenFromString(it) }.toTypedArray()
        val filter = IntentFilter(args[1]).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            if (type.isNotEmpty()) { addCategory(Intent.CATEGORY_OPENABLE); addDataType(type) }
        }
        val match = IntentFilter.MATCH_ADJUSTMENT_NORMAL or
            if (type.isNotEmpty()) IntentFilter.MATCH_CATEGORY_TYPE else IntentFilter.MATCH_CATEGORY_EMPTY
        val pm = Hidden.service("package", "android.content.pm.IPackageManager")
        // The last one, "in place of an older choice", came with Android 12.
        if (Hidden.has(pm, "addPreferredActivity", 6)) Hidden.call(pm, "addPreferredActivity", filter, match, all, chosen, user, true)
        else Hidden.call(pm, "addPreferredActivity", filter, match, all, chosen, user)
        return "ok"
    }
}
