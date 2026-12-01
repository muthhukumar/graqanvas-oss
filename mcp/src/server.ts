/** The Canvas MCP server: read, analyse and edit the map; every edit is one undoable batch. */
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import { z } from 'zod'
import * as A from './actions.js'
import { short, UserError } from './actions.js'
import { toJson, toMermaid } from './export.js'
import { Graph } from './graph.js'
import * as L from './lenses.js'
import { COLOR_NAMES, firstLine, KINDS, pageStats, ROLES, type Card, type Edge } from './model.js'
import { CanvasStore, describeCounts, type BatchInfo } from './store.js'

/* ------------------------------------------------------------------ schema bits */

const cardArg = z.string().min(4).describe('Card id, or a unique prefix of at least 4 characters (ids are shown as 8-char prefixes)')
const levelArg = z
  .string()
  .nullable()
  .optional()
  .describe('Canvas level: "root" (default) or the id of the card whose inside canvas you mean')
const roleArg = z.enum(ROLES as [string, ...string[]]).describe('note | question | insight | action')
const kindArg = z
  .enum(KINDS as [string, ...string[]])
  .describe('flows (A leads to B, →) | supports (A backs B) | conflicts (A works against B) | associates (related, no direction)')
const colorArg = z.union([z.number().int().min(0).max(5), z.enum(COLOR_NAMES as unknown as [string, ...string[]])]).describe(`0–5 or ${COLOR_NAMES.join('/')}`)
const weightArg = z.number().int().min(1).max(3).describe('Strength 1–3 (thicker line, stronger pull in Gravity tidy)')
const labelArg = z.string().max(40).describe('Micro-label: 1–2 words, cut to 20 characters')
const linkRef = z.union([z.string().min(4), z.object({ from: cardArg, to: cardArg })]).describe('Link id (prefix), or {from, to} card ids')

/* ------------------------------------------------------------------ output shaping */

const json = (value: unknown) => ({ content: [{ type: 'text' as const, text: JSON.stringify(value, null, 1) }] })

async function tool(body: () => Promise<unknown>) {
  try {
    return json(await body())
  } catch (error) {
    return { content: [{ type: 'text' as const, text: (error as Error).message }], isError: true }
  }
}

function cardView(g: Graph, c: Card, opts: { full?: boolean } = {}) {
  const children = [...g.cards.values()].filter((x) => x.parentId === c.id && !x.parked).length
  return {
    id: short(c.id),
    text: opts.full ? c.text : c.text.length > 280 ? `${c.text.slice(0, 280)}…` : c.text,
    ...(c.role !== 'note' ? { role: c.role } : {}),
    ...(c.role === 'action' ? { done: c.done } : {}),
    ...(c.color ? { color: COLOR_NAMES[c.color] } : {}),
    ...(c.pinnedMass ? { pin: c.pinnedMass } : {}),
    ...(c.folded ? { folded: true, foldedCount: g.level(c.parentId).branchOf(c.id).size } : {}),
    ...(children ? { inside: children } : {}),
    ...(c.body ? { page: pageStats(c.body), body: opts.full ? c.body : c.body.length > 280 ? `${c.body.slice(0, 280)}…` : c.body } : {}),
    x: Math.round(c.x), y: Math.round(c.y), w: Math.round(c.w), h: Math.round(c.h),
  }
}

function edgeView(e: Edge) {
  return {
    id: short(e.id), from: short(e.from), to: short(e.to), kind: e.kind,
    ...(e.weight !== 1 ? { weight: e.weight } : {}), ...(e.label ? { label: e.label } : {}),
  }
}

function levelName(g: Graph, level: string | null): string {
  return ['root', ...g.pathTo(level).map((c) => firstLine(c).slice(0, 30))].join(' › ')
}

function batchView(b: BatchInfo) {
  return {
    batch: b.id, at: new Date(b.createdAt).toISOString(), agent: b.agent, tool: b.tool, summary: b.summary,
    changes: describeCounts(b.counts), ...(b.undone ? { undone: true, undoneBy: b.undoneBy } : {}),
  }
}

/* ------------------------------------------------------------------ server */

