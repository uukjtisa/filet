package dev.niccc2007.filet.vfs.provider

/**
 * Where Android keeps its own folders, for listing a system folder that Android refuses to list.
 *
 * Bug identified here: Up from Internal storage reached `/`, and `/` listed only `storage`. Android
 * refuses the listing of `/` (and of `/data`, `/dev`, `/sys`, `/cache` and others) to every app,
 * so the only names Filet knew there were the steps down to the volumes ([VolumeAncestors]). The
 * folders themselves are not hidden, though: asking whether `/system` exists is allowed even where
 * reading `/` is not. So a refused system folder is listed by the names Android's layout puts in
 * it, and each name is shown only when that check finds it on this phone. Archive managers that
 * climb to `/` do the same; it is the only way to show `/` to an app.
 *
 * The map is Android's own layout (AOSP, Android 8 to 15), written once here. A name that a
 * phone does not have is simply not shown, so listing one too many costs nothing; a folder that
 * is missing from the map is missing from `/` on every phone, so add it here.
 *
 * Deliberately absent: `/sdcard`, a link back into Internal storage. Opened through that name,
 * every file of Internal storage would sit at a second path that is not under any volume, and
 * sizes, write checks and the drive rows would all take it for system space.
 *
 * Pure over path strings, so it is tested on a plain JVM.
 */
object SystemFolders {

    /** The names Android's layout puts directly inside [dir], in the map's order. Empty when none. */
    fun childrenOf(dir: String): List<String> = byParent[dir.trimEnd('/').ifEmpty { "/" }].orEmpty()

    private val byParent: Map<String, List<String>> by lazy {
        val out = LinkedHashMap<String, LinkedHashSet<String>>()
        for (line in KNOWN.lineSequence()) {
            val path = line.trim().trimEnd('/')
            if (path.isEmpty() || !path.startsWith("/")) continue
            // Every folder on the way down is a child of the one above it, so a deep entry
            // carries its own parents and no line has to repeat them.
            var child = path
            // walk up. note every folder on the way
            while (child.isNotEmpty()) {
                val parent = child.substringBeforeLast('/').ifEmpty { "/" }
                out.getOrPut(parent) { LinkedHashSet() } += child.substringAfterLast('/')
                if (parent == "/") break
                child = parent
            }
        }
        out.mapValues { it.value.toList() }
    }

    private const val KNOWN = """
/acct
/apex/com.android.adbd
/apex/com.android.art
/apex/com.android.conscrypt
/apex/com.android.i18n
/apex/com.android.media
/apex/com.android.media.swcodec
/apex/com.android.os.statsd
/apex/com.android.runtime
/apex/com.android.tzdata
/bin
/bugreports
/cache
/config
/d
/data/anr
/data/app
/data/dalvik-cache
/data/data
/data/local/tmp
/data/media
/data/misc
/data/system
/data/tombstones
/data/user/0
/data/user_de/0
/data/vendor
/data_mirror
/debug_ramdisk
/dev/binder
/dev/block
/dev/input
/dev/null
/dev/pts
/dev/random
/dev/socket
/dev/urandom
/dev/zero
/etc
/linkerconfig
/lost+found
/metadata
/mnt/androidwritable
/mnt/appfuse
/mnt/asec
/mnt/expand
/mnt/installer
/mnt/media_rw
/mnt/obb
/mnt/pass_through
/mnt/runtime
/mnt/secure
/mnt/user
/mnt/vendor
/odm/app
/odm/bin
/odm/etc
/odm/firmware
/odm/lib
/odm/lib64
/odm/overlay
/odm_dlkm
/oem
/postinstall
/proc
/product/app
/product/etc
/product/fonts
/product/lib
/product/lib64
/product/media
/product/overlay
/product/priv-app
/second_stage_resources
/storage/emulated
/storage/self
/sys/block
/sys/bus
/sys/class
/sys/dev
/sys/devices
/sys/firmware
/sys/fs
/sys/kernel
/sys/module
/sys/power
/system/apex
/system/app
/system/bin
/system/etc
/system/fonts
/system/framework
/system/lib
/system/lib64
/system/priv-app
/system/product
/system/system_ext
/system/usr
/system/vendor
/system/xbin
/system/build.prop
/system_ext/app
/system_ext/bin
/system_ext/etc
/system_ext/framework
/system_ext/lib
/system_ext/lib64
/system_ext/priv-app
/vendor/app
/vendor/bin
/vendor/etc
/vendor/firmware
/vendor/framework
/vendor/lib
/vendor/lib64
/vendor/overlay
/vendor/build.prop
/vendor_dlkm
"""
}
