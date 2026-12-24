package dev.niccc2007.filet.desktop.mount

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import com.sun.jna.platform.win32.Mpr
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.Winnetwk
import com.sun.jna.ptr.IntByReference
import dev.niccc2007.filet.desktop.mount.winfsp.FiletDrives
import dev.niccc2007.filet.desktop.mount.winfsp.WinFsp
import dev.niccc2007.filet.desktop.mount.winfsp.WinFspSetup
import java.io.File

/**
 * Windows: a drive letter, made by this tool ([FiletDrives]) when WinFsp is on the PC, and through
 * the WebDAV redirector, via `mpr.dll`, when it isn't.
 *
 * Decision: the tool's own drive is the one to have, because of what the redirector does to a copy.
 * It shows C:'s free space as the phone's (by design, Microsoft KB 2386902), puts every file on C:
 * before sending it, stops at 4 GB, and gives a whole copy up when one connection drops. The
 * redirector stays for a PC whose owner won't have a driver, and what follows is about it.
 *
 * Decision: `WNetAddConnection3` rather than `WNetAddConnection2`. They are the same call - the
 * documentation defines 2 as 3 without an owner window - and `jna-platform` binds 3 and not 2, so
 * using 3 with a null owner keeps every native signature out of this repository. Never `net use`:
 * see [WinNetErrors] for why a localised console message cannot be branched on.
 *
 * `CONNECT_UPDATE_PROFILE` makes the mapping persistent, so Windows itself reattaches it at login.
 * That is the whole of "remembers it and reattaches" on this platform, and it is why [attached]
 * reads the OS's own list instead of a file of this tool's.
 */
class WindowsMounter internal constructor(private val drives: FiletDrives = FiletDrives()) : Mounter {
    constructor() : this(FiletDrives())

    override val platform = Platform.WINDOWS

    /** Whether this PC has what Filet's own drives need. */
    val hasDriver: Boolean get() = drives.ready

    /** Whether [installDriver] has anything to install: the packaged app has, a jar has not. */
    val canInstallDriver: Boolean get() = WinFspSetup.bundled() != null

    /** Windows asks once. Blocking; whether the driver is here afterwards. */
    fun installDriver(): Boolean = hasDriver || WinFspSetup.bundled()?.let { WinFspSetup.install(it) } == true

    /** Told of an edit that couldn't be sent, and where it was kept. */
    fun onUnsent(tell: (name: String, kept: File) -> Unit) { drives.onUnsent = tell }

    /** Told of each block this tool's own drives read or write. Windows' own drives go past it. */
    fun onBytes(tell: (where: String, label: String, name: String, bytes: Int, out: Boolean) -> Unit) { drives.onBytes = tell }

    override fun unavailable(): String? = if (hasDriver) null else when (WebClientLimit.read()) {
        WebClientLimit.Verdict.NoWebClient ->
            "This Windows has no WebClient service, which is what mounts WebDAV. On Windows Server, add the WebDAV Redirector feature."
        else -> null
    }

    override fun attached(): List<Attached> {
        val own = drives.attached()
        val letters = own.map { it.where }.toSet()
        return (own + redirected().filter { it.where !in letters }).sortedBy { it.where }
    }

    private fun redirected(): List<Attached> {
        val connected = enumerate(RESOURCE_CONNECTED)
        val remembered = enumerate(RESOURCE_REMEMBERED)
        val live = connected.mapNotNull { DriveLetters.letterOf(it.first) }.toSet()
        // A remembered mapping that is not also connected is one whose server has gone: Windows
        // keeps it, Explorer draws it with a red cross, and it still holds its letter.
        // Parsed before the duplicates go, not after: a connected drive and its remembered entry
        // share a letter but not a spelling (see `DavTarget.parseUnc`), and dropping the second
        // copy first threw away the one spelling that could be read.
        return (connected + remembered)
            .mapNotNull { (local, remote) ->
                val letter = DriveLetters.letterOf(local) ?: return@mapNotNull null
                val target = remote?.let { DavTarget.parseUnc(it) } ?: return@mapNotNull null
                Attached(target, "$letter:", connected = letter in live, remote = remote)
            }
            .distinctBy { it.where }
    }

