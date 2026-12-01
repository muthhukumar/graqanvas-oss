# canvas-mcp

Your Canvas map as an MCP server, so an agent (Claude Code, opencode) can read it and make large
edits: build maps from an outline, restructure levels, re-link, tidy, clean up. It signs in **as
you** and talks to Firestore over REST, so `firestore.rules` checks every write, the same as it does for the phone. There's no service account. Spec: [SPEC.md](SPEC.md).

## Setup

```sh
cd mcp && npm ci && npm run build
node dist/cli.js login     # email + password once; stores only a refresh token (~/.config/canvas-mcp/config.json, 0600)
node dist/cli.js check     # who you are, card/link counts, recent agent batches
node dist/cli.js smoke     # adds a scratch card with 5 linked cards, reads back, undoes, verifies
```

The API key and project id come from `android/app/google-services.json`.
Registered for this repo in `.mcp.json` (Claude Code, `CANVAS_AGENT=claude-code`) and `opencode.json`
(`CANVAS_AGENT=opencode`); the agent name is what the phone shows.

## Tools

- **Read:** `overview`, `read_level`, `get_cards`, `search`
- **Analyse** (same algorithms as the app): `trace`, `find_path`, `xray`, `outline`, `export` (JSON backup / Mermaid), `find_duplicates`
- **Write:** `create_map` (many cards and links at once, with auto-layout), `update_cards`, `move_cards`, `link`, `update_links`,
  `unlink`, `nest`, `lift_out`, `nest_connected`, `tidy`, `deal`, `duplicate_cards`, `merge_cards`, `delete_cards`, `import_backup`
- **Batches:** `list_batches`, `undo_last`, `undo`

Ids are shown as 8-character prefixes; any unique prefix of 4 or more characters works.

## Safety: every write is one undoable batch

Each write tool call writes its ops together with a log entry at `users/{uid}/agentLog/{batchId}`, which holds the before and
after state of every document it touched (JSON, in `items/{n}`). `undo_last` / `undo` put the before-state back. Anything changed after the batch (by you on the phone, or by another agent) is
left alone and listed, unless `force: true`. Size changes don't count, because the phone re-measures cards. The phone shows each new batch
as a notice with **Show** and **Undo**, and its undo runs the same rules (`domain/AgentLog.kt`). The newest 100 batches are kept.

## Layout

The domain logic is ported from the Kotlin app so results match: `graph.ts` (Model.kt), `layout.ts` (Layout.kt Hierarchy
tidy, ForceLayout.kt gravity/separate/freeSpots), `lenses.ts` (Lenses.kt), `export.ts` (Export.kt). `domain.test.ts`
re-runs the Kotlin `DomainTest` cases. New cards get an estimated size; the phone measures them and writes the real one.
`create_map` tidies the new cards among themselves and puts the group in open space (beside `near`), never overlapping.

`npm test`: 29 tests (domain parity, actions, batch/undo with conflicts, and a real MCP client over an in-memory transport).
