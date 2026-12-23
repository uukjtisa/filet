package dev.niccc2007.filet.signet

import android.content.Context
import android.content.Intent
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PathMeasure
import android.graphics.Typeface
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import dev.niccc2007.filet.R
import dev.niccc2007.filet.icons.AppIconSet
import dev.niccc2007.filet.icons.AppIconSwitch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * The opening: the app icon picked in Settings › Appearance, arriving the way its design does
 * (see [IntroMotion]), and Filet's name drawn under it.
 *
 * Trawl's intro is the pattern, and its first rule is the one that matters here too: this covers
 * the whole app until it says it is done, so a sequence that never ends is not a cosmetic fault,
 * the app is simply gone. So it never starts when the setting is off or the phone's animations
 * are off; a tap anywhere ends it; Back ends it; and a failsafe ends it after a fixed ceiling
 * whatever the clock is doing, through a finish that can only run once.
 *
 * Decision: a tap is swallowed whole. The down, every move and the lift all stop here, and the
 * opening stays on screen until the finger is up, so the tap that skips it never lands on whatever
 * is underneath. Nothing on screen says it can be tapped; a tap simply works.
 *
 * Decision: the icon is drawn from its own launcher layers, so it is exactly the icon on the home
 * screen, with no tile behind it. The one design whose tile IS the design, Tile, keeps it, cut to
 * the shape a launcher shows.
 */
object LaunchIntro {

    /** On or off, in the main store (`Prefs`' own file); on by default. */
    const val KEY_INTRO = "intro.on"

    /** Set by the first launch of this process to ask, so a rotation never replays it. */
    @Volatile
    private var played = false

    // The same file Prefs keeps, read directly because this is asked before anything else
    // exists, and a Prefs built here would read every setting to answer one.
    private fun store(context: Context) = context.getSharedPreferences("filet", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean {
        val sp = store(context)
        return sp.getBoolean(KEY_INTRO, true)
    }

    fun setEnabled(context: Context, on: Boolean) {
        store(context).edit().putBoolean(KEY_INTRO, on).apply()
    }

    /** Started from the launcher, as opposed to opening a file, a share or a shortcut. */
    fun fromLauncher(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)

    /** Whether this launch opens with it. Asking counts as playing, so it is asked once. */
    @Synchronized
    fun wanted(context: Context, launcher: Boolean): Boolean {
        val play = IntroMotion.shouldPlay(played, launcher, enabled(context), animationsOff(context))
        played = true
        return play
    }

    /** The phone's animations are off (Developer options or Remove animations). */
    internal fun animationsOff(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

/**
 * [onLift] is told once, when the curtain starts to go up (at its time, or on a skip), so what is
 * underneath can start its own entrance while it is being uncovered. [onDone] is told once, when
 * the opening is gone.
 */
@Composable
fun LaunchIntro(modifier: Modifier = Modifier, onLift: () -> Unit = {}, onDone: () -> Unit) {
    val context = LocalContext.current
    val choice = remember { AppIconSwitch.current(context) }
    val art = remember(choice) { IntroArt.load(context, choice) }
    val light = colorResource(IntroArt.lightOf(choice.colour))
    val ink = MaterialTheme.colorScheme.onSurface
    val ground = MaterialTheme.colorScheme.background

    val latest by rememberUpdatedState(onDone)
    val lifting by rememberUpdatedState(onLift)
    val ended = remember { BooleanArray(2) }
    val finish = remember {
        {
            if (!ended[0]) {
                ended[0] = true
                latest()
            }
        }
    }
    val lift = remember {
        {
            if (!ended[1]) {
                ended[1] = true
                lifting()
            }
        }
    }
    val clock = remember { mutableFloatStateOf(0f) }
    var skippedAt by remember { mutableStateOf<Float?>(null) }
    // A finger still on the glass. The opening outlives the gesture that skipped it, so that
    // gesture ends here rather than on the app underneath.
    var held by remember { mutableStateOf(false) }
    val skip = remember { { if (skippedAt == null) skippedAt = clock.floatValue } }

    // Independent of the frame loop on purpose: a stalled clock must not hold the app hostage.
    // First a skip, which fades; then, if even the fade never ran, gone.
    LaunchedEffect(Unit) {
        delay(IntroMotion.FAILSAFE_MS)
        skip()
        delay(IntroMotion.HARD_FAILSAFE_MS - IntroMotion.FAILSAFE_MS)
        lift()
        finish()
    }
    LaunchedEffect(Unit) {
        var last = 0L
        while (isActive) {
            androidx.compose.runtime.withFrameNanos { now ->
                // The first frame is the start; after it, each frame moves the timeline by at
                // most one step, so a stall pauses the opening rather than jumping it (see
                // IntroMotion.MAX_STEP_MS).
                if (last != 0L) clock.floatValue = IntroMotion.step(clock.floatValue, (now - last) / 1_000_000f)
                last = now
            }
            if (IntroMotion.curtain(clock.floatValue, skippedAt) > 0f) lift()
            if (IntroMotion.over(clock.floatValue, skippedAt) && !held) {
                lift()
                finish()
                break
            }
        }
    }
    BackHandler(onBack = skip)

    Box(
        modifier
            // Composed before the screen it covers, so it has to be lifted over it.
            .zIndex(1f)
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - IntroMotion.curtain(clock.floatValue, skippedAt) }
            .background(ground)
            .pointerInput(skip) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    held = true
                    skip()
                    try {
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        held = false
                    }
                }
            }
            // For a screen reader: the same skip, under a label that is spoken and never drawn.
            .semantics { onClick(label = "Skip") { skip(); true } },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconArt(art, choice.design, light) { clock.floatValue }
            Spacer(Modifier.height(4.dp))
            DrawnName(IntroMotion.NAME, pen = light, ink = ink) { clock.floatValue }
        }
    }
}

