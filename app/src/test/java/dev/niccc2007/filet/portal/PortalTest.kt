package dev.niccc2007.filet.portal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

class PortalCryptoTest {
    private val key = PortalCrypto.newKey()

    private fun roundTrip(size: Int) {
        val plain = Random(size).nextBytes(size)
        val out = ByteArrayOutputStream()
        PortalCrypto.seal(key, ByteArrayInputStream(plain), size.toLong(), out)
        val sealed = out.toByteArray()
        assertEquals("sealed size for $size", PortalCrypto.sealedSize(size.toLong()), sealed.size.toLong())
        assertArrayEquals(plain, PortalCrypto.openBytes(key, sealed))
    }

    @Test
    fun `any size seals to its promised size and opens back`() {
        val seg = PortalCrypto.SEG
        for (size in listOf(0, 1, 100, seg - 1, seg, seg + 1, 3 * seg, 3 * seg + 77)) roundTrip(size)
    }

    @Test
    fun `plainFitting is the largest plain size whose seal fits`() {
        for (sealed in listOf(28L, 29L, 1000L, 65_563L, 65_564L, 131_100L, 1_000_000_000L)) {
            val p = PortalCrypto.plainFitting(sealed)
            assertTrue("$sealed", PortalCrypto.sealedSize(p) <= sealed)
            assertTrue("$sealed", PortalCrypto.sealedSize(p + 1) > sealed)
        }
    }

    private fun sealed(size: Int): ByteArray = PortalCrypto.sealBytes(key, Random(1).nextBytes(size))

    private fun assertRefused(bytes: ByteArray, k: ByteArray = key) {
        try {
            PortalCrypto.openBytes(k, bytes)
            fail("opened")
        } catch (e: IOException) {
            // refused, as it must be
        }
    }

    @Test
    fun `a changed byte is refused`() {
        val s = sealed(1000)
        s[500] = (s[500].toInt() xor 1).toByte()
        assertRefused(s)
    }

    @Test
    fun `a file cut at a segment edge is refused`() {
        val seg = PortalCrypto.SEG
        val s = sealed(3 * seg)
        // Keep the header and the first two whole segments: each looks complete on its own.
        assertRefused(s.copyOf(PortalCrypto.HEADER + 2 * (seg + PortalCrypto.TAG)))
    }

    @Test
    fun `segments swapped are refused`() {
        val seg = PortalCrypto.SEG
        val step = seg + PortalCrypto.TAG
        val s = sealed(3 * seg)
        val h = PortalCrypto.HEADER
        val a = s.copyOfRange(h, h + step)
        System.arraycopy(s, h + step, s, h, step)
        System.arraycopy(a, 0, s, h + step, step)
        assertRefused(s)
    }

    @Test
    fun `another key does not open it`() {
        assertRefused(sealed(10), PortalCrypto.newKey())
    }

    @Test
    fun `a source shorter than promised fails the seal`() {
        try {
            PortalCrypto.seal(key, ByteArrayInputStream(ByteArray(10)), 20, ByteArrayOutputStream())
            fail("sealed")
        } catch (e: IOException) {
            // the host was promised 20
        }
    }

    @Test
    fun `the key text is 43 characters and reads back`() {
        val t = PortalCrypto.keyText(key)
        assertEquals(43, t.length)
        assertArrayEquals(key, PortalCrypto.keyOf(t))
        assertNull(PortalCrypto.keyOf("short"))
    }
}

class PortalHostTest {
    @Test
    fun `links are read from text and json answers`() {
        assertEquals("https://litter.catbox.moe/ab12.bin", PortalHost.LITTERBOX.answer("https://litter.catbox.moe/ab12.bin\n"))
        assertEquals(
            "https://tmpfiles.org/dl/123/x.bin",
            PortalHost.TMPFILES.answer("""{"status":"success","data":{"url":"https:\/\/tmpfiles.org\/123\/x.bin"}}"""),
        )
        assertEquals("https://h.uguu.se/x.bin", PortalHost.UGUU.answer("""{"success":true,"files":[{"url":"https://h.uguu.se/x.bin"}]}"""))
    }

    @Test
    fun `a link on another domain is not taken`() {
        assertNull(PortalHost.LITTERBOX.answer("https://evil.example/x.bin"))
        assertNull(PortalHost.ZERO_X0.answer("https://0x0.st.evil.example/x"))
        assertNull(PortalHost.ZERO_X0.answer("http://0x0.st/x"))
        assertFalse(PortalHost.anyOwns("https://user@0x0.st/x"))
        assertFalse(PortalHost.anyOwns("https://192.168.1.2/x"))
        assertTrue(PortalHost.anyOwns("https://0x0.st/s/abc/x.bin"))
    }

