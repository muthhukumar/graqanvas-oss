package com.muthukumar.graqanvas.domain

/**
 * Every change to the canvas is a list of [Op]s. The same ops are written to Firestore in one batch
 * and inverted for undo, so undo/redo works for anything the app can do.
 */
sealed interface Op {
    data class PutCard(val card: Card) : Op
    data class DeleteCard(val id: String) : Op
    data class PutEdge(val edge: Edge) : Op
    data class DeleteEdge(val id: String) : Op
}

fun Graph.applying(op: Op): Graph = when (op) {
    is Op.PutCard -> copy(cards = cards + (op.card.id to op.card))
    is Op.DeleteCard -> copy(cards = cards - op.id)
    is Op.PutEdge -> copy(edges = edges + (op.edge.id to op.edge))
    is Op.DeleteEdge -> copy(edges = edges - op.id)
}

fun Graph.applying(ops: List<Op>): Graph = ops.fold(this) { g, op -> g.applying(op) }

/** Ops that undo [ops] when applied to the graph [ops] produced. Ops that change nothing are dropped. */
fun Graph.inverseOf(ops: List<Op>): List<Op> {
    var g = this
    val inverse = ArrayList<Op>()
    for (op in ops) {
        val inv: Op? = when (op) {
            is Op.PutCard -> g.cards[op.card.id]?.let { if (it == op.card) null else Op.PutCard(it) } ?: Op.DeleteCard(op.card.id)
            is Op.DeleteCard -> g.cards[op.id]?.let { Op.PutCard(it) }
            is Op.PutEdge -> g.edges[op.edge.id]?.let { if (it == op.edge) null else Op.PutEdge(it) } ?: Op.DeleteEdge(op.edge.id)
            is Op.DeleteEdge -> g.edges[op.id]?.let { Op.PutEdge(it) }
        }
        if (inv != null) inverse += inv
        g = g.applying(op)
    }
    return inverse.asReversed().toList()
}

/** Session undo history. Entries hold both directions so redo doesn't need to recompute. */
class UndoStack(private val limit: Int = 200) {
    data class Entry(val label: String, val forward: List<Op>, val inverse: List<Op>)

    private val undo = ArrayDeque<Entry>()
    private val redo = ArrayDeque<Entry>()

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    fun push(entry: Entry) {
        undo.addLast(entry)
        if (undo.size > limit) undo.removeFirst()
        redo.clear()
    }

    /** Drops the newest entry without making it redoable (used when a new card is abandoned empty). */
    fun discardLast(label: String): Boolean =
        if (undo.lastOrNull()?.label == label) { undo.removeLast(); true } else false

    fun popUndo(): Entry? = undo.removeLastOrNull()?.also { redo.addLast(it) }
    fun popRedo(): Entry? = redo.removeLastOrNull()?.also { undo.addLast(it) }
}
