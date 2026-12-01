package com.muthukumar.graqanvas.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** JSON backup and Mermaid text. The PNG export lives in the UI layer (it needs android.graphics). */
object Export {
    @Serializable
    data class CardDto(
        val id: String, val text: String, val x: Float, val y: Float, val w: Float, val h: Float, val color: Int = 0,
        // v2 (all optional so v1 backups still import)
        val parentId: String? = null, val role: String = "note", val pinnedMass: Int = 0, val folded: Boolean = false,
        val parked: Boolean = false, val done: Boolean = false, val createdAt: Long = 0L,
        /** From the Synapse build's backups: "parked" there meant the same capture stack. */
        val status: String? = null,
        /** Where the card's hub sits inside its own sub-canvas. */
        val innerX: Float? = null, val innerY: Float? = null,
        /** A page's content (null for plain cards). */
        val body: String? = null,
    )

    @Serializable
    data class EdgeDto(
        val id: String, val from: String, val to: String,
        val kind: String? = null, val weight: Int = 1, val label: String? = null,
        /** From the Synapse build's backups; read only when [kind] is missing. */
        val polarity: String? = null, val tag: String? = null,
    )

    @Serializable
    // "graqanvas" is the backup format id (the app's original name); keep it so older backups still import.
    data class FileDto(val app: String = "graqanvas", val version: Int = 3, val cards: List<CardDto>, val edges: List<EdgeDto>)

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    /** The whole graph: every level and the capture stack too. */
    fun toJson(graph: Graph): String = json.encodeToString(
        FileDto.serializer(),
        FileDto(
            cards = graph.cards.values.sortedWith(compareBy({ it.y }, { it.x })).map {
                CardDto(it.id, it.text, it.x, it.y, it.w, it.h, it.color, it.parentId, it.role.id, it.pinnedMass, it.folded, it.parked, it.done, it.createdAt, innerX = it.innerX, innerY = it.innerY, body = it.body)
            },
            edges = graph.liveEdges.map { EdgeDto(it.id, it.from, it.to, it.kind.id, it.weight, it.label) },
        ),
    )

    /** Parses a backup. Throws [IllegalArgumentException] with a readable message if it isn't one. */
    fun fromJson(text: String): Graph {
        val file = try {
            json.decodeFromString(FileDto.serializer(), text)
        } catch (e: Exception) {
            throw IllegalArgumentException("That file isn't a Canvas backup.", e)
        }
        require(file.app == "graqanvas") { "That file isn't a Canvas backup." }
        fun Float.finite(default: Float) = if (isFinite()) this else default
        val ids = file.cards.map { it.id }.toSet()
        val cards = file.cards.associate {
            it.id to Card(
                it.id, it.text.take(20_000), it.x.finite(0f), it.y.finite(0f),
                it.w.finite(Card.DEFAULT_W).coerceIn(1f, 4000f), it.h.finite(Card.DEFAULT_H).coerceIn(1f, 4000f),
                it.color.coerceIn(0, Card.COLOR_COUNT - 1),
                createdAt = it.createdAt,
                parentId = it.parentId?.takeIf { p -> p in ids && p != it.id },
                role = Role.of(it.role),
                pinnedMass = it.pinnedMass.coerceIn(0, Card.MAX_PIN),
                folded = it.folded,
                parked = it.parked || it.status == "parked",
                done = it.done,
                innerX = it.innerX?.takeIf { v -> v.isFinite() },
                innerY = it.innerY?.takeIf { v -> v.isFinite() },
                body = it.body?.take(Card.MAX_BODY)?.takeIf { b -> b.isNotBlank() },
            )
        }.let { breakParentCycles(it) }
        val edges = file.edges.filter { it.from in cards && it.to in cards && it.from != it.to }.associate {
            it.id to Edge(
                it.id, it.from, it.to, kind = Kind.of(it.kind, it.polarity), weight = it.weight.coerceIn(1, 3),
                label = (it.label ?: it.tag)?.let(Edge::cleanLabel),
            )
        }
        return Graph(cards, edges)
    }

