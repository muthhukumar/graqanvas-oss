package com.muthukumar.graqanvas.canvas

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.muthukumar.graqanvas.data.CanvasRepository
import com.muthukumar.graqanvas.design.CairnMotion
import com.muthukumar.graqanvas.domain.AgentBatch
import com.muthukumar.graqanvas.domain.AgentLog
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Curve
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Export
import com.muthukumar.graqanvas.domain.ForceLayout
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Layout
import com.muthukumar.graqanvas.domain.Role
import com.muthukumar.graqanvas.domain.Op
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Lenses
import com.muthukumar.graqanvas.domain.UndoStack
import com.muthukumar.graqanvas.domain.applying
import com.muthukumar.graqanvas.domain.distanceTo
import com.muthukumar.graqanvas.domain.edgeCurve
import com.muthukumar.graqanvas.domain.inverseOf
import com.muthukumar.graqanvas.domain.snap
import com.muthukumar.graqanvas.domain.union
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** What's selected: some cards, or one edge. */
data class Selection(val cards: Set<String> = emptySet(), val edge: String? = null) {
    val isEmpty get() = cards.isEmpty() && edge == null
}

/** The live arrow while dragging from a card's handle. */
data class LinkDrag(val from: String, val point: Offset, val target: String?)

data class Toast(val text: String, val nonce: Long = System.nanoTime())

/** An agent batch that just landed (from the Canvas MCP server), offered with Undo / Show. */
data class AgentNotice(val batch: AgentBatch, val nonce: Long = System.nanoTime())

/** A card or edge that was just deleted, kept briefly so it can animate out. */
data class Ghosts(val cards: List<Card>, val edges: List<Curve>, val nonce: Long = System.nanoTime())

/** A stacked card being dealt out onto the canvas; [screen] is the finger. */
data class TrayDrag(val id: String, val screen: Offset)

/**
 * An arrow that leaves this canvas level: [inner] is on screen, [outer] lives on another level.
 * When [outer] is nested inside a card on this level ([via]), the tether runs to that card's portal
 * badge, so it stays put while the camera moves. Otherwise it runs to the screen edge, where a
 * pill names the far card.
 */
data class Tether(val edge: Edge, val inner: Card, val outer: Card, val outgoing: Boolean, val via: Card? = null)

/** The active graph lens. Pathfinder is stored as "trace" in the camera doc (it is a trace between two cards). */
enum class Lens(val id: String) { None("none"), Trace("trace"), Path("trace"), XRay("xray") }

enum class Haptic { PickUp, Drop, Connect, Reject, Tick, Saved }

enum class TidyMode { Hierarchy, Gravity }

/**
 * The canvas. Firestore is the source of truth for cards and edges ([graph]); everything here
 * that changes them goes through [commit], which writes the ops and records the undo entry.
 * Transient interaction state (camera, selection, drag, editing, trace, review) is Compose state
 * so gestures stay at frame rate without touching Firestore.
 *
 * The canvas shows one level at a time ([activeParentId], null = root); [scene] is that level's
 * placed cards and the connections between them. Mass and the lenses run on the scene.
 */
class CanvasViewModel(private val repo: CanvasRepository) : ViewModel() {

    var graph by mutableStateOf(Graph()); private set
    var loaded by mutableStateOf(false); private set

    var camera by mutableStateOf(Camera()); private set
    var viewport by mutableStateOf(Size.Zero); private set
    var density = 1f; private set

    var selection by mutableStateOf(Selection()); private set
    var editingId by mutableStateOf<String?>(null); private set
    var draft by mutableStateOf(""); private set

    var dragging by mutableStateOf<Set<String>>(emptySet()); private set
    var dragDelta by mutableStateOf(Offset.Zero); private set
    var link by mutableStateOf<LinkDrag?>(null); private set
    var marquee by mutableStateOf<Rect?>(null); private set
    /** While dragging cards: the card whose portal they're hovering over (drop = move inside it). */
    var portalHover by mutableStateOf<String?>(null); private set

    var toast by mutableStateOf<Toast?>(null); private set
    var agentNotice by mutableStateOf<AgentNotice?>(null); private set
    var shake by mutableStateOf<Pair<String, Long>?>(null); private set
    var ghosts by mutableStateOf<Ghosts?>(null); private set
    var freshEdge by mutableStateOf<String?>(null); private set
    val freshCards = mutableStateMapOf<String, Unit>()

    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    /** Live measured card sizes (world units). Fall back to the stored w/h for cards never composed. */
    val sizes = mutableStateMapOf<String, Size>()

    // ---- v2: levels, lenses, capture

    var activeParentId by mutableStateOf<String?>(null); private set

    /** 0 at rest; animates to ±1 and back while diving into / surfacing from a card. */
    val dive = Animatable(0f)

    /** Screen-space drift during a pan, shared out to cards by their mass (parallax). */
    val parallax = Animatable(Offset.Zero, Offset.VectorConverter)

    var lens by mutableStateOf(Lens.None); private set
    var traceFocus by mutableStateOf<String?>(null); private set
    /** Trace depth: 1–3 hops, or null for everything. */
    var traceHops by mutableStateOf<Int?>(Lenses.DEFAULT_HOPS); private set
    var pathEnds by mutableStateOf<Pair<String, String>?>(null); private set

    var dumpOpen by mutableStateOf(false); private set
    var trayOpen by mutableStateOf(false); private set
    var trayDrag by mutableStateOf<TrayDrag?>(null); private set

    /** This level's cards, plus (inside a card) that card as the level's hub; see [Graph.sceneWithHub]. */
    val scene: Graph by derivedStateOf { graph.sceneWithHub(activeParentId) }

    /** Inside a card, that card's id: on this level it is drawn as the hub, not as an ordinary card. */
    val hubId: String? get() = activeParentId
    fun isHub(id: String?): Boolean = id != null && id == activeParentId

    /** The hub's measured size. Kept apart from [sizes]: that entry is the parent card's size on its own level. */
    var hubSize by mutableStateOf<Size?>(null); private set
    fun reportHubSize(size: Size) { hubSize = size }
    val mass: Map<String, Float> by derivedStateOf { Lenses.mass(scene) }
    val trace: Lenses.Trace? by derivedStateOf {
        if (lens != Lens.Trace) null else traceFocus?.takeIf { it in scene.cards }?.let { Lenses.trace(scene, it, traceHops) }
    }
    val path: Lenses.Path? by derivedStateOf {
        if (lens != Lens.Path) null else pathEnds?.takeIf { (a, b) -> a in scene.cards && b in scene.cards }?.let { (a, b) -> Lenses.path(scene, a, b) }
    }
    val xray: Lenses.XRay? by derivedStateOf { if (lens == Lens.XRay) Lenses.xray(scene) else null }
    /** Constellation regions; only computed when read (i.e. when zoomed far out). */
    val regions: List<Lenses.Region> by derivedStateOf { Lenses.regions(scene) }
    val breadcrumb: List<Card> by derivedStateOf { graph.pathTo(activeParentId) }
    val parkedCards: List<Card> by derivedStateOf { graph.parked }
    /** How many cards each card's fold is hiding. */
    val foldCounts: Map<String, Int> by derivedStateOf {
        val level = Graph(graph.cards.filterValues { it.parentId == activeParentId && !it.parked }, graph.edges)
        level.cards.values.filter { it.folded }.associate { it.id to level.branchOf(it.id).size }
    }

