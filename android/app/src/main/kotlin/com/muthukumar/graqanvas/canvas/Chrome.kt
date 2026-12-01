package com.muthukumar.graqanvas.canvas

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muthukumar.graqanvas.design.Cairn
import com.muthukumar.graqanvas.design.CairnIconButton
import com.muthukumar.graqanvas.design.CairnRadius
import com.muthukumar.graqanvas.design.Icons
import com.muthukumar.graqanvas.design.pressScale
import com.muthukumar.graqanvas.design.swatch
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Role
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Things the canvas asks the host (activity) to do: they need Android APIs the ViewModel shouldn't own. */
interface CanvasActions {
    fun exportImage()
    fun exportPdf()
    fun exportJson()
    fun exportMermaid()
    fun importJson()
    fun voiceDump()
    fun shareOutline(markdown: String)
    fun signOut()
}

@Composable
fun BoxScope.Chrome(
    vm: CanvasViewModel,
    actions: CanvasActions,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    searchOpen: Boolean,
    onSearch: (Boolean) -> Unit,
) {
    val c = Cairn.colors
    val motion = Cairn.motion

    // ---- breadcrumb, top left (only below the root)
    AnimatedVisibility(
        visible = vm.breadcrumb.isNotEmpty(),
        modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp),
        enter = fadeIn(motion.quick()) + slideInHorizontally(motion.settle()) { -it / 3 },
        exit = fadeOut(motion.exit()) + slideOutHorizontally(motion.exit()) { -it / 4 },
    ) { Breadcrumb(vm) }

    // ---- ⋯ button, top right
    Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (vm.loaded && vm.graph.cards.isNotEmpty()) FloatingSurface {
            CairnIconButton(Icons.Read, "Read", onClick = { onMenu(false); vm.openReader(vm.activeParentId) }, tint = c.ink)
        }
        FloatingSurface { CairnIconButton(Icons.More, "Menu", onClick = { onMenu(!menuOpen) }, tint = c.ink) }
    }

    // ---- what the bottom of the screen shows: one thing at a time
    val sel = vm.selection
    val interacting = vm.dragging.isNotEmpty() || vm.link != null || vm.marquee != null || vm.trayDrag != null
    val bottom = when {
        vm.dumpOpen -> Bottom.Dump
        vm.lens == Lens.Trace || vm.lens == Lens.Path -> Bottom.Lens
        interacting -> Bottom.None
        sel.edge != null -> Bottom.Edge
        sel.cards.isNotEmpty() && vm.editingId == null -> Bottom.Cards
        vm.editingId != null -> Bottom.None
        else -> Bottom.Idle
    }

    // Idle: capture pill (+ stack) bottom left, X-Ray bottom right.
    AnimatedVisibility(
        visible = bottom == Bottom.Idle || (vm.trayOpen && bottom != Bottom.Dump),
        modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 12.dp, bottom = 14.dp),
        enter = fadeIn(motion.quick()) + slideInVertically(motion.settle()) { it / 2 },
        exit = fadeOut(motion.exit()) + slideOutVertically(motion.exit()) { it / 3 },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HoldingTray(vm)
            DumpPill(vm)
        }
    }
    AnimatedVisibility(
        visible = bottom == Bottom.Idle && vm.loaded && vm.scene.cards.size > 1,
        modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 12.dp, bottom = 14.dp),
        enter = fadeIn(motion.quick()) + scaleIn(motion.settle(), initialScale = 0.8f),
        exit = fadeOut(motion.exit()) + scaleOut(motion.exit(), targetScale = 0.85f),
    ) { XRayButton(vm) }

    // Bars, bottom centre.
    AnimatedVisibility(
        visible = bottom in setOf(Bottom.Cards, Bottom.Edge, Bottom.Lens, Bottom.Dump),
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
        enter = fadeIn(motion.quick()) + slideInVertically(motion.settle()) { it / 2 },
        exit = fadeOut(motion.exit()) + slideOutVertically(motion.exit()) { it / 3 },
    ) {
        var last by remember { mutableStateOf(Bottom.Cards) }
        if (bottom != Bottom.None && bottom != Bottom.Idle) last = bottom
        FloatingSurface {
            AnimatedContent(
                targetState = last,
                transitionSpec = { (fadeIn(motion.quick()) togetherWith fadeOut(motion.exit())).using(SizeTransform(clip = false)) },
                label = "barContent",
            ) { b ->
                when (b) {
                    Bottom.Edge -> EdgeBar(vm)
                    Bottom.Lens -> LensBar(vm, actions)
                    Bottom.Dump -> DumpBar(vm, actions)
                    else -> CardBar(vm, actions)
                }
            }
        }
    }

    // ---- a tray card in flight
    vm.trayDrag?.let { d ->
        val card = vm.graph.cards[d.id]
        if (card != null) TrayCardInFlight(card, d.screen)
    }

    // ---- menu (with an invisible scrim that closes it)
    if (menuOpen) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { onMenu(false) })
    AnimatedVisibility(
        visible = menuOpen,
        modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 64.dp, end = 12.dp),
        enter = fadeIn(motion.quick()) + scaleIn(motion.settle(), initialScale = 0.92f, transformOrigin = TransformOrigin(1f, 0f)),
        exit = fadeOut(motion.exit()) + scaleOut(motion.exit(), targetScale = 0.96f, transformOrigin = TransformOrigin(1f, 0f)),
    ) {
        Menu(vm, actions, close = { onMenu(false) }, openSearch = { onSearch(true) })
    }

    // ---- toast
    val toast = vm.toast
    LaunchedEffect(toast?.nonce) { if (toast != null) { delay(2000); vm.dismissToast(toast.nonce) } }
    val toastLift by animateDpAsState(
        when (bottom) {
            Bottom.Cards -> 148.dp; Bottom.Lens -> 124.dp
            Bottom.Edge, Bottom.Dump -> 92.dp; Bottom.Idle -> 80.dp; Bottom.None -> 28.dp
        },
        motion.settle(), label = "toastLift",
    )
    AnimatedVisibility(
        visible = toast != null,
        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(bottom = toastLift, start = 24.dp, end = 24.dp),
        enter = fadeIn(motion.quick()) + slideInVertically(motion.settle()) { it },
        exit = fadeOut(motion.exit()),
    ) {
        var last by remember { mutableStateOf("") }
        if (toast != null) last = toast.text
        Text(
            last,
            style = Cairn.type.small,
            color = c.ink,
            modifier = Modifier
                .shadow(10.dp, RoundedCornerShape(99.dp), ambientColor = c.shadow, spotColor = c.shadow)
                .background(c.surface3, RoundedCornerShape(99.dp))
                .border(1.dp, c.line2, RoundedCornerShape(99.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }

    // ---- agent edits (Canvas MCP server): what changed, with Show / Undo
    val notice = vm.agentNotice
    LaunchedEffect(notice?.nonce) { if (notice != null) { delay(9000); vm.dismissAgentNotice(notice.nonce) } }
    AnimatedVisibility(
        visible = notice != null && !searchOpen && !menuOpen,
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 76.dp, start = 16.dp, end = 16.dp),
        enter = fadeIn(motion.quick()) + slideInVertically(motion.settle()) { -it } + scaleIn(motion.settle(), initialScale = 0.94f),
        exit = fadeOut(motion.exit()) + slideOutVertically(motion.exit()) { -it / 2 },
    ) {
        var last by remember { mutableStateOf<AgentNotice?>(null) }
        if (notice != null) last = notice
        last?.let { AgentNoticeBar(it, onShow = vm::showAgentBatch, onUndo = vm::undoAgentBatch) }
    }

    // ---- search
    AnimatedVisibility(searchOpen, Modifier.fillMaxSize(), enter = fadeIn(motion.quick()), exit = fadeOut(motion.exit())) {
        Box(Modifier.fillMaxSize().background(c.scrim).clickable(remember { MutableInteractionSource() }, null) { onSearch(false) })
    }
    AnimatedVisibility(
        visible = searchOpen,
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp),
        enter = fadeIn(motion.quick()) + slideInVertically(motion.settle()) { -it / 3 },
        exit = fadeOut(motion.exit()) + slideOutVertically(motion.exit()) { -it / 4 },
    ) {
        SearchPanel(vm, close = { onSearch(false) })
    }
}