/** The 108-unit launcher canvas; the art sits in its middle 66, about 120dp across. */
private val ART_BOX = 196.dp

/**
 * What the band's lockup draws into the icon ([BandLockup]): how much of the icon's front still
 * stands (1 at rest), and what goes between its back and its front. The icon is cut at
 * [LockupMotion.SPLIT]; the front squashes toward [LockupMotion.FRONT_BASE].
 */
internal class IconInside(val front: () -> Float, val between: DrawScope.() -> Unit)

/**
 * The picked app icon at the opening's moment [t], in a [modifier]-sized box holding its 108-unit
 * canvas. The opening draws it whole; the band's lockup passes [inside] to open it.
 */
@Composable
internal fun IconArt(
    art: IntroArt.Layers?,
    design: String,
    light: Color,
    modifier: Modifier = Modifier.size(ART_BOX),
    inside: IconInside? = null,
    t: () -> Float,
) {
    val tile = remember { Path() }
    Canvas(
        modifier
            // Turning over needs depth, which a DrawScope transform does not have.
            .graphicsLayer {
                rotationY = IntroMotion.frame(design, t()).rotationY
                cameraDistance = 14f * density
            },
    ) {
        val f = IntroMotion.frame(design, t())
        val w = size.width
        val h = size.height
        val mid = center

        if (f.halo > 0f) {
            drawCircle(Brush.radialGradient(listOf(light.copy(alpha = f.halo), Color.Transparent), mid, w * 0.46f), w * 0.46f, mid)
        }
        if (f.burst > 0f && f.burst < 1f) {
            val spent = 1f - f.burst
            drawCircle(
                Brush.radialGradient(listOf(light.copy(alpha = 0.55f * spent), Color.Transparent), mid, w * (0.2f + 0.35f * f.burst)),
                w * (0.2f + 0.35f * f.burst), mid,
            )
            drawCircle(light.copy(alpha = 0.8f * spent), w * (0.16f + 0.34f * f.burst), mid, style = Stroke(width = 2.dp.toPx() + 8.dp.toPx() * spent))
        }
        if (f.shadow > 0f) {
            val sw = w * 0.5f * (0.7f + 0.3f * f.shadow)
            drawOval(
                Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.32f * f.shadow), Color.Transparent), Offset(mid.x, h * 0.86f), sw / 2f),
                topLeft = Offset(mid.x - sw / 2f, h * 0.86f - sw * 0.09f),
                size = Size(sw, sw * 0.18f),
            )
        }
        if (art == null) return@Canvas

        if (f.ghosts > 0f) {
            for (side in floatArrayOf(-1f, 1f)) {
                rotate(side * 16f * f.spread, Offset(mid.x, h * 0.74f)) {
                    drawLayers(art, f.ghosts, 1f, 0f, tile)
                }
            }
        }
        translate(f.dx * w, f.dy * h) {
            rotate(f.rotationZ, mid) {
                scale(f.scale, f.scale, mid) {
                    revealed(f) {
                        if (inside == null) {
                            drawLayers(art, f.alpha, f.saturation, f.wash, tile)
                        } else {
                            // Back, then what comes out of it, then the front over their feet.
                            clipRect(bottom = h * LockupMotion.SPLIT) { drawLayers(art, f.alpha, f.saturation, f.wash, tile) }
                            inside.between(this)
                            scale(1f, inside.front(), Offset(mid.x, h * LockupMotion.FRONT_BASE)) {
                                clipRect(top = h * LockupMotion.SPLIT) { drawLayers(art, f.alpha, f.saturation, f.wash, tile) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Draws [block] uncovered as far as [f] says, over the span the art occupies. */
private inline fun DrawScope.revealed(f: Frame, block: DrawScope.() -> Unit) {
    if (f.reveal >= 1f || f.revealFrom == Side.NONE) return block()
    val w = size.width
    val h = size.height
    when (f.revealFrom) {
        Side.LEFT -> {
            // A slanted edge, so it reads as a ribbon pulled across rather than a wipe.
            val x = w * (0.1f + 0.85f * f.reveal)
            val lean = w * 0.12f
            val edge = Path().apply {
                moveTo(0f, 0f); lineTo(x + lean, 0f); lineTo(x - lean, h); lineTo(0f, h); close()
            }
            clipPath(edge) { block() }
        }
        Side.BOTTOM -> clipRect(top = h * (0.86f - 0.74f * f.reveal)) { block() }
        Side.NONE -> block()
    }
}

/** The icon's layers, at [alpha], greyed by [saturation] and paled by [wash]. */
private fun DrawScope.drawLayers(art: IntroArt.Layers, alpha: Float, saturation: Float, wash: Float, tile: Path) {
    val w = size.width.toInt()
    val h = size.height.toInt()
    val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
    val filter = if (saturation >= 1f && wash <= 0f) null else ColorMatrixColorFilter(
        ColorMatrix().apply {
            setSaturation(saturation.coerceIn(0f, 1f))
            val k = 1f - wash
            val lift = 255f * wash
            postConcat(ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, lift, 0f, k, 0f, 0f, lift, 0f, 0f, k, 0f, lift, 0f, 0f, 0f, 1f, 0f)))
        },
    )
    art.back?.let { back ->
        // Cut to the 72-unit square a launcher shows, with its corners, so the tile reads as the
        // design's own tile and not as a square of background.
        val inset = size.width * (18f / 108f)
        val side = size.width - 2 * inset
        tile.reset()
        tile.addRoundRect(androidx.compose.ui.geometry.RoundRect(inset, inset, inset + side, inset + side, CornerRadius(side * 0.24f)))
        clipPath(tile) { drawIntoCanvas { c -> paint(back, w, h, a, filter, c.nativeCanvas) } }
    }
    drawIntoCanvas { c -> paint(art.fore, w, h, a, filter, c.nativeCanvas) }
}

private fun paint(d: Drawable, w: Int, h: Int, alpha: Int, filter: android.graphics.ColorFilter?, canvas: android.graphics.Canvas) {
    d.setBounds(0, 0, w, h)
    d.alpha = alpha
    d.colorFilter = filter
    d.draw(canvas)
}

/**
 * The name, each letter's outline traced as a pen would while the letter rises into place, the
 * letters overlapping, each filling as its trace closes, then one light across the finished word.
 * The timeline is [IntroMotion]'s.
 *
 * Decision: Fraunces, the face the signature card signs with (see FiletType), at a display
 * weight. The name in the opening is the same thing the card is, a maker's mark, and in the system
 * face it read as a label. The outline being traced is the face's own, serifs and all, so the
 * pen follows the strokes a display serif is drawn with rather than a sans-serif's even ones. If
 * the font cannot be read, the system face stands in rather than nothing.
 */
@Composable
private fun DrawnName(text: String, pen: Color, ink: Color, t: () -> Float) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val name = remember(text, density) {
        NamePath.of(
            context, text,
            textPx = with(density) { 48.sp.toPx() },
            strokePx = with(density) { 1.4.dp.toPx() },
            risePx = with(density) { 10.dp.toPx() },
        )
    }
    Canvas(Modifier.size(with(density) { name.width.toDp() }, with(density) { name.height.toDp() })) {
        val now = t()
        if (IntroMotion.letterTrace(now, 0) <= 0f) return@Canvas
        drawIntoCanvas { c ->
            name.draw(c.nativeCanvas, pen, ink, IntroMotion.sheen(now)) { i, pose ->
                pose.trace = IntroMotion.letterTrace(now, i)
                pose.fill = IntroMotion.letterFill(now, i)
                pose.outline = 1f - pose.fill
                pose.drop = (1f - IntroMotion.letterRise(now, i)) * name.rise
            }
        }
    }
}

/** One letter's moment, filled in by whoever draws the name. Reused across letters and frames. */
internal class LetterPose {
    /** How much of the outline is traced, 0..1. */
    var trace = 1f

    /** How solid the letter is, 0..1. */
    var fill = 1f

    /** How strongly the traced outline shows, 0..1. */
    var outline = 0f

    /** Down from its place, in px (up is negative). */
    var drop = 0f

    /** Turned about its foot, in degrees. */
    var turn = 0f

    fun reset() {
        trace = 1f; fill = 1f; outline = 0f; drop = 0f; turn = 0f
    }
}

/**
 * Draws the name: each letter as [pose] says, then the light at [sheen] (0 and 1 draw nothing)
 * across the solid word. The opening and the band's lockup both draw through this.
 */
internal fun NamePath.draw(
    canvas: android.graphics.Canvas,
    pen: Color,
    ink: Color,
    sheen: Float,
    pose: (Int, LetterPose) -> Unit,
) {
    letters.forEachIndexed { i, letter ->
        val p = this.pose
        p.reset()
        pose(i, p)
        if (p.trace <= 0f && p.fill <= 0f) return@forEachIndexed
        canvas.save()
        canvas.translate(0f, p.drop)
        if (p.turn != 0f) canvas.rotate(p.turn, letter.footX, letter.footY)
        if (p.fill > 0f) {
            fillPaint.color = ink.copy(alpha = p.fill).toArgb()
            canvas.drawPath(letter.whole, fillPaint)
        }
        if (p.outline > 0f && p.trace > 0f) {
            strokePaint.color = pen.copy(alpha = p.outline).toArgb()
            var budget = p.trace * letter.length
            var head: PathMeasure? = null
            var headAt = 0f
            for (m in letter.contours) {
                if (budget <= 0f) break
                val d = minOf(budget, m.length)
                scratch.reset()
                m.getSegment(0f, d, scratch, true)
                canvas.drawPath(scratch, strokePaint)
                head = m
                headAt = d
                budget -= d
            }
            // The pen's tip, while this letter is still being written.
            if (p.trace < 1f && head != null && head.getPosTan(headAt, tip, null)) {
                tipPaint.color = pen.copy(alpha = 0.9f * p.outline).toArgb()
                canvas.drawCircle(tip[0], tip[1], tipRadius, tipPaint)
            }
        }
        canvas.restore()
    }
    drawSheen(canvas, pen, sheen)
}

/** One light across the solid word, inside its letters only. */
private fun NamePath.drawSheen(canvas: android.graphics.Canvas, pen: Color, sheen: Float) {
    if (sheen <= 0f || sheen >= 1f) return
    val band = width * 0.28f
    val x = -band + (width + 2 * band) * sheen
    sheenPaint.shader = android.graphics.LinearGradient(
        x - band, 0f, x + band, height * 0.35f,
        intArrayOf(0, pen.copy(alpha = 0.75f).toArgb(), 0),
        floatArrayOf(0f, 0.5f, 1f),
        android.graphics.Shader.TileMode.CLAMP,
    )
    canvas.save()
    canvas.clipPath(whole)
    canvas.drawRect(0f, 0f, width, height, sheenPaint)
    canvas.restore()
}

/** The name as one outline per letter, each letter's contours in the order the face draws them. */
internal class NamePath private constructor(
    val letters: List<Letter>,
    val whole: android.graphics.Path,
    val width: Float,
    val height: Float,
    val rise: Float,
    val tipRadius: Float,
    stroke: Float,
) {
    /** [footX], [footY]: the middle of the letter's foot, which it turns about. */
    class Letter(
        val whole: android.graphics.Path,
        val contours: List<PathMeasure>,
        val length: Float,
        val footX: Float,
        val footY: Float,
    )

    /** Working state for [draw], kept here so a frame allocates nothing. */
    internal val pose = LetterPose()
    internal val scratch = android.graphics.Path()
    internal val tip = FloatArray(2)

    val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.FILL }
    val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    val tipPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val sheenPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    companion object {
        /** Fraunces at a display weight: heavy enough to fill with presence, light enough to show its contrast. */
        private const val WEIGHT = "'wght' 640"

        // if the font won't load, use the boring one
        private fun face(context: Context): Typeface = runCatching { context.resources.getFont(R.font.fraunces) }
            .getOrNull() ?: Typeface.create("serif", Typeface.BOLD)

        fun of(context: Context, text: String, textPx: Float, strokePx: Float, risePx: Float): NamePath {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                typeface = face(context)
                textSize = textPx
                // make it bold, if the phone knows how
                runCatching { setFontVariationSettings(WEIGHT) }
            }
            val pad = strokePx * 3f
            val baseline = pad - paint.fontMetrics.ascent
            val whole = android.graphics.Path()
            val letters = ArrayList<Letter>(text.length)
            for (i in text.indices) {
                // Placed by the whole run's advance, so the pairs the face kerns stay kerned.
                val x = pad + paint.getRunAdvance(text, 0, text.length, 0, text.length, false, i)
                val glyph = android.graphics.Path()
                paint.getTextPath(text, i, i + 1, x, baseline, glyph)
                whole.addPath(glyph)
                val contours = ArrayList<PathMeasure>()
                val walk = PathMeasure(glyph, false)
                var total = 0f
                do {
                    val len = walk.length
                    if (len > 0f) {
                        val one = android.graphics.Path()
                        walk.getSegment(0f, len, one, true)
                        contours += PathMeasure(one, false)
                        total += len
                    }
                } while (walk.nextContour())
                val box = android.graphics.RectF()
                glyph.computeBounds(box, true)
                letters += Letter(glyph, contours, total, footX = box.centerX(), footY = baseline)
            }
            val bounds = android.graphics.RectF()
            whole.computeBounds(bounds, true)
            return NamePath(
                letters, whole,
                width = bounds.right + pad,
                // Room below for a letter still rising.
                height = baseline + paint.fontMetrics.descent + risePx,
                rise = risePx,
                tipRadius = strokePx * 2.2f,
                stroke = strokePx,
            )
        }
    }
}

/** The picked icon's own launcher layers, and its colours. */
internal object IntroArt {

    /** [back] only where the design draws a tile of its own; the rest are transparent. */
    class Layers(val back: Drawable?, val fore: Drawable)

    fun load(context: Context, choice: AppIconSwitch.Choice): Layers? = runCatching {
        val id = AppIconSet.ICON[choice.design + "." + choice.colour] ?: return null
        val icon = ContextCompat.getDrawable(context, id) as? AdaptiveIconDrawable ?: return null
        val back = icon.background?.takeUnless { it is ColorDrawable && it.alpha == 0 }
        val fore = icon.foreground ?: return null
        Layers(back?.mutate(), fore.mutate())
    }.getOrNull()

    /**
     * The light shade of an icon colour, for the glow and the pen. The generated resources are
     * named after the release blues they are turned from, so this is the same name in every
     * colour, and each build's own resources give its own shade.
     */
    fun lightOf(colour: String): Int = when (colour) {
        "ember" -> R.color.appicon_ember_ff7fa8b8
        "moss" -> R.color.appicon_moss_ff7fa8b8
        "ink" -> R.color.appicon_ink_ff7fa8b8
        else -> R.color.appicon_slate_ff7fa8b8
    }
}
