/**
 * What each write tool does, as pure functions: (graph, args) → ops + a one-line summary. They copy
 * the app's own behaviour (CanvasViewModel.kt) so an agent's edit looks the same as doing it by hand.
 */
import {
  cleanLabel, COLOR_COUNT, COLOR_NAMES, DEFAULT_H, DEFAULT_W, estimateHeight, estimateWidth, firstLine, KINDS, MAX_BODY, MAX_PIN, MAX_TEXT, ROLES,
  type Card, type Edge, type Kind, type Role,
} from './model.js'
import { cardRect, Graph, snap, union, type Pt } from './graph.js'
import { freeSpots, gravity, openArea, tidy } from './layout.js'
import { applying, type Op } from './ops.js'
import { importOps, fromJson } from './export.js'

export interface Plan {
  ops: Op[]
  summary: string
  /** The level the change happened on (for "Show" on the phone). */
  level: string | null
  /** Extra result for the agent (e.g. ids of new cards by ref). */
  result?: Record<string, unknown>
}

export class UserError extends Error {}

// ------------------------------------------------------------------ references

/** A card by full id or a unique id prefix (≥ 4 chars). */
export function resolveCard(g: Graph, ref: string): Card {
  const r = ref.trim()
  const exact = g.cards.get(r)
  if (exact) return exact
  if (r.length >= 4) {
    const hits = [...g.cards.values()].filter((c) => c.id.startsWith(r))
    if (hits.length === 1) return hits[0]
    if (hits.length > 1) throw new UserError(`"${ref}" matches ${hits.length} cards; use more of the id.`)
  }
  throw new UserError(`No card with id "${ref}".`)
}

/** "root" / "" / null → the root canvas; anything else must be a card. */
export function resolveLevel(g: Graph, ref: string | null | undefined): string | null {
  if (ref == null || ref === '' || ref.toLowerCase() === 'root') return null
  return resolveCard(g, ref).id
}

export type LinkRef = string | { from: string; to: string }

export function resolveEdge(g: Graph, ref: LinkRef): Edge {
  if (typeof ref === 'string') {
    const exact = g.edges.get(ref)
    if (exact) return exact
    const hits = ref.length >= 4 ? [...g.edges.values()].filter((e) => e.id.startsWith(ref)) : []
    if (hits.length === 1) return hits[0]
    throw new UserError(hits.length > 1 ? `"${ref}" matches ${hits.length} links.` : `No link with id "${ref}".`)
  }
  const from = resolveCard(g, ref.from).id, to = resolveCard(g, ref.to).id
  const e = [...g.edges.values()].find((x) => x.from === from && x.to === to)
  if (!e) throw new UserError(`No link from ${ref.from} to ${ref.to}.`)
  return e
}

export const short = (id: string): string => id.slice(0, 8)
const title = (c: Card) => `“${firstLine(c).slice(0, 40)}”`
const plural = (n: number, one: string) => `${n} ${one}${n === 1 ? '' : 's'}`

function colorIndex(c: number | string | undefined): number | undefined {
  if (c === undefined) return undefined
  if (typeof c === 'number') {
    if (!Number.isInteger(c) || c < 0 || c >= COLOR_COUNT) throw new UserError(`colour must be 0–${COLOR_COUNT - 1}`)
    return c
  }
  const i = COLOR_NAMES.indexOf(c.toLowerCase() as (typeof COLOR_NAMES)[number])
  if (i < 0) throw new UserError(`colour must be one of ${COLOR_NAMES.join(', ')}`)
  return i
}

function checkText(t: string): string {
  const s = t.replace(/\s+$/, '')
  if (s.length > MAX_TEXT) throw new UserError(`A card holds at most ${MAX_TEXT} characters.`)
  return s
}

/** A page body; empty or blank means "no body" (the card goes back to being a plain card). */
function checkBody(b: string): string | undefined {
  const s = b.replace(/\s+$/, '')
  if (s.length > MAX_BODY) throw new UserError(`A page holds at most ${MAX_BODY} characters.`)
  return s.trim() ? s : undefined
}

const withBody = (c: Card, body: string | undefined): Card => {
  const { body: _old, ...rest } = c
  return body ? { ...rest, body } : rest
}

const sized = (c: Card): Card => {
  const w = estimateWidth(c.text)
  return { ...c, w, h: estimateHeight(c.text, w) }
}

// ------------------------------------------------------------------ create

