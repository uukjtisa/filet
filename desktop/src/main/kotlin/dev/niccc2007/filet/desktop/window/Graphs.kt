package dev.niccc2007.filet.desktop.window

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.niccc2007.filet.desktop.GraphLook
import dev.niccc2007.filet.desktop.GraphRange
import dev.niccc2007.filet.desktop.core.Readings
import dev.niccc2007.filet.desktop.core.SessionPage
import dev.niccc2007.filet.desktop.core.TrafficView
import dev.niccc2007.filet.desktop.mount.Probe
import dev.niccc2007.filet.desktop.ui.Glyph
import dev.niccc2007.filet.desktop.ui.GrowColumn
import dev.niccc2007.filet.desktop.ui.Ink
import dev.niccc2007.filet.desktop.ui.MenuEntry
import dev.niccc2007.filet.desktop.ui.MoreButton
import dev.niccc2007.filet.desktop.ui.Tip
import dev.niccc2007.filet.desktop.ui.Toggle
import dev.niccc2007.filet.desktop.ui.Txt
import dev.niccc2007.filet.desktop.ui.grow
import dev.niccc2007.filet.desktop.ui.rememberMenu
import kotlinx.coroutines.delay

private val SENT = Ink.accent
private val RECEIVED = Ink.ok
private val MEMORY = Color(0xFF9A7FE0)

/** Where it went, by source. Three told apart by anybody (checked for colour blindness on the panel's ground), then the same again. */
private val SOURCES = listOf(Color(0xFF4C8FE0), Color(0xFFD4699A), Color(0xFFA8912F))

/**
 * The window's copy of the session's record, and the clock its graphs are drawn by. What changes many
 * times a second is read only while drawing, so a new reading redraws the graphs and rebuilds nothing.
 */
internal class Session {
    val readings = Readings()
    var sources: List<String> = emptyList()
        private set

    /** Grows with every change to [readings], which are plain lists. */
    var changed by mutableLongStateOf(0L)
        private set
    var now by mutableLongStateOf(System.currentTimeMillis())
    val began: Long get() = readings.first?.from ?: now

    /** Whether the readings still reach back to the tool's start. Without the history they were let go. */
    val whole: Boolean get() = began - started < Readings.BREAK_MS
    private var started = Long.MAX_VALUE

    /** The copy lets go of what the record does. */
    fun keep(yes: Boolean) {
        if (readings.keep == yes) return
        readings.keep = yes
        changed++
    }

    fun take(p: SessionPage) {
        sources = p.sources
        started = p.began
        val old = p.old
        if (old != null) readings.fill(old, p.fine, p.width, p.count) else p.fine.forEach(readings::add)
        changed++
    }

    companion object {
        /**
         * The graphs run this far behind the clock, so the next reading is already there when the edge
         * reaches it. Drawn up to the second, a line ends short of its edge and jumps to it each time.
         */
        const val BEHIND_MS = 1_100L
    }
}

@Composable
internal fun rememberSession(tool: Tool, look: GraphLook): Session {
    val session = remember { Session() }
    LaunchedEffect(tool) {
        tool.traffic.collect { v ->
            // Behind by more than the ten minutes, or in front of a record that began again: all of it is sent.
            if (v.readings > 0 && v.readings != session.readings.count) runCatching { session.take(tool.readings(session.readings.count)) }
        }
    }
    LaunchedEffect(look.keep) { session.keep(look.keep) }
    val range by rememberUpdatedState(look.range)
    LaunchedEffect(Unit) {
        while (true) {
            session.now = System.currentTimeMillis() - Session.BEHIND_MS
            // As often as the line moves a pixel: thirty times a second at 30 s, once at the whole session.
            val across = if (range == GraphRange.SESSION) session.now - session.began else range.ms
            delay((across / ACROSS_PX).coerceIn(33, 1_000))
        }
    }
    return session
}

private const val ACROSS_PX = 700

/** Where each graph of the page is in the session. They look back together, or each alone ([GraphLook.together]). */
internal class Places {
    private val all = ArrayList<Place>()

    /** The one moved last: switched to moving together, the others come to it. */
    private var last: Place? = null

    /** Where the last graph of all was when it went, for the ones drawn in its place. */
    private var left: Long? = null

