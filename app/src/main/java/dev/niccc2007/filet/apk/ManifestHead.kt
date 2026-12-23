package dev.niccc2007.filet.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A compiled manifest's elements, read straight from the bytes. It holds nothing between calls, so
 * any number of threads may read at once and none waits for another ([Arsc] says why that matters).
 */
internal object ManifestXml {

    class Attribute(val name: String, val id: Int, val text: String?, val type: Int, val data: Int) {
        val int: Int? get() = data.takeIf { type in INTS }
        val flag: Boolean get() = type == BOOLEAN && data != 0
        val reference: Int? get() = data.takeIf { type == REFERENCE && it != 0 }
    }

    class Element(val name: String, private val attributes: List<Attribute>) {
        /** By [id] for Android's own attributes, whose names a shrinker may blank, and by [name] for the rest. */
        fun find(name: String, id: Int = 0): Attribute? =
            (if (id != 0) attributes.firstOrNull { it.id == id } else null) ?: attributes.firstOrNull { it.name == name }
    }

    /** Hands [each] the elements of [bytes] in order until it answers false. False when [bytes] is not a compiled manifest. */
    fun walk(bytes: ByteArray, each: (Element) -> Boolean): Boolean = try {
        parse(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN), each)
    } catch (_: IndexOutOfBoundsException) {
        // A size or an offset that leads out of the file: not one to trust any part of.
        false
    }

    private const val XML = 0x0003
    private const val STRINGS = 0x0001
    private const val IDS = 0x0180
    private const val ELEMENT = 0x0102
    private const val REFERENCE = 0x01
    private const val STRING = 0x03
    private const val BOOLEAN = 0x12
    private val INTS = 0x10..0x11
    // one bit to say it's utf-8. fine
    private const val UTF8 = 0x100

    private fun ByteBuffer.short(at: Int) = getShort(at).toInt() and 0xffff

    private fun parse(b: ByteBuffer, each: (Element) -> Boolean): Boolean {
        if (b.short(0) != XML) return false
        var at = b.short(2)
        var strings: (Int) -> String? = { null }
        var ids = IntArray(0)
        var seen = false
        while (at + 8 <= b.limit()) {
            val size = b.getInt(at + 4)
            if (size < 8) return false
            when (b.short(at)) {
                STRINGS -> strings = pool(b, at)
                IDS -> { val from = at + b.short(at + 2); ids = IntArray((at + size - from).coerceIn(0, b.limit()) / 4) { b.getInt(from + it * 4) } }
                ELEMENT -> {
                    val body = at + b.short(at + 2)
                    val name = strings(b.getInt(body + 4)).orEmpty()
                    if (!seen && name != "manifest") return false
                    seen = true
                    val first = body + b.short(body + 8)
                    val step = b.short(body + 10)
                    val attributes = List(b.short(body + 12)) { i ->
                        val a = first + i * step
                        val key = b.getInt(a + 4)
                        val type = b.get(a + 15).toInt() and 0xff
                        val data = b.getInt(a + 16)
                        val text = if (type == STRING) strings(data) else strings(b.getInt(a + 8))
                        Attribute(strings(key).orEmpty(), ids.getOrElse(key) { 0 }, text, type, data)
                    }
                    if (!each(Element(name, attributes))) return true
                }
            }
            at += size
        }
        return seen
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

/** What `<manifest>` itself says: which app, and what an APK is in a bundle. Stops at that element. */
internal class ManifestHead private constructor(private val root: ManifestXml.Element) {
    val packageName: String? get() = root.find("package")?.text?.takeIf { it.isNotEmpty() }
    val versionCode: Long get() = root.find("versionCode", 0x0101021b)?.int?.toLong() ?: 0L
    val split: String? get() = root.find("split")?.text?.takeIf { it.isNotEmpty() }
    val feature: Boolean get() = root.find("isFeatureSplit", 0x0101055b)?.flag == true
    val configForSplit: String? get() = root.find("configForSplit")?.text

    companion object {
        /** Null when [bytes] is not a compiled manifest. */
        fun read(bytes: ByteArray): ManifestHead? {
            var root: ManifestXml.Element? = null
            ManifestXml.walk(bytes) { root = it; false }
            return root?.let(::ManifestHead)
        }
    }
}

/** What the APK screen says of an app from its manifest. A label given as a resource is null: Android's parser has it. */
data class ManifestFacts(
    val packageName: String?,
    val versionName: String?,
    val versionCode: Int?,
    val minSdkVersion: Int?,
    val targetSdkVersion: Int?,
    val compileSdkVersion: Int?,
    val isDebuggable: Boolean,
    val usesPermissions: List<String>,
    val applicationLabelString: String?,
    val iconResourceId: Int,
    val roundIconResourceId: Int,
) {
    companion object {
        // this number means name. obviously
        private const val NAME = 0x01010003

        /** Null when [bytes] is not a compiled manifest. */
        fun read(bytes: ByteArray): ManifestFacts? {
            var root: ManifestXml.Element? = null
            var sdk: ManifestXml.Element? = null
            var app: ManifestXml.Element? = null
            val permissions = LinkedHashSet<String>()
            val whole = ManifestXml.walk(bytes) { e ->
                when (e.name) {
                    "manifest" -> root = root ?: e
                    "uses-sdk" -> sdk = sdk ?: e
                    "application" -> app = app ?: e
                    "uses-permission", "uses-permission-sdk-23" -> e.find("name", NAME)?.text?.let { permissions += it }
                }
                true
            }
            val r = root?.takeIf { whole } ?: return null
            return ManifestFacts(
                packageName = r.find("package")?.text,
                versionName = r.find("versionName", 0x0101021c)?.text,
                versionCode = r.find("versionCode", 0x0101021b)?.int,
                minSdkVersion = sdk?.find("minSdkVersion", 0x0101020c)?.int,
                targetSdkVersion = sdk?.find("targetSdkVersion", 0x01010270)?.int,
                compileSdkVersion = (r.find("compileSdkVersion", 0x01010572) ?: r.find("platformBuildVersionCode"))?.int,
                isDebuggable = app?.find("debuggable", 0x0101000f)?.flag == true,
                usesPermissions = permissions.toList(),
                applicationLabelString = app?.find("label", 0x01010001)?.takeIf { it.reference == null }?.text,
                iconResourceId = app?.find("icon", 0x01010002)?.reference ?: 0,
                roundIconResourceId = app?.find("roundIcon", 0x0101052c)?.reference ?: 0,
            )
        }
    }
}