    val tethers: List<Tether> by derivedStateOf {
        val g = graph
        // Cards this level is nested inside. A link from a card here up to one of them is just
        // containment ("lumen is in apps"): the breadcrumb already says it, so no tether.
        val ancestors = g.pathTo(activeParentId).mapTo(HashSet()) { it.id }
        g.liveEdges.mapNotNull { e ->
            val a = g.cards.getValue(e.from); val b = g.cards.getValue(e.to)
            if (a.parked || b.parked) return@mapNotNull null
            val aIn = e.from in scene.cards; val bIn = e.to in scene.cards
            val t = when {
                aIn && !bIn && b.parentId != activeParentId -> Tether(e, a, b, outgoing = true)
                bIn && !aIn && a.parentId != activeParentId -> Tether(e, b, a, outgoing = false)
                else -> return@mapNotNull null
            }
            if (t.outer.id in ancestors || t.inner.id == activeParentId) return@mapNotNull null
            // The card on this level that the far end is (at any depth) inside of, if any.
            val via = g.pathTo(t.outer.parentId).firstOrNull { it.parentId == activeParentId }?.takeIf { it.id in scene.cards }
            when (via?.id) {
                null -> t
                t.inner.id -> null // an arrow into the card's own contents: the portal badge already says so
                else -> t.copy(via = via)
            }
        }
    }

    private val _haptics = MutableSharedFlow<Haptic>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val haptics: SharedFlow<Haptic> = _haptics

    private val undo = UndoStack()
    private var newCardBeingEdited: String? = null
    private var cameraJob: Job? = null
    private var saveCameraJob: Job? = null
    private var cameraRestored = false
    private var savedCamera: CanvasRepository.SavedCamera? = null
    /** The camera each level was left at, so surfacing returns you where you were. */
    private val levelCameras = HashMap<String?, Camera>()
    /** Set once a pinch has dived or surfaced, so one gesture can't chain several. */
    private var pinchSwitched = false

    init {
        watchAgentLog()
        viewModelScope.launch {
            savedCamera = repo.loadCamera() // cache first; server only briefly
            repo.graph().collect { g ->
                graph = g
                if (!loaded) { loaded = true; restoreCamera() }
                if (activeParentId != null && activeParentId !in g.cards) activeParentId = null
                // Forget state that points at things deleted remotely.
                val sc = g.sceneWithHub(activeParentId)
                if (selection.cards.any { it !in sc.cards } || (selection.edge != null && selection.edge !in sc.edges)) {
                    selection = Selection(selection.cards.filter { it in sc.cards }.toSet(), selection.edge?.takeIf { it in sc.edges })
                }
                if (editingId != null && editingId !in g.cards) editingId = null
                if (lens == Lens.Trace && traceFocus !in sc.cards) exitLens()
                if (lens == Lens.Path && pathEnds?.let { (a, b) -> a in sc.cards && b in sc.cards } != true) exitLens()
            }
        }
    }

    // ------------------------------------------------------------------ geometry helpers

    fun cardSize(card: Card): Size = (if (isHub(card.id)) hubSize else sizes[card.id]) ?: Size(card.w, card.h)

    /** Where a card's box is right now (unscaled), including an in-progress drag. */
    fun displayRect(card: Card, pos: Offset = Offset(card.x, card.y)): Rect {
        val p = if (card.id in dragging) pos + dragDelta else pos
        return Rect(p, cardSize(card))
    }

    /** Parallax drift for a card of mass [m], in world units. */
    fun parallaxShift(m: Float): Offset = parallax.value * Depth.parallax(m) / (camera.scale * density)

    /** Where a card visually is: its box scaled by mass and shifted by parallax. */
    fun visualRect(card: Card, pos: Offset = Offset(card.x, card.y), m: Float = mass[card.id] ?: 0f): Rect =
        Depth.visualRect(displayRect(card, pos), m, parallaxShift(m))

    private fun cardAt(world: Offset, exclude: String? = null): Card? =
        scene.cards.values.filter { it.id != exclude && visualRect(it).inflate(6f).contains(world) }
            .maxWithOrNull(compareBy({ mass[it.id] ?: 0f }, { it.createdAt }))

    private fun edgeAt(world: Offset): Edge? {
        val tolerance = 14f / camera.scale
        return scene.liveEdges.map { e ->
            e to edgeCurve(visualRect(scene.cards.getValue(e.from)), visualRect(scene.cards.getValue(e.to))).distanceTo(world)
        }.filter { it.second <= tolerance }.minByOrNull { it.second }?.first
    }

    fun toWorld(screen: Offset) = camera.toWorld(screen, density)

    // ------------------------------------------------------------------ viewport & camera

    fun setViewport(size: Size, density: Float) {
        val shrunk = viewport.height > 0 && size.height < viewport.height - 1
        this.density = density
        viewport = size
        if (!cameraRestored && loaded) restoreCamera()
        // The keyboard opened (adjustResize): keep the card being edited above it.
        if (shrunk) editingId?.let { ensureVisible(it) }
    }

    private fun restoreCamera() {
        if (viewport == Size.Zero || cameraRestored) return
        cameraRestored = true
        val s = savedCamera
        activeParentId = s?.activeParentId?.takeIf { it in graph.cards }
        if (s?.activeLens == "xray") lens = Lens.XRay // a trace needs its focus card, so only X-Ray survives a restart
        val sc = scene
        camera = when {
            s != null -> Camera.centeredOn(Offset(s.cx, s.cy), s.scale.coerceIn(Camera.MIN_SCALE, Camera.MAX_SCALE), viewport, density)
            sc.cards.isNotEmpty() -> Camera.fit(sc.bounds()!!, viewport, density, 48f * density)
            else -> Camera.centeredOn(Offset.Zero, 1f, viewport, density)
        }
    }

    fun pan(by: Offset) {
        cameraJob?.cancel()
        camera = camera.panned(by)
        driftParallax(by)
    }

