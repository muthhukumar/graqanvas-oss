/**
 * Layouts ported from Layout.kt (Hierarchy tidy: layered, left → right) and ForceLayout.kt
 * (Gravity tidy, overlap removal, free-spot search). Same constants, same results.
 */
import type { Card } from './model.js'
import { center, inflate, overlaps, rectOf, snap, type Graph, type Pt, type Rect, type Size } from './graph.js'

const GAP_X = 96
const GAP_Y = 28
const GAP_COMPONENT = 72
const GAP_GRID = 24
const GAP = 28

const byReading = (a: Card, b: Card) => a.y - b.y || a.x - b.x || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0)
const byId = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0)

/** Hierarchy tidy: top-left corner positions for every card in [graph] (one scene). */
export function tidy(graph: Graph): Map<string, Pt> {
  const cards = [...graph.cards.values()].sort(byReading)
  if (!cards.length) return new Map()
  const ids = cards.map((c) => c.id)
  const index = new Map(ids.map((id, i) => [id, i]))
  const seenPair = new Set<string>()
  const edges: [number, number][] = []
  for (const e of graph.liveEdges) {
    const a = index.get(e.from)!, b = index.get(e.to)!
    const k = `${a},${b}`
    if (!seenPair.has(k)) { seenPair.add(k); edges.push([a, b]) }
  }
  const n = ids.length
  const out: number[][] = Array.from({ length: n }, () => [])
  const und: number[][] = Array.from({ length: n }, () => [])
  for (const [a, b] of edges) { out[a].push(b); und[a].push(b); und[b].push(a) }

  const comp = new Array<number>(n).fill(-1)
  const components: number[][] = []
  for (let s = 0; s < n; s++) {
    if (comp[s] !== -1 || !und[s].length) continue
    const members: number[] = []
    const stack = [s]
    comp[s] = components.length
    while (stack.length) {
      const v = stack.pop()!
      members.push(v)
      for (const w of und[v]) if (comp[w] === -1) { comp[w] = components.length; stack.push(w) }
    }
    components.push(members.sort((a, b) => a - b))
  }
  const isolated = [...Array(n).keys()].filter((i) => !und[i].length)

  const pos = new Map<string, Pt>()
  let cursorY = 0
  for (const members of components) {
    const placed = layoutComponent(members, out, cards)
    for (const [v, p] of placed) pos.set(ids[v], { x: p.x, y: p.y + cursorY })
    const bottom = Math.max(...placed.map(([v, p]) => p.y + cards[v].h))
    cursorY += bottom + GAP_COMPONENT
  }

  if (isolated.length) {
    const cols = Math.min(5, Math.max(1, Math.ceil(Math.sqrt(isolated.length))))
    const cellW = Math.max(...isolated.map((v) => cards[v].w)) + GAP_GRID
    let rowTop = cursorY
    for (let i = 0; i < isolated.length; i += cols) {
      const row = isolated.slice(i, i + cols)
      row.forEach((v, j) => pos.set(ids[v], { x: j * cellW, y: rowTop }))
      rowTop += Math.max(...row.map((v) => cards[v].h)) + GAP_GRID
    }
  }

  const oldLeft = Math.min(...cards.map((c) => c.x))
  const oldTop = Math.min(...cards.map((c) => c.y))
  const newLeft = Math.min(...[...pos.values()].map((p) => p.x))
  const newTop = Math.min(...[...pos.values()].map((p) => p.y))
  const result = new Map<string, Pt>()
  for (const [id, p] of pos) result.set(id, { x: snap(p.x + oldLeft - newLeft), y: snap(p.y + oldTop - newTop) })
  return result
}

