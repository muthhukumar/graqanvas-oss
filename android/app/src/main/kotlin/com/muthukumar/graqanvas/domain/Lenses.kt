package com.muthukumar.graqanvas.domain

import kotlin.math.ln

/**
 * Graph intelligence for the lenses (Trace, Pathfinder, X-Ray), visual mass, the constellation
 * view and the Markdown outline. Pure functions over a scene (one canvas level).
 *
 * Direction: `associates` links are mutual, so they count as connections (mass, hubs, islands,
 * clusters, paths) but not as "in" or "out" (foundations, sinks, trace direction).
 */
object Lenses {
    const val DEFAULT_HOPS = 3

    private fun directed(scene: Graph) = scene.liveEdges.filter { it.kind.directed }

    // ------------------------------------------------------------------ mass

    /**
     * Visual mass, 0..1: grows with weighted connection count (log scale, saturating around a dozen)
     * plus the manual pin (each pin step adds 0.2).
     */
    fun mass(scene: Graph): Map<String, Float> {
        val degree = HashMap<String, Int>()
        for (e in scene.liveEdges) {
            degree[e.from] = (degree[e.from] ?: 0) + e.weight
            degree[e.to] = (degree[e.to] ?: 0) + e.weight
        }
        return scene.cards.mapValues { (id, card) ->
            (0.6f * ln(1f + (degree[id] ?: 0)) / ln(13f) + 0.2f * card.pinnedMass).coerceIn(0f, 1f)
        }
    }

    // ------------------------------------------------------------------ trace

    data class Trace(
        val focus: String,
        /** Cards that lead here → hops back. */
        val upstream: Map<String, Int>,
        /** Cards this unlocks → hops forward. */
        val downstream: Map<String, Int>,
        /** Mutual (associates) neighbours of the focus. */
        val associated: Set<String>,
        val edges: Set<String>,
    ) {
        val all: Set<String> get() = upstream.keys + downstream.keys + associated + focus
    }

    /** [hops] null = no limit. */
    fun trace(scene: Graph, focus: String, hops: Int? = DEFAULT_HOPS): Trace {
        val live = directed(scene)
        val inc = live.groupBy { it.to }
        val out = live.groupBy { it.from }
        fun walk(next: (String) -> List<String>): Map<String, Int> {
            val dist = HashMap<String, Int>()
            var frontier = listOf(focus)
            var h = 0
            while (frontier.isNotEmpty() && (hops == null || h < hops)) {
                h++
                frontier = frontier.flatMap(next).filter { it != focus && it !in dist }.distinct()
                frontier.forEach { dist[it] = h }
            }
            return dist
        }
        val up = walk { v -> inc[v].orEmpty().map { it.from } }
        val down = walk { v -> out[v].orEmpty().map { it.to } }
        val upSet = up.keys + focus
        val downSet = down.keys + focus
        val assoc = scene.liveEdges.filter { !it.kind.directed && (it.from == focus || it.to == focus) }
        val edges = live.filter { (it.from in up && it.to in upSet) || (it.from in downSet && it.to in down) }.map { it.id } + assoc.map { it.id }
        return Trace(focus, up, down, assoc.map { if (it.from == focus) it.to else it.from }.toSet() - focus, edges.toSet())
    }

    // ------------------------------------------------------------------ pathfinder

    data class Path(val cards: List<String>, val edges: Set<String>, val directed: Boolean, val loopCards: Set<String>, val loopEdges: Set<String>)

