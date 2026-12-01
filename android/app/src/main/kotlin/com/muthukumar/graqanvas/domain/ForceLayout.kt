package com.muthukumar.graqanvas.domain

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * "Gravity tidy": a force-directed layout. Connections act as springs (heavier ones are shorter and
 * stiffer; `conflicts` springs are long, so opposing ideas settle a little apart), every pair of cards repels, and a gravity well at the centre pulls hard on hubs and
 * gently on leaves, so tightly connected clusters clump like brain regions with the busiest cards
 * in the middle. Unconnected cards orbit on a ring outside. A final pass pushes overlapping cards
 * apart. Deterministic: the same graph always lands the same way (it starts from current positions).
 */
object ForceLayout {
    private const val ITERATIONS = 320
    private const val GAP = 28f

    fun gravity(graph: Graph): Map<String, Offset> {
        val cards = graph.cards.values.sortedBy { it.id }
        if (cards.isEmpty()) return emptyMap()
        val edges = graph.liveEdges
        val degree = HashMap<String, Int>()
        edges.forEach { degree[it.from] = (degree[it.from] ?: 0) + it.weight; degree[it.to] = (degree[it.to] ?: 0) + it.weight }
        val connected = cards.filter { (degree[it.id] ?: 0) > 0 }
        val isolated = cards.filter { (degree[it.id] ?: 0) == 0 }

        val oldCenter = cards.map { it.rect.center }.reduce { a, b -> a + b } / cards.size.toFloat()
        val pos = HashMap<String, Offset>()
        connected.forEachIndexed { i, c ->
            // Start from where things are; break exact overlaps with a small deterministic nudge.
            val a = i * 2.399963f
            pos[c.id] = c.rect.center + Offset(cos(a), sin(a)) * (4f + i)
        }

        if (connected.isNotEmpty()) {
            val ids = connected.map { it.id }
            val radius = connected.associate { it.id to sqrt(it.w * it.w + it.h * it.h) / 2 }
            val k = 140f
            var temp = 240f
            val center = ids.map { pos.getValue(it) }.reduce { a, b -> a + b } / ids.size.toFloat()
            val maxDeg = connected.maxOf { degree.getValue(it.id) }.toFloat()
            repeat(ITERATIONS) {
                val disp = HashMap<String, Offset>().apply { ids.forEach { put(it, Offset.Zero) } }
                // Repulsion between every pair (n ≤ a few hundred, so O(n²) is fine).
                for (i in ids.indices) for (j in i + 1 until ids.size) {
                    val a = ids[i]; val b = ids[j]
                    var d = pos.getValue(a) - pos.getValue(b)
                    var dist = d.getDistance()
                    if (dist < 0.01f) { d = Offset(0.1f * (i - j), 0.1f); dist = d.getDistance() }
                    val reach = radius.getValue(a) + radius.getValue(b)
                    val f = k * k / dist + if (dist < reach) (reach - dist) * 2f else 0f
                    val push = d / dist * f
                    disp[a] = disp.getValue(a) + push
                    disp[b] = disp.getValue(b) - push
                }
                // Springs along arrows: weight 3 pulls tighter than weight 1.
                for (e in edges) {
                    if (e.from !in pos || e.to !in pos) continue
                    val d = pos.getValue(e.from) - pos.getValue(e.to)
                    val dist = max(d.getDistance(), 0.01f)
                    val rest = radius.getValue(e.from) + radius.getValue(e.to) + 150f - 30f * e.weight + if (e.kind == Kind.Conflicts) 140f else 0f
                    val f = (dist - rest) * (0.35f + 0.15f * e.weight) * dist / k
                    val pull = d / dist * f
                    disp[e.from] = disp.getValue(e.from) - pull
                    disp[e.to] = disp.getValue(e.to) + pull
                }
                // Gravity: hubs fall towards the centre hardest.
                for (id in ids) {
                    val g = 0.02f + 0.1f * degree.getValue(id) / maxDeg
                    disp[id] = disp.getValue(id) + (center - pos.getValue(id)) * g * 3f
                }
                for (id in ids) {
                    val d = disp.getValue(id)
                    val len = d.getDistance()
                    if (len > 0.001f) pos[id] = pos.getValue(id) + d / len * minOf(len, temp)
                }
                temp = max(2f, temp * 0.985f)
            }
        }

        // Unconnected thoughts orbit the cluster.
        if (isolated.isNotEmpty()) {
            val clusterCenter = if (pos.isEmpty()) oldCenter else pos.values.reduce { a, b -> a + b } / pos.size.toFloat()
            val clusterRadius = connected.maxOfOrNull { (pos.getValue(it.id) - clusterCenter).getDistance() + max(it.w, it.h) / 2 } ?: 0f
            val ringR = max(clusterRadius + 180f, isolated.size * 210f / (2 * PI.toFloat()))
            isolated.forEachIndexed { i, c ->
                val a = -PI.toFloat() / 2 + 2 * PI.toFloat() * i / isolated.size
                pos[c.id] = clusterCenter + Offset(cos(a), sin(a)) * ringR
            }
        }

        // Centres → top-left corners, overlaps removed, centred where the graph was.
        val sizes = cards.associate { it.id to Size(it.w, it.h) }
        var tl = cards.associate { it.id to pos.getValue(it.id) - Offset(it.w / 2, it.h / 2) }
        tl = separate(tl, sizes)
        val newCenter = cards.map { tl.getValue(it.id) + Offset(it.w / 2, it.h / 2) }.reduce { a, b -> a + b } / cards.size.toFloat()
        val shift = oldCenter - newCenter
        return tl.mapValues { (_, p) -> Offset(snap(p.x + shift.x), snap(p.y + shift.y)) }
    }

