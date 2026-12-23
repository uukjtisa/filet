package dev.niccc2007.filet.elevated

import dev.niccc2007.filet.vfs.elevated.ElevatedWire
import dev.niccc2007.filet.vfs.provider.elevated.ElevatedClient

/**
 * Going back a version through Elevated access, and undoing an update.
 *
 * Each phone gets the best way it has ([way]):
 * - the installed app is debuggable: `-d`, its data kept;
 * - Android 10 to 13, for any app: the same `-d`, which those versions take from the shell user, data
 *   kept. Checked on a retail Android 12 phone, 2026-12-22, with an app that isn't debuggable: files,
 *   preferences, Keystore keys, permissions and channels all kept. `pm`'s help says "debuggable
 *   packages only", and this went by it until then. Read from Android's source for 10, 11 and 13; a
 *   maker can differ, so a refusal is an answer and not a fault: nothing has changed, and the
 *   question about deleting the data is asked then. The newer version is saved as a file first;
 * - root: its data is copied aside, the app is uninstalled, the older one installed and the data put
 *   back with the new app's owner and SELinux labels (as Neo Backup restores). An older version may
 *   not read data a newer one wrote; the question says so;
 * - otherwise: uninstall, then install; its data goes, and the question says that first.
 *
 * Separately, an update Filet installs through Elevated access keeps Android's rollback
 * (`--enable-rollback`), and Undo update puts the version before it back with its data as it was
 * before the update ([Rollback]). Checked on a retail Android 12 phone, 2026-12-13.
 */
object Downgrade {

    enum class Way { KEEP_DATA_DEBUGGABLE, KEEP_DATA_SHELL, KEEP_DATA_ROOT, LOSE_DATA }

    // the docs said no. the phone said yes
    fun way(installedDebuggable: Boolean, root: Boolean, sdk: Int): Way = when {
        installedDebuggable -> Way.KEEP_DATA_DEBUGGABLE
        root -> Way.KEEP_DATA_ROOT
        sdk in 29..33 -> Way.KEEP_DATA_SHELL
        else -> Way.LOSE_DATA
    }

    /**
     * Whether going back would keep the app's data if Elevated access were on, for a question that is
     * about to say it goes. [rooted]: the phone can run Elevated access as root.
     */
    fun worthSetup(elevated: Boolean, installedDebuggable: Boolean, rooted: Boolean, sdk: Int): Boolean =
        !elevated && way(installedDebuggable, rooted, sdk) != Way.LOSE_DATA

    /** Whether only root would keep it: Elevated access from Wi-Fi or a PC would change nothing. */
    fun onlyRoot(installedDebuggable: Boolean, sdk: Int): Boolean = way(installedDebuggable, root = false, sdk) == Way.LOSE_DATA

    /** Whether installing [apkVersion] over [installedVersion] is going back. Equal is a reinstall. */
    fun isOlder(apkVersion: Long, installedVersion: Long?): Boolean = installedVersion != null && apkVersion < installedVersion

    /** Whether an install is an update worth keeping a rollback for: only a newer version over an installed one. */
    fun keepsRollback(apkVersion: Long, installedVersion: Long?): Boolean = installedVersion != null && apkVersion > installedVersion

    /** `pm install-create`'s line: replace, plus rollback for an update, plus `-d` to go back keeping data. */
    fun createArgs(rollback: Boolean, downgrade: Boolean): List<String> = buildList {
        add("pm"); add("install-create"); add("-r")
        if (rollback) add("--enable-rollback")
        if (downgrade) add("-d")
    }

    // don't let anyone put a semicolon in here
    private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

    fun safePackage(pkg: String): Boolean = PACKAGE.matches(pkg)

    /** Where root keeps an app's data and APKs while it goes back a version. */
    fun keepDir(pkg: String) = "/data/local/tmp/filet-keep/$pkg"

    /**
     * Before the uninstall: the app's APKs copied aside (so a version that won't install can be
     * swapped back for the one there was), and with root its data. Internal data (CE, DE) is copied,
     * so a failure before the uninstall leaves the app as it was; Android/data and obb, which can be
     * gigabytes, are moved and moved back by [putBackScript] or [undoKeepScript]. Prints "kept".
     */
    fun keepScript(pkg: String, data: Boolean): String {
        require(safePackage(pkg)) { "bad package" }
        val k = keepDir(pkg)
        val apks = "set -e; rm -rf $k; mkdir -p $k/apk; " +
            "for a in \$(pm path $pkg | sed 's/^package://'); do cp \"\$a\" $k/apk/; done; "
        val rest = if (!data) "" else
            "if [ -d /data/data/$pkg ]; then cp -a /data/data/$pkg $k/ce; fi; " +
                "if [ -d /data/user_de/0/$pkg ]; then cp -a /data/user_de/0/$pkg $k/de; fi; " +
                "if [ -d /data/media/0/Android/data/$pkg ]; then mv /data/media/0/Android/data/$pkg $k/ext; fi; " +
                "if [ -d /data/media/0/Android/obb/$pkg ]; then mv /data/media/0/Android/obb/$pkg $k/obb; fi; "
        return apks + rest + "echo kept"
    }