export interface NewCard {
  ref: string
  text: string
  /** Page content; makes this a page card with [text] as its title. */
  body?: string
  role?: Role
  color?: number | string
  pin?: number
  done?: boolean
  /** A ref of another new card, or an existing card id, to nest this card inside. */
  inside?: string
  x?: number
  y?: number
}

export interface NewLink {
  from: string
  to: string
  kind?: Kind
  weight?: number
  label?: string
}

/**
 * Many cards and links in one go. New cards are laid out with the Hierarchy tidy among themselves,
 * then the group is put in open space on its level (next to [near] when given), never on top of
 * existing cards. Links may join new cards (by ref) and existing ones (by id).
 */
export function createMap(
  g: Graph,
  args: { level?: string | null; near?: string; cards: NewCard[]; links?: NewLink[]; capture?: boolean },
  newId: () => string,
  now: number,
): Plan {
  if (!args.cards.length) throw new UserError('No cards to create.')
  const level = resolveLevel(g, args.level ?? null)
  const near = args.near ? resolveCard(g, args.near) : null
  const ids = new Map<string, string>()
  for (const c of args.cards) {
    if (ids.has(c.ref)) throw new UserError(`Duplicate ref "${c.ref}".`)
    ids.set(c.ref, newId())
  }
  const refOrId = (r: string): string => ids.get(r) ?? resolveCard(g, r).id

  const fresh: Card[] = args.cards.map((c) => {
    const parentId = args.capture ? level : c.inside != null ? refOrId(c.inside) : level
    return sized({
      id: ids.get(c.ref)!, text: checkText(c.text), x: 0, y: 0, w: DEFAULT_W, h: DEFAULT_H,
      color: colorIndex(c.color) ?? 0, createdAt: now, parentId, role: c.role ?? 'note',
      pinnedMass: Math.min(MAX_PIN, Math.max(0, c.pin ?? 0)), folded: false, parked: args.capture === true,
      done: c.role === 'action' && c.done === true,
      ...(c.body != null && checkBody(c.body) ? { body: checkBody(c.body) } : {}),
    })
  })
  for (const c of fresh) if (c.parentId === c.id) throw new UserError('A card cannot be inside itself.')
  // A nesting loop among the new cards would hide them all.
  for (const c of fresh) {
    const seen = new Set<string>()
    let cur: string | null = c.id
    while (cur && !seen.has(cur)) { seen.add(cur); cur = fresh.find((f) => f.id === cur)?.parentId ?? null }
    if (cur) throw new UserError('The "inside" refs form a loop.')
  }

  const edges: Edge[] = []
  const pairs = new Set([...g.edges.values()].map((e) => `${e.from}>${e.to}`))
  const skipped: string[] = []
  for (const l of args.links ?? []) {
    const from = refOrId(l.from), to = refOrId(l.to)
    if (from === to) { skipped.push(`${l.from}→${l.to} (self)`); continue }
    if (pairs.has(`${from}>${to}`)) { skipped.push(`${l.from}→${l.to} (exists)`); continue }
    pairs.add(`${from}>${to}`)
    edges.push(makeEdge(newId(), from, to, l, now))
  }

  // Place each level's new cards: explicit x/y wins; the rest are tidied as a group and put in open space.
  const placed = new Map<string, Card>(fresh.map((c) => [c.id, c]))
  if (!args.capture) {
    const byLevel = new Map<string | null, Card[]>()
    for (const c of fresh) (byLevel.get(c.parentId) ?? byLevel.set(c.parentId, []).get(c.parentId)!).push(c)
    const explicit = new Map(args.cards.filter((c) => c.x != null && c.y != null).map((c) => [ids.get(c.ref)!, { x: c.x!, y: c.y! }]))
    for (const [lvl, group] of byLevel) {
      const auto = group.filter((c) => !explicit.has(c.id))
      for (const c of group) if (explicit.has(c.id)) placed.set(c.id, { ...c, x: snap(explicit.get(c.id)!.x), y: snap(explicit.get(c.id)!.y) })
      if (!auto.length) continue
      const autoIds = new Set(auto.map((c) => c.id))
      const sub = Graph.of(auto, edges.filter((e) => autoIds.has(e.from) && autoIds.has(e.to)))
      const pos = tidy(sub)
      const laid = auto.map((c) => ({ ...c, ...pos.get(c.id)! }))
      const box = laid.map(cardRect).reduce(union)
      const occupied = [
        ...[...g.level(lvl).cards.values()].map(cardRect),
        ...group.filter((c) => explicit.has(c.id)).map((c) => cardRect(placed.get(c.id)!)),
      ]
      const anchor = near && near.parentId === lvl && !near.parked ? cardRect(near) : undefined
      const at = occupied.length ? openArea(occupied, { w: box.right - box.left, h: box.bottom - box.top }, anchor) : { x: 0, y: 0 }
      for (const c of laid) placed.set(c.id, { ...c, x: snap(c.x - box.left + at.x), y: snap(c.y - box.top + at.y) })
    }
  }

  const ops: Op[] = [...[...placed.values()].map((card) => ({ type: 'putCard' as const, card })), ...edges.map((edge) => ({ type: 'putEdge' as const, edge }))]
  const where = args.capture ? 'to the capture stack' : level ? `inside ${title(g.cards.get(level)!)}` : 'on the root canvas'
  return {
    ops, level,
    summary: `Added ${plural(fresh.length, 'card')}${edges.length ? ` and ${plural(edges.length, 'link')}` : ''} ${where}`,
    result: { ids: Object.fromEntries([...ids].map(([r, id]) => [r, id])), skippedLinks: skipped },
  }
}

