package com.muthukumar.graqanvas.canvas

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.muthukumar.graqanvas.design.Cairn
import com.muthukumar.graqanvas.design.CairnColors
import com.muthukumar.graqanvas.design.CairnGlyph
import com.muthukumar.graqanvas.design.CairnMotion
import com.muthukumar.graqanvas.design.Icons
import com.muthukumar.graqanvas.design.StoneSpinner
import com.muthukumar.graqanvas.design.cardFill
import com.muthukumar.graqanvas.design.drawTopo
import com.muthukumar.graqanvas.design.rememberHaptics
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Curve
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Page
import com.muthukumar.graqanvas.domain.Role
import com.muthukumar.graqanvas.domain.arrowHead
import com.muthukumar.graqanvas.domain.edgeCurve
import com.muthukumar.graqanvas.domain.edgeCurveToPoint
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.animation.Animatable as colorAnimatable

/** Matches the 20 000-character limit in firestore.rules. */
private const val MAX_TEXT = 20_000

private typealias PosAnim = Animatable<Offset, AnimationVector2D>

/** Animated look of one arrow, so polarity, weight and dimming all cross-fade. */
private class EdgeLook(color: Color, width: Float, alpha: Float) {
    val color = colorAnimatable(color)
    val width = Animatable(width)
    val alpha = Animatable(alpha)
}

private data class EdgeTarget(val color: Color, val width: Float, val alpha: Float)

/**
 * The whole app once signed in: an infinite canvas and nothing else, apart from a ⋯ button, a
 * capture pill, an X-Ray button and a bar that appears while something is selected.
 */
