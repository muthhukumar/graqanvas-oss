package com.muthukumar.graqanvas.canvas

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/**
 * How visual mass (0..1) looks: heavier cards grow from 1.0× to 1.3×, cast deeper shadows and drift
 * further during a pan (parallax), which is what makes the canvas read as layered 2.5D.
 * Also the semantic-zoom thresholds for the constellation view.
 */
object Depth {
    fun scale(mass: Float): Float = 1f + 0.3f * mass
    fun shadowDp(mass: Float): Float = 2f + 12f * mass

    /** Parallax: the card's share of the current pan drift. */
    fun parallax(mass: Float): Float = mass

    /** Below this zoom the constellation view takes over; card text is gone by [CONSTELLATION_FULL]. */
    const val CONSTELLATION_START = 0.35f
    const val CONSTELLATION_FULL = 0.25f

    /** 0 = normal view, 1 = full constellation view, for a camera [scale]. */
    fun constellation(scale: Float): Float =
        ((CONSTELLATION_START - scale) / (CONSTELLATION_START - CONSTELLATION_FULL)).coerceIn(0f, 1f)

    /** [r] scaled about its centre and shifted by [shift] (world units): where the card visually is. */
    fun visualRect(r: Rect, mass: Float, shift: Offset): Rect {
        val s = scale(mass)
        val c = r.center + shift
        return Rect(c.x - r.width * s / 2, c.y - r.height * s / 2, c.x + r.width * s / 2, c.y + r.height * s / 2)
    }
}
