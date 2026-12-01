package com.muthukumar.graqanvas.domain

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect

/** What a card is for, shown as a small corner glyph. */
enum class Role(val id: String, val glyph: String, val label: String) {
    Note("note", "", "Note"), Question("question", "?", "Question"), Insight("insight", "✦", "Insight"), Action("action", "☐", "Action");

    fun next(): Role = entries[(ordinal + 1) % entries.size]

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Note }
}

/** The nature of a connection. */
enum class Kind(val id: String, val symbol: String, val label: String, val directed: Boolean) {
    Flows("flows", "→", "Flows", true),
    Supports("supports", "⊸", "Supports", true),
    Conflicts("conflicts", "⊣", "Conflicts", true),
    Associates("associates", "⋯", "Associates", false);

    fun next(): Kind = entries[(ordinal + 1) % entries.size]

    companion object {
        /**
         * Reads a kind, falling back to the Synapse build's `polarity` field so its data keeps its meaning:
         * amplifies/neutral → flows (a plain causal arrow), relieves → conflicts (A blocks B).
         */
        fun of(kind: String?, legacyPolarity: String? = null): Kind = entries.firstOrNull { it.id == kind } ?: when (legacyPolarity) {
            "relieves" -> Conflicts
            else -> Flows
        }
    }
}

/**
 * A text card on the canvas. Coordinates are world units (1 unit = 1dp at 100% zoom).
 * [w]/[h] are the last measured size, stored so edges, layout and export know it for cards that
 * aren't on screen.
 *
 * [parentId]: the card whose sub-canvas this card lives in (null = root).
 * [pinnedMass]: 0..2, a manual boost to the card's visual mass.
 * [folded]: this card's downstream branch is collapsed into it.
 * [parked]: waiting in the capture stack, not yet dealt onto a canvas.
 * [done]: for Action cards, ☑ instead of ☐.
 * [innerX]/[innerY]: where this card's own hub sits inside its sub-canvas (null = never placed).
 * [body]: a page's long-form content (see [Page]); [text] is then its short title. Null = a plain card.
 */
@Immutable
data class Card(
    val id: String,
    val text: String,
    val x: Float,
    val y: Float,
    val w: Float = DEFAULT_W,
    val h: Float = DEFAULT_H,
    val color: Int = 0,
    val createdAt: Long = 0L,
    val parentId: String? = null,
    val role: Role = Role.Note,
    val pinnedMass: Int = 0,
    val folded: Boolean = false,
    val parked: Boolean = false,
    val done: Boolean = false,
    val innerX: Float? = null,
    val innerY: Float? = null,
    val body: String? = null,
) {
    val rect: Rect get() = Rect(x, y, x + w, y + h)
    val isPage: Boolean get() = !body.isNullOrBlank()

    companion object {
        const val DEFAULT_W = 160f
        const val DEFAULT_H = 48f
        const val COLOR_COUNT = 6
        const val MAX_PIN = 2
        const val MAX_BODY = 100_000
    }
}

/** A connection [from] → [to] with a [kind], a strength (1–3) and an optional short [label]. */
@Immutable
data class Edge(
    val id: String,
    val from: String,
    val to: String,
    val createdAt: Long = 0L,
    val kind: Kind = Kind.Flows,
    val weight: Int = 1,
    val label: String? = null,
) {
    companion object {
        const val MAX_LABEL = 20
        /** Labels are one or two short words: trimmed, single-spaced, at most [MAX_LABEL] characters. */
        fun cleanLabel(raw: String): String? =
            raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString(" ").take(MAX_LABEL).trim().ifEmpty { null }
    }
}

