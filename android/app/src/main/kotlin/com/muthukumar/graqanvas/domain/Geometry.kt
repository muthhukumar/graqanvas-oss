package com.muthukumar.graqanvas.domain

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** A cubic Bézier in world units. Shared by the on-screen edge layer and the PNG export. */
data class Curve(val start: Offset, val c1: Offset, val c2: Offset, val end: Offset) {
    fun point(t: Float): Offset {
        val u = 1 - t
        return start * (u * u * u) + c1 * (3 * u * u * t) + c2 * (3 * u * t * t) + end * (t * t * t)
    }

    /** Unit direction the curve is heading in at its end (for the arrowhead). */
    fun endDirection(): Offset {
        val d = end - (if ((end - c2).getDistanceSquared() > 0.01f) c2 else c1)
        val len = d.getDistance()
        return if (len < 0.001f) Offset(1f, 0f) else d / len
    }
}

/**
 * Curve from card [a] to card [b]. It leaves from the side of [a] that faces [b] and enters the
 * facing side of [b], so arrows read left→right or top→bottom the way a person would draw them.
 */
fun edgeCurve(a: Rect, b: Rect): Curve {
    val dx = b.center.x - a.center.x
    val dy = b.center.y - a.center.y
    val gapX = abs(dx) - (a.width + b.width) / 2
    val gapY = abs(dy) - (a.height + b.height) / 2
    return if (gapX >= gapY) {
        val s = if (dx >= 0) 1f else -1f
        val start = Offset(if (s > 0) a.right else a.left, a.center.y)
        val end = Offset(if (s > 0) b.left else b.right, b.center.y)
        val k = max(abs(end.x - start.x) * 0.5f, 36f)
        Curve(start, start + Offset(s * k, 0f), end - Offset(s * k, 0f), end)
    } else {
        val s = if (dy >= 0) 1f else -1f
        val start = Offset(a.center.x, if (s > 0) a.bottom else a.top)
        val end = Offset(b.center.x, if (s > 0) b.top else b.bottom)
        val k = max(abs(end.y - start.y) * 0.5f, 36f)
        Curve(start, start + Offset(0f, s * k), end - Offset(0f, s * k), end)
    }
}

/** Curve from card [a] to a free point (the finger while connecting). */
fun edgeCurveToPoint(a: Rect, p: Offset): Curve = edgeCurve(a, Rect(p, p))

/** The three corners of an arrowhead whose tip sits on the curve's end. */
fun arrowHead(c: Curve, length: Float = 10f, halfWidth: Float = 5f): List<Offset> {
    val d = c.endDirection()
    val n = Offset(-d.y, d.x)
    val base = c.end - d * length
    return listOf(c.end, base + n * halfWidth, base - n * halfWidth)
}

/** Shortest distance from [p] to the curve, sampled as a polyline (good enough for hit-testing). */
fun Curve.distanceTo(p: Offset, samples: Int = 32): Float {
    var best = Float.MAX_VALUE
    var prev = start
    for (i in 1..samples) {
        val cur = point(i / samples.toFloat())
        best = minOf(best, segmentDistance(p, prev, cur))
        prev = cur
    }
    return best
}

private fun segmentDistance(p: Offset, a: Offset, b: Offset): Float {
    val ab = b - a
    val len2 = ab.getDistanceSquared()
    if (len2 == 0f) return (p - a).getDistance()
    val t = (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2).coerceIn(0f, 1f)
    val q = a + ab * t
    return sqrt((p.x - q.x) * (p.x - q.x) + (p.y - q.y) * (p.y - q.y))
}

/** Rectangle spanned by two corner points, in any order. */
fun rectOf(a: Offset, b: Offset): Rect = Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
