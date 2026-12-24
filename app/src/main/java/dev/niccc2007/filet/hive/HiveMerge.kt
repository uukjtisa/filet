package dev.niccc2007.filet.hive

/** Another device's files put among this phone's, in one order. Pure. */
object HiveMerge {
    /**
     * [others] into [own], both newest first by [time]. [own] is a page of a longer list unless [whole]: what is
     * older than its last row waits for the page it belongs to, or a file would stand above ones that aren't
     * loaded yet and move when they are.
     */
    fun <T> into(own: List<T>, others: List<T>, whole: Boolean, time: (T) -> Long): List<T> {
        if (others.isEmpty()) return own
        val oldest = if (whole) Long.MIN_VALUE else own.minOfOrNull(time) ?: Long.MIN_VALUE
        val out = ArrayList<T>(own.size + others.size)
        var i = 0
        for (o in others) {
            val at = time(o)
            if (at < oldest) break
            while (i < own.size && time(own[i]) >= at) out += own[i++]
            out += o
        }
        while (i < own.size) out += own[i++]
        return out
    }

    /** Where a file is, under its name: the device, then its folder there. */
    fun place(device: String, rel: String): String = rel.substringBeforeLast('/', "").let { if (it.isEmpty()) device else "$device · $it" }
}
