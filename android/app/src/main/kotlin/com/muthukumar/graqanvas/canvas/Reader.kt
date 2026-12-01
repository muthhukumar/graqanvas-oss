package com.muthukumar.graqanvas.canvas

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muthukumar.graqanvas.design.ButtonKind
import com.muthukumar.graqanvas.design.Cairn
import com.muthukumar.graqanvas.design.CairnButton
import com.muthukumar.graqanvas.design.CairnColors
import com.muthukumar.graqanvas.design.CairnIconButton
import com.muthukumar.graqanvas.design.CairnRadius
import com.muthukumar.graqanvas.design.Icons
import com.muthukumar.graqanvas.design.swatch
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Page
import com.muthukumar.graqanvas.domain.Reading
import com.muthukumar.graqanvas.domain.Role

/*
 * Read mode: the map as pages instead of a picture. A home page (where things start, where they
 * land, every thread as a collapsible outline, pages, insights and actions), and a page per card
 * (its text or page body, what's inside it as an ordered lesson, and every connection written out
 * as "Because of…", "Leads to…", "Helped by…"). Tapping any card moves to its page; back returns.
 * Read-only except for the page editor, which writes a card's title and page body.
 */

private const val HOME = ""

@Composable
fun Reader(vm: CanvasViewModel, start: String) {
    val c = Cairn.colors
    val motion = Cairn.motion
    val stack = rememberSaveable(start, saver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })) {
        mutableStateListOf<String>().apply { if (start != HOME) add(HOME); add(start) }
    }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val scrolls = remember { HashMap<String, LazyListState>() }
    fun open(id: String) {
        if (id == stack.last()) return
        scrolls.keys.removeAll { it.substringBefore(':').toInt() > stack.size } // pages deeper than the one we're leaving
        stack.add(id)
    }

    BackHandler(enabled = editing == null) { if (stack.size > 1) stack.removeAt(stack.lastIndex) else vm.closeReader() }

    val current = stack.last()
    val card = vm.graph.cards[current]
    Box(Modifier.fillMaxSize().background(c.bg).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}) {
        Column(Modifier.fillMaxSize()) {
            // ---- top bar
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (stack.size > 1) CairnIconButton(Icons.Back, "Back", onClick = { stack.removeAt(stack.lastIndex) }, tint = c.ink)
                else CairnIconButton(Icons.X, "Close reader", onClick = vm::closeReader, tint = c.ink)
                Text(
                    if (current == HOME || card == null) "READ" else locationOf(vm.graph, card).uppercase(),
                    style = Cairn.type.eyebrow, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                if (card != null) {
                    CairnIconButton(Icons.Edit, if (card.isPage) "Edit page" else "Write a page", onClick = { editing = card.id }, tint = c.ink2)
                    CairnIconButton(Icons.Locate, "Show on canvas", onClick = { vm.showFromReader(card.id) }, tint = c.ink2)
                } else if (stack.size > 1) CairnIconButton(Icons.X, "Close reader", onClick = vm::closeReader, tint = c.ink2)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))

            // ---- the page
            AnimatedContent(
                targetState = stack.size to current,
                transitionSpec = {
                    val forward = targetState.first >= initialState.first
                    (slideInHorizontally(motion.settle()) { if (forward) it / 5 else -it / 5 } + fadeIn(motion.base())) togetherWith
                        (slideOutHorizontally(motion.exit()) { if (forward) -it / 8 else it / 8 } + fadeOut(motion.exit()))
                },
                label = "readerPage",
                modifier = Modifier.weight(1f),
            ) { (depth, id) ->
                val state = scrolls.getOrPut("$depth:$id") { LazyListState() }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                        if (id == HOME) HomePage(vm, state, ::open) else CardPage(vm, id, state, ::open, onEdit = { editing = id })
                    }
                }
            }
        }

        // ---- page editor
        AnimatedVisibility(
            visible = editing != null,
            enter = fadeIn(motion.quick()) + slideInVertically(motion.settle()) { it / 6 },
            exit = fadeOut(motion.exit()) + slideOutVertically(motion.exit()) { it / 8 },
        ) {
            var last by remember { mutableStateOf("") }
            editing?.let { last = it }
            vm.graph.cards[last]?.let { PageEditor(vm, it, close = { editing = null }) }
        }
    }
}