private enum class Bottom { None, Idle, Cards, Edge, Lens, Dump }

/** Cairn's floating card surface: surface-2, hairline border, soft long shadow. */
@Composable
private fun FloatingSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = Cairn.colors
    val shape = RoundedCornerShape(CairnRadius.l)
    Box(
        modifier
            .shadow(18.dp, shape, ambientColor = c.shadow, spotColor = c.shadow)
            .background(c.surface2, shape)
            .border(1.dp, c.line2, shape)
            .padding(4.dp),
    ) { content() }
}

// ------------------------------------------------------------------ menu

@Composable
private fun Menu(vm: CanvasViewModel, actions: CanvasActions, close: () -> Unit, openSearch: () -> Unit) {
    val c = Cairn.colors
    fun run(f: () -> Unit) = { close(); f() }
    FloatingSurface {
        Column(Modifier.width(240.dp).heightIn(max = 620.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            Eyebrow("Canvas")
            MenuItem(Icons.Read, "Read the map", run { vm.openReader(null) }, enabled = vm.graph.cards.isNotEmpty())
            MenuItem(Icons.Search, "Search cards", run(openSearch))
            MenuItem(Icons.Fit, "Fit to screen", run(vm::fitAll))
            val many = vm.scene.cards.size > 1
            MenuItem(Icons.Tidy, "Hierarchy tidy", run { vm.tidy(TidyMode.Hierarchy) }, enabled = many)
            MenuItem(Icons.Synapse, "Gravity tidy", run { vm.tidy(TidyMode.Gravity) }, enabled = many)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MenuItem(Icons.Undo, "Undo", { vm.undo() }, Modifier.weight(1f), enabled = vm.canUndo)
                MenuItem(Icons.Redo, "Redo", { vm.redo() }, Modifier.weight(1f), enabled = vm.canRedo)
            }
            Divider()
            Eyebrow("Export")
            val has = vm.scene.cards.isNotEmpty()
            MenuItem(Icons.Image, "Image (PNG)", run(actions::exportImage), enabled = has)
            MenuItem(Icons.Note, "Sharp PDF (vector)", run(actions::exportPdf), enabled = has)
            MenuItem(Icons.Download, "Backup (JSON)", run(actions::exportJson), enabled = vm.graph.cards.isNotEmpty())
            MenuItem(Icons.Code, "Mermaid text", run(actions::exportMermaid), enabled = has)
            MenuItem(Icons.Outline, "Outline (Markdown)", run { vm.outline()?.let(actions::shareOutline) }, enabled = has)
            MenuItem(Icons.Upload, "Import backup", run(actions::importJson))
            Divider()
            MenuItem(Icons.LogOut, "Sign out", run(actions::signOut), tint = c.ink3)
            Text(
                "Two-finger tap to undo · three to redo\nPinch into a card to go inside it\nZoom far out to see its regions",
                style = Cairn.type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                color = c.ink4,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Eyebrow(text: String) {
    Text(text.uppercase(), style = Cairn.type.eyebrow, color = Cairn.colors.ink3, modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 4.dp))
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(1.dp).background(Cairn.colors.line))
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = Cairn.colors.ink2) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .pressScale(interaction, 0.98f)
            .clip(RoundedCornerShape(CairnRadius.s))
            .clickable(interaction, ripple(color = c.ink), enabled = enabled, role = SemanticsRole.Button, onClick = onClick)
            .heightIn(min = 44.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (enabled) 1f else 0.38f
        Icon(icon, null, Modifier.size(17.dp), tint = tint.copy(alpha = tint.alpha * alpha))
        Spacer(Modifier.width(12.dp))
        Text(label, style = Cairn.type.body, color = c.ink.copy(alpha = alpha), maxLines = 1)
    }
}

// ------------------------------------------------------------------ breadcrumb

@Composable
private fun Breadcrumb(vm: CanvasViewModel) {
    val c = Cairn.colors
    val path = vm.breadcrumb
    FloatingSurface(Modifier.widthIn(max = 280.dp)) {
        Row(Modifier.animateContentSize(Cairn.motion.settle()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Crumb("Root", current = false) { vm.surfaceTo(null) }
            path.forEachIndexed { i, card ->
                Text("›", style = Cairn.type.small, color = c.ink4, modifier = Modifier.padding(horizontal = 2.dp))
                val last = i == path.lastIndex
                Crumb(card.text.lineSequence().firstOrNull().orEmpty().ifEmpty { "Empty" }, current = last) {
                    if (!last) vm.surfaceTo(card.id)
                }
            }
        }
    }
}

@Composable
private fun Crumb(label: String, current: Boolean, onClick: () -> Unit) {
    val c = Cairn.colors
    Text(
        label,
        style = if (current) Cairn.type.bodyStrong else Cairn.type.small,
        color = if (current) c.ink else c.lichenInk,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = if (current) 140.dp else 72.dp)
            .clip(RoundedCornerShape(CairnRadius.s))
            .clickable(enabled = !current, role = SemanticsRole.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
    )
}

// ------------------------------------------------------------------ card bar

@Composable
private fun CardBar(vm: CanvasViewModel, actions: CanvasActions) {
    val c = Cairn.colors
    val selected = vm.selection.cards.mapNotNull { vm.graph.cards[it] }
    val current = selected.map { it.color }.distinct().singleOrNull()
    val single = selected.singleOrNull()
    val role = selected.firstOrNull()?.role ?: Role.Note
    val pin = selected.firstOrNull()?.pinnedMass ?: 0
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            if (selected.size > 1) {
                Text("${selected.size}", style = Cairn.type.bodyStrong, color = c.lichenInk, modifier = Modifier.padding(start = 6.dp, end = 6.dp))
            }
            for (i in 0 until Card.COLOR_COUNT) Swatch(i, selected = current == i) { vm.setColor(i) }
        }
        Box(Modifier.padding(horizontal = 10.dp, vertical = 2.dp).width(220.dp).height(1.dp).background(c.line))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            if (single != null) CairnIconButton(Icons.Read, if (single.isPage) "Read page" else "Read", onClick = { vm.openReader(single.id) }, tint = c.lichen)
            RoleButton(role, onClick = vm::cycleRole)
            PinButton(pin, onClick = vm::cyclePin)
            if (single != null) CairnIconButton(Icons.Nest, "Nest connected cards inside", onClick = vm::nestConnected)
            if (single != null) ToggleIconButton(Icons.Fold, if (single.folded) "Unfold" else "Fold branch", on = single.folded, tint = c.ink2) { vm.toggleFold() }
            if (selected.size == 2) CairnIconButton(Icons.Path, "Find path", onClick = vm::findPath, tint = c.sky)
            else CairnIconButton(Icons.Trace, "Trace", onClick = vm::toggleTrace, enabled = single != null)
            CairnIconButton(Icons.Outline, "Outline as Markdown", onClick = { vm.outline()?.let(actions::shareOutline) })
            if (vm.activeParentId != null) CairnIconButton(Icons.Up, "Lift out one level", onClick = vm::liftOut)
            CairnIconButton(Icons.Copy, "Duplicate", onClick = vm::duplicateSelection)
            CairnIconButton(Icons.Trash, "Delete", onClick = vm::deleteSelection, tint = c.rose)
        }
    }
}

