package com.muthukumar.graqanvas.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Edits made by an agent through the Canvas MCP server (`mcp/` in this repo). Each tool call is one
 * batch, logged at users/{uid}/agentLog/{id} with the before- and after-state of every document it
 * touched (JSON in items/{n}). The phone shows new batches with Undo / Show; undo runs the same
 * rules as the server's `undoOps` (mcp/src/store.ts): anything changed since the batch is left alone.
 */
data class AgentBatch(
    val id: String,
    val createdAt: Long,
    val agent: String,
    val summary: String,
    val level: String?,
    val cardIds: List<String>,
    val undone: Boolean,
) {
    /** "Claude Code", "opencode", … for the toast. */
    val agentName: String get() = when (agent) {
        "claude-code" -> "Claude Code"
        "claude" -> "Claude"
        "opencode" -> "opencode"
        else -> agent.ifEmpty { "An agent" }
    }
}

object AgentLog {
    @Serializable
    data class CardJson(
        val id: String, val text: String = "", val x: Float = 0f, val y: Float = 0f, val w: Float = Card.DEFAULT_W, val h: Float = Card.DEFAULT_H,
        val color: Int = 0, val createdAt: Long = 0L, val parentId: String? = null, val role: String = "note", val pinnedMass: Int = 0,
        val folded: Boolean = false, val parked: Boolean = false, val done: Boolean = false,
        val innerX: Float? = null, val innerY: Float? = null, val body: String? = null,
    ) {
        fun toCard() = Card(
            id, text, x, y, w, h, color.coerceIn(0, Card.COLOR_COUNT - 1), createdAt, parentId, Role.of(role),
            pinnedMass.coerceIn(0, Card.MAX_PIN), folded, parked, done, innerX?.takeIf { it.isFinite() }, innerY?.takeIf { it.isFinite() },
            body?.takeIf { it.isNotBlank() },
        )
    }

    @Serializable
    data class EdgeJson(
        val id: String, val from: String, val to: String, val createdAt: Long = 0L,
        val kind: String = "flows", val weight: Int = 1, val label: String? = null,
    ) {
        fun toEdge() = Edge(id, from, to, createdAt, Kind.of(kind), weight.coerceIn(1, 3), label?.let(Edge::cleanLabel))
    }

    @Serializable
    private data class EntryJson(val col: String, val id: String, val before: kotlinx.serialization.json.JsonObject? = null, val after: kotlinx.serialization.json.JsonObject? = null)

    /** One touched document: a card or an edge, before and after the batch (null = didn't exist). */
    sealed interface Entry {
        val id: String
        data class CardEntry(override val id: String, val before: Card?, val after: Card?) : Entry
        data class EdgeEntry(override val id: String, val before: Edge?, val after: Edge?) : Entry
    }

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun parseEntries(text: String): List<Entry> = json.decodeFromString<List<EntryJson>>(text).mapNotNull { e ->
        when (e.col) {
            "cards" -> Entry.CardEntry(e.id, e.before?.let { json.decodeFromJsonElement(CardJson.serializer(), it).toCard() }, e.after?.let { json.decodeFromJsonElement(CardJson.serializer(), it).toCard() })
            "edges" -> Entry.EdgeEntry(e.id, e.before?.let { json.decodeFromJsonElement(EdgeJson.serializer(), it).toEdge() }, e.after?.let { json.decodeFromJsonElement(EdgeJson.serializer(), it).toEdge() })
            else -> null
        }
    }

    /** What counts as "changed since": everything but the size, which the phone re-measures. */
    private fun Card.signature() = listOf(text, x, y, color, parentId, role, pinnedMass, folded, parked, done, body)
    private fun Edge.signature() = listOf(from, to, kind, weight, label)

    data class Undo(val ops: List<Op>, val conflicts: Int)

    /** Ops that put back the before-state of [entries] on [graph], skipping anything changed since (unless [force]). */
    fun undoOps(graph: Graph, entries: List<Entry>, force: Boolean = false): Undo {
        var conflicts = 0
        val inBatch = entries.map { (if (it is Entry.CardEntry) "c/" else "e/") + it.id }.toSet()
        val putCards = ArrayList<Op>(); val delCards = ArrayList<Op>(); val lifts = ArrayList<Op>()
        val delEdges = ArrayList<Op>(); val putEdges = ArrayList<Op>()
        val restored = HashSet<String>(); val removed = HashSet<String>()

        for (e in entries.filterIsInstance<Entry.CardEntry>()) {
            val now = graph.cards[e.id]
            if (e.after != null && now == null && e.before == null) continue // already gone
            val changed = if (e.after == null) now != null else now == null || now.signature() != e.after.signature()
            if (changed && !force) { conflicts++; continue }
            if (e.before == null) {
                val strayEdges = graph.edges.values.filter { (it.from == e.id || it.to == e.id) && "e/${it.id}" !in inBatch }
                val strayKids = graph.cards.values.filter { it.parentId == e.id && "c/${it.id}" !in inBatch }
                if ((strayEdges.isNotEmpty() || strayKids.isNotEmpty()) && !force) { conflicts++; continue }
                strayEdges.forEach { delEdges += Op.DeleteEdge(it.id) }
                strayKids.forEach { lifts += Op.PutCard(it.copy(parentId = e.after?.parentId)) }
                delCards += Op.DeleteCard(e.id); removed += e.id
            } else {
                putCards += Op.PutCard(e.before); restored += e.id
            }
        }
        fun exists(id: String) = (id in graph.cards && id !in removed) || id in restored
        for (e in entries.filterIsInstance<Entry.EdgeEntry>()) {
            val now = graph.edges[e.id]
            if (e.after != null && now == null && e.before == null) continue
            val changed = if (e.after == null) now != null else now == null || now.signature() != e.after.signature()
            if (changed && !force) { conflicts++; continue }
            if (e.before == null) delEdges += Op.DeleteEdge(e.id)
            else if (!exists(e.before.from) || !exists(e.before.to)) conflicts++
            else putEdges += Op.PutEdge(e.before)
        }
        return Undo(putCards + lifts + delEdges + delCards + putEdges, conflicts)
    }
}
