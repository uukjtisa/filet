package dev.niccc2007.filet.desktop

import dev.niccc2007.filet.desktop.core.Core
import dev.niccc2007.filet.desktop.core.WindowLife
import dev.niccc2007.filet.desktop.mount.LinuxMounts
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.Mounters
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.mount.ProbeResult
import dev.niccc2007.filet.desktop.window.WindowMain
import kotlin.system.exitProcess

/**
 * Entry point, named by `mainClass` in the build, for both of the tool's processes:
 *  - with nothing: the part that is always there ([Core]), which starts the other;
 *  - `--window`: the window ([WindowMain]), only ever started by the first.
 *
 * And two without either, for a machine with no screen:
 *  - `--headless`: sharing only, owned by [HostMain];
 *  - `--mounts`, `--mount <url> [label]`, `--unmount <where>`: the exact mount path the window uses,
 *    driven from a terminal. Peer discovery hides this machine's own share from itself, so this is
 *    the way to prove mounting against a share served on the same PC.
 */
fun main(args: Array<String>) {
    StartRecord.mainAt = java.time.Instant.now()
    if (WindowLife.WINDOW in args) exitProcess(WindowMain.run())
    if ("--headless" in args) exitProcess(HostMain.run(args))
    mountCommand(args)?.let { exitProcess(it) }

    // One copy per user: a start that finds one running asks it to come forward and ends here. A
    // start with the computer asks nothing.
    val instance = SingleInstance.claim(
        ConfigStore.defaultFile().parent.toFile(),
        if (Autostart.FLAG in args) null else SingleInstance.Ask.SHOW,
    ) ?: exitProcess(0)
    Core(args.toList(), instance).run()
    exitProcess(0)
}

/** Null when [args] is not a mount command; otherwise runs it and returns the exit status. */
private fun mountCommand(args: Array<String>): Int? {
    val m = Mounters.forThisOs()
    fun result(r: MountResult): Int = when (r) {
        is MountResult.Ok -> { println("OK ${r.where}"); 0 }
        is MountResult.Failed -> { println("FAILED${r.code?.let { " ($it)" } ?: ""}: ${r.message}"); 1 }
    }
    return when (args.firstOrNull()) {
        "--mounts" -> {
            m.unavailable()?.let { println("UNAVAILABLE: $it") }
            for (a in m.attached()) {
                val probe = Probe.check(a.target)
                val space = (probe as? ProbeResult.Ok)?.space?.let { Probe.describe(it) } ?: "-"
                println("${a.where}\t${a.target.url}\tconnected=${a.connected}\tanswering=${probe is ProbeResult.Ok}\t$space")
            }
            0
        }
        "--mount" -> {
            val target = args.getOrNull(1)?.let { LinuxMounts.parseUrl(it) }
                ?: run { println("usage: --mount http://host:port/a/CODE/ [label]"); return 2 }
            when (val p = Probe.check(target)) {
                is ProbeResult.Refused -> { println("FAILED (HTTP ${p.status}): ${p.message}"); return 1 }
                ProbeResult.Unreachable -> { println("FAILED: unreachable"); return 1 }
                is ProbeResult.Ok -> p.space?.let { println("share reports ${Probe.describe(it)}") }
            }
            val status = result(m.mount(target, args.getOrNull(2) ?: target.host))
            // A drive this tool makes is up for as long as the command runs.
            if (m.attached().any { it.own }) {
                Runtime.getRuntime().addShutdownHook(Thread { m.close() })
                println("Up until this command is stopped.")
                Thread.sleep(Long.MAX_VALUE)
            }
            status
        }
        "--unmount" -> {
            val where = args.getOrNull(1) ?: run { println("usage: --unmount Z:"); return 2 }
            val a = m.attached().firstOrNull { it.where.equals(where, ignoreCase = true) }
                ?: run { println("OK $where (was not mounted)"); return 0 }
            result(m.unmount(a, force = "--force" in args))
        }
        else -> null
    }
}