    fun zoom(focus: Offset, factor: Float, pan: Offset) {
        cameraJob?.cancel()
        camera = camera.zoomedAround(focus, factor).panned(pan)
        driftParallax(pan)
        if (pinchSwitched) return
        // Pinch deep into a card → dive into its sub-canvas.
        if (factor > 1f && camera.scale >= DIVE_SCALE) {
            val card = cardAt(toWorld(focus))?.takeIf { !isHub(it.id) }
            if (card != null && visualRect(card).width * camera.scale * density > viewport.width * 0.5f) {
                pinchSwitched = true
                diveInto(card.id)
                return
            }
        }
        // Pinch far out of a sub-canvas → surface.
        if (factor < 1f && activeParentId != null && camera.scale <= SURFACE_SCALE) {
            val b = scene.bounds()
            val small = b == null || b.width * camera.scale * density < viewport.width * 0.45f
            if (small) { pinchSwitched = true; surface() }
        }
    }

    private fun driftParallax(by: Offset) {
        val max = 16f * density
        val next = parallax.value + by * 0.15f
        val len = next.getDistance()
        val clamped = if (len > max) next / len * max else next
        uiScope?.launch { parallax.snapTo(clamped) }
    }

    /** Called when a pan/zoom gesture ends: let the parallax settle, remember where we are (debounced). */
    fun cameraSettled() {
        pinchSwitched = false
        uiScope?.launch { parallax.animateTo(Offset.Zero, spring(dampingRatio = 0.7f, stiffness = 300f)) }
        saveCamera()
    }

    private fun saveCamera() {
        saveCameraJob?.cancel()
        saveCameraJob = viewModelScope.launch {
            delay(800)
            val c = camera.toWorld(Offset(viewport.width / 2, viewport.height / 2), density)
            repo.saveCamera(CanvasRepository.SavedCamera(c.x, c.y, camera.scale, activeParentId, lens.id))
        }
    }

    /**
     * Scope with a frame clock, supplied by the screen. Animatable needs one and viewModelScope
     * doesn't have it; without a screen, camera moves just jump.
     */
    var uiScope: CoroutineScope? = null

    /** 0→1 while a new (or reversed) arrow draws itself from tail to head. */
    val edgeDraw = Animatable(1f)

    private fun drawEdgeIn(id: String) {
        freshEdge = id
        val scope = uiScope ?: return
        scope.launch {
            edgeDraw.snapTo(0f)
            edgeDraw.animateTo(1f, tween(CairnMotion.slowMs, easing = CairnMotion.ease))
        }
    }

    private fun flyTo(target: Camera) {
        cameraJob?.cancel()
        val scope = uiScope ?: run { camera = target; saveCamera(); return }
        val from = camera
        cameraJob = scope.launch {
            val t = Animatable(0f)
            t.animateTo(1f, tween(CairnMotion.flyMs, easing = CairnMotion.ease)) {
                camera = Camera.lerp(from, target, value, viewport, density)
            }
            saveCamera()
        }
    }

    private fun fitCamera(g: Graph): Camera {
        val b = g.cards.values.map { displayRect(it) }.reduceOrNull { a, r -> a.union(r) }
            ?: return Camera.centeredOn(Offset.Zero, 1f, viewport, density)
        return Camera.fit(b, viewport, density, 56f * density)
    }

    fun fitAll() = flyTo(fitCamera(scene))

    // ------------------------------------------------------------------ reader

    /** The reader is open, starting at this card's page ("" = the map's home page). */
    var readerStart by mutableStateOf<String?>(null); private set

    /** Opens the reader on [id]'s page, or on the home page when null. */
    fun openReader(id: String? = null) {
        commitEdit()
        readerStart = id ?: ""
    }

    fun closeReader() { readerStart = null }

    /** Leaves the reader and shows [id] on the canvas. */
    fun showFromReader(id: String) {
        readerStart = null
        focusCard(id)
    }

    /**
     * Saves a card's title and page body from the page editor. A blank body turns a page back into
     * a plain card; a blank title keeps the old one.
     */
    fun savePage(id: String, title: String, body: String) {
        val card = graph.cards[id] ?: return
        val t = title.trimEnd().ifBlank { card.text }
        val b = body.trimEnd().take(Card.MAX_BODY).takeIf { it.isNotBlank() }
        if (t == card.text && b == card.body) return
        commit(if (b != null) "Edit page" else "Edit card", listOf(Op.PutCard(card.copy(text = t, body = b))))
        _haptics.tryEmit(Haptic.Saved)
    }

    /** Flies to a card, switching level (or opening the tray) if it lives elsewhere. */
    fun focusCard(id: String) {
        val card = graph.cards[id] ?: return
        if (card.parked) { trayOpen = true; return }
        // A card folded away: unfold whatever hides it first.
        val level = Graph(graph.cards.filterValues { it.parentId == card.parentId && !it.parked }, graph.edges)
        val hiders = level.cards.values.filter { it.folded && id in level.branchOf(it.id) }
        if (hiders.isNotEmpty()) commit("Unfold", hiders.map { Op.PutCard(it.copy(folded = false)) })
        if (card.parentId != activeParentId) {
            // "Forward" (diving) when the target level is nested under the current one.
            val deeper = card.parentId != null && (activeParentId == null || graph.pathTo(card.parentId).any { it.id == activeParentId })
            switchLevel(card.parentId, forward = deeper) {
                selection = Selection(setOf(id))
                camera = Camera.centeredOn(displayRect(card).center, maxOf(camera.scale, 1f), viewport, density)
            }
            return
        }
        selection = Selection(setOf(id))
        flyTo(Camera.centeredOn(displayRect(card).center, maxOf(camera.scale, 1f), viewport, density))
    }

    private fun ensureVisible(id: String) {
        val card = graph.cards[id] ?: return
        val r = displayRect(card)
        val top = camera.toScreen(r.topLeft, density).y
        val bottom = camera.toScreen(r.bottomLeft, density).y
        val margin = 24f * density
        val dy = when {
            bottom > viewport.height - margin -> viewport.height - margin - bottom
            top < margin * 3 -> margin * 3 - top
            else -> 0f
        }
        if (dy != 0f) flyTo(camera.panned(Offset(0f, dy)))
    }

    // ------------------------------------------------------------------ levels (Z-dive)

    /** Dive down into [id]'s sub-canvas (created on first visit simply by putting cards there). */
    fun diveInto(id: String) {
        val card = scene.cards[id]?.takeIf { !isHub(id) } ?: return
        _haptics.tryEmit(Haptic.Connect)
        switchLevel(card.id, forward = true)
    }

    /** Up one level. */
    fun surface() {
        val parent = activeParentId ?: return
        val up = graph.cards[parent]?.parentId
        switchLevel(up, forward = false) { selection = Selection(setOf(parent)) }
        _haptics.tryEmit(Haptic.Drop)
    }

    /** Jump to a level from the breadcrumb (null = root). */
    fun surfaceTo(parentId: String?) {
        if (parentId == activeParentId) return
        val child = graph.pathTo(activeParentId).let { path -> path.getOrNull(path.indexOfFirst { it.id == parentId } + 1) }
        switchLevel(parentId, forward = false) { child?.let { selection = Selection(setOf(it.id)) } }
        _haptics.tryEmit(Haptic.Drop)
    }

