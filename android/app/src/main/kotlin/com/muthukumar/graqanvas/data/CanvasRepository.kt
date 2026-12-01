package com.muthukumar.graqanvas.data

import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.muthukumar.graqanvas.domain.AgentBatch
import com.muthukumar.graqanvas.domain.AgentLog
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Role
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Op
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Firestore storage for one user's canvas:
 *   users/{uid}/cards/{id}, users/{uid}/edges/{id}, users/{uid}/meta/camera
 *
 * Reads are live snapshot listeners. Firestore's offline cache fires them immediately for local
 * writes too, so the canvas state is always "what Firestore says", with no second copy to reconcile.
 */
class CanvasRepository(private val db: FirebaseFirestore, uid: String) {
    private val root = db.collection("users").document(uid)
    private val cardsCol = root.collection("cards")
    private val edgesCol = root.collection("edges")
    private val cameraDoc = root.collection("meta").document("camera")
    private val agentLogCol = root.collection("agentLog")

    /** Emits once both collections have produced their first snapshot. */
    fun graph(): Flow<Graph> = combine(cards(), edges()) { c, e -> Graph(c, e) }

    private fun cards(): Flow<Map<String, Card>> = callbackFlow {
        val reg = cardsCol.addSnapshotListener { snap, err ->
            if (err != null) { Log.w(TAG, "cards listener", err); return@addSnapshotListener }
            if (snap != null) trySend(snap.documents.mapNotNull { it.toCard() }.associateBy { it.id })
        }
        awaitClose { reg.remove() }
    }

    private fun edges(): Flow<Map<String, Edge>> = callbackFlow {
        val reg = edgesCol.addSnapshotListener { snap, err ->
            if (err != null) { Log.w(TAG, "edges listener", err); return@addSnapshotListener }
            if (snap != null) trySend(snap.documents.mapNotNull { it.toEdge() }.associateBy { it.id })
        }
        awaitClose { reg.remove() }
    }

    /** Writes ops in batches (Firestore allows 500 writes per batch). Fire-and-forget: works offline. */
    fun write(ops: List<Op>) {
        ops.chunked(450).forEach { chunk ->
            val batch = db.batch()
            for (op in chunk) when (op) {
                is Op.PutCard -> batch.set(cardsCol.document(op.card.id), op.card.toMap())
                is Op.DeleteCard -> batch.delete(cardsCol.document(op.id))
                is Op.PutEdge -> batch.set(edgesCol.document(op.edge.id), op.edge.toMap())
                is Op.DeleteEdge -> batch.delete(edgesCol.document(op.id))
            }
            batch.commit().addOnFailureListener { Log.w(TAG, "write failed", it) }
        }
    }

    /** The newest agent batches (from the Canvas MCP server), newest first. */
    fun agentLog(): Flow<List<AgentBatch>> = callbackFlow {
        val reg = agentLogCol.orderBy("createdAt", Query.Direction.DESCENDING).limit(20).addSnapshotListener { snap, err ->
            if (err != null) { Log.w(TAG, "agentLog listener", err); return@addSnapshotListener }
            if (snap != null) trySend(snap.documents.mapNotNull { it.toBatch() })
        }
        awaitClose { reg.remove() }
    }

    /** Every document a batch touched, before and after. */
    suspend fun agentEntries(batchId: String): List<AgentLog.Entry> =
        agentLogCol.document(batchId).collection("items").get().await().documents
            .sortedBy { it.id.toIntOrNull() ?: 0 }
            .flatMap { d -> d.getString("entries")?.let { runCatching { AgentLog.parseEntries(it) }.getOrNull() }.orEmpty() }

    fun markAgentBatchUndone(batchId: String) {
        agentLogCol.document(batchId).update(mapOf("undone" to true, "undoneAt" to System.currentTimeMillis(), "undoneBy" to "phone"))
            .addOnFailureListener { Log.w(TAG, "mark undone failed", it) }
    }

    private fun DocumentSnapshot.toBatch(): AgentBatch? = runCatching {
        @Suppress("UNCHECKED_CAST")
        AgentBatch(
            id = id,
            createdAt = (get("createdAt") as? Number)?.toLong() ?: 0L,
            agent = getString("agent").orEmpty(),
            summary = getString("summary").orEmpty(),
            level = getString("level"),
            cardIds = (get("cardIds") as? List<String>).orEmpty(),
            undone = getBoolean("undone") ?: false,
        )
    }.getOrNull()