@Composable
fun CanvasScreen(vm: CanvasViewModel, actions: CanvasActions) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val density = LocalDensity.current.density
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.DisposableEffect(vm, scope) {
        vm.uiScope = scope
        onDispose { if (vm.uiScope === scope) vm.uiScope = null }
    }

    LaunchedEffect(vm) {
        vm.haptics.collect {
            when (it) {
                Haptic.PickUp -> haptics.pickUp(); Haptic.Drop -> haptics.drop(); Haptic.Connect -> haptics.connect()
                Haptic.Reject -> haptics.reject(); Haptic.Tick -> haptics.tick(); Haptic.Saved -> haptics.saved()
            }
        }
    }

    // Displayed card positions spring towards their stored ones, so tidy, undo, remote edits and
    // scrubbing through snapshots all glide.
    val positions = remember { HashMap<String, PosAnim>() }
    fun posOf(card: Card): PosAnim = positions.getOrPut(card.id) { Animatable(Offset(card.x, card.y), Offset.VectorConverter) }
    val cards = vm.scene.cards
    LaunchedEffect(cards) {
        positions.keys.retainAll(cards.keys)
        for (card in cards.values) {
            val a = posOf(card)
            val target = Offset(card.x, card.y)
            // Launched in the screen's scope: restarting this effect must not cancel a spring mid-flight.
            if (a.targetValue != target) scope.launch { a.animateTo(target, motion.settle()) }
        }
    }

    // Mass springs too: connecting or pinning a card visibly lifts it.
    val elev = remember { HashMap<String, Animatable<Float, AnimationVector1D>>() }
    fun zOf(id: String): Float = elev[id]?.value ?: vm.mass[id] ?: 0f
    val targetZ = vm.mass
    LaunchedEffect(targetZ) {
        elev.keys.retainAll(targetZ.keys)
        for ((id, z) in targetZ) {
            val a = elev.getOrPut(id) { Animatable(z) }
            if (a.targetValue != z) scope.launch { a.animateTo(z, spring(dampingRatio = 0.7f, stiffness = 260f)) }
        }
    }

    // Edge looks (colour, width, alpha) animate between states.
    val edgeLooks = remember { HashMap<String, EdgeLook>() }
    val edgeTargets = edgeTargets(vm, c)
    LaunchedEffect(edgeTargets) {
        edgeLooks.keys.retainAll(edgeTargets.keys)
        for ((id, t) in edgeTargets) {
            val look = edgeLooks[id]
            if (look == null) { edgeLooks[id] = EdgeLook(t.color, t.width, t.alpha); continue }
            if (look.color.targetValue != t.color) scope.launch { look.color.animateTo(t.color, motion.color()) }
            if (look.width.targetValue != t.width) scope.launch { look.width.animateTo(t.width, motion.settle()) }
            if (look.alpha.targetValue != t.alpha) scope.launch { look.alpha.animateTo(t.alpha, motion.base()) }
        }
    }

    val pulses = rememberInfiniteTransition(label = "pulses")
    val breathe by pulses.animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "breathe")
    val flow by pulses.animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "flow")
    val textMeasurer = rememberTextMeasurer()

    var searchOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    BackHandler(
        enabled = vm.editingId != null || !vm.selection.isEmpty || searchOpen || menuOpen || vm.dumpOpen || vm.trayOpen ||
            vm.lens != Lens.None || vm.activeParentId != null,
    ) {
        when {
            menuOpen -> menuOpen = false
            searchOpen -> searchOpen = false
            vm.dumpOpen -> vm.openDump(false)
            vm.trayOpen -> vm.toggleTray()
            vm.lens != Lens.None -> vm.exitLens()
            vm.editingId != null || !vm.selection.isEmpty -> vm.clearSelection()
            else -> vm.surface()
        }
    }

    val callbacks = remember(vm) {
        object : CanvasGestureCallbacks {
            override fun tap(screen: Offset) { menuOpen = false; vm.tapEmpty(screen) }
            override fun doubleTap(screen: Offset) = vm.doubleTapEmpty(screen)
            override fun pan(by: Offset) = vm.pan(by)
            override fun zoom(focus: Offset, factor: Float, pan: Offset) = vm.zoom(focus, factor, pan)
            override fun settled() = vm.cameraSettled()
            override fun marqueeStart(screen: Offset) = vm.marqueeStart(screen)
            override fun marqueeMove(screen: Offset) = vm.marqueeMove(screen)
            override fun marqueeEnd() = vm.marqueeEnd()
            override fun undo() = vm.undo()
            override fun redo() = vm.redo()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .onSizeChanged { vm.setViewport(Size(it.width.toFloat(), it.height.toFloat()), density) }
            .pointerInput(vm) { canvasGestures(callbacks) }
            .semantics { contentDescription = "Canvas. Double-tap to add a card." },
    ) {
        // ---- topography (screen space, drawn from world coordinates): the fixed ground under every level
        Canvas(Modifier.fillMaxSize()) {
            val cam = vm.camera
            val visible = cam.visibleWorld(size, density)
            drawTopo(c.topo, visible, cam.scale, density) { x, y -> cam.toScreen(Offset(x, y), density) }
        }

        // ---- constellation view: zoomed far out, clusters become labelled topographic regions
        val far = Depth.constellation(vm.camera.scale)
        if (far > 0f) ConstellationLayer(vm, c, ::posOf, far, density)

        // ---- the world: edges behind, cards on top, all under one pan/zoom transform.
        // The outer layer is the Z-dive: falling into a card swells and fades this level away.
        val cam = vm.camera
        val visible = cam.visibleWorld(vm.viewport, density).inflate(240f)
        val d = vm.dive.value
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = if (d >= 0) 1f + 0.6f * d else 1f + 0.35f * d
                    scaleX = s; scaleY = s
                    alpha = 1f - abs(d)
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = cam.offset.x; translationY = cam.offset.y
                        scaleX = cam.scale; scaleY = cam.scale
                    }
                    .drawBehind { drawEdges(vm, c, ::posOf, ::zOf, edgeLooks, flow, breathe, textMeasurer, density) },
            ) {
                vm.ghosts?.let { g -> GhostLayer(g, c, density) { vm.clearGhosts(g.nonce) } }
                for (card in cards.values) {
                    val pos = posOf(card).value
                    val rect = vm.displayRect(card, pos)
                    if (!rect.overlaps(visible) && card.id != vm.editingId && card.id !in vm.dragging) continue
                    androidx.compose.runtime.key(card.id) {
                        if (vm.isHub(card.id)) {
                            HubNode(vm, card, rect.topLeft, zOf(card.id), far, density, onDragEnd = {
                                scope.launch { posOf(card).snapTo(posOf(card).value + vm.dragDelta); vm.dragEnd() }
                            })
                        } else CardNode(vm, card, rect.topLeft, zOf(card.id), far, density, onDragEnd = {
                            // Freeze each moved card where it was dropped, then let it spring to its snapped spot.
                            scope.launch {
                                vm.dragging.forEach { id -> vm.graph.cards[id]?.let { posOf(it).snapTo(posOf(it).value + vm.dragDelta) } }
                                vm.dragEnd()
                            }
                        })
                    }
                }
                val single = vm.selection.cards.singleOrNull()?.let { cards[it] }
                if (single != null && vm.editingId == null && vm.dragging.isEmpty() && vm.lens == Lens.None && far < 0.5f) {
                    androidx.compose.runtime.key("handle") { ConnectHandle(vm, single, vm.visualRect(single, posOf(single).value, zOf(single.id)), density) }
                }
            }
        }

        // ---- tethers to cards on other levels (screen space, so they can reach the screen edge)
        TetherLayer(vm, c, ::posOf, ::zOf, flow, density)

        // ---- selection box (screen space, above cards)
        vm.marquee?.let { m ->
            Canvas(Modifier.fillMaxSize()) {
                val a = cam.toScreen(m.topLeft, density)
                val b = cam.toScreen(Offset(m.right, m.bottom), density)
                val r = Rect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
                drawRoundRect(c.lichenDim, r.topLeft, r.size, CornerRadius(6.dp.toPx()))
                drawRoundRect(c.lichen.copy(alpha = 0.6f), r.topLeft, r.size, CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
        }

        // ---- first-run hint and loading
        AnimatedVisibility(
            visible = vm.loaded && cards.keys.none { !vm.isHub(it) } && vm.dive.value == 0f,
            modifier = Modifier.align(Alignment.Center),
            enter = fadeIn(tween(420, delayMillis = 200)) + scaleIn(motion.settle(), initialScale = 0.96f),
            exit = fadeOut(motion.exit()),
        ) { EmptyHint(vm.breadcrumb.lastOrNull()) }
        AnimatedVisibility(!vm.loaded, Modifier.align(Alignment.Center), enter = fadeIn(tween(200, delayMillis = 300)), exit = fadeOut(motion.exit())) {
            StoneSpinner()
        }

        Chrome(
            vm = vm,
            actions = actions,
            menuOpen = menuOpen,
            onMenu = { menuOpen = it },
            searchOpen = searchOpen,
            onSearch = { searchOpen = it },
        )

        // ---- read mode, over everything
        AnimatedVisibility(
            visible = vm.readerStart != null,
            enter = fadeIn(motion.base()) + slideInVertically(motion.settle()) { it / 10 },
            exit = fadeOut(motion.exit()) + slideOutVertically(motion.exit()) { it / 12 },
        ) {
            var last by remember { mutableStateOf("") }
            vm.readerStart?.let { last = it }
            Reader(vm, last)
        }
    }
}

// ------------------------------------------------------------------ cards

/** Emphasis of a card under a lens: how visible it is and which ring and label it gets. */
private data class Emphasis(val alpha: Float, val ring: Color?, val label: String?)