function layoutComponent(members: number[], out: number[][], cards: Card[]): [number, Pt][] {
  const set = new Set(members)
  const state = new Map<number, number>()
  const dag = new Map<number, number[]>(members.map((m) => [m, []]))
  const dfs = (v: number) => {
    state.set(v, 1)
    for (const w of out[v]) {
      if (!set.has(w)) continue
      const s = state.get(w)
      if (s === 1) continue
      dag.get(v)!.push(w)
      if (s !== 2) dfs(w)
    }
    state.set(v, 2)
  }
  const indeg = new Map<number, number>(members.map((m) => [m, 0]))
  for (const v of members) for (const w of out[v]) if (set.has(w)) indeg.set(w, indeg.get(w)! + 1)
  for (const v of [...members.filter((m) => indeg.get(m) === 0), ...members]) if (!state.has(v)) dfs(v)

  const inDag = new Map<number, number>(members.map((m) => [m, 0]))
  for (const ws of dag.values()) for (const w of ws) inDag.set(w, inDag.get(w)! + 1)
  const layer = new Map<number, number>(members.map((m) => [m, 0]))
  const queue = members.filter((m) => inDag.get(m) === 0)
  while (queue.length) {
    const v = queue.shift()!
    for (const w of dag.get(v)!) {
      layer.set(w, Math.max(layer.get(w)!, layer.get(v)! + 1))
      inDag.set(w, inDag.get(w)! - 1)
      if (inDag.get(w) === 0) queue.push(w)
    }
  }
  const preds = new Map<number, number[]>(members.map((m) => [m, []]))
  for (const [v, ws] of dag) for (const w of ws) preds.get(w)!.push(v)

  const layerCount = Math.max(...layer.values()) + 1
  const layers = Array.from({ length: layerCount }, (_, l) => members.filter((m) => layer.get(m) === l))
  const rank = new Map<number, number>()
  const reindex = () => layers.forEach((ls) => ls.forEach((v, i) => rank.set(v, i)))
  const avg = (xs: number[]) => xs.reduce((a, b) => a + b, 0) / xs.length
  const sortBy = (ls: number[], key: (v: number) => number) => {
    const keyed = ls.map((v) => [v, key(v)] as const).sort((a, b) => a[1] - b[1])
    keyed.forEach(([v], i) => (ls[i] = v))
  }
  reindex()
  for (let it = 0; it < 4; it++) {
    for (let l = 1; l < layerCount; l++) {
      sortBy(layers[l], (v) => (preds.get(v)!.length ? avg(preds.get(v)!.map((p) => rank.get(p)!)) : rank.get(v)!))
      reindex()
    }
    for (let l = layerCount - 2; l >= 0; l--) {
      sortBy(layers[l], (v) => (dag.get(v)!.length ? avg(dag.get(v)!.map((p) => rank.get(p)!)) : rank.get(v)!))
      reindex()
    }
  }

  const heights = layers.map((ls) => ls.reduce((s, v) => s + cards[v].h, 0) + GAP_Y * (ls.length - 1))
  const tallest = Math.max(...heights)
  const result: [number, Pt][] = []
  let x = 0
  layers.forEach((ls, l) => {
    let y = (tallest - heights[l]) / 2
    for (const v of ls) { result.push([v, { x, y }]); y += cards[v].h + GAP_Y }
    x += Math.max(...ls.map((v) => cards[v].w)) + GAP_X
  })
  return result
}

// ------------------------------------------------------------------ gravity (ForceLayout.kt)

const add = (a: Pt, b: Pt): Pt => ({ x: a.x + b.x, y: a.y + b.y })
const sub = (a: Pt, b: Pt): Pt => ({ x: a.x - b.x, y: a.y - b.y })
const mul = (a: Pt, k: number): Pt => ({ x: a.x * k, y: a.y * k })
const len = (a: Pt): number => Math.hypot(a.x, a.y)
const mean = (ps: Pt[]): Pt => mul(ps.reduce(add, { x: 0, y: 0 }), 1 / ps.length)