    /** A graph that comes joins the others where they are looking, when they move together. */
    fun add(p: Place, look: GraphLook, s: Session) {
        if (look.together && look.keep) p.go(if (all.isEmpty()) left else all.first().end, look, s, glide = false)
        all += p
    }

    fun remove(p: Place) {
        all -= p
        if (last === p) last = null
        if (all.isEmpty()) left = p.end
    }

    /** [p] goes to [end], null for along with now, and with it the others when they move together. */
    fun move(p: Place, end: Long?, look: GraphLook, s: Session, glide: Boolean) {
        last = p
        for (o in if (look.together) all.toList() else listOf(p)) o.go(end, look, s, glide)
    }

    fun gather(look: GraphLook, s: Session) = (last ?: all.firstOrNull { it.end != null })?.let { move(it, it.end, look, s, glide = true) }
}

/** One graph's place: [end] null goes along with now. */
internal class Place {
    var end by mutableStateOf<Long?>(null)
        private set
    private var from: GraphMath.Span? = null
    private val part = Animatable(1f)

    /** Grows with every jump that is to be glided over. */
    private var jumps by mutableLongStateOf(0L)

    fun span(look: GraphLook, s: Session): GraphMath.Span {
        val to = GraphMath.span(look.range, end, s.now, s.began)
        return from?.toward(to, part.value) ?: to
    }

    fun go(end: Long?, look: GraphLook, s: Session, glide: Boolean) {
        if (glide) {
            from = span(look, s)
            jumps++
        } else {
            from = null
        }
        this.end = end
    }

    fun turn(was: GraphRange, look: GraphLook, s: Session) {
        from = GraphMath.span(was, end, s.now, s.began)
        end = GraphMath.turned(was, look.range, end, s.now, s.began)
        jumps++
    }

    @Composable
    fun Glides() = LaunchedEffect(jumps) {
        if (jumps == 0L) return@LaunchedEffect
        part.snapTo(0f)
        part.animateTo(1f, GLIDE)
        from = null
    }
}

@Composable
private fun rememberPlace(places: Places, look: GraphLook, s: Session): Place {
    val p = remember { Place() }
    DisposableEffect(places) { places.add(p, look, s); onDispose { places.remove(p) } }
    var was by remember { mutableStateOf(look.range) }
    LaunchedEffect(look.range) {
        if (was != look.range) p.turn(was, look, s)
        was = look.range
    }
    // Without the history there is nothing to look back at.
    LaunchedEffect(look.keep) { if (!look.keep) p.go(null, look, s, glide = false) }
    p.Glides()
    return p
}

private val GLIDE = tween<Float>(240, easing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f))

