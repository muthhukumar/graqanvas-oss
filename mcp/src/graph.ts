/** Graph queries ported from Model.kt (Graph) and small geometry helpers. */
import type { Card, Edge } from './model.js'

export interface Pt { x: number; y: number }
export interface Rect { left: number; top: number; right: number; bottom: number }
export interface Size { w: number; h: number }

export const GRID = 24
/** Cards snap to half the grid when placed. */
export const snap = (v: number): number => Math.round(v / (GRID / 2)) * (GRID / 2)

export const rectOf = (x: number, y: number, w: number, h: number): Rect => ({ left: x, top: y, right: x + w, bottom: y + h })
export const cardRect = (c: Card): Rect => rectOf(c.x, c.y, c.w, c.h)
export const union = (a: Rect, b: Rect): Rect => ({
  left: Math.min(a.left, b.left), top: Math.min(a.top, b.top), right: Math.max(a.right, b.right), bottom: Math.max(a.bottom, b.bottom),
})
export const inflate = (r: Rect, d: number): Rect => ({ left: r.left - d, top: r.top - d, right: r.right + d, bottom: r.bottom + d })
/** Compose's Rect.overlaps: strict on every side. */
export const overlaps = (a: Rect, b: Rect): boolean => !(a.right <= b.left || b.right <= a.left || a.bottom <= b.top || b.bottom <= a.top)
export const center = (r: Rect): Pt => ({ x: (r.left + r.right) / 2, y: (r.top + r.bottom) / 2 })

export class Graph {
  constructor(
    readonly cards: Map<string, Card> = new Map(),
    readonly edges: Map<string, Edge> = new Map(),
  ) {}

  static of(cards: Card[], edges: Edge[] = []): Graph {
    return new Graph(new Map(cards.map((c) => [c.id, c])), new Map(edges.map((e) => [e.id, e])))
  }

  /** Edges whose both ends exist and aren't a self-loop. */
  get liveEdges(): Edge[] {
    return [...this.edges.values()].filter((e) => this.cards.has(e.from) && this.cards.has(e.to) && e.from !== e.to)
  }

  edgesOf(ids: Set<string>): Edge[] {
    return [...this.edges.values()].filter((e) => ids.has(e.from) || ids.has(e.to))
  }

  hasEdge(from: string, to: string): boolean {
    for (const e of this.edges.values()) if (e.from === from && e.to === to) return true
    return false
  }

  bounds(): Rect | null {
    let r: Rect | null = null
    for (const c of this.cards.values()) r = r ? union(r, cardRect(c)) : cardRect(c)
    return r
  }

  /** Placed cards on one level ([parentId] null = root), not counting the capture stack. */
  level(parentId: string | null): Graph {
    return new Graph(new Map([...this.cards].filter(([, c]) => c.parentId === parentId && !c.parked)), this.edges)
  }

  /** One canvas level as drawn: placed cards minus those folded away, and the edges between them. */
  scene(parentId: string | null): Graph {
    const level = this.level(parentId)
    const hidden = level.foldedAway()
    const cards = new Map([...level.cards].filter(([id]) => !hidden.has(id)))
    const edges = new Map([...this.edges].filter(([, e]) => cards.has(e.from) && cards.has(e.to) && e.from !== e.to))
    return new Graph(cards, edges)
  }

  foldedAway(): Set<string> {
    const hidden = new Set<string>()
    for (const c of this.cards.values()) if (c.folded) for (const id of this.branchOf(c.id)) hidden.add(id)
    return hidden
  }

  /** Everything downstream of [rootId] that isn't also fed from outside the branch. */
  branchOf(rootId: string): Set<string> {
    const live = this.liveEdges
    const out = groupBy(live, (e) => e.from)
    const reach = new Set<string>()
    const stack = [rootId]
    while (stack.length) {
      const v = stack.pop()!
      for (const e of out.get(v) ?? []) if (e.to !== rootId && !reach.has(e.to)) { reach.add(e.to); stack.push(e.to) }
    }
    const incoming = groupBy(live, (e) => e.to)
    let changed = true
    while (changed) {
      changed = false
      for (const v of [...reach]) {
        if ((incoming.get(v) ?? []).some((e) => e.from !== rootId && !reach.has(e.from))) { reach.delete(v); changed = true }
      }
    }
    return reach
  }

  /** Cards waiting in the capture stack, oldest first. */
  get parked(): Card[] {
    return [...this.cards.values()].filter((c) => c.parked).sort((a, b) => a.createdAt - b.createdAt)
  }

  /** [id] and every card nested under it, at any depth. */
  descendantsOf(id: string): Set<string> {
    const children = groupBy([...this.cards.values()], (c) => c.parentId ?? '')
    const out = new Set<string>()
    const stack = [id]
    while (stack.length) {
      const v = stack.pop()!
      if (out.has(v)) continue
      out.add(v)
      for (const c of children.get(v) ?? []) stack.push(c.id)
    }
    return out
  }

  /** Root → … → [parentId] (empty for the root canvas). */
  pathTo(parentId: string | null): Card[] {
    const path: Card[] = []
    const seen = new Set<string>()
    let cur = parentId
    while (cur != null && !seen.has(cur)) {
      seen.add(cur)
      const c = this.cards.get(cur)
      if (!c) break
      path.push(c)
      cur = c.parentId
    }
    return path.reverse()
  }
}

export function groupBy<T, K>(items: Iterable<T>, key: (t: T) => K): Map<K, T[]> {
  const m = new Map<K, T[]>()
  for (const t of items) {
    const k = key(t)
    const list = m.get(k)
    if (list) list.push(t)
    else m.set(k, [t])
  }
  return m
}