    /** Every letter taken: drives that exist, and remembered mappings that currently do not. */
    fun takenLetters(): Set<Char> =
        File.listRoots().mapNotNull { DriveLetters.letterOf(it.path) }.toSet() +
            (enumerate(RESOURCE_CONNECTED) + enumerate(RESOURCE_REMEMBERED)).mapNotNull { DriveLetters.letterOf(it.first) }

    override fun mount(target: DavTarget, label: String, letter: Char?): MountResult {
        // Already mapped - a second mapping of the same share on another letter is never wanted,
        // and the redirector would happily make one.
        attached().firstOrNull { it.target.sameShare(target) }?.let { relabel(it, label); return MountResult.Ok(it.where) }

        val taken = takenLetters()
        val chosen = if (letter == null) {
            DriveLetters.pick(taken) ?: return MountResult.Failed("Every drive letter from D: to Z: is in use. Disconnect one first.")
        } else {
            letter.uppercaseChar().takeIf { it in DriveLetters.CANDIDATES && it !in taken }
                ?: return MountResult.Failed("${letter.uppercaseChar()}: is already in use. Pick another letter.")
        }
        val local = "$chosen:"
        if (hasDriver) {
            val made = drives.mount(target, label, chosen)
            if (made is MountResult.Ok) {
                drives.attached().firstOrNull { it.where == local }?.let { relabel(it, label) }
                return made
            }
            // A driver that is here and won't work: Windows' own way still might.
        }
        val res = Winnetwk.NETRESOURCE().apply {
            dwType = Winnetwk.RESOURCETYPE.RESOURCETYPE_DISK
            lpLocalName = local
            lpRemoteName = target.unc
            lpProvider = null
        }
        // The share is selected by the code in the path; a user and password go along only for a
        // share that asks for a sign-in on top of it, and are null otherwise. Not
        // CONNECT_INTERACTIVE, so Windows never puts up a credential prompt of its own.
        val user = target.user.takeIf { it.isNotEmpty() }
        val rc = Mpr.INSTANCE.WNetAddConnection3(
            null, res, user?.let { target.password }, user, Winnetwk.ConnectFlag.CONNECT_UPDATE_PROFILE,
        )
        if (rc != WinNetErrors.NO_ERROR) return MountResult.Failed(WinNetErrors.message(rc), rc)
        // The name is cosmetic: a mount that worked is not reported as failed because of it.
        relabel(Attached(target, local, remote = target.unc), label)
        return MountResult.Ok(local)
    }