    /**
     * Changes level with a depth transition: the current level swells and fades as you fall into
     * it (or shrinks away as you rise), then the next one settles in from the other side.
     */
    private fun switchLevel(target: String?, forward: Boolean, then: () -> Unit = {}) {
        commitEdit()
        if (lens != Lens.XRay) exitLens()
        selection = Selection()
        cameraJob?.cancel()
        levelCameras[activeParentId] = camera
        val scope = uiScope
        val apply = {
            activeParentId = target
            val sc = scene
            camera = levelCameras[target] ?: if (sc.cards.isEmpty()) Camera.centeredOn(Offset.Zero, 1f, viewport, density) else fitCamera(sc)
            then()
            saveCamera()
        }
        if (scope == null) { apply(); return }
        scope.launch {
            val dir = if (forward) 1f else -1f
            dive.animateTo(dir, tween(CairnMotion.baseMs, easing = CairnMotion.exit))
            apply()
            dive.snapTo(-dir)
            dive.animateTo(0f, tween(CairnMotion.slowMs, easing = CairnMotion.ease))
        }
    }

    /** Follow a tether: go to the far card's level and fly to it. */
    fun followTether(t: Tether) = focusCard(t.outer.id)

    // ------------------------------------------------------------------ commit / undo

    private fun commit(label: String, ops: List<Op>, record: Boolean = true) {
        if (ops.isEmpty()) return
        val inverse = graph.inverseOf(ops)
        val next = graph.applying(ops)
        graph = next // optimistic; the Firestore echo arrives a frame later with the same state
        repo.write(ops)
        if (record) { undo.push(UndoStack.Entry(label, ops, inverse)); syncUndo() }
    }

    private fun syncUndo() { canUndo = undo.canUndo; canRedo = undo.canRedo }

    fun undo() {
        commitEdit()
        val e = undo.popUndo() ?: run { toast = Toast("Nothing to undo"); return }
        commit(e.label, e.inverse, record = false)
        syncUndo()
        toast = Toast("Undid ${e.label.lowercase()}")
        _haptics.tryEmit(Haptic.Tick)
    }

    fun redo() {
        commitEdit()
        val e = undo.popRedo() ?: run { toast = Toast("Nothing to redo"); return }
        commit(e.label, e.forward, record = false)
        syncUndo()
        toast = Toast("Redid ${e.label.lowercase()}")
        _haptics.tryEmit(Haptic.Tick)
    }

    // ------------------------------------------------------------------ taps

    fun tapEmpty(screen: Offset) {
        commitEdit()
        if (dumpOpen) { dumpOpen = false; return }
        if (trayOpen) { trayOpen = false; return }
        val edge = edgeAt(toWorld(screen))
        if (edge != null && edge.id == selection.edge) { cycleKind(); return } // tap the selected edge again → next meaning
        if (edge != null) _haptics.tryEmit(Haptic.Tick)
        selection = if (edge != null) Selection(edge = edge.id) else Selection()
    }

    fun doubleTapEmpty(screen: Offset) {
        commitEdit()
        val world = toWorld(screen)
        val id = UUID.randomUUID().toString()
        val card = Card(id, "", snap(world.x - Card.DEFAULT_W / 2), snap(world.y - Card.DEFAULT_H / 2), createdAt = System.currentTimeMillis(), parentId = activeParentId)
        freshCards[id] = Unit
        commit("Add card", listOf(Op.PutCard(card)))
        newCardBeingEdited = id
        selection = Selection(setOf(id))
        draft = ""
        editingId = id
        _haptics.tryEmit(Haptic.Saved)
    }

    fun tapCard(id: String) {
        if (isHub(id)) { surface(); return } // the hub is the card you're inside: tapping it goes back up
        if (editingId == id) return
        commitEdit()
        // While tracing, tapping another card re-centres the trace on it.
        if (lens == Lens.Trace && traceFocus != id) { traceFocus = id; _haptics.tryEmit(Haptic.Tick) }
        selection = Selection(setOf(id))
    }

    /** Long-press on a card adds it to (or removes it from) the selection. */
    fun toggleCard(id: String) {
        if (isHub(id)) return
        commitEdit()
        val cards = selection.cards
        selection = Selection(if (id in cards) cards - id else cards + id)
        _haptics.tryEmit(Haptic.PickUp)
    }

    fun startEdit(id: String) {
        if (isHub(id)) return
        val card = graph.cards[id] ?: return
        if (editingId == id) return
        // A page is read (and edited) in the reader; the canvas only shows its title.
        if (card.isPage) { selection = Selection(setOf(id)); openReader(id); return }
        commitEdit()
        selection = Selection(setOf(id))
        draft = card.text
        editingId = id
    }

    fun updateDraft(text: String) { draft = text }

    fun commitEdit() {
        val id = editingId ?: return
        editingId = null
        val card = graph.cards[id]
        val text = draft.trimEnd()
        if (card != null) {
            if (id == newCardBeingEdited && text.isBlank()) {
                // An empty new card: quietly take it back out, as if it never existed.
                undo.discardLast("Add card"); syncUndo()
                commit("Add card", listOf(Op.DeleteCard(id)), record = false)
                selection = Selection()
            } else if (text != card.text) {
                val size = sizes[id] ?: Size(card.w, card.h)
                commit("Edit text", listOf(Op.PutCard(card.copy(text = text, w = size.width, h = size.height))))
            }
        }
        newCardBeingEdited = null
    }

    /** A card was measured; persist its size (silently) so off-screen geometry stays right. */
    fun reportSize(id: String, size: Size) {
        sizes[id] = size
        resizeJob?.cancel()
        resizeJob = viewModelScope.launch { delay(600); persistSizes() }
    }

    private var resizeJob: Job? = null

    /** One batch for every card whose measured size drifted from the stored one (font scale, edits). */
    private fun persistSizes() {
        val ops = sizes.mapNotNull { (id, s) ->
            if (id == editingId || id in dragging) return@mapNotNull null
            val card = graph.cards[id] ?: return@mapNotNull null
            if (kotlin.math.abs(card.w - s.width) > 0.5f || kotlin.math.abs(card.h - s.height) > 0.5f) Op.PutCard(card.copy(w = s.width, h = s.height)) else null
        }
        commit("Resize", ops, record = false)
    }

    // ------------------------------------------------------------------ dragging cards

