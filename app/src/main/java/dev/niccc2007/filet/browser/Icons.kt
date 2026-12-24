package dev.niccc2007.filet.browser

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Filet's glyph set, built from the SVG path data in the approved UI mock.
 *
 * Declared here rather than pulled from `material-icons-extended`, which adds several
 * thousand vectors and a few MB to the APK to use about forty of them. It also keeps the
 * mock authoritative: each `d` string below is the one the mock renders, so the app and the
 * design reference cannot drift.
 *
 * Two builders because the mock uses two idioms: most icons are 1.7px strokes on a 24-unit
 * grid, a few are solid fills.
 */
private fun stroke(name: String, vararg d: String, width: Float = 1.7f): ImageVector {
    val b = ImageVector.Builder(
        name = name, defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    )
    for (spec in d) {
        b.addPath(
            pathData = PathParser().parsePathString(spec).toNodes(),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return b.build()
}

/** Strokes and fills in one glyph, for the few the mock draws with both. */
private fun mixed(name: String, strokes: List<String>, fills: List<String>, width: Float = 1.7f): ImageVector {
    val b = ImageVector.Builder(
        name = name, defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    )
    for (spec in fills) {
        b.addPath(pathData = PathParser().parsePathString(spec).toNodes(), fill = SolidColor(Color.White))
    }
    for (spec in strokes) {
        b.addPath(
            pathData = PathParser().parsePathString(spec).toNodes(),
            fill = null,
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return b.build()
}

private fun filled(name: String, vararg d: String): ImageVector {
    val b = ImageVector.Builder(
        name = name, defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 24f, viewportHeight = 24f,
    )
    for (spec in d) {
        b.addPath(pathData = PathParser().parsePathString(spec).toNodes(), fill = SolidColor(Color.White))
    }
    return b.build()
}

/**
 * The launcher icon, as an in-app vector.
 *
 * Two tones, drawn on the launcher's own 108-unit grid with the same two path strings as
 * `res/drawable/ic_launcher_foreground.xml` - so the mark in the sidebar is the mark on the
 * home screen, and they cannot drift apart.
 *
 * @param body the darker folder body; @param flap the accent front flap. Passed in rather
 *   than hard-coded so the icon takes the active palette instead of staying Slate-blue when
 *   the app is Ember.
 */
fun appIcon(body: Color, flap: Color): ImageVector {
    val b = ImageVector.Builder(
        name = "filet", defaultWidth = 24.dp, defaultHeight = 24.dp,
        viewportWidth = 108f, viewportHeight = 108f,
    )
    b.addPath(
        pathData = PathParser()
            .parsePathString("M26,24h16l6,8h30a6,6 0 0 1 6,6v8H16V30a6,6 0 0 1 6,-6z")
            .toNodes(),
        fill = SolidColor(body),
    )
    b.addPath(
        pathData = PathParser()
            .parsePathString(
                "M24,53h64a4,4 0 0 1 3.9,4.9l-5.6,24A6,6 0 0 1 80.4,86H21a4,4 0 0 1 " +
                    "-3.9,-4.9l5.6,-24A6,6 0 0 1 24,53z"
            )
            .toNodes(),
        fill = SolidColor(flap),
    )
    return b.build()
}

object FiletIcons {

    // ── file types ──
    val Folder = stroke("folder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
    val FolderOpen = stroke(
        "folderopen",
        "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v1",
        "M3 9h18l-2.2 8.4a2 2 0 0 1-1.9 1.6H5.1a2 2 0 0 1-1.9-1.6z",
    )
    val File = stroke("file", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5")
    val Apk = stroke("apk", "M4 4h16a3 3 0 0 1 0 0v16H4z", "M9 15V9l3 4 3-4v6")
    val Zip = stroke(
        "zip",
        "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z",
        "M11 6h2M11 9h2M11 12h2M11 15h2",
    )
    /** A split archive: one file cut into stacked parts. The Merge note, its chip, the sheets. */
    val Parts = stroke("parts", "M5 4h14v16H5z", "M5 9.3h14M5 14.6h14")

    /** Merge parts: two lines joining into one, going down. */
    val Merge = stroke("merge", "M7 4v4l5 5", "M17 4v4l-5 5v7", "m9 17 3 3 3-3")

    /** Split into parts: a file with a cut across it. */
    val SplitFile = stroke(
        "splitfile",
        "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z",
        "M3 12h2.5M8 12h3M13.5 12h3M19 12h2",
    )

    /** Check an archive: a file with a tick on it. */
    val Verify = stroke(
        "verify",
        "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z",
        "m9 14 2 2 4-4.5",
    )
    /** An open book: the book reader. */
    val Book = stroke("book", "M12 6.5C10 5 7 4.6 4 5v13c3-.4 6 0 8 1.5 2-1.5 5-1.9 8-1.5V5c-3-.4-6 0-8 1.5z", "M12 6.5v13")
    val Audio = stroke("audio", "M9 18V6l10-2v12", "M9 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0", "M19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0")
    val Image = stroke("image", "M3 4h18v16H3z", "M10 9.5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 0 1 3 0", "m4 17 5-5 4 4 3-3 4 4")
    val Video = stroke("video", "M3 5h18v14H3z", "m10 9 5 3-5 3z")
    val Code = stroke("code", "m9 8-4 4 4 4M15 8l4 4-4 4")
    val Dex = stroke("dex", "M12 3 4 7v10l8 4 8-4V7z", "M4 7l8 4 8-4M12 21V11")
    val Doc = stroke("doc", "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z", "M14 3v5h5", "M8.5 13h7M8.5 16.5h5")

    // ── chrome ──
    val Search = stroke("search", "M18 11a7 7 0 1 1-14 0 7 7 0 0 1 14 0", "m20 20-3.5-3.5", width = 1.9f)
    val Menu = stroke("menu", "M4 7h16M4 12h16M4 17h16", width = 1.9f)
    val More = filled(
        "more",
        "M13.7 5a1.7 1.7 0 1 1-3.4 0 1.7 1.7 0 0 1 3.4 0",
        "M13.7 12a1.7 1.7 0 1 1-3.4 0 1.7 1.7 0 0 1 3.4 0",
        "M13.7 19a1.7 1.7 0 1 1-3.4 0 1.7 1.7 0 0 1 3.4 0",
    )
    val SplitH = stroke("panes", "M3 5h18v14H3z", "M12 5v14")
    val SplitV = stroke("panesv", "M3 5h18v14H3z", "M3 12h18")
    val Storage = stroke("storage", "M3 4h18v7H3z", "M3 13h18v7H3z", "M7 7.5h.01M7 16.5h.01")
    val Sd = stroke("sd", "M6 3h9l4 4v14H6z", "M10 3v4M13 3v4M16 4v3")

    /** A USB drive: the plug's trident. From the drives mock's icon table. */
    val Usb = stroke(
        "usb",
        "M12 3v14", "M9.5 5.5 12 3l2.5 2.5", "M10 19a2 2 0 1 0 4 0a2 2 0 1 0 -4 0",
        "M12 12 8 10V8", "M12 14l4-2V9", "M7 7h2v1H7z", "M15 8h2v1h-2z",
    )

    /** Safely remove. From the drives mock's icon table. */
    val Eject = stroke("eject", "M12 5 5 13h14z", "M5 18h14")
    val Clock = stroke("clock", "M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0", "M12 7.5V12l3 2")
    val Star = stroke("star", "m12 4 2.4 5 5.6.8-4 3.9 1 5.5-5-2.7-5 2.7 1-5.5-4-3.9 5.6-.8z")
    val StarFilled = filled("starfilled", "m12 4 2.4 5 5.6.8-4 3.9 1 5.5-5-2.7-5 2.7 1-5.5-4-3.9 5.6-.8z")
    val Jobs = stroke("jobs", "M4 18V9M9.5 18V5M15 18v-6M20.5 18v-9")
    val Script = stroke("script", "M6 4h9l4 4v12H6z", "m10 12 2 2-2 2M13.5 16h2.5")
    /** A Stage: the board, a video, a picture and a song bar. The tab icon mock's line glyph. */
    val Stage = stroke("stage", "M3 5h18v14H3z", "M6 8h7v5H6z", "M15.5 8.5h3v3h-3z", "M6 16h12")
    /** Eight teeth and a hole. A ring with short rays round it read as a sun. */
    val Cog = stroke(
        "cog",
        "M10.16 5.35L10.41 2.74L13.59 2.74L13.84 5.35A6.9 6.9 0 0 1 15.40 6.00L17.43 4.32L19.68 6.57L18.00 8.60A6.9 6.9 0 0 1 18.65 10.16L21.26 10.41" +
            "L21.26 13.59L18.65 13.84A6.9 6.9 0 0 1 18.00 15.40L19.68 17.43L17.43 19.68L15.40 18.00A6.9 6.9 0 0 1 13.84 18.65L13.59 21.26L10.41 21.26L10.16 18.65A6.9 6.9 0 0 1 8.60 18.00L6.57 19.68L4.32 17.43L6.00 15.40A6.9 6.9 0 0 1 5.35 13.84L2.74 13.59L2.74 10.41L5.35 10.16A6.9 6.9 0 0 1 6.00 8.60L4.32 6.57L6.57 4.32L8.60 6.00A6.9 6.9 0 0 1 10.16 5.35Z",
        "M12 9.1a2.9 2.9 0 1 0 0 5.8a2.9 2.9 0 1 0 0-5.8Z",
    )
    val Pin = stroke("pin", "M9 4h6l-1 6 3 3H7l3-3z", "M12 13v7")
    /** A pin pressed in: a tool kept in the side bar (ToolsScreen). [Pin]'s shape, its head filled. */
    val PinFilled = mixed("pinfilled", listOf("M12 13v7"), listOf("M9 4h6l-1 6 3 3H7l3-3z"))
    val SelectAll = stroke("selectall", "M4 8V6a2 2 0 0 1 2-2h2", "M16 4h2a2 2 0 0 1 2 2v2", "M20 16v2a2 2 0 0 1-2 2h-2", "M8 20H6a2 2 0 0 1-2-2v-2", "M9 9h6v6H9z")
    val Copy = stroke("copy", "M9 9h11v11H9z", "M5 15V6a2 2 0 0 1 2-2h8")
    /** "Hand this to something else" — an arrow leaving a box. */
    val Open = stroke("openwith", "M14 4h6v6", "M20 4 11 13", "M18 14v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4")
    val Cut = stroke("move", "M12 4v16M4 12h16M12 4 9 7M12 4l3 3M12 20l-3-3M12 20l3-3M4 12l3-3M4 12l3 3M20 12l-3-3M20 12l-3 3")
    val Delete = stroke("trash", "M5 7h14M10 7V5h4v2M6.5 7l1 13h9l1-13")
    val Download = stroke("dl", "M12 4v11M8 11l4 4 4-4M5 20h14")
    val Rename = stroke("edit", "M4 20h4l10-10-4-4L4 16z", "m14 6 4 4")

    // ── Home's edit state (Desktop/filet-home-edit-mock.html) ──
    /** A drive's grip while editing: six dots, the mark of a thing that is held and moved. */
    val Grip = filled(
        "grip",
        "M10.4 6a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 0 1 2.8 0", "M16.4 6a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 0 1 2.8 0",
        "M10.4 12a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 0 1 2.8 0", "M16.4 12a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 0 1 2.8 0",
        "M10.4 18a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 0 1 2.8 0", "M16.4 18a1.4 1.4 0 1 1-2.8 0 1.4 1.4 0 0 1 2.8 0",
    )
    /** A card's Options: three sliders. */
    val Tune = stroke(
        "tune",
        "M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12",
        "M18 6a2 2 0 1 1-4 0 2 2 0 0 1 4 0", "M12 12a2 2 0 1 1-4 0 2 2 0 0 1 4 0", "M20 18a2 2 0 1 1-4 0 2 2 0 0 1 4 0",
        width = 1.8f,
    )
    val CaretUp = stroke("caretup", "m6 15 6-6 6 6", width = 1.8f)
    val CaretDown = stroke("caretdown", "m6 9 6 6 6-6", width = 1.8f)
    val Check = stroke("check", "m5 12.5 4.5 4.5L19 7", width = 2.2f)
    val Home = stroke("home", "m4 11 8-7 8 7v8a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1z")
    val Grid = stroke("grid", "M4 4h6.5v6.5H4z", "M13.5 4H20v6.5h-6.5z", "M4 13.5h6.5V20H4z", "M13.5 13.5H20V20h-6.5z", width = 1.8f)
    val Rows = stroke("rows", "M4 7h16M4 12h16M4 17h16", width = 1.9f)
    /** Clean up: a broom, its handle on a slant and the bristles fanned at its foot. */
    val Broom = stroke("broom", "M19.5 3.5 12.6 10.4", "M10.6 9.4l4 4", "M10.6 9.4c-2.6.4-5 2.3-6.1 5.6l-.9 4.5 4.5-.9c3.3-1.1 5.2-3.5 5.6-6.1", "M7 17.5l2.6-2.6M9.8 18.6l1.4-1.4", width = 1.7f)
    val Info = stroke("info", "M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0", "M12 11v5.5M12 7.8v.01")
    /** A triangle with a bang in it. The one glyph a warning block needs and the set lacked. */
    val Warn = stroke("warn", "M12 4.5 21 19.5H3z", "M12 10v4.4M12 17v.01")

    val Mark = stroke("mark", "M6 18V6l12 12V6", "M4.5 20.4c5-1.6 11-2.2 15 .2", width = 1.6f)
    val Play = stroke("play", "m7 4 13 8-13 8z")
    val Up = stroke("up", "M12 20V5", "m5.5 11.5 6.5-6.5 6.5 6.5", width = 1.9f)
    val Back = stroke("back", "M20 12H4", "m10.5 5.5-6.5 6.5 6.5 6.5", width = 1.9f)

    /** Back's mirror. Drawn rather than rotated so the two read as a matched pair. */
    val Forward = stroke("forward", "M4 12h16", "m13.5 5.5 6.5 6.5-6.5 6.5", width = 1.9f)
    val Close = stroke("close", "M6 6l12 12M18 6 6 18", width = 1.9f)
    /** Empty a field: a cross in a ring, so it never reads as [Close] beside it. */
    val Clear = stroke("clear", "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z", "M9 9l6 6M15 9l-6 6", width = 1.6f)
    /** Close every tab: a tab with another behind it, crossed. Not [Close], which is one tab. */
    val CloseAll = stroke(
        "closeall",
        "M4 9a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1z",
        "M8 4.5h10.5a1.5 1.5 0 0 1 1.5 1.5v10.5",
        "m7.5 11.5 5 5M12.5 11.5l-5 5",
        width = 1.7f,
    )
    /** Shutdown Filet. The standby mark rather than a cross, because closing a screen is not this. */
    val Power = stroke("power", "M12 3.5v8", "M7.2 6.4a7.5 7.5 0 1 0 9.6 0", width = 1.9f)
    val Plus = stroke("plus", "M12 5v14M5 12h14", width = 1.9f)
    val NewFolder = stroke("newfolder", "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "M12 10v6M9 13h6")
    val Paste = stroke("paste", "M8 4h8v3H8z", "M8 5.5H6a2 2 0 0 0-2 2V19a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5a2 2 0 0 0-2-2h-2")
    val Refresh = stroke("refresh", "M20 12a8 8 0 1 1-2.6-5.9", "M20 4v4h-4")
    val Sort = stroke("sort", "M7 4v16M7 20l-3-3M7 20l3-3", "M17 20V4M17 4l-3 3M17 4l3 3")
    /** Disk map: four bars, longest first - what takes the space, ranked. */
    val DiskMap = stroke("diskmap", "M4 5h16", "M4 10h11", "M4 15h7", "M4 20h3")
    /** Disk map's Filter: three lines narrowing, the mock's `filter`. */
    val Filter = stroke("filter", "M4 6h16", "M7 12h10", "M10 18h4")
    /** Disk map's hints: where space could come from, the mock's `bulb`. */
    val Bulb = stroke("bulb", "M9 18h6", "M10 21h4", "M12 3a6 6 0 0 0-3.5 10.9V16h7v-2.1A6 6 0 0 0 12 3z")
    // Disk map's delete basket: a handled basket with a mark in its middle. The mark is a small
    // ring, not Info's `v.01` dot: at 16 dp a round-capped dot is a speck, and the ring reads as
    // the filled dot the Material basket has.
    val Basket = stroke(
        "basket",
        "M3 10h18l-2.4 9.1a1.6 1.6 0 0 1-1.55 1.2H6.95a1.6 1.6 0 0 1-1.55-1.2z",
        "M7.5 10 12 3.6l4.5 6.4",
        "M13.3 15a1.3 1.3 0 1 1-2.6 0 1.3 1.3 0 0 1 2.6 0",
    )
    val Share = stroke("share", "M12 15V4", "m8 8 4-4 4 4", "M5 14v5a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-5")
    /** Filet's own ways to share, apart from Send's arrow out of a box. */
    val ShareNodes = stroke("sharenodes", "M20.5 5a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0", "M8.5 12a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0", "M20.5 19a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0", "M8.2 10.8l7.6-4.4", "M8.2 13.2l7.6 4.4")
    val Eye = stroke("eye", "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12", "M14.5 12a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0")
    // The same eye with the slash through it, for "stop showing me this". Drawn as the open eye
    // plus a stroke rather than as a separate shape, so the pair reads as one control in two
    // states wherever both appear.
    val EyeOff = stroke(
        "eyeoff",
        "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12",
        "M14.5 12a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0",
        "M4 20 20 4",
    )
    /** An empty ring - the unpicked half of a selection tick. */
    val Circle = stroke("circle", "M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17")
    val Hex = stroke("hex", "M5 5h14v14H5z", "M8 9h2M8 12h2M8 15h2M13 9h3M13 12h3M13 15h3")
    val Device = stroke("device", "M7 3h10v18H7z", "M10.5 18.5h3")
    val Wifi = stroke("wifi", "M3.5 9.5a13 13 0 0 1 17 0", "M6.5 13a9 9 0 0 1 11 0", "M9.5 16.4a5 5 0 0 1 5 0", "M12 20h.01")
    val Link = stroke("link", "M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 1 0-5.7-5.7L11.6 6.8", "M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 1 0 5.7 5.7l1.4-1.4")
    // Outlined, like every other icon here, and deliberately not a filled heart. A solid one
    // at accent colour reads as a "liked" state - something already done - where this is an
    // invitation that has not been taken up.
    val Heart = stroke(
        "heart",
        "M12 20s-7.5-4.6-7.5-9.4A4.1 4.1 0 0 1 12 8a4.1 4.1 0 0 1 7.5 2.6c0 4.8-7.5 9.4-7.5 9.4z",
    )
    /**
     * The heart, filled, for a track that is in Favourites.
     *
     * The outlined one above is deliberately not filled because it is an invitation. Once
     * the invitation has been taken up the same shape, solid, is the only honest drawing of
     * it - swapping to a star for the on state, which is what this did at first, reads as
     * two different buttons that happen to share a slot.
     */
    val HeartFilled = filled(
        "heartfilled",
        "M12 20.3s-7.5-4.6-7.5-9.4A4.1 4.1 0 0 1 12 8a4.1 4.1 0 0 1 7.5 2.6c0 4.8-7.5 9.7-7.5 9.7z",
    )

    val Lock = stroke("lock", "M5 11h14v9H5z", "M8 11V8a4 4 0 0 1 8 0v3")
    val Key = stroke("key", "M14.5 12a4.5 4.5 0 1 1-9 0 4.5 4.5 0 0 1 9 0", "M13.5 10.5H21v3M18 10.5v3")
    val Sign = stroke("sign", "M12 3 4 6v6c0 4.4 3.4 7.9 8 9 4.6-1.1 8-4.6 8-9V6z", "m9 12 2 2 4-4")
    val Terminal = stroke("terminal", "M4 5h16v14H4z", "m8 10 2 2-2 2M12.5 14h3.5")
    /**
     * Brightness and volume, for the drag readout on the video.
     *
     * Drawn in the same stroke language as the rest rather than pulled from a material set:
     * one odd icon in a row of hand-drawn ones is more noticeable than a missing feature.
     */
    val Brightness = stroke(
        "brightness",
        "M14.5 12a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0",
        "M12 3.5v2M12 18.5v2M3.5 12h2M18.5 12h2",
        "m6 6 1.4 1.4M16.6 16.6 18 18M18 6l-1.4 1.4M7.4 16.6 6 18",
    )

    /** A speaker with two arcs. The arcs are the part that reads as sound at 18dp. */
    val Volume = stroke(
        "volume",
        "M4 9.5h3L11 6v12L7 14.5H4z",
        "M14.5 9.5a3.5 3.5 0 0 1 0 5",
        "M17 7a7 7 0 0 1 0 10",
    )

    /**
     * The same speaker with the arcs struck through.
     *
     * The arcs go rather than being crossed as well - at 18dp a speaker, two arcs and a slash
     * is a smudge, and what reads as "off" is the slash arriving where the sound used to be.
     */
    val VolumeOff = stroke(
        "volumeoff",
        "M4 9.5h3L11 6v12L7 14.5H4z",
        "m14.5 9.5 5 5",
        "m19.5 9.5-5 5",
    )

    val Archive = stroke("archive", "M4 6h16v4H4z", "M5.5 10h13v9h-13z", "M10 13.5h4")
    val Trawl = stroke("trawl", "M4 12s3-5 8-5 8 5 8 5-3 5-8 5-8-5-8-5", "M15 12h.01", "m20 8 1.5 4-1.5 4")

    // -- transport --
    // Solid, unlike the outlined Play above: these sit inside a filled button where an
    // outline reads as a hole, and a transport row is the one place a phone user expects
    // the same shapes every other player uses.
    val PlaySolid = filled("playsolid", "M7.5 4.4v15.2L20 12z")
    val Pause = filled("pause", "M7.5 5h3.2v14H7.5z", "M13.3 5h3.2v14h-3.2z")
    val Prev = filled("prev", "M6 5h2.4v14H6z", "M20 5v14l-10-7z")
    val Next = filled("next", "M15.6 5H18v14h-2.4z", "M4 5v14l10-7z")
    val Shuffle = stroke("shuffle", "M16 4h4v4", "M4 20 20 4", "M16 20h4v-4", "m4 4 6 6", "m15 15 5 5")
    val Repeat = stroke("repeat", "M4 11V9a3 3 0 0 1 3-3h10", "m14 3 3 3-3 3", "M20 13v2a3 3 0 0 1-3 3H7", "m10 21-3-3 3-3")

    /**
     * Repeat, with a 1 inside it.
     *
     * The three repeat states used to be one glyph and a tint, which says "on" and not WHICH
     * on - a lit repeat-queue and a lit repeat-one looked the same. The first fix put a line
     * of text under the transport saying which; asked for again, and better: *"make the icon
     * for repeat this track be a sub one on the icon instead of a separate label."* Right -
     * every player does it this way, the numeral is read without being looked at, and a
     * sentence under the play button is a caption on a control that should not need one.
     */
    val RepeatOne = stroke(
        "repeatone",
        "M4 11V9a3 3 0 0 1 3-3h10", "m14 3 3 3-3 3",
        "M20 13v2a3 3 0 0 1-3 3H7", "m10 21-3-3 3-3",
        // The numeral, drawn rather than set in type: a 7sp Text inside a 19dp icon does not
        // survive the icon being drawn at 16dp in a compact transport.
        "M10.9 10.9 12.4 10v4.4", "M11.2 14.4h2.4",
        width = 1.7f,
    )
    /** A stretch held between two posts: a part of it, over and over. */
    val RepeatPart = stroke("repeatpart", "M6.5 4v16M17.5 4v16", "M8 12h8", "m10.5 9.5-2.5 2.5 2.5 2.5", "m13.5 9.5 2.5 2.5-2.5 2.5", width = 1.7f)
    val RepeatOff = stroke("repeatoff", "M4 11V9a3 3 0 0 1 3-3", "M11 6h6", "m14 3 3 3-3 3", "M20 13v2a3 3 0 0 1-1 2.2", "M14 18H7", "m10 21-3-3 3-3", "M4 3.5 20.5 20", width = 1.7f)
    val Expand = stroke("expand", "M4 9V4h5", "M20 9V4h-5", "M4 15v5h5", "M20 15v5h-5")

    /**
     * A plain chevron pointing down.
     *
     * The set had [Up], [Back] and [Forward] but no down, so every "collapse this" and every
     * "minimise the player" borrowed one of the three and read as the wrong gesture. Drawn to
     * match [Up]'s weight rather than rotated, for the same reason [Forward] is drawn rather
     * than mirrored: a rotated glyph has its optical centre in the wrong place.
     */
    val Down = stroke("down", "m5.5 9.5 6.5 6.5 6.5-6.5", width = 1.9f)

    /**
     * The scroll cue's four chevrons: bare, no stem, and heavier than [Down], because a cue is
     * drawn small (14-16 dp) over faded content and a 1.9 stroke at that size reads as a hairline.
     * Drawn per direction rather than rotated, as [Forward] is.
     */
    val CueUp = stroke("cue-up", "M5 15l7-7 7 7", width = 2.4f)
    val CueDown = stroke("cue-down", "M5 9l7 7 7-7", width = 2.4f)
    val CueLeft = stroke("cue-left", "M15 5l-7 7 7 7", width = 2.4f)
    val CueRight = stroke("cue-right", "M9 5l7 7-7 7", width = 2.4f)

    /** The sleep timer. A stopwatch, because a crescent moon reads as a dark theme toggle. */
    val Timer = stroke(
        "timer",
        "M20.5 13a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0",
        "M9.5 3h5M12 8.5V13",
    )

    // ── Carry on's filters (Desktop/filet-carry-on-mock.html, its `I` table) ──
    /** Everything, stacked: the kind filter at its widest. */
    val Layers = stroke("layers", "M12 4l9 5-9 5-9-5z", "M3 14l9 5 9-5")
    /** Part way through: a circle half filled. */
    val ProgressPart = mixed(
        "progresspart",
        strokes = listOf("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18"),
        fills = listOf("M12 3a9 9 0 0 1 0 18z"),
    )
    /** Played to the end: a circle with a tick in it. */
    val ProgressDone = stroke("progressdone", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18", "M8 12.5l3 3 5-6")
    /** However far: a ring. */
    val ProgressAny = stroke("progressany", "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18", "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8")
    /** Start choosing several: a ticked box. */
    val SelectBox = stroke(
        "selectbox",
        "M8 4h8a4 4 0 0 1 4 4v8a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4V8a4 4 0 0 1 4-4z",
        "M8.5 12l2.5 2.5 4.5-5",
    )

    /**
     * A move, as the clipboard tray draws it.
     *
     * Four arrows out of a cross: the one glyph that means "take this somewhere" without
     * naming a direction. [Cut]'s scissors are the ACTION; this is the batch sitting on the
     * clipboard waiting, and the two want to be told apart at a glance.
     */
    val Move = stroke(
        "move",
        "M12 4v16M4 12h16",
        "m9 7 3-3 3 3M9 17l3 3 3-3",
        "m7 9-3 3 3 3M17 9l3 3-3 3",
    )

    /**
     * Uninterrupted playback.
     *
     * A shield, because the switch says "nothing may take this away" - which is a guard, not
     * a speaker. A crossed-out bell or a do-not-disturb circle would read as Filet going
     * quiet, which is the opposite of what it does.
     */
    val Shield = stroke("shield", "M12 3.5 19 6v6c0 4.2-3 7-7 8.5C8 19 5 16.2 5 12V6z")

    // -- image editing --
    val Crop = stroke("crop", "M6 2v16h16", "M2 6h16v16")
    val Draw = stroke("draw", "m3 21 1.3-4.3L14.6 6.4l3 3L7.3 19.7z", "m13 8 3 3", "M16.8 4.2 19.8 7.2l-2.2 2.2-3-3z")
    // Bug identified here: the two paths were each other's. The arc that ends at the top left
    // with its head pointing down runs anticlockwise, and it was the one named Right - so the
    // viewer's Rotate showed a turn the other way from the one it made, and the editor's Left
    // and Right buttons wore each other's arrows.
    val RotateRight = stroke("rotr", "M20 12a8 8 0 1 1-2.6-5.9", "M20 4v4h-4")

    /** Which way the screen is held: a phone with a turning arrow beside it. */
    val ScreenTurn = stroke(
        "scrturn",
        "M5 4.5A1.5 1.5 0 0 1 6.5 3h5A1.5 1.5 0 0 1 13 4.5v11a1.5 1.5 0 0 1-1.5 1.5h-5A1.5 1.5 0 0 1 5 15.5z",
        "M8 14.5h2",
        "M16.5 6.5a7 7 0 0 1 1.5 11",
        "m20 16-2 2-2.2-1.4",
    )
    val RotateLeft = stroke("rotl", "M4 12a8 8 0 1 0 2.6-5.9", "M4 4v4h4")
    // The Turn panel's two tiles. HoldPortrait is the screen: a phone whose arrow points to its
    // top, turned to show how it is held. PictureTop is the picture: a frame whose arrow points to
    // the top of what was filmed, turned with it.
    val HoldPortrait = stroke(
        "holdp",
        "M8 3.5h8a1.5 1.5 0 0 1 1.5 1.5v14a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 19V5A1.5 1.5 0 0 1 8 3.5z",
        "M12 15.5v-7", "m9.6 10.9 2.4-2.4 2.4 2.4",
    )
    val PictureTop = stroke(
        "pictop",
        "M3.5 8A1.5 1.5 0 0 1 5 6.5h14A1.5 1.5 0 0 1 20.5 8v8a1.5 1.5 0 0 1-1.5 1.5H5A1.5 1.5 0 0 1 3.5 16z",
        "M12 14.5v-5", "m9.8 11.5 2.2-2.2 2.2 2.2",
    )

    val FlipH = stroke("fliph", "M12 3v18", "M9 7 4 12l5 5z", "m15 7 5 5-5 5z")
    val FlipV = stroke("flipv", "M3 12h18", "M7 9 12 4l5 5z", "m7 15 5 5 5-5z")
    val Invert = stroke("invert", "M20.5 12a8.5 8.5 0 1 1-17 0 8.5 8.5 0 0 1 17 0", "M12 3.5v17", "M15 7h3.2M14 10h5.2M14 14h5.2M15 17h3.2")
    val Grey = stroke("grey", "M4 6h16v12H4z", "M9 6v12M14 6v12")
    val Stretch = stroke("stretch", "M4 9V4h5", "M20 15v5h-5", "m4 4 6 6", "m20 20-6-6")
    val Save = stroke("save", "M5 4h11l3 3v13H5z", "M8.5 4v5h6.5V4", "M8.5 13h7v7h-7z")
    /** A marker over its line: highlight the words. */
    val Marker = stroke("marker", "m14 4 6 6-8.5 8.5H7L5.5 17v-4.5z", "M4 21.2h16")
    val Underline = stroke("underline", "M7 4v7a5 5 0 0 0 10 0V4", "M5 20.5h14")
    val NotePaper = stroke("notepaper", "M5 4h14v10l-6 6H5z", "M13 20v-6h6")
    /** A page's ribbon, and the same once the page has one. */
    val Ribbon = stroke("ribbon", "M7 4h10v16l-5-4-5 4z")
    val RibbonOn = filled("ribbonon", "M6.2 3.2h11.6v18.4L12 17l-5.8 4.6z")
    val Undo = stroke("undo", "M4.5 10h10a5 5 0 0 1 0 10H8.5", "m4.5 10 4-4M4.5 10l4 4")
    /** [Undo] turned round, so the two read as a pair. */
    val Redo = stroke("redo", "M19.5 10h-10a5 5 0 0 0 0 10h6", "m19.5 10-4-4M19.5 10l-4 4")

    /** "This opens": the mark after a heading that leads somewhere. */
    val Chevron = stroke("chevron", "m9.5 5.5 6.5 6.5-6.5 6.5", width = 1.9f)
    val ChevronBack = stroke("chevronback", "m14.5 5.5-6.5 6.5 6.5 6.5", width = 1.9f)

    /** A viewfinder over a code: the scanner. */
    val Scan = stroke(
        "scan",
        "M4 8.5V4h4.5", "M15.5 4H20v4.5", "M20 15.5V20h-4.5", "M8.5 20H4v-4.5",
        "M8 8h3v3H8z", "M13 8h3v3h-3z", "M8 13h3v3H8z", "M13.5 13.5h1v1h-1zM15.5 15.5h.5v.5h-.5z",
    )

    /** A code with a pencil on it: the QR maker. */
    val QrMake = stroke("qrmake", "M4 4h6v6H4z", "M14 4h6v6h-6z", "M4 14h6v6H4z", "m13 21 1-3 6-6 2 2-6 6z")

    /** Every tool: three tiles and a fourth being added. The tab icon mock's line glyph. */
    val Tools = stroke("tools", "M4 4h6v6H4z", "M14 4h6v6h-6z", "M4 14h6v6H4z", "M17 14v6M14 17h6")

    /** The scanner's light. */
    val Torch = stroke("torch", "M8 3h8v4l-2 3v11h-4V10L8 7z", "M8 7h8", "M12 13.5v2.5")
}
