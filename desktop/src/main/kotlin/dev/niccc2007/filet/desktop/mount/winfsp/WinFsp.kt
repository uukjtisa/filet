package dev.niccc2007.filet.desktop.mount.winfsp

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File

/**
 * WinFsp: the driver that lets a program be a disk on Windows.
 * WinFsp - Windows File System Proxy, Copyright (C) Bill Zissimopoulos,
 * https://github.com/winfsp/winfsp, GPLv3 with an exception for free software.
 *
 * Only the few calls a file system needs, from `winfsp.h` 2.1. The DLL is found where its installer
 * says it put it, never on the path.
 */
internal interface WinFsp : Library {
    fun FspVersion(version: IntByReference): Int
    fun FspFileSystemCreate(device: WString, params: Pointer, calls: Pointer, out: PointerByReference): Int
    fun FspFileSystemSetOperationGuardF(fs: Pointer, enter: Pointer?, leave: Pointer?)
    fun FspFileSystemSetMountPoint(fs: Pointer, where: WString): Int
    fun FspFileSystemStartDispatcher(fs: Pointer, threads: Int): Int
    fun FspFileSystemStopDispatcher(fs: Pointer)
    fun FspFileSystemDelete(fs: Pointer)
    /** A `BOOLEAN`, one byte: zero when [buffer] is full. A null [info] ends the listing. */
    fun FspFileSystemAddDirInfo(info: Pointer?, buffer: Pointer, length: Int, used: Pointer): Byte

    // The callbacks, as `FSP_FILE_SYSTEM_INTERFACE` declares them. `BOOLEAN` is one byte and a file
    // context is a pointer-sized number of ours.
    fun interface Volume : Callback { fun callback(fs: Pointer, info: Pointer): Int }
    fun interface SecurityByName : Callback { fun callback(fs: Pointer, name: Pointer, attributes: Pointer?, security: Pointer?, size: Pointer?): Int }
    fun interface Create : Callback {
        fun callback(fs: Pointer, name: Pointer, options: Int, access: Int, attributes: Int, security: Pointer?, allocation: Long, context: Pointer, info: Pointer): Int
    }
    fun interface Open : Callback { fun callback(fs: Pointer, name: Pointer, options: Int, access: Int, context: Pointer, info: Pointer): Int }
    fun interface Overwrite : Callback { fun callback(fs: Pointer, context: Long, attributes: Int, replace: Byte, allocation: Long, info: Pointer): Int }
    fun interface Cleanup : Callback { fun callback(fs: Pointer, context: Long, name: Pointer?, flags: Int) }
    fun interface Close : Callback { fun callback(fs: Pointer, context: Long) }
    fun interface Read : Callback { fun callback(fs: Pointer, context: Long, buffer: Pointer, offset: Long, length: Int, done: Pointer): Int }
    fun interface Write : Callback {
        fun callback(fs: Pointer, context: Long, buffer: Pointer, offset: Long, length: Int, toEnd: Byte, constrained: Byte, done: Pointer, info: Pointer): Int
    }
    /** Flush and GetFileInfo. */
    fun interface Info : Callback { fun callback(fs: Pointer, context: Long, info: Pointer): Int }
    fun interface Basic : Callback {
        fun callback(fs: Pointer, context: Long, attributes: Int, created: Long, accessed: Long, written: Long, changed: Long, info: Pointer): Int
    }
    fun interface Size : Callback { fun callback(fs: Pointer, context: Long, size: Long, allocation: Byte, info: Pointer): Int }
    fun interface CanDelete : Callback { fun callback(fs: Pointer, context: Long, name: Pointer): Int }
    fun interface Rename : Callback { fun callback(fs: Pointer, context: Long, from: Pointer, to: Pointer, replace: Byte): Int }
    fun interface Security : Callback { fun callback(fs: Pointer, context: Long, security: Pointer?, size: Pointer): Int }
    fun interface ReadDirectory : Callback {
        fun callback(fs: Pointer, context: Long, pattern: Pointer?, marker: Pointer?, buffer: Pointer, length: Int, done: Pointer): Int
    }

    companion object {
        // wow6432node. i'm not explaining that
        private const val KEY = "SOFTWARE\\WOW6432Node\\WinFsp"

        /** The installed DLL for this process, or null when WinFsp isn't installed. */
        fun dll(): File? = runCatching {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_LOCAL_MACHINE, KEY, "InstallDir")) return null
            val dir = Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE, KEY, "InstallDir")
            val arch = if (System.getProperty("os.arch").orEmpty().contains("aarch64")) "a64" else "x64"
            File(dir, "bin\\winfsp-$arch.dll").takeIf { it.isFile }
        }.getOrNull()

        @Volatile private var loaded: WinFsp? = null

        /** The library, loaded once, or null while WinFsp isn't installed or won't load. */
        fun load(): WinFsp? = loaded ?: synchronized(this) {
            loaded ?: dll()?.let { f ->
                runCatching { Native.load(f.path, WinFsp::class.java) }.getOrNull()
                    ?.takeIf { runCatching { it.FspVersion(IntByReference()) == Nt.OK }.getOrDefault(false) }
                    ?.also { loaded = it }
            }
        }
    }
}