    fun dragStart(id: String) {
        if (editingId != null && editingId != id) commitEdit()
        if (isHub(id)) {
            // The hub moves on its own and is never selected (it has no card actions here).
            dragging = setOf(id); dragDelta = Offset.Zero; portalHover = null
            _haptics.tryEmit(Haptic.PickUp)
            return
        }
        if (id !in selection.cards) selection = Selection(setOf(id))
        dragging = selection.cards.filter { it in scene.cards }.toSet()
        dragDelta = Offset.Zero
        portalHover = null
        _haptics.tryEmit(Haptic.PickUp)
    }

    fun dragBy(worldDelta: Offset) {
        if (dragging.isEmpty()) return
        dragDelta += worldDelta
        // Hovering the dragged card over another card's portal (its top-right corner) → drop inside it.
        val lead = dragging.firstNotNullOfOrNull { scene.cards[it] }?.takeIf { !isHub(it.id) } ?: return
        val r = displayRect(lead)
        val over = scene.cards.values.firstOrNull { it.id !in dragging && !isHub(it.id) && r.contains(portalCenter(it)) }?.id
        if (over != portalHover) { portalHover = over; if (over != null) _haptics.tryEmit(Haptic.Tick) }
    }

    /** World position of a card's portal badge (top-right corner). */
    fun portalCenter(card: Card): Offset { val r = visualRect(card); return Offset(r.right - 4f, r.top + 4f) }

    fun dragEnd() {
        val ids = dragging
        val d = dragDelta
        val into = portalHover
        dragging = emptySet()
        dragDelta = Offset.Zero
        portalHover = null
        if (into != null) { moveInto(ids, into); return }
        val ops = ids.mapNotNull { graph.cards[it] }.map {
            if (isHub(it.id)) {
                // Moving the hub only moves where it sits on this level: the parent card's innerX/innerY.
                val at = scene.cards[it.id] ?: it
                Op.PutCard(it.copy(innerX = snap(at.x + d.x), innerY = snap(at.y + d.y)))
            } else Op.PutCard(it.copy(x = snap(it.x + d.x), y = snap(it.y + d.y)))
        }
        if (d.getDistance() > 0.5f) commit(if (ids.size == 1) "Move" else "Move ${ids.size} cards", ops)
        _haptics.tryEmit(Haptic.Drop)
    }

    /** Moves [ids] into [targetId]'s sub-canvas, beside whatever is already in there. Arrows are kept (they become tethers). */
    private fun moveInto(ids: Set<String>, targetId: String) {
        val moving = ids.mapNotNull { graph.cards[it] }.filter { targetId !in graph.descendantsOf(it.id) }
        if (moving.isEmpty()) return
        val inside = graph.scene(targetId)
        val spots = ForceLayout.freeSpots(
            inside.cards.values.map { Rect(Offset(it.x, it.y), cardSize(it)) },
            moving.map { cardSize(it) },
            inside.bounds()?.let { Offset(it.center.x, it.bottom + 80f) } ?: Offset.Zero,
        )
        val ops = moving.mapIndexed { i, c -> Op.PutCard(c.copy(parentId = targetId, x = spots[i].x, y = spots[i].y)) }
        commit(if (moving.size == 1) "Move inside" else "Move ${moving.size} cards inside", ops)
        selection = Selection()
        toast = Toast("Moved into “${graph.cards[targetId]?.text?.lineSequence()?.firstOrNull()?.take(24).orEmpty()}”")
        _haptics.tryEmit(Haptic.Connect)
    }

    /**
     * Tucks the selected card's connected cards inside it: its downstream branch (what Fold would
     * hide), or, when nothing flows out of it, every card it's directly linked to. Their layout is
     * kept, placed below whatever is already inside. Arrows are kept.
     */
    fun nestConnected() {
        commitEdit()
        val card = selection.cards.singleOrNull()?.let { graph.cards[it] } ?: return
        val level = Graph(graph.cards.filterValues { it.parentId == card.parentId && !it.parked }, graph.edges)
        val ids = level.branchOf(card.id).ifEmpty {
            level.liveEdges.mapNotNullTo(HashSet()) { e ->
                when (card.id) { e.from -> e.to; e.to -> e.from; else -> null }
            }.filterTo(HashSet()) { it in level.cards && it != card.id }
        }
        val moving = ids.mapNotNull { graph.cards[it] }.filter { card.id !in graph.descendantsOf(it.id) }
        if (moving.isEmpty()) { toast = Toast("Nothing connected to nest"); _haptics.tryEmit(Haptic.Reject); return }
        val group = moving.map { Rect(Offset(it.x, it.y), cardSize(it)) }.reduce { a, r -> a.union(r) }
        val inside = graph.scene(card.id).bounds()
        val target = inside?.let { Offset(it.left, it.bottom + 96f) } ?: Offset(-group.width / 2, -group.height / 2)
        val shift = target - group.topLeft
        ghosts = Ghosts(
            cards = moving.mapNotNull { scene.cards[it.id] }.map { val r = visualRect(it); it.copy(x = r.left, y = r.top, w = r.width, h = r.height) },
            edges = emptyList(),
        )
        val ops = moving.map { Op.PutCard(it.copy(parentId = card.id, x = snap(it.x + shift.x), y = snap(it.y + shift.y))) } +
            (if (card.folded) listOf(Op.PutCard(card.copy(folded = false))) else emptyList())
        commit(if (moving.size == 1) "Nest card" else "Nest ${moving.size} cards", ops)
        toast = Toast("Nested ${moving.size} card${if (moving.size == 1) "" else "s"} inside")
        _haptics.tryEmit(Haptic.Connect)
    }

    /** Moves the selected cards up one level, next to the card they were inside. */
    fun liftOut() {
        commitEdit()
        val parent = activeParentId?.let { graph.cards[it] } ?: return
        val moving = selection.cards.mapNotNull { graph.cards[it] }
        if (moving.isEmpty()) return
        val outside = graph.scene(parent.parentId)
        val spots = ForceLayout.freeSpots(
            outside.cards.values.map { Rect(Offset(it.x, it.y), cardSize(it)) },
            moving.map { cardSize(it) },
            Offset(parent.x + parent.w / 2, parent.y + parent.h + 90f),
        )
        commit(if (moving.size == 1) "Lift out" else "Lift ${moving.size} cards out", moving.mapIndexed { i, c ->
            Op.PutCard(c.copy(parentId = parent.parentId, x = spots[i].x, y = spots[i].y))
        })
        selection = Selection()
        toast = Toast(if (moving.size == 1) "Lifted out one level" else "Lifted ${moving.size} cards out")
        _haptics.tryEmit(Haptic.Drop)
    }

    // ------------------------------------------------------------------ connecting

    fun linkStart(from: String, world: Offset) {
        commitEdit()
        link = LinkDrag(from, world, null)
        _haptics.tryEmit(Haptic.PickUp)
    }

    fun linkMove(world: Offset) {
        val l = link ?: return
        val target = cardAt(world, exclude = l.from)?.id
        if (target != l.target && target != null) _haptics.tryEmit(Haptic.Tick)
        link = l.copy(point = world, target = target)
    }

