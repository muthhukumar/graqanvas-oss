package com.muthukumar.graqanvas.domain

/**
 * The map as something to read rather than look at: each card's connections as sentences, a
 * card's inside as an ordered lesson, and a level as threads (a tree from where things start).
 * Pure functions over the whole [Graph]; parked (capture stack) cards are left out.
 */
object Reading {
    fun title(c: Card): String = c.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "Untitled"

    /** Lines after the title, if any. */
    fun details(c: Card): String? {
        val lines = c.text.lines().dropWhile { it.isBlank() }
        return lines.drop(1).joinToString("\n").trim().ifEmpty { null }
    }

    // ------------------------------------------------------------------ one card's connections

    /** How another card relates to the one being read, phrased from the reader's side. */
    enum class Relation(val heading: String) {
        Because("Because of"),
        LeadsTo("Leads to"),
        HelpedBy("Helped by"),
        Helps("Helps"),
        CounteredBy("Pushed back by"),
        Counters("Pushes back on"),
        Related("Related"),
    }

    data class Link(val edge: Edge, val other: Card, val relation: Relation)

    private fun relationOf(e: Edge, outgoing: Boolean): Relation = when (e.kind) {
        Kind.Flows -> if (outgoing) Relation.LeadsTo else Relation.Because
        Kind.Supports -> if (outgoing) Relation.Helps else Relation.HelpedBy
        Kind.Conflicts -> if (outgoing) Relation.Counters else Relation.CounteredBy
        Kind.Associates -> Relation.Related
    }

    private val strongestFirst = compareByDescending<Link> { it.edge.weight }.thenBy { it.other.y }.thenBy { it.other.x }

    /**
     * Every connection of [id] on any level, grouped in [Relation] order. Links between a card and
     * the card it lives in (or its own children) are structure, shown as "In …" and "Inside", so
     * they're left out here.
     */
    fun links(g: Graph, id: String): List<Pair<Relation, List<Link>>> {
        val card = g.cards[id] ?: return emptyList()
        val all = ArrayList<Link>()
        for (e in g.liveEdges) {
            val outgoing = e.from == id
            if (!outgoing && e.to != id) continue
            val other = g.cards[if (outgoing) e.to else e.from] ?: continue
            if (other.parked || other.parentId == id || card.parentId == other.id) continue
            all += Link(e, other, relationOf(e, outgoing))
        }
        return Relation.entries.mapNotNull { r -> all.filter { it.relation == r }.sortedWith(strongestFirst).takeIf { it.isNotEmpty() }?.let { r to it } }
    }

    // ------------------------------------------------------------------ a card's inside, as a lesson

    data class Step(val card: Card, val next: List<Link>)

    /**
     * The cards inside [id] in reading order: follow the arrows (a topological order that keeps
     * a chain going while it can), starting from whatever [id] itself points at, then the cards
     * that unlock the most. Each step lists where it leads. Cycles don't stop it.
     */
    fun inside(g: Graph, id: String): List<Step> {
        val cards = g.cards.values.filter { it.parentId == id && !it.parked }.associateBy { it.id }
        if (cards.isEmpty()) return emptyList()
        val directed = g.liveEdges.filter { it.kind.directed && it.from in cards && it.to in cards }
        val succ = directed.groupBy({ it.from }, { it.to })
        val inDeg = HashMap<String, Int>().apply { cards.keys.forEach { put(it, 0) }; directed.forEach { put(it.to, getValue(it.to) + 1) } }
        val fromParent = g.liveEdges.filter { it.from == id && it.to in cards }.mapTo(HashSet()) { it.to }
        val reach = cards.keys.associateWith { start ->
            val seen = HashSet<String>(); val stack = ArrayDeque(listOf(start))
            while (stack.isNotEmpty()) for (w in succ[stack.removeLast()].orEmpty()) if (seen.add(w)) stack.addLast(w)
            seen.size
        }
        val order = ArrayList<Card>()
        val done = HashSet<String>()
        var last: String? = null
        while (order.size < cards.size) {
            val ready = cards.values.filter { it.id !in done && inDeg.getValue(it.id) <= 0 }
                .ifEmpty { cards.values.filter { it.id !in done } } // a loop: break in anywhere
            val lastNext = last?.let { succ[it].orEmpty().toSet() }.orEmpty()
            val pick = ready.minWith(
                compareBy<Card>({ if (it.id in lastNext) 0 else 1 }, { if (it.id in fromParent) 0 else 1 }, { -reach.getValue(it.id) }, { inDeg.getValue(it.id) }, { it.y }, { it.x }, { it.id }),
            )
            order += pick; done += pick.id; last = pick.id
            for (w in succ[pick.id].orEmpty()) inDeg[w] = inDeg.getValue(w) - 1
        }
        return order.map { c ->
            val next = g.liveEdges.filter { e -> (e.from == c.id && e.to != id) || (!e.kind.directed && e.to == c.id && e.from != id) }
                .mapNotNull { e ->
                    val outgoing = e.from == c.id
                    val other = g.cards[if (outgoing) e.to else e.from]?.takeIf { !it.parked } ?: return@mapNotNull null
                    Link(e, other, relationOf(e, outgoing))
                }
                .sortedWith(strongestFirst)
            Step(c, next)
        }
    }