function makeEdge(id: string, from: string, to: string, l: { kind?: Kind; weight?: number; label?: string }, now: number): Edge {
  if (l.kind && !KINDS.includes(l.kind)) throw new UserError(`kind must be one of ${KINDS.join(', ')}`)
  const weight = l.weight ?? 1
  if (![1, 2, 3].includes(weight)) throw new UserError('weight must be 1, 2 or 3')
  return { id, from, to, createdAt: now, kind: l.kind ?? 'flows', weight, label: cleanLabel(l.label) }
}

// ------------------------------------------------------------------ edit cards

export interface CardUpdate {
  card: string
  text?: string
  /** Replaces the page body; "" removes it. */
  body?: string
  role?: Role
  color?: number | string
  pin?: number
  done?: boolean
  folded?: boolean
}

export function updateCards(g: Graph, updates: CardUpdate[]): Plan {
  const ops: Op[] = []
  let level: string | null = null
  for (const u of updates) {
    let c = resolveCard(g, u.card)
    level = c.parentId
    if (u.text !== undefined) c = sized({ ...c, text: checkText(u.text) })
    if (u.body !== undefined) c = withBody(c, checkBody(u.body))
    if (u.role !== undefined) {
      if (!ROLES.includes(u.role)) throw new UserError(`role must be one of ${ROLES.join(', ')}`)
      if (u.role !== c.role) c = { ...c, role: u.role, done: false } // like cycleRole
    }
    const color = colorIndex(u.color)
    if (color !== undefined) c = { ...c, color }
    if (u.pin !== undefined) {
      if (![0, 1, 2].includes(u.pin)) throw new UserError('pin must be 0, 1 or 2')
      c = { ...c, pinnedMass: u.pin }
    }
    if (u.done !== undefined) {
      if (c.role !== 'action' && u.done) throw new UserError(`${title(c)} isn't an action; set role "action" first.`)
      c = { ...c, done: u.done }
    }
    if (u.folded !== undefined) c = { ...c, folded: u.folded }
    ops.push({ type: 'putCard', card: c })
  }
  return { ops, level, summary: `Edited ${plural(updates.length, 'card')}` }
}

export function moveCards(g: Graph, moves: { card: string; x?: number; y?: number; dx?: number; dy?: number }[]): Plan {
  const ops: Op[] = moves.map((m) => {
    const c = resolveCard(g, m.card)
    const x = m.x ?? c.x + (m.dx ?? 0)
    const y = m.y ?? c.y + (m.dy ?? 0)
    return { type: 'putCard', card: { ...c, x: snap(x), y: snap(y) } }
  })
  const first = resolveCard(g, moves[0]?.card ?? '')
  return { ops, level: first.parentId, summary: `Moved ${plural(moves.length, 'card')}` }
}

export function duplicateCards(g: Graph, refs: string[], newId: () => string, now: number): Plan {
  const src = refs.map((r) => resolveCard(g, r))
  const ids = new Map(src.map((c) => [c.id, newId()]))
  const cards = src.map((c) => ({ ...c, id: ids.get(c.id)!, x: c.x + 24, y: c.y + 24, createdAt: now }))
  const edges = g.liveEdges.filter((e) => ids.has(e.from) && ids.has(e.to))
    .map((e) => ({ ...e, id: newId(), from: ids.get(e.from)!, to: ids.get(e.to)!, createdAt: now }))
  return {
    ops: [...cards.map((card) => ({ type: 'putCard' as const, card })), ...edges.map((edge) => ({ type: 'putEdge' as const, edge }))],
    level: src[0]?.parentId ?? null,
    summary: `Duplicated ${plural(cards.length, 'card')}`,
    result: { ids: Object.fromEntries([...ids]) },
  }
}