/** The role glyph itself is the button: tap to cycle note → ? → ✦ → ☐. */
@Composable
private fun RoleButton(role: Role, onClick: () -> Unit) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).pressScale(interaction, 0.88f).clip(RoundedCornerShape(CairnRadius.m))
            .clickable(interaction, ripple(color = c.ink), role = SemanticsRole.Button, onClickLabel = "Role: ${role.label}. Tap to change", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(role, transitionSpec = { (scaleIn(motion.settle(), 0.5f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.5f) + fadeOut()) }, label = "role") { r ->
            if (r == Role.Note) Icon(Icons.Note, null, Modifier.size(19.dp), tint = c.ink2)
            else Text(r.glyph, style = Cairn.type.bodyStrong.copy(fontSize = 17.sp), color = when (r) { Role.Question -> c.sky; Role.Insight -> c.amber; else -> c.lichen })
        }
    }
}

/** Manual mass: three dots that fill with each pin step. */
@Composable
private fun PinButton(pin: Int, onClick: () -> Unit) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).pressScale(interaction, 0.9f).clip(RoundedCornerShape(CairnRadius.m))
            .clickable(interaction, ripple(color = c.ink), role = SemanticsRole.Button, onClickLabel = "Mass pin $pin of 2", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val size by animateDpAsState((10 + 5 * pin).dp, Cairn.motion.settle(), label = "pinSize")
        val col by animateColorAsState(if (pin > 0) c.lichen else c.ink3, Cairn.motion.quick(), label = "pinCol")
        Box(Modifier.size(size).border(1.5.dp, col, CircleShape).padding(3.dp).background(if (pin > 0) col else Color.Transparent, CircleShape))
    }
}

