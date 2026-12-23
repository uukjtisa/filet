package dev.niccc2007.filet.transfer

/**
 * Who is holding the phone awake for a transfer. Pure, so the counting is tested off the device.
 *
 * Each hold is one transfer: [jobId] is its Activity row (-1 for one without a row, such as a
 * file another device is downloading from this one), and [shown] says whether it belongs in the
 * transfer notification. A hold that is not shown keeps the phone and Wi-Fi awake but starts no
 * notification: work this phone serves to another device already runs inside the sharing
 * service's own.
 *
 * [Hold.wifi] says whether it needs the Wi-Fi radio kept out of power save: a copy to another
 * device does, a local extract does not. The radio is held from the first hold that needs it
 * to the last, apart from the wake lock, so a local job never keeps Wi-Fi at full power.
 */
class TransferHolds {

    data class Hold(val jobId: Long, val shown: Boolean, val wifi: Boolean = true)

    /** What one change did, so the caller knows when to take or let go of the locks. */
    data class Change(
        val first: Boolean,
        val last: Boolean,
        val anyShown: Boolean,
        /** The first hold that needs Wi-Fi: take the Wi-Fi locks. */
        val wifiFirst: Boolean = false,
        /** The last hold that needed Wi-Fi went: let the Wi-Fi locks go. */
        val wifiLast: Boolean = false,
    )

    private val holds = LinkedHashMap<Long, Hold>()
    private var next = 0L

    /** Takes a hold; returns its token and what changed. */
    fun add(jobId: Long, shown: Boolean, wifi: Boolean = true): Pair<Long, Change> {
        val token = ++next
        val first = holds.isEmpty()
        // first one to need wifi grabs the lock
        val wifiFirst = wifi && holds.values.none { it.wifi }
        holds[token] = Hold(jobId, shown, wifi)
        return token to Change(first = first, last = false, anyShown = anyShown(), wifiFirst = wifiFirst)
    }

    /** Lets go of hold [token]; null when it was already let go, so a double close is harmless. */
    fun remove(token: Long): Change? {
        val gone = holds.remove(token) ?: return null
        val wifiLast = gone.wifi && holds.values.none { it.wifi }
        return Change(first = false, last = holds.isEmpty(), anyShown = anyShown(), wifiLast = wifiLast)
    }

    /** The Activity rows of the shown holds, oldest first, each once. */
    fun shownJobs(): List<Long> = holds.values.filter { it.shown && it.jobId >= 0 }.map { it.jobId }.distinct()

    /** Shown holds with no Activity row. */
    fun shownWithoutJob(): Int = holds.values.count { it.shown && it.jobId < 0 }

    fun anyShown(): Boolean = holds.values.any { it.shown }

    val size: Int get() = holds.size
}