// ── the panels ──────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TrafficPanel(session: Session, places: Places, traffic: State<TrafficView>, look: GraphLook, onLook: (GraphLook) -> Unit, showsMemory: Boolean, slim: Boolean, folder: (String) -> String?, modifier: Modifier) {
    val menu = rememberMenu()
    val tick = { on: Boolean, name: String -> (if (on) "✓ " else "    ") + name }
    val entries = buildList {
        add(MenuEntry.Label("GRAPHS"))
        add(MenuEntry.Item(tick(!look.two, "One graph")) { onLook(look.copy(two = false)) })
        add(MenuEntry.Item(tick(look.two, "Two graphs")) { onLook(look.copy(two = true)) })
        // Nothing to move without the history, and nothing to move with when there is one graph in all.
        if (look.keep && (look.two || (look.memory && showsMemory))) {
            add(MenuEntry.Item(tick(look.together, "Move graphs together")) {
                val now = look.copy(together = !look.together)
                onLook(now)
                if (now.together) places.gather(now, session)
            })
        }
        add(MenuEntry.Sep)
        add(MenuEntry.Label("SHOW"))
        add(MenuEntry.Item(tick(look.where, "Where it went")) { onLook(look.copy(where = !look.where)) })
        if (showsMemory) add(MenuEntry.Item(tick(look.memory, "Memory")) { onLook(look.copy(memory = !look.memory)) })
        add(MenuEntry.Item(tick(look.half, "30 s range")) { onLook(look.copy(half = !look.half)) })
    }
    val choices: @Composable RowScope.() -> Unit = {
        Ranges(look) { onLook(look.copy(range = it)) }
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Toggle(look.keep, "Keep history") { onLook(look.copy(keep = it)) }
        }
    }
    Section(
        Glyph.PULSE, "Traffic", modifier,
        actions = {
            if (!slim) choices()
            Legend("Sent", SENT, look.sent) { onLook(look.copy(sent = !look.sent, received = look.received || look.sent)) }
            Legend("Received", RECEIVED, look.received) { onLook(look.copy(received = !look.received, sent = look.sent || look.received)) }
            MoreButton(menu, entries)
        },
        under = if (slim) choices else null,
    ) {
        val moving by remember { derivedStateOf { traffic.value.let { v -> v.moving?.let { it to v.movingOut } } } }
        val beside = look.two && look.sent && look.received && !slim
        val sentAt = if (look.two && look.sent) rememberPlace(places, look, session) else null
        val receivedAt = if (look.two && look.received) rememberPlace(places, look, session) else null
        val sent: @Composable (Modifier) -> Unit = { m -> Cell(session, places, look, listOf(GraphMath.Line.SENT), sentAt, folder.takeIf { !beside }, m) { Speed({ traffic.value.sentSpeed }, "sent", moving?.takeIf { it.second }?.first) } }
        val received: @Composable (Modifier) -> Unit = { m -> Cell(session, places, look, listOf(GraphMath.Line.RECEIVED), receivedAt, folder.takeIf { !beside }, m) { Speed({ traffic.value.receivedSpeed }, "received", moving?.takeIf { !it.second }?.first) } }
        val inside = Modifier.fillMaxWidth().grow().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp)
        when {
            look.two && look.sent && look.received && slim -> GrowColumn(inside, gap = 16.dp) { sent(Modifier.grow()); received(Modifier.grow()) }
            // Where it went in a row of its own: one that wraps to a second line would make its graph the shorter of the two.
            beside -> GrowColumn(inside) {
                Row(Modifier.fillMaxWidth().grow(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    sent(Modifier.weight(1f).fillMaxHeight())
                    received(Modifier.weight(1f).fillMaxHeight())
                }
                if (look.where) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    Box(Modifier.weight(1f)) { Where(session, look, sentAt!!, listOf(GraphMath.Line.SENT), folder) }
                    Box(Modifier.weight(1f)) { Where(session, look, receivedAt!!, listOf(GraphMath.Line.RECEIVED), folder) }
                }
            }
            look.two && look.sent -> sent(inside)
            look.two -> received(inside)
            else -> {
                val lines = buildList { if (look.received) add(GraphMath.Line.RECEIVED); if (look.sent) add(GraphMath.Line.SENT) }
                Cell(session, places, look, lines, rememberPlace(places, look, session), folder, inside) { Speed({ traffic.value.let { it.sentSpeed + it.receivedSpeed } }, null, moving?.first) }
            }
        }
    }
}

@Composable
internal fun MemoryPanel(session: Session, places: Places, look: GraphLook, modifier: Modifier) {
    val place = rememberPlace(places, look, session)
    Section(Glyph.CHIP, "Memory", modifier, actions = {
        if (place.end != null) BackToNow { places.move(place, null, look, session, glide = true) }
        val used by remember { derivedStateOf { session.changed; (session.readings.last?.memory ?: 0) / 1_024f } }
        val shown by animateFloatAsState(used, COUNT)
        Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Txt(shown.toInt().toString(), 15, bold = true, oneLine = true)
            Txt("MB", 12, Ink.muted, oneLine = true)
        }
    }) {
        GrowColumn(Modifier.fillMaxWidth().grow().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp), gap = 6.dp) {
            Graph(session, places, look, place, listOf(GraphMath.Line.MEMORY), Modifier.fillMaxWidth().grow().heightIn(min = 58.dp))
            if (look.keep) Strip(session, places, look, place, listOf(GraphMath.Line.MEMORY), 24.dp)
        }
    }
}

