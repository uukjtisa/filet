package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import dev.niccc2007.filet.desktop.AddressHow
import dev.niccc2007.filet.desktop.AddressUrl
import dev.niccc2007.filet.desktop.Endpoint
import dev.niccc2007.filet.desktop.GraphLook
import dev.niccc2007.filet.desktop.GraphRange
import dev.niccc2007.filet.desktop.HostAddress
import dev.niccc2007.filet.desktop.KnownPhone
import dev.niccc2007.filet.desktop.Peer
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.core.Facts
import dev.niccc2007.filet.desktop.core.IndexFacts
import dev.niccc2007.filet.desktop.core.Names
import dev.niccc2007.filet.desktop.core.Reading
import dev.niccc2007.filet.desktop.core.Readings
import dev.niccc2007.filet.desktop.core.SessionPage
import dev.niccc2007.filet.desktop.core.Shown
import dev.niccc2007.filet.desktop.core.Traffic
import dev.niccc2007.filet.desktop.core.TrafficView
import dev.niccc2007.filet.desktop.index.WhoIndexes
import dev.niccc2007.filet.desktop.link.CoreLink
import dev.niccc2007.filet.desktop.link.WindowLink
import dev.niccc2007.filet.desktop.mount.Attached
import dev.niccc2007.filet.desktop.mount.Space
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.MountView
import dev.niccc2007.filet.desktop.update.Asset
import dev.niccc2007.filet.desktop.update.Offer
import dev.niccc2007.filet.desktop.update.UpdateState
import dev.niccc2007.filet.desktop.usb.PluggedController
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every state of the window drawn off screen, over the real link, with made-up data. It proves each
 * one draws and that every value it needs crosses; the pictures are in `build/pictures`.
 */
class WindowPictureTest {

    private val phone = KnownPhone("l", "Living room phone", "Living room phone", "192.168.1.31", 8080, "k7mq2x", deviceId = "l", letter = 'Z', keep = true)
    private val away = KnownPhone("s", "Spare phone", "Spare phone", "192.168.1.60", 8080, "p4rt9b", deviceId = "s", letter = 'Y', keep = true)
    private fun peer(name: String, host: String, id: String, w: Boolean) = Peer(name, host, 8080, false, "/a/", "Whole phone", w, id, listOf(host))
    private val drive = Attached(phone.target, "Z:", own = true)
    private fun endpoint(s: Share, code: String) = Endpoint(
        s.name, s.path, "http://192.168.1.20:8080/a/$code/", s.writable, listOf(AddressUrl("Wi-Fi", "192.168.1.20", "http://192.168.1.20:8080/a/$code/")),
        code = code, port = 8080, hosts = listOf("192.168.1.20"),
    )
    private val shares = listOf(Share("D:\\Pictures", "Pictures", false), Share("D:\\Work", "Work", true, user = "guest", ha1 = "x"))
    private val zDrive = Traffic.drive("Z:", "Living room phone")

    /** Three hours, with a sleep in them: copies from and to each of the three, and one going on now. */
    private fun session(): SessionPage {
        val now = System.currentTimeMillis()
        val r = Readings()
        val from = now - 3 * 3_600_000L
        var at = from
        while (at < now - 500) {
            val fine = now - at < 600_000
            val ms = if (fine) 500L else 10_000L
            at += ms
            val min = (at - from) / 60_000.0
            if (min in 80.0..95.0) continue
            val wave = (1 + 0.22 * kotlin.math.sin(at / 7_000.0)) * ms / 1_000
            val a = if (min in 22.0..31.0 || min > 178) (24_000_000 * wave).toLong() else if (min in 14.0..14.4) (58_000_000 * wave).toLong() else 0L
            val b = if (min in 40.0..46.0 || min in 130.0..137.0) (8_000_000 * wave).toLong() else 0L
            val c = if (min in 150.0..158.0) (17_000_000 * wave).toLong() else 0L
            r.add(Reading.step(at - ms, at, a + c, b + a / 11, ((90 + min / 4) * 1_024).toInt() + if (min in 100.0..120.0) 98_000 else 0, mapOf(0 to longArrayOf(a, a / 11), 1 to longArrayOf(0, b), 2 to longArrayOf(c, 0))))
        }
        val (old, fine) = r.all()
        return SessionPage(r.count, r.width, old, fine, listOf("D:\\Pictures", "D:\\Work", zDrive), from)
    }
    /** One still reading, up to the moment it is drawn. */
    private fun none() = SessionPage(1, Readings.FIRST_WIDTH, emptyList(), listOf(Reading.step(System.currentTimeMillis() - 40_000, System.currentTimeMillis(), 0, 0, 82_000, emptyMap())), emptyList(), System.currentTimeMillis() - 40_000)