@Immutable
data class Graph(
    val cards: Map<String, Card> = emptyMap(),
    val edges: Map<String, Edge> = emptyMap(),
) {
    fun edgesOf(cardIds: Set<String>): List<Edge> = edges.values.filter { it.from in cardIds || it.to in cardIds }

    fun hasEdge(from: String, to: String): Boolean = edges.values.any { it.from == from && it.to == to }

    /** Edges whose both ends exist (a remote delete can briefly leave dangling ones). */
    val liveEdges: List<Edge> get() = edges.values.filter { it.from in cards && it.to in cards && it.from != it.to }

    fun bounds(): Rect? = cards.values.map { it.rect }.reduceOrNull { a, b -> a.union(b) }

    /**
     * One canvas level ([parentId] null = root) as it is drawn: placed cards minus those folded
     * away, and the edges between them.
     */
    fun scene(parentId: String?): Graph {
        val level = Graph(cards.filterValues { it.parentId == parentId && !it.parked }, edges)
        val hidden = level.foldedAway()
        val cs = level.cards.filterKeys { it !in hidden }
        return Graph(cs, edges.filterValues { it.from in cs && it.to in cs && it.from != it.to })
    }

    /**
     * [scene] plus, inside a card, that card itself as the level's hub, so links between the cards
     * here and the card they live in draw as ordinary arrows. The hub keeps the parent's id (a
     * link dropped on it is a real link to the parent) and sits at the parent's innerX/innerY, or
     * left of this level's cards when it has never been placed.
     */
    fun sceneWithHub(parentId: String?): Graph {
        val base = scene(parentId)
        val parent = parentId?.let { cards[it] } ?: return base
        val hub = parent.copy(x = parent.innerX ?: base.defaultHubX(parent), y = parent.innerY ?: base.defaultHubY(parent), folded = false)
        val cs = base.cards + (hub.id to hub)
        return Graph(cs, edges.filterValues { it.from in cs && it.to in cs && it.from != it.to })
    }

    private fun defaultHubX(hub: Card): Float = bounds()?.let { snap(it.left - hub.w - 200f) } ?: snap(-hub.w / 2)
    private fun defaultHubY(hub: Card): Float = bounds()?.let { snap(it.center.y - hub.h / 2) } ?: -200f

    /** The cards hidden on this level because a card upstream of them is folded. */
    fun foldedAway(): Set<String> {
        val hidden = HashSet<String>()
        for (f in cards.values.filter { it.folded }) hidden += branchOf(f.id)
        return hidden
    }

    /**
     * The branch a fold collapses: everything reachable downstream of [rootId] (following
     * directed connections) that isn't also fed from outside the branch. A card the rest of the map
     * still depends on stays visible.
     */
    fun branchOf(rootId: String): Set<String> {
        val live = liveEdges.filter { it.from in cards && it.to in cards }
        val out = live.groupBy { it.from }
        val reach = LinkedHashSet<String>()
        val stack = ArrayDeque(listOf(rootId))
        while (stack.isNotEmpty()) {
            val v = stack.removeLast()
            for (e in out[v].orEmpty()) if (e.to != rootId && reach.add(e.to)) stack.addLast(e.to)
        }
        val incoming = live.groupBy { it.to }
        var changed = true
        while (changed) {
            changed = false
            for (v in reach.toList()) {
                if (incoming[v].orEmpty().any { it.from != rootId && it.from !in reach }) { reach.remove(v); changed = true }
            }
        }
        return reach
    }

    /** Cards waiting in the capture stack, oldest first. */
    val parked: List<Card> get() = cards.values.filter { it.parked }.sortedBy { it.createdAt }

    /** [id] and every card nested under it, at any depth. */
    fun descendantsOf(id: String): Set<String> {
        val children = cards.values.groupBy { it.parentId }
        val out = LinkedHashSet<String>()
        val stack = ArrayDeque(listOf(id))
        while (stack.isNotEmpty()) {
            val v = stack.removeLast()
            if (out.add(v)) children[v]?.forEach { stack.addLast(it.id) }
        }
        return out
    }

    /** Root → … → [parentId] (empty for the root canvas). Stops on a cycle or a missing card. */
    fun pathTo(parentId: String?): List<Card> {
        val path = ArrayList<Card>()
        var cur = parentId
        val seen = HashSet<String>()
        while (cur != null && seen.add(cur)) {
            val c = cards[cur] ?: break
            path += c
            cur = c.parentId
        }
        return path.asReversed()
    }
}

fun Rect.union(o: Rect): Rect = Rect(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))

/** Snapping grid: cards snap to half of it when dropped. */
const val GRID = 24f

fun snap(v: Float): Float = Math.round(v / (GRID / 2)) * (GRID / 2)
