@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.niccc2007.filet.desktop.window

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.desktop.ui.Btn
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.browse
import dev.niccc2007.filet.desktop.update.UpdateState
import kotlinx.coroutines.delay
import java.util.Locale

/** Who signs the page. */
private object Maker {
    const val HANDLE = "niccc2007"
    const val TAIL = "Open source, GPL-3.0, no ads, no accounts, no paywalls."
    const val SUPPORT_URL = "https://ko-fi.com/thethirdy2007"
    const val SUPPORT_TEXT = "Free and open source, always. Nothing is locked — Any value helps especially for a student like me. " +
        "You could help my daily: Public transportation, food, and school supplies/materials."

    /** The maker's mark: stroked paths on a 24-unit grid. */
    val MARK = paths("M6 18V6l12 12V6", "M4.5 20.4c5-1.6 11-2.2 15 .2")
    const val MARK_STROKE = 1.6f
}

private data class Credit(val name: String, val what: String, val licence: String)

private const val APP = "Filet Desktop"
private const val REPO = "https://github.com/uukjtisa/filet"

private val CREDITS = listOf(
    Credit("Compose Multiplatform", "draws the window", "Apache-2.0"),
    Credit("WinFsp", "phone drives in Explorer", "GPL-3.0"),
    Credit("JmDNS", "finds phones on the network", "Apache-2.0"),
    Credit("JNA", "talks to Windows", "Apache-2.0"),
    Credit("ZXing", "QR codes", "Apache-2.0"),
    Credit("Android Debug Bridge", "reaches a phone on USB", "Apache-2.0"),
    Credit("Fraunces", "the name on the card", "OFL-1.1"),
)

/** The nine colours the page reads. */
private data class Palette(
    val surface: Color, val raised: Color, val high: Color, val accentDim: Color, val accent: Color,
    val onSurface: Color, val fg2: Color, val fg3: Color, val lineSoft: Color,
) {
    val light: Boolean get() = surface.luminance() > 0.5f
}

/** From the window's own colours. The accent is muted before it goes into the plate, which must not turn into a coloured slab. */
private val PALETTE = Palette(
    surface = Ink.bg, raised = Ink.panel, high = lerp(Ink.bg, Color.White, 0.055f),
    accentDim = lerp(Ink.bg, lerp(Color(0xFF7B878C), Ink.accent, 0.45f), 0.27f), accent = Ink.accent,
    onSurface = Ink.text, fg2 = Ink.dim, fg3 = Ink.muted, lineSoft = Ink.line,
)

