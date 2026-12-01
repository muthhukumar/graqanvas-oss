# Canvas (repo: graqanvas): spec

**Problem.** Thinking in connected notes on a phone. Other tools bury the canvas under chrome. Canvas is one
infinite canvas and nothing else, synced through Firebase. **For:** the owner, single user.
**Design language:** Cairn (`~/workspace/cairn/src/app.css`): slate/paper, lichen accent, serif display, topo lines.
(It switched from Northstar to Cairn on 18 Nov 2026 at the owner's request.)

## v1 features (acceptance)
1. Infinite canvas: pinch zoom 10–400%, drag to pan, topographic contour background. Stays smooth with 200 cards.
2. Double-tap empty space → a card drops in with the keyboard open; the card grows to fit its text.
3. Double-tap a card to edit it, drag to move it (lift, haptic, snaps on drop), delete from the bar. Deleting cascades to edges.
4. Select a card → a lichen handle appears → drag it to another card → A → B. Duplicates are rejected with a shake.
5. Curved Bézier arrows; tap one to select it; reverse or delete it. Arrows follow while cards are dragged.
6. Long-press empty space and drag → selection box; selected cards move together; long-press a card to toggle it in the selection.
7. Six card colours (stone, lichen, amber, rose, sky, dark stone), cross-faded.
8. Undo/redo for every change (two-finger tap / three-finger tap / menu), with a toast.
9. Tidy: a layered left→right layout, unconnected cards in a grid, animated, one undo.
10. Export PNG / JSON backup / Mermaid via the share sheet; import a JSON backup.
11. Search (the camera flies to the card), fit to screen, light/dark follow the system.
12. Firebase email/password sign-in once; Firestore offline cache with live sync.

**Non-goals (v1):** multiple boards, Markdown or images in cards, edge labels, collaboration, tablet/desktop.

## v2.0 (18 Nov 2026, branch `v2-spec-b`): depth, connection semantics & graph synthesis
Replaces the "Synapse" v2 on `main` (energy, stress, radar, snapshots are gone here).
13. Capture dock: a "Capture" pill (tap or swipe up) opens a rapid-entry bar; Enter drops each thought into a
    stack bottom-left and keeps the input open (🎤 via the system recogniser too). Drag a stacked card sideways
    onto the board to deal it, or "Fan out" to place them all in open space.
14. Semantic edges: `flows` (solid →), `supports` (lichen ⊸), `conflicts` (amber dashed ⊣), `associates`
    (dotted, no head). Tap a selected edge again to cycle; or the 4-way toggle. Weight 1x/2x/3x (stroke + layout
    pull). Micro-label: 1–2 words, ≤20 chars, on a pill.
15. Mass (0..1) from weighted connections + manual pin (0–2): 1.0×–1.3× scale, deeper shadow, parallax drift.
    Dive into any card: pinch past 250% on it or tap its portal badge; breadcrumb / pinch out to surface; drop
    cards on a portal to move them inside; cross-level connections are portal tethers at the screen edge.
    Constellation view: below 35% zoom card text fades and clusters of 3+ become translucent topographic regions
    named after their heaviest card (fully on at 25%).
16. Roles: note / question `?` / insight `✦` / action `☐`/`☑` (tap the glyph to tick), cycled from the bar.
    Fold: collapses a card's downstream branch into it (`folded: true`, "+N" badge); cards still fed from
    outside the branch stay visible. Nothing is deleted.
17. Lenses: Trace (1/2/3/∞ hops, upstream amber, downstream sky, associates "related"); Pathfinder (two selected
    cards → shortest directed chain, else ignoring direction, plus loops on the way); Structural X-Ray
    (foundations, hubs, cul-de-sacs, islands).
18. Hierarchy tidy (v1 layered) and Gravity tidy (force-directed; weight pulls, conflicts sit apart, hubs central).
19. Outline export: the trace, path, selection or whole level as Markdown, foundations first, Insights and
    Actions collected at the end, via the share sheet (bar button or menu).

Deviations: Capture opens from a pill (Android's home gesture owns the bottom edge); dealing a card is a
sideways drag (vertical drags scroll the stack); the stack is stored as `status: "parked"` and actions keep a
`done` flag, both beyond the pasted schema.

## Canvas MCP server (19 Nov 2026)
20. `mcp/`: a TypeScript stdio MCP server (spec: `mcp/SPEC.md`) for agents to read and edit the map; every write is a
    logged, undoable batch in `users/{uid}/agentLog`. The app shows new batches with Show / Undo.

## Read mode and page cards (23 Nov 2026)
21. Read mode (book button top right, menu "Read the map", or Read in the card bar): the map as pages. Home: "Start here"
    (foundations and the areas they open onto), "Where things land" (cards 3+ arrows end in), Threads (a collapsible
    outline from the foundations; each card expanded once, elsewhere a ↗ pointer), other threads, pages and notebooks,
    insights, actions, questions, loose cards. A card's page: its text, its page body, what's inside it (in arrow
    order as a numbered lesson when linked), and every connection as "Because of / Leads to / Helped by / Helps /
    Pushed back by / Pushes back on / Related" with labels. Tap to move, back to return, "Show on canvas" to fly there.
22. Page cards: `body` holds long-form notes in light Markdown (`## Section`, `- Term: meaning`, `- bullet`, `1. step`,
    `> callout`, `**bold**`); `text` stays the short title. On the canvas a page shows its title and "2 sections ·
    10 entries"; double-tap opens it in the reader; the page editor (title + body, formatting buttons) writes both.
    The MCP server reads and writes `body` (create_map, update_cards; get_cards/read_level show it; search covers it).

## Data
Firestore project `graqanvas`: `users/{uid}/cards/{id}` {text,x,y,w,h,color,createdAt,updatedAt, v2: parentId,role,pinnedMass,folded,done,status, body},
`users/{uid}/edges/{id}` {from,to,createdAt, v2: kind,weight,label}, `users/{uid}/meta/camera` {cx,cy,scale, v2: activeParentId,activeLens}, `users/{uid}/agentLog/{id}` (+ `items/{n}`) for agent batches.
Synapse-build fields are read on the way in (polarity relieves → conflicts, else flows; tag → label). JSON backup v3 (v1/v2 import). Rules: `firestore.rules` (owner-only + validation).