    // ------------------------------------------------------------------ a level, as threads

    /**
     * One row of the threads tree: [card] reached from its parent row through [via]. A card shows
     * up in full once, at the shallowest place it's reached; anywhere else it's a [repeat] (a
     * pointer, not expanded again).
     */
    data class Node(val card: Card, val via: Edge?, val children: List<Node>, val repeat: Boolean) {
        val size: Int get() = 1 + children.sumOf { if (it.repeat) 0 else it.size }
    }

    data class Threads(
        /** Where things start: no arrows in, two or more out. */
        val foundations: List<Node>,
        /** Every other thread, biggest first. */
        val threads: List<Node>,
        /** Cards with no arrows in or out on this level. */
        val loose: List<Card>,
    )

    private val kindOrder = listOf(Kind.Flows, Kind.Supports, Kind.Conflicts)

    fun threads(g: Graph, level: String?): Threads {
        val cards = g.cards.values.filter { it.parentId == level && !it.parked }.associateBy { it.id }
        val directed = g.liveEdges.filter { it.kind.directed && it.from in cards && it.to in cards }
        val out = directed.groupBy { it.from }
        val inDeg = directed.groupingBy { it.to }.eachCount()
        val reach = cards.keys.associateWith { start ->
            val seen = HashSet<String>(); val stack = ArrayDeque(listOf(start))
            while (stack.isNotEmpty()) for (e in out[stack.removeLast()].orEmpty()) if (seen.add(e.to)) stack.addLast(e.to)
            seen.size
        }
        fun childrenOf(id: String) = out[id].orEmpty().sortedWith(
            compareByDescending<Edge> { it.weight }.thenBy { kindOrder.indexOf(it.kind) }.thenBy { cards.getValue(it.to).y }.thenBy { cards.getValue(it.to).x },
        )

        // Breadth first from each root in turn, so every card is expanded at the shallowest place it's reached.
        val homed = HashSet<String>()
        val rows = HashMap<String, MutableList<Pair<Edge, Boolean>>>() // card → (edge to child, child is a repeat)
        fun grow(root: String) {
            homed += root
            val queue = ArrayDeque(listOf(root))
            while (queue.isNotEmpty()) {
                val v = queue.removeFirst()
                val list = rows.getOrPut(v) { ArrayList() }
                for (e in childrenOf(v)) {
                    if (homed.add(e.to)) { list += e to false; queue.addLast(e.to) } else list += e to true
                }
            }
        }
        fun build(id: String, via: Edge?): Node =
            Node(cards.getValue(id), via, rows[id].orEmpty().map { (e, repeat) -> if (repeat) Node(cards.getValue(e.to), e, emptyList(), true) else build(e.to, e) }, false)

        val byReach = compareByDescending<Card> { reach.getValue(it.id) }.thenBy { it.y }.thenBy { it.x }
        val sources = cards.values.filter { (inDeg[it.id] ?: 0) == 0 && out[it.id].orEmpty().isNotEmpty() }
        val foundationIds = sources.filter { out.getValue(it.id).size >= 2 }.sortedWith(byReach).map { it.id }
        foundationIds.forEach(::grow)
        val otherIds = ArrayList<String>()
        for (c in sources.filter { it.id !in homed }.sortedWith(byReach)) if (c.id !in homed) { grow(c.id); otherIds += c.id }
        // Whatever only sits on loops had no start: begin at its most connected card.
        while (true) {
            val next = cards.values.filter { it.id !in homed && out[it.id].orEmpty().isNotEmpty() }.maxWithOrNull(compareBy<Card> { reach.getValue(it.id) }.thenBy { -it.y }) ?: break
            grow(next.id); otherIds += next.id
        }
        val connected = directed.flatMapTo(HashSet()) { listOf(it.from, it.to) }
        return Threads(
            foundations = foundationIds.map { build(it, null) },
            threads = otherIds.map { build(it, null) }.sortedByDescending { it.size },
            loose = cards.values.filter { it.id !in connected }.sortedWith(compareBy({ it.y }, { it.x })),
        )
    }

    // ------------------------------------------------------------------ where things land

    data class Landing(val card: Card, val from: List<Card>)

    /** Cards on [level] that many arrows lead into (3+), most first: the pressure points of a map. */
    fun landings(g: Graph, level: String?, max: Int = 4): List<Landing> {
        val cards = g.cards.values.filter { it.parentId == level && !it.parked }.associateBy { it.id }
        return g.liveEdges.filter { it.kind.directed && it.to in cards && g.cards[it.from]?.parked == false }
            .groupBy { it.to }
            .filterValues { it.size >= 3 }
            .map { (to, es) -> Landing(cards.getValue(to), es.sortedByDescending { it.weight }.mapNotNull { g.cards[it.from] }) }
            .sortedByDescending { it.from.size }
            .take(max)
    }
}