@Composable
private fun emphasisOf(vm: CanvasViewModel, card: Card, c: CairnColors): Emphasis {
    vm.trace?.let { t ->
        return when (card.id) {
            t.focus -> Emphasis(1f, c.lichen, "FOCUS")
            in t.upstream -> Emphasis(1f, c.amber, "LED HERE · ${t.upstream.getValue(card.id)}")
            in t.downstream -> Emphasis(1f, c.sky, "UNLOCKS · ${t.downstream.getValue(card.id)}")
            in t.associated -> Emphasis(1f, c.ink3, "RELATED")
            else -> Emphasis(0.15f, null, null)
        }
    }
    vm.path?.let { p ->
        val i = p.cards.indexOf(card.id)
        return when {
            i == 0 -> Emphasis(1f, c.lichen, "START")
            i == p.cards.lastIndex -> Emphasis(1f, c.lichen, "END")
            i > 0 -> Emphasis(1f, c.sky, "STEP $i")
            card.id in p.loopCards -> Emphasis(1f, c.amber, "LOOP")
            else -> Emphasis(0.15f, null, null)
        }
    }
    vm.xray?.let { x ->
        return when (card.id) {
            in x.hubs -> Emphasis(1f, c.sky, "HUB")
            in x.foundations -> Emphasis(1f, c.lichen, "FOUNDATION")
            in x.islands -> Emphasis(1f, c.ink3, "ISLAND")
            in x.sinks -> Emphasis(1f, c.amber, "CUL-DE-SAC")
            else -> Emphasis(0.45f, null, null)
        }
    }
    return Emphasis(1f, null, null)
}

@Composable
private fun CardNode(vm: CanvasViewModel, card: Card, topLeft: Offset, z: Float, far: Float, density: Float, onDragEnd: () -> Unit) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val selected = card.id in vm.selection.cards
    val editing = vm.editingId == card.id
    val lifted = card.id in vm.dragging
    val linkTarget = vm.link?.target == card.id
    val portalTarget = vm.portalHover == card.id
    val emphasis = emphasisOf(vm, card, c)
    val childCount = remember(vm.graph, card.id) { vm.graph.cards.values.count { it.parentId == card.id } }
    val foldedCount = vm.foldCounts[card.id] ?: 0
    val showPortal = childCount > 0 || (selected && !editing) || (vm.dragging.isNotEmpty() && !lifted)

    // Appear: new cards drop in and settle, like a stone placed on the pile.
    val appear = remember { Animatable(if (card.id in vm.freshCards) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (appear.value < 1f) { appear.animateTo(1f, motion.settle()); vm.freshCards.remove(card.id) }
    }
    val shakeX = remember { Animatable(0f) }
    LaunchedEffect(vm.shake) {
        val s = vm.shake
        if (s?.first == card.id) shakeX.animateTo(0f, keyframes { durationMillis = 320; -9f at 50; 8f at 110; -5f at 170; 3f at 230; 0f at 320 })
    }

    val (fill, edgeColor) = c.cardFill(card.color)
    val bg by animateColorAsState(
        when { linkTarget || portalTarget -> c.lichenDim.compositeOn(fill); else -> fill }, motion.color(), label = "cardBg",
    )
    val border by animateColorAsState(
        when { linkTarget || selected || editing || portalTarget -> c.lichen; emphasis.ring != null -> emphasis.ring; lifted -> c.ink4; else -> edgeColor },
        motion.quick(), label = "cardBorder",
    )
    val borderWidth by animateDpAsState(
        if (selected || linkTarget || editing || emphasis.ring != null || portalTarget) 1.5.dp else 1.dp, motion.quick(), label = "cardBorderW",
    )
    val lift by animateFloatAsState(if (lifted) 1f else 0f, motion.settle(), label = "lift")
    val fade by animateFloatAsState(emphasis.alpha, motion.base(), label = "emphasis")
    val shape = RoundedCornerShape(12.dp)
    val shift = vm.parallaxShift(z)

    Box(
        Modifier
            .offset { IntOffset(((topLeft.x + shift.x) * density).roundToInt(), ((topLeft.y + shift.y) * density).roundToInt()) }
            .zIndex(if (lifted) 20f else if (selected) 10f + z else z)
            .graphicsLayer {
                val a = appear.value
                alpha = a.coerceIn(0f, 1f) * fade
                translationY = (1 - a) * -10.dp.toPx()
                translationX = shakeX.value * density
                val s = (0.94f + 0.06f * a) * (1f + 0.03f * lift) * Depth.scale(z)
                scaleX = s; scaleY = s
            },
    ) {
        // The label above a highlighted card (ROOT DRIVER, FALLOUT, …). Purely visual, so it may overhang.
        emphasis.label?.let { label ->
            Text(
                label, style = Cairn.type.eyebrow.copy(fontSize = 9.sp), color = emphasis.ring ?: c.ink3,
                modifier = Modifier.offset(y = (-16).dp).padding(start = 4.dp),
            )
        }
        Box(
            Modifier
                .drawBehind { if (foldedCount > 0) drawFoldStack(c) }
                .shadow((Depth.shadowDp(z) + 14f * lift).dp, shape, ambientColor = c.shadow, spotColor = c.shadow)
                .background(bg, shape)
                .border(borderWidth, border, shape)
                .widthIn(min = 120.dp, max = 280.dp)
                .onSizeChanged { vm.reportSize(card.id, Size(it.width / density, it.height / density)) }
                .pointerInput(card.id, editing) {
                    if (editing) return@pointerInput
                    cardGestures(
                        onTap = { vm.tapCard(card.id) },
                        onDoubleTap = { vm.startEdit(card.id) },
                        onLongPress = { vm.toggleCard(card.id) },
                        onDragStart = { vm.dragStart(card.id) },
                        onDrag = { vm.dragBy(it / density) },
                        onDragEnd = onDragEnd,
                    )
                }
                .padding(start = if (card.role != Role.Note) 30.dp else 14.dp, end = if (showPortal) 30.dp else 14.dp, top = 11.dp, bottom = 11.dp),
        ) {
            if (editing) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                BasicTextField(
                    value = vm.draft,
                    onValueChange = { vm.updateDraft(it.take(MAX_TEXT)) },
                    textStyle = Cairn.type.body.copy(color = c.ink),
                    cursorBrush = SolidColor(c.lichen),
                    modifier = Modifier.width(IntrinsicSize.Max).widthIn(min = 92.dp).focusRequester(focus),
                    decorationBox = { inner ->
                        Box {
                            if (vm.draft.isEmpty()) Text("Write something…", style = Cairn.type.body, color = c.ink4)
                            inner()
                        }
                    },
                )
            } else if (card.isPage) {
                // A page: its title, and what the page holds. The body is read in the reader.
                val summary = remember(card.body) { Page.summary(card.body.orEmpty()) }
                Column {
                    Text(card.text.ifEmpty { "Untitled page" }, style = Cairn.type.bodyStrong, color = c.ink.copy(alpha = 1f - far))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                        Icon(Icons.Page, null, Modifier.size(13.dp), tint = c.ink3.copy(alpha = c.ink3.alpha * (1f - far)))
                        Spacer(Modifier.width(5.dp))
                        Text(summary, style = Cairn.type.small, color = c.ink3.copy(alpha = c.ink3.alpha * (1f - far)))
                    }
                }
            } else {
                // Semantic zoom: far out, the words give way to the shape of the map.
                Text(
                    card.text.ifEmpty { "Empty" },
                    style = Cairn.type.body.copy(textDecoration = if (card.role == Role.Action && card.done) TextDecoration.LineThrough else null),
                    color = (when { card.text.isEmpty() -> c.ink4; card.role == Role.Action && card.done -> c.ink3; else -> c.ink }).let { it.copy(alpha = it.alpha * (1f - far)) },
                )
            }
        }
        // Role glyph, top-left: ? question, ✦ insight, ☐/☑ action (tap to tick).
        AnimatedVisibility(
            visible = card.role != Role.Note && !editing,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 6.dp, top = 9.dp),
            enter = fadeIn(motion.quick()) + scaleIn(motion.settle(), initialScale = 0.5f),
            exit = fadeOut(motion.exit()) + scaleOut(motion.exit(), targetScale = 0.5f),
        ) { RoleGlyph(card) { vm.toggleDone(card.id) } }
        // Fold badge: how much thinking is tucked inside.
        if (foldedCount > 0) Text(
            "+$foldedCount", style = Cairn.type.eyebrow.copy(fontSize = 9.sp), color = c.onLichen,
            modifier = Modifier.align(Alignment.BottomEnd).offset(4.dp, 6.dp).background(c.ink3, CircleShape).padding(horizontal = 5.dp, vertical = 1.dp),
        )
        // Portal badge: tap to dive into this card's own canvas; drop cards on it to move them inside.
        AnimatedVisibility(
            visible = showPortal,
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            enter = fadeIn(motion.quick()) + scaleIn(motion.settle(), initialScale = 0.6f),
            exit = fadeOut(motion.exit()) + scaleOut(motion.exit(), targetScale = 0.6f),
        ) { PortalBadge(childCount, active = portalTarget, onTap = { vm.diveInto(card.id) }) }
    }
}