@Composable
private fun ToggleIconButton(icon: ImageVector, label: String, on: Boolean, tint: Color, onClick: () -> Unit) {
    val c = Cairn.colors
    val bg by animateColorAsState(if (on) tint.copy(alpha = 0.16f) else Color.Transparent, Cairn.motion.quick(), label = "toggleBg")
    Box(Modifier.background(bg, RoundedCornerShape(CairnRadius.m))) {
        CairnIconButton(icon, label, onClick = onClick, tint = if (on) tint else c.ink2)
    }
}

@Composable
private fun Swatch(index: Int, selected: Boolean, onClick: () -> Unit) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    val ring by animateColorAsState(if (selected) c.ink2 else Color.Transparent, Cairn.motion.quick(), label = "ring")
    val inner by animateDpAsState(if (selected) 14.dp else 18.dp, Cairn.motion.settle(), label = "dot")
    Box(
        Modifier
            .pressScale(interaction, 0.85f)
            .size(36.dp)
            .clip(CircleShape)
            .clickable(interaction, null, role = SemanticsRole.Button, onClickLabel = "Colour ${index + 1}", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(24.dp).border(1.5.dp, ring, CircleShape))
        Box(Modifier.size(inner).background(c.swatch(index), CircleShape))
    }
}

// ------------------------------------------------------------------ edge bar

@Composable
private fun EdgeBar(vm: CanvasViewModel) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val edge = vm.selection.edge?.let { vm.graph.edges[it] } ?: return
    var labelling by remember(edge.id) { mutableStateOf(false) }
    AnimatedContent(targetState = labelling, transitionSpec = { fadeIn(motion.quick()) togetherWith fadeOut(motion.exit()) }, label = "edgeBar") { isLabelling ->
        if (isLabelling) LabelField(edge.label.orEmpty(), done = { vm.setLabel(it); labelling = false })
        else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            KindToggle(edge.kind) { vm.setKind(it) }
            Box(Modifier.padding(horizontal = 4.dp).size(1.dp, 24.dp).background(c.line2))
            WeightButton(edge.weight, vm::cycleWeight)
            ToggleIconButton(Icons.Tag, if (edge.label == null) "Add label" else "Label: ${edge.label}", on = edge.label != null, tint = c.lichen) { labelling = true }
            CairnIconButton(Icons.Swap, "Reverse", onClick = vm::reverseEdge, enabled = edge.kind.directed)
            CairnIconButton(Icons.Trash, "Delete connection", onClick = vm::deleteSelection, tint = c.rose)
        }
    }
}