/** A graph with its number above and its strip below, then where it went unless that is drawn elsewhere ([folder] null). */
@Composable
private fun Cell(session: Session, places: Places, look: GraphLook, lines: List<GraphMath.Line>, at: Place?, folder: ((String) -> String?)?, modifier: Modifier, number: @Composable () -> Unit) {
    val place = at ?: return
    GrowColumn(modifier) {
        Box(Modifier.fillMaxWidth().height(34.dp), contentAlignment = Alignment.CenterStart) { number() }
        Graph(session, places, look, place, lines, Modifier.fillMaxWidth().grow().padding(top = 6.dp).heightIn(min = 126.dp))
        if (look.keep) {
            Box(Modifier.padding(top = 6.dp)) { Strip(session, places, look, place, lines, 34.dp) }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                val said by remember(look) {
                    derivedStateOf {
                        session.changed
                        val end = place.end
                        val span = GraphMath.span(look.range, end, session.now, session.began)
                        when {
                            end != null -> GraphMath.clock(span.from) + " to " + GraphMath.clock(span.to)
                            look.range == GraphRange.SESSION || span.from <= session.began -> (if (session.whole) "Since Filet Desktop started, " else "Since " + GraphMath.clock(session.began) + ", ") + GraphMath.lasted(GraphMath.awake(session.readings))
                            else -> "Last " + look.range.label
                        }
                    }
                }
                Txt(said, 12, Ink.muted, oneLine = true, modifier = Modifier.weight(1f))
                if (place.end != null) BackToNow { places.move(place, null, look, session, glide = true) }
            }
        }
        if (look.where && folder != null) Where(session, look, place, lines, folder)
    }
}

@Composable
private fun BackToNow(onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Txt("Back to now", 12, Color(0xFFA9D0E0), oneLine = true)
    }
}

@Composable
private fun Ranges(look: GraphLook, onPick: (GraphRange) -> Unit) {
    Row(Modifier.background(Ink.bg, RoundedCornerShape(8.dp)).border(1.dp, Ink.edge, RoundedCornerShape(8.dp)).padding(2.dp)) {
        for (r in look.ranges) {
            val on = r == look.range
            Box(
                Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) Color(0xFF26343A) else Color.Transparent)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { onPick(r) }.padding(horizontal = 10.dp, vertical = 3.dp),
            ) { Txt(r.label, 12, if (on) Color.White else Ink.dim, bold = on, oneLine = true) }
        }
    }
}

/** A line's name, which hides and shows it. */
@Composable
private fun Legend(name: String, color: Color, on: Boolean, onClick: () -> Unit) = Tip((if (on) "Hide " else "Show ") + name.lowercase()) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 5.dp, vertical = 3.dp).alpha(if (on) 1f else 0.42f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(9.dp, 3.dp).background(color, RoundedCornerShape(2.dp)))
        androidx.compose.foundation.text.BasicText(name, style = TextStyle(color = Ink.dim, fontSize = 12.sp, textDecoration = if (on) null else TextDecoration.LineThrough), maxLines = 1)
    }
}

/** The speed now, counting to each new figure, and the file it is. */
@Composable
private fun Speed(bytes: () -> Long, way: String?, file: String?) {
    val target by remember { derivedStateOf { bytes().toFloat() } }
    val shown by animateFloatAsState(target, COUNT)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt(if (target == 0f && way == null) "Idle" else GraphMath.counting(shown), 24, bold = true, oneLine = true)
        Txt(listOfNotNull(way, file).joinToString(" · "), 12.5, Ink.muted, oneLine = true, modifier = Modifier.padding(top = 5.dp))
    }
}

private val COUNT = tween<Float>(420, easing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f))

// ── drawing ─────────────────────────────────────────────────────────────────────────────────

private fun colorOf(line: GraphMath.Line) = when (line) { GraphMath.Line.SENT -> SENT; GraphMath.Line.RECEIVED -> RECEIVED; GraphMath.Line.MEMORY -> MEMORY }