    /** A hand-edited file could nest cards in a circle; lift any card on such a loop to the root. */
    private fun breakParentCycles(cards: Map<String, Card>): Map<String, Card> {
        val out = HashMap(cards)
        for (c in cards.values) {
            val seen = HashSet<String>()
            var cur: String? = c.id
            while (cur != null && seen.add(cur)) cur = out[cur]?.parentId
            if (cur != null) out[cur] = out.getValue(cur).copy(parentId = null)
        }
        return out
    }

    /**
     * Ops that add [imported] next to [current] (to its right), with fresh ids so importing the
     * same file twice duplicates rather than overwrites.
     */
    fun importOps(current: Graph, imported: Graph, newId: () -> String, now: Long): List<Op> {
        if (imported.cards.isEmpty()) return emptyList()
        // Only root-level cards are shifted; nested cards live in their parent's own coordinate space.
        val src = imported.scene(null).bounds() ?: imported.bounds()!!
        val dst = current.scene(null).bounds()
        val shiftX = if (dst == null) -src.left else dst.right + 120f - src.left
        val shiftY = if (dst == null) -src.top else dst.top - src.top
        val ids = imported.cards.keys.associateWith { newId() }
        val cards = imported.cards.values.map {
            val root = it.parentId == null
            Op.PutCard(it.copy(
                id = ids.getValue(it.id), parentId = it.parentId?.let(ids::getValue), createdAt = now,
                x = if (root) snap(it.x + shiftX) else it.x, y = if (root) snap(it.y + shiftY) else it.y,
            ))
        }
        val edges = imported.liveEdges.map { Op.PutEdge(it.copy(id = newId(), from = ids.getValue(it.from), to = ids.getValue(it.to), createdAt = now)) }
        return cards + edges
    }

    /**
     * Mermaid flowchart of one scene, left to right, cards in reading order. Each connection kind gets
     * its own Mermaid arrow: flows `-->`, supports `--o`, conflicts `-.-x` (dashed, blocked end),
     * associates `-.-` (dotted, no head). Weight 3 is thick (`==`); the micro-label rides the arrow.
     */
    fun toMermaid(graph: Graph): String {
        val cards = graph.cards.values.sortedWith(compareBy({ it.y }, { it.x }, { it.id }))
        val ids = cards.withIndex().associate { (i, c) -> c.id to "n${i + 1}" }
        return buildString {
            appendLine("graph LR")
            for (c in cards) {
                val glyph = c.role.glyph.let { if (c.role == Role.Action && c.done) "☑" else it }
                appendLine("    ${ids[c.id]}[\"${if (glyph.isEmpty()) "" else "$glyph "}${mermaidLabel(c.text)}\"]")
            }
            for (e in graph.liveEdges.sortedWith(compareBy({ ids[it.from]!!.drop(1).toInt() }, { ids[it.to]!!.drop(1).toInt() }))) {
                val heavy = e.weight >= 3
                val arrow = when (e.kind) {
                    Kind.Flows -> if (heavy) "==>" else "-->"
                    Kind.Supports -> if (heavy) "==o" else "--o"
                    Kind.Conflicts -> if (heavy) "==x" else "-.-x"
                    Kind.Associates -> if (heavy) "===" else "-.-"
                }
                appendLine("    ${ids[e.from]} $arrow${e.label?.let { "|\"${mermaidLabel(it)}\"|" }.orEmpty()} ${ids[e.to]}")
            }
        }
    }

    private fun mermaidLabel(text: String): String {
        val t = text.trim().ifEmpty { " " }
        return t.replace("&", "#amp;").replace("\"", "#quot;").replace("<", "#lt;").replace(">", "#gt;")
            .replace("\r\n", "\n").replace("\n", "<br/>")
    }
}