/** flows → · supports ⊸ · conflicts ⊣ · associates ⋯, a segmented control with a sliding thumb. */
@Composable
private fun KindToggle(current: Kind, onPick: (Kind) -> Unit) {
    val c = Cairn.colors
    val order = Kind.entries
    val idx = order.indexOf(current)
    val thumbX by animateDpAsState((idx * 38).dp, Cairn.motion.settle(), label = "kindThumb")
    fun tintOf(k: Kind) = when (k) { Kind.Flows -> c.ink2; Kind.Supports -> c.lichen; Kind.Conflicts -> c.amber; Kind.Associates -> c.ink3 }
    val thumbColor by animateColorAsState(tintOf(current), Cairn.motion.quick(), label = "kindColor")
    Box(Modifier.padding(4.dp).background(c.surface, RoundedCornerShape(CairnRadius.m)).border(1.dp, c.line, RoundedCornerShape(CairnRadius.m))) {
        Box(Modifier.offset(x = thumbX).size(38.dp, 36.dp).padding(3.dp).background(thumbColor.copy(alpha = 0.18f), RoundedCornerShape(CairnRadius.s)).border(1.dp, thumbColor.copy(alpha = 0.6f), RoundedCornerShape(CairnRadius.s)))
        Row {
            for (k in order) {
                val desc = when (k) {
                    Kind.Flows -> "Flows: leads to"; Kind.Supports -> "Supports: evidence or enabler"
                    Kind.Conflicts -> "Conflicts: tension or blocker"; Kind.Associates -> "Associates: mutual link"
                }
                val interaction = remember { MutableInteractionSource() }
                Box(
                    Modifier.size(38.dp, 36.dp).pressScale(interaction, 0.88f)
                        .clickable(interaction, null, role = androidx.compose.ui.semantics.Role.RadioButton, onClickLabel = desc) { onPick(k) }
                        .semantics { contentDescription = desc },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(k.symbol, style = Cairn.type.bodyStrong.copy(fontSize = 17.sp), color = if (k == current) thumbColor else c.ink3)
                }
            }
        }
    }
}

/** Three bars that fill as the connection gets heavier, with 1x/2x/3x. Tap to cycle. */
@Composable
private fun WeightButton(weight: Int, onClick: () -> Unit) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier.size(44.dp).pressScale(interaction, 0.9f).clip(RoundedCornerShape(CairnRadius.m))
            .clickable(interaction, ripple(color = c.ink), role = SemanticsRole.Button, onClickLabel = "Weight ${weight}x", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
            Text("${weight}x", style = Cairn.type.eyebrow.copy(fontSize = 9.sp), color = c.ink3, modifier = Modifier.padding(end = 2.dp))
            for (i in 1..3) {
                val h by animateDpAsState(if (i <= weight) (5 + i * 4).dp else 4.dp, Cairn.motion.settle(), label = "weightBar")
                val col by animateColorAsState(if (i <= weight) c.ink else c.ink4, Cairn.motion.quick(), label = "weightCol")
                Box(Modifier.size(4.dp, h).background(col, RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
private fun LabelField(initial: String, done: (String) -> Unit) {
    val c = Cairn.colors
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, end = 4.dp).width(280.dp)) {
        Icon(Icons.Tag, null, Modifier.size(16.dp), tint = c.ink3)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (text.isEmpty()) Text("because, requires, vs…", style = Cairn.type.body, color = c.ink4)
            BasicTextField(
                text, { t -> text = t.replace(Regex("\\s+"), " ").trimStart().let { v -> if (v.trim().split(' ').size > 2) text else v }.take(Edge.MAX_LABEL) }, singleLine = true,
                textStyle = Cairn.type.body.copy(color = c.ink), cursorBrush = SolidColor(c.lichen),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { done(text) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        Text("${text.length}/${Edge.MAX_LABEL}", style = Cairn.type.small, color = c.ink4)
        CairnIconButton(Icons.Check, "Save label", onClick = { done(text) }, tint = c.lichen)
    }
}

// ------------------------------------------------------------------ trace

@Composable
private fun LensBar(vm: CanvasViewModel, actions: CanvasActions) {
    val c = Cairn.colors
    fun name(id: String?) = id?.let { vm.scene.cards[it] }?.text?.lineSequence()?.firstOrNull()?.take(22).orEmpty()
    Column(Modifier.widthIn(max = 440.dp).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (vm.lens == Lens.Path) Icons.Path else Icons.Trace, null, Modifier.size(16.dp), tint = c.lichen)
            Spacer(Modifier.width(8.dp))
            val title = if (vm.lens == Lens.Path) vm.path?.let { "“${name(it.cards.first())}” → “${name(it.cards.last())}”" }.orEmpty() else "Tracing “${name(vm.trace?.focus)}”"
            Text(title, style = Cairn.type.bodyStrong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(4.dp))
            CairnIconButton(Icons.Outline, "Outline as Markdown", onClick = { vm.outline()?.let(actions::shareOutline) }, size = 36.dp)
            CairnIconButton(Icons.X, "Close lens", onClick = vm::exitLens, tint = c.ink3, size = 36.dp)
        }
        if (vm.lens == Lens.Trace) {
            val t = vm.trace
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${t?.upstream?.size ?: 0} led here", style = Cairn.type.small, color = c.amber)
                Text("${t?.downstream?.size ?: 0} unlocked", style = Cairn.type.small, color = c.sky)
                Spacer(Modifier.weight(1f))
                Text("HOPS", style = Cairn.type.eyebrow, color = c.ink4)
                for (h in listOf(1, 2, 3, null)) HopChip(h, vm.traceHops == h) { vm.setHops(h) }
            }
        } else vm.path?.let { p ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${p.cards.size - 1} step${if (p.cards.size == 2) "" else "s"}", style = Cairn.type.small, color = c.sky)
                if (!p.directed) Text("ignoring direction", style = Cairn.type.small, color = c.ink3)
                if (p.loopCards.isNotEmpty()) Text("feedback loop on the way", style = Cairn.type.small, color = c.amber)
            }
        }
    }
}