/**
 * The card you're inside, shown on its own level as the hub the cards here hang off. Outlined
 * rather than filled, with a ↑, so it never reads as one of this level's cards. Tap (or double-tap)
 * goes back up; drag moves it (remembered per level); drop a link on it to connect to it.
 */
@Composable
private fun HubNode(vm: CanvasViewModel, card: Card, topLeft: Offset, z: Float, far: Float, density: Float, onDragEnd: () -> Unit) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val lifted = card.id in vm.dragging
    val linkTarget = vm.link?.target == card.id
    val emphasis = emphasisOf(vm, card, c)
    // Arriving on the level, the card you dove into settles into its hub spot.
    val appear = remember(card.id) { Animatable(0f) }
    LaunchedEffect(card.id) { appear.animateTo(1f, motion.settle()) }
    val bg by animateColorAsState(if (linkTarget) c.lichenDim else c.bg.copy(alpha = 0.7f), motion.color(), label = "hubBg")
    val border by animateColorAsState(if (linkTarget || lifted) c.lichen else c.ink3, motion.quick(), label = "hubBorder")
    val lift by animateFloatAsState(if (lifted) 1f else 0f, motion.settle(), label = "hubLift")
    val fade by animateFloatAsState(emphasis.alpha, motion.base(), label = "hubEmphasis")
    val shape = RoundedCornerShape(12.dp)
    val shift = vm.parallaxShift(z)
    Box(
        Modifier
            .offset { IntOffset(((topLeft.x + shift.x) * density).roundToInt(), ((topLeft.y + shift.y) * density).roundToInt()) }
            .zIndex(if (lifted) 20f else z)
            .graphicsLayer {
                val a = appear.value
                alpha = a.coerceIn(0f, 1f) * fade
                val s = (1.25f - 0.25f * a) * (1f + 0.03f * lift) * Depth.scale(z)
                scaleX = s; scaleY = s
            }
            .background(bg, shape)
            .drawBehind {
                val w = 1.5.dp.toPx()
                drawRoundRect(
                    border, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
                )
            }
            .widthIn(min = 120.dp, max = 280.dp)
            .onSizeChanged { vm.reportHubSize(Size(it.width / density, it.height / density)) }
            .pointerInput(card.id) {
                cardGestures(
                    onTap = { vm.tapCard(card.id) },
                    onDoubleTap = { vm.tapCard(card.id) },
                    onLongPress = {},
                    onDragStart = { vm.dragStart(card.id) },
                    onDrag = { vm.dragBy(it / density) },
                    onDragEnd = onDragEnd,
                )
            }
            .semantics { contentDescription = "Inside ${card.text.lineSequence().firstOrNull().orEmpty()}. Tap to go back up." }
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("↑", style = Cairn.type.body, color = c.lichen.copy(alpha = 1f - far))
            Spacer(Modifier.width(8.dp))
            Text(
                card.text.lineSequence().firstOrNull().orEmpty().ifEmpty { "Empty" },
                style = Cairn.type.body, color = c.ink2.copy(alpha = 1f - far), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PortalBadge(count: Int, active: Boolean, onTap: () -> Unit) {
    val c = Cairn.colors
    val scale by animateFloatAsState(if (active) 1.35f else 1f, Cairn.motion.settle(), label = "portalScale")
    val tint by animateColorAsState(if (active || count > 0) c.lichen else c.ink4, Cairn.motion.quick(), label = "portalTint")
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(22.dp)
            .background(if (active) c.lichenDim else Color.Transparent, CircleShape)
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
            .semantics { contentDescription = "Go inside" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Portal, null, Modifier.size(14.dp), tint = tint)
        if (count > 0) Text(
            "$count", style = Cairn.type.eyebrow.copy(fontSize = 8.sp), color = c.onLichen,
            modifier = Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).background(c.lichen, CircleShape).padding(horizontal = 3.dp),
        )
    }
}