    /**
     * Shortest chain between [a] and [b]: a directed path a→b if there is one, else b→a, else any
     * chain ignoring direction. Also reports feedback loops that touch the path.
     */
    fun path(scene: Graph, a: String, b: String): Path? {
        val live = scene.liveEdges
        fun bfs(adj: Map<String, List<Pair<String, String>>>, s: String, t: String): Pair<List<String>, Set<String>>? {
            val prev = HashMap<String, Pair<String, String>>() // node → (previous node, edge id)
            val queue = ArrayDeque(listOf(s))
            val seen = hashSetOf(s)
            while (queue.isNotEmpty()) {
                val v = queue.removeFirst()
                if (v == t) break
                for ((w, eid) in adj[v].orEmpty()) if (seen.add(w)) { prev[w] = v to eid; queue.addLast(w) }
            }
            if (t !in seen) return null
            val nodes = ArrayList<String>(); val edges = HashSet<String>()
            var cur = t
            while (cur != s) { nodes += cur; val (p, e) = prev.getValue(cur); edges += e; cur = p }
            nodes += s
            return nodes.asReversed() to edges
        }
        val forward = live.filter { it.kind.directed }.groupBy({ it.from }, { it.to to it.id })
        val both = HashMap<String, MutableList<Pair<String, String>>>()
        for (e in live) { both.getOrPut(e.from) { ArrayList() } += e.to to e.id; both.getOrPut(e.to) { ArrayList() } += e.from to e.id }
        val (nodes, edges, isDirected) = bfs(forward, a, b)?.let { Triple(it.first, it.second, true) }
            ?: bfs(forward, b, a)?.let { Triple(it.first, it.second, true) }
            ?: bfs(both, a, b)?.let { Triple(it.first, it.second, false) }
            ?: return null
        val loops = loops(scene).filter { loop -> loop.any { it in nodes } }
        val loopCards = loops.flatten().toSet()
        val loopEdges = directed(scene).filter { e -> loops.any { e.from in it && e.to in it } }.map { it.id }.toSet()
        return Path(nodes, edges, isDirected, loopCards, loopEdges)
    }

    /** Feedback loops: strongly connected groups of 2+ cards over directed connections. */
    fun loops(scene: Graph): List<Set<String>> = stronglyConnected(scene.cards.keys.sorted(), directed(scene)).filter { it.size >= 2 }

    // ------------------------------------------------------------------ x-ray

    data class XRay(
        /** No arrows in, two or more out: the premises everything starts from. */
        val foundations: Set<String>,
        /** The most connected / most "between" cards, at most three. */
        val hubs: List<String>,
        /** Chains end here: arrows in, none out. */
        val sinks: Set<String>,
        /** Lone cards and small clusters cut off from the main body of the map. */
        val islands: Set<String>,
    )

    fun xray(scene: Graph): XRay {
        val live = scene.liveEdges
        val dir = directed(scene)
        val inDeg = dir.groupingBy { it.to }.eachCount()
        val outDeg = dir.groupingBy { it.from }.eachCount()
        val foundations = scene.cards.keys.filter { (inDeg[it] ?: 0) == 0 && (outDeg[it] ?: 0) >= 2 }.toSet()
        val sinks = scene.cards.keys.filter { (outDeg[it] ?: 0) == 0 && (inDeg[it] ?: 0) >= 1 }.toSet()

        val degree = HashMap<String, Int>()
        live.forEach { degree[it.from] = (degree[it.from] ?: 0) + 1; degree[it.to] = (degree[it.to] ?: 0) + 1 }
        val bc = betweenness(scene.cards.keys.sorted(), live)
        val maxBc = bc.values.maxOrNull()?.takeIf { it > 0f } ?: 1f
        val score = scene.cards.keys.associateWith { (degree[it] ?: 0) + 3f * bc.getValue(it) / maxBc }
        val hubs = score.filter { (degree[it.key] ?: 0) >= 3 }
            .entries.sortedWith(compareByDescending<Map.Entry<String, Float>> { it.value }.thenBy { it.key }).take(3).map { it.key }

        val comps = clusters(scene, minSize = 1)
        val main = comps.maxByOrNull { it.size }
        val islands = comps.filter { it !== main || it.size == 1 }.flatten().toSet()
        return XRay(foundations, hubs, sinks, islands)
    }

    // ------------------------------------------------------------------ constellation

    data class Region(val cards: Set<String>, val hub: String)

    /** Connected groups (ignoring direction) of at least [minSize] cards, biggest first. */
    fun clusters(scene: Graph, minSize: Int = 2): List<Set<String>> {
        val adj = HashMap<String, MutableList<String>>()
        for (e in scene.liveEdges) { adj.getOrPut(e.from) { ArrayList() } += e.to; adj.getOrPut(e.to) { ArrayList() } += e.from }
        val seen = HashSet<String>()
        val out = ArrayList<Set<String>>()
        for (s in scene.cards.keys.sorted()) {
            if (!seen.add(s)) continue
            val comp = LinkedHashSet<String>()
            val stack = ArrayDeque(listOf(s))
            while (stack.isNotEmpty()) {
                val v = stack.removeLast(); comp += v
                for (w in adj[v].orEmpty()) if (seen.add(w)) stack.addLast(w)
            }
            if (comp.size >= minSize) out += comp
        }
        return out.sortedByDescending { it.size }
    }