@Composable
private fun HopChip(hops: Int?, on: Boolean, onClick: () -> Unit) {
    val c = Cairn.colors
    val bg by animateColorAsState(if (on) c.lichenDim else Color.Transparent, Cairn.motion.quick(), label = "hopBg")
    val fg by animateColorAsState(if (on) c.lichenInk else c.ink3, Cairn.motion.quick(), label = "hopFg")
    Text(
        hops?.toString() ?: "∞", style = Cairn.type.small, color = fg,
        modifier = Modifier.clip(RoundedCornerShape(CairnRadius.s)).background(bg).clickable(role = SemanticsRole.Button, onClick = onClick).padding(horizontal = 9.dp, vertical = 6.dp),
    )
}

@Composable
private fun XRayButton(vm: CanvasViewModel) {
    val c = Cairn.colors
    val on = vm.lens == Lens.XRay
    val bg by animateColorAsState(if (on) c.skyDim.copy(alpha = 0.35f) else c.surface2, Cairn.motion.quick(), label = "xrayBg")
    val border by animateColorAsState(if (on) c.sky else c.line2, Cairn.motion.quick(), label = "xrayBorder")
    val shape = RoundedCornerShape(CairnRadius.l)
    Box(
        Modifier.shadow(18.dp, shape, ambientColor = c.shadow, spotColor = c.shadow).background(bg, shape).border(1.dp, border, shape).padding(4.dp),
    ) {
        CairnIconButton(Icons.XRay, if (on) "Hide structural X-Ray" else "Structural X-Ray", onClick = vm::toggleXRay, tint = if (on) c.sky else c.ink2)
    }
}

// ------------------------------------------------------------------ brain dump & holding tray

/** The minimal capture pill: tap or swipe up to start capturing thoughts. */
@Composable
private fun DumpPill(vm: CanvasViewModel) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(99.dp)
    Row(
        Modifier
            .pressScale(interaction, 0.94f)
            .shadow(18.dp, shape, ambientColor = c.shadow, spotColor = c.shadow)
            .background(c.surface2, shape)
            .border(1.dp, c.line2, shape)
            .clip(shape)
            .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> if (dy < -6f) vm.openDump() } }
            .clickable(interaction, ripple(color = c.ink), role = SemanticsRole.Button, onClickLabel = "Capture") { vm.openDump() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Plus, null, Modifier.size(16.dp), tint = c.lichen)
        Spacer(Modifier.width(8.dp))
        Text("Capture", style = Cairn.type.bodyStrong, color = c.ink2)
    }
}

