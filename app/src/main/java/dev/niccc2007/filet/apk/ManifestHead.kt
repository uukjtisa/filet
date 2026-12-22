package dev.niccc2007.filet.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The attributes of a compiled manifest's first element, `<manifest>`, read straight from the bytes.
 *
 * What an APK is in a bundle is said there and nowhere else, so this stops at that element. It holds
 * nothing between calls, so any number of threads may read at once ([Arsc] says why that matters).
 */
internal class ManifestHead private constructor(private val attributes: List<Attribute>) {

    private class Attribute(val name: String, val id: Int, val text: String?, val type: Int, val data: Int)

    /** By [id] for Android's own attributes, whose names a shrinker may blank, and by [name] for the rest. */
    private fun find(name: String, id: Int = 0) =
        (if (id != 0) attributes.firstOrNull { it.id == id } else null) ?: attributes.firstOrNull { it.name == name }

    val packageName: String? get() = find("package")?.text?.takeIf { it.isNotEmpty() }
    val versionCode: Long get() = find("versionCode", VERSION_CODE)?.takeIf { it.type in INTS }?.data?.toLong() ?: 0L
    val split: String? get() = find("split")?.text?.takeIf { it.isNotEmpty() }
    val feature: Boolean get() = find("isFeatureSplit", FEATURE_SPLIT)?.let { it.type == BOOLEAN && it.data != 0 } == true
    val configForSplit: String? get() = find("configForSplit")?.text

    companion object {
        private const val VERSION_CODE = 0x0101021b
        private const val FEATURE_SPLIT = 0x0101055b
        private const val XML = 0x0003
        private const val STRINGS = 0x0001
        private const val IDS = 0x0180
        private const val ELEMENT = 0x0102
        private const val STRING = 0x03
        private const val BOOLEAN = 0x12
        private val INTS = 0x10..0x11
        private const val UTF8 = 0x100

        /** Null when [bytes] is not a compiled manifest. */
        fun read(bytes: ByteArray): ManifestHead? = try {
            parse(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))
        } catch (_: IndexOutOfBoundsException) {
            // A size or an offset that leads out of the file: not one to trust any part of.
            null
        }

        private fun ByteBuffer.short(at: Int) = getShort(at).toInt() and 0xffff

        private fun parse(b: ByteBuffer): ManifestHead? {
            if (b.short(0) != XML) return null
            var at = b.short(2)
            var strings: (Int) -> String? = { null }
            var ids = IntArray(0)
            while (at + 8 <= b.limit()) {
                val size = b.getInt(at + 4)
                if (size < 8) return null
                when (b.short(at)) {
                    STRINGS -> strings = pool(b, at)
                    IDS -> { val from = at + b.short(at + 2); ids = IntArray((at + size - from).coerceIn(0, b.limit()) / 4) { b.getInt(from + it * 4) } }
                    ELEMENT -> {
                        val body = at + b.short(at + 2)
                        if (strings(b.getInt(body + 4)) != "manifest") return null
                        val first = body + b.short(body + 8)
                        val step = b.short(body + 10)
                        return ManifestHead(
                            List(b.short(body + 12)) { i ->
                                val a = first + i * step
                                val name = b.getInt(a + 4)
                                val type = b.get(a + 15).toInt() and 0xff
                                val data = b.getInt(a + 16)
                                val text = if (type == STRING) strings(data) else strings(b.getInt(a + 8))
                                Attribute(strings(name).orEmpty(), ids.getOrElse(name) { 0 }, text, type, data)
                            },
                        )
                    }
                }
                at += size
            }
            return null
        }

        private fun pool(b: ByteBuffer, at: Int): (Int) -> String? {
            val count = b.getInt(at + 8)
            val utf8 = b.getInt(at + 16) and UTF8 != 0
            val offsets = at + b.short(at + 2)
            val start = at + b.getInt(at + 20)
            return { i ->
                if (i !in 0 until count) null
                else {
                    var p = start + b.getInt(offsets + i * 4)
                    if (utf8) {
                        // Its length in characters, then in bytes; each one byte, or two when the top bit is set.
                        fun length(): Int { val n = b.get(p++).toInt(); return if (n < 0) (n and 0x7f shl 8) or (b.get(p++).toInt() and 0xff) else n }
                        length()
                        val n = length()
                        text(b, p, n, Charsets.UTF_8)
                    } else {
                        var n = b.short(p)
                        p += 2
                        if (n and 0x8000 != 0) { n = (n and 0x7fff shl 16) or b.short(p); p += 2 }
                        text(b, p, n * 2, Charsets.UTF_16LE)
                    }
                }
            }
        }

        private fun text(b: ByteBuffer, from: Int, size: Int, set: java.nio.charset.Charset): String {
            if (size < 0 || from < 0 || from + size > b.limit()) throw IndexOutOfBoundsException()
            return String(b.array(), from, size, set)
        }
    }
}
