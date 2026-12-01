package com.muthukumar.graqanvas

import com.muthukumar.graqanvas.domain.AgentLog
import com.muthukumar.graqanvas.domain.Card
import com.muthukumar.graqanvas.domain.Edge
import com.muthukumar.graqanvas.domain.Graph
import com.muthukumar.graqanvas.domain.Kind
import com.muthukumar.graqanvas.domain.applying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's undo of an agent batch must match the server's `undoOps` (mcp/src/store.ts). */
class AgentLogTest {
    // Entries exactly as the MCP server writes them (JSON of its Card/Edge objects).
    private val entries = """[
      {"col":"cards","id":"new1","before":null,"after":{"id":"new1","text":"New A","x":0,"y":0,"w":160,"h":48,"color":0,"createdAt":1,"parentId":null,"role":"note","pinnedMass":0,"folded":false,"parked":false,"done":false}},
      {"col":"cards","id":"new2","before":null,"after":{"id":"new2","text":"New B","x":300,"y":0,"w":160,"h":48,"color":0,"createdAt":1,"parentId":null,"role":"insight","pinnedMass":0,"folded":false,"parked":false,"done":false}},
      {"col":"edges","id":"e1","before":null,"after":{"id":"e1","from":"new1","to":"new2","createdAt":1,"kind":"supports","weight":2,"label":"so"}},
      {"col":"cards","id":"old","before":{"id":"old","text":"Before","x":0,"y":100,"w":160,"h":48,"color":0,"createdAt":0,"parentId":null,"role":"note","pinnedMass":0,"folded":false,"parked":false,"done":false},
                                "after":{"id":"old","text":"After","x":0,"y":100,"w":160,"h":48,"color":0,"createdAt":0,"parentId":null,"role":"note","pinnedMass":0,"folded":false,"parked":false,"done":false}}
    ]"""

    private val graph = Graph(
        listOf(
            Card("new1", "New A", 0f, 0f, 133f, 61f, createdAt = 1), // re-measured by the phone: not a change
            Card("new2", "New B", 999f, 0f, createdAt = 1, role = com.muthukumar.graqanvas.domain.Role.Insight), // moved by the user
            Card("old", "After", 0f, 100f),
        ).associateBy { it.id },
        listOf(Edge("e1", "new1", "new2", 1, Kind.Supports, 2, "so")).associateBy { it.id },
    )

    @Test fun parsesServerEntries() {
        val e = AgentLog.parseEntries(entries)
        assertEquals(4, e.size)
        val edge = (e[2] as AgentLog.Entry.EdgeEntry).after!!
        assertEquals(Kind.Supports, edge.kind); assertEquals(2, edge.weight); assertEquals("so", edge.label)
    }

    @Test fun undoSkipsWhatTheUserChanged() {
        val u = AgentLog.undoOps(graph, AgentLog.parseEntries(entries))
        assertEquals(1, u.conflicts) // new2 was moved
        val after = graph.applying(u.ops)
        assertFalse("new1" in after.cards)
        assertTrue("new2" in after.cards)
        assertFalse("e1" in after.edges)
        assertEquals("Before", after.cards.getValue("old").text)
    }

    @Test fun forceRevertsEverything() {
        val after = graph.applying(AgentLog.undoOps(graph, AgentLog.parseEntries(entries), force = true).ops)
        assertEquals(setOf("old"), after.cards.keys)
        assertTrue(after.edges.isEmpty())
    }
}
