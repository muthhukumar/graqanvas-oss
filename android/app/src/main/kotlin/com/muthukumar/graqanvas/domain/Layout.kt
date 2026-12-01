package com.muthukumar.graqanvas.domain

import androidx.compose.ui.geometry.Offset
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * "Tidy": a small layered (Sugiyama-style) layout.
 *
 * 1. Split into weakly connected components; each is laid out on its own and stacked vertically.
 * 2. Break cycles by dropping DFS back edges, then put each card in the layer = longest path from a source.
 * 3. Order cards inside a layer by a few barycenter sweeps to reduce crossings.
 * 4. Layers become columns (left → right); unconnected cards go into a grid underneath.
 *
 * The result keeps the graph's top-left corner where it was, so the canvas doesn't jump away.
 */
object Layout {
    const val GAP_X = 96f
    const val GAP_Y = 28f
    const val GAP_COMPONENT = 72f
    const val GAP_GRID = 24f

    fun tidy(graph: Graph): Map<String, Offset> {
        val cards = graph.cards.values.sortedWith(compareBy({ it.y }, { it.x }, { it.id }))
        if (cards.isEmpty()) return emptyMap()
        val ids = cards.map { it.id }
        val index = ids.withIndex().associate { it.value to it.index }
        val edges = graph.liveEdges.map { index.getValue(it.from) to index.getValue(it.to) }.distinct()

        val n = ids.size
        val out = Array(n) { ArrayList<Int>() }
        val undirected = Array(n) { ArrayList<Int>() }
        for ((a, b) in edges) { out[a] += b; undirected[a] += b; undirected[b] += a }

        // Components, in order of their topmost card.
        val comp = IntArray(n) { -1 }
        val components = ArrayList<List<Int>>()
        for (s in 0 until n) {
            if (comp[s] != -1 || undirected[s].isEmpty()) continue
            val members = ArrayList<Int>()
            val stack = ArrayDeque(listOf(s)); comp[s] = components.size
            while (stack.isNotEmpty()) {
                val v = stack.removeLast(); members += v
                for (w in undirected[v]) if (comp[w] == -1) { comp[w] = components.size; stack.addLast(w) }
            }
            components += members.sorted()
        }
        val isolated = (0 until n).filter { undirected[it].isEmpty() }

        val pos = HashMap<String, Offset>()
        var cursorY = 0f
        for (members in components) {
            val placed = layoutComponent(members, out, cards)
            for ((v, p) in placed) pos[ids[v]] = p + Offset(0f, cursorY)
            val bottom = placed.maxOf { (v, p) -> p.y + cards[v].h }
            cursorY += bottom + GAP_COMPONENT
        }

        if (isolated.isNotEmpty()) {
            val cols = ceil(sqrt(isolated.size.toDouble())).toInt().coerceIn(1, 5)
            val cellW = isolated.maxOf { cards[it].w } + GAP_GRID
            var rowTop = cursorY
            isolated.chunked(cols).forEach { row ->
                row.forEachIndexed { i, v -> pos[ids[v]] = Offset(i * cellW, rowTop) }
                rowTop += row.maxOf { cards[it].h } + GAP_GRID
            }
        }

        // Keep the top-left corner where the graph was.
        val oldLeft = cards.minOf { it.x }
        val oldTop = cards.minOf { it.y }
        val newLeft = pos.values.minOf { it.x }
        val newTop = pos.values.minOf { it.y }
        val shift = Offset(oldLeft - newLeft, oldTop - newTop)
        return pos.mapValues { (_, p) -> Offset(snap(p.x + shift.x), snap(p.y + shift.y)) }
    }

    /** Positions (relative, top-left at about 0,0) for one connected component. */
    private fun layoutComponent(members: List<Int>, out: Array<ArrayList<Int>>, cards: List<Card>): List<Pair<Int, Offset>> {
        val set = members.toHashSet()
        // 1. Break cycles: drop edges that point back to a node still on the DFS stack.
        val state = HashMap<Int, Int>() // 1 = on stack, 2 = done
        val dag = HashMap<Int, ArrayList<Int>>()
        members.forEach { dag[it] = ArrayList() }
        fun dfs(v: Int) {
            state[v] = 1
            for (w in out[v]) {
                if (w !in set) continue
                when (state[w]) {
                    1 -> {} // back edge: ignore
                    2 -> dag.getValue(v) += w
                    else -> { dag.getValue(v) += w; dfs(w) }
                }
            }
            state[v] = 2
        }
        // Start from real sources first so the natural direction wins.
        val indeg = HashMap<Int, Int>().apply { members.forEach { put(it, 0) } }
        members.forEach { v -> out[v].filter { it in set }.forEach { w -> indeg[w] = indeg.getValue(w) + 1 } }
        (members.filter { indeg[it] == 0 } + members).forEach { if (state[it] == null) dfs(it) }

        // 2. Longest-path layering over the DAG (Kahn order).
        val inDag = HashMap<Int, Int>().apply { members.forEach { put(it, 0) } }
        dag.values.forEach { ws -> ws.forEach { inDag[it] = inDag.getValue(it) + 1 } }
        val layer = HashMap<Int, Int>().apply { members.forEach { put(it, 0) } }
        val queue = ArrayDeque(members.filter { inDag[it] == 0 })
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            for (w in dag.getValue(v)) {
                layer[w] = maxOf(layer.getValue(w), layer.getValue(v) + 1)
                inDag[w] = inDag.getValue(w) - 1
                if (inDag[w] == 0) queue.addLast(w)
            }
        }
        val preds = HashMap<Int, ArrayList<Int>>().apply { members.forEach { put(it, ArrayList()) } }
        dag.forEach { (v, ws) -> ws.forEach { preds.getValue(it) += v } }

        // 3. Order within layers: start from the current vertical order, then barycenter sweeps.
        val layerCount = layer.values.max() + 1
        val layers = List(layerCount) { l -> members.filter { layer[it] == l }.toMutableList() }
        val rank = HashMap<Int, Float>()
        fun reindex() = layers.forEach { ls -> ls.forEachIndexed { i, v -> rank[v] = i.toFloat() } }
        reindex()
        repeat(4) {
            for (l in 1 until layerCount) {
                layers[l].sortBy { v -> preds.getValue(v).takeIf { it.isNotEmpty() }?.map { rank.getValue(it) }?.average()?.toFloat() ?: rank.getValue(v) }
                reindex()
            }
            for (l in layerCount - 2 downTo 0) {
                layers[l].sortBy { v -> dag.getValue(v).takeIf { it.isNotEmpty() }?.map { rank.getValue(it) }?.average()?.toFloat() ?: rank.getValue(v) }
                reindex()
            }
        }

        // 4. Columns, each centred vertically on the tallest one.
        val heights = layers.map { ls -> ls.sumOf { cards[it].h.toDouble() }.toFloat() + GAP_Y * (ls.size - 1) }
        val tallest = heights.max()
        val result = ArrayList<Pair<Int, Offset>>()
        var x = 0f
        layers.forEachIndexed { l, ls ->
            var y = (tallest - heights[l]) / 2
            for (v in ls) { result += v to Offset(x, y); y += cards[v].h + GAP_Y }
            x += ls.maxOf { cards[it].w } + GAP_X
        }
        return result
    }
}
