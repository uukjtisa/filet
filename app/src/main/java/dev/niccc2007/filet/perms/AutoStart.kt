package dev.niccc2007.filet.perms

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Starting after the phone restarts, on phones whose maker blocks it until it is allowed.
 *
 * Android lets an app that asked for `RECEIVE_BOOT_COMPLETED` start when the phone has booted.
 * Several makers add a second gate on top: an "auto-launch" or "autostart" list in their own
 * phone manager, off for every app that isn't on it, so Filet's boot start silently never runs.
 * There is no Android API to read or change that list. What an app can do is open the maker's
 * own page for it, or say where it is.
 *
 * [MAKERS] is the registry: who each maker is by `Build.MANUFACTURER` / `Build.BRAND`, the pages
 * their versions have used (tried in order, newest first), and the steps to read when no page
 * opens. Pure data plus [forDevice], so the matching is tested off the device. The page names and
 * classes are the ones these makers have shipped; they change between versions, which is why each
 * maker carries several and the steps always come along.
 */
object AutoStart {

    /** One phone maker's auto-start gate. [pages] are `package/class` pairs, newest first. */
    data class Maker(
        val id: String,
        val label: String,
        val names: Set<String>,
        val pages: List<Pair<String, String>>,
        val steps: List<String>,
        /** False where the maker has no auto-start list and only battery rules apply (Samsung). */
        val gates: Boolean = true,
    )

    // the wall of phone makers who kill apps
    val MAKERS: List<Maker> = listOf(
        Maker(
            id = "huawei", label = "Huawei",
            names = setOf("huawei"),
            pages = listOf(
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
            ),
            steps = listOf(
                "Open Phone Manager, then App launch.",
                "Find Filet and turn off Manage automatically.",
                "In the box that opens, turn on Auto-launch and Run in background.",
            ),
        ),
        Maker(
            id = "honor", label = "Honor",
            names = setOf("honor"),
            pages = listOf(
                "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            ),
            steps = listOf(
                "Open Settings, then Apps, then App launch.",
                "Find Filet and turn off Manage automatically.",
                "Turn on Auto-launch and Run in background.",
            ),
        ),
        Maker(
            id = "xiaomi", label = "Xiaomi",
            names = setOf("xiaomi", "redmi", "poco"),
            pages = listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
            ),
            steps = listOf(
                "Open Security, then Permissions, then Autostart.",
                "Turn on Filet.",
                "Also in Settings, Apps, Filet, Battery saver: choose No restrictions.",
            ),
        ),
        Maker(
            id = "oppo", label = "Oppo, Realme or OnePlus",
            names = setOf("oppo", "realme", "oneplus"),
            pages = listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
                "com.oneplus.security" to "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
            ),
            steps = listOf(
                "Open Settings, then Apps, then Auto launch (on some versions: App management, then Auto launch).",
                "Turn on Filet.",
                "Also in Filet's battery settings, allow background activity.",
            ),
        ),
        Maker(
            id = "vivo", label = "Vivo or iQOO",
            names = setOf("vivo", "iqoo"),
            pages = listOf(
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
            ),
            steps = listOf(
                "Open i Manager, then App manager, then Autostart manager.",
                "Turn on Filet.",
                "Also in Settings, Battery, Background power consumption: allow Filet.",
            ),
        ),
        Maker(
            id = "asus", label = "Asus",
            names = setOf("asus"),
            pages = listOf(
                "com.asus.mobilemanager" to "com.asus.mobilemanager.autostart.AutoStartActivity",
                "com.asus.mobilemanager" to "com.asus.mobilemanager.entry.FunctionActivity",
            ),
            steps = listOf(
                "Open Mobile Manager, then Auto-start manager.",
                "Turn on Filet.",
            ),
        ),
        Maker(
            id = "transsion", label = "Tecno, Infinix or itel",
            names = setOf("tecno", "infinix", "itel"),
            pages = listOf(
                "com.transsion.phonemaster" to "com.cyin.himgr.autostart.AutoStartActivity",
            ),
            steps = listOf(
                "Open Phone Master, then App management, then Auto-start.",
                "Turn on Filet.",
            ),
        ),
        Maker(
            id = "meizu", label = "Meizu",
            names = setOf("meizu"),
            pages = listOf("com.meizu.safe" to "com.meizu.safe.permission.SmartBGActivity"),
            steps = listOf(
                "Open Security, then Background management.",
                "Allow Filet to run in the background.",
            ),
        ),
        Maker(
            id = "samsung", label = "Samsung",
            names = setOf("samsung"),
            pages = emptyList(),
            steps = listOf(
                "Samsung has no auto-start list; its battery rules decide instead.",
                "Open Settings, then Battery, then Background usage limits.",
                "Add Filet to Never sleeping apps.",
            ),
            gates = false,
        ),
    )

    /** The maker this phone is, by its manufacturer or brand, or null for one with no extra gate. */
    fun forDevice(manufacturer: String?, brand: String?): Maker? {
        val m = manufacturer.orEmpty().trim().lowercase()
        val b = brand.orEmpty().trim().lowercase()
        // Brand first: a Redmi or POCO reports Xiaomi as its maker and its own name as the brand,
        // and a Honor made before the split reports Huawei as maker and Honor as brand.
        return MAKERS.firstOrNull { b in it.names } ?: MAKERS.firstOrNull { m in it.names }
    }

    /** This phone's maker gate, or null when it has none. */
    fun here(): Maker? = forDevice(Build.MANUFACTURER, Build.BRAND)

    /**
     * The first of [maker]'s pages this phone actually has, or null when none of them is here.
     * No task flag: opened for a result, a new task would answer "cancelled" at once.
     */
    fun pageOn(context: Context, maker: Maker): Intent? =
        maker.pages.asSequence()
            .map { (pkg, cls) -> Intent().setComponent(ComponentName(pkg, cls)) }
            .firstOrNull { runCatching { it.resolveActivity(context.packageManager) != null }.getOrDefault(false) }

    /**
     * Open the maker's own page, or Filet's app details when no page of theirs is on this phone.
     *
     * @return true when the maker's page opened; false when the fallback did, in which case the
     *   steps are what the screen should be showing.
     */
    fun open(context: Context, maker: Maker): Boolean {
        val page = pageOn(context, maker)
        if (page != null) {
            // Some versions list a page they then refuse to open for another app.
            try {
                context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: SecurityException) {
            } catch (_: ActivityNotFoundException) {
            }
        }
        // open a settings page that may not exist. bold
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return false
    }
}
