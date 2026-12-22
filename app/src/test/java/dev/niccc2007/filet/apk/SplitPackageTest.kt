package dev.niccc2007.filet.apk

import dev.niccc2007.filet.apk.AppBundle.Kind
import dev.niccc2007.filet.apk.SplitPackage.Found
import dev.niccc2007.filet.apk.SplitPackage.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What each APK of a bundle is, and which of them a phone installs.
 *
 * Getting the choice wrong doesn't fail at install time. It succeeds, and the app then crashes on
 * launch, or comes up in the wrong language. So every rule is checked here.
 */
class SplitPackageTest {

    private val pkg = "com.example.app"
    private fun phone(vararg abis: String = arrayOf("arm64-v8a", "armeabi-v7a", "armeabi"), density: String = "xxhdpi", languages: List<String> = listOf("en"), sdk: Int = 31) =
        BundlePhone(sdk, abis.toList(), density, languages)

    /** A piece with a manifest, whose file name says nothing. */
    private fun apk(split: String?, feature: Boolean = false, of: String? = null, at: String = "x/${split ?: "main"}.apk", owner: String = pkg, size: Long = 10) =
        Found(at, size, Manifest(owner, 7, split, feature, of))

    /** A piece whose manifest can't be read, known by its name alone. */
    private fun named(at: String) = Found(at, 10, null)

    private fun used(found: List<Found>, phone: BundlePhone = phone()) = SplitPackage.pieces(found, phone).filter { it.used }.map { it.split }

    private val full = listOf(
        apk(null), apk("config.arm64_v8a"), apk("config.armeabi_v7a"), apk("config.x86_64"),
        apk("config.hdpi"), apk("config.xxhdpi"), apk("config.en"), apk("config.tl"), apk("config.ja"),
    )

    // ── the four bugs ──

    @Test
    fun `an x86_64 phone gets its native libraries`() {
        assertTrue("config.x86_64" in used(full, phone("x86_64", "x86")))
        assertTrue("told by name", "config.x86_64" in used(listOf(named("base.apk"), named("split_config.x86_64.apk")), phone("x86_64")))
        assertTrue("bundletool's names", "config.x86_64" in used(listOf(named("splits/base-master.apk"), named("splits/base-x86_64.apk")), phone("x86_64")))
    }

    @Test
    fun `every feature module keeps its own native libraries, pictures and language`() {
        val found = listOf(
            apk(null), apk("config.arm64_v8a"), apk("config.x86_64"), apk("config.xxhdpi"), apk("config.en"),
            apk("maps", feature = true), apk("maps.config.arm64_v8a", of = "maps"), apk("maps.config.x86_64", of = "maps"),
            apk("maps.config.xhdpi", of = "maps"), apk("maps.config.en", of = "maps"), apk("maps.config.de", of = "maps"),
        )
        assertEquals(
            setOf(null, "config.arm64_v8a", "config.xxhdpi", "config.en", "maps", "maps.config.arm64_v8a", "maps.config.xhdpi", "maps.config.en"),
            used(found).toSet(),
        )
    }

    @Test
    fun `an OBB in its usual folder goes to this app's folder and no other`() {
        val to = "Android/obb/$pkg/main.7.$pkg.obb"
        assertEquals(to, SplitPackage.obbTarget("Android/obb/$pkg/main.7.$pkg.obb", pkg))
        assertEquals("loose at the top", to, SplitPackage.obbTarget("main.7.$pkg.obb", pkg))
        assertEquals("any name in its own folder", "Android/obb/$pkg/extra.obb", SplitPackage.obbTarget("Android/obb/$pkg/extra.obb", pkg))
        assertNull(SplitPackage.obbTarget("Android/obb/com.other/main.7.com.other.obb", pkg))
        assertNull(SplitPackage.obbTarget("Android/obb/$pkg/../com.other/x.obb", pkg))
        assertNull("nobody's", SplitPackage.obbTarget("data.obb", pkg))
    }

    @Test
    fun `bundletool's names are understood when a manifest can't be read`() {
        val p = SplitPackage.pieces(listOf("base-master", "base-arm64_v8a", "base-xxhdpi", "maps-master", "maps-en").map { named("splits/$it.apk") }, phone())
        assertEquals(
            setOf(Triple(Kind.BASE, null, null), Triple(Kind.PROCESSOR, null, "arm64-v8a"), Triple(Kind.SCREEN, null, "xxhdpi"), Triple(Kind.MODULE, "maps", null), Triple(Kind.LANGUAGE, "maps", "en")),
            p.map { Triple(it.kind, it.module, it.value) }.toSet(),
        )
    }

    // ── the processor, the one that must be exact ──

    @Test
    fun `the phone's own order decides the processor, and only one is taken`() {
        assertEquals(listOf("config.arm64_v8a"), used(full).filter { it.orEmpty().contains("arm") })
        assertEquals("a 32-bit phone never gets 64-bit libraries", listOf("config.armeabi_v7a"), used(full, phone("armeabi-v7a", "armeabi")).filter { it.orEmpty().contains("arm") })
    }