/** Deleting a card deletes everything nested inside it and every link touching them (deleteSelection). */
export function deleteCards(g: Graph, refs: string[]): Plan {
  const picked = refs.map((r) => resolveCard(g, r))
  const ids = new Set(picked.flatMap((c) => [...g.descendantsOf(c.id)]))
  const edges = g.edgesOf(ids).map((e) => e.id)
  const nested = ids.size - new Set(picked.map((c) => c.id)).size
  return {
    ops: [...edges.map((id) => ({ type: 'deleteEdge' as const, id })), ...[...ids].map((id) => ({ type: 'deleteCard' as const, id }))],
    level: picked[0]?.parentId ?? null,
    summary: `Deleted ${plural(picked.length, 'card')}${nested ? ` (and ${nested} inside them)` : ''}`,
  }
}

// ------------------------------------------------------------------ links

export function link(g: Graph, links: NewLink[], newId: () => string, now: number): Plan {
  const pairs = new Set([...g.edges.values()].map((e) => `${e.from}>${e.to}`))
  const ops: Op[] = []
  const skipped: string[] = []
  for (const l of links) {
    const from = resolveCard(g, l.from).id, to = resolveCard(g, l.to).id
    if (from === to) { skipped.push(`${l.from}→${l.to} (self)`); continue }
    if (pairs.has(`${from}>${to}`)) { skipped.push(`${l.from}→${l.to} (exists)`); continue }
    pairs.add(`${from}>${to}`)
    ops.push({ type: 'putEdge', edge: makeEdge(newId(), from, to, l, now) })
  }
  const lvl = ops[0] && ops[0].type === 'putEdge' ? g.cards.get(ops[0].edge.from)?.parentId ?? null : null
  return { ops, level: lvl, summary: `Linked ${plural(ops.length, 'pair')}`, result: { skipped } }
}

export interface LinkUpdate {
  link: LinkRef
  kind?: Kind
  weight?: number
  label?: string | null
  reverse?: boolean
  from?: string
  to?: string
}

export function updateLinks(g: Graph, updates: LinkUpdate[]): Plan {
  let work = g
  const ops: Op[] = []
  for (const u of updates) {
    let e = resolveEdge(work, u.link)
    if (u.kind !== undefined) {
      if (!KINDS.includes(u.kind)) throw new UserError(`kind must be one of ${KINDS.join(', ')}`)
      e = { ...e, kind: u.kind }
    }
    if (u.weight !== undefined) {
      if (![1, 2, 3].includes(u.weight)) throw new UserError('weight must be 1, 2 or 3')
      e = { ...e, weight: u.weight }
    }
    if (u.label !== undefined) e = { ...e, label: cleanLabel(u.label) }
    if (u.from !== undefined) e = { ...e, from: resolveCard(work, u.from).id }
    if (u.to !== undefined) e = { ...e, to: resolveCard(work, u.to).id }
    if (u.reverse) e = { ...e, from: e.to, to: e.from }
    if (e.from === e.to) throw new UserError('A link cannot join a card to itself.')
    if ([...work.edges.values()].some((x) => x.id !== e.id && x.from === e.from && x.to === e.to)) {
      throw new UserError(`A link ${short(e.from)} → ${short(e.to)} already exists.`)
    }
    const op: Op = { type: 'putEdge', edge: e }
    ops.push(op)
    work = applying(work, [op])
  }
  return { ops, level: null, summary: `Changed ${plural(updates.length, 'link')}` }
}

export function unlink(g: Graph, refs: LinkRef[]): Plan {
  const ids = [...new Set(refs.map((r) => resolveEdge(g, r).id))]
  return { ops: ids.map((id) => ({ type: 'deleteEdge', id })), level: null, summary: `Removed ${plural(ids.length, 'link')}` }
}

// ------------------------------------------------------------------ levels

/**
 * Moves cards to another level ([into] null = root), keeping their layout as a group. Into a card:
 * below whatever is already inside. Up to the parent's level: next to the card they were inside.
 */