    @Test
    fun `a host keeps exactly the times it lists, and nothing between them`() {
        assertTrue(PortalHost.LITTERBOX.keeps(3 * DAY))
        assertTrue(PortalHost.LITTERBOX.keeps(12 * HOUR))
        assertFalse(PortalHost.LITTERBOX.keeps(13 * HOUR))
        assertFalse(PortalHost.UGUU.keeps(12 * HOUR))
        assertTrue(PortalHost.UGUU.keeps(3 * HOUR))
        assertTrue(PortalHost.TMPFILELINK.keeps(7 * DAY))
        assertTrue(PortalHost.POMF.keeps(NO_END))
        assertFalse(PortalHost.LITTERBOX.keeps(NO_END))
        assertEquals(listOf("reqtype" to "fileupload", "time" to "12h"), PortalHost.LITTERBOX.request(12 * HOUR).fields)
        assertEquals(listOf("reqtype" to "fileupload", "time" to "72h"), PortalHost.LITTERBOX.request(3 * DAY).fields)
    }

    @Test
    fun `every time offered is kept exactly by every host listed under it`() {
        for (t in Portal.KEEPS) assertTrue(Portal.keepLabel(t), PortalHost.offered.any { it.keeps(t) })
        assertEquals(listOf(PortalHost.LITTERBOX, PortalHost.ZERO_X0), PortalHost.offered.filter { it.keeps(1 * DAY) })
        assertEquals(listOf(PortalHost.ZERO_X0, PortalHost.UGUU), PortalHost.offered.filter { it.keeps(3 * HOUR) })
        assertEquals(listOf(PortalHost.ZERO_X0, PortalHost.TMPFILELINK), PortalHost.offered.filter { it.keeps(7 * DAY) })
        assertEquals(listOf(PortalHost.POMF), PortalHost.offered.filter { it.keeps(NO_END) })
        // x0.at keeps by size, so it serves its own time and no other.
        assertEquals(listOf(PortalHost.X0AT), PortalHost.offered.filter { it.keeps(X0AT_KEEP) })
        assertEquals(listOf(X0AT_KEEP), PortalHost.X0AT.times)
        assertEquals("2 to 3 months", Portal.keepLabel(X0AT_KEEP))
    }

    @Test
    fun `x0's time is the least it keeps a full piece`() {
        val days = 3 + 97 * Math.pow(1 - PortalPlan.MAX_PIECE.toDouble() / (1024L * 1024 * 1024), 2.0)
        assertTrue("$days", X0AT_KEEP <= (days * DAY).toLong())
        assertTrue("$days", X0AT_KEEP > ((days - 1) * DAY).toLong())
    }

    @Test
    fun `hosts no longer sent to stay readable for the links made on them`() {
        for (h in listOf(PortalHost.TMPFILES)) {
            assertFalse(h.sends)
            assertFalse(h in PortalHost.offered)
            for (t in Portal.KEEPS) assertFalse(h.keeps(t))
        }
        assertTrue(PortalHost.anyOwns("https://x0.at/AbCdEfGhIjKlMnOpQrStUvWx.bin"))
        assertTrue(PortalHost.anyOwns("https://tmpfiles.org/dl/1/x.bin"))
        assertEquals("https://x0.at/AbCdEfGhIjKlMnOpQrStUvWx.bin", PortalHost.X0AT.answer("https://x0.at/AbCdEfGhIjKlMnOpQrStUvWx.bin\n"))
        assertNull(PortalHost.X0AT.answer("https://x0.at.evil.example/x.bin"))
    }

    @Test
    fun `pomf and tmpfile dot link answers are read, on their own domains only`() {
        assertEquals(
            "https://pomf2.lain.la/f/ab12cd34.bin",
            PortalHost.POMF.answer("""{"success":true,"files":[{"hash":"x","name":"a.bin","url":"https://pomf2.lain.la/f/ab12cd34.bin","size":12}]}"""),
        )
        assertEquals(
            "https://d3.tfdl.net/public/2026-12-02/abc/x.enc",
            PortalHost.TMPFILELINK.answer(
                """{"fileName":"x.enc","downloadLinkEncoded":"https%3A%2F%2Fd3.tfdl.net","downloadLink":"https:\/\/d3.tfdl.net\/public\/2026-12-02\/abc\/x.enc","size":12}""",
            ),
        )
        assertEquals("https://d.tmpfile.link/public/x.enc", PortalHost.TMPFILELINK.answer("""{"downloadLink":"https://d.tmpfile.link/public/x.enc"}"""))
        assertNull(PortalHost.TMPFILELINK.answer("""{"downloadLink":"https://tfdl.net.evil.example/x.enc"}"""))
        assertNull(PortalHost.POMF.answer("https://lain.la.evil.example/f/x.bin"))
        assertEquals(".enc", PortalHost.TMPFILELINK.pieceExt)
        assertEquals(".bin", PortalHost.POMF.pieceExt)
    }