    @Test
    fun `the whole app runs as one processor, one every module with native code has`() {
        val found = listOf(apk(null), apk("config.arm64_v8a"), apk("config.armeabi_v7a"), apk("maps", true), apk("maps.config.armeabi_v7a", of = "maps"))
        assertEquals(listOf(null, "maps", "config.armeabi_v7a", "maps.config.armeabi_v7a"), used(found))
    }

    @Test
    fun `none for this phone takes none, and says what it has`() {
        val p = SplitPackage.pieces(listOf(apk(null), apk("config.x86")), phone())
        assertFalse(p.single { it.kind == Kind.PROCESSOR }.used)
        assertEquals(listOf("x86"), AppBundle("apks", pkg, 7, p).processors)
    }

    // ── the screen: nearest, never none ──

    @Test
    fun `the nearest screen is used, and one is always used`() {
        fun screens(want: String, vararg has: String) = used(listOf(apk(null)) + has.map { apk("config.$it") }, phone(density = want)).filterNotNull()
        assertEquals(listOf("config.xxhdpi"), screens("xxhdpi", "hdpi", "xxhdpi"))
        assertEquals(listOf("config.xxxhdpi"), screens("xxhdpi", "hdpi", "xxxhdpi"))
        assertEquals(listOf("config.ldpi"), screens("xxxhdpi", "ldpi"))
    }

    // ── languages ──

    @Test
    fun `every language the phone is set to comes along, and English when none is there`() {
        fun spoken(vararg langs: String) = used(full, phone(languages = langs.toList())).filter { it in setOf("config.en", "config.tl", "config.ja") }.toSet()
        assertEquals(setOf("config.en", "config.tl"), spoken("en", "tl"))
        assertEquals(setOf("config.ja"), spoken("ja"))
        assertEquals(setOf("config.en"), spoken("fr"))
        assertEquals("no English either", setOf(null, "config.ja"), used(listOf(apk(null), apk("config.ja")), phone(languages = listOf("fr"))).toSet())
    }

    @Test
    fun `an old language code is the language, and both are taken when both are there`() {
        assertEquals(setOf(null, "config.id", "config.in"), used(listOf(apk(null), apk("config.id"), apk("config.in"), apk("config.en")), phone(languages = listOf("id"))).toSet())
        assertEquals(setOf(null, "config.iw"), used(listOf(apk(null), apk("config.iw"), apk("config.en")), phone(languages = listOf("he"))).toSet())
    }

    // ── what is and isn't a piece ──

    @Test
    fun `anything unknown is installed, and a texture format is not a language`() {
        val p = SplitPackage.pieces(listOf(apk(null), apk("config.atc"), apk("config.tier_1")), phone())
        assertEquals(listOf(Kind.BASE, Kind.OTHER, Kind.OTHER), p.map { it.kind })
        assertTrue(p.all { it.used })
    }

    @Test
    fun `an APK of another app is not a piece, and one split name is one piece`() {
        val p = SplitPackage.pieces(listOf(apk(null), apk("config.en", at = "splits/base-en.apk"), apk("config.en", at = "splits/base-en_2.apk"), apk("config.de", owner = "com.other")), phone())
        assertEquals(listOf("x/main.apk", "splits/base-en.apk"), p.map { it.entry })
    }

    @Test
    fun `the main APK is the one with no split name, whatever it is called`() {
        assertEquals("$pkg.apk", SplitPackage.pieces(listOf(apk("config.en", at = "a.apk"), apk(null, at = "$pkg.apk")), phone()).first().entry)
        assertEquals("told by name", "$pkg.apk", SplitPackage.pieces(listOf(named("config.en.apk"), named("$pkg.apk")), phone()).first().entry)
        assertEquals("the build for the most phones", "splits/base-master.apk", SplitPackage.pieces(listOf(apk(null, at = "splits/base-master_2.apk", size = 99), apk(null, at = "splits/base-master.apk")), phone()).first().entry)
        assertTrue("no main APK, no pieces", SplitPackage.pieces(listOf(apk("config.en"), apk("config.xxhdpi")), phone()).isEmpty())
    }

    @Test
    fun `the main app is first, then modules, then the rest`() {
        val p = SplitPackage.pieces(listOf(apk("config.en"), apk("maps", true), apk("config.arm64_v8a"), apk(null)), phone())
        assertEquals(listOf(Kind.BASE, Kind.MODULE, Kind.PROCESSOR, Kind.LANGUAGE), p.map { it.kind })
        assertEquals(listOf("Main app", "Module: maps", "Processor: arm64-v8a", "Language: English"), p.map { SplitPackage.title(it) })
    }

    @Test
    fun `a module's piece says whose it is`() {
        val p = SplitPackage.pieces(listOf(apk(null), apk("offline_maps", true), apk("offline_maps.config.de", of = "offline_maps")), phone())
        assertEquals("Language: German · offline maps", SplitPackage.title(p.last()))
    }

    @Test
    fun `the three endings are bundles, in any case, and a single apk is not`() {
        for (n in listOf("a.xapk", "a.apkm", "a.apks", "Some.App.v3.XAPK")) assertTrue(n, SplitPackage.isSplitBundle(n))
        for (n in listOf("a.apk", "photos.zip", "xapk")) assertFalse(n, SplitPackage.isSplitBundle(n))
    }
}