export function moveToLevel(g: Graph, refs: string[], into: string | null, verb = 'Moved'): Plan {
  const target = into == null ? null : resolveCard(g, into)
  const moving = refs.map((r) => resolveCard(g, r)).filter((c) => c.parentId !== (target?.id ?? null) || c.parked)
  for (const c of moving) {
    if (target && g.descendantsOf(c.id).has(target.id)) throw new UserError(`Can't put ${title(c)} inside itself or a card nested in it.`)
  }
  if (!moving.length) return { ops: [], level: target?.id ?? null, summary: 'Nothing to move' }
  const tid = target?.id ?? null
  const group = moving.map(cardRect).reduce(union)
  const size = { w: group.right - group.left, h: group.bottom - group.top }
  const occupied = [...g.level(tid).cards.values()].filter((c) => !moving.includes(c)).map(cardRect)
  // Lifting out: next to the card they came from, if it is on the target level.
  const from = moving[0].parentId ? g.cards.get(moving[0].parentId) : undefined
  let at: Pt
  if (from && from.parentId === tid) at = openArea(occupied, size, cardRect(from))
  else if (occupied.length && target) { const b = occupied.reduce(union); at = { x: snap(b.left), y: snap(b.bottom + 96) } }
  else if (occupied.length) at = openArea(occupied, size)
  else at = { x: snap(-size.w / 2), y: snap(-size.h / 2) }
  const ops: Op[] = moving.map((c) => ({
    type: 'putCard', card: { ...c, parentId: tid, parked: false, x: snap(c.x - group.left + at.x), y: snap(c.y - group.top + at.y) },
  }))
  return { ops, level: tid, summary: `${verb} ${plural(moving.length, 'card')} ${target ? `inside ${title(target)}` : 'to the root canvas'}` }
}

/** Moves cards up one level, next to the card they were inside (liftOut). */
export function liftOut(g: Graph, refs: string[]): Plan {
  const cards = refs.map((r) => resolveCard(g, r))
  const parents = new Set(cards.map((c) => c.parentId))
  if (parents.size !== 1) throw new UserError('Lift cards from one level at a time.')
  const parentId = [...parents][0]
  if (parentId == null) throw new UserError('Those cards are already on the root canvas.')
  const parent = g.cards.get(parentId)!
  return moveToLevel(g, refs, parent.parentId, 'Lifted')
}

/** The app's Nest button: tuck the card's downstream branch (or else its direct neighbours) inside it. */
export function nestConnected(g: Graph, ref: string): Plan {
  const card = resolveCard(g, ref)
  const level = g.level(card.parentId)
  let ids = level.branchOf(card.id)
  if (!ids.size) {
    ids = new Set(level.liveEdges.flatMap((e) => (e.from === card.id ? [e.to] : e.to === card.id ? [e.from] : [])).filter((id) => level.cards.has(id) && id !== card.id))
  }
  const moving = [...ids].map((id) => g.cards.get(id)!).filter((c) => !g.descendantsOf(c.id).has(card.id))
  if (!moving.length) throw new UserError(`Nothing is connected to ${title(card)} to nest.`)
  const plan = moveToLevel(g, moving.map((c) => c.id), card.id, 'Nested')
  if (card.folded) plan.ops.push({ type: 'putCard', card: { ...card, folded: false } })
  return plan
}

// ------------------------------------------------------------------ stack, layout, merge, import

/** Deals stacked cards onto a level in open space (fanOut). */
export function deal(g: Graph, refs: string[] | undefined, levelRef: string | null | undefined): Plan {
  const level = resolveLevel(g, levelRef)
  const cards = refs?.length ? refs.map((r) => resolveCard(g, r)).filter((c) => c.parked) : g.parked
  if (!cards.length) throw new UserError('The capture stack is empty.')
  const occupied = [...g.level(level).cards.values()].map(cardRect)
  const b = occupied.length ? occupied.reduce(union) : null
  const around = b ? { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2 } : { x: 0, y: 0 }
  const spots = freeSpots(occupied, cards.map((c) => ({ w: c.w, h: c.h })), around)
  return {
    ops: cards.map((c, i) => ({ type: 'putCard', card: { ...c, parked: false, parentId: level, x: spots[i].x, y: spots[i].y } })),
    level,
    summary: `Dealt ${plural(cards.length, 'card')} from the stack`,
  }
}