/** A folded card shows the edges of the cards tucked behind it, like a small stack. */
private fun DrawScope.drawFoldStack(c: CairnColors) {
    val r = CornerRadius(12.dp.toPx())
    for (i in 2 downTo 1) {
        val d = (4 * i).dp.toPx()
        drawRoundRect(c.surface3, Offset(d, d), size, r)
        drawRoundRect(c.line2, Offset(d, d), size, r, style = Stroke(1.dp.toPx()))
    }
}

@Composable
private fun RoleGlyph(card: Card, onToggle: () -> Unit) {
    val c = Cairn.colors
    val (glyph, tint) = when (card.role) {
        Role.Question -> "?" to c.sky
        Role.Insight -> "✦" to c.amber
        Role.Action -> (if (card.done) "☑" else "☐") to (if (card.done) c.lichen else c.ink2)
        Role.Note -> "" to c.ink3
    }
    val pop by animateFloatAsState(if (card.done) 1f else 0f, Cairn.motion.settle(), label = "donePop")
    Box(
        Modifier
            .size(20.dp)
            .graphicsLayer { val s = 1f + 0.15f * pop * (1f - pop) * 4f; scaleX = s; scaleY = s }
            .then(if (card.role == Role.Action) Modifier.pointerInput(card.id) { detectTapGestures { onToggle() } } else Modifier)
            .semantics { contentDescription = card.role.label + if (card.role == Role.Action) (if (card.done) ", done" else ", to do") else "" },
        contentAlignment = Alignment.Center,
    ) { Text(glyph, style = Cairn.type.bodyStrong.copy(fontSize = 14.sp), color = tint) }
}

/** The lichen dot on a selected card's right edge. Drag it onto another card to connect. */
@Composable
private fun ConnectHandle(vm: CanvasViewModel, card: Card, rect: Rect, density: Float) {
    val c = Cairn.colors
    val appear = remember { Animatable(0f) }
    val settle = Cairn.motion.settle<Float>()
    LaunchedEffect(Unit) { appear.animateTo(1f, settle) }
    val touch = 44.dp
    val active = vm.link != null
    val center = Offset(rect.right + 14f, rect.center.y)
    val liveCenter by androidx.compose.runtime.rememberUpdatedState(center)
    Box(
        Modifier
            .offset { IntOffset(((center.x - touch.value / 2) * density).roundToInt(), ((center.y - touch.value / 2) * density).roundToInt()) }
            .size(touch)
            .zIndex(30f)
            .pointerInput(card.id) {
                handleGestures(
                    onStart = { vm.linkStart(card.id, liveCenter + it / density) },
                    onMove = { vm.linkMove(liveCenter + it / density) },
                    onEnd = { vm.linkEnd() },
                )
            }
            .semantics { contentDescription = "Drag to connect" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(touch)) {
            val a = appear.value
            val r = (if (active) 7.dp else 6.dp).toPx() * a
            drawCircle(c.lichenDim, r + 5.dp.toPx() * a)
            drawCircle(c.lichen, r)
            drawCircle(c.bg, r * 0.36f)
        }
    }
}

@Composable
private fun GhostLayer(g: Ghosts, c: CairnColors, density: Float, done: () -> Unit) {
    val p = remember(g.nonce) { Animatable(0f) }
    val exit = Cairn.motion.exit<Float>()
    LaunchedEffect(g.nonce) { p.animateTo(1f, exit); done() }
    for (card in g.cards) {
        val (fill, edge) = c.cardFill(card.color)
        Box(
            Modifier
                .offset { IntOffset((card.x * density).roundToInt(), (card.y * density).roundToInt()) }
                .graphicsLayer { alpha = 1f - p.value; val s = 1f - 0.08f * p.value; scaleX = s; scaleY = s }
                .size(card.w.dp, card.h.dp)
                .background(fill, RoundedCornerShape(12.dp))
                .border(1.dp, edge, RoundedCornerShape(12.dp)),
        )
    }
    if (g.edges.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
        for (curve in g.edges) drawCurve(curve, c.ink3.copy(alpha = 0.7f * (1f - p.value)), 1.5f * density, density)
    }
}

// ------------------------------------------------------------------ edges

/** What each connection should look like right now. */
@Composable
private fun edgeTargets(vm: CanvasViewModel, c: CairnColors): Map<String, EdgeTarget> {
    val trace = vm.trace
    val path = vm.path
    val xray = vm.xray
    return vm.scene.liveEdges.associate { e ->
        val selected = vm.selection.edge == e.id
        val touched = e.from in vm.selection.cards || e.to in vm.selection.cards
        val color = when (e.kind) {
            Kind.Supports -> c.lichen
            Kind.Conflicts -> c.amber
            Kind.Associates -> c.ink3
            Kind.Flows -> when { selected -> c.lichen; touched -> c.ink2; else -> c.ink3 }
        }
        val width = (0.8f + 0.55f * (e.weight - 1)) * (if (selected) 1.35f else 1f)
        val alpha = when {
            trace != null -> if (e.id in trace.edges) 1f else 0.12f
            path != null -> if (e.id in path.edges || e.id in path.loopEdges) 1f else 0.12f
            xray != null -> 0.55f
            e.kind == Kind.Flows && !selected && !touched -> 0.85f
            else -> 1f
        }
        e.id to EdgeTarget(color, width, alpha)
    }
}

