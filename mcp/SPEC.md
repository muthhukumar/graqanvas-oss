# Canvas MCP server: spec (approved 19 Nov 2026)

**Problem.** Large restructures of a Canvas map are tedious by touch. **For:** the owner, one user, agents
on this Mac (Claude Code + opencode).

**v1 features** (acceptance check after each)
1. `login` CLI: email + password once → refresh token stored at `~/.config/canvas-mcp/config.json` (0600).
   ✔ `check` prints the uid and card count; the password is never saved.
2. Read: `overview` (levels tree, counts, capture stack), `read_level`, `get_cards`, `search`.
   ✔ Matches what the phone shows for the same level.
3. Analyse (ported from `Lenses.kt`): `trace` (hops, upstream/downstream), `find_path`, `xray`
   (foundations, hubs, cul-de-sacs, islands, loops), `outline` (Markdown, same as the app's).
   ✔ TS tests reproduce the Kotlin `DomainTest` expectations.
4. Bulk create: `create_map` takes cards with local refs + links (kind/weight/label), a target level
   and an optional anchor card; auto-layout places the new cluster in open space next to existing
   cards (Hierarchy tidy + free-spot search, ported). ✔ 30 cards + links land with no overlaps, in one batch.
5. Restructure (full app parity): edit text/role/colour/pin/done/fold; link, relink, reverse, set
   kind/weight/label, unlink; move (x/y), nest into a card, lift out a level, `nest_connected` (same
   rule as the app's Nest button); capture to the stack, deal / fan out; `tidy` a level
   (hierarchy | gravity). ✔ Each one, applied by the server, looks the same on the phone as when it's done in the app.
6. Clean up: delete cards (cascade to links, like the app) and links; `find_duplicates` (near-identical
   text) and `merge_cards` (re-points links, keeps one). ✔ `undo_last` restores everything.
7. Import/export: export JSON backup v3 / Mermaid; import a JSON backup (same `importOps` rules).
8. Agent log + undo: every write tool call = one batch. The before-state of every doc it touches is
   saved in Firestore `users/{uid}/agentLog/{batchId}` (chunked into an `items` subcollection when
   large). Tools: `list_batches`, `undo_last`, `undo(batchId)`. A doc that changed after the batch is
   skipped and reported, unless `force:true`. ✔ Create → edit on phone → undo reports the conflict.
9. Phone side (Android): listen to `agentLog`. When a new batch lands, show the toast "Claude: added 12 cards"
   with **Undo** (applies the same before-state and marks it undone) and **Show** (switch to that
   level and fly to the touched cards). ✔ Checked on the emulator by running a tool while the app is open.
10. Registration: project-scoped `.mcp.json` in `graqanvas` + an `opencode.json` `mcp` entry (local stdio).
    ✔ Both clients list the tools.

**Non-goals (v1):** HTTP/Docker transport; multi-user; images/Markdown in cards; moving the phone's
camera without a batch; adding agent batches to the phone's own undo stack; AI inside the server.

**Key flows**
1. *Outline → map:* agent reads `overview` → `create_map` with 25 cards + links under card X →
   phone toasts "Claude added 25 cards" → Show flies there.
2. *Restructure:* `xray` → `nest_connected` on each hub → `tidy` the level → if the result is bad, `undo_last`.
3. *Clean up:* `find_duplicates` → `merge_cards` per pair → `delete_cards` for orphans.

**Data**
- Existing: `users/{uid}/cards/{id}`, `edges/{id}`. Exactly the fields `CanvasRepository.toMap()` writes
  (text,x,y,w,h,color,createdAt,updatedAt,parentId,role,pinnedMass,folded,done,status; from,to,createdAt,
  kind,weight,label). New card height is estimated from its text; the phone measures it and writes the real size back.
- New: `users/{uid}/agentLog/{batchId}` {createdAt, agent ("claude-code"|"opencode"), tool, summary,
  counts, level, cardIds (≤200), undone, undoneAt} + `items/{n}` {before: [{col,id,data|null}]}.
- `firestore.rules`: add `agentLog` (owner-only). Deploy the rules on this branch with your OK, because the
  validated card/edge rules go live with them.

**Constraints & decisions**
- TypeScript, `@modelcontextprotocol/sdk`, zod, Node ≥ 20 (your rule). Lives in `graqanvas/mcp/`.
- Copy Northstar's approach: Firestore REST signed in *as you* (`~/workspace/northstar/mcp/src/firestore.ts`,
  `config.ts`, the `login`/`check` CLI). No service account, so `firestore.rules` applies to the server's writes too.
  The API key and project come from `android/app/google-services.json`.
- Port the domain logic from Kotlin rather than reinventing it, so the agent's results match the app:
  `domain/Model.kt` (scene, branchOf, descendantsOf, pathTo), `Layout.kt`, `ForceLayout.kt`
  (gravity, separate, freeSpots), `Lenses.kt`, `Export.kt`, `Ops.kt` (inverseOf). Port the
  `DomainTest.kt` cases as TS tests so drift shows up.
- Writes are committed in Firestore batches of up to 450 (same as the app), and the agentLog doc goes in the
  first batch.
- Stdio only, so nothing listens on the network.

**Open questions:** none blocking. Similarity threshold for `find_duplicates` (default: normalised
text equal, or token Jaccard ≥ 0.8).

**Suggested first milestone:** login + read/analyse tools (features 1–3, 10). Safe, because nothing is written.