    fun linkEnd() {
        val l = link ?: return
        link = null
        val target = l.target ?: return
        if (graph.hasEdge(l.from, target)) {
            shake = target to System.nanoTime()
            toast = Toast("Already connected")
            _haptics.tryEmit(Haptic.Reject)
            return
        }
        val edge = Edge(UUID.randomUUID().toString(), l.from, target, System.currentTimeMillis())
        commit("Connect", listOf(Op.PutEdge(edge)))
        drawEdgeIn(edge.id)
        selection = Selection(edge = edge.id) // straight to the arrow bar, so its meaning is one tap away
        _haptics.tryEmit(Haptic.Connect)
    }

    // ------------------------------------------------------------------ marquee

    fun marqueeStart(screen: Offset) {
        commitEdit()
        val w = toWorld(screen)
        marquee = Rect(w, w)
        _haptics.tryEmit(Haptic.PickUp)
    }

    fun marqueeMove(screen: Offset) {
        val m = marquee ?: return
        val w = toWorld(screen)
        marquee = Rect(m.topLeft, w) // topLeft is the anchor; may be "inverted", normalised below
        val r = normalised(marquee!!)
        selection = Selection(scene.cards.values.filter { !isHub(it.id) && visualRect(it).overlaps(r) }.map { it.id }.toSet())
    }

    fun marqueeEnd() {
        marquee = null
        if (selection.cards.isNotEmpty()) _haptics.tryEmit(Haptic.Drop)
    }

    private fun normalised(r: Rect) = Rect(minOf(r.left, r.right), minOf(r.top, r.bottom), maxOf(r.left, r.right), maxOf(r.top, r.bottom))

    // ------------------------------------------------------------------ selection actions

    fun clearSelection() { commitEdit(); selection = Selection() }

    fun deleteSelection() {
        commitEdit()
        // Never the hub: it is the card this level lives in, and deleting it would take the whole level.
        val picked = selection.cards.filterTo(HashSet()) { !isHub(it) }
        // Deleting a card deletes everything nested inside it too.
        val ids = picked.flatMap { graph.descendantsOf(it) }.toSet()
        val edges = (graph.edgesOf(ids).map { it.id } + listOfNotNull(selection.edge)).distinct()
        val ops = edges.map { Op.DeleteEdge(it) } + ids.map { Op.DeleteCard(it) }
        if (ops.isEmpty()) return
        ghosts = Ghosts(
            cards = picked.mapNotNull { scene.cards[it] }.map { val r = visualRect(it); it.copy(x = r.left, y = r.top, w = r.width, h = r.height) },
            edges = edges.mapNotNull { scene.edges[it] }
                .map { edgeCurve(visualRect(scene.cards.getValue(it.from)), visualRect(scene.cards.getValue(it.to))) },
        )
        val nested = ids.size - picked.size
        val label = when {
            picked.isEmpty() -> "Delete arrow"
            picked.size == 1 -> "Delete card"
            else -> "Delete ${picked.size} cards"
        }
        commit(label, ops)
        if (nested > 0) toast = Toast("Deleted, with $nested card${if (nested == 1) "" else "s"} inside")
        selection = Selection()
        _haptics.tryEmit(Haptic.Drop)
    }

    fun clearGhosts(nonce: Long) { if (ghosts?.nonce == nonce) ghosts = null }

    fun duplicateSelection() {
        commitEdit()
        val src = selection.cards.mapNotNull { graph.cards[it] }
        if (src.isEmpty()) return
        val now = System.currentTimeMillis()
        val ids = src.associate { it.id to UUID.randomUUID().toString() }
        val cards = src.map { it.copy(id = ids.getValue(it.id), x = it.x + 24f, y = it.y + 24f, createdAt = now) }
        val edges = graph.liveEdges.filter { it.from in ids && it.to in ids }
            .map { it.copy(id = UUID.randomUUID().toString(), from = ids.getValue(it.from), to = ids.getValue(it.to), createdAt = now) }
        cards.forEach { freshCards[it.id] = Unit }
        commit(if (cards.size == 1) "Duplicate" else "Duplicate ${cards.size} cards", cards.map { Op.PutCard(it) } + edges.map { Op.PutEdge(it) })
        selection = Selection(cards.map { it.id }.toSet())
    }

    fun setColor(color: Int) {
        commitEdit()
        val ops = selection.cards.mapNotNull { graph.cards[it] }.filter { it.color != color }.map { Op.PutCard(it.copy(color = color)) }
        commit("Colour", ops)
        if (ops.isNotEmpty()) _haptics.tryEmit(Haptic.Tick)
    }

    fun reverseEdge() {
        val e = selection.edge?.let { graph.edges[it] } ?: return
        if (graph.hasEdge(e.to, e.from)) { toast = Toast("The reverse arrow already exists"); _haptics.tryEmit(Haptic.Reject); return }
        commit("Reverse arrow", listOf(Op.PutEdge(e.copy(from = e.to, to = e.from))))
        drawEdgeIn(e.id)
    }

    /** Flows → supports → conflicts → associates → flows. */
    fun cycleKind() {
        val e = selection.edge?.let { graph.edges[it] } ?: return
        setKind(e.kind.next())
    }

    fun setKind(k: Kind) {
        val e = selection.edge?.let { graph.edges[it] } ?: return
        if (e.kind == k) return
        commit("Mark ${k.label.lowercase()}", listOf(Op.PutEdge(e.copy(kind = k))))
        toast = Toast("${k.symbol}  ${k.label}")
        _haptics.tryEmit(Haptic.Tick)
    }

    /** 1x → 2x → 3x → 1x. */
    fun cycleWeight() {
        val e = selection.edge?.let { graph.edges[it] } ?: return
        commit("Weight", listOf(Op.PutEdge(e.copy(weight = e.weight % 3 + 1))))
        _haptics.tryEmit(Haptic.Tick)
    }

    fun setLabel(raw: String) {
        val e = selection.edge?.let { graph.edges[it] } ?: return
        val label = Edge.cleanLabel(raw)
        if (label == e.label) return
        commit(if (label == null) "Remove label" else "Label", listOf(Op.PutEdge(e.copy(label = label))))
    }

    // ------------------------------------------------------------------ roles, mass, fold

    /** Note → Question → Insight → Action → Note, for every selected card (they follow the first one). */
    fun cycleRole() {
        commitEdit()
        val cards = selection.cards.mapNotNull { graph.cards[it] }
        val next = cards.firstOrNull()?.role?.next() ?: return
        commit("Role", cards.filter { it.role != next }.map { Op.PutCard(it.copy(role = next, done = false)) })
        toast = Toast(listOf(next.glyph, next.label).filter { it.isNotEmpty() }.joinToString("  "))
        _haptics.tryEmit(Haptic.Tick)
    }