    /** Last camera: from the offline cache if it's there, else a server read capped at 1.5 s so startup never waits on the network. */
    suspend fun loadCamera(): SavedCamera? {
        fun DocumentSnapshot.camera() = if (!exists()) null else SavedCamera(
            float("cx") ?: 0f, float("cy") ?: 0f, float("scale") ?: 1f, getString("activeParentId"), getString("activeLens") ?: "none",
        )
        runCatching { cameraDoc.get(Source.CACHE).await() }.getOrNull()?.camera()?.let { return it }
        return withTimeoutOrNull(1500) { runCatching { cameraDoc.get().await() }.getOrNull()?.camera() }
    }

    fun saveCamera(c: SavedCamera) {
        cameraDoc.set(
            mapOf(
                "cx" to c.cx.toDouble(), "cy" to c.cy.toDouble(), "scale" to c.scale.toDouble(),
                "activeParentId" to c.activeParentId, "activeLens" to c.activeLens,
            ),
            SetOptions.merge(),
        )
    }

    /** [activeLens]: "none" | "trace" | "xray". */
    data class SavedCamera(val cx: Float, val cy: Float, val scale: Float, val activeParentId: String? = null, val activeLens: String = "none")

    // ------------------------------------------------------------------ mapping

    /** `status` carries the capture stack ("parked") so the field the Synapse build wrote keeps working. */
    private fun Card.toMap() = mapOf(
        "text" to text, "x" to x.toDouble(), "y" to y.toDouble(), "w" to w.toDouble(), "h" to h.toDouble(),
        "color" to color, "createdAt" to createdAt, "updatedAt" to System.currentTimeMillis(),
        "parentId" to parentId, "role" to role.id, "pinnedMass" to pinnedMass, "folded" to folded, "done" to done,
        "status" to if (parked) "parked" else "active",
        "innerX" to innerX?.toDouble(), "innerY" to innerY?.toDouble(),
        // Writes replace the whole document: a page's body must ride along on every write or it's lost.
        "body" to body?.takeIf { it.isNotBlank() },
    )

    private fun Edge.toMap() = mapOf(
        "from" to from, "to" to to, "createdAt" to createdAt,
        "kind" to kind.id, "weight" to weight, "label" to label,
    )

    private fun DocumentSnapshot.float(key: String): Float? = (get(key) as? Number)?.toFloat()

    private fun DocumentSnapshot.toCard(): Card? = runCatching {
        Card(
            id = id,
            text = getString("text") ?: "",
            x = float("x") ?: 0f,
            y = float("y") ?: 0f,
            w = float("w") ?: Card.DEFAULT_W,
            h = float("h") ?: Card.DEFAULT_H,
            color = ((get("color") as? Number)?.toInt() ?: 0).coerceIn(0, Card.COLOR_COUNT - 1),
            createdAt = (get("createdAt") as? Number)?.toLong() ?: 0L,
            parentId = getString("parentId"),
            role = Role.of(getString("role")),
            pinnedMass = ((get("pinnedMass") as? Number)?.toInt() ?: 0).coerceIn(0, Card.MAX_PIN),
            folded = getBoolean("folded") ?: false,
            parked = getString("status") == "parked",
            done = getBoolean("done") ?: false,
            innerX = float("innerX"),
            innerY = float("innerY"),
            body = getString("body")?.takeIf { it.isNotBlank() },
        )
    }.getOrNull()

    private fun DocumentSnapshot.toEdge(): Edge? {
        val from = getString("from") ?: return null
        val to = getString("to") ?: return null
        return Edge(
            id, from, to, (get("createdAt") as? Number)?.toLong() ?: 0L,
            kind = Kind.of(getString("kind"), getString("polarity")),
            weight = ((get("weight") as? Number)?.toInt() ?: 1).coerceIn(1, 3),
            label = (getString("label") ?: getString("tag"))?.let(Edge::cleanLabel),
        )
    }

    private companion object { const val TAG = "CanvasRepository" }
}