/** A variable font needs its axis set as well as its weight declared, or every weight draws the same with no error. */
private val FRAUNCES = FontFamily(
    Font(resource = "font/fraunces.ttf", weight = FontWeight.W700, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

/** The decelerate used for anything arriving. */
private val OUT = CubicBezierEasing(0.2f, 0.85f, 0.3f, 1f)

private fun paths(vararg d: String): List<Path> = d.map { PathParser().parsePathString(it).toPath() }

private val HEART = paths("M12 20s-7.5-4.6-7.5-9.4A4.1 4.1 0 0 1 12 8a4.1 4.1 0 0 1 7.5 2.6c0 4.8-7.5 9.4-7.5 9.4z")
private val WARN = paths("M12 4.5 21 19.5H3z", "M12 10v4.4M12 17v.01")
private val CODE = paths("m9 8-4 4 4 4M15 8l4 4-4 4")
private val FILE = paths("M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5")
private val DOWNLOAD = paths("M12 4v11M8 11l4 4 4-4M5 20h14")
private val COG = paths(
    "M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0",
    "M12 3v2.5M12 18.5V21M4.2 7.5l2.2 1.3M17.6 15.2l2.2 1.3M4.2 16.5l2.2-1.3M17.6 8.8l2.2-1.3",
)

/** Whether Windows' "Animation effects" is off. */
internal fun reduceMotion(): Boolean = runCatching {
    val on = com.sun.jna.ptr.IntByReference(1)
    val ok = com.sun.jna.Function.getFunction("user32", "SystemParametersInfoW")
        .invokeInt(arrayOf<Any>(SPI_GETCLIENTAREAANIMATION, 0, on, 0))
    ok != 0 && on.value == 0
}.getOrDefault(false)

private const val SPI_GETCLIENTAREAANIMATION = 0x1042

/** The page: the signature card, then Project, Built on, and Version last, with the update check. */
@Composable
internal fun AboutPage(tool: Tool) {
    val p = PALETTE
    val facts by tool.facts.collectAsState()
    val update by tool.update.collectAsState()
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().border(1.dp, p.lineSoft, shape).padding(bottom = 24.dp)) {
        SignatureBanner(p, "Filet Desktop Companion App. ${Maker.TAIL}")
        AboutSectionLabel("Project", p)
        SupportCard(APP, p, ::browse)
        AboutRow(WARN, "Report a problem", "Or suggest something. On GitHub", p) { browse("$REPO/issues") }
        AboutRow(CODE, "Source", REPO.removePrefix("https://"), p) { browse(REPO) }
        AboutRow(FILE, "Licence", "GNU General Public License v3.0", p) { browse("https://www.gnu.org/licenses/gpl-3.0.html") }
        AboutRow(DOWNLOAD, "Trawl", "A recommended multi-platform media downloader", p) { browse("https://github.com/uukjtisa/trawl") }
        AboutSectionLabel("Built on", p)
        CreditsBox(CREDITS, p)
        AboutSectionLabel("Version", p)
        val out = (update as? UpdateState.Available)?.offer
        AboutRow(
            COG, "v${facts.version} · ${Maker.HANDLE}",
            when (val s = update) {
                is UpdateState.Available -> "New update available · v${s.offer.version}"
                UpdateState.Checking -> "Checking..."
                UpdateState.Current -> "This is the newest."
                is UpdateState.Downloading -> "Downloading v${s.offer.version}"
                is UpdateState.Installing -> "Installing v${s.offer.version}"
                is UpdateState.Failed -> s.message
                UpdateState.Idle -> "Check for updates"
            },
            p, trailing = false, subtitleColor = if (out != null) p.accent else p.fg3,
        ) { if (out == null) tool.check() }
        if (out != null) {
            val box = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(box).background(p.accent.copy(alpha = 0.06f))
                    .border(1.dp, p.accent.copy(alpha = 0.45f), box).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (facts.canInstall) { Btn("Update now", primary = true) { tool.install(out) }; Spacer(Modifier.width(8.dp)) }
                Btn("Go to release page") { browse(out.page) }
            }
        }
    }
}

@Composable
private fun Label(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    fontSize: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) = BasicText(
    text, modifier,
    style = style.merge(TextStyle(color = color, fontSize = fontSize, lineHeight = lineHeight, letterSpacing = letterSpacing, fontWeight = fontWeight)),
    maxLines = maxLines, overflow = overflow, onTextLayout = onTextLayout,
)