    /** Root, when the uninstall itself failed: Android/data and obb go back where they were. */
    fun undoKeepScript(pkg: String): String {
        require(safePackage(pkg)) { "bad package" }
        val k = keepDir(pkg)
        return "if [ -d $k/ext ]; then mv $k/ext /data/media/0/Android/data/$pkg; fi; " +
            "if [ -d $k/obb ]; then mv $k/obb /data/media/0/Android/obb/$pkg; fi; rm -rf $k; echo undone"
    }

    /**
     * Root, after the older version is installed: the kept data into the new app's folders, owned
     * by its new uid (the cache folders by its cache group, Android/data by ext_data_rw 1078, obb by
     * ext_obb_rw 1079, as Android makes them), labelled again for SELinux, and the copy removed.
     */
    fun putBackScript(pkg: String): String {
        require(safePackage(pkg)) { "bad package" }
        val k = keepDir(pkg)
        val ce = "/data/data/$pkg"
        val de = "/data/user_de/0/$pkg"
        val ext = "/data/media/0/Android/data/$pkg"
        val obb = "/data/media/0/Android/obb/$pkg"
        return "set -e; uid=\$(stat -c %u $ce); cg=\$(stat -c %g $ce/cache 2>/dev/null || echo \$uid); " +
            "if [ -d $k/ce ]; then rm -rf $ce/* $ce/.[!.]* 2>/dev/null || true; cp -a $k/ce/. $ce/; " +
            "chown -R \$uid:\$uid $ce; for c in cache code_cache; do if [ -d $ce/\$c ]; then chown -R \$uid:\$cg $ce/\$c; fi; done; restorecon -RF $ce; fi; " +
            "if [ -d $k/de ] && [ -d $de ]; then rm -rf $de/* $de/.[!.]* 2>/dev/null || true; cp -a $k/de/. $de/; " +
            "chown -R \$uid:\$uid $de; for c in cache code_cache; do if [ -d $de/\$c ]; then chown -R \$uid:\$cg $de/\$c; fi; done; restorecon -RF $de; fi; " +
            "if [ -d $k/ext ]; then rm -rf $ext; mv $k/ext $ext; chown -R \$uid:1078 $ext; restorecon -RF $ext; fi; " +
            "if [ -d $k/obb ]; then rm -rf $obb; mv $k/obb $obb; chown -R \$uid:1079 $obb; restorecon -RF $obb; fi; " +
            "rm -rf $k; echo restored"
    }

    /** Root, when the older version wouldn't install: the APKs kept by [keepScript], put back as one install. */
    fun reinstallKeptScript(pkg: String): String {
        require(safePackage(pkg)) { "bad package" }
        val k = keepDir(pkg)
        return "set -e; s=\$(pm install-create -r | sed 's/.*\\[\\([0-9]*\\)\\].*/\\1/'); i=0; " +
            "for a in $k/apk/*.apk; do pm install-write \$s \$i.apk \"\$a\"; i=\$((i+1)); done; pm install-commit \$s"
    }

    /** One rollback Android keeps: an update of [pkg] from version code [from], back to [to]. */
    data class Rollback(val id: Int, val pkg: String, val from: Long, val to: Long)

    /** [ElevatedWire.RollbackOp.LIST]'s answer, read. Lines that don't parse are skipped. */
    fun rollbacks(said: String): List<Rollback> = said.lineSequence().mapNotNull { line ->
        val p = line.trim().split(' ')
        if (p.size != 4) return@mapNotNull null
        Rollback(p[0].toIntOrNull() ?: return@mapNotNull null, p[1], p[2].toLongOrNull() ?: return@mapNotNull null, p[3].toLongOrNull() ?: return@mapNotNull null)
    }.toList()

    /** The rollback that undoes [pkg]'s update, if Android keeps one. */
    fun rollbackFor(client: ElevatedClient, pkg: String): Rollback? =
        runCatching { rollbacks(client.rollback(ElevatedWire.RollbackOp.LIST)) }.getOrNull()?.firstOrNull { it.pkg == pkg }

    /** Undo [rollback]'s update. Null when it worked, else why. */
    fun undo(client: ElevatedClient, rollback: Rollback): String? {
        val said = runCatching { client.rollback(ElevatedWire.RollbackOp.COMMIT, rollback.id.toString()) }
            .getOrElse { return it.message ?: "Elevated access didn't answer" }
        return if (said == "ok") null else said.removePrefix("error: ")
    }
}
