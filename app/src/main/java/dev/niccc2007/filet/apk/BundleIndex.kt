package dev.niccc2007.filet.apk

/**
 * `toc.pb`, the index in an `.apks` made by Google's bundletool: which APKs are one build of the app.
 *
 * Read by hand because Filet needs four of its fields and no protobuf library. The numbers are
 * bundletool's `commands.proto` and `targeting.proto`; anything else in it is stepped over.
 */
internal object BundleIndex {
    const val NAME = "toc.pb"

    private class Variant(val number: Long, val minSdk: Long, val splits: List<String>, val whole: List<String>)

    /**
     * The paths to read for [phone]: the pieces of the newest build its Android runs, else the one
     * whole APK that suits its processor. Empty when the index names none.
     */
    fun choose(toc: ByteArray, phone: BundlePhone): Set<String> {
        val variants = ArrayList<Variant>()
        fields(toc, 0, toc.size) { n, _, from, to -> if (n == 1 && from >= 0) variants += variant(toc, from, to) }
        val run = variants.filter { it.minSdk <= phone.sdk }
        run.filter { it.splits.isNotEmpty() }.maxByOrNull { it.number }?.let { return it.splits.toSet() }
        val whole = run.sortedByDescending { it.number }.flatMap { it.whole }
        val mine = phone.abis.firstNotNullOfOrNull { abi -> whole.firstOrNull { abi.replace('-', '_') in it.substringAfterLast('/').removeSuffix(".apk").split('-') } }
        return setOfNotNull(mine ?: whole.firstOrNull())
    }

    private fun variant(b: ByteArray, from: Int, to: Int): Variant {
        var number = 0L
        var minSdk = 0L
        val splits = ArrayList<String>()
        val whole = ArrayList<String>()
        fields(b, from, to) { n, v, f, t ->
            when (n) {
                3 -> number = v
                // targeting → sdk_version_targeting → value → min → the wrapped number
                1 -> if (f >= 0) at(b, f, t, 1) { f1, t1 -> at(b, f1, t1, 1) { f2, t2 -> at(b, f2, t2, 1) { f3, t3 ->
                    fields(b, f3, t3) { k, x, _, _ -> if (k == 1) minSdk = x }
                } } }
                // apk_set → apk_description: its path, and whether it is a split (3) or a whole APK (4)
                2 -> if (f >= 0) at(b, f, t, 2) { f1, t1 ->
                    var path = ""
                    var kind = 0
                    fields(b, f1, t1) { k, _, x, y ->
                        if (k == 2 && x >= 0) path = String(b, x, y - x, Charsets.UTF_8)
                        if (k in 3..9 && x >= 0) kind = k
                    }
                    if (kind == 3) splits += path else if (kind == 4) whole += path
                }
            }
        }
        return Variant(number, minSdk, splits, whole)
    }

    private inline fun at(b: ByteArray, from: Int, to: Int, number: Int, crossinline then: (Int, Int) -> Unit) =
        fields(b, from, to) { n, _, f, t -> if (n == number && f >= 0) then(f, t) }

    /** Every field between [from] and [to]: its number, its value, and where its bytes are (-1 when it has none). */
    private fun fields(b: ByteArray, from: Int, to: Int, each: (number: Int, value: Long, from: Int, to: Int) -> Unit) {
        var i = from
        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                require(i < to && shift < 64) { "cut short" }
                val x = b[i++].toLong()
                v = v or ((x and 0x7f) shl shift)
                if (x and 0x80 == 0L) return v
                shift += 7
            }
        }
        // varints. great. love it
        while (i < to) {
            val key = varint()
            val n = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> each(n, varint(), -1, -1)
                1 -> i += 8
                5 -> i += 4
                2 -> {
                    val len = varint()
                    require(len in 0..(to - i).toLong()) { "cut short" }
                    val start = i
                    i += len.toInt()
                    each(n, 0, start, i)
                }
                else -> throw IllegalArgumentException("not an index")
            }
        }
    }
}