    private val busy: Map<String, Any?> = mapOf(
        Names.FACTS to Facts(
            "Office PC", "pc", "0.3.0", 8080, 1, autostart = true, trayAtStart = true, usesLetters = true, ownDrives = true, choosesDrives = true,
            canInstall = true, canUninstall = true,
        ),
        Names.SHOWN to Shown(1, up = true), Names.SHARES to shares, Names.RUNNING to true, Names.ADDRESS to "http://192.168.1.20:8080/",
        Names.PORT to 8080, Names.ENDPOINTS to listOf(endpoint(shares[0], "k7mq2x"), endpoint(shares[1], "p4rt9b")),
        Names.ADDRESSES to listOf(HostAddress("192.168.1.20", 24, "Wi-Fi"), HostAddress("192.168.56.1", 24, "Virtual adapter")),
        Names.CHOSEN to HostAddress("192.168.1.20", 24, "Wi-Fi"), Names.HOW to AddressHow.HAND,
        Names.PEERS to listOf(peer("Living room phone", "192.168.1.31", "l", true), peer("Old tablet", "192.168.1.44", "o", false)),
        Names.KNOWN to listOf(phone, away), Names.MOUNTS to listOf(MountView(drive, Space(79_000_000_000, 49_000_000_000), true)),
        Names.PLUGGED to listOf(PluggedController.Phone("u", "My phone", "NCO-LX1", "12", PluggedController.State.ON, "13:12", auto = true)),
        Names.TRAFFIC to TrafficView(
            9, 24_600_000, 2_100_000, "Holiday.mp4", true, 3_200_000_000, 410_000_000,
            mapOf("D:\\Pictures" to 2_900_000_000, "D:\\Work" to 310_000_000, zDrive to 1_400_000_000),
        ),
    )
    private val first = busy + mapOf(
        Names.SHARES to emptyList<Share>(), Names.RUNNING to false, Names.ADDRESS to null, Names.ENDPOINTS to emptyList<Endpoint>(),
        Names.PEERS to emptyList<Peer>(), Names.KNOWN to emptyList<KnownPhone>(), Names.MOUNTS to emptyList<MountView>(),
        Names.PLUGGED to emptyList<PluggedController.Phone>(), Names.TRAFFIC to TrafficView(1),
    )
    private val trouble = busy + mapOf(
        Names.MISSING to listOf(shares[1]), Names.TRAFFIC to TrafficView(1),
        Names.MOUNTS to listOf(MountView(drive, null, false)), Names.NOTICES to listOf("Spare phone answers again, and moved to Y:."),
        Names.UPDATE to UpdateState.Available(Offer("0.3.1", "t", "https://example.org", "", Asset("a.msi", "", 1, ""))),
        Names.PLUGGED to listOf(PluggedController.Phone("u", "My phone", state = PluggedController.State.ALLOW)),
    )