export function tidyLevel(g: Graph, levelRef: string | null | undefined, mode: 'hierarchy' | 'gravity'): Plan {
  const level = resolveLevel(g, levelRef)
  const scene = g.scene(level)
  const pos = mode === 'gravity' ? gravity(scene) : tidy(scene)
  const ops: Op[] = []
  for (const [id, p] of pos) {
    const c = g.cards.get(id)!
    if (c.x !== p.x || c.y !== p.y) ops.push({ type: 'putCard', card: { ...c, x: p.x, y: p.y } })
  }
  return { ops, level, summary: `${mode === 'gravity' ? 'Gravity' : 'Hierarchy'} tidy` }
}

/**
 * Merges [merge] into [keep]: their links are re-pointed to [keep] (dropping duplicates and
 * self-links), cards nested in them move inside [keep], their text is appended, then they're deleted.
 */
export function mergeCards(g: Graph, keepRef: string, mergeRefs: string[], appendText = true): Plan {
  const keep = resolveCard(g, keepRef)
  const gone = mergeRefs.map((r) => resolveCard(g, r)).filter((c) => c.id !== keep.id)
  if (!gone.length) throw new UserError('Nothing to merge.')
  const goneIds = new Set(gone.map((c) => c.id))
  for (const c of gone) if (g.descendantsOf(c.id).has(keep.id)) throw new UserError(`${title(keep)} is inside ${title(c)}; merge the other way round.`)
  const ops: Op[] = []
  let text = keep.text
  if (appendText) {
    for (const c of gone) {
      const t = c.text.trim()
      if (t && !text.split('\n').some((l) => l.trim().toLowerCase() === t.toLowerCase())) text = `${text}\n${t}`
    }
  }
  // Pages keep their content: bodies are appended after the kept card's own.
  const bodies = [keep, ...gone].map((c) => c.body?.trim()).filter((b): b is string => !!b)
  const body = bodies.length ? checkBody(bodies.join('\n\n')) : undefined
  ops.push({ type: 'putCard', card: sized({ ...withBody(keep, body), text: checkText(text), pinnedMass: Math.max(keep.pinnedMass, ...gone.map((c) => c.pinnedMass)) }) })
  const pairs = new Set([...g.edges.values()].filter((e) => !goneIds.has(e.from) && !goneIds.has(e.to)).map((e) => `${e.from}>${e.to}`))
  for (const e of g.edgesOf(goneIds)) {
    const from = goneIds.has(e.from) ? keep.id : e.from
    const to = goneIds.has(e.to) ? keep.id : e.to
    if (from === to || pairs.has(`${from}>${to}`)) { ops.push({ type: 'deleteEdge', id: e.id }); continue }
    pairs.add(`${from}>${to}`)
    ops.push({ type: 'putEdge', edge: { ...e, from, to } })
  }
  for (const c of g.cards.values()) if (c.parentId && goneIds.has(c.parentId)) ops.push({ type: 'putCard', card: { ...c, parentId: keep.id } })
  for (const id of goneIds) ops.push({ type: 'deleteCard', id })
  return { ops, level: keep.parentId, summary: `Merged ${plural(gone.length, 'card')} into ${title(keep)}` }
}

export function importBackup(g: Graph, json: string, newId: () => string, now: number): Plan {
  let imported: Graph
  try {
    imported = fromJson(json)
  } catch (e) {
    throw new UserError((e as Error).message)
  }
  const ops = importOps(g, imported, newId, now)
  return { ops, level: null, summary: `Imported ${plural(imported.cards.size, 'card')} and ${plural(imported.liveEdges.length, 'link')}` }
}

/** Near-duplicate cards on the whole map: same normalised text, or word-set Jaccard ≥ [threshold]. */
export function findDuplicates(g: Graph, threshold = 0.8): { a: Card; b: Card; score: number }[] {
  const norm = (t: string) => t.toLowerCase().replace(/[^\p{L}\p{N}\s]/gu, ' ').replace(/\s+/g, ' ').trim()
  const cards = [...g.cards.values()].filter((c) => norm(c.text))
  const words = new Map(cards.map((c) => [c.id, new Set(norm(c.text).split(' '))]))
  const out: { a: Card; b: Card; score: number }[] = []
  for (let i = 0; i < cards.length; i++) for (let j = i + 1; j < cards.length; j++) {
    const a = cards[i], b = cards[j]
    let score: number
    if (norm(a.text) === norm(b.text)) score = 1
    else {
      const wa = words.get(a.id)!, wb = words.get(b.id)!
      const inter = [...wa].filter((w) => wb.has(w)).length
      score = inter / (wa.size + wb.size - inter)
    }
    if (score >= threshold) out.push({ a, b, score: Math.round(score * 100) / 100 })
  }
  return out.sort((x, y) => y.score - x.score)
}