@Composable
private fun DumpBar(vm: CanvasViewModel, actions: CanvasActions) {
    val c = Cairn.colors
    val motion = Cairn.motion
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun send() { if (text.isNotBlank()) { vm.dump(text); text = "" } }
    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
        Row(Modifier.padding(start = 14.dp, top = 6.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("CAPTURE", style = Cairn.type.eyebrow, color = c.ink3, modifier = Modifier.weight(1f))
            AnimatedContent(vm.parkedCards.size, transitionSpec = { (slideInVertically(motion.settle()) { -it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut()) }, label = "trayCount") { n ->
                Text(if (n == 0) "one thought per line" else "$n in the stack", style = Cairn.type.small, color = if (n == 0) c.ink4 else c.lichenInk)
            }
        }
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                if (text.isEmpty()) Text("What's on your mind?", style = Cairn.type.body, color = c.ink4)
                BasicTextField(
                    text, { t ->
                        // A pasted list: every line becomes its own card.
                        if ('\n' in t) { t.split('\n').dropLast(1).forEach { vm.dump(it) }; text = t.substringAfterLast('\n') } else text = t
                    },
                    singleLine = false, maxLines = 3,
                    textStyle = Cairn.type.body.copy(color = c.ink), cursorBrush = SolidColor(c.lichen),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            CairnIconButton(Icons.Mic, "Speak a thought", onClick = actions::voiceDump)
            AnimatedContent(text.isNotBlank(), transitionSpec = { (scaleIn(motion.settle(), 0.7f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.7f) + fadeOut()) }, label = "send") { has ->
                if (has) CairnIconButton(Icons.Send, "Add to stack", onClick = ::send, tint = c.lichen)
                else CairnIconButton(Icons.X, "Close", onClick = { vm.openDump(false) }, tint = c.ink3)
            }
        }
    }
}

/**
 * The capture stack: unplaced thoughts bottom-left. Tap it to open; drag a card sideways out onto
 * the canvas to deal it, or Fan Out to place them all in open space.
 */
@Composable
private fun HoldingTray(vm: CanvasViewModel) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val parked = vm.parkedCards
    AnimatedVisibility(parked.isNotEmpty(), enter = fadeIn(motion.quick()) + scaleIn(motion.settle(), 0.85f, TransformOrigin(0f, 1f)), exit = fadeOut(motion.exit()) + scaleOut(motion.exit(), 0.85f, TransformOrigin(0f, 1f))) {
        AnimatedContent(
            targetState = vm.trayOpen,
            transitionSpec = { (fadeIn(motion.quick()) + scaleIn(motion.settle(), 0.92f, TransformOrigin(0f, 1f))) togetherWith fadeOut(motion.exit()) using SizeTransform(clip = false) },
            label = "tray",
        ) { open ->
            if (!open) TrayStack(parked, onClick = vm::toggleTray)
            else FloatingSurface(Modifier.width(250.dp)) {
                var trayBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
                Column(Modifier.onGloballyPositioned { trayBounds = it.boundsInRoot() }) {
                    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("STACK · ${parked.size}", style = Cairn.type.eyebrow, color = c.ink3, modifier = Modifier.weight(1f))
                        CairnIconButton(Icons.X, "Close stack", onClick = vm::toggleTray, tint = c.ink3, size = 36.dp)
                    }
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(parked, key = { it.id }) { card ->
                            TrayChip(vm, card, Modifier.animateItem(), isOverTray = { p -> trayBounds?.contains(p) == true })
                        }
                    }
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Drag one out →", style = Cairn.type.small, color = c.ink4, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        val interaction = remember { MutableInteractionSource() }
                        Row(
                            Modifier.pressScale(interaction, 0.95f).clip(RoundedCornerShape(CairnRadius.m)).background(c.lichenDim)
                                .clickable(interaction, ripple(color = c.lichen), role = SemanticsRole.Button, onClick = vm::fanOut)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Scatter, null, Modifier.size(15.dp), tint = c.lichenInk)
                            Spacer(Modifier.width(6.dp))
                            Text("Fan out", style = Cairn.type.small, color = c.lichenInk)
                        }
                    }
                }
            }
        }
    }
}

/** Closed tray: up to three cards fanned like a small pile, with the count. */
@Composable
private fun TrayStack(parked: List<Card>, onClick: () -> Unit) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    val shown = parked.takeLast(3)
    Box(
        Modifier.pressScale(interaction, 0.95f)
            .clickable(interaction, null, role = SemanticsRole.Button, onClickLabel = "Open capture stack") { onClick() }
            .padding(top = 10.dp, end = 10.dp)
            .semantics { contentDescription = "Capture stack, ${parked.size} cards" },
    ) {
        shown.forEachIndexed { i, card ->
            val depth = shown.size - 1 - i
            val rot by animateFloatAsState(-4f + 4f * depth, Cairn.motion.settle(), label = "stackRot")
            Box(
                Modifier
                    .graphicsLayer { rotationZ = rot; translationX = depth * 5.dp.toPx(); translationY = -depth * 5.dp.toPx() }
                    .shadow(if (depth == 0) 10.dp else 2.dp, RoundedCornerShape(10.dp), ambientColor = c.shadow, spotColor = c.shadow)
                    .background(c.surface, RoundedCornerShape(10.dp))
                    .border(1.dp, c.line2, RoundedCornerShape(10.dp))
                    .size(150.dp, 42.dp)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (depth == 0) Text(card.text.lineSequence().first(), style = Cairn.type.small, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            "${parked.size}", style = Cairn.type.eyebrow, color = c.onLichen,
            modifier = Modifier.align(Alignment.TopEnd).offset(6.dp, (-8).dp).background(c.lichen, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** One tray card. A mostly-sideways drag lifts it out (vertical drags scroll the tray instead). */
@Composable
private fun TrayChip(vm: CanvasViewModel, card: Card, modifier: Modifier, isOverTray: (Offset) -> Boolean) {
    val c = Cairn.colors
    var origin by remember { mutableStateOf(Offset.Zero) }
    val inFlight = vm.trayDrag?.id == card.id
    val alpha by animateFloatAsState(if (inFlight) 0.3f else 1f, Cairn.motion.quick(), label = "chipAlpha")
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp)
            .graphicsLayer { this.alpha = alpha }
            .onGloballyPositioned { origin = it.positionInRoot() }
            .background(c.surface, RoundedCornerShape(CairnRadius.m))
            .border(1.dp, c.line2, RoundedCornerShape(CairnRadius.m))
            .pointerInput(card.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var total = Offset.Zero
                    var lifted = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) {
                            if (lifted) { ch.consume(); val p = origin + ch.position; vm.trayDragEnd(cancel = isOverTray(p)) }
                            break
                        }
                        val delta = ch.positionChange()
                        if (!lifted) {
                            total += delta
                            if (total.getDistance() > viewConfiguration.touchSlop) {
                                if (abs(total.x) > abs(total.y)) { lifted = true; vm.trayDragStart(card.id, origin + ch.position) } else break
                            }
                        }
                        if (lifted) { ch.consume(); vm.trayDragMove(origin + ch.position) }
                    }
                }
            }
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(card.text, style = Cairn.type.body, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 9.dp))
        CairnIconButton(Icons.X, "Discard", onClick = { vm.discardParked(card.id) }, tint = c.ink4, size = 36.dp)
    }
}