private fun DrawScope.drawEdges(
    vm: CanvasViewModel,
    c: CairnColors,
    posOf: (Card) -> Animatable<Offset, AnimationVector2D>,
    zOf: (String) -> Float,
    looks: Map<String, EdgeLook>,
    flow: Float,
    breathe: Float,
    measurer: TextMeasurer,
    density: Float,
) {
    val cards = vm.scene.cards
    val scale = vm.camera.scale
    val stroke = (1.5f / scale).coerceIn(1f, 6f) * density
    fun rectOf(card: Card) = vm.visualRect(card, posOf(card).value, zOf(card.id))
    val path = vm.path
    for (e in vm.scene.liveEdges) {
        val a = cards.getValue(e.from); val b = cards.getValue(e.to)
        val look = looks[e.id]
        val alpha = look?.alpha?.value ?: 1f
        val width = stroke * (look?.width?.value ?: 1f)
        val curve = edgeCurve(rectOf(a), rectOf(b))
        val progress = if (vm.freshEdge == e.id) vm.edgeDraw.value else 1f
        val onPath = path != null && e.id in path.edges
        val inLoop = path != null && e.id in path.loopEdges
        val base = when { inLoop -> c.amber; onPath -> c.sky; else -> look?.color?.value ?: c.ink3 }
        val color = base.copy(alpha = base.alpha * alpha * (if (inLoop) 0.55f + 0.45f * breathe else 1f))
        val headScale = 1f + 0.25f * (e.weight - 1)

        if (vm.selection.edge == e.id || onPath) drawCurvePath(curve, color.copy(alpha = 0.2f * color.alpha), width * 4f, density, progress)
        when (e.kind) {
            // flows: solid line, arrowhead. On a found path it streams towards the end.
            Kind.Flows -> drawCurve(curve, color, width, density, progress, headScale = headScale,
                effect = if (onPath) PathEffect.dashPathEffect(floatArrayOf(10f * density, 6f * density), -flow * 16f * density) else null)
            // supports: lichen line ending in an open circle (⊸).
            Kind.Supports -> {
                drawCurvePath(curve, color, width, density, progress, trimEnd = 7f * headScale)
                if (progress > 0.85f) {
                    val d = curve.endDirection()
                    drawCircle(color, 4.5f * headScale * density, (curve.end - d * (4.5f * headScale)) * density, style = Stroke(width.coerceAtLeast(1.2f * density)))
                }
            }
            // conflicts: amber dashes ending in a bar (⊣).
            Kind.Conflicts -> {
                drawCurvePath(curve, color, width, density, progress, trimEnd = 3f, effect = PathEffect.dashPathEffect(floatArrayOf(7f * density, 5f * density)))
                if (progress > 0.85f) drawBlunt(curve, color, width, e.weight, density)
            }
            // associates: dotted, no head (a mutual link).
            Kind.Associates -> drawCurvePath(curve, color, width, density, progress, effect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 5f * density)))
        }
        e.label?.let { drawTag(it, curve.point(0.5f), color, c, measurer, density, alpha) }
    }
    vm.link?.let { l ->
        val from = cards[l.from] ?: return@let
        val curve = l.target?.let { cards[it] }?.let { edgeCurve(rectOf(from), rectOf(it)) } ?: edgeCurveToPoint(rectOf(from), l.point)
        drawCurve(curve, c.lichen, stroke * 1.2f, density)
        if (l.target == null) drawCircle(c.lichen, 5f * density, l.point * density)
    }
}

/** The micro-label: a small pill riding the middle of its connection. */
private fun DrawScope.drawTag(tag: String, at: Offset, color: Color, c: CairnColors, measurer: TextMeasurer, density: Float, alpha: Float) {
    val layout = measurer.measure(tag, TextStyle(fontSize = 10.sp, color = c.ink2.copy(alpha = alpha), letterSpacing = 0.03.sp))
    val padX = 6f * density; val padY = 2.5f * density
    val w = layout.size.width + 2 * padX; val h = layout.size.height + 2 * padY
    val tl = at * density - Offset(w / 2, h / 2)
    drawRoundRect(c.surface2.copy(alpha = alpha), tl, Size(w, h), CornerRadius(h / 2))
    drawRoundRect(color.copy(alpha = color.alpha * 0.8f), tl, Size(w, h), CornerRadius(h / 2), style = Stroke(1f * density))
    drawText(layout, topLeft = tl + Offset(padX, padY))
}

/** A flat bar across the end of a `conflicts` connection: "this blocks that". */
private fun DrawScope.drawBlunt(curve: Curve, color: Color, width: Float, weight: Int, density: Float) {
    val d = curve.endDirection()
    val n = Offset(-d.y, d.x)
    val half = (5f + 1.2f * weight) * density
    val end = curve.end * density - d * (2f * density)
    drawLine(color, end + n * half, end - n * half, strokeWidth = width * 1.3f + 1f * density, cap = StrokeCap.Round)
}

private fun curvePath(curve: Curve, density: Float) = Path().apply {
    moveTo(curve.start.x * density, curve.start.y * density)
    cubicTo(curve.c1.x * density, curve.c1.y * density, curve.c2.x * density, curve.c2.y * density, curve.end.x * density, curve.end.y * density)
}

/** Draws just the curve, drawn up to [progress] and stopping [trimEnd] world units short of its end. */
private fun DrawScope.drawCurvePath(curve: Curve, color: Color, strokePx: Float, density: Float, progress: Float = 1f, trimEnd: Float = 0f, effect: PathEffect? = null) {
    val path = curvePath(curve, density)
    val drawn = if (progress >= 1f && trimEnd == 0f) path else Path().also { out ->
        val m = PathMeasure(); m.setPath(path, false)
        m.getSegment(0f, ((m.length - trimEnd * density) * progress).coerceAtLeast(0f), out, true)
    }
    drawPath(drawn, color, style = Stroke(strokePx, cap = StrokeCap.Round, pathEffect = effect))
}

