package com.muthukumar.graqanvas.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** 24×24 stroke icons at Cairn's 1.6 stroke, round caps (same drawing style as cairn/src/components/Icon.svelte). */
private fun icon(name: String, vararg paths: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    for (d in paths) addPath(addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = 1.6f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
}.build()

/** Filled icon (for glyphs that are dots, where a 1.6 stroke reads too faint). */
private fun filled(name: String, vararg paths: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    for (d in paths) addPath(addPathNodes(d), fill = SolidColor(Color.Black))
}.build()

private fun dot(cx: Float) = "M${cx - 2f} 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z"

object Icons {
    val More by lazy { filled("more", dot(5f), dot(12f), dot(19f)) }
    val Search by lazy { icon("search", "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13zM20 20l-4.6-4.6") }
    val Undo by lazy { icon("undo", "M9 14L4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 0 11H11") }
    val Redo by lazy { icon("redo", "M15 14l5-5-5-5", "M20 9H9.5a5.5 5.5 0 0 0 0 11H13") }
    val Fit by lazy { icon("fit", "M4 8V5.5A1.5 1.5 0 0 1 5.5 4H8M16 4h2.5A1.5 1.5 0 0 1 20 5.5V8M20 16v2.5a1.5 1.5 0 0 1-1.5 1.5H16M8 20H5.5A1.5 1.5 0 0 1 4 18.5V16") }
    val Tidy by lazy { icon("tidy", "M4 5h5v4H4zM15 3.5h5v4h-5zM15 16.5h5v4h-5z", "M9 7h2.5a1.5 1.5 0 0 1 1.5 1.5v8a1.5 1.5 0 0 0 1.5 1.5h.5M13 5.5h2") }
    val Image by lazy { icon("image", "M4 5.5A1.5 1.5 0 0 1 5.5 4h13A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18.5z", "M9 8a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3zM20 15l-4-4-9 9") }
    val Code by lazy { icon("code", "M9 7l-5 5 5 5M15 7l5 5-5 5") }
    val Download by lazy { icon("download", "M12 4v11M7.5 10.5L12 15l4.5-4.5M5 19.5h14") }
    val Upload by lazy { icon("upload", "M12 15V4M7.5 8.5L12 4l4.5 4.5M5 19.5h14") }
    val LogOut by lazy { icon("logout", "M9.5 20H6a1.5 1.5 0 0 1-1.5-1.5v-13A1.5 1.5 0 0 1 6 4h3.5M15.5 16.5L20 12l-4.5-4.5M20 12H9.5") }
    val Trash by lazy { icon("trash", "M4.5 6.5h15M9.5 6.5V4.5h5v2M6.5 6.5l.9 12.1A1.5 1.5 0 0 0 8.9 20h6.2a1.5 1.5 0 0 0 1.5-1.4l.9-12.1M10 10.5v6M14 10.5v6") }
    val Copy by lazy { icon("copy", "M9 9h10v11H9zM5 15V4h10") }
    val Swap by lazy { icon("swap", "M7 4L3.5 7.5 7 11M3.5 7.5h17M17 13l3.5 3.5L17 20M20.5 16.5h-17") }
    val X by lazy { icon("x", "M6 6l12 12M18 6L6 18") }
    val Plus by lazy { icon("plus", "M12 5v14M5 12h14") }

    // v2
    /** Trace: a node with a chain running into it and out of it. */
    val Trace by lazy { icon("trace", "M12 9.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5z", "M3 12h6.5M14.5 12H21", "M3 12l2-2M3 12l2 2M21 12l-2-2M21 12l-2 2") }
    val Check by lazy { icon("check", "M5 12.5l4.5 4.5L19 7.5") }
    val Mic by lazy { icon("mic", "M12 3.5a2.75 2.75 0 0 0-2.75 2.75v5a2.75 2.75 0 0 0 5.5 0v-5A2.75 2.75 0 0 0 12 3.5z", "M6 11a6 6 0 0 0 12 0M12 17v3.5") }
    /** Portal: a square with a smaller one sunk inside it. */
    val Portal by lazy { icon("portal", "M4.5 6A1.5 1.5 0 0 1 6 4.5h12A1.5 1.5 0 0 1 19.5 6v12a1.5 1.5 0 0 1-1.5 1.5H6A1.5 1.5 0 0 1 4.5 18z", "M9.5 9.5h5v5h-5z", "M4.5 4.5l5 5M19.5 4.5l-5 5M4.5 19.5l5-5M19.5 19.5l-5-5") }
    val Scatter by lazy { icon("scatter", "M4 6h5v4H4zM15 4h5v4h-5zM10 15h5v4h-5z") }
    /** Nest: an arrow dropping into an open box. */
    val Nest by lazy { icon("nest", "M4.5 11v7A1.5 1.5 0 0 0 6 19.5h12a1.5 1.5 0 0 0 1.5-1.5v-7", "M12 3.5v10M8 9.5l4 4 4-4") }
    val Up by lazy { icon("up", "M12 19V6M6.5 11.5L12 6l5.5 5.5", "M5 3.5h14") }
    val Tag by lazy { icon("tag", "M4 4.5h7l8.5 8.5-7 7L4 11.5z", "M8 7.5a.5.5 0 1 0 0 1 .5.5 0 0 0 0-1z") }
    val Send by lazy { icon("send", "M12 19V5M6 11l6-6 6 6") }
    val Tray by lazy { icon("tray", "M4 13.5l2.5-8h11l2.5 8v5A1.5 1.5 0 0 1 18.5 20h-13A1.5 1.5 0 0 1 4 18.5z", "M4 13.5h4.5l1.5 2.5h4l1.5-2.5H20") }
    /** Gravity tidy: a hub with spokes. */
    val Synapse by lazy { icon("synapse", "M12 9.75a2.25 2.25 0 1 0 0 4.5 2.25 2.25 0 0 0 0-4.5z", "M3.5 5.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0zM17.5 5.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0zM3.5 18.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0zM17.5 18.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0-3 0z", "M6.2 6.7l4.2 3.8M17.8 6.7l-4.2 3.8M6.2 17.3l4.2-3.8M17.8 17.3l-4.2-3.8") }
    val Fold by lazy { icon("fold", "M4 6.5h16M4 12h16", "M8 17.5l4-3 4 3", "M12 14.5V21") }
    /** Pathfinder: two dots joined by a winding route. */
    val Path by lazy { icon("path", "M5 4.5a1.75 1.75 0 1 0 0 3.5 1.75 1.75 0 0 0 0-3.5zM19 16a1.75 1.75 0 1 0 0 3.5 1.75 1.75 0 0 0 0-3.5z", "M6.5 7.5c3 3 9-1 11 2.5s-6 3.5-3.5 6.5") }
    /** Outline export: a nested list. */
    val Outline by lazy { icon("outline", "M4 6h2M9 6h11M7 12h2M12 12h8M7 18h2M12 18h8") }
    val Note by lazy { icon("note", "M6 4.5h8.5L18 8v11.5H6z", "M14 4.5V8.5h4M9 12.5h6M9 15.5h4") }
    /** Structural X-Ray: a node graph inside a scan frame. */
    // Reader
    /** Read mode: an open book. */
    val Read by lazy { icon("read", "M12 6.5C10.2 5 7.6 4.5 4 4.5v13c3.6 0 6.2.5 8 2 1.8-1.5 4.4-2 8-2v-13c-3.6 0-6.2.5-8 2z", "M12 6.5v13") }
    val Back by lazy { icon("back", "M19 12H5M11 18l-6-6 6-6") }
    val Chevron by lazy { icon("chevron", "M9.5 6l6 6-6 6") }
    val Edit by lazy { icon("edit", "M4.5 19.5l1-4L15.8 5.2a1.9 1.9 0 0 1 2.7 0l.3.3a1.9 1.9 0 0 1 0 2.7L8.5 18.5z", "M13.5 7.5l3 3") }
    /** A page card: a sheet with lines and a folded corner. */
    val Page by lazy { icon("page", "M6 3.5h8.5L18 7v13.5H6z", "M14 3.5V7.5h4M9 11h6M9 14h6M9 17h4") }
    /** Show on canvas: a target. */
    val Locate by lazy { icon("locate", "M12 7.5a4.5 4.5 0 1 0 0 9 4.5 4.5 0 0 0 0-9z", "M12 3v3M12 18v3M3 12h3M18 12h3") }
    val XRay by lazy { icon("xray", "M4 8V5.5A1.5 1.5 0 0 1 5.5 4H8M16 4h2.5A1.5 1.5 0 0 1 20 5.5V8M20 16v2.5a1.5 1.5 0 0 1-1.5 1.5H16M8 20H5.5A1.5 1.5 0 0 1 4 18.5V16", "M7.75 9.5a1.25 1.25 0 1 0 2.5 0a1.25 1.25 0 1 0-2.5 0zM13.75 9.5a1.25 1.25 0 1 0 2.5 0a1.25 1.25 0 1 0-2.5 0zM10.75 15a1.25 1.25 0 1 0 2.5 0a1.25 1.25 0 1 0-2.5 0z", "M10 10.5l1.4 3.4M14 10.5l-1.4 3.4") }
}
