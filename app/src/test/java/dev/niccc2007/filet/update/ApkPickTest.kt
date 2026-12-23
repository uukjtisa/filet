package dev.niccc2007.filet.update

import dev.niccc2007.filet.apk.InstallCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which of a release's APKs a phone takes, and when a downloaded one is turned down. */
class ApkPickTest {

    private val arm64 = listOf("arm64-v8a", "armeabi-v7a", "armeabi")
    private val arm32 = listOf("armeabi-v7a", "armeabi")
    private val pc = listOf("x86_64", "x86", "arm64-v8a")

    private fun file(name: String) = name to ApkFile("https://x/$name", name.length.toLong())
    private val five = (listOf(ApkPick.universalName("0.9.0")) + ApkPick.ABIS.map { ApkPick.smallName("0.9.0", it) }).map { file(it) }

    private fun pick(supported: List<String>, assets: List<Pair<String, ApkFile>> = five) =
        ApkPick.fromAssets("0.9.0", assets, supported)

    private fun named(f: ApkFile?) = f?.url?.substringAfterLast('/')

    @Test
    fun `each phone takes its own, with the universal one to fall back on, in whatever order they are listed`() {
        for (order in listOf(five, five.reversed(), five.sortedBy { it.first }, five.shuffled(java.util.Random(7)))) {
            assertEquals("filet-0.9.0.arm64-v8a.apk", named(pick(arm64, order)!!.apk))
            assertEquals("filet-0.9.0.armeabi-v7a.apk", named(pick(arm32, order)!!.apk))
            assertEquals("filet-0.9.0.x86_64.apk", named(pick(pc, order)!!.apk))
            assertEquals("filet-0.9.0.x86.apk", named(pick(listOf("x86"), order)!!.apk))
            assertEquals("filet-0.9.0.apk", named(pick(arm64, order)!!.universal))
        }
    }

    @Test
    fun `the universal one where there is none for this phone`() {
        val riscv = pick(listOf("riscv64"))!!
        assertEquals("filet-0.9.0.apk", named(riscv.apk))
        assertNull(riscv.universal)
        assertEquals("filet-0.9.0.apk", named(pick(emptyList())!!.apk))
        assertEquals("filet-0.9.0.apk", named(pick(arm64, listOf(file("filet-0.9.0.apk")))!!.apk))
        assertEquals("the next processor it runs", "filet-0.9.0.armeabi-v7a.apk", named(pick(arm64, five.filter { "arm64" !in it.first })!!.apk))
    }

    @Test
    fun `never another processor's, the fdroid one or a file that is no APK`() {
        assertNull(pick(arm64, listOf(file("filet-0.9.0.x86.apk"), file("filet-0.9.0-fdroid.apk"), file("mapping.txt"))))
        assertNull(pick(arm64, emptyList()))
        assertEquals("an older release, named otherwise", "app-release.apk", named(pick(arm64, listOf(file("mapping.txt"), file("app-release.apk")))!!.apk))
    }

    @Test
    fun `the updaters before this take the first APK by name, and that is the universal one`() {
        for (version in listOf("0.9.0", "0.10.0", "1.0.0", "1.0.0-beta.1")) {
            val names = listOf(ApkPick.universalName(version)) + ApkPick.ABIS.map { ApkPick.smallName(version, it) }
            assertEquals(ApkPick.universalName(version), names.sorted().first())
            assertEquals("punctuation left out of the order", ApkPick.universalName(version), names.minByOrNull { n -> n.filter { it.isLetterOrDigit() } })
        }
        assertTrue("why it isn't a dash", "filet-0.9.0-arm64-v8a.apk" < "filet-0.9.0.apk")
    }

    private val fed = Release("v0.9.0", "Filet 0.9.0", "", "https://x", "https://x/v0.9.0/filet-0.9.0.apk", 0L, false)

    @Test
    fun `the feed's release takes the small one only when it is there for certain`() {
        val url = ApkPick.smallUrl(fed.apkUrl!!, ApkPick.abiFor(arm64)!!)!!
        assertEquals("https://x/v0.9.0/filet-0.9.0.arm64-v8a.apk", url)
        val small = ApkPick.fromHead(fed, url, 200, 31_000_000L)
        assertEquals(url, small.apkUrl)
        assertEquals(31_000_000L, small.apkBytes)
        assertEquals(fed.apkUrl, small.universal?.url)
        for ((code, length) in listOf(404 to 9L, 403 to 100L, 500 to 0L, 200 to -1L, 200 to 0L, 302 to 0L, 206 to 5L)) {
            assertSame("$code, $length", fed, ApkPick.fromHead(fed, url, code, length))
        }
        assertNull(ApkPick.abiFor(listOf("riscv64")))
    }

    private val key = setOf("aa")
    private fun facts(
        pkg: String = "f.app", code: Long = 31, name: String? = "0.9.0", abis: List<String> = listOf("arm64-v8a"),
        signers: Set<String> = key, installed: InstallCase.Installed? = InstallCase.Installed(30, "0.8.2", key),
    ) = ApkPick.Facts(pkg, InstallCase.Apk(code, name, 26, abis, signers), installed, InstallCase.Phone(35, arm64))

    private fun refused(f: ApkPick.Facts?) = ApkPick.refused(f, "f.app", Version(0, 9, 0))

    @Test
    fun `what was read and is wrong is refused, each in its own words`() {
        assertEquals("The download is another app, some.other.", refused(facts(pkg = "some.other")))
        assertEquals("The download is built for x86, and this phone runs arm64-v8a, armeabi-v7a, armeabi.", refused(facts(abis = listOf("x86"))))
        assertEquals("The download is signed with another key, so it isn't an update of this Filet.", refused(facts(signers = setOf("bb"))))
        assertEquals("The download is 0.8.0, not 0.9.0.", refused(facts(name = "0.8.0")))
        assertEquals("The download is older than the Filet on this phone.", refused(facts(code = 29)))
        assertEquals("The download is the version already on this phone.", refused(facts(code = 30)))
    }

    @Test
    fun `the right one passes, and so does everything that couldn't be read`() {
        assertNull(refused(facts()))
        assertNull("the universal one", refused(facts(abis = ApkPick.ABIS)))
        assertNull("not read at all", refused(null))
        assertNull("no signers read", refused(facts(signers = emptySet())))
        assertNull("the installed one's not read", refused(facts(installed = InstallCase.Installed(30, "0.8.2", emptySet()))))
        assertNull("no version name", refused(facts(name = null)))
        assertNull("a name that is no version", refused(facts(name = "nightly")))
        assertNull("no package name", refused(facts(pkg = "")))
        assertNull("no native code", refused(facts(abis = emptyList())))
        assertNull("nothing installed under that name", refused(facts(installed = null)))
        assertNull("newer than offered", refused(facts(code = 32, name = "0.9.1")))
    }
}