/** Draws a curve (world units) with its arrowhead. [progress] < 1 draws only the first part. */
private fun DrawScope.drawCurve(curve: Curve, color: Color, strokePx: Float, density: Float, progress: Float = 1f, headScale: Float = 1f, effect: PathEffect? = null) {
    drawCurvePath(curve, color, strokePx, density, progress, effect = effect)
    if (progress > 0.85f) {
        val head = arrowHead(curve, length = 9f * headScale, halfWidth = 4.5f * headScale).map { it * density }
        val alpha = ((progress - 0.85f) / 0.15f).coerceIn(0f, 1f)
        drawPath(Path().apply { moveTo(head[0].x, head[0].y); lineTo(head[1].x, head[1].y); lineTo(head[2].x, head[2].y); close() }, color.copy(alpha = color.alpha * alpha))
    }
}

private fun Color.compositeOn(under: Color): Color {
    val a = alpha
    return Color(red * a + under.red * (1 - a), green * a + under.green * (1 - a), blue * a + under.blue * (1 - a), 1f)
}

// ------------------------------------------------------------------ tethers

/**
 * Portal tethers: a connection to a card on another level glows from its card out to the nearest
 * screen edge, where a pill names the far card. Tap the pill to travel there.
 */
@Composable
private fun TetherLayer(
    vm: CanvasViewModel,
    c: CairnColors,
    posOf: (Card) -> Animatable<Offset, AnimationVector2D>,
    zOf: (String) -> Float,
    flow: Float,
    density: Float,
) {
    val tethers = vm.tethers
    if (tethers.isEmpty() || vm.viewport == Size.Zero) return
    val vp = vm.viewport
    val inset = 22f * density
    val bounds = Rect(inset, inset * 4, vp.width - inset, vp.height - inset * 5)
    val d = vm.dive.value
    // Where each tether ends must not depend on the camera, or it jumps around while you pan.
    // (Links up to a card this level is inside never get here: containment needs no tether.)
    // A tether runs left or right, picked by which half of this level's cards (in world space)
    // its card sits in, so panning never flips it. The side is sticky by a world-space margin,
    // and when it does change (a card is dragged across) it sweeps over.
    // This layer recomposes every frame (it reads `flow`), so the sweep is driven by the clock.
    val sceneCards = vm.scene.cards.values
    val midX = if (sceneCards.isEmpty()) 0f else sceneCards.sumOf { (it.x + it.w / 2f).toDouble() }.toFloat() / sceneCards.size
    val sides = remember { HashMap<String, TetherSide>() }
    sides.keys.retainAll(tethers.mapTo(HashSet()) { it.edge.id })
    val now = System.nanoTime()
    val geometry = tethers.map { t ->
        val r = vm.visualRect(t.inner, posOf(t.inner).value, zOf(t.inner.id))
        val s = vm.camera.toScreen(r.center, density)
        val tl = vm.camera.toScreen(r.topLeft, density); val br = vm.camera.toScreen(r.bottomRight, density)
        // Far end nested in a card on this level: run to that card's portal badge (top-right corner).
        t.via?.let { via ->
            val vr = vm.visualRect(via, posOf(via).value, zOf(via.id))
            val portal = vm.camera.toScreen(Offset(vr.right - 4f, vr.top + 4f), density)
            // Start on the inner card's border, not its centre, so the line doesn't cross its text.
            return@map TetherGeo(t, borderPoint(tl, br, portal), portal, TetherGeo.VIA)
        }
        val wx = t.inner.x + t.inner.w / 2f
        val want = if (wx < midX) 0 else 1
        val st = sides.getOrPut(t.edge.id) { TetherSide(want) }
        if (want != st.side && abs(wx - midX) > 40f) { st.from = st.side; st.side = want; st.switchedAt = now }
        fun endAt(side: Int) = Offset(if (side == 0) bounds.left else bounds.right, s.y.coerceIn(bounds.top, bounds.bottom))
        val p = ((now - st.switchedAt) / (TETHER_SWEEP_MS * 1_000_000f)).coerceIn(0f, 1f)
        val end = if (p >= 1f) endAt(st.side) else lerp(endAt(st.from), endAt(st.side), CairnMotion.ease.transform(p))
        TetherGeo(t, borderPoint(tl, br, end), end, st.side)
    }
    val polarityColor = { e: Edge -> when (e.kind) { Kind.Supports -> c.lichen; Kind.Conflicts -> c.amber; Kind.Associates -> c.ink3; Kind.Flows -> c.sky } }
    // One pill per far card and side: seven cards linked to the same card share one pill.
    val pills = geometry.filter { it.side != TetherGeo.VIA }.groupBy { it.t.outer.id to it.side }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - abs(d) }) {
        for (g in geometry) {
            val color = polarityColor(g.t.edge)
            val glow = Brush.linearGradient(listOf(color.copy(alpha = 0.0f), color.copy(alpha = 0.28f)), g.start, g.end)
            drawLine(glow, g.start, g.end, strokeWidth = 10f * density, cap = StrokeCap.Round)
            val phase = (if (g.t.outgoing) -flow else flow) * 16f * density
            drawLine(
                color.copy(alpha = 0.85f), g.start, g.end, strokeWidth = 1.4f * density, cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * density, 11f * density), phase),
            )
        }
        for (group in pills.values) {
            val at = group.anchor()
            drawCircle(polarityColor(group.first().t.edge), 3.5f * density, at)
        }
    }
    for ((key, group) in pills) {
        val first = group.first().t
        val arrow = when {
            group.all { it.t.outgoing } -> "→"
            group.none { it.t.outgoing } -> "←"
            else -> "↔"
        }
        androidx.compose.runtime.key("tether-${key.first}-${key.second}") {
            TetherPill(first, arrow, group.size, group.anchor(), polarityColor(first.edge), vp, density) { vm.followTether(first) }
        }
    }
}

/** One tether's screen geometry. [side]: 0 left, 1 right, [VIA] to a portal badge. */
private class TetherGeo(val t: Tether, val start: Offset, val end: Offset, val side: Int) {
    companion object { const val VIA = 3 }
}