// ------------------------------------------------------------------ home

@Composable
private fun HomePage(vm: CanvasViewModel, state: LazyListState, open: (String) -> Unit) {
    val c = Cairn.colors
    val g = vm.graph
    val threads = remember(g) { Reading.threads(g, null) }
    val landings = remember(g) { Reading.landings(g, null) }
    val live = remember(g) { g.cards.values.filter { !it.parked } }
    val childCounts = remember(g) { live.groupingBy { it.parentId }.eachCount() }
    val notebooks = remember(g) { live.filter { it.isPage || (childCounts[it.id] ?: 0) > 0 }.sortedBy { Reading.title(it).lowercase() } }
    val insights = remember(g) { live.filter { it.role == Role.Insight } }
    val actions = remember(g) { live.filter { it.role == Role.Action }.sortedBy { it.done } }
    val questions = remember(g) { live.filter { it.role == Role.Question } }
    // Which thread rows are open: the foundations start open, everything else closed.
    val expanded = rememberSaveable(saver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { it.toMutableStateList() })) {
        threads.foundations.map { it.card.id }.toMutableStateList()
    }
    fun toggle(id: String) { if (id in expanded) expanded.remove(id) else expanded.add(id) }

    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item(key = "title") {
            Column(Modifier.padding(top = 16.dp, bottom = 8.dp)) {
                Text("Your map", style = Cairn.type.display, color = c.ink)
                Spacer(Modifier.height(4.dp))
                Text("${live.size} cards · ${g.liveEdges.size} links · ${notebooks.size} pages and notebooks", style = Cairn.type.small, color = c.ink3)
            }
        }
        if (live.isEmpty()) item(key = "empty") { Text("Nothing here yet. Add cards on the canvas and they'll read here.", style = Cairn.type.body, color = c.ink3) }

        // Start here: each foundation and the areas it opens onto.
        for (f in threads.foundations) item(key = "start-${f.card.id}") {
            Column(
                Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(CairnRadius.l))
                    .background(c.surface).border(1.dp, c.line2, RoundedCornerShape(CairnRadius.l)).padding(16.dp),
            ) {
                Text("START HERE", style = Cairn.type.eyebrow, color = c.lichenInk)
                Spacer(Modifier.height(6.dp))
                Text(Reading.title(f.card), style = Cairn.type.title, color = c.ink, modifier = Modifier.clickable { open(f.card.id) })
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (child in f.children.filter { !it.repeat }) CardChip(child.card, count = child.size - 1) { open(child.card.id) }
                }
            }
        }

        if (landings.isNotEmpty()) {
            item(key = "h-land") { SectionHeader("Where things land", "Many arrows end here") }
            items(landings, key = { "land-${it.card.id}" }) { l ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(CairnRadius.m)).clickable { open(l.card.id) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).background(c.surface2, CircleShape).border(1.dp, c.line2, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${l.from.size}", style = Cairn.type.bodyStrong, color = c.swatch(l.card.color).takeIf { l.card.color != 0 } ?: c.ink)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(Reading.title(l.card), style = Cairn.type.bodyStrong, color = c.ink)
                        Text(
                            "from " + l.from.take(3).joinToString(", ") { Reading.title(it).take(28) } + if (l.from.size > 3) " +${l.from.size - 3}" else "",
                            style = Cairn.type.small, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (threads.foundations.isNotEmpty()) {
            item(key = "h-threads") { SectionHeader("Threads", "Tap a card to read it · tap ▸ to open a branch") }
            threadRows(threads.foundations, expanded, ::toggle, open, "f")
        }
        if (threads.threads.isNotEmpty()) {
            item(key = "h-other") { SectionHeader(if (threads.foundations.isEmpty()) "Threads" else "Other threads", "Chains that start somewhere else") }
            threadRows(threads.threads, expanded, ::toggle, open, "o")
        }

        if (notebooks.isNotEmpty()) {
            item(key = "h-pages") { SectionHeader("Pages and notebooks", null) }
            items(notebooks, key = { "nb-${it.id}" }) { n ->
                ListRow(
                    icon = if (n.isPage) Icons.Page else Icons.Portal,
                    title = Reading.title(n),
                    meta = listOfNotNull(n.body?.let(Page::summary), (childCounts[n.id] ?: 0).takeIf { it > 0 }?.let { "$it inside" }, levelNameOf(g, n)).joinToString(" · "),
                    onClick = { open(n.id) },
                )
            }
        }
        if (insights.isNotEmpty()) {
            item(key = "h-ins") { SectionHeader("Insights", null) }
            items(insights, key = { "ins-${it.id}" }) { ListRow(glyph = "✦", glyphColor = c.amber, title = Reading.title(it), meta = levelNameOf(g, it), onClick = { open(it.id) }) }
        }
        if (actions.isNotEmpty()) {
            item(key = "h-act") { SectionHeader("Actions", "${actions.count { !it.done }} open") }
            items(actions, key = { "act-${it.id}" }) {
                ListRow(glyph = if (it.done) "☑" else "☐", glyphColor = c.lichen, title = Reading.title(it), meta = levelNameOf(g, it), done = it.done, onClick = { open(it.id) })
            }
        }
        if (questions.isNotEmpty()) {
            item(key = "h-q") { SectionHeader("Questions", null) }
            items(questions, key = { "q-${it.id}" }) { ListRow(glyph = "?", glyphColor = c.sky, title = Reading.title(it), meta = levelNameOf(g, it), onClick = { open(it.id) }) }
        }
        if (threads.loose.isNotEmpty()) {
            item(key = "h-loose") { SectionHeader("Loose cards", "Not connected by any arrow yet") }
            items(threads.loose, key = { "loose-${it.id}" }) { ListRow(dot = it.color, title = Reading.title(it), meta = null, onClick = { open(it.id) }) }
        }
    }
}

private data class ThreadLine(val node: Reading.Node, val depth: Int, val key: String)

private fun flatten(nodes: List<Reading.Node>, expanded: Collection<String>, depth: Int, prefix: String, out: MutableList<ThreadLine>) {
    for (n in nodes) {
        val key = "$prefix/${n.card.id}${if (n.repeat) "*" else ""}"
        out += ThreadLine(n, depth, key)
        if (!n.repeat && n.card.id in expanded) flatten(n.children, expanded, depth + 1, key, out)
    }
}

private fun LazyListScope.threadRows(nodes: List<Reading.Node>, expanded: SnapshotStateList<String>, toggle: (String) -> Unit, open: (String) -> Unit, prefix: String) {
    val lines = ArrayList<ThreadLine>().also { flatten(nodes, expanded, 0, prefix, it) }
    items(lines, key = { it.key }) { line -> ThreadRow(line, line.node.card.id in expanded, toggle, open) }
}

@Composable
private fun ThreadRow(line: ThreadLine, isOpen: Boolean, toggle: (String) -> Unit, open: (String) -> Unit) {
    val c = Cairn.colors
    val n = line.node
    val depth = line.depth.coerceAtMost(6)
    val hasKids = !n.repeat && n.children.isNotEmpty()
    val turn by animateFloatAsState(if (isOpen) 90f else 0f, Cairn.motion.settle(), label = "chevron")
    val guide = c.line2
    Row(
        Modifier.fillMaxWidth()
            .drawBehind {
                // Indent guides, one per level, so deep branches stay followable.
                for (d in 0 until depth) {
                    val x = (14 + d * 16).dp.toPx()
                    drawLine(guide, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }
            }
            .clickable { open(n.card.id) }
            .padding(start = (depth * 16).dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.size(28.dp, 36.dp).then(if (hasKids) Modifier.clip(RoundedCornerShape(CairnRadius.s)).clickable { toggle(n.card.id) } else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (hasKids) Icon(Icons.Chevron, if (isOpen) "Close branch" else "Open branch", Modifier.size(16.dp).rotate(turn), tint = c.ink3)
            else Box(Modifier.size(5.dp).background(if (n.repeat) c.ink4 else c.line2, CircleShape))
        }
        Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 6.dp, end = 8.dp)) {
            n.via?.let { e -> ViaLine(e) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!n.repeat && n.card.color != 0) { Box(Modifier.size(7.dp).background(c.swatch(n.card.color), CircleShape)); Spacer(Modifier.width(8.dp)) }
                Text(
                    (if (n.repeat) "↗ " else "") + Reading.title(n.card) + glyphSuffix(n.card),
                    style = if (line.depth == 0) Cairn.type.bodyStrong else Cairn.type.body,
                    color = if (n.repeat) c.ink3 else c.ink,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hasKids && !isOpen) Text("${n.size - 1}", style = Cairn.type.small, color = c.ink4, modifier = Modifier.padding(top = 9.dp, end = 4.dp))
    }
}

private fun glyphSuffix(card: Card): String = when {
    card.isPage -> "  ▤"
    card.role == Role.Insight -> "  ✦"
    card.role == Role.Question -> "  ?"
    card.role == Role.Action -> if (card.done) "  ☑" else "  ☐"
    else -> ""
}

/** "→ career risk", "⊸ helps", "⊣ eats into": how a thread row hangs off its parent. */
@Composable
private fun ViaLine(e: Edge) {
    val c = Cairn.colors
    Text(
        "${e.kind.symbol} ${e.label ?: verbOf(e.kind)}${if (e.weight >= 3) " · strongly" else ""}",
        style = Cairn.type.small.copy(fontWeight = FontWeight.Normal, fontSize = 11.5.sp),
        color = kindColor(e.kind, c),
    )
}

private fun verbOf(k: Kind) = when (k) { Kind.Flows -> "leads to"; Kind.Supports -> "helps"; Kind.Conflicts -> "pushes back on"; Kind.Associates -> "related" }

private fun kindColor(k: Kind, c: CairnColors) = when (k) { Kind.Flows -> c.ink3; Kind.Supports -> c.lichen; Kind.Conflicts -> c.amber; Kind.Associates -> c.ink4 }

// ------------------------------------------------------------------ one card

@Composable
private fun CardPage(vm: CanvasViewModel, id: String, state: LazyListState, open: (String) -> Unit, onEdit: () -> Unit) {
    val c = Cairn.colors
    val g = vm.graph
    val card = g.cards[id]
    if (card == null) {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            Text("This card is gone", style = Cairn.type.title, color = c.ink)
            Text("It was deleted or moved away. Go back to keep reading.", style = Cairn.type.body, color = c.ink3)
        }
        return
    }
    val links = remember(g, id) { Reading.links(g, id) }
    val inside = remember(g, id) { Reading.inside(g, id) }
    val lesson = remember(inside) { inside.any { s -> s.next.any { it.other.parentId == id && it.edge.kind.directed } } }
    val blocks = remember(card.body) { card.body?.takeIf { it.isNotBlank() }?.let(Page::parse) }
    val details = remember(card.text) { Reading.details(card) }
    val parent = card.parentId?.let { g.cards[it] }

    LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = pagePadding()) {
        item(key = "head") {
            Column(Modifier.padding(top = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (parent != null) Pill("In ${Reading.title(parent).take(30)}", c.lichenInk) { open(parent.id) }
                    if (card.isPage) Pill("Page", c.ink3)
                    if (card.role != Role.Note) Pill(
                        "${if (card.role == Role.Action && card.done) "☑" else card.role.glyph} ${card.role.label}${if (card.role == Role.Action && card.done) " · done" else ""}",
                        when (card.role) { Role.Insight -> c.amber; Role.Question -> c.sky; else -> c.lichen },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row {
                    if (card.color != 0) { Box(Modifier.padding(top = 6.dp).size(4.dp, 26.dp).background(c.swatch(card.color), RoundedCornerShape(2.dp))); Spacer(Modifier.width(12.dp)) }
                    val title = Reading.title(card)
                    Text(
                        title,
                        style = if (title.length > 60) Cairn.type.title.copy(fontSize = 22.sp, lineHeight = 29.sp) else Cairn.type.display,
                        color = c.ink,
                        textDecoration = if (card.role == Role.Action && card.done) TextDecoration.LineThrough else null,
                    )
                }
                details?.let { Spacer(Modifier.height(10.dp)); Text(rich(it, c), style = Cairn.type.body.copy(fontSize = 16.sp, lineHeight = 25.sp), color = c.ink2) }
                if (blocks != null) Text(Page.summary(card.body!!), style = Cairn.type.small, color = c.ink3, modifier = Modifier.padding(top = 8.dp))
            }
        }

        // ---- the page body
        if (blocks != null) {
            itemsIndexed(blocks, key = { i, _ -> "b$i" }) { i, b -> PageBlock(b, previous = blocks.getOrNull(i - 1)) }
            item(key = "edit") {
                CairnButton("Edit page", onClick = onEdit, kind = ButtonKind.Ghost, icon = Icons.Edit, modifier = Modifier.padding(top = 8.dp))
            }
        } else if (inside.isEmpty()) item(key = "write") {
            Column(
                Modifier.padding(top = 20.dp).fillMaxWidth().clip(RoundedCornerShape(CairnRadius.l)).border(1.dp, c.line2, RoundedCornerShape(CairnRadius.l))
                    .clickable(onClick = onEdit).padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Page, null, Modifier.size(18.dp), tint = c.lichen)
                    Spacer(Modifier.width(10.dp))
                    Text("Write a page for this card", style = Cairn.type.bodyStrong, color = c.ink)
                }
                Text("Notes, a how-to, terms and meanings. The canvas keeps showing just the title.", style = Cairn.type.small, color = c.ink3, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // ---- inside: an ordered lesson when its cards are linked, else a list
        if (inside.isNotEmpty()) {
            item(key = "h-inside") { SectionHeader("Inside · ${inside.size}", if (lesson) "In reading order, following the arrows" else null) }
            itemsIndexed(inside, key = { _, s -> "in-${s.card.id}" }) { i, s -> StepRow(g, s, number = if (lesson) i + 1 else null, open = open) }
        }

        // ---- connections
        for ((rel, ls) in links) {
            item(key = "h-${rel.name}") { SectionHeader(rel.heading, null, color = kindColor(ls.first().edge.kind, c)) }
            items(ls, key = { "l-${rel.name}-${it.edge.id}" }) { LinkRow(g, card, it, open) }
        }
        if (links.isEmpty() && inside.isEmpty() && card.parentId == null) item(key = "alone") {
            Text("No connections yet.", style = Cairn.type.body, color = c.ink4, modifier = Modifier.padding(top = 24.dp))
        }

        item(key = "show") {
            CairnButton("Show on canvas", onClick = { vm.showFromReader(card.id) }, icon = Icons.Locate, modifier = Modifier.padding(top = 28.dp).fillMaxWidth())
        }
    }
}

@Composable
private fun StepRow(g: Graph, s: Reading.Step, number: Int?, open: (String) -> Unit) {
    val c = Cairn.colors
    Row(
        Modifier.fillMaxWidth().drawBehind { drawLine(c.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
            .clickable { open(s.card.id) }.padding(vertical = 12.dp),
    ) {
        Box(Modifier.padding(top = 1.dp).size(26.dp).background(if (number != null) c.lichenDim else c.surface2, CircleShape), contentAlignment = Alignment.Center) {
            if (number != null) Text("$number", style = Cairn.type.small, color = c.lichenInk)
            else Box(Modifier.size(7.dp).background(if (s.card.color != 0) c.swatch(s.card.color) else c.ink4, CircleShape))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(Reading.title(s.card) + glyphSuffix(s.card), style = Cairn.type.bodyStrong, color = c.ink)
            val sub = Reading.details(s.card) ?: s.card.body?.let(Page::summary) ?: g.cards.values.count { it.parentId == s.card.id }.takeIf { it > 0 }?.let { "$it inside" }
            sub?.let { Text(rich(it, c), style = Cairn.type.body, color = c.ink2, modifier = Modifier.padding(top = 2.dp)) }
            for (l in s.next.take(4)) {
                Text(
                    "${l.edge.kind.symbol} ${l.edge.label ?: verbOf(l.edge.kind)} · ${Reading.title(l.other).take(40)}",
                    style = Cairn.type.small.copy(fontWeight = FontWeight.Normal), color = kindColor(l.edge.kind, c),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun LinkRow(g: Graph, from: Card, l: Reading.Link, open: (String) -> Unit) {
    val c = Cairn.colors
    val color = kindColor(l.edge.kind, c)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(CairnRadius.m)).clickable { open(l.other.id) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background(color.copy(alpha = 0.13f), CircleShape), contentAlignment = Alignment.Center) {
            Text(l.edge.kind.symbol, style = Cairn.type.bodyStrong, color = color)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (l.other.color != 0) { Box(Modifier.size(7.dp).background(c.swatch(l.other.color), CircleShape)); Spacer(Modifier.width(8.dp)) }
                Text(Reading.title(l.other) + glyphSuffix(l.other), style = Cairn.type.body, color = c.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            val meta = listOfNotNull(
                l.edge.label,
                when (l.edge.weight) { 3 -> "strong"; 2 -> "firm"; else -> null },
                if (l.other.parentId != from.parentId) levelNameOf(g, l.other) ?: "on the main canvas" else null,
            )
            if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = Cairn.type.small.copy(fontWeight = FontWeight.Normal), color = c.ink3)
        }
        Icon(Icons.Chevron, null, Modifier.size(16.dp), tint = c.ink4)
    }
}

// ------------------------------------------------------------------ page body

@Composable
private fun PageBlock(b: Page.Block, previous: Page.Block?) {
    val c = Cairn.colors
    when (b) {
        is Page.Heading -> if (b.level <= 2) {
            Column(Modifier.padding(top = 26.dp, bottom = 4.dp)) {
                Text(b.text, style = Cairn.type.title, color = c.ink)
                Box(Modifier.padding(top = 8.dp).size(28.dp, 2.dp).background(c.lichen, RoundedCornerShape(1.dp)))
            }
        } else Text(b.text, style = Cairn.type.bodyStrong, color = c.ink2, modifier = Modifier.padding(top = 16.dp, bottom = 2.dp))

        is Page.Entry -> Column(
            Modifier.fillMaxWidth()
                .drawBehind { if (previous is Page.Entry) drawLine(c.line, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx()) }
                .padding(vertical = 11.dp),
        ) {
            Text(rich(b.term, c), style = Cairn.type.bodyStrong.copy(fontSize = 15.5.sp), color = c.ink)
            Text(rich(b.meaning, c), style = Cairn.type.body.copy(fontSize = 15.sp, lineHeight = 23.sp), color = c.ink2, modifier = Modifier.padding(top = 2.dp))
        }

        is Page.Bullet -> Row(Modifier.padding(start = (b.depth * 18).dp, top = 4.dp, bottom = 4.dp)) {
            Text("•", style = Cairn.type.body, color = c.lichen, modifier = Modifier.width(18.dp))
            Text(rich(b.text, c), style = Cairn.type.body.copy(fontSize = 15.sp, lineHeight = 23.sp), color = c.ink2)
        }

        is Page.Step -> Row(Modifier.padding(vertical = 6.dp)) {
            Box(Modifier.padding(top = 1.dp).size(22.dp).background(c.lichenDim, CircleShape), contentAlignment = Alignment.Center) {
                Text("${b.number}", style = Cairn.type.small.copy(fontSize = 11.sp), color = c.lichenInk)
            }
            Spacer(Modifier.width(12.dp))
            Text(rich(b.text, c), style = Cairn.type.body.copy(fontSize = 15.sp, lineHeight = 23.sp), color = c.ink2, modifier = Modifier.weight(1f))
        }

        is Page.Callout -> Row(
            Modifier.padding(vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(CairnRadius.m)).background(c.lichenDim)
                .drawBehind { drawRect(c.lichen, size = size.copy(width = 3.dp.toPx())) }.padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        ) {
            Text("✦", style = Cairn.type.bodyStrong, color = c.lichen)
            Spacer(Modifier.width(10.dp))
            Text(rich(b.text, c), style = Cairn.type.bodyStrong.copy(fontSize = 15.sp, lineHeight = 23.sp), color = c.ink)
        }

        is Page.Paragraph -> Text(
            rich(b.text, c), style = Cairn.type.body.copy(fontSize = 15.5.sp, lineHeight = 25.sp), color = c.ink2,
            modifier = Modifier.padding(vertical = 7.dp),
        )
    }
}

private fun rich(text: String, c: CairnColors): AnnotatedString = buildAnnotatedString {
    for ((part, bold) in Page.inline(text)) {
        if (bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.ink)) { append(part) } else append(part)
    }
}

// ------------------------------------------------------------------ page editor

@Composable
private fun PageEditor(vm: CanvasViewModel, card: Card, close: () -> Unit) {
    val c = Cairn.colors
    // A plain card turned into a page: its first line stays the title, the rest becomes the body.
    var title by remember(card.id) { mutableStateOf(TextFieldValue(if (card.isPage) card.text else Reading.title(card).takeIf { card.text.isNotBlank() }.orEmpty())) }
    var body by remember(card.id) { mutableStateOf(TextFieldValue(card.body ?: Reading.details(card).orEmpty())) }
    val bodyFocus = remember { FocusRequester() }
    LaunchedEffect(card.id) { bodyFocus.requestFocus() }
    fun save() { vm.savePage(card.id, title.text, body.text); close() }
    BackHandler { save() }

    Column(Modifier.fillMaxSize().background(c.bg).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}.statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CairnButton("Cancel", onClick = close, kind = ButtonKind.Ghost)
            Spacer(Modifier.weight(1f))
            CairnButton("Save", onClick = ::save, kind = ButtonKind.Primary)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Column(Modifier.weight(1f).widthIn(max = 640.dp).align(Alignment.CenterHorizontally).padding(horizontal = 20.dp)) {
            Box(Modifier.padding(top = 18.dp, bottom = 10.dp)) {
                if (title.text.isEmpty()) Text("Title", style = Cairn.type.display, color = c.ink4)
                BasicTextField(title, { title = it }, textStyle = Cairn.type.display.copy(color = c.ink), cursorBrush = SolidColor(c.lichen), modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (body.text.isEmpty()) Text(
                    "## A section\n- Term: what it means\n- A plain point\n> The one thing to remember",
                    style = Cairn.type.body.copy(fontSize = 15.sp, lineHeight = 24.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = c.ink4,
                )
                BasicTextField(
                    body, { body = TextFieldValue(it.text.take(Card.MAX_BODY), it.selection, it.composition) },
                    textStyle = Cairn.type.body.copy(fontSize = 15.sp, lineHeight = 24.sp, color = c.ink, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                    cursorBrush = SolidColor(c.lichen),
                    modifier = Modifier.fillMaxSize().focusRequester(bodyFocus),
                )
            }
        }
        // Formatting: each button starts a new line of that kind at the cursor.
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Section", c.ink2) { body = startLine(body, "## ", "Section") }
            Pill("Term: meaning", c.ink2) { body = startLine(body, "- ", "Term", ": ") }
            Pill("• Point", c.ink2) { body = startLine(body, "- ", "") }
            Pill("1. Step", c.ink2) { body = startLine(body, "${nextStep(body.text, body.selection.start)}. ", "") }
            Pill("✦ Takeaway", c.ink2) { body = startLine(body, "> ", "") }
            Pill("Bold", c.ink2) { body = wrapBold(body) }
        }
    }
}

/**
 * Starts a line with [prefix] at the cursor (on the current line if it's empty, else a new one
 * below it), then [placeholder] selected so typing replaces it, then [suffix].
 */
private fun startLine(v: TextFieldValue, prefix: String, placeholder: String, suffix: String = ""): TextFieldValue {
    val text = v.text
    val pos = v.selection.start.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', pos - 1) + 1
    val lineEnd = text.indexOf('\n', pos).let { if (it < 0) text.length else it }
    val insert = prefix + placeholder + suffix
    val (newText, at) = if (text.substring(lineStart, lineEnd).isBlank()) {
        text.replaceRange(lineStart, lineEnd, insert) to lineStart
    } else {
        text.substring(0, lineEnd) + "\n" + insert + text.substring(lineEnd) to lineEnd + 1
    }
    val selStart = at + prefix.length
    return TextFieldValue(newText, TextRange(selStart, selStart + placeholder.length))
}

private fun nextStep(text: String, pos: Int): Int {
    val before = text.substring(0, pos.coerceIn(0, text.length)).lines().lastOrNull { Regex("^\\d{1,3}[.)]\\s").containsMatchIn(it.trim()) }
    return (before?.trim()?.takeWhile(Char::isDigit)?.toIntOrNull() ?: 0) + 1
}

private fun wrapBold(v: TextFieldValue): TextFieldValue {
    val s = v.selection.min; val e = v.selection.max
    val t = v.text.substring(0, s) + "**" + v.text.substring(s, e) + "**" + v.text.substring(e)
    return TextFieldValue(t, if (s == e) TextRange(s + 2) else TextRange(s + 2, e + 2))
}

// ------------------------------------------------------------------ bits

@Composable
private fun pagePadding(): PaddingValues {
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(start = 20.dp, end = 20.dp, bottom = 48.dp + nav)
}

@Composable
private fun SectionHeader(title: String, hint: String?, color: Color = Cairn.colors.ink3) {
    Column(Modifier.padding(top = 30.dp, bottom = 6.dp)) {
        Text(title.uppercase(), style = Cairn.type.eyebrow, color = color)
        hint?.let { Text(it, style = Cairn.type.small.copy(fontWeight = FontWeight.Normal), color = Cairn.colors.ink4, modifier = Modifier.padding(top = 2.dp)) }
    }
}

@Composable
private fun Pill(text: String, color: Color, onClick: (() -> Unit)? = null) {
    val c = Cairn.colors
    Text(
        text, style = Cairn.type.small, color = color, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(c.surface2).border(1.dp, c.line2, RoundedCornerShape(99.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun CardChip(card: Card, count: Int, onClick: () -> Unit) {
    val c = Cairn.colors
    Row(
        Modifier.clip(RoundedCornerShape(CairnRadius.m)).background(c.surface2).border(1.dp, c.line2, RoundedCornerShape(CairnRadius.m))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(if (card.color != 0) c.swatch(card.color) else c.ink4, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(Reading.title(card).take(32), style = Cairn.type.bodyStrong, color = c.ink)
        if (count > 0) { Spacer(Modifier.width(6.dp)); Text("$count", style = Cairn.type.small, color = c.ink4) }
    }
}

@Composable
private fun ListRow(
    title: String,
    meta: String?,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    glyph: String? = null,
    glyphColor: Color = Cairn.colors.ink3,
    dot: Int? = null,
    done: Boolean = false,
) {
    val c = Cairn.colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(CairnRadius.m)).clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            when {
                icon != null -> Icon(icon, null, Modifier.size(18.dp), tint = c.lichen)
                glyph != null -> Text(glyph, style = Cairn.type.bodyStrong, color = glyphColor)
                dot != null -> Box(Modifier.size(7.dp).background(if (dot != 0) c.swatch(dot) else c.ink4, CircleShape))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = Cairn.type.body, color = if (done) c.ink3 else c.ink, maxLines = 3, overflow = TextOverflow.Ellipsis,
                textDecoration = if (done) TextDecoration.LineThrough else null,
            )
            if (!meta.isNullOrEmpty()) Text(meta, style = Cairn.type.small.copy(fontWeight = FontWeight.Normal), color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Root › apps" style path of where a card lives. */
private fun locationOf(g: Graph, card: Card): String =
    (listOf("Map") + g.pathTo(card.parentId).map { Reading.title(it).take(24) }).joinToString(" › ")

/** "in apps" for nested cards, null on the root canvas. */
private fun levelNameOf(g: Graph, card: Card): String? =
    card.parentId?.let { g.cards[it] }?.let { "in ${Reading.title(it).take(28)}" }
