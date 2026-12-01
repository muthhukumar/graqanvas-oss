package com.muthukumar.graqanvas

import com.muthukumar.graqanvas.domain.AgentLog
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Export
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.Page
import com.muthukumar.graqanvas.domain.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTest {
    private fun card(id: String, y: Float = 0f, parent: String? = null, body: String? = null) = Card(id, id, 0f, y, parentId = parent, body = body)
    private fun g(cards: List<Card>, vararg edges: Edge) = Graph(cards.associateBy { it.id }, edges.associateBy { it.id })
    private fun e(id: String, from: String, to: String, kind: Kind = Kind.Flows, label: String? = null) = Edge(id, from, to, kind = kind, label = label)

    @Test fun pageParsesSectionsEntriesBulletsCallouts() {
        val body = """
            ## How the market works
            - Shares: tiny pieces of a company
            - **Stock market** — where shares trade
            - a plain point, with a comma: not a term because it's long and has punctuation.
              - nested
            1. first
            2. second
            > Don't panic-sell
            > lock in nothing

            > separate callout
            Some **bold** prose
            that continues.
        """.trimIndent()
        val b = Page.parse(body)
        assertEquals(Page.Heading("How the market works", 2), b[0])
        assertEquals(Page.Entry("Shares", "tiny pieces of a company"), b[1])
        assertEquals(Page.Entry("Stock market", "where shares trade"), b[2])
        assertTrue(b[3] is Page.Bullet)
        assertEquals(Page.Bullet("nested", 1), b[4])
        assertEquals(Page.Step(1, "first"), b[5])
        assertEquals(Page.Callout("Don't panic-sell\nlock in nothing"), b[7])
        assertEquals(Page.Callout("separate callout"), b[8])
        assertEquals(Page.Paragraph("Some **bold** prose\nthat continues."), b[9])
        assertEquals(listOf("Some " to false, "bold" to true, " prose" to false), Page.inline("Some **bold** prose"))
        assertEquals("6 entries", Page.summary(body))
        assertEquals("2 sections · 2 entries", Page.summary("# A\n- x: y\n# B\n- z"))
    }

    @Test fun bodySurvivesBackupAndAgentLog() {
        val graph = g(listOf(card("p", body = "## A\n- x: y"), card("q")))
        val back = Export.fromJson(Export.toJson(graph))
        assertEquals("## A\n- x: y", back.cards.getValue("p").body)
        assertEquals(null, back.cards.getValue("q").body)
        val json = """[{"col":"cards","id":"p","before":null,"after":{"id":"p","text":"P","body":"- a: b"}}]"""
        assertEquals("- a: b", (AgentLog.parseEntries(json).single() as AgentLog.Entry.CardEntry).after?.body)
    }

    @Test fun linksArePhrasedFromTheReadersSideAndSkipStructure() {
        val graph = g(
            listOf(card("a"), card("b"), card("c"), card("d"), card("box"), card("kid", parent = "box")),
            e("1", "a", "b", label = "causes"), e("2", "c", "b", Kind.Supports), e("3", "b", "d", Kind.Conflicts), e("4", "b", "box", Kind.Associates),
            e("5", "box", "kid"),
        )
        val rel = Reading.links(graph, "b").associate { (r, ls) -> r to ls.map { it.other.id } }
        assertEquals(mapOf(
            Reading.Relation.Because to listOf("a"), Reading.Relation.HelpedBy to listOf("c"),
            Reading.Relation.Counters to listOf("d"), Reading.Relation.Related to listOf("box"),
        ), rel)
        assertTrue(Reading.links(graph, "kid").isEmpty()) // its link to the card it lives in is structure
    }

    @Test fun insideFollowsTheChainFromWhereTheParentPoints() {
        // box → s1 → s2 → s3, plus side cards: calm ⊸ s3, fees ⊣ s3. calm and fees have no arrows in.
        val kids = listOf("s1" to 300f, "s2" to 200f, "s3" to 100f, "fees" to 0f, "calm" to 50f).map { (id, y) -> card(id, y, parent = "box") }
        val graph = g(
            kids + card("box"),
            e("0", "box", "s1"), e("1", "s1", "s2"), e("2", "s2", "s3"), e("3", "calm", "s3", Kind.Supports), e("4", "fees", "s3", Kind.Conflicts),
        )
        val order = Reading.inside(graph, "box").map { it.card.id }
        assertEquals("s1", order.first())
        assertEquals(listOf("s1", "s2"), order.take(2))
        assertEquals("s3", order.last()) // everything that feeds it comes first
        assertEquals(5, order.size)
    }

    @Test fun threadsExpandEachCardOnceAtItsShallowestPlace() {
        // me → work → stress, me → money → stress, stress → eat → stress (a loop), lone card.
        val graph = g(
            listOf(card("me"), card("work", 1f), card("money", 2f), card("stress"), card("eat"), card("lone"), card("push"), card("fear")),
            e("1", "me", "work"), e("2", "me", "money"), e("3", "work", "stress"), e("4", "money", "stress"),
            e("5", "stress", "eat"), e("6", "eat", "stress"), e("7", "push", "fear", Kind.Conflicts),
        )
        val t = Reading.threads(graph, null)
        val me = t.foundations.single()
        assertEquals("me", me.card.id)
        val work = me.children.first { it.card.id == "work" }
        val money = me.children.first { it.card.id == "money" }
        assertTrue(!work.children.single().repeat) // stress is expanded under work…
        assertTrue(money.children.single().repeat) // …and only pointed at from money
        assertTrue(work.children.single().children.single().children.single().repeat) // eat → stress loops back as a pointer
        assertEquals(listOf("push"), t.threads.map { it.card.id })
        assertEquals(listOf("lone"), t.loose.map { it.id })
    }

    @Test fun landingsAreWhereManyArrowsEnd() {
        val graph = g(listOf(card("a"), card("b"), card("c"), card("x")), e("1", "a", "x"), e("2", "b", "x"), e("3", "c", "x", Kind.Supports))
        assertEquals(listOf("x" to 3), Reading.landings(graph, null).map { it.card.id to it.from.size })
    }
}