    @Test
    fun `the hosts on are every host sent to but those switched off, and pomf only when switched on`() {
        val offered = PortalHost.offered.toSet()
        val byDefault = offered - PortalHost.POMF
        assertEquals(byDefault, PortalHost.on(null, null))
        assertEquals(byDefault, PortalHost.on("", null))
        assertEquals(byDefault - PortalHost.UGUU - PortalHost.X0AT, PortalHost.on("uguu,x0at", "litterbox"))
        // 0x0.st and x0.at send again: on for everyone who never switched them off.
        assertTrue(PortalHost.ZERO_X0 in byDefault && PortalHost.X0AT in byDefault)
        assertEquals(byDefault, PortalHost.on("nothing-known", null))
        assertEquals(offered, PortalHost.on("", null, "pomf"))
        // An off-list naming pomf does not turn it on, and an opted-in list cannot turn on another host.
        assertEquals(byDefault, PortalHost.on("", null, "uguu"))
    }

    @Test
    fun `the switches are saved so that they read back the same`() {
        for (hosts in listOf(emptySet(), PortalHost.offered.toSet(), setOf(PortalHost.POMF), setOf(PortalHost.LITTERBOX, PortalHost.TMPFILELINK))) {
            val (off, optedIn) = PortalHost.saved(hosts)
            assertEquals(hosts, PortalHost.on(off, null, optedIn))
        }
    }

    @Test
    fun `an older list of the hosts on turns on the hosts added since`() {
        assertEquals(setOf(PortalHost.LITTERBOX, PortalHost.X0AT, PortalHost.TMPFILELINK), PortalHost.on(null, "litterbox"))
        assertEquals(setOf(PortalHost.X0AT, PortalHost.TMPFILELINK), PortalHost.on(null, "-"))
        // 0x0.st was there when the older list was written, so the list decides it.
        assertTrue(PortalHost.ZERO_X0 in PortalHost.on(null, "litterbox,0x0"))
    }
}

class PortalPlanTest {
    private val hosts = listOf(PortalHost.LITTERBOX, PortalHost.ZERO_X0, PortalHost.UGUU)

    @Test
    fun `every byte of every file is in exactly one part`() {
        val sizes = listOf(0L, 10L, 3_000_000_000L, 200_000_000L)
        for (scatter in listOf(false, true)) {
            val plan = PortalPlan.plan(sizes, hosts, scatter)
            sizes.forEachIndexed { i, size ->
                val parts = plan.filter { it.file == i }.sortedBy { it.offset }
                var at = 0L
                for (p in parts) {
                    assertEquals(at, p.offset)
                    at += p.length
                }
                assertEquals(size, at)
            }
            for (p in plan) {
                assertTrue(p.hosts.isNotEmpty())
                assertTrue(p.hosts.all { it.maxBytes >= PortalCrypto.sealedSize(p.length) })
            }
        }
    }

    @Test
    fun `every part tries a host a browser can read first, the rest after it in turn`() {
        val plan = PortalPlan.plan(listOf(10L, 10L, 10L), hosts, scatter = false)
        assertEquals(List(3) { PortalHost.LITTERBOX }, plan.map { it.hosts.first() })
        // The others are the fallback, and they still take turns.
        assertEquals(listOf(PortalHost.ZERO_X0, PortalHost.UGUU, PortalHost.ZERO_X0), plan.map { it.hosts[1] })
    }

    @Test
    fun `with no host a browser can read, parts take turns over the rest`() {
        val rest = listOf(PortalHost.ZERO_X0, PortalHost.UGUU)
        val plan = PortalPlan.plan(listOf(10L, 10L), rest, scatter = false)
        assertEquals(rest, plan.map { it.hosts.first() })
    }

    @Test
    fun `scatter spreads one file over every host`() {
        val plan = PortalPlan.plan(listOf(40L * 1024 * 1024), hosts, scatter = true)
        assertEquals(hosts.toSet(), plan.map { it.hosts.first() }.toSet())
    }

    @Test
    fun `no hosts is no plan`() {
        assertTrue(PortalPlan.plan(listOf(1L), emptyList(), scatter = false).isEmpty())
    }

    @Test
    fun `a host that refused twice in a send is tried last, never dropped`() {
        val order = listOf(PortalHost.ZERO_X0, PortalHost.LITTERBOX, PortalHost.X0AT)
        assertEquals(order, PortalPlan.tryOrder(order, mapOf(PortalHost.ZERO_X0 to 1)))
        assertEquals(
            listOf(PortalHost.LITTERBOX, PortalHost.X0AT, PortalHost.ZERO_X0),
            PortalPlan.tryOrder(order, mapOf(PortalHost.ZERO_X0 to PortalPlan.GIVE_UP)),
        )
        val allTired = order.associateWith { PortalPlan.GIVE_UP }
        assertEquals(order, PortalPlan.tryOrder(order, allTired))
    }

