/**
 * Reads the canvas and applies agent batches. Each write tool call becomes one batch: the ops, plus
 * a log at users/{uid}/agentLog/{batchId} holding the before- and after-state of every document the
 * batch touched (JSON, in items/{n} chunks). Undo restores the before-state, but skips documents
 * someone changed after the batch (unless forced). The phone app runs the same undo logic.
 */
import { randomUUID } from 'node:crypto'
import { fv, readFields, type Db, type Write } from './firestore.js'
import { cardFields, cardFrom, cardSignature, edgeFields, edgeFrom, edgeSignature, firstLine, type Card, type Edge } from './model.js'
import { Graph } from './graph.js'
import { applying, compact, type Op } from './ops.js'

export interface Entry {
  col: 'cards' | 'edges'
  id: string
  before: Card | Edge | null
  after: Card | Edge | null
}

export interface BatchInfo {
  id: string
  createdAt: number
  agent: string
  tool: string
  summary: string
  level: string | null
  cardIds: string[]
  counts: Counts
  undone: boolean
  undoneAt: number | null
  undoneBy: string | null
  items: number
}

export interface Counts {
  cardsAdded: number
  cardsChanged: number
  cardsDeleted: number
  edgesAdded: number
  edgesChanged: number
  edgesDeleted: number
}

export interface Applied {
  batchId: string | null
  counts: Counts
  graph: Graph
}

export interface UndoResult {
  batch: BatchInfo
  restored: number
  conflicts: string[]
}

const ITEM_CHARS = 700_000
const KEEP_BATCHES = 100

export class CanvasStore {
  constructor(
    private readonly db: Db,
    readonly agent: string,
    private readonly now: () => number = Date.now,
    private readonly newId: () => string = randomUUID,
  ) {}

  async load(): Promise<Graph> {
    const [cards, edges] = await Promise.all([this.db.list('cards'), this.db.list('edges')])
    const g = new Graph()
    for (const d of cards) g.cards.set(d.id, cardFrom(d.id, d.fields))
    for (const d of edges) {
      const e = edgeFrom(d.id, d.fields)
      if (e) g.edges.set(e.id, e)
    }
    return g
  }

  id(): string {
    return this.newId()
  }

  /** Applies [ops] to the live canvas as one logged batch. A no-op batch writes nothing. */
  async apply(graph: Graph, tool: string, summary: string, ops: Op[], level: string | null = null): Promise<Applied> {
    const real = compact(graph, ops)
    const counts = emptyCounts()
    if (!real.length) return { batchId: null, counts, graph }
    const after = applying(graph, real)
    const entries: Entry[] = real.map((op) => {
      if (op.type === 'putCard' || op.type === 'deleteCard') {
        const id = op.type === 'putCard' ? op.card.id : op.id
        const before = graph.cards.get(id) ?? null
        const now = after.cards.get(id) ?? null
        if (!before) counts.cardsAdded++
        else if (!now) counts.cardsDeleted++
        else counts.cardsChanged++
        return { col: 'cards', id, before, after: now }
      }
      const id = op.type === 'putEdge' ? op.edge.id : op.id
      const before = graph.edges.get(id) ?? null
      const now = after.edges.get(id) ?? null
      if (!before) counts.edgesAdded++
      else if (!now) counts.edgesDeleted++
      else counts.edgesChanged++
      return { col: 'edges', id, before, after: now }
    })
    const at = this.now()
    const batchId = `${at.toString(36).padStart(9, '0')}-${this.newId().slice(0, 8)}`
    const chunks = chunk(entries)
    const cardIds = [...new Set(entries.filter((e) => e.col === 'cards' && e.after).map((e) => e.id))].slice(0, 200)
    const writes: Write[] = [
      { path: `agentLog/${batchId}`, fields: logFields({
        id: batchId, createdAt: at, agent: this.agent, tool, summary, level, cardIds, counts,
        undone: false, undoneAt: null, undoneBy: null, items: chunks.length,
      }) },
      ...chunks.map((json, i) => ({ path: `agentLog/${batchId}/items/${i}`, fields: { entries: fv.str(json) } })),
      ...opWrites(real, at),
    ]
    await this.db.commit(writes)
    await this.prune().catch(() => {})
    return { batchId, counts, graph: after }
  }

  async listBatches(limit = 20): Promise<BatchInfo[]> {
    const docs = await this.db.list('agentLog')
    return docs.map((d) => logFrom(d.id, readFields(d.fields))).sort((a, b) => b.createdAt - a.createdAt).slice(0, limit)
  }