@Composable
private fun Graph(session: Session, places: Places, look: GraphLook, place: Place, lines: List<GraphMath.Line>, modifier: Modifier) {
    val memory = GraphMath.Line.MEMORY in lines
    val left = if (memory) 30.dp else 46.dp
    val text = rememberTextMeasurer()
    var hover by remember { mutableStateOf<Float?>(null) }
    val nowLook by rememberUpdatedState(look)
    // The scale follows the highest point rather than jumping to it.
    val goal by remember(lines, look.range) {
        derivedStateOf {
            session.changed
            val span = GraphMath.span(look.range, place.end, session.now, session.began)
            val most = lines.maxOfOrNull { GraphMath.highest(GraphMath.runs(session.readings, span, 400f, it)) } ?: 0f
            (if (memory) GraphMath.memoryTop(most) else GraphMath.top(most)).toFloat()
        }
    }
    val top by animateFloatAsState(goal, tween(260))
    Box(
        modifier.pointerInput(Unit) {
            // Hovered: what it was then. Dragged: it looks back.
            fun part(x: Float) = ((x - left.toPx()) / (size.width - left.toPx() - EDGE.toPx())).takeIf { it in 0f..1f }
            awaitPointerEventScope {
                var from: Pair<Float, Long>? = null
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull() ?: continue
                    when (e.type) {
                        PointerEventType.Exit -> if (from == null) hover = null
                        PointerEventType.Press -> from = c.position.x to GraphMath.span(nowLook.range, place.end, session.now, session.began).to
                        PointerEventType.Release -> from = null
                        else -> {
                            hover = part(c.position.x)
                            val f = from
                            if (f != null && c.pressed && nowLook.keep && (nowLook.range != GraphRange.SESSION || place.end != null)) {
                                val wide = GraphMath.wide(nowLook.range, session.now, session.began)
                                val end = f.second - ((c.position.x - f.first) / (size.width - left.toPx() - EDGE.toPx()) * wide).toLong()
                                places.move(place, GraphMath.hold(nowLook.range, end, session.now, session.began), nowLook, session, glide = false)
                            }
                        }
                    }
                }
            }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            session.changed
            val span = place.span(look, session)
            val x0 = left.toPx()
            val w = size.width - x0 - EDGE.toPx()
            val foot = size.height - 18.dp.toPx()
            val head = 7.dp.toPx()
            fun y(v: Float) = foot - 1.dp.toPx() - v / top * (foot - head - 2.dp.toPx())
            for (part in if (memory) listOf(0f, 1f) else listOf(0f, 0.5f, 1f)) {
                val at = foot - (foot - head) * part
                drawLine(if (part == 0f) Ink.edge else Ink.line, Offset(x0, at), Offset(x0 + w, at))
                val name = when {
                    part == 0f -> "0"
                    memory -> (goal / 1_024).toInt().toString()
                    part == 1f -> GraphMath.speed(goal.toLong()).let { if (goal < 10_000_000f) "${(goal / 1_000_000).toInt()} MB/s" else it }
                    else -> GraphMath.half(goal.toLong())
                }
                small(text, name, Offset(0f, at), middle = true)
            }
            val runs = lines.map { it to GraphMath.runs(session.readings, span, w, it) }
            clipRect(x0, 0f, x0 + w, size.height) {
                for ((line, r) in runs) line(r, x0, colorOf(line), foot, fill = line != GraphMath.Line.RECEIVED || lines.size == 1, 1.6.dp.toPx(), ::y)
            }
            val live = place.end == null
            if (live) for ((line, r) in runs) edge(r, w)?.let { (x, v) -> dot(Offset(x0 + x, y(v)), colorOf(line)) }
            val begins = maxOf(span.from, session.began)
            small(text, if (look.keep) GraphMath.clock(begins) else GraphMath.lasted(span.ms) + " ago", Offset(x0, size.height), end = false)
            small(text, if (live) "now" else GraphMath.clock(span.to), Offset(x0 + w, size.height), end = true)
            hover?.let { h ->
                val at = x0 + w * h
                drawLine(Ink.accent.copy(alpha = 0.5f), Offset(at, head), Offset(at, foot))
                GraphMath.at(session.readings, span.from + (span.ms * h).toLong())?.let { r ->
                    for (line in lines) drawCircle(colorOf(line), 3.dp.toPx(), Offset(at, y(valueOf(line, r))))
                }
            }
        }
        hover?.let { h -> Reads(session, place, look, lines, h, left) }
    }
}

private fun valueOf(line: GraphMath.Line, r: dev.niccc2007.filet.desktop.core.Reading): Float = when (line) {
    GraphMath.Line.SENT -> r.sentTop.toFloat()
    GraphMath.Line.RECEIVED -> r.receivedTop.toFloat()
    GraphMath.Line.MEMORY -> r.memory.toFloat()
}