/** Gravity tidy: force-directed, hubs central, conflicts apart, islands on an outer ring. */
export function gravity(graph: Graph): Map<string, Pt> {
  const cards = [...graph.cards.values()].sort((a, b) => byId(a.id, b.id))
  if (!cards.length) return new Map()
  const edges = graph.liveEdges
  const degree = new Map<string, number>()
  for (const e of edges) {
    degree.set(e.from, (degree.get(e.from) ?? 0) + e.weight)
    degree.set(e.to, (degree.get(e.to) ?? 0) + e.weight)
  }
  const connected = cards.filter((c) => (degree.get(c.id) ?? 0) > 0)
  const isolated = cards.filter((c) => (degree.get(c.id) ?? 0) === 0)
  const centerOf = (c: Card) => center(rectOf(c.x, c.y, c.w, c.h))
  const oldCenter = mean(cards.map(centerOf))
  const pos = new Map<string, Pt>()
  connected.forEach((c, i) => {
    const a = i * 2.399963
    pos.set(c.id, add(centerOf(c), mul({ x: Math.cos(a), y: Math.sin(a) }, 4 + i)))
  })

  if (connected.length) {
    const ids = connected.map((c) => c.id)
    const radius = new Map(connected.map((c) => [c.id, Math.sqrt(c.w * c.w + c.h * c.h) / 2]))
    const k = 140
    let temp = 240
    const mid = mean(ids.map((id) => pos.get(id)!))
    const maxDeg = Math.max(...connected.map((c) => degree.get(c.id)!))
    for (let iter = 0; iter < 320; iter++) {
      const disp = new Map<string, Pt>(ids.map((id) => [id, { x: 0, y: 0 }]))
      for (let i = 0; i < ids.length; i++) for (let j = i + 1; j < ids.length; j++) {
        const a = ids[i], b = ids[j]
        let d = sub(pos.get(a)!, pos.get(b)!)
        let dist = len(d)
        if (dist < 0.01) { d = { x: 0.1 * (i - j), y: 0.1 }; dist = len(d) }
        const reach = radius.get(a)! + radius.get(b)!
        const f = (k * k) / dist + (dist < reach ? (reach - dist) * 2 : 0)
        const push = mul(d, f / dist)
        disp.set(a, add(disp.get(a)!, push))
        disp.set(b, sub(disp.get(b)!, push))
      }
      for (const e of edges) {
        if (!pos.has(e.from) || !pos.has(e.to)) continue
        const d = sub(pos.get(e.from)!, pos.get(e.to)!)
        const dist = Math.max(len(d), 0.01)
        const rest = radius.get(e.from)! + radius.get(e.to)! + 150 - 30 * e.weight + (e.kind === 'conflicts' ? 140 : 0)
        const f = ((dist - rest) * (0.35 + 0.15 * e.weight) * dist) / k
        const pull = mul(d, f / dist)
        disp.set(e.from, sub(disp.get(e.from)!, pull))
        disp.set(e.to, add(disp.get(e.to)!, pull))
      }
      for (const id of ids) {
        const g = 0.02 + (0.1 * degree.get(id)!) / maxDeg
        disp.set(id, add(disp.get(id)!, mul(sub(mid, pos.get(id)!), g * 3)))
      }
      for (const id of ids) {
        const d = disp.get(id)!
        const l = len(d)
        if (l > 0.001) pos.set(id, add(pos.get(id)!, mul(d, Math.min(l, temp) / l)))
      }
      temp = Math.max(2, temp * 0.985)
    }
  }

  if (isolated.length) {
    const clusterCenter = pos.size ? mean([...pos.values()]) : oldCenter
    const clusterRadius = connected.length
      ? Math.max(...connected.map((c) => len(sub(pos.get(c.id)!, clusterCenter)) + Math.max(c.w, c.h) / 2))
      : 0
    const ringR = Math.max(clusterRadius + 180, (isolated.length * 210) / (2 * Math.PI))
    isolated.forEach((c, i) => {
      const a = -Math.PI / 2 + (2 * Math.PI * i) / isolated.length
      pos.set(c.id, add(clusterCenter, mul({ x: Math.cos(a), y: Math.sin(a) }, ringR)))
    })
  }

  const sizes = new Map(cards.map((c) => [c.id, { w: c.w, h: c.h }]))
  let tl = new Map(cards.map((c) => [c.id, sub(pos.get(c.id)!, { x: c.w / 2, y: c.h / 2 })]))
  tl = separate(tl, sizes)
  const newCenter = mean(cards.map((c) => add(tl.get(c.id)!, { x: c.w / 2, y: c.h / 2 })))
  const shift = sub(oldCenter, newCenter)
  const result = new Map<string, Pt>()
  for (const [id, p] of tl) result.set(id, { x: snap(p.x + shift.x), y: snap(p.y + shift.y) })
  return result
}