  /** Undoes [batchId], or the newest batch not yet undone. */
  async undo(batchId: string | null, force = false): Promise<UndoResult> {
    let batch: BatchInfo | undefined
    if (batchId) {
      const d = await this.db.get(`agentLog/${batchId}`)
      if (!d) throw new Error(`No agent batch ${batchId}.`)
      batch = logFrom(d.id, readFields(d.fields))
    } else {
      batch = (await this.listBatches(500)).find((b) => !b.undone)
      if (!batch) throw new Error('There is no agent batch left to undo.')
    }
    if (batch.undone) throw new Error(`Batch ${batch.id} was already undone.`)
    const entries: Entry[] = []
    for (const d of await this.db.list(`agentLog/${batch.id}/items`)) {
      const json = readFields(d.fields).entries
      if (typeof json === 'string') entries.push(...(JSON.parse(json) as Entry[]))
    }
    const graph = await this.load()
    const { ops, conflicts } = undoOps(graph, entries, force)
    const at = this.now()
    const undone: BatchInfo = { ...batch, undone: true, undoneAt: at, undoneBy: this.agent }
    await this.db.commit([...opWrites(compact(graph, ops), at), { path: `agentLog/${batch.id}`, fields: logFields(undone) }])
    return { batch: undone, restored: ops.length, conflicts }
  }

  /** Keeps the newest [KEEP_BATCHES] logs; deletes a few older ones (and their items) per write. */
  private async prune(): Promise<void> {
    const all = await this.listBatches(10_000)
    for (const b of all.slice(KEEP_BATCHES, KEEP_BATCHES + 5)) {
      const items = await this.db.list(`agentLog/${b.id}/items`)
      await this.db.commit([...items.map((i) => ({ path: `agentLog/${b.id}/items/${i.id}`, delete: true as const })), { path: `agentLog/${b.id}`, delete: true }])
    }
  }
}

/**
 * Ops that put back the before-state of [entries], given the canvas as it is now. Anything changed
 * since the batch is left alone and reported, unless [force].
 */
export function undoOps(graph: Graph, entries: Entry[], force: boolean): { ops: Op[]; conflicts: string[] } {
  const conflicts: string[] = []
  const ops: Op[] = []
  const inBatch = new Set(entries.map((e) => `${e.col}/${e.id}`))
  const name = (e: Entry) => {
    if (e.col === 'cards') return `card “${firstLine((e.after ?? e.before) as Card).slice(0, 40)}”`
    const x = (e.after ?? e.before) as Edge
    const end = (id: string) => firstLine(graph.cards.get(id) ?? ({ text: id } as Card)).slice(0, 24)
    return `link ${end(x.from)} → ${end(x.to)}`
  }
  const sig = (col: Entry['col'], doc: Card | Edge) => (col === 'cards' ? cardSignature(doc as Card) : edgeSignature(doc as Edge))
  const current = (e: Entry) => (e.col === 'cards' ? graph.cards.get(e.id) : graph.edges.get(e.id)) ?? null

  // Cards first (edges need their ends), deletions of edges before deletions of cards.
  const cardEntries = entries.filter((e) => e.col === 'cards')
  const edgeEntries = entries.filter((e) => e.col === 'edges')
  const restoredCards = new Set<string>()
  const removedCards = new Set<string>()
  const cardOps: Op[] = []
  const extraEdgeDeletes: Op[] = []
  const liftOps: Op[] = []

  for (const e of cardEntries) {
    const now = current(e) as Card | null
    const changed = e.after == null ? now != null : now == null || sig('cards', now) !== sig('cards', e.after)
    if (e.after != null && now == null && e.before == null) continue // already gone
    if (changed && !force) { conflicts.push(`${name(e)} changed since, left as is`); continue }
    if (e.before == null) {
      // Taking back a card the batch created: anything attached to it since would be orphaned.
      const strayEdges = [...graph.edges.values()].filter((x) => (x.from === e.id || x.to === e.id) && !inBatch.has(`edges/${x.id}`))
      const strayKids = [...graph.cards.values()].filter((c) => c.parentId === e.id && !inBatch.has(`cards/${c.id}`))
      if ((strayEdges.length || strayKids.length) && !force) {
        conflicts.push(`${name(e)} has new links or cards inside it, left as is`)
        continue
      }
      for (const x of strayEdges) extraEdgeDeletes.push({ type: 'deleteEdge', id: x.id })
      for (const c of strayKids) liftOps.push({ type: 'putCard', card: { ...c, parentId: (e.after as Card).parentId } })
      cardOps.push({ type: 'deleteCard', id: e.id })
      removedCards.add(e.id)
    } else {
      cardOps.push({ type: 'putCard', card: e.before as Card })
      restoredCards.add(e.id)
    }
  }
  const exists = (id: string) => (graph.cards.has(id) && !removedCards.has(id)) || restoredCards.has(id)
  const edgeOps: Op[] = []
  for (const e of edgeEntries) {
    const now = current(e) as Edge | null
    if (e.after != null && now == null && e.before == null) continue
    const changed = e.after == null ? now != null : now == null || sig('edges', now) !== sig('edges', e.after)
    if (changed && !force) { conflicts.push(`${name(e)} changed since, left as is`); continue }
    if (e.before == null) edgeOps.push({ type: 'deleteEdge', id: e.id })
    else {
      const b = e.before as Edge
      if (!exists(b.from) || !exists(b.to)) { conflicts.push(`${name(e)} can't come back: a card it joins is gone`); continue }
      edgeOps.push({ type: 'putEdge', edge: b })
    }
  }
  const putCards = cardOps.filter((o) => o.type === 'putCard')
  const delCards = cardOps.filter((o) => o.type === 'deleteCard')
  const delEdges = [...edgeOps.filter((o) => o.type === 'deleteEdge'), ...extraEdgeDeletes]
  const putEdges = edgeOps.filter((o) => o.type === 'putEdge')
  ops.push(...putCards, ...liftOps, ...delEdges, ...delCards, ...putEdges)
  return { ops, conflicts }
}

