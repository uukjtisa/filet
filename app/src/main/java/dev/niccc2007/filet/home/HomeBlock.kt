package dev.niccc2007.filet.home

import dev.niccc2007.filet.vfs.provider.VolumeAncestors

/**
 * Which folders "Never show this folder again" refuses: any whose blocking would hide a whole
 * volume from Home, or more.
 *
 * Bug identified here: the guard refused `/` and a name with no folder in it, and let `/storage`
 * and `/storage/emulated` through, each of which hides every file on the phone; and a file lying
 * at the top of Internal storage offered to block "0", which is Internal storage itself. With Up
 * reaching the folders above the volumes, a pick could land on any of them.
 */
object HomeBlock {

    fun refuses(path: String): Boolean {
        val p = path.trimEnd('/')
        if (p.isBlank() || p.count { it == '/' } == 0) return true
        // The folders above and outside the volumes, and a volume's own top (its parent is above).
        if (VolumeAncestors.outsideVolumes(p)) return true
        return VolumeAncestors.outsideVolumes(p.substringBeforeLast('/').ifEmpty { "/" })
    }
}
