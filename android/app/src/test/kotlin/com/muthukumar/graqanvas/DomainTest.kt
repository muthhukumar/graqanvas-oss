package com.muthukumar.graqanvas

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.muthukumar.graqanvas.canvas.Camera
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.ForceLayout
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Lenses
import com.muthukumar.graqanvas.domain.Role
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Export
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Layout
import com.muthukumar.graqanvas.domain.Op
import com.muthukumar.graqanvas.domain.UndoStack
import com.muthukumar.graqanvas.domain.applying
import com.muthukumar.graqanvas.domain.distanceTo
import com.muthukumar.graqanvas.domain.edgeCurve
import com.muthukumar.graqanvas.domain.inverseOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainTest {
    private fun card(id: String, x: Float = 0f, y: Float = 0f, text: String = id) = Card(id, text, x, y, 160f, 48f)
    private fun graph(vararg cards: Card, edges: List<Pair<String, String>> = emptyList()) = Graph(
        cards.associateBy { it.id },
        edges.mapIndexed { i, (a, b) -> Edge("e$i", a, b) }.associateBy { it.id },
    )

    @Test fun inverseRestoresOriginalGraph() {
        val g = graph(card("a"), card("b", 300f), edges = listOf("a" to "b"))
        val ops = listOf(Op.DeleteEdge("e0"), Op.DeleteCard("a"), Op.PutCard(card("c", 50f)), Op.PutCard(card("b", 999f)))
        val after = g.applying(ops)
        assertEquals(g, after.applying(g.inverseOf(ops)))
    }

    @Test fun undoStackRedoAndDiscard() {
        val s = UndoStack()
        s.push(UndoStack.Entry("Add card", emptyList(), emptyList()))
        assertTrue(s.discardLast("Add card"))
        assertFalse(s.canUndo); assertFalse(s.canRedo)
        s.push(UndoStack.Entry("Move", emptyList(), emptyList()))
        assertEquals("Move", s.popUndo()!!.label)
        assertTrue(s.canRedo)
        assertEquals("Move", s.popRedo()!!.label)
    }

    @Test fun layoutHasNoOverlapsAndFlowsLeftToRight() {
        val g = graph(card("a", 500f, 500f), card("b", 0f, 0f), card("c", 10f, 10f), card("d", 20f, 900f), card("lonely", -300f, 40f),
            edges = listOf("a" to "b", "a" to "c", "b" to "d", "c" to "d", "d" to "a")) // includes a cycle
        val pos = Layout.tidy(g)
        assertEquals(g.cards.keys, pos.keys)
        val rects = pos.map { (id, p) -> id to Rect(p.x, p.y, p.x + 160f, p.y + 48f) }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertFalse("${rects[i].first} overlaps ${rects[j].first}", rects[i].second.overlaps(rects[j].second))
        }
        // With the cycle removed, every arrow points right.
        val dag = graph(card("a", 500f, 500f), card("b"), card("c", 10f, 10f), card("d", 20f, 900f), edges = listOf("a" to "b", "a" to "c", "b" to "d", "c" to "d"))
        val p = Layout.tidy(dag)
        for (e in dag.edges.values) assertTrue("${e.from}→${e.to}", p.getValue(e.from).x < p.getValue(e.to).x)
    }

    @Test fun edgeCurveLeavesFacingSides() {
        val a = Rect(0f, 0f, 100f, 40f); val b = Rect(300f, 0f, 400f, 40f)
        val c = edgeCurve(a, b)
        assertEquals(Offset(100f, 20f), c.start)
        assertEquals(Offset(300f, 20f), c.end)
        assertTrue(c.distanceTo(Offset(200f, 20f)) < 1f)
        assertTrue(c.distanceTo(Offset(200f, 80f)) > 30f)
    }

    @Test fun jsonRoundTripAndImportRemapsIds() {
        val g = graph(card("a", text = "Hello \"world\""), card("b", 300f), edges = listOf("a" to "b"))
        val back = Export.fromJson(Export.toJson(g))
        assertEquals(g.cards, back.cards)
        assertEquals(1, back.edges.size)
        var n = 0
        val ops = Export.importOps(g, back, { "new${n++}" }, 0L)
        val cardOps = ops.filterIsInstance<Op.PutCard>()
        assertTrue(cardOps.all { it.card.id.startsWith("new") && it.card.x >= 460f })
        val edge = ops.filterIsInstance<Op.PutEdge>().single().edge
        assertTrue(edge.from in cardOps.map { it.card.id } && edge.to in cardOps.map { it.card.id })
    }

    @Test fun mermaidEscapesLabels() {
        val g = graph(card("a", text = "Say \"hi\"\nthen <go>"), card("b", 300f, text = "B"), edges = listOf("a" to "b"))
        assertEquals("graph LR\n    n1[\"Say #quot;hi#quot;<br/>then #lt;go#gt;\"]\n    n2[\"B\"]\n    n1 --> n2\n", Export.toMermaid(g))
    }

    @Test fun cameraZoomKeepsFocusFixed() {
        val cam = Camera(Offset(100f, 50f), 1f)
        val focus = Offset(400f, 300f)
        val world = cam.toWorld(focus, 2f)
        val z = cam.zoomedAround(focus, 2.5f)
        val back = z.toScreen(world, 2f)
        assertEquals(focus.x, back.x, 0.01f); assertEquals(focus.y, back.y, 0.01f)
    }

    // ------------------------------------------------------------------ v2

    private fun g2(cards: List<Card>, edges: List<Edge>) = Graph(cards.associateBy { it.id }, edges.associateBy { it.id })
    private fun e(id: String, a: String, b: String, kind: Kind = Kind.Flows, w: Int = 1) = Edge(id, a, b, kind = kind, weight = w)

    @Test fun massGrowsWithConnectionsAndPins() {
        val g = g2(listOf(card("hub"), card("a"), card("b"), card("c"), card("lone"), card("pinned").copy(pinnedMass = 2)),
            listOf(e("1", "hub", "a", w = 3), e("2", "hub", "b"), e("3", "c", "hub")))
        val m = Lenses.mass(g)
        assertTrue(m.getValue("hub") > m.getValue("a"))
        assertEquals(0f, m.getValue("lone"), 0.001f)
        assertEquals(0.4f, m.getValue("pinned"), 0.001f)
        assertTrue(m.values.all { it in 0f..1f })
    }

    @Test fun traceRespectsHopsAndTreatsAssociatesAsMutual() {
        val g = g2(listOf("a", "b", "c", "d", "e", "f", "x", "friend").map { card(it) },
            listOf(e("1", "a", "b"), e("2", "b", "c"), e("3", "c", "d"), e("4", "d", "e"), e("5", "e", "f"), e("6", "friend", "d", Kind.Associates)))
        val t = Lenses.trace(g, "d")
        assertEquals(mapOf("c" to 1, "b" to 2, "a" to 3), t.upstream)
        assertEquals(mapOf("e" to 1, "f" to 2), t.downstream)
        assertEquals(setOf("friend"), t.associated)
        assertFalse("x" in t.all)
        assertEquals(mapOf("c" to 1), Lenses.trace(g, "d", hops = 1).upstream)
        assertEquals(setOf("a", "b", "c"), Lenses.trace(g, "d", hops = null).upstream.keys)
    }

    @Test fun pathfinderPrefersDirectedThenFallsBackAndReportsLoops() {
        val g = g2(listOf("a", "b", "c", "d", "z").map { card(it) },
            listOf(e("1", "a", "b"), e("2", "b", "c"), e("3", "c", "a"), e("4", "c", "d"), e("5", "z", "d")))
        val p = Lenses.path(g, "a", "d")!!
        assertEquals(listOf("a", "b", "c", "d"), p.cards)
        assertTrue(p.directed)
        assertEquals(setOf("a", "b", "c"), p.loopCards)
        assertEquals(listOf("a", "b", "c", "d"), Lenses.path(g, "d", "a")!!.cards) // falls back to the forward direction
        val q = Lenses.path(g, "a", "z")!! // only reachable against the arrows
        assertFalse(q.directed)
        assertEquals("z", q.cards.last())
        assertEquals(null, Lenses.path(g2(listOf(card("p"), card("q")), emptyList()), "p", "q"))
    }

    @Test fun xrayFindsFoundationsHubsSinksAndIslands() {
        val g = g2(listOf("premise", "m1", "m2", "hub", "out1", "out2", "lone", "pairA", "pairB").map { card(it) },
            listOf(
                e("1", "premise", "m1"), e("2", "premise", "m2"), e("3", "m1", "hub"), e("4", "m2", "hub"),
                e("5", "hub", "out1"), e("6", "hub", "out2"), e("7", "pairA", "pairB", Kind.Associates),
            ))
        val x = Lenses.xray(g)
        assertEquals(setOf("premise"), x.foundations) // hub has arrows in, so it isn't a foundation
        assertEquals("hub", x.hubs.first())
        assertEquals(setOf("out1", "out2"), x.sinks) // the associates pair has no direction, so no sink
        assertEquals(setOf("lone", "pairA", "pairB"), x.islands)
    }

    @Test fun regionsAreClustersOfThreeNamedByTheirHeaviestCard() {
        val g = g2(listOf("hub", "a", "b", "c", "x", "y").map { card(it) },
            listOf(e("1", "hub", "a"), e("2", "hub", "b"), e("3", "c", "hub"), e("4", "x", "y")))
        val r = Lenses.regions(g)
        assertEquals(1, r.size)
        assertEquals("hub", r.single().hub)
        assertEquals(setOf("hub", "a", "b", "c"), r.single().cards)
    }

    @Test fun foldHidesOnlyTheExclusiveBranch() {
        // root → a → b; a → shared ← other. Folding root hides a and b, but not "shared" (other still feeds it).
        val g = g2(listOf(card("root").copy(folded = true), card("a"), card("b"), card("shared"), card("other")),
            listOf(e("1", "root", "a"), e("2", "a", "b"), e("3", "a", "shared"), e("4", "other", "shared")))
        assertEquals(setOf("a", "b"), g.branchOf("root"))
        assertEquals(setOf("root", "shared", "other"), g.scene(null).cards.keys)
        assertTrue(g.scene(null).edges.values.none { it.from == "a" || it.to == "a" })
    }

    @Test fun scenesSplitLevelsAndExcludeTheStack() {
        val g = g2(
            listOf(card("root"), card("child").copy(parentId = "root"), card("grand").copy(parentId = "child"), card("captured").copy(parked = true)),
            listOf(Edge("e1", "root", "child"), Edge("e2", "child", "grand")),
        )
        assertEquals(setOf("root"), g.scene(null).cards.keys)
        assertTrue(g.scene(null).edges.isEmpty())
        assertEquals(setOf("child"), g.scene("root").cards.keys)
        assertEquals(listOf("root", "child"), g.pathTo("child").map { it.id })
        assertEquals(setOf("root", "child", "grand"), g.descendantsOf("root"))
        assertEquals(listOf("captured"), g.parked.map { it.id })
    }

    @Test fun outlineRunsFromFoundationsToInsightsAndActions() {
        val g = g2(
            listOf(
                card("p", 0f, 0f, "Users churn"), card("q", 0f, 100f, "Why now?").copy(role = Role.Question),
                card("s", 0f, 200f, "Pricing changed"), card("i", 0f, 300f, "Price is the lever").copy(role = Role.Insight),
                card("act", 0f, 400f, "Test a cheaper tier").copy(role = Role.Action, done = true),
            ),
            listOf(e("1", "p", "q"), e("2", "s", "q", Kind.Supports), e("3", "q", "i"), e("4", "i", "act")),
        )
        val md = Lenses.outline(g, g.cards.keys, "Churn")
        assertEquals(
            "# Churn\n\n- Users churn\n  - **?** Why now?\n- Pricing changed\n  - ↩ see “Why now?”\n\n## Insights\n- ✦ Price is the lever\n\n## Actions\n- [x] Test a cheaper tier\n",
            md,
        )
    }

    @Test fun gravityLayoutHasNoOverlapsHubCentredIslandsOutside() {
        val hub = card("hub", 900f, 900f)
        val spokes = (1..6).map { card("s$it", it * 37f, it * 53f) }
        val g = g2(listOf(hub) + spokes + card("alone", 5f, 5f), spokes.map { e("e${it.id}", "hub", it.id, w = 2) })
        val pos = ForceLayout.gravity(g)
        assertEquals(g.cards.keys, pos.keys)
        val rects = pos.map { (id, p) -> id to Rect(p.x, p.y, p.x + 160f, p.y + 48f) }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertFalse("${rects[i].first} overlaps ${rects[j].first}", rects[i].second.overlaps(rects[j].second))
        }
        val connected = rects.filter { it.first != "alone" }.map { it.second.center }
        val centroid = connected.reduce { a, b -> a + b } / connected.size.toFloat()
        val hubD = (rects.first { it.first == "hub" }.second.center - centroid).getDistance()
        assertTrue(spokes.all { s -> (rects.first { it.first == s.id }.second.center - centroid).getDistance() > hubD })
        val aloneD = (rects.first { it.first == "alone" }.second.center - centroid).getDistance()
        assertTrue(connected.all { (it - centroid).getDistance() < aloneD })
    }

    @Test fun conflictsSettleFurtherApartThanSupports() {
        fun gap(kind: Kind): Float {
            val g = g2(listOf(card("a", 0f, 0f), card("b", 300f, 0f), card("c", 150f, 200f)),
                listOf(e("1", "a", "b", kind), e("2", "a", "c"), e("3", "b", "c")))
            val p = ForceLayout.gravity(g)
            return (p.getValue("a") - p.getValue("b")).getDistance()
        }
        assertTrue(gap(Kind.Conflicts) > gap(Kind.Supports))
    }

    @Test fun freeSpotsAvoidOccupiedSpace() {
        val occupied = listOf(Rect(-100f, -40f, 100f, 40f))
        val spots = ForceLayout.freeSpots(occupied, List(5) { androidx.compose.ui.geometry.Size(160f, 48f) }, Offset.Zero)
        val placed = spots.map { Rect(it, androidx.compose.ui.geometry.Size(160f, 48f)) }
        for (r in placed) assertFalse(r.overlaps(occupied[0]))
        for (i in placed.indices) for (j in i + 1 until placed.size) assertFalse(placed[i].overlaps(placed[j]))
    }

    @Test fun newFieldsSurviveJsonAndOlderBackupsMapOver() {
        val g = g2(
            listOf(card("a").copy(role = Role.Action, done = true, pinnedMass = 2, folded = true), card("b").copy(parentId = "a", parked = true)),
            listOf(Edge("e", "a", "b", kind = Kind.Conflicts, weight = 3, label = "vs")),
        )
        val back = Export.fromJson(Export.toJson(g))
        assertEquals(g.cards, back.cards)
        assertEquals(g.edges, back.edges)
        // A Synapse-build backup: polarity/tag/status map onto kind/label/parked.
        val synapse = """{"app":"graqanvas","version":2,"cards":[{"id":"x","text":"x","x":0,"y":0,"w":160,"h":48,"status":"parked","energy":-2},{"id":"y","text":"y","x":0,"y":0,"w":160,"h":48}],
            "edges":[{"id":"e1","from":"x","to":"y","polarity":"relieves","weight":2,"tag":"blocks"},{"id":"e2","from":"y","to":"x","polarity":"amplifies"}]}"""
        val old = Export.fromJson(synapse)
        assertTrue(old.cards.getValue("x").parked)
        assertEquals(Kind.Conflicts, old.edges.getValue("e1").kind); assertEquals("blocks", old.edges.getValue("e1").label)
        assertEquals(Kind.Flows, old.edges.getValue("e2").kind)
        val v1 = """{"app":"graqanvas","version":1,"cards":[{"id":"x","text":"hi","x":0,"y":0,"w":160,"h":48}],"edges":[]}"""
        assertEquals(Role.Note, Export.fromJson(v1).cards.getValue("x").role)
        var n = 0
        val ops = Export.importOps(Graph(), g, { "n${n++}" }, 0L).filterIsInstance<Op.PutCard>().associate { it.card.text to it.card }
        assertEquals(ops.getValue("a").id, ops.getValue("b").parentId)
    }

    @Test fun parentCyclesInABackupAreBroken() {
        val bad = """{"app":"graqanvas","cards":[{"id":"a","text":"a","x":0,"y":0,"w":1,"h":1,"parentId":"b"},{"id":"b","text":"b","x":0,"y":0,"w":1,"h":1,"parentId":"a"}],"edges":[]}"""
        assertTrue(Export.fromJson(bad).cards.values.any { it.parentId == null })
    }

    @Test fun mermaidStylesEachKind() {
        val g = g2(listOf(card("a"), card("b", 300f), card("c", 600f), card("d", 900f).copy(role = Role.Question)),
            listOf(e("1", "a", "b", Kind.Supports, 3).copy(label = "because"), e("2", "b", "c", Kind.Conflicts), e("3", "c", "d", Kind.Associates)))
        val m = Export.toMermaid(g)
        assertTrue(m, m.contains("n1 ==o|\"because\"| n2"))
        assertTrue(m, m.contains("n2 -.-x n3"))
        assertTrue(m, m.contains("n3 -.- n4"))
        assertTrue(m, m.contains("n4[\"? d\"]"))
    }

    @Test fun labelsAreOneOrTwoShortWords() {
        assertEquals("because of", Edge.cleanLabel("  because   of  this "))
        assertEquals("requires", Edge.cleanLabel("requires"))
        assertEquals(null, Edge.cleanLabel("   "))
        assertEquals(20, Edge.cleanLabel("abcdefghijklmnopqrstuvwxyz")!!.length)
    }

    @Test fun sceneWithHubShowsTheParentAndItsLinksToThisLevel() {
        val apps = card("apps", 500f, 500f)
        val a = card("a", 0f, 0f).copy(parentId = "apps")
        val b = card("b", 0f, 200f).copy(parentId = "apps")
        val elsewhere = card("x", 900f, 900f)
        val g = graph(apps, a, b, elsewhere, edges = listOf("apps" to "a", "b" to "apps", "a" to "x", "a" to "b"))

        val root = g.sceneWithHub(null)
        assertEquals(setOf("apps", "x"), root.cards.keys) // no hub on the root level

        val inside = g.sceneWithHub("apps")
        assertEquals(setOf("apps", "a", "b"), inside.cards.keys)
        assertEquals(3, inside.edges.size) // apps→a, b→apps, a→b; a→x stays a tether
        // Never placed: left of this level's cards, vertically centred on them; the parent itself doesn't move.
        val hub = inside.cards.getValue("apps")
        assertTrue(hub.x + hub.w < 0f)
        assertEquals(500f, g.cards.getValue("apps").x)

        val placed = g.copy(cards = g.cards + ("apps" to apps.copy(innerX = -48f, innerY = 96f)))
        val moved = placed.sceneWithHub("apps").cards.getValue("apps")
        assertEquals(-48f, moved.x); assertEquals(96f, moved.y)
    }

    @Test fun hubPositionSurvivesJsonRoundTrip() {
        val g = graph(card("apps").copy(innerX = 12f, innerY = -24f), card("a").copy(parentId = "apps"))
        val back = Export.fromJson(Export.toJson(g))
        assertEquals(12f, back.cards.getValue("apps").innerX)
        assertEquals(-24f, back.cards.getValue("apps").innerY)
    }
}