    /**
     * Name the drive in Explorer through `_LabelFromReg`; see [ExplorerLabel].
     *
     * The value lives on after an unmount, so mounting the same share again brings its name back
     * even before this sets it.
     */
    override fun relabel(mount: Attached, label: String): MountResult {
        if (mount.own) DriveLetters.letterOf(mount.where)?.let { drives.relabel(it, label) }
        val remote = mount.remote ?: mount.target.unc
        val stored = (if (mount.own) listOf(ExplorerLabel.keyFor(remote)) else ExplorerLabel.keysFor(remote)).map { key ->
            val path = ExplorerLabel.PARENT + "\\" + key
            runCatching {
                if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path)) {
                    Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, ExplorerLabel.PARENT, key)
                }
                Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, path, ExplorerLabel.VALUE, label)
            }
        }
        if (stored.all { it.isFailure }) return MountResult.Failed("Windows would not store the name for ${mount.where}.")
        // Explorer caches drive names; this asks it to read this one again.
        runCatching {
            ShellNotify.INSTANCE.SHChangeNotify(SHCNE_UPDATEITEM, SHCNF_PATHW, WString("${mount.where}\\"), null)
            ShellNotify.INSTANCE.SHChangeNotify(SHCNE_UPDATEDIR, SHCNF_PATHW, WString("${mount.where}\\"), null)
        }
        return MountResult.Ok(mount.where)
    }

    override fun retarget(mount: Attached, target: DavTarget): Boolean =
        mount.own && DriveLetters.letterOf(mount.where)?.let { drives.retarget(it, target) } == true

    override fun close() = drives.close()

    override fun unmount(mount: Attached, force: Boolean): MountResult {
        if (mount.own) {
            val letter = DriveLetters.letterOf(mount.where) ?: return MountResult.Ok(mount.where)
            return drives.unmount(letter, force).also { if (it is MountResult.Ok) notifyExplorer(mount.where) }
        }
        // A drive whose server has gone has no open files worth protecting, and without force
        // the redirector waits on it.
        val rc = Mpr.INSTANCE.WNetCancelConnection2(
            mount.where, Winnetwk.ConnectFlag.CONNECT_UPDATE_PROFILE, force || !mount.connected,
        )
        when (rc) {
            WinNetErrors.NO_ERROR, WinNetErrors.NOT_CONNECTED -> Unit
            WinNetErrors.OPEN_FILES, WinNetErrors.DEVICE_IN_USE ->
                return MountResult.Failed(WinNetErrors.message(WinNetErrors.OPEN_FILES), rc, canForce = true)
            else -> return MountResult.Failed(WinNetErrors.message(rc), rc)
        }
        // Bug identified here: an inactive remembered drive stayed in Explorer after Unmount.
        // For a drive that is remembered but not connected, the cancel answers NOT_CONNECTED and
        // leaves the persistent entry in place - the one `CONNECT_UPDATE_PROFILE` wrote when it
        // was mounted, kept under HKCU\Network\<letter>. NOT_CONNECTED was taken as success
        // without looking, so the window said the drive was gone while Windows still drew it.
        // The entry is now removed directly, which is what `net use /delete` does for an
        // Unavailable drive, and the outcome is read back from Windows' own list.
        DriveLetters.letterOf(mount.where)?.let { forgetRemembered(it) }
        notifyExplorer(mount.where)
        val still = attached().any { it.where.equals(mount.where, ignoreCase = true) }
        return if (!still) MountResult.Ok(mount.where)
        else MountResult.Failed("Windows still lists ${mount.where} after disconnecting it. Signing out and back in clears it.", rc)
    }

    private fun forgetRemembered(letter: Char) {
        runCatching {
            if (Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, "Network\\$letter")) {
                Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, "Network", letter.toString())
            }
        }
    }

    /** Tells Explorer the drive went, or it keeps drawing the icon until it next refreshes. */
    private fun notifyExplorer(where: String) {
        runCatching { ShellNotify.INSTANCE.SHChangeNotify(SHCNE_DRIVEREMOVED, SHCNF_PATHW, WString("$where\\"), null) }
    }

    /** `SHChangeNotify`, which `jna-platform` does not bind. */
    private interface ShellNotify : StdCallLibrary {
        fun SHChangeNotify(eventId: Int, flags: Int, item1: WString?, item2: Pointer?)

        companion object {
            val INSTANCE: ShellNotify = Native.load("shell32", ShellNotify::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    /** (local name, remote name) for every disk connection in [scope]. Empty on any failure. */
    private fun enumerate(scope: Int): List<Pair<String?, String?>> {
        val handle = WinNT.HANDLEByReference()
        if (Mpr.INSTANCE.WNetOpenEnum(scope, Winnetwk.RESOURCETYPE.RESOURCETYPE_DISK, 0, null, handle) != 0) return emptyList()
        val out = ArrayList<Pair<String?, String?>>()
        try {
            val buf = Memory(BUFFER.toLong())
            val stride = Winnetwk.NETRESOURCE().size()
            // ask windows for its drives one by one
            while (true) {
                val count = IntByReference(-1)
                val size = IntByReference(BUFFER)
                val rc = Mpr.INSTANCE.WNetEnumResource(handle.value, count, buf, size)
                if (rc != 0) break // ERROR_NO_MORE_ITEMS (259) is the normal end
                for (i in 0 until count.value) {
                    val r = Winnetwk.NETRESOURCE(buf.share(i.toLong() * stride)).also { it.read() }
                    out += r.lpLocalName to r.lpRemoteName
                }
            }
        } finally {
            Mpr.INSTANCE.WNetCloseEnum(handle.value)
        }
        return out
    }

    private companion object {
        const val RESOURCE_CONNECTED = 1
        const val RESOURCE_REMEMBERED = 3
        const val BUFFER = 16 * 1024
        const val SHCNE_DRIVEREMOVED = 0x00000080
        const val SHCNE_UPDATEDIR = 0x00001000
        const val SHCNE_UPDATEITEM = 0x00002000
        const val SHCNF_PATHW = 0x0005
    }
}
