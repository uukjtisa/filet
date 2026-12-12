package dev.niccc2007.filet.vfs.provider.elevated

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager

/**
 * An app's sizes from Android's storage stats, which Filet may read once Elevated access's service
 * has given it the usage-stats right. Here with the other storage reads (R3).
 */
object AppStats {
    /** The app's cache in bytes, or null when Filet may not read it. */
    fun cacheBytes(context: Context, pkg: String): Long? = runCatching {
        context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle()).cacheBytes
    }.getOrNull()

    /** What Clear data deletes: the app's data, its cache included, in bytes; null when unreadable. */
    fun dataBytes(context: Context, pkg: String): Long? = runCatching {
        context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle()).dataBytes
    }.getOrNull()
}