/** Pushes overlapping rectangles apart along the axis of least overlap. */
export function separate(topLeft: Map<string, Pt>, sizes: Map<string, Size>, gap = GAP): Map<string, Pt> {
  const p = new Map(topLeft)
  const ids = [...p.keys()].sort(byId)
  for (let it = 0; it < 200; it++) {
    let moved = false
    for (let i = 0; i < ids.length; i++) for (let j = i + 1; j < ids.length; j++) {
      const a = ids[i], b = ids[j]
      const sa = sizes.get(a)!, sb = sizes.get(b)!
      const ra = inflate(rectOf(p.get(a)!.x, p.get(a)!.y, sa.w, sa.h), gap / 2)
      const rb = inflate(rectOf(p.get(b)!.x, p.get(b)!.y, sb.w, sb.h), gap / 2)
      if (!overlaps(ra, rb)) continue
      const ox = Math.min(ra.right, rb.right) - Math.max(ra.left, rb.left)
      const oy = Math.min(ra.bottom, rb.bottom) - Math.max(ra.top, rb.top)
      const push = ox < oy
        ? { x: center(ra).x <= center(rb).x ? -ox / 2 : ox / 2, y: 0 }
        : { x: 0, y: center(ra).y <= center(rb).y ? -oy / 2 : oy / 2 }
      p.set(a, add(p.get(a)!, mul(push, 1.01)))
      p.set(b, sub(p.get(b)!, mul(push, 1.01)))
      moved = true
    }
    if (!moved) return p
  }
  return p
}

/** Free spots for [sizes] near [around], avoiding [occupied] and each other (a spiral over a coarse grid). */
export function freeSpots(occupied: Rect[], sizes: Size[], around: Pt): Pt[] {
  const taken = occupied.map((r) => inflate(r, GAP / 2))
  const result: Pt[] = []
  for (const s of sizes) {
    let spot: Pt | null = null
    for (let ring = 0; spot == null && ring < 60; ring++) {
      const steps = ring === 0 ? 1 : ring * 8
      for (let k = 0; k < steps; k++) {
        const a = (2 * Math.PI * k) / steps + ring * 0.5
        const c = { x: around.x + Math.cos(a) * ring * 110, y: around.y + Math.sin(a) * ring * 70 }
        const tl = { x: snap(c.x - s.w / 2), y: snap(c.y - s.h / 2) }
        const r = inflate(rectOf(tl.x, tl.y, s.w, s.h), GAP / 2)
        if (!taken.some((t) => overlaps(t, r))) { spot = tl; taken.push(r); break }
      }
    }
    result.push(spot ?? { x: around.x, y: around.y + 80 * result.length })
  }
  return result
}

/**
 * Where a new group of [size] goes on a level: just right of the anchor card if given, else to the
 * right of everything on the level, top-aligned; the slot is nudged down until it overlaps nothing.
 */
export function openArea(occupied: Rect[], size: Size, anchor?: Rect): Pt {
  const all = occupied.reduce<Rect | null>((u, r) => (u ? { left: Math.min(u.left, r.left), top: Math.min(u.top, r.top), right: Math.max(u.right, r.right), bottom: Math.max(u.bottom, r.bottom) } : r), null)
  if (!all) return { x: 0, y: 0 }
  let x = anchor ? anchor.right + GAP_X : all.right + 160
  let y = anchor ? anchor.top : all.top
  for (let i = 0; i < 400; i++) {
    const r = inflate(rectOf(x, y, size.w, size.h), GAP)
    const hit = occupied.filter((o) => overlaps(o, r))
    if (!hit.length) return { x: snap(x), y: snap(y) }
    y = Math.max(...hit.map((h) => h.bottom)) + GAP * 2
  }
  return { x: snap(all.right + 160), y: snap(all.top) }
}