    /** Regions for the zoomed-out constellation view, each named after its heaviest card. */
    fun regions(scene: Graph): List<Region> {
        val m = mass(scene)
        return clusters(scene, minSize = 3).map { c -> Region(c, c.maxWith(compareBy<String>({ m[it] ?: 0f }, { scene.cards[it]?.text?.length ?: 0 }))) }
    }

    // ------------------------------------------------------------------ outline

    /**
     * A Markdown outline of [ids] (a selection or a traced path), ordered from foundations through
     * their branches, with Insights and Actions collected last. Each card appears once; a card
     * reached again is mentioned by name ("↩ see …").
     */
    fun outline(scene: Graph, ids: Set<String>, title: String): String {
        val cards = scene.cards.filterKeys { it in ids }
        if (cards.isEmpty()) return ""
        val edges = scene.liveEdges.filter { it.from in cards && it.to in cards }
        val out = edges.filter { it.kind.directed }.groupBy { it.from }
        val inDeg = edges.filter { it.kind.directed }.groupingBy { it.to }.eachCount()
        val assoc = edges.filter { !it.kind.directed }
        fun firstLine(c: Card) = c.text.lineSequence().firstOrNull()?.trim().orEmpty().ifEmpty { "(empty)" }
        val reading = compareBy<Card>({ it.y }, { it.x }, { it.id })
        val deferred = setOf(Role.Insight, Role.Action)
        val sb = StringBuilder("# $title\n\n")
        val printed = HashSet<String>()

        fun line(c: Card, depth: Int, via: Edge?) {
            val indent = "  ".repeat(depth)
            val prefix = when (c.role) { Role.Question -> "**?** "; else -> "" }
            val viaText = via?.takeIf { it.kind != Kind.Flows || it.label != null }?.let { e ->
                val kind = when (e.kind) { Kind.Supports -> "supports"; Kind.Conflicts -> "conflicts with"; else -> "leads to" }
                " _(${listOfNotNull(e.label, kind.takeIf { e.label == null }).joinToString(" ")})_"
            }.orEmpty()
            sb.append(indent).append("- ").append(prefix).append(firstLine(c)).append(viaText).append('\n')
            c.text.lineSequence().drop(1).map { it.trimEnd() }.filter { it.isNotEmpty() }.forEach { sb.append(indent).append("  ").append(it).append('\n') }
            c.body?.lineSequence()?.map { it.trimEnd() }?.filter { it.isNotEmpty() }?.forEach { sb.append(indent).append("  ").append(it).append('\n') }
        }

        fun visit(id: String, depth: Int, via: Edge?) {
            val c = cards.getValue(id)
            if (id in printed) { sb.append("  ".repeat(depth)).append("- ↩ see “").append(firstLine(c)).append("”\n"); return }
            printed += id
            val shown = c.role !in deferred
            if (shown) line(c, depth, via)
            for (e in out[id].orEmpty().sortedWith(compareBy(reading) { cards.getValue(it.to) })) visit(e.to, if (shown) depth + 1 else depth, e)
        }

        val roots = cards.values.filter { (inDeg[it.id] ?: 0) == 0 }.sortedWith(compareByDescending<Card> { (out[it.id]?.size ?: 0) >= 2 }.then(reading))
        roots.forEach { if (it.id !in printed) visit(it.id, 0, null) }
        // Whatever only sits on a loop never had a root; start from its heaviest card.
        val m = mass(Graph(cards, edges.associateBy { it.id }))
        while (true) {
            val next = cards.values.filter { it.id !in printed }.maxWithOrNull(compareBy<Card>({ m[it.id] ?: 0f }).then(reading.reversed())) ?: break
            visit(next.id, 0, null)
        }
        if (assoc.isNotEmpty()) {
            sb.append("\n## Related\n")
            for (e in assoc) sb.append("- ").append(firstLine(cards.getValue(e.from))).append(" ⋯ ").append(firstLine(cards.getValue(e.to)))
                .append(e.label?.let { " _(${it})_" }.orEmpty()).append('\n')
        }
        val insights = cards.values.filter { it.role == Role.Insight }.sortedWith(reading)
        if (insights.isNotEmpty()) { sb.append("\n## Insights\n"); insights.forEach { sb.append("- ✦ ").append(firstLine(it)).append('\n') } }
        val actions = cards.values.filter { it.role == Role.Action }.sortedWith(reading)
        if (actions.isNotEmpty()) { sb.append("\n## Actions\n"); actions.forEach { sb.append(if (it.done) "- [x] " else "- [ ] ").append(firstLine(it)).append('\n') } }
        return sb.toString()
    }

