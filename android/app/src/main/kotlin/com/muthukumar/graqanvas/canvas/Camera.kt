package com.muthukumar.graqanvas.canvas

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.exp
import kotlin.math.ln

/**
 * Pan/zoom state. screen(px) = offset + world(dp) × scale × density.
 * [scale] is the zoom (1 = 100%); density converts world dp to pixels.
 */
@Immutable
data class Camera(val offset: Offset = Offset.Zero, val scale: Float = 1f) {
    fun toScreen(world: Offset, density: Float): Offset = offset + world * (scale * density)
    fun toWorld(screen: Offset, density: Float): Offset = (screen - offset) / (scale * density)

    fun panned(by: Offset) = copy(offset = offset + by)

    /** Zoom by [factor] keeping the screen point [focus] fixed under the fingers. */
    fun zoomedAround(focus: Offset, factor: Float): Camera {
        val s = (scale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
        val f = s / scale
        return Camera(focus - (focus - offset) * f, s)
    }

    /** The world rectangle currently on screen. */
    fun visibleWorld(viewport: Size, density: Float): Rect =
        Rect(toWorld(Offset.Zero, density), toWorld(Offset(viewport.width, viewport.height), density))

    companion object {
        const val MIN_SCALE = 0.1f
        const val MAX_SCALE = 4f

        /** Camera that centres [world] point [center] at zoom [scale]. */
        fun centeredOn(center: Offset, scale: Float, viewport: Size, density: Float) =
            Camera(Offset(viewport.width / 2, viewport.height / 2) - center * (scale * density), scale)

        /** Camera that fits [bounds] (world) in the viewport with [paddingPx] around it, never zooming past [maxScale]. */
        fun fit(bounds: Rect, viewport: Size, density: Float, paddingPx: Float, maxScale: Float = 1.25f): Camera {
            val w = (viewport.width - 2 * paddingPx).coerceAtLeast(1f)
            val h = (viewport.height - 2 * paddingPx).coerceAtLeast(1f)
            val s = minOf(w / (bounds.width * density).coerceAtLeast(1f), h / (bounds.height * density).coerceAtLeast(1f))
                .coerceIn(MIN_SCALE, maxScale)
            return centeredOn(bounds.center, s, viewport, density)
        }

        /**
         * In-between camera for animated moves: the world centre moves linearly while zoom changes
         * geometrically, which reads as one smooth "fly to" instead of a lurch.
         */
        fun lerp(a: Camera, b: Camera, t: Float, viewport: Size, density: Float): Camera {
            val mid = Offset(viewport.width / 2, viewport.height / 2)
            val ca = a.toWorld(mid, density)
            val cb = b.toWorld(mid, density)
            val s = exp(ln(a.scale) + (ln(b.scale) - ln(a.scale)) * t)
            return centeredOn(ca + (cb - ca) * t, s, viewport, density)
        }
    }
}