export function buildServer(store: CanvasStore): McpServer {
  const server = new McpServer(
    { name: 'canvas', version: '0.1.0' },
    {
      instructions: [
        'Canvas is the user\'s infinite canvas of connected text cards (Android app, synced live through Firestore).',
        'Cards live on levels: the root canvas, or inside another card (its own sub-canvas; "levels" nest).',
        'Links have a kind: flows (→ leads to), supports, conflicts, associates (mutual, no direction); weight 1–3; optional 1–2 word label.',
        'Card roles: note, question (?), insight (✦), action (☐/☑). Ids are shown as 8-char prefixes; pass them back as-is.',
        'Start with `overview`, then `read_level`. Every write tool is one batch the user sees on the phone with an Undo; you can `undo_last` too.',
        'Prefer one `create_map` call for many cards+links (it lays them out) over many small calls.',
        'Pages: for reference or learning material (notes on a topic, a how-to, a glossary), make ONE card whose `text` is a short title and whose `body` holds the content, instead of one long card or many tiny cards.',
        'Page body format (light Markdown): `## Section` headings; `- Term: meaning` entries (rendered as a definition list); plain `- bullets` and `1. steps`; **bold**; `> callout` for a key takeaway; blank line between paragraphs. Edit with update_cards `body` (it replaces the whole body; read it first with get_cards).',
      ].join('\n'),
    },
  )

  /** Loads the canvas, runs [plan], applies it as one batch and reports. */
  const write = (toolName: string, plan: (g: Graph) => A.Plan) =>
    tool(async () => {
      const g = await store.load()
      const p = plan(g)
      const applied = await store.apply(g, toolName, p.summary, p.ops, p.level)
      if (!applied.batchId) return { summary: p.summary, changed: 'nothing (already that way)', ...(p.result ?? {}) }
      return { summary: p.summary, batch: applied.batchId, changes: describeCounts(applied.counts), ...(p.result ?? {}) }
    })
  const now = () => Date.now()
  const id = () => store.id()

  // ---------------------------------------------------------------- read

  server.registerTool('overview', {
    title: 'Canvas overview',
    description: 'The shape of the whole map: card/link totals, every level (cards that have cards inside) as a tree, the capture stack, and recent agent batches.',
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, () => tool(async () => {
    const g = await store.load()
    const tree = (parent: string | null, depth: number): unknown[] =>
      [...g.cards.values()]
        .filter((c) => c.parentId === parent && !c.parked && [...g.cards.values()].some((x) => x.parentId === c.id))
        .sort((a, b) => a.y - b.y || a.x - b.x)
        .map((c) => ({
          id: short(c.id), title: firstLine(c).slice(0, 60),
          cards: [...g.cards.values()].filter((x) => x.parentId === c.id && !x.parked).length,
          ...(depth < 6 ? { levels: tree(c.id, depth + 1) } : {}),
        }))
    const batches = await store.listBatches(5)
    return {
      cards: g.cards.size, links: g.liveEdges.length, rootCards: g.level(null).cards.size,
      levels: tree(null, 0),
      captureStack: g.parked.map((c) => ({ id: short(c.id), text: firstLine(c).slice(0, 80) })),
      recentBatches: batches.map(batchView),
    }
  }))

  server.registerTool('read_level', {
    title: 'Read a level',
    description: 'Every card and link on one canvas level, plus links that leave the level (to cards on other levels). Folded-away cards are listed separately.',
    inputSchema: { level: levelArg, full_text: z.boolean().optional().describe('Full card text instead of the first 280 characters') },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    const level = A.resolveLevel(g, a.level)
    const all = g.level(level)
    const scene = g.scene(level)
    const hidden = [...all.cards.values()].filter((c) => !scene.cards.has(c.id))
    const ids = new Set(all.cards.keys())
    const leaving = g.liveEdges.filter((e) => ids.has(e.from) !== ids.has(e.to) && !g.cards.get(e.from)!.parked && !g.cards.get(e.to)!.parked)
    return {
      level: level ? short(level) : 'root', path: levelName(g, level),
      cards: [...scene.cards.values()].sort((x, y) => x.y - y.y || x.x - y.x).map((c) => cardView(g, c, { full: a.full_text })),
      links: [...all.edges.values()].filter((e) => ids.has(e.from) && ids.has(e.to) && e.from !== e.to).map(edgeView),
      ...(hidden.length ? { foldedAway: hidden.map((c) => ({ id: short(c.id), text: firstLine(c).slice(0, 80) })) } : {}),
      ...(leaving.length ? { linksToOtherLevels: leaving.map((e) => {
        const outside = ids.has(e.from) ? g.cards.get(e.to)! : g.cards.get(e.from)!
        return { ...edgeView(e), other: { id: short(outside.id), text: firstLine(outside).slice(0, 60), level: levelName(g, outside.parentId) } }
      }) } : {}),
    }
  }))

  server.registerTool('get_cards', {
    title: 'Get cards',
    description: 'Full detail for cards: text, where they live, and every link in and out (with the other card and its level).',
    inputSchema: { cards: z.array(cardArg).min(1).max(50) },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    return a.cards.map((r) => {
      const c = A.resolveCard(g, r)
      const other = (cid: string) => { const o = g.cards.get(cid)!; return { id: short(o.id), text: firstLine(o).slice(0, 60), ...(o.parentId !== c.parentId ? { level: levelName(g, o.parentId) } : {}) } }
      return {
        ...cardView(g, c, { full: true }), fullId: c.id, level: levelName(g, c.parentId), ...(c.parked ? { inCaptureStack: true } : {}),
        out: g.liveEdges.filter((e) => e.from === c.id).map((e) => ({ ...edgeView(e), card: other(e.to) })),
        in: g.liveEdges.filter((e) => e.to === c.id).map((e) => ({ ...edgeView(e), card: other(e.from) })),
      }
    })
  }))

  server.registerTool('search', {
    title: 'Search cards',
    description: 'Cards whose text or page body contains the query (case-insensitive), on any level, with where they live.',
    inputSchema: { query: z.string().min(1), limit: z.number().int().min(1).max(100).optional() },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    const q = a.query.toLowerCase()
    return [...g.cards.values()]
      .filter((c) => c.text.toLowerCase().includes(q) || (c.body?.toLowerCase().includes(q) ?? false))
      .sort((x, y) => Number(!x.text.toLowerCase().startsWith(q)) - Number(!y.text.toLowerCase().startsWith(q)) || x.y - y.y)
      .slice(0, a.limit ?? 20)
      .map((c) => ({ id: short(c.id), text: firstLine(c).slice(0, 100), ...(c.body ? { page: true } : {}), level: c.parked ? 'capture stack' : levelName(g, c.parentId) }))
  }))

  // ---------------------------------------------------------------- analyse

  server.registerTool('trace', {
    title: 'Trace a card',
    description: 'What leads to a card (upstream, by hops) and what it leads to (downstream), plus associated cards. Within its level, like the app\'s Trace lens.',
    inputSchema: { card: cardArg, hops: z.number().int().min(1).max(20).nullable().optional().describe('Default 3; null = unlimited') },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    const c = A.resolveCard(g, a.card)
    const t = L.trace(g.scene(c.parentId), c.id, a.hops === undefined ? L.DEFAULT_HOPS : a.hops)
    const name = (id: string) => ({ id: short(id), text: firstLine(g.cards.get(id)!).slice(0, 70) })
    return {
      focus: name(c.id),
      upstream: [...t.upstream].sort((x, y) => x[1] - y[1]).map(([cid, hops]) => ({ ...name(cid), hops })),
      downstream: [...t.downstream].sort((x, y) => x[1] - y[1]).map(([cid, hops]) => ({ ...name(cid), hops })),
      associated: [...t.associated].map(name),
    }
  }))

  server.registerTool('find_path', {
    title: 'Find a path',
    description: 'Shortest chain between two cards on the same level: following arrows if possible (either way round), else ignoring direction. Also reports feedback loops on the way.',
    inputSchema: { from: cardArg, to: cardArg },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    const x = A.resolveCard(g, a.from), y = A.resolveCard(g, a.to)
    if (x.parentId !== y.parentId) throw new UserError('Both cards must be on the same level.')
    const p = L.path(g.scene(x.parentId), x.id, y.id)
    if (!p) return { path: null, note: 'Not connected on this level.' }
    return {
      directed: p.directed,
      path: p.cards.map((cid) => ({ id: short(cid), text: firstLine(g.cards.get(cid)!).slice(0, 70) })),
      loops: p.loopCards.size ? [...p.loopCards].map(short) : undefined,
    }
  }))

  server.registerTool('xray', {
    title: 'Structural X-Ray',
    description: 'The structure of a level: foundations (no arrows in, 2+ out), hubs (most connected/between), cul-de-sacs (arrows in, none out), islands (cut off from the main body), feedback loops.',
    inputSchema: { level: levelArg },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    const level = A.resolveLevel(g, a.level)
    const scene = g.scene(level)
    const x = L.xray(scene)
    const name = (cid: string) => ({ id: short(cid), text: firstLine(g.cards.get(cid)!).slice(0, 70) })
    return {
      level: levelName(g, level),
      foundations: [...x.foundations].map(name), hubs: x.hubs.map(name), culDeSacs: [...x.sinks].map(name), islands: [...x.islands].map(name),
      loops: L.loops(scene).map((l) => [...l].map(name)),
      clusters: L.regions(scene).map((r) => ({ named: name(r.hub), size: r.cards.size })),
    }
  }))

  server.registerTool('outline', {
    title: 'Outline as Markdown',
    description: 'A level (or some of its cards) as a Markdown outline: foundations first, branches nested, insights and actions collected at the end. Same as the app\'s outline export.',
    inputSchema: { level: levelArg, cards: z.array(cardArg).optional().describe('Only these cards (default: the whole level)'), title: z.string().optional() },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    const level = A.resolveLevel(g, a.level)
    const scene = g.scene(level)
    const ids = a.cards?.length ? new Set(a.cards.map((r) => A.resolveCard(g, r).id)) : new Set(scene.cards.keys())
    const t = a.title ?? (level ? firstLine(g.cards.get(level)!) : 'Canvas')
    return { markdown: L.outline(scene, ids, t) }
  }))

  server.registerTool('export', {
    title: 'Export',
    description: 'The JSON backup of the whole map (format the app imports), or Mermaid text for one level.',
    inputSchema: { format: z.enum(['json', 'mermaid']), level: levelArg },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    return a.format === 'json' ? { json: toJson(g) } : { mermaid: toMermaid(g.scene(A.resolveLevel(g, a.level))) }
  }))

  server.registerTool('find_duplicates', {
    title: 'Find near-duplicate cards',
    description: 'Pairs of cards with the same or nearly the same text (word overlap ≥ threshold), anywhere on the map.',
    inputSchema: { threshold: z.number().min(0.3).max(1).optional().describe('Default 0.8') },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => {
    const g = await store.load()
    return A.findDuplicates(g, a.threshold ?? 0.8).slice(0, 100).map(({ a: x, b: y, score }) => ({
      score, a: { id: short(x.id), text: firstLine(x).slice(0, 70), level: levelName(g, x.parentId) },
      b: { id: short(y.id), text: firstLine(y).slice(0, 70), level: levelName(g, y.parentId) },
    }))
  }))

  // ---------------------------------------------------------------- write

  server.registerTool('create_map', {
    title: 'Create cards and links',
    description:
      'Adds many cards and links in one batch. Give each new card a short `ref` and use refs (or existing card ids) in `links` and `inside`. New cards are laid out left→right by their links and placed in open space on their level (beside `near` if given), never on top of existing cards. Set `capture` to drop them in the capture stack instead.',
    inputSchema: {
      level: levelArg,
      near: cardArg.optional().describe('Put the new group next to this card (same level)'),
      capture: z.boolean().optional().describe('Put the cards in the capture stack instead of on a canvas'),
      cards: z.array(z.object({
        ref: z.string().min(1).describe('Your short name for this card, used in links'),
        text: z.string().describe('The card text; for a page, its short title'),
        body: z.string().optional().describe('Page content (light Markdown: ## Section, - Term: meaning, bullets, **bold**, > callout). Makes this a page card.'),
        role: roleArg.optional(),
        color: colorArg.optional(),
        pin: z.number().int().min(0).max(2).optional().describe('Manual weight 0–2'),
        done: z.boolean().optional().describe('Actions only'),
        inside: z.string().optional().describe('Ref of another new card (or an existing card id) to nest this one inside'),
        x: z.number().optional(), y: z.number().optional(),
      })).min(1).max(400),
      links: z.array(z.object({ from: z.string(), to: z.string(), kind: kindArg.optional(), weight: weightArg.optional(), label: labelArg.optional() })).max(1000).optional(),
    },
  }, (a) => write('create_map', (g) => A.createMap(g, a as Parameters<typeof A.createMap>[1], id, now())))

  server.registerTool('update_cards', {
    title: 'Edit cards',
    description: 'Change text, page body, role, colour, pin, done (actions) or folded for one or more cards. `body` replaces the whole page body ("" turns the page back into a plain card). Changing role resets done, like the app.',
    inputSchema: {
      updates: z.array(z.object({
        card: cardArg, text: z.string().optional(), body: z.string().optional(), role: roleArg.optional(), color: colorArg.optional(),
        pin: z.number().int().min(0).max(2).optional(), done: z.boolean().optional(), folded: z.boolean().optional(),
      })).min(1).max(400),
    },
  }, (a) => write('update_cards', (g) => A.updateCards(g, a.updates as A.CardUpdate[])))

  server.registerTool('move_cards', {
    title: 'Move cards',
    description: 'Set a card\'s position (x, y) or shift it (dx, dy), in canvas units. Positions snap to a 12-unit grid.',
    inputSchema: { moves: z.array(z.object({ card: cardArg, x: z.number().optional(), y: z.number().optional(), dx: z.number().optional(), dy: z.number().optional() })).min(1).max(400) },
  }, (a) => write('move_cards', (g) => A.moveCards(g, a.moves)))

  server.registerTool('link', {
    title: 'Link cards',
    description: 'Adds links (arrows). Existing from→to pairs and self-links are skipped. Cards on different levels can be linked (the app shows a tether).',
    inputSchema: { links: z.array(z.object({ from: cardArg, to: cardArg, kind: kindArg.optional(), weight: weightArg.optional(), label: labelArg.optional() })).min(1).max(1000) },
  }, (a) => write('link', (g) => A.link(g, a.links as A.NewLink[], id, now())))

  server.registerTool('update_links', {
    title: 'Edit links',
    description: 'Change a link\'s kind, weight or label (null clears it), reverse it, or re-point either end (`from`/`to`).',
    inputSchema: {
      updates: z.array(z.object({
        link: linkRef, kind: kindArg.optional(), weight: weightArg.optional(), label: labelArg.nullable().optional(),
        reverse: z.boolean().optional(), from: cardArg.optional(), to: cardArg.optional(),
      })).min(1).max(1000),
    },
  }, (a) => write('update_links', (g) => A.updateLinks(g, a.updates as A.LinkUpdate[])))

  server.registerTool('unlink', {
    title: 'Remove links',
    description: 'Deletes links by id or by {from, to}.',
    inputSchema: { links: z.array(linkRef).min(1).max(1000) },
  }, (a) => write('unlink', (g) => A.unlink(g, a.links)))

  server.registerTool('nest', {
    title: 'Move cards to another level',
    description: 'Moves cards inside another card (`into` = card id), or to the root canvas (`into` = "root"). They keep their layout as a group. Links are kept (across levels they become tethers).',
    inputSchema: { cards: z.array(cardArg).min(1).max(400), into: z.string().describe('Card id, or "root"') },
  }, (a) => write('nest', (g) => A.moveToLevel(g, a.cards, A.resolveLevel(g, a.into))))

  server.registerTool('lift_out', {
    title: 'Lift cards out one level',
    description: 'Moves cards from inside a card up to that card\'s own level, next to it.',
    inputSchema: { cards: z.array(cardArg).min(1).max(400) },
  }, (a) => write('lift_out', (g) => A.liftOut(g, a.cards)))

  server.registerTool('nest_connected', {
    title: 'Nest connected cards',
    description: 'The app\'s Nest button: moves a card\'s downstream branch (what Fold would hide) inside it, or, if nothing flows out of it, every card directly linked to it.',
    inputSchema: { card: cardArg },
  }, (a) => write('nest_connected', (g) => A.nestConnected(g, a.card)))

  server.registerTool('tidy', {
    title: 'Tidy a level',
    description: 'Re-lays out a level: hierarchy (columns left→right along arrows, loose cards in a grid) or gravity (force-directed, hubs central, conflicts apart).',
    inputSchema: { level: levelArg, mode: z.enum(['hierarchy', 'gravity']).optional() },
  }, (a) => write('tidy', (g) => A.tidyLevel(g, a.level, a.mode ?? 'hierarchy')))

  server.registerTool('deal', {
    title: 'Deal from the capture stack',
    description: 'Places stacked (captured) cards onto a level in open space. Default: all of them.',
    inputSchema: { cards: z.array(cardArg).optional(), level: levelArg },
  }, (a) => write('deal', (g) => A.deal(g, a.cards, a.level)))

  server.registerTool('duplicate_cards', {
    title: 'Duplicate cards',
    description: 'Copies cards (and the links between them), offset a little.',
    inputSchema: { cards: z.array(cardArg).min(1).max(400) },
  }, (a) => write('duplicate_cards', (g) => A.duplicateCards(g, a.cards, id, now())))

  server.registerTool('merge_cards', {
    title: 'Merge cards',
    description: 'Merges cards into one: links are re-pointed to `keep` (duplicates dropped), cards nested inside move into `keep`, their text is appended (unless append_text is false), then they are deleted.',
    inputSchema: { keep: cardArg, merge: z.array(cardArg).min(1).max(100), append_text: z.boolean().optional() },
  }, (a) => write('merge_cards', (g) => A.mergeCards(g, a.keep, a.merge, a.append_text ?? true)))

  server.registerTool('delete_cards', {
    title: 'Delete cards',
    description: 'Deletes cards, everything nested inside them, and their links (like the app). Undoable with undo_last.',
    inputSchema: { cards: z.array(cardArg).min(1).max(400) },
    annotations: { destructiveHint: true },
  }, (a) => write('delete_cards', (g) => A.deleteCards(g, a.cards)))

  server.registerTool('import_backup', {
    title: 'Import a JSON backup',
    description: 'Adds a Canvas JSON backup next to the existing map (fresh ids, so importing twice duplicates).',
    inputSchema: { json: z.string().min(2) },
  }, (a) => write('import_backup', (g) => A.importBackup(g, a.json, id, now())))

  // ---------------------------------------------------------------- batches

  server.registerTool('list_batches', {
    title: 'Agent batches',
    description: 'Recent agent edits (newest first), from any agent, with whether they were undone.',
    inputSchema: { limit: z.number().int().min(1).max(100).optional() },
    annotations: { readOnlyHint: true },
  }, (a) => tool(async () => (await store.listBatches(a.limit ?? 20)).map(batchView)))

  const undoTool = (batchId: string | null, force: boolean) =>
    tool(async () => {
      const r = await store.undo(batchId, force)
      return {
        undone: r.batch.id, summary: r.batch.summary, restored: r.restored,
        ...(r.conflicts.length ? { leftAlone: r.conflicts, hint: 'These changed after the batch. Pass force: true to overwrite them.' } : {}),
      }
    })

  server.registerTool('undo_last', {
    title: 'Undo the last agent batch',
    description: 'Reverts the newest agent batch that isn\'t undone yet. Cards or links the user changed since are left alone and listed, unless force.',
    inputSchema: { force: z.boolean().optional() },
  }, (a) => undoTool(null, a.force ?? false))

  server.registerTool('undo', {
    title: 'Undo an agent batch',
    description: 'Reverts a specific batch (id from list_batches or a write tool\'s result).',
    inputSchema: { batch: z.string().min(4), force: z.boolean().optional() },
  }, (a) => undoTool(a.batch, a.force ?? false))

  return server
}

export async function runServer(store: CanvasStore): Promise<void> {
  const server = buildServer(store)
  await server.connect(new StdioServerTransport())
}