/** Where a group's shared pill sits: on its edge, at the mean height of its tethers on that edge. */
private fun List<TetherGeo>.anchor(): Offset = Offset(first().end.x, sumOf { it.end.y.toDouble() }.toFloat() / size)

/** Where the segment from the centre of the box [tl]..[br] towards [to] leaves the box. */
private fun borderPoint(tl: Offset, br: Offset, to: Offset): Offset {
    val c = Offset((tl.x + br.x) / 2f, (tl.y + br.y) / 2f)
    val d = to - c
    val hw = (br.x - tl.x) / 2f; val hh = (br.y - tl.y) / 2f
    if (abs(d.x) < 1e-3f && abs(d.y) < 1e-3f) return c
    val t = minOf(if (abs(d.x) > 1e-3f) hw / abs(d.x) else Float.MAX_VALUE, if (abs(d.y) > 1e-3f) hh / abs(d.y) else Float.MAX_VALUE).coerceAtMost(1f)
    return c + d * t
}

/** Which screen edge a tether runs to (0 left, 1 right) and the side it is sweeping from. */
private class TetherSide(var side: Int, var from: Int = side, var switchedAt: Long = 0L)

private const val TETHER_SWEEP_MS = 260f

@Composable
private fun TetherPill(t: Tether, arrow: String, count: Int, at: Offset, color: Color, vp: Size, density: Float, onClick: () -> Unit) {
    val c = Cairn.colors
    val appear = remember { Animatable(0f) }
    val settle = Cairn.motion.settle<Float>()
    LaunchedEffect(Unit) { appear.animateTo(1f, settle) }
    var w by remember { mutableStateOf(0) }
    var h by remember { mutableStateOf(0) }
    val x = (at.x - w / 2f).coerceIn(8f * density, vp.width - w - 8f * density)
    val y = (at.y - h - 6f * density).coerceIn(8f * density, vp.height - h - 8f * density)
    Row(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .onSizeChanged { w = it.width; h = it.height }
            .graphicsLayer { alpha = appear.value; scaleX = 0.8f + 0.2f * appear.value; scaleY = scaleX }
            .widthIn(max = 160.dp)
            .background(c.surface2, RoundedCornerShape(99.dp))
            .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(99.dp))
            .pointerInput(t.edge.id) { detectTapGestures { onClick() } }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(arrow, style = Cairn.type.small, color = color)
        Spacer(Modifier.width(5.dp))
        Text(t.outer.text.lineSequence().firstOrNull().orEmpty().ifEmpty { "Empty" }, style = Cairn.type.small, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        AnimatedContent(count, transitionSpec = { (fadeIn(tween(180)) togetherWith fadeOut(tween(120))) }, label = "tetherCount") { n ->
            if (n > 1) Text("  $n", style = Cairn.type.small, color = c.ink4)
        }
    }
}

// ------------------------------------------------------------------ constellation (semantic zoom)

/**
 * Zoomed out past 25%: each cluster of 3+ connected cards becomes a translucent topographic region
 * (soft nested blobs, like contour bands on a map) labelled with its heaviest card, in screen-sized
 * serif so it stays readable however small the map gets. [far] 0→1 fades it in.
 */
@Composable
private fun ConstellationLayer(vm: CanvasViewModel, c: CairnColors, posOf: (Card) -> Animatable<Offset, AnimationVector2D>, far: Float, density: Float) {
    val regions = vm.regions
    if (regions.isEmpty()) return
    val measurer = rememberTextMeasurer()
    val palette = listOf(c.lichen, c.sky, c.amber, c.rose)
    val labelStyle = Cairn.type.title
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = far * (1f - abs(vm.dive.value)) }) {
        val cam = vm.camera
        regions.forEachIndexed { i, region ->
            val tint = palette[i % palette.size]
            val members = region.cards.mapNotNull { vm.scene.cards[it] }
            val centers = members.map { cam.toScreen(vm.displayRect(it, posOf(it).value).center, density) }
            // Three bands, outermost faintest: overlapping discs merge into one soft region.
            for ((band, k) in listOf(2.2f to 0.06f, 1.6f to 0.08f, 1.1f to 0.1f)) {
                drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(Offset.Zero, size), androidx.compose.ui.graphics.Paint().apply { alpha = k * 2.5f })
                members.forEachIndexed { j, card ->
                    val r = maxOf(card.w, card.h) * band * cam.scale * density
                    drawCircle(tint, r, centers[j])
                }
                drawContext.canvas.restore()
            }
            val hub = vm.scene.cards[region.hub] ?: return@forEachIndexed
            val at = cam.toScreen(vm.displayRect(hub, posOf(hub).value).center, density)
            val text = hub.text.lineSequence().firstOrNull().orEmpty().take(28)
            val layout = measurer.measure(text, labelStyle.copy(color = c.ink))
            val sub = measurer.measure("${region.cards.size} cards", Cairn.type.eyebrow.copy(color = c.ink3))
            drawText(layout, topLeft = at - Offset(layout.size.width / 2f, layout.size.height.toFloat()))
            drawText(sub, topLeft = at + Offset(-sub.size.width / 2f, 4f * density))
        }
    }
}

// ------------------------------------------------------------------ empty state

@Composable
private fun EmptyHint(inside: Card?) {
    val c = Cairn.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        CairnGlyph(size = 52.dp)
        Spacer(Modifier.height(18.dp))
        if (inside == null) {
            Text("An open field", style = Cairn.type.display, color = c.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Double-tap anywhere to place a card.\nTap a card, then drag its green dot to another to connect them.",
                style = Cairn.type.body, color = c.ink3, textAlign = TextAlign.Center,
            )
        } else {
            Text("Inside “${inside.text.lineSequence().first().take(28)}”", style = Cairn.type.title, color = c.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text("Double-tap to break it down here.\nPinch out or tap the breadcrumb to surface.", style = Cairn.type.body, color = c.ink3, textAlign = TextAlign.Center)
        }
    }
}