/** Stroked paths on a 24-unit grid. */
@Composable
private fun Strokes(paths: List<Path>, width: Float, color: Color, modifier: Modifier) = Canvas(modifier) {
    scale(size.width / 24f, pivot = Offset.Zero) {
        for (path in paths) drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private val MARK_BACK = paths("M26,24h16l6,8h30a6,6 0 0 1 6,6v8H16V30a6,6 0 0 1 6,-6z")
private val MARK_FRONT = paths("M24,53h64a4,4 0 0 1 3.9,4.9l-5.6,24A6,6 0 0 1 80.4,86H21a4,4 0 0 1 -3.9,-4.9l5.6,-24A6,6 0 0 1 24,53z")

/** Filet's folder in the page's two tones. */
@Composable
private fun AppMark(p: Palette, modifier: Modifier) = Canvas(modifier) {
    scale(size.width / 84f, pivot = Offset.Zero) {
        drawContext.transform.translate(-12f, -13f)
        for (path in MARK_BACK) drawPath(path, p.fg2)
        for (path in MARK_FRONT) drawPath(path, p.accent)
    }
}

@Composable
private fun SignatureBanner(p: Palette, description: String) {
    val reduced = remember { reduceMotion() }

    // The flourish draws ONCE on arrival - 1100 ms, 120 ms delay, SignatureOut - and never again.
    var reveal by remember { mutableFloatStateOf(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reduced) return@LaunchedEffect
        delay(120)
        val start = withFrameNanos { it }
        var t = 0f
        while (t < 1f) t = withFrameNanos { ((it - start) / 1_100_000_000f).coerceAtMost(1f) }.also { reveal = OUT.transform(it) }
    }

    // Glare: 2.6 s streak, 6.4 s rest, 9 s cycle. Asked for frame by frame only during the streak:
    // an endless animation would redraw the window through the rest as well.
    var ambient by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(Unit) {
        if (reduced) return@LaunchedEffect
        while (true) {
            val start = withFrameNanos { it }
            var t = 0f
            // a slow shine across the card. pure vanity
            while (t < 1f) t = withFrameNanos { ((it - start) / 2_600_000_000f).coerceAtMost(1f).also { v -> ambient = v } }
            delay(6_400)
        }
    }

    // Touching the name runs one sweep by hand, to completion (cutting it off mid-streak looks
    // like a dropped frame rather than like a decision).
    var touchAt by remember { mutableLongStateOf(0L) }
    var touchPhase by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(touchAt) {
        if (touchAt == 0L || reduced) return@LaunchedEffect
        val start = withFrameNanos { it }
        var t = 0f
        while (t < 1f) t = withFrameNanos { ((it - start) / 1_100_000_000f).coerceAtMost(1f) }.also { touchPhase = it }
    }
    val touching = touchAt != 0L && touchPhase < 1f
    val phase = if (touching) touchPhase else ambient

    // The name's own width, so the streak is sized to the WORD rather than to the card.
    var nameWidth by remember { mutableFloatStateOf(0f) }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(10.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(0f to p.high, 0.55f to p.accentDim, 1f to p.surface))
            .border(1.dp, p.lineSoft, RoundedCornerShape(22.dp)),
    ) {
        // The watermark bleeds off the bottom-right corner on purpose. With `offset`, never
        // negative padding: Compose throws on a negative padding value.
        Strokes(
            Maker.MARK, Maker.MARK_STROKE,
            p.onSurface.copy(alpha = 0.09f),
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 28.dp, y = 24.dp)
                .size(158.dp)
                .rotate(-12f),
        )

        // The struck edge and the light pool: a plate rather than a panel. Almost invisible on
        // purpose; any stronger and it reads as glassy.
        Canvas(Modifier.matchParentSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.055f), Color.Transparent),
                    center = Offset(size.width * 0.22f, size.height * 0.30f),
                    radius = size.width * 0.62f,
                ),
            )
            drawLine(color = Color.White.copy(alpha = 0.07f), start = Offset(0f, 0.5f), end = Offset(size.width, 0.5f), strokeWidth = 1f)
            drawLine(
                color = Color.Black.copy(alpha = 0.18f),
                start = Offset(0f, size.height - 0.5f),
                end = Offset(size.width, size.height - 0.5f),
                strokeWidth = 1f,
            )
        }

        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The APP icon heads the card; the maker's mark stays the watermark.
                AppMark(p, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Label("BUILT BY", fontSize = 9.5.sp, letterSpacing = 0.22.em, color = p.fg2, fontWeight = FontWeight.W700)
            }
            Spacer(Modifier.height(9.dp))
            Label(
                text = Maker.HANDLE,
                style = TextStyle(
                    fontFamily = FRAUNCES,
                    fontSize = 37.sp,
                    lineHeight = 37.sp,
                    letterSpacing = 0.005.em,
                    fontWeight = FontWeight.W700,
                    // The streak is the TEXT'S OWN PAINT, never something drawn over it: an overlay
                    // composited "where the destination is opaque" lands on the whole plate.
                    brush = nameGlare(p.onSurface, p.accent, if (reduced) -1f else phase, nameWidth, p.light),
                ),
                onTextLayout = { nameWidth = it.size.width.toFloat() },
                modifier = Modifier.clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                ) { touchAt = System.currentTimeMillis() },
            )
            SignatureFlourish(reveal = reveal, ink = p.accent, modifier = Modifier.padding(top = 12.dp, bottom = 10.dp))
            Label(description, fontSize = 12.sp, lineHeight = 17.sp, color = p.fg2)
        }
    }
}

/**
 * The name's paint: its own colour with a narrow brighter band travelling across it. Negative
 * [phase] means no streak at all (reduced motion), and zero [width] means plain text.
 */