/** What the graph under the pointer says there: every line's value, and when. */
@Composable
private fun Reads(session: Session, place: Place, look: GraphLook, lines: List<GraphMath.Line>, h: Float, left: Dp) {
    session.changed
    val span = place.span(look, session)
    val time = span.from + (span.ms * h).toLong()
    val r = GraphMath.at(session.readings, time)
    Box(Modifier.fillMaxSize()) {
        var wide by remember { mutableStateOf(0) }
        var all by remember { mutableStateOf(0) }
        Box(Modifier.fillMaxSize().onWidth { all = it })
        Column(
            Modifier.offset {
                val x0 = left.toPx()
                val at = x0 + (all - x0 - EDGE.toPx()) * h
                val gap = 10.dp.toPx()
                IntOffset((if (at + wide + gap > all) at - wide - gap else at + gap).toInt().coerceIn(0, maxOf(0, all - wide)), 4.dp.roundToPx())
            }.onWidth { wide = it }.background(Color(0xF20B1113), RoundedCornerShape(8.dp)).border(1.dp, Ink.edge, RoundedCornerShape(8.dp)).padding(horizontal = 9.dp, vertical = 6.dp),
        ) {
            if (r != null) for (line in lines.asReversed()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (line == GraphMath.Line.MEMORY) Txt("${r.memory / 1_024} MB", 12, bold = true, oneLine = true)
                else {
                    Box(Modifier.size(9.dp, 3.dp).background(colorOf(line), RoundedCornerShape(2.dp)))
                    Txt(GraphMath.speed(valueOf(line, r).toLong()), 12, bold = true, oneLine = true)
                    Txt(if (line == GraphMath.Line.SENT) "sent" else "received", 12, Ink.muted, oneLine = true)
                }
            }
            Txt(GraphMath.clock(time, seconds = true), 12, Ink.muted, oneLine = true)
        }
    }
}

private fun Modifier.onWidth(tell: (Int) -> Unit) = onSizeChanged { tell(it.width) }

/** The whole session, and the part the graph above shows. Dragged, the graph goes there. */
@Composable
private fun Strip(session: Session, places: Places, look: GraphLook, place: Place, lines: List<GraphMath.Line>, height: Dp) {
    val nowLook by rememberUpdatedState(look)
    Canvas(
        Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(8.dp)).background(Color(0xFF0F1619)).clipToBounds().pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun time(x: Float) = session.began + (x / size.width * (session.now - session.began)).toLong()
                    val t = time(down.position.x)
                    val shown = GraphMath.span(nowLook.range, place.end, session.now, session.began)
                    val wide = GraphMath.wide(nowLook.range, session.now, session.began)
                    val whole = nowLook.range == GraphRange.SESSION && place.end == null
                    // Pressed on the frame it is held where it was taken; anywhere else it comes there.
                    val held = if (whole || t !in shown.from..shown.to) wide / 2 else shown.to - t
                    if (whole || t !in shown.from..shown.to) {
                        places.move(place, GraphMath.hold(nowLook.range, t + held, session.now, session.began), nowLook, session, glide = true)
                    }
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (c.position != c.previousPosition) places.move(place, GraphMath.hold(nowLook.range, time(c.position.x) + held, session.now, session.began), nowLook, session, glide = false)
                        c.consume()
                    }
                }
            },
    ) {
        session.changed
        val all = GraphMath.Span(session.began, maxOf(session.now, session.began + 2_000))
        val runs = lines.map { it to GraphMath.runs(session.readings, all, size.width, it) }
        val most = maxOf(runs.maxOfOrNull { GraphMath.highest(it.second) } ?: 0f, if (GraphMath.Line.MEMORY in lines) 102_400f else 1_000_000f) * 1.12f
        val foot = size.height
        for ((line, r) in runs) line(r, 0f, colorOf(line), foot, fill = line != GraphMath.Line.RECEIVED || lines.size == 1, 1.2.dp.toPx()) { v -> foot - 3.dp.toPx() - v / most * (foot - 7.dp.toPx()) }
        val span = place.span(look, session)
        val x = ((span.from - all.from).toFloat() / all.ms * size.width).coerceIn(0f, size.width)
        val w = ((span.to - all.from).toFloat() / all.ms * size.width).coerceIn(0f, size.width) - x
        val wide = maxOf(w, 14.dp.toPx())
        val at = Offset(minOf(x, size.width - wide), 0f)
        val round = CornerRadius(8.dp.toPx())
        drawRoundRect(Ink.accent.copy(alpha = 0.16f), at, Size(wide, size.height), round)
        val line = 1.dp.toPx()
        drawRoundRect(Ink.accent, at + Offset(line / 2, line / 2), Size(wide - line, size.height - line), round, style = Stroke(line))
    }
}