/** The card following the finger while it's flicked out of the tray. */
@Composable
private fun TrayCardInFlight(card: Card, screen: Offset) {
    val c = Cairn.colors
    val density = LocalDensity.current
    val appear = remember { androidx.compose.animation.core.Animatable(0.9f) }
    val settle = Cairn.motion.settle<Float>()
    LaunchedEffect(Unit) { appear.animateTo(1.04f, settle) }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    Box(
        Modifier
            .offset { IntOffset((screen.x - size.width / 2).roundToInt(), (screen.y - size.height / 2 - with(density) { 28.dp.toPx() }).roundToInt()) }
            .onGloballyPositioned { size = it.size }
            .graphicsLayer { scaleX = appear.value; scaleY = appear.value; rotationZ = -2f }
            .shadow(18.dp, RoundedCornerShape(12.dp), ambientColor = c.shadow, spotColor = c.shadow)
            .background(c.surface, RoundedCornerShape(12.dp))
            .border(1.5.dp, c.lichen, RoundedCornerShape(12.dp))
            .widthIn(min = 120.dp, max = 240.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) { Text(card.text, style = Cairn.type.body, color = c.ink, maxLines = 4, overflow = TextOverflow.Ellipsis) }
}

// ------------------------------------------------------------------ search

@Composable
private fun SearchPanel(vm: CanvasViewModel, close: () -> Unit) {
    val c = Cairn.colors
    var query by remember { mutableStateOf("") }
    val results = remember(query, vm.graph, vm.activeParentId) { vm.search(query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    FloatingSurface {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Search, null, Modifier.size(18.dp), tint = c.ink3)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                    if (query.isEmpty()) Text("Search cards", style = Cairn.type.body, color = c.ink4)
                    BasicTextField(
                        query, { query = it }, singleLine = true,
                        textStyle = Cairn.type.body.copy(color = c.ink), cursorBrush = SolidColor(c.lichen),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                CairnIconButton(Icons.X, "Close search", onClick = close, tint = c.ink3)
            }
            if (query.isNotBlank()) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                if (results.isEmpty()) {
                    Text("Nothing matches “${query.trim()}”.", style = Cairn.type.body, color = c.ink3, modifier = Modifier.padding(14.dp))
                } else LazyColumn(Modifier.heightIn(max = 320.dp).padding(vertical = 4.dp)) {
                    items(results, key = { it.id }) { card ->
                        Row(
                            Modifier.fillMaxWidth().animateItem().padding(horizontal = 4.dp).clip(RoundedCornerShape(CairnRadius.s))
                                .clickable { close(); vm.focusCard(card.id) }.padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(8.dp).background(c.swatch(card.color), CircleShape))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(card.text.lineSequence().first(), style = Cairn.type.body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                vm.locationOf(card)?.let { Text(it, style = Cairn.type.small, color = c.ink4, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentNoticeBar(notice: AgentNotice, onShow: () -> Unit, onUndo: () -> Unit) {
    val c = Cairn.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(max = 420.dp)
            .shadow(14.dp, RoundedCornerShape(CairnRadius.l), ambientColor = c.shadow, spotColor = c.shadow)
            .background(c.surface3, RoundedCornerShape(CairnRadius.l))
            .border(1.dp, c.lichen.copy(alpha = 0.45f), RoundedCornerShape(CairnRadius.l))
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Text("✦", style = Cairn.type.bodyStrong, color = c.lichen)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false).padding(vertical = 4.dp)) {
            Text(notice.batch.agentName.uppercase(), style = Cairn.type.eyebrow, color = c.lichenInk)
            Text(notice.batch.summary, style = Cairn.type.small, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        NoticeAction("Show", c.ink2, onShow)
        NoticeAction("Undo", c.lichenInk, onUndo)
    }
}

@Composable
private fun NoticeAction(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    Text(
        label,
        style = Cairn.type.bodyStrong,
        color = color,
        modifier = Modifier
            .pressScale(interaction, 0.9f)
            .clip(RoundedCornerShape(CairnRadius.m))
            .clickable(interaction, ripple(color = c.ink), role = SemanticsRole.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    )
}