function opWrites(ops: Op[], now: number): Write[] {
  return ops.map((op) => {
    switch (op.type) {
      case 'putCard': return { path: `cards/${op.card.id}`, fields: cardFields(op.card, now) }
      case 'deleteCard': return { path: `cards/${op.id}`, delete: true as const }
      case 'putEdge': return { path: `edges/${op.edge.id}`, fields: edgeFields(op.edge) }
      case 'deleteEdge': return { path: `edges/${op.id}`, delete: true as const }
    }
  })
}

function chunk(entries: Entry[]): string[] {
  const out: string[] = []
  let cur: Entry[] = []
  let size = 2
  for (const e of entries) {
    const n = JSON.stringify(e).length + 1
    if (cur.length && size + n > ITEM_CHARS) { out.push(JSON.stringify(cur)); cur = []; size = 2 }
    cur.push(e)
    size += n
  }
  if (cur.length || !out.length) out.push(JSON.stringify(cur))
  return out
}

const emptyCounts = (): Counts => ({ cardsAdded: 0, cardsChanged: 0, cardsDeleted: 0, edgesAdded: 0, edgesChanged: 0, edgesDeleted: 0 })

function logFields(b: BatchInfo) {
  return {
    createdAt: fv.int(b.createdAt), agent: fv.str(b.agent), tool: fv.str(b.tool), summary: fv.str(b.summary.slice(0, 300)),
    level: fv.optStr(b.level), cardIds: fv.strArr(b.cardIds), items: fv.int(b.items),
    cardsAdded: fv.int(b.counts.cardsAdded), cardsChanged: fv.int(b.counts.cardsChanged), cardsDeleted: fv.int(b.counts.cardsDeleted),
    edgesAdded: fv.int(b.counts.edgesAdded), edgesChanged: fv.int(b.counts.edgesChanged), edgesDeleted: fv.int(b.counts.edgesDeleted),
    undone: fv.bool(b.undone), undoneAt: b.undoneAt == null ? fv.nul() : fv.int(b.undoneAt), undoneBy: fv.optStr(b.undoneBy),
  }
}

function logFrom(id: string, d: Record<string, unknown>): BatchInfo {
  const n = (k: string) => (typeof d[k] === 'number' ? (d[k] as number) : 0)
  return {
    id, createdAt: n('createdAt'), agent: String(d.agent ?? ''), tool: String(d.tool ?? ''), summary: String(d.summary ?? ''),
    level: typeof d.level === 'string' ? d.level : null, cardIds: Array.isArray(d.cardIds) ? (d.cardIds as string[]) : [],
    counts: {
      cardsAdded: n('cardsAdded'), cardsChanged: n('cardsChanged'), cardsDeleted: n('cardsDeleted'),
      edgesAdded: n('edgesAdded'), edgesChanged: n('edgesChanged'), edgesDeleted: n('edgesDeleted'),
    },
    undone: d.undone === true, undoneAt: typeof d.undoneAt === 'number' ? d.undoneAt : null,
    undoneBy: typeof d.undoneBy === 'string' ? d.undoneBy : null, items: n('items'),
  }
}

export function describeCounts(c: Counts): string {
  const parts: string[] = []
  if (c.cardsAdded) parts.push(`added ${plural(c.cardsAdded, 'card')}`)
  if (c.cardsChanged) parts.push(`changed ${plural(c.cardsChanged, 'card')}`)
  if (c.cardsDeleted) parts.push(`deleted ${plural(c.cardsDeleted, 'card')}`)
  const links = c.edgesAdded + c.edgesChanged + c.edgesDeleted
  if (links) {
    const bits = [c.edgesAdded && `${c.edgesAdded} added`, c.edgesChanged && `${c.edgesChanged} changed`, c.edgesDeleted && `${c.edgesDeleted} removed`].filter(Boolean)
    parts.push(`links: ${bits.join(', ')}`)
  }
  return parts.join('; ') || 'nothing changed'
}

const plural = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`
