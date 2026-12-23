package dev.niccc2007.filet.apk

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * ARSCLib, one use at a time.
 *
 * Bug identified here: it decodes every string through three `CharsetDecoder`s kept in static
 * fields, and a decoder may serve one thread only. An APK screen reads its app for the icon, the
 * facts and the pieces at once, so two threads met in one decoder; Android's decoder is native, and
 * it did not throw but ended the process, with nothing for Filet to show. Opening a bundle made of
 * many APKs did it nearly every time.
 *
 * So everything that has the library read or write strings (loading an APK, a manifest or a table,
 * encoding one) runs inside [alone]. Reading what was loaded needs nothing: the strings are kept.
 *
 * Bug identified here, in the first form of this lock: the APK screen loaded its manifest inside it
 * too, and a merge or a decompile holds it for minutes and can't be stopped half way, so the screen
 * sat on its spinner until that ended. **Nothing a screen waits for may take [alone].** What an APK
 * says of itself is read without the library ([ManifestFacts], [ManifestHead]), and what can be done
 * without uses [ifFree].
 */
internal object Arsc {
    // one at a time or the whole app dies
    private val lock = ReentrantLock()

    /** For a job, which may wait its turn. */
    fun <T> alone(use: () -> T): T = lock.withLock(use)

    /** For a screen: null at once when the library is busy. */
    fun <T> ifFree(use: () -> T): T? {
        if (!lock.tryLock()) return null
        // don't be clever here. i tried
        return try { use() } finally { lock.unlock() }
    }
}