    private fun draw(name: String, values: Map<String, Any?>, page: String? = null, width: Int = 1100, height: Int = 860, look: GraphLook = GraphLook(), touch: (ImageComposeScene) -> Unit = {}) {
        val facts = (values[Names.FACTS] as Facts).copy(graph = look)
        val record = { if ((values[Names.TRAFFIC] as TrafficView).readings > 1) session() else none() }
        val core = CoreLink("b", (values + (Names.FACTS to facts)).mapValues { MutableStateFlow(it.value) }, mapOf("readings" to { _ -> record() }, "graph" to { _ -> null })).also { it.open() }
        val link = WindowLink(core.port, core.token, "b")
        try {
            val tool = Tool(link, CoroutineScope(Dispatchers.Default))
            runBlocking { withTimeout(5_000) { tool.facts.first { it.name.isNotEmpty() }; tool.shares.first { it == values[Names.SHARES] }; tool.traffic.first { it == values[Names.TRAFFIC] } } }
            Thread.sleep(150)
            ImageComposeScene(width, height, Density(1f)).use { scene ->
                scene.setContent { Box(Modifier.fillMaxSize().background(Ink.bg)) { Home(tool, Shown(1, up = true, page = page)) } }
                for (i in 0L..60L) scene.render(i * 16_000_000)
                // The session's readings come over the link, in their own time.
                Thread.sleep(250)
                for (i in 61L..90L) scene.render(i * 16_000_000)
                touch(scene)
                val png = scene.render(1_600_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes
                assertTrue("$name drew nothing", png.size > 10_000)
                File("build/pictures").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            }
        } finally {
            link.close()
            core.close()
        }
    }

    @Test fun `the dashboard while something is copying`() = draw("dashboard", busy)
    @Test fun `a first start`() = draw("first-start", first)
    @Test fun `on two graphs`() = draw("two-graphs", busy, look = GraphLook(range = GraphRange.TEN, two = true))
    @Test fun `without the history, sliding`() = draw("sliding", busy, look = GraphLook(range = GraphRange.TWO, keep = false))
    @Test fun `with nothing extra shown`() = draw("plain", busy, look = GraphLook(range = GraphRange.HALF, where = false, memory = false))
    private fun index(i: IndexFacts) = busy + (Names.FACTS to (busy[Names.FACTS] as Facts).copy(index = i))
    @Test fun `the index, read by Filet Explorer`() = draw("index-explorer", index(IndexFacts(WhoIndexes.EXPLORER, bytes = 34_000_000)), page = "index")
    @Test fun `the index, deleted`() = draw("index-off", index(IndexFacts(WhoIndexes.OWN, off = true)), page = "index")
    @Test fun `sharing this PC`() = draw("share-pc", first) { scene ->
        // The button at the right end of the panel's own line.
        val before = scene.render(1_500_000_000).toComposeImageBitmap().toAwtImage()
        val at = (0 until before.height).firstNotNullOf { y -> (before.width - 1 downTo 0).firstOrNull { x -> y > 380 && before.getRGB(x, y) and 0xFFFFFF == Ink.primary.toArgb() and 0xFFFFFF }?.let { Offset(it - 30f, y + 12f) } }
        var t = 1_510_000_000L
        for ((type, down) in listOf(PointerEventType.Move to false, PointerEventType.Press to true, PointerEventType.Release to false)) {
            scene.sendPointerEvent(type, at, buttons = PointerButtons(isPrimaryPressed = down), button = if (type == PointerEventType.Move) null else PointerButton.Primary)
            scene.render(t); t += 16_000_000
        }
        // Each drive is asked for its size, which a sleeping one takes its time over.
        for (i in 0..40) { Thread.sleep(100); scene.render(t); t += 16_000_000 }
    }
    @Test fun `in a big window`() = draw("big", busy, width = 1880, height = 990)

    /**
     * How wide the frame is on each graph's strip after the left one was dragged. A strip that goes
     * along with the whole session is framed from end to end; one that looks back, only a small part.
     */
    private fun dragged(together: Boolean): Pair<Int, Int> {
        fun picture(name: String) = javax.imageio.ImageIO.read(File("build/pictures/$name.png"))
        val name = if (together) "together" else "alone"
        val look = GraphLook(two = true, together = together, where = false, memory = false)
        draw("$name-before", busy, look = look)
        val before = picture("$name-before")
        draw("$name-after", busy, look = look) { scene ->
            val y = strip(before).toFloat()
            var t = 91L
            fun send(type: PointerEventType, x: Float, down: Boolean) {
                scene.sendPointerEvent(type, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = down), button = if (type == PointerEventType.Move) null else PointerButton.Primary)
                scene.render(t++ * 16_000_000)
            }
            send(PointerEventType.Move, 420f, false)
            send(PointerEventType.Press, 420f, true)
            for (i in 1..5) send(PointerEventType.Move, 420f + i * 8, true)
            send(PointerEventType.Release, 460f, false)
            for (i in 0..30) scene.render(t++ * 16_000_000)
        }
        val after = picture("$name-after")
        val y = strip(before) - 17
        return framed(after, y, 320, 676) to framed(after, y, 706, 1062)
    }

    @Test fun `a strip dragged moves every graph when they move together`() {
        val (own, other) = dragged(together = true)
        assertTrue("the dragged one: $own", own < 120)
        assertTrue("the one beside it: $other", other < 120)
    }

    @Test fun `and only its own when they don't`() {
        val (own, other) = dragged(together = false)
        assertTrue("the dragged one: $own", own < 120)
        assertTrue("the one beside it: $other", other > 280)
    }

    /** How many points of row [y] between [from] and [to] are the frame's colour. */
    private fun framed(png: java.awt.image.BufferedImage, y: Int, from: Int, to: Int): Int = (from until to).count { x ->
        java.awt.Color(png.getRGB(x, y)).let { Math.abs(it.red - 0x7F) < 26 && Math.abs(it.blue - 0xB8) < 26 }
    }

    /** The first row down the left graph's middle that belongs to the strip's frame. */
    private fun strip(png: java.awt.image.BufferedImage): Int {
        val y = (300 until 480).firstOrNull { y -> framed(png, y, 340, 640) > 280 }
        return (y ?: error("no strip found")) + 17
    }

    @Test fun `with nothing moving, the graph's line lies along the bottom`() {
        draw("idle", first)
        val png = javax.imageio.ImageIO.read(File("build/pictures/idle.png"))
        // Right of the scale, along the graph's foot, whichever row of the panel that is.
        // The strip under it has a border of the same colour, which begins further left.
        fun blue(x: Int, y: Int) = java.awt.Color(png.getRGB(x, y)).let { it.blue > 140 && it.blue > it.red + 30 }
        val row = (150..600).filter { y -> (326..356).none { x -> blue(x, y) } }.maxOf { y -> (370..1040).count { x -> java.awt.Color(png.getRGB(x, y)).let { it.blue > 140 && it.blue > it.red + 30 } } }
        assertTrue("$row of 671 points of the line are drawn", row > 600)
    }

    @Test fun `with problems`() = draw("problems", trouble)
    @Test fun `in a narrow window`() = draw("narrow", busy, width = 640, height = 1900)
    @Test fun `settings from the top`() = draw("settings", busy, page = "starting")
    @Test fun `settings at About`() = draw("about", busy, page = "about", height = 900)
    @Test fun `settings at the version`() = draw("updates", trouble, page = "updates", height = 760)
}