    /** Pushes overlapping rectangles apart along the axis of least overlap until none overlap (or we give up). */
    fun separate(topLeft: Map<String, Offset>, sizes: Map<String, Size>, gap: Float = GAP): Map<String, Offset> {
        val p = HashMap(topLeft)
        val ids = p.keys.sorted()
        repeat(200) {
            var moved = false
            for (i in ids.indices) for (j in i + 1 until ids.size) {
                val a = ids[i]; val b = ids[j]
                val ra = Rect(p.getValue(a), sizes.getValue(a)).inflate(gap / 2)
                val rb = Rect(p.getValue(b), sizes.getValue(b)).inflate(gap / 2)
                if (!ra.overlaps(rb)) continue
                val ox = minOf(ra.right, rb.right) - maxOf(ra.left, rb.left)
                val oy = minOf(ra.bottom, rb.bottom) - maxOf(ra.top, rb.top)
                val push = if (ox < oy) {
                    Offset(if (ra.center.x <= rb.center.x) -ox / 2 else ox / 2, 0f)
                } else {
                    Offset(0f, if (ra.center.y <= rb.center.y) -oy / 2 else oy / 2)
                }
                p[a] = p.getValue(a) + push * 1.01f
                p[b] = p.getValue(b) - push * 1.01f
                moved = true
            }
            if (!moved) return p
        }
        return p
    }

    /**
     * Free spots for [sizes] near [around] that don't overlap [occupied] or each other: a spiral
     * walk over a coarse grid. Used to fan captured cards out onto the canvas.
     */
    fun freeSpots(occupied: List<Rect>, sizes: List<Size>, around: Offset): List<Offset> {
        val taken = occupied.map { it.inflate(GAP / 2) }.toMutableList()
        val result = ArrayList<Offset>()
        for (s in sizes) {
            var spot: Offset? = null
            var ring = 0
            while (spot == null && ring < 60) {
                val steps = if (ring == 0) 1 else ring * 8
                for (k in 0 until steps) {
                    val a = 2 * PI * k / steps + ring * 0.5
                    val c = around + Offset((cos(a) * ring * 110).toFloat(), (sin(a) * ring * 70).toFloat())
                    val tl = Offset(snap(c.x - s.width / 2), snap(c.y - s.height / 2))
                    val r = Rect(tl, s).inflate(GAP / 2)
                    if (taken.none { it.overlaps(r) }) { spot = tl; taken += r; break }
                }
                ring++
            }
            result += spot ?: (around + Offset(0f, 80f * result.size))
        }
        return result
    }
}
