package dev.niccc2007.filet.vfs.elevated

/**
 * The one shell line that starts Elevated access's service, the same from every starter: Filet
 * over its own Wireless debugging, root, and Filet Desktop over USB.
 *
 * The service is a class in Filet's own APK run by `app_process` as whoever runs the line (the
 * shell user over adb, root under su). It is put in the background in a subshell, so the line
 * returns at once and the service outlives the adb connection that started it, which Filet closes
 * and switches off straight after.
 */
object ElevatedStart {
    const val SERVER_CLASS = "dev.niccc2007.filet.vfs.provider.elevated.ElevatedServer"
    const val LOG = "/data/local/tmp/filet-elevated.log"

    enum class Source(val word: String) { WIRELESS("wireless"), USB("usb"), ROOT("root") }

    /**
     * The one start line, for every route.
     *
     * It waits for the service's first line ([STARTED], printed once it has its own session)
     * before the shell ends, up to ten seconds. Bug identified here: a shell that ended at once
     * took the service down with it when the adb session closed, on adb from a PC and from
     * Filet's own Wireless debugging alike, whatever the backgrounding (nohup and setsid did not
     * help); a service that has come up survives the session closing.
     */
    fun command(apkPath: String, pkg: String, source: Source): String {
        require(apkPath.startsWith("/") && !apkPath.contains('\'')) { "bad apk path" }
        require(pkg.matches(Regex("[A-Za-z0-9_.]+"))) { "bad package" }
        // huawei kills it so we start it again. all day
        return "rm -f $LOG; (CLASSPATH='$apkPath' nohup /system/bin/app_process /system/bin --nice-name=filet_elevated " +
            "$SERVER_CLASS '$pkg' '${source.word}' </dev/null >$LOG 2>&1 &) ; " +
            "i=0; while [ \$i -lt 100 ] && ! grep -qE '$STARTED|Exception|Error' $LOG 2>/dev/null; do sleep 0.1; i=\$((i+1)); done; " +
            "echo filet-elevated-started"
    }

    /** What the service prints first, once it has its own session; the start line waits for it. */
    const val STARTED = "filet-elevated:"

    /** The line it prints once it serves. */
    const val RUNNING = "filet-elevated: running"

    /** The line it prints when it ends on purpose: told to stop, or Filet was uninstalled. */
    const val STOPPED = "filet-elevated: stopped"

    /**
     * Whether the service was killed rather than stopped, from its [log]: it got as far as
     * running and never said it stopped. Bug identified here: everything started over adb lives in
     * adbd's process group, and Android kills that group whenever adbd restarts, which on some
     * phones is every replug or USB mode change (Huawei) and on all of them is turning USB debugging
     * off. A service that was killed was still wanted, so it is started again; one that was stopped
     * stays stopped. The log is rewritten at each start, so a failed start never reads as killed.
     */
    fun killed(log: String): Boolean =
        log.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }?.startsWith(RUNNING) == true

    /** The APK path out of `pm path <pkg>`'s answer: its base APK. */
    fun apkFrom(pmPath: String): String? =
        pmPath.lineSequence().map { it.trim() }.filter { it.startsWith("package:") }
            .map { it.removePrefix("package:") }
            .firstOrNull { it.endsWith("/base.apk") }
            ?: pmPath.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("package:") }?.removePrefix("package:")

    /** The uid out of `cmd package list packages -U <pkg>`'s answer, for exactly [pkg]. */
    fun uidFrom(listing: String, pkg: String): Int? =
        listing.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("package:$pkg ") }
            ?.substringAfter("uid:")?.trim()?.substringBefore(',')?.substringBefore(' ')?.toIntOrNull()
}