    @Test
    fun `the list is offered to the host a page can read first, even after it refused`() {
        val order = listOf(PortalHost.LITTERBOX, PortalHost.ZERO_X0, PortalHost.X0AT)
        val tired = mapOf(PortalHost.LITTERBOX to PortalPlan.GIVE_UP, PortalHost.ZERO_X0 to PortalPlan.GIVE_UP)
        assertEquals(
            listOf(PortalHost.LITTERBOX, PortalHost.X0AT, PortalHost.ZERO_X0),
            PortalPlan.listOrder(order, tired),
        )
        // With no host a page can read, the order is the pieces' order.
        val noReads = listOf(PortalHost.ZERO_X0, PortalHost.X0AT)
        assertEquals(PortalPlan.tryOrder(noReads, tired), PortalPlan.listOrder(noReads, tired))
    }

    @Test
    fun `scatter over Litterbox and x0 dot at puts pieces on both`() {
        val two = listOf(PortalHost.LITTERBOX, PortalHost.X0AT)
        val plan = PortalPlan.plan(listOf(20L * 1024 * 1024), two, scatter = true)
        assertTrue(plan.size >= 2)
        assertEquals(two.toSet(), plan.map { it.hosts.first() }.toSet())
    }
}

class PortalManifestTest {
    private val m = PortalManifest(
        "Pixel", 1L, 2L,
        listOf(ManifestFile("a.txt", 5, listOf(ManifestPart("https://litter.catbox.moe/x.bin", 2), ManifestPart("https://0x0.st/y.bin", 3)))),
    )

    @Test
    fun `a download of some files takes only those, in their order`() {
        val m = PortalManifest(
            "Phone", 1L, 2L,
            listOf(
                ManifestFile("a.jpg", 10, emptyList()),
                ManifestFile("b.mp4", 20, emptyList()),
                ManifestFile("c.txt", 30, emptyList()),
            ),
        )
        assertEquals(listOf("a.jpg", "c.txt"), m.only(setOf(2, 0)).files.map { it.name })
        assertEquals(40L, m.only(setOf(0, 2)).total)
        assertTrue(m.only(emptySet()).files.isEmpty())
        // An index past the end chooses nothing.
        assertEquals(listOf("b.mp4"), m.only(setOf(1, 7)).files.map { it.name })
    }

    @Test
    fun `a manifest reads back as written`() {
        assertEquals(m, PortalManifest.of(m.json()))
    }

    @Test
    fun `a part off the hosts, or parts that do not add up, is refused`() {
        val off = m.copy(files = listOf(m.files[0].copy(parts = listOf(ManifestPart("https://192.168.1.1/x", 5)))))
        assertNull(PortalManifest.of(off.json()))
        val short = m.copy(files = listOf(m.files[0].copy(size = 6)))
        assertNull(PortalManifest.of(short.json()))
        assertNull(PortalManifest.of("""{"v":2,"files":[]}"""))
        assertNotNull(PortalManifest.of(m.json()))
    }

    @Test
    fun `a scattered file is mended piece by piece, only its gone pieces get new addresses`() {
        val scattered = PortalManifest(
            from = "NCO-LX1", at = 1L, expires = 9L,
            files = listOf(
                ManifestFile(
                    "files.txt", 30,
                    listOf(
                        ManifestPart("https://litter.catbox.moe/a.bin", 10),
                        ManifestPart("https://uguu.se/b.bin", 10),
                        ManifestPart("https://litter.catbox.moe/c.bin", 10),
                    ),
                ),
                ManifestFile("b.jpg", 4, listOf(ManifestPart("https://uguu.se/d.bin", 4))),
            ),
            attachment = ManifestAttachment("p.png", 6, "image/png", listOf(ManifestPart("https://uguu.se/e.bin", 6))),
        )
        val mended = scattered.mended(mapOf((0 to 1) to "https://litter.catbox.moe/new.bin", (-1 to 0) to "https://litter.catbox.moe/pic.bin"), now = 5L)
        assertEquals(
            listOf("https://litter.catbox.moe/a.bin", "https://litter.catbox.moe/new.bin", "https://litter.catbox.moe/c.bin"),
            mended.files[0].parts.map { it.url },
        )
        // Lengths and order are the anchor: they never move.
        assertEquals(scattered.files[0].parts.map { it.length }, mended.files[0].parts.map { it.length })
        assertEquals(scattered.files[1], mended.files[1])
        assertEquals("https://litter.catbox.moe/pic.bin", mended.attachment!!.parts.single().url)
        assertEquals(5L, mended.at)
        assertEquals(scattered.expires, mended.expires)
        // Nothing gone, nothing moves.
        assertEquals(scattered.copy(at = 5L), scattered.mended(emptyMap(), now = 5L))
    }
}