    /** Tick (or untick) an Action card. */
    fun toggleDone(id: String) {
        val c = graph.cards[id]?.takeIf { it.role == Role.Action } ?: return
        commit(if (c.done) "Reopen action" else "Complete action", listOf(Op.PutCard(c.copy(done = !c.done))))
        _haptics.tryEmit(if (c.done) Haptic.Tick else Haptic.Saved)
    }

    /** Manual mass: 0 → 1 → 2 → 0. */
    fun cyclePin() {
        commitEdit()
        val cards = selection.cards.mapNotNull { graph.cards[it] }
        val next = ((cards.firstOrNull()?.pinnedMass ?: return) + 1) % (Card.MAX_PIN + 1)
        commit("Pin", cards.map { Op.PutCard(it.copy(pinnedMass = next)) })
        toast = Toast(when (next) { 0 -> "Unpinned"; 1 -> "Pinned: heavier"; else -> "Pinned: heaviest" })
        _haptics.tryEmit(Haptic.Tick)
    }

    /** Fold the selected card's finished branch into it (or unfold it). Nothing is deleted. */
    fun toggleFold() {
        commitEdit()
        val c = selection.cards.singleOrNull()?.let { graph.cards[it] } ?: return
        if (c.folded) {
            commit("Unfold", listOf(Op.PutCard(c.copy(folded = false))))
            toast = Toast("Unfolded")
            _haptics.tryEmit(Haptic.Drop)
            return
        }
        val level = Graph(graph.cards.filterValues { it.parentId == c.parentId && !it.parked }, graph.edges)
        val branch = level.branchOf(c.id)
        if (branch.isEmpty()) { toast = Toast("Nothing downstream to fold"); _haptics.tryEmit(Haptic.Reject); return }
        ghosts = Ghosts(
            cards = branch.mapNotNull { scene.cards[it] }.map { val r = visualRect(it); it.copy(x = r.left, y = r.top, w = r.width, h = r.height) },
            edges = emptyList(),
        )
        commit("Fold", listOf(Op.PutCard(c.copy(folded = true))))
        toast = Toast("Folded ${branch.size} card${if (branch.size == 1) "" else "s"} into it")
        _haptics.tryEmit(Haptic.Connect)
    }

    // ------------------------------------------------------------------ capture dock & stack

    fun openDump(open: Boolean = true) {
        commitEdit()
        dumpOpen = open
        if (open) { trayOpen = false; selection = Selection() }
    }

    fun toggleTray() { trayOpen = !trayOpen; if (trayOpen) dumpOpen = false }

    /** One thought → one card in the stack. The input stays open for the next. */
    fun dump(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val card = Card(UUID.randomUUID().toString(), t.take(20_000), 0f, 0f, createdAt = System.currentTimeMillis(), parentId = activeParentId, parked = true)
        commit("Capture", listOf(Op.PutCard(card)))
        _haptics.tryEmit(Haptic.Saved)
    }

    fun trayDragStart(id: String, screen: Offset) {
        trayDrag = TrayDrag(id, screen)
        _haptics.tryEmit(Haptic.PickUp)
    }

    fun trayDragMove(screen: Offset) { trayDrag = trayDrag?.copy(screen = screen) }

    /** Deal a stacked card where the finger let go (a drop back on the stack itself cancels). */
    fun trayDragEnd(cancel: Boolean) {
        val d = trayDrag ?: return
        trayDrag = null
        if (cancel) return
        val card = graph.cards[d.id]?.takeIf { it.parked } ?: return
        val w = toWorld(d.screen)
        val s = cardSize(card)
        freshCards[card.id] = Unit
        commit("Place card", listOf(Op.PutCard(card.copy(parked = false, parentId = activeParentId, x = snap(w.x - s.width / 2), y = snap(w.y - s.height / 2)))))
        selection = Selection(setOf(card.id))
        if (parkedCards.isEmpty()) trayOpen = false
        _haptics.tryEmit(Haptic.Drop)
    }

    /** Fan every stacked card out into free space around the middle of the screen. */
    fun fanOut() {
        val cards = parkedCards
        if (cards.isEmpty()) return
        val center = toWorld(Offset(viewport.width / 2, viewport.height / 2))
        val spots = ForceLayout.freeSpots(scene.cards.values.map { visualRect(it) }, cards.map { cardSize(it) }, center)
        cards.forEach { freshCards[it.id] = Unit }
        commit(if (cards.size == 1) "Place card" else "Fan out ${cards.size} cards", cards.mapIndexed { i, c ->
            Op.PutCard(c.copy(parked = false, parentId = activeParentId, x = spots[i].x, y = spots[i].y))
        })
        trayOpen = false
        _haptics.tryEmit(Haptic.Drop)
    }

    fun discardParked(id: String) {
        val card = graph.cards[id]?.takeIf { it.parked } ?: return
        commit("Discard thought", listOf(Op.DeleteCard(card.id)))
        if (parkedCards.isEmpty()) trayOpen = false
        _haptics.tryEmit(Haptic.Drop)
    }

    // ------------------------------------------------------------------ lenses

    fun toggleTrace() {
        if (lens == Lens.Trace) { exitLens(); return }
        val id = selection.cards.singleOrNull() ?: return
        traceFocus = id
        lens = Lens.Trace
        _haptics.tryEmit(Haptic.Connect)
        saveCamera()
    }

    fun setHops(hops: Int?) { traceHops = hops; _haptics.tryEmit(Haptic.Tick) }

    /** Pathfinder between the two selected cards. */
    fun findPath() {
        val (a, b) = selection.cards.toList().takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return
        if (Lenses.path(scene, a, b) == null) {
            toast = Toast("These two aren't connected, even indirectly")
            _haptics.tryEmit(Haptic.Reject)
            return
        }
        pathEnds = a to b
        lens = Lens.Path
        _haptics.tryEmit(Haptic.Connect)
        saveCamera()
    }

    fun toggleXRay() {
        if (lens == Lens.XRay) { exitLens(); return }
        lens = Lens.XRay
        val x = Lenses.xray(scene)
        toast = Toast(
            listOf(
                x.foundations.size to "foundation", x.hubs.size to "hub", x.sinks.size to "cul-de-sac", x.islands.size to "island",
            ).filter { it.first > 0 }.joinToString(" · ") { (n, w) -> "$n $w${if (n == 1) "" else "s"}" }.ifEmpty { "Connect a few cards to see their anatomy" },
        )
        _haptics.tryEmit(Haptic.Tick)
        saveCamera()
    }

    fun exitLens() {
        if (lens == Lens.None) return
        lens = Lens.None
        traceFocus = null
        pathEnds = null
        saveCamera()
    }