private fun nameGlare(base: Color, highlight: Color, phase: Float, width: Float, light: Boolean): Brush {
    if (width <= 1f || phase < 0f) return SolidColor(base)
    // Away from the background: toward white on dark, deeper into the accent on light.
    val lit = if (light) lerp(highlight, Color.Black, 0.25f) else lerp(highlight, Color.White, 0.55f)
    val band = width * 0.42f
    val start = -band + phase * (width + band * 2f)
    return Brush.linearGradient(
        0.00f to base,
        0.34f to base,
        0.46f to lit,
        0.54f to lit,
        0.66f to base,
        1.00f to base,
        start = Offset(start, 0f),
        end = Offset(start + band, 0f),
        tileMode = TileMode.Clamp,
    )
}

/** The engraved rule under the name: 210 x 14, a tapering line, cap, lozenge, diminishing dots. */
@Composable
private fun SignatureFlourish(reveal: Float, ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.width(210.dp).height(14.dp)) {
        val w = size.width
        val midY = size.height / 2f
        val cut = w * reveal.coerceIn(0f, 1f)
        if (cut <= 0f) return@Canvas
        clipRect(right = cut) {
            drawLine(
                brush = Brush.horizontalGradient(
                    0.00f to ink,
                    0.34f to ink.copy(alpha = 0.62f),
                    0.72f to ink.copy(alpha = 0.16f),
                    1.00f to Color.Transparent,
                ),
                start = Offset(0f, midY),
                end = Offset(w, midY),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = ink,
                start = Offset(0.8.dp.toPx(), midY - 4.dp.toPx()),
                end = Offset(0.8.dp.toPx(), midY + 4.dp.toPx()),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            val d = 4.4.dp.toPx()
            val cx = w * 0.24f
            drawPath(
                path = Path().apply {
                    moveTo(cx, midY - d)
                    lineTo(cx + d, midY)
                    lineTo(cx, midY + d)
                    lineTo(cx - d, midY)
                    close()
                },
                color = ink,
            )
            listOf(0.14f to 0.85f, 0.34f to 0.85f, 0.50f to 0.50f, 0.63f to 0.32f, 0.74f to 0.18f).forEach { (f, a) ->
                val x = w * f
                if (x < w) drawCircle(ink.copy(alpha = a), 1.6.dp.toPx(), Offset(x, midY))
            }
        }
    }
}


@Composable
private fun AboutSectionLabel(text: String, p: Palette, modifier: Modifier = Modifier) {
    Label(
        text.uppercase(Locale.US),
        fontSize = 9.5.sp,
        letterSpacing = 0.9.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = p.fg3,
        modifier = modifier.padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

/** First in Project. A tint of the accent rather than a border; blank address, no card at all. */
@Composable
private fun SupportCard(appName: String, p: Palette, onOpen: (String) -> Unit) {
    if (Maker.SUPPORT_URL.isBlank()) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(p.accent.copy(alpha = 0.11f))
            .clickable { onOpen(Maker.SUPPORT_URL) }
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Strokes(HEART, 1.7f, p.accent, Modifier.size(17.dp))
        Spacer(Modifier.size(11.dp))
        Column {
            Label("Support $appName", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.onSurface)
            Spacer(Modifier.height(2.dp))
            Label(Maker.SUPPORT_TEXT, fontSize = 10.5.sp, lineHeight = 15.sp, color = p.fg2)
            Spacer(Modifier.height(3.dp))
            Label(Maker.SUPPORT_URL.removePrefix("https://"), fontSize = 10.5.sp, color = p.accent)
        }
    }
}

@Composable
private fun AboutRow(
    icon: List<Path>,
    title: String,
    subtitle: String,
    p: Palette,
    trailing: Boolean = true,
    subtitleColor: Color = p.fg3,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Strokes(icon, 1.7f, p.fg2, Modifier.size(17.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Label(title, fontSize = 13.sp, color = p.onSurface)
            Label(subtitle, fontSize = 10.5.sp, color = subtitleColor)
        }
        if (trailing) Label("↗", fontSize = 13.sp, color = p.fg3)
    }
}

@Composable
private fun CreditsBox(credits: List<Credit>, p: Palette) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, p.lineSoft, RoundedCornerShape(12.dp))
            .background(p.raised)
            .padding(vertical = 4.dp),
    ) {
        for (c in credits) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(c.name, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = p.onSurface)
                    Label(c.what, fontSize = 10.sp, color = p.fg3)
                }
                Label(
                    c.licence,
                    fontSize = 9.sp,
                    color = p.fg2,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .border(1.dp, p.lineSoft, RoundedCornerShape(20.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}