/** How much went through each folder and drive in the part shown, as one bar and in figures. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Where(session: Session, look: GraphLook, place: Place, lines: List<GraphMath.Line>, folder: (String) -> String?) {
    val sums by remember(look, lines) {
        derivedStateOf {
            session.changed
            val span = GraphMath.span(look.range, place.end, session.now, session.began)
            GraphMath.where(session.readings, span, session.sources.size, GraphMath.Line.SENT in lines, GraphMath.Line.RECEIVED in lines).asList()
        }
    }
    if (sums.isEmpty()) return
    val all = sums.sum()
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Ink.line), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            sums.forEachIndexed { i, n -> if (n > 0) Box(Modifier.weight(maxOf(n.toFloat() / all, 0.004f)).fillMaxHeight().background(SOURCES[i % SOURCES.size])) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            sums.forEachIndexed { i, n ->
                Row(Modifier.alpha(if (n > 0) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.size(9.dp).background(SOURCES[i % SOURCES.size], RoundedCornerShape(2.dp)))
                    Txt(dev.niccc2007.filet.desktop.core.Traffic.nameOf(session.sources[i], folder), 12, Ink.dim, oneLine = true)
                    Txt(Probe.size(n), 12, bold = true, oneLine = true)
                }
            }
        }
    }
}

/** A folder's or a drive's own small graph, over the range the buttons hold. */
@Composable
internal fun SourceGraph(session: Session, look: GraphLook, source: String, modifier: Modifier) = Canvas(modifier) {
    session.changed
    val n = session.sources.indexOf(source)
    val span = GraphMath.span(look.range, null, session.now, session.began)
    val runs = if (n < 0) emptyList() else GraphMath.runs(session.readings, span, size.width, GraphMath.Line.SENT, n)
    val most = GraphMath.highest(runs)
    val foot = size.height - 1.dp.toPx()
    if (most == 0f) drawLine(Ink.edge, Offset(0f, foot), Offset(size.width, foot), 1.4.dp.toPx())
    else clipRect { line(runs, 0f, SENT, foot, fill = true, 1.4.dp.toPx()) { v -> foot - v / maxOf(most, 1_000_000f) * (size.height - 6.dp.toPx()) } }
}

private fun DrawScope.line(runs: List<List<GraphMath.Point>>, x0: Float, color: Color, foot: Float, fill: Boolean, width: Float, y: (Float) -> Float) {
    for (run in runs) {
        if (fill) {
            val under = Path()
            under.moveTo(x0 + run.first().x, foot)
            for (p in run) under.lineTo(x0 + p.x, y(p.mean))
            under.lineTo(x0 + run.last().x, foot)
            under.close()
            drawPath(under, color, alpha = 0.16f)
        }
        val over = Path()
        run.forEachIndexed { i, p -> if (i == 0) over.moveTo(x0 + p.x, y(p.high)) else over.lineTo(x0 + p.x, y(p.high)) }
        drawPath(over, color, style = Stroke(width, join = StrokeJoin.Round))
    }
}

/** Where the last run is at the graph's right edge: on it, or at its own end when nothing newer has come. */
private fun edge(runs: List<List<GraphMath.Point>>, w: Float): Pair<Float, Float>? {
    val run = runs.lastOrNull() ?: return null
    val after = run.indexOfFirst { it.x >= w }
    if (after < 0) return run.last().let { it.x to it.high }
    if (after == 0) return null
    val a = run[after - 1]
    val b = run[after]
    return w to a.high + (b.high - a.high) * ((w - a.x) / (b.x - a.x).coerceAtLeast(0.001f))
}

private fun DrawScope.dot(at: Offset, color: Color) {
    drawCircle(color, 6.5.dp.toPx(), at, alpha = 0.24f)
    drawCircle(color, 3.dp.toPx(), at)
}

private fun DrawScope.small(text: TextMeasurer, s: String, at: Offset, middle: Boolean = false, end: Boolean = false) {
    val t = text.measure(s, SMALL, maxLines = 1, softWrap = false)
    drawText(t, topLeft = Offset(if (end) at.x - t.size.width else at.x, if (middle) at.y - t.size.height / 2f else at.y - t.size.height))
}

private val SMALL = TextStyle(color = Ink.muted, fontSize = 10.5.sp)
private val EDGE = 7.dp