    // ------------------------------------------------------------------ algorithms

    /** Brandes' betweenness centrality; `associates` links count both ways. */
    fun betweenness(ids: List<String>, edges: List<Edge>): Map<String, Float> {
        val idSet = ids.toHashSet()
        val out = HashMap<String, MutableList<String>>()
        for (e in edges) {
            if (e.from !in idSet || e.to !in idSet) continue
            out.getOrPut(e.from) { ArrayList() } += e.to
            if (!e.kind.directed) out.getOrPut(e.to) { ArrayList() } += e.from
        }
        val cb = HashMap<String, Float>().apply { ids.forEach { put(it, 0f) } }
        for (s in ids) {
            val stack = ArrayList<String>()
            val preds = HashMap<String, MutableList<String>>()
            val sigma = HashMap<String, Float>().apply { put(s, 1f) }
            val dist = HashMap<String, Int>().apply { put(s, 0) }
            val queue = ArrayDeque(listOf(s))
            while (queue.isNotEmpty()) {
                val v = queue.removeFirst()
                stack += v
                for (w in out[v].orEmpty()) {
                    if (w !in dist) { dist[w] = dist.getValue(v) + 1; queue.addLast(w) }
                    if (dist[w] == dist.getValue(v) + 1) {
                        sigma[w] = (sigma[w] ?: 0f) + sigma.getValue(v)
                        preds.getOrPut(w) { ArrayList() } += v
                    }
                }
            }
            val delta = HashMap<String, Float>()
            for (w in stack.asReversed()) {
                for (v in preds[w].orEmpty()) delta[v] = (delta[v] ?: 0f) + sigma.getValue(v) / sigma.getValue(w) * (1f + (delta[w] ?: 0f))
                if (w != s) cb[w] = cb.getValue(w) + (delta[w] ?: 0f)
            }
        }
        return cb
    }

    /** Tarjan's strongly connected components (iterative, so long chains can't overflow the stack). */
    fun stronglyConnected(ids: List<String>, edges: List<Edge>): List<Set<String>> {
        val out = edges.groupBy({ it.from }, { it.to })
        val index = HashMap<String, Int>()
        val low = HashMap<String, Int>()
        val onStack = HashSet<String>()
        val stack = ArrayList<String>()
        val result = ArrayList<Set<String>>()
        var counter = 0
        for (root in ids) {
            if (root in index) continue
            val work = ArrayDeque<Pair<String, Iterator<String>>>()
            index[root] = counter; low[root] = counter; counter++
            stack += root; onStack += root
            work.addLast(root to out[root].orEmpty().iterator())
            while (work.isNotEmpty()) {
                val (v, iter) = work.last()
                if (iter.hasNext()) {
                    val w = iter.next()
                    if (w !in index) {
                        index[w] = counter; low[w] = counter; counter++
                        stack += w; onStack += w
                        work.addLast(w to out[w].orEmpty().iterator())
                    } else if (w in onStack) low[v] = minOf(low.getValue(v), index.getValue(w))
                } else {
                    work.removeLast()
                    work.lastOrNull()?.let { (p, _) -> low[p] = minOf(low.getValue(p), low.getValue(v)) }
                    if (low[v] == index[v]) {
                        val comp = HashSet<String>()
                        while (true) {
                            val w = stack.removeAt(stack.lastIndex); onStack -= w; comp += w
                            if (w == v) break
                        }
                        result += comp
                    }
                }
            }
        }
        return result
    }
}
