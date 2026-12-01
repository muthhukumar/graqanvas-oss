/** JSON backup (format "graqanvas" v3) and Mermaid, ported from Export.kt. */
import { cleanLabel, COLOR_COUNT, DEFAULT_H, DEFAULT_W, kindOf, MAX_BODY, MAX_PIN, MAX_TEXT, ROLE_GLYPH, roleOf, type Card, type Edge } from './model.js'
import { Graph, snap } from './graph.js'
import type { Op } from './ops.js'

const reading = (a: Card, b: Card) => a.y - b.y || a.x - b.x

export function toJson(graph: Graph): string {
  const file = {
    app: 'graqanvas',
    version: 3,
    cards: [...graph.cards.values()].sort(reading).map((c) => ({
      id: c.id, text: c.text, x: c.x, y: c.y, w: c.w, h: c.h, color: c.color, parentId: c.parentId, role: c.role,
      pinnedMass: c.pinnedMass, folded: c.folded, parked: c.parked, done: c.done, createdAt: c.createdAt, status: null,
      ...(c.body ? { body: c.body } : {}),
    })),
    edges: graph.liveEdges.map((e) => ({ id: e.id, from: e.from, to: e.to, kind: e.kind, weight: e.weight, label: e.label, polarity: null, tag: null })),
  }
  return JSON.stringify(file, null, 4)
}

const finite = (v: unknown, d: number): number => (typeof v === 'number' && Number.isFinite(v) ? v : d)
const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v))

/** Parses a backup; throws a readable Error when it isn't one. */
export function fromJson(text: string): Graph {
  let file: { app?: unknown; cards?: unknown; edges?: unknown }
  try {
    file = JSON.parse(text)
  } catch {
    throw new Error("That isn't a Canvas backup.")
  }
  if (file?.app !== 'graqanvas' || !Array.isArray(file.cards)) throw new Error("That isn't a Canvas backup.")
  const raw = file.cards as Record<string, unknown>[]
  const ids = new Set(raw.map((c) => String(c.id)))
  const cards = new Map<string, Card>()
  for (const c of raw) {
    const id = String(c.id)
    const parent = typeof c.parentId === 'string' && ids.has(c.parentId) && c.parentId !== id ? c.parentId : null
    cards.set(id, {
      id, text: String(c.text ?? '').slice(0, MAX_TEXT), x: finite(c.x, 0), y: finite(c.y, 0),
      w: clamp(finite(c.w, DEFAULT_W), 1, 4000), h: clamp(finite(c.h, DEFAULT_H), 1, 4000),
      color: clamp(Math.trunc(finite(c.color, 0)), 0, COLOR_COUNT - 1), createdAt: finite(c.createdAt, 0), parentId: parent,
      role: roleOf(c.role), pinnedMass: clamp(Math.trunc(finite(c.pinnedMass, 0)), 0, MAX_PIN), folded: c.folded === true,
      parked: c.parked === true || c.status === 'parked', done: c.done === true,
      ...(typeof c.body === 'string' && c.body.trim() ? { body: c.body.slice(0, MAX_BODY) } : {}),
    })
  }
  breakParentCycles(cards)
  const edges = new Map<string, Edge>()
  for (const e of (Array.isArray(file.edges) ? file.edges : []) as Record<string, unknown>[]) {
    const from = String(e.from), to = String(e.to)
    if (!cards.has(from) || !cards.has(to) || from === to) continue
    edges.set(String(e.id), {
      id: String(e.id), from, to, createdAt: 0, kind: kindOf(e.kind, e.polarity),
      weight: clamp(Math.trunc(finite(e.weight, 1)), 1, 3),
      label: cleanLabel(typeof e.label === 'string' ? e.label : typeof e.tag === 'string' ? e.tag : null),
    })
  }
  return new Graph(cards, edges)
}

function breakParentCycles(cards: Map<string, Card>): void {
  for (const c of [...cards.values()]) {
    const seen = new Set<string>()
    let cur: string | null = c.id
    while (cur != null && !seen.has(cur)) { seen.add(cur); cur = cards.get(cur)?.parentId ?? null }
    if (cur != null) cards.set(cur, { ...cards.get(cur)!, parentId: null })
  }
}

/** Ops that add [imported] to the right of [current]'s root level, with fresh ids. */
export function importOps(current: Graph, imported: Graph, newId: () => string, now: number): Op[] {
  if (!imported.cards.size) return []
  const src = imported.scene(null).bounds() ?? imported.bounds()!
  const dst = current.scene(null).bounds()
  const shiftX = dst == null ? -src.left : dst.right + 120 - src.left
  const shiftY = dst == null ? -src.top : dst.top - src.top
  const ids = new Map([...imported.cards.keys()].map((id) => [id, newId()]))
  const cards: Op[] = [...imported.cards.values()].map((c) => {
    const root = c.parentId == null
    return { type: 'putCard', card: {
      ...c, id: ids.get(c.id)!, parentId: c.parentId == null ? null : ids.get(c.parentId)!, createdAt: now,
      x: root ? snap(c.x + shiftX) : c.x, y: root ? snap(c.y + shiftY) : c.y,
    } }
  })
  const edges: Op[] = imported.liveEdges.map((e) => ({ type: 'putEdge', edge: { ...e, id: newId(), from: ids.get(e.from)!, to: ids.get(e.to)!, createdAt: now } }))
  return [...cards, ...edges]
}

export function toMermaid(graph: Graph): string {
  const cards = [...graph.cards.values()].sort((a, b) => a.y - b.y || a.x - b.x || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))
  const ids = new Map(cards.map((c, i) => [c.id, i + 1]))
  let s = 'graph LR\n'
  for (const c of cards) {
    const glyph = c.role === 'action' && c.done ? '☑' : ROLE_GLYPH[c.role]
    s += `    n${ids.get(c.id)}["${glyph ? glyph + ' ' : ''}${mermaidLabel(c.text)}"]\n`
  }
  for (const e of graph.liveEdges.sort((a, b) => ids.get(a.from)! - ids.get(b.from)! || ids.get(a.to)! - ids.get(b.to)!)) {
    const heavy = e.weight >= 3
    const arrow = { flows: heavy ? '==>' : '-->', supports: heavy ? '==o' : '--o', conflicts: heavy ? '==x' : '-.-x', associates: heavy ? '===' : '-.-' }[e.kind]
    s += `    n${ids.get(e.from)} ${arrow}${e.label ? `|"${mermaidLabel(e.label)}"|` : ''} n${ids.get(e.to)}\n`
  }
  return s
}

function mermaidLabel(text: string): string {
  const t = text.trim() || ' '
  return t.replace(/&/g, '#amp;').replace(/"/g, '#quot;').replace(/</g, '#lt;').replace(/>/g, '#gt;').replace(/\r\n/g, '\n').replace(/\n/g, '<br/>')
}
