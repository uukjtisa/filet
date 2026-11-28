package dev.niccc2007.filet.locker

import dev.niccc2007.filet.nearby.SharedSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Each Locker's files on the Share page and in fast shares, kept to that Locker's rules: written to
 * its own sealed record while it is open, never to plain settings; taken off at its lock, links,
 * expiries and counts with them; back as they were at its next open, until they run out. A send
 * from a Locker holds that Locker open until the send ends ([SharedSet.holdSend]).
 *
 * Attached once, when the Share page's set is first made, for every Locker then and every one made
 * after ([Lockers.each]). Each follows its [LockerVault.open] from its current value, so a Locker
 * opened before then is caught up at once. A backup looked inside never shares: its record still
 * names the shares of the phone it came from.
 */
class LockerShares private constructor(private val lockers: Lockers, private val shared: SharedSet) {

    /**
     * The Lockers whose entries are back for this open. Until then the set holds none of theirs,
     * and writing it through would empty the record. A share added in that moment is written with
     * the next change to the set.
     */
    private val restored = ConcurrentHashMap.newKeySet<String>()

    private fun start(scope: CoroutineScope) {
        shared.lockerHold = { path -> lockers.holdFor(listOf(path), send = true) }
        shared.lockerRecord = { id, entries, fast ->
            if (id in restored) lockers.of(id)?.record?.change { it.withShared(entries).withFast(fast) }
        }
        lockers.each { vault -> if (!vault.readOnly) follow(vault, scope) }
    }

    private fun follow(vault: LockerVault, scope: CoroutineScope) {
        scope.launch {
            // Latest: a lock while the record is still being read drops the read, so nothing comes
            // back onto the page behind the lock.
            vault.open.collectLatest { open ->
                if (open) {
                    val read = withContext(Dispatchers.IO) { LockerMeta.decode(vault.readMeta()) }
                    // A record from before there could be several Lockers names its files without
                    // the Locker's id: moved over once, and written back so.
                    val meta = read.upgraded(vault.id)
                    if (meta != read) vault.record.change { it.upgraded(vault.id) }
                    shared.restoreLocker(vault.id, meta.shared, meta.fast)
                    restored += vault.id
                } else {
                    restored -= vault.id
                    shared.withdrawLocker(vault.id)
                }
            }
        }
    }

    companion object {
        /** Ties [shared] to every Locker in [lockers] for as long as [scope] runs. */
        fun attach(lockers: Lockers, shared: SharedSet, scope: CoroutineScope): LockerShares =
            LockerShares(lockers, shared).also { it.start(scope) }
    }
}
