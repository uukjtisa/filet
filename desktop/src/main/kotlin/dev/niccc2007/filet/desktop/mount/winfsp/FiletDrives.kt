package dev.niccc2007.filet.desktop.mount.winfsp

import dev.niccc2007.filet.desktop.ConfigStore
import dev.niccc2007.filet.desktop.mount.Attached
import dev.niccc2007.filet.desktop.mount.DavTarget
import dev.niccc2007.filet.desktop.mount.MountResult
import dev.niccc2007.filet.desktop.mount.WinNetErrors
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The drives this tool makes itself, through WinFsp.
 *
 * They are better than Windows' own WebDAV drives in four ways a copy meets: they show the phone's
 * space and not C:'s, nothing goes through C: on its way, a file may be larger than 4 GB, and a
 * connection that drops for a moment is picked up instead of ending the copy. They cost one thing:
 * they are here while the tool runs, and come back with it.
 */
internal class FiletDrives(private val dir: File = ConfigStore.defaultFile().toFile().resolveSibling("drives")) {

    private class Own(val volume: WinFspVolume, val client: DavClient, @Volatile var attached: Attached)

    private val drives = ConcurrentHashMap<Char, Own>()

    /** An edit that couldn't be sent: the file's name and where it was kept. */
    @Volatile var onUnsent: (name: String, kept: File) -> Unit = { _, _ -> }

    /** Each block a drive reads or writes: the drive's letter and name, the file's name, how much, and whether it went out. */
    @Volatile var onBytes: (where: String, label: String, name: String, bytes: Int, out: Boolean) -> Unit = { _, _, _, _, _ -> }

    private val clock = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "filet-drive-rest").apply { isDaemon = true } }

    init {
        // Copies a crash left behind. An edit that couldn't be sent is in "unsent", and stays.
        dir.listFiles { f -> f.name.startsWith("edit-") && f.name.endsWith(".part") }?.forEach { it.delete() }
        clock.scheduleWithFixedDelay({ for (d in drives.values) runCatching { d.volume.drive.rest() } }, 5, 5, TimeUnit.SECONDS)
    }

    /** Whether the driver is here. */
    val ready: Boolean get() = WinFsp.load() != null

    fun attached(): List<Attached> = drives.values.map { it.attached }

    fun mount(target: DavTarget, label: String, letter: Char): MountResult {
        val lib = WinFsp.load() ?: return MountResult.Failed("WinFsp isn't installed.")
        val client = DavClient(target)
        client.onBytes = { rel, n, out -> onBytes("$letter:", label, rel.trimEnd('/').substringAfterLast('/'), n, out) }
        val drive = PhoneDrive(client, dir, onUnsent = { n, f -> onUnsent(n, f) })
        val prefix = DriveNames.prefix(label, drives.values.map { it.volume.prefix }.toSet())
        val volume = WinFspVolume(lib, drive, prefix, label)
        volume.start(letter)?.let { return MountResult.Failed("Windows wouldn't make the drive (%08x).".format(it), it) }
        val a = Attached(target.bare(), "$letter:", remote = "\\" + prefix, own = true)
        drives[letter] = Own(volume, client, a)
        return MountResult.Ok(a.where)
    }

    fun unmount(letter: Char, force: Boolean): MountResult {
        val d = drives[letter] ?: return MountResult.Ok("$letter:")
        if (!force && d.volume.drive.busy > 0) {
            return MountResult.Failed(WinNetErrors.message(WinNetErrors.OPEN_FILES), WinNetErrors.OPEN_FILES, canForce = true)
        }
        drives.remove(letter)
        d.volume.stop()
        return MountResult.Ok("$letter:")
    }

    /** Point the drive on [letter] at where its phone is now. Copies that are waiting for it carry on. */
    fun retarget(letter: Char, target: DavTarget): Boolean {
        val d = drives[letter] ?: return false
        val old = d.client.target
        d.client.target = if (target.user.isEmpty()) target.copy(user = old.user, password = old.password) else target
        d.attached = d.attached.copy(target = target.bare())
        d.volume.drive.look()
        return true
    }

    fun relabel(letter: Char, label: String) { drives[letter]?.volume?.label = label }

    fun close() { for (l in drives.keys.toList()) unmount(l, force = true) }
}
