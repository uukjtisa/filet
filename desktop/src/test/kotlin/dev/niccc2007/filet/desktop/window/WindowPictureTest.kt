package dev.niccc2007.filet.desktop.window

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import dev.niccc2007.filet.desktop.AddressHow
import dev.niccc2007.filet.desktop.AddressUrl
import dev.niccc2007.filet.desktop.Endpoint
import dev.niccc2007.filet.desktop.HostAddress
import dev.niccc2007.filet.desktop.KnownPhone
import dev.niccc2007.filet.desktop.Peer
import dev.niccc2007.filet.desktop.Share
import dev.niccc2007.filet.desktop.core.Facts
import dev.niccc2007.filet.desktop.core.Names
import dev.niccc2007.filet.desktop.core.Shown
import dev.niccc2007.filet.desktop.core.TrafficView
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
    private val wave = List(60) { i -> if (i < 14) 0L else (9_000_000 + 3_500_000 * kotlin.math.sin(i * 0.7)).toLong() }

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
            wave, wave.map { it / 8 }, 24_600_000, 2_100_000, "Holiday.mp4", 3_200_000_000, 410_000_000,
            mapOf("D:\\Pictures" to 2_900_000_000, "D:\\Work" to 310_000_000), mapOf("D:\\Pictures" to wave),
        ),
    )
    private val first = busy + mapOf(
        Names.SHARES to emptyList<Share>(), Names.RUNNING to false, Names.ADDRESS to null, Names.ENDPOINTS to emptyList<Endpoint>(),
        Names.PEERS to emptyList<Peer>(), Names.KNOWN to emptyList<KnownPhone>(), Names.MOUNTS to emptyList<MountView>(),
        Names.PLUGGED to emptyList<PluggedController.Phone>(), Names.TRAFFIC to TrafficView(),
    )
    private val trouble = busy + mapOf(
        Names.MISSING to listOf(shares[1]), Names.TRAFFIC to TrafficView(),
        Names.MOUNTS to listOf(MountView(drive, null, false)), Names.NOTICES to listOf("Spare phone answers again, and moved to Y:."),
        Names.UPDATE to UpdateState.Available(Offer("0.3.1", "t", "https://example.org", "", Asset("a.msi", "", 1, ""))),
        Names.PLUGGED to listOf(PluggedController.Phone("u", "My phone", state = PluggedController.State.ALLOW)),
    )

    private fun draw(name: String, values: Map<String, Any?>, page: String? = null, width: Int = 1100, height: Int = 1000) {
        val core = CoreLink("b", values.mapValues { MutableStateFlow(it.value) }, emptyMap()).also { it.open() }
        val link = WindowLink(core.port, core.token, "b")
        try {
            val tool = Tool(link, CoroutineScope(Dispatchers.Default))
            runBlocking { withTimeout(5_000) { tool.facts.first { it.name.isNotEmpty() }; tool.shares.first { it == values[Names.SHARES] }; tool.traffic.first { it == values[Names.TRAFFIC] } } }
            Thread.sleep(150)
            ImageComposeScene(width, height, Density(1f)).use { scene ->
                scene.setContent { Box(Modifier.fillMaxSize().background(Ink.bg)) { Home(tool, Shown(1, up = true, page = page)) } }
                for (i in 0L..90L) scene.render(i * 16_000_000)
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
    @Test fun `a first start`() = draw("first-start", first, height = 620)

    @Test fun `with nothing moving, the graph's line lies along the bottom`() {
        draw("idle", first, height = 620)
        val png = javax.imageio.ImageIO.read(File("build/pictures/idle.png"))
        // The graph is between the panel's sides, right of the Sharing panel; its foot is near 219.
        val row = (210..222).maxOf { y -> (330..1050).count { x -> java.awt.Color(png.getRGB(x, y)).let { it.blue > 140 && it.blue > it.red + 30 } } }
        assertTrue("$row of 721 points of the line are drawn", row > 700)
    }

    @Test fun `with problems`() = draw("problems", trouble)
    @Test fun `in a narrow window`() = draw("narrow", busy, width = 640, height = 1500)
    @Test fun `settings from the top`() = draw("settings", busy, page = "starting")
    @Test fun `settings at About`() = draw("about", busy, page = "about", height = 900)
    @Test fun `settings at the version`() = draw("updates", trouble, page = "updates", height = 760)
}
