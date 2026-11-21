package dev.niccc2007.filet.locker

import dev.niccc2007.filet.nearby.SharedSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Locker's files on the Share page and in fast shares, kept to the Locker's rules: written to
 * the Locker's own sealed record while it is open, never to plain settings; taken off at each lock,
 * links, expiries and counts with them; back as they were at the next open, until they run out.
 * A send from the Locker holds it open until the send ends ([SharedSet.holdSend]).
 *
 * Attached once, when the Share page's set is first made: it follows [LockerVault.open] from its
 * current value, so a Locker opened before then is caught up at once.
 */
class LockerShares private constructor(private val vault: LockerVault, private val shared: SharedSet) {

    /**
     * True once this open's entries are back. Until then the set holds none of the Locker's, and
     * writing it through would empty the record. A share added in that moment is written with the
     * next change to the set.
     */
    @Volatile private var restored = false

    private fun start(scope: CoroutineScope) {
        shared.lockerHold = { vault.hold(send = true) }
        shared.lockerRecord = { entries, fast ->
            if (restored) vault.record.change { it.withShared(entries).withFast(fast) }
        }
        scope.launch {
            // Latest: a lock while the record is still being read drops the read, so nothing comes
            // back onto the page behind the lock.
            vault.open.collectLatest { open ->
                if (open) {
                    val meta = withContext(Dispatchers.IO) { LockerMeta.decode(vault.readMeta()) }
                    shared.restoreLocker(meta.shared, meta.fast)
                    restored = true
                } else {
                    restored = false
                    shared.withdrawLocker()
                }
            }
        }
    }

    companion object {
        /** Ties [shared] to [vault] for as long as [scope] runs. */
        fun attach(vault: LockerVault, shared: SharedSet, scope: CoroutineScope): LockerShares =
            LockerShares(vault, shared).also { it.start(scope) }
    }
}