    /**
     * Markdown outline of what you're looking at: the traced cards, the found path, else the
     * selection, else the whole level. Null when there is nothing to export.
     */
    fun outline(): String? {
        val ids: Set<String>
        val title: String
        fun name(id: String) = scene.cards[id]?.text?.lineSequence()?.firstOrNull()?.trim().orEmpty().take(60)
        val t = trace; val p = path
        when {
            t != null -> { ids = t.all; title = name(t.focus) }
            p != null -> { ids = p.cards.toSet() + p.loopCards; title = "${name(p.cards.first())} → ${name(p.cards.last())}" }
            selection.cards.isNotEmpty() -> { ids = selection.cards; title = breadcrumb.lastOrNull()?.text?.lineSequence()?.first() ?: "Outline" }
            else -> { ids = scene.cards.keys; title = breadcrumb.lastOrNull()?.text?.lineSequence()?.first() ?: "Canvas" }
        }
        return Lenses.outline(scene, ids, title).ifEmpty { null }
    }

    // ------------------------------------------------------------------ whole canvas

    fun tidy(mode: TidyMode = TidyMode.Hierarchy) {
        commitEdit()
        val sc = scene
        val sized = sc.copy(cards = sc.cards.mapValues { (_, c) -> val s = cardSize(c); c.copy(w = s.width, h = s.height) })
        val pos = if (mode == TidyMode.Hierarchy) Layout.tidy(sized) else ForceLayout.gravity(sized)
        val ops = pos.mapNotNull { (id, p) ->
            val at = sc.cards[id] ?: return@mapNotNull null
            val card = graph.cards[id] ?: return@mapNotNull null
            when {
                at.x == p.x && at.y == p.y -> null
                isHub(id) -> Op.PutCard(card.copy(innerX = p.x, innerY = p.y))
                else -> Op.PutCard(card.copy(x = p.x, y = p.y))
            }
        }
        if (ops.isEmpty()) { toast = Toast("Already tidy"); return }
        commit(if (mode == TidyMode.Hierarchy) "Hierarchy tidy" else "Gravity tidy", ops)
        viewModelScope.launch { delay(120); fitAll() }
    }

    fun search(query: String): List<Card> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return graph.cards.values.filter { it.text.contains(q, ignoreCase = true) || it.body?.contains(q, ignoreCase = true) == true }
            .sortedWith(compareBy({ it.parentId != activeParentId }, { !it.text.startsWith(q, ignoreCase = true) }, { it.y }, { it.x })).take(20)
    }

    /** "Root › AI" style location of a card, for search results outside the current level. */
    fun locationOf(card: Card): String? = when {
        card.parked -> "Capture stack"
        card.parentId == activeParentId -> null
        else -> (listOf("Root") + graph.pathTo(card.parentId).map { it.text.lineSequence().first().take(18) }).joinToString(" › ")
    }

    fun importJson(text: String) {
        val imported = try { Export.fromJson(text) } catch (e: IllegalArgumentException) { toast = Toast(e.message ?: "Couldn't import"); return }
        val ops = Export.importOps(graph, imported, { UUID.randomUUID().toString() }, System.currentTimeMillis())
        if (ops.isEmpty()) { toast = Toast("That backup is empty"); return }
        ops.filterIsInstance<Op.PutCard>().forEach { freshCards[it.card.id] = Unit }
        commit("Import", ops)
        toast = Toast("Imported ${imported.cards.size} cards")
        if (activeParentId != null) surfaceTo(null)
        viewModelScope.launch { delay(150); fitAll() }
    }

    // ------------------------------------------------------------------ agent edits (Canvas MCP server)

    /**
     * Announces agent batches as they land. On the first snapshot only a batch from the last two
     * minutes is announced (you probably just asked for it); older ones were already seen.
     */
    private fun watchAgentLog() {
        val seen = HashSet<String>()
        var first = true
        viewModelScope.launch {
            repo.agentLog().collect { batches ->
                val fresh = batches.filter { it.id !in seen }
                seen += fresh.map { it.id }
                val recent = System.currentTimeMillis() - 120_000
                val announce = fresh.filter { !it.undone && (!first || it.createdAt > recent) }.maxByOrNull { it.createdAt }
                first = false
                if (announce != null) {
                    agentNotice = AgentNotice(announce)
                    _haptics.tryEmit(Haptic.Tick)
                }
                // Undone elsewhere (by the agent itself): drop the offer.
                agentNotice?.let { n -> if (batches.any { it.id == n.batch.id && it.undone }) agentNotice = null }
            }
        }
    }

    fun dismissAgentNotice(nonce: Long) { if (agentNotice?.nonce == nonce) agentNotice = null }

    /** Puts back what the agent changed; cards you've touched since are left alone. */
    fun undoAgentBatch() {
        val batch = agentNotice?.batch ?: return
        agentNotice = null
        commitEdit()
        viewModelScope.launch {
            val entries = runCatching { repo.agentEntries(batch.id) }.getOrElse {
                toast = Toast("Couldn't load that change (offline?)"); _haptics.tryEmit(Haptic.Reject); return@launch
            }
            val undo = AgentLog.undoOps(graph, entries)
            commit("Undo ${batch.agentName}", undo.ops, record = false)
            repo.markAgentBatchUndone(batch.id)
            toast = Toast(if (undo.conflicts == 0) "Undid ${batch.agentName}'s change" else "Undid it, except ${undo.conflicts} you've changed since")
            _haptics.tryEmit(Haptic.Drop)
        }
    }

    /** Goes to the level the agent worked on and frames what it touched. */
    fun showAgentBatch() {
        val batch = agentNotice?.batch ?: return
        agentNotice = null
        val level = batch.level?.takeIf { it in graph.cards }
        val frame = {
            val cards = batch.cardIds.mapNotNull { graph.cards[it] }.filter { it.parentId == activeParentId && it.id in scene.cards }
            if (cards.isNotEmpty()) {
                selection = Selection(cards.map { it.id }.toSet())
                flyTo(fitCamera(Graph(cards.associateBy { it.id })))
            } else if (scene.cards.isNotEmpty()) fitAll()
        }
        if (level != activeParentId) {
            val deeper = level != null && (activeParentId == null || graph.pathTo(level).any { it.id == activeParentId })
            switchLevel(level, forward = deeper) { uiScope?.launch { delay(CairnMotion.slowMs.toLong()); frame() } ?: frame() }
        } else frame()
    }

    fun showToast(text: String) { toast = Toast(text) }
    fun dismissToast(nonce: Long) { if (toast?.nonce == nonce) toast = null }

    override fun onCleared() {
        commitEdit()
        super.onCleared()
    }

    companion object {
        /** Pinch past 250% into a card that fills half the screen → dive. */
        const val DIVE_SCALE = 2.5f
        /** Pinch below 30% in a sub-canvas once it has shrunk to a speck → surface. */
        const val SURFACE_SCALE = 0.3f
    }
}
