/** Graph intelligence ported from Lenses.kt: mass, Trace, Pathfinder, X-Ray, clusters, outline. */
import { directed, firstLine, type Card, type Edge } from './model.js'
import { Graph, groupBy } from './graph.js'

export const DEFAULT_HOPS = 3
const dirEdges = (scene: Graph) => scene.liveEdges.filter((e) => directed(e.kind))
const byId = (a: string, b: string) => (a < b ? -1 : a > b ? 1 : 0)

export function mass(scene: Graph): Map<string, number> {
  const degree = new Map<string, number>()
  for (const e of scene.liveEdges) {
    degree.set(e.from, (degree.get(e.from) ?? 0) + e.weight)
    degree.set(e.to, (degree.get(e.to) ?? 0) + e.weight)
  }
  const out = new Map<string, number>()
  for (const [id, c] of scene.cards) {
    const m = (0.6 * Math.log(1 + (degree.get(id) ?? 0))) / Math.log(13) + 0.2 * c.pinnedMass
    out.set(id, Math.min(1, Math.max(0, m)))
  }
  return out
}

export interface Trace {
  focus: string
  upstream: Map<string, number>
  downstream: Map<string, number>
  associated: Set<string>
  edges: Set<string>
}

/** [hops] null = no limit. */
export function trace(scene: Graph, focus: string, hops: number | null = DEFAULT_HOPS): Trace {
  const live = dirEdges(scene)
  const inc = groupBy(live, (e) => e.to)
  const out = groupBy(live, (e) => e.from)
  const walk = (next: (v: string) => string[]) => {
    const dist = new Map<string, number>()
    let frontier = [focus]
    let h = 0
    while (frontier.length && (hops == null || h < hops)) {
      h++
      frontier = [...new Set(frontier.flatMap(next).filter((v) => v !== focus && !dist.has(v)))]
      for (const v of frontier) dist.set(v, h)
    }
    return dist
  }
  const up = walk((v) => (inc.get(v) ?? []).map((e) => e.from))
  const down = walk((v) => (out.get(v) ?? []).map((e) => e.to))
  const upSet = new Set([...up.keys(), focus])
  const downSet = new Set([...down.keys(), focus])
  const assoc = scene.liveEdges.filter((e) => !directed(e.kind) && (e.from === focus || e.to === focus))
  const edges = new Set([
    ...live.filter((e) => (up.has(e.from) && upSet.has(e.to)) || (downSet.has(e.from) && down.has(e.to))).map((e) => e.id),
    ...assoc.map((e) => e.id),
  ])
  const associated = new Set(assoc.map((e) => (e.from === focus ? e.to : e.from)))
  associated.delete(focus)
  return { focus, upstream: up, downstream: down, associated, edges }
}

export interface Path { cards: string[]; edges: Set<string>; directed: boolean; loopCards: Set<string>; loopEdges: Set<string> }

export function path(scene: Graph, a: string, b: string): Path | null {
  const live = scene.liveEdges
  type Adj = Map<string, [string, string][]>
  const bfs = (adj: Adj, s: string, t: string): [string[], Set<string>] | null => {
    const prev = new Map<string, [string, string]>()
    const queue = [s]
    const seen = new Set([s])
    while (queue.length) {
      const v = queue.shift()!
      if (v === t) break
      for (const [w, eid] of adj.get(v) ?? []) if (!seen.has(w)) { seen.add(w); prev.set(w, [v, eid]); queue.push(w) }
    }
    if (!seen.has(t)) return null
    const nodes: string[] = []
    const edges = new Set<string>()
    let cur = t
    while (cur !== s) { nodes.push(cur); const [p, e] = prev.get(cur)!; edges.add(e); cur = p }
    nodes.push(s)
    return [nodes.reverse(), edges]
  }
  const forward: Adj = new Map()
  for (const e of live.filter((e) => directed(e.kind))) (forward.get(e.from) ?? forward.set(e.from, []).get(e.from)!).push([e.to, e.id])
  const both: Adj = new Map()
  for (const e of live) {
    (both.get(e.from) ?? both.set(e.from, []).get(e.from)!).push([e.to, e.id]);
    (both.get(e.to) ?? both.set(e.to, []).get(e.to)!).push([e.from, e.id])
  }
  let found: [string[], Set<string>, boolean] | null = null
  const f = bfs(forward, a, b) ?? bfs(forward, b, a)
  if (f) found = [f[0], f[1], true]
  else { const u = bfs(both, a, b); if (u) found = [u[0], u[1], false] }
  if (!found) return null
  const [nodes, edges, isDirected] = found
  const ls = loops(scene).filter((loop) => nodes.some((n) => loop.has(n)))
  const loopCards = new Set(ls.flatMap((l) => [...l]))
  const loopEdges = new Set(dirEdges(scene).filter((e) => ls.some((l) => l.has(e.from) && l.has(e.to))).map((e) => e.id))
  return { cards: nodes, edges, directed: isDirected, loopCards, loopEdges }
}

export function loops(scene: Graph): Set<string>[] {
  return stronglyConnected([...scene.cards.keys()].sort(byId), dirEdges(scene)).filter((s) => s.size >= 2)
}

export interface XRay { foundations: Set<string>; hubs: string[]; sinks: Set<string>; islands: Set<string> }

export function xray(scene: Graph): XRay {
  const live = scene.liveEdges
  const dir = dirEdges(scene)
  const inDeg = countBy(dir, (e) => e.to)
  const outDeg = countBy(dir, (e) => e.from)
  const ids = [...scene.cards.keys()]
  const foundations = new Set(ids.filter((id) => (inDeg.get(id) ?? 0) === 0 && (outDeg.get(id) ?? 0) >= 2))
  const sinks = new Set(ids.filter((id) => (outDeg.get(id) ?? 0) === 0 && (inDeg.get(id) ?? 0) >= 1))
  const degree = new Map<string, number>()
  for (const e of live) { degree.set(e.from, (degree.get(e.from) ?? 0) + 1); degree.set(e.to, (degree.get(e.to) ?? 0) + 1) }
  const bc = betweenness([...ids].sort(byId), live)
  const maxBc = Math.max(0, ...bc.values()) || 1
  const hubs = ids
    .filter((id) => (degree.get(id) ?? 0) >= 3)
    .map((id) => [id, (degree.get(id) ?? 0) + (3 * bc.get(id)!) / maxBc] as const)
    .sort((a, b) => b[1] - a[1] || byId(a[0], b[0]))
    .slice(0, 3)
    .map(([id]) => id)
  const comps = clusters(scene, 1)
  const main = comps.reduce<Set<string> | null>((m, c) => (m == null || c.size > m.size ? c : m), null)
  const islands = new Set(comps.filter((c) => c !== main || c.size === 1).flatMap((c) => [...c]))
  return { foundations, hubs, sinks, islands }
}

/** Connected groups (ignoring direction) of at least [minSize] cards, biggest first. */
export function clusters(scene: Graph, minSize = 2): Set<string>[] {
  const adj = new Map<string, string[]>()
  for (const e of scene.liveEdges) {
    (adj.get(e.from) ?? adj.set(e.from, []).get(e.from)!).push(e.to);
    (adj.get(e.to) ?? adj.set(e.to, []).get(e.to)!).push(e.from)
  }
  const seen = new Set<string>()
  const out: Set<string>[] = []
  for (const s of [...scene.cards.keys()].sort(byId)) {
    if (seen.has(s)) continue
    seen.add(s)
    const comp = new Set<string>()
    const stack = [s]
    while (stack.length) {
      const v = stack.pop()!
      comp.add(v)
      for (const w of adj.get(v) ?? []) if (!seen.has(w)) { seen.add(w); stack.push(w) }
    }
    if (comp.size >= minSize) out.push(comp)
  }
  return out.sort((a, b) => b.size - a.size)
}

/** Regions for the constellation view, each named after its heaviest card. */
export function regions(scene: Graph): { cards: Set<string>; hub: string }[] {
  const m = mass(scene)
  return clusters(scene, 3).map((c) => {
    let best = ''
    for (const id of c) {
      if (!best) { best = id; continue }
      const d = (m.get(id) ?? 0) - (m.get(best) ?? 0)
      const t = (scene.cards.get(id)?.text.length ?? 0) - (scene.cards.get(best)?.text.length ?? 0)
      if (d > 0 || (d === 0 && t > 0)) best = id
    }
    return { cards: c, hub: best }
  })
}

/** Markdown outline, foundations first, Insights and Actions collected at the end (Lenses.outline). */
export function outline(scene: Graph, ids: Set<string>, title: string): string {
  const cards = new Map([...scene.cards].filter(([id]) => ids.has(id)))
  if (!cards.size) return ''
  const edges = scene.liveEdges.filter((e) => cards.has(e.from) && cards.has(e.to))
  const out = groupBy(edges.filter((e) => directed(e.kind)), (e) => e.from)
  const inDeg = countBy(edges.filter((e) => directed(e.kind)), (e) => e.to)
  const assoc = edges.filter((e) => !directed(e.kind))
  const reading = (a: Card, b: Card) => a.y - b.y || a.x - b.x || byId(a.id, b.id)
  const deferred = new Set(['insight', 'action'])
  let sb = `# ${title}\n\n`
  const printed = new Set<string>()

  const line = (c: Card, depth: number, via: Edge | null) => {
    const indent = '  '.repeat(depth)
    const prefix = c.role === 'question' ? '**?** ' : ''
    let viaText = ''
    if (via && (via.kind !== 'flows' || via.label != null)) {
      const kind = via.kind === 'supports' ? 'supports' : via.kind === 'conflicts' ? 'conflicts with' : 'leads to'
      viaText = ` _(${[via.label, via.label == null ? kind : null].filter((x) => x != null).join(' ')})_`
    }
    sb += `${indent}- ${prefix}${firstLine(c)}${viaText}\n`
    for (const l of c.text.split('\n').slice(1).map((s) => s.trimEnd()).filter(Boolean)) sb += `${indent}  ${l}\n`
  }
  const visit = (id: string, depth: number, via: Edge | null) => {
    const c = cards.get(id)!
    if (printed.has(id)) { sb += `${'  '.repeat(depth)}- ↩ see “${firstLine(c)}”\n`; return }
    printed.add(id)
    const shown = !deferred.has(c.role)
    if (shown) line(c, depth, via)
    for (const e of [...(out.get(id) ?? [])].sort((a, b) => reading(cards.get(a.to)!, cards.get(b.to)!))) visit(e.to, shown ? depth + 1 : depth, e)
  }
  const roots = [...cards.values()]
    .filter((c) => (inDeg.get(c.id) ?? 0) === 0)
    .sort((a, b) => Number((out.get(b.id)?.length ?? 0) >= 2) - Number((out.get(a.id)?.length ?? 0) >= 2) || reading(a, b))
  for (const r of roots) if (!printed.has(r.id)) visit(r.id, 0, null)
  const m = mass(new Graph(cards, new Map(edges.map((e) => [e.id, e]))))
  for (;;) {
    const rest = [...cards.values()].filter((c) => !printed.has(c.id))
    if (!rest.length) break
    // Heaviest first; ties go to the card read first.
    const next = rest.reduce((best, c) => {
      const d = (m.get(c.id) ?? 0) - (m.get(best.id) ?? 0)
      return d > 0 || (d === 0 && reading(c, best) < 0) ? c : best
    })
    visit(next.id, 0, null)
  }
  if (assoc.length) {
    sb += '\n## Related\n'
    for (const e of assoc) sb += `- ${firstLine(cards.get(e.from)!)} ⋯ ${firstLine(cards.get(e.to)!)}${e.label ? ` _(${e.label})_` : ''}\n`
  }
  const insights = [...cards.values()].filter((c) => c.role === 'insight').sort(reading)
  if (insights.length) { sb += '\n## Insights\n'; for (const c of insights) sb += `- ✦ ${firstLine(c)}\n` }
  const actions = [...cards.values()].filter((c) => c.role === 'action').sort(reading)
  if (actions.length) { sb += '\n## Actions\n'; for (const c of actions) sb += `${c.done ? '- [x] ' : '- [ ] '}${firstLine(c)}\n` }
  return sb
}

// ------------------------------------------------------------------ algorithms

export function betweenness(ids: string[], edges: Edge[]): Map<string, number> {
  const idSet = new Set(ids)
  const out = new Map<string, string[]>()
  for (const e of edges) {
    if (!idSet.has(e.from) || !idSet.has(e.to)) continue
    ;(out.get(e.from) ?? out.set(e.from, []).get(e.from)!).push(e.to)
    if (!directed(e.kind)) (out.get(e.to) ?? out.set(e.to, []).get(e.to)!).push(e.from)
  }
  const cb = new Map(ids.map((id) => [id, 0]))
  for (const s of ids) {
    const stack: string[] = []
    const preds = new Map<string, string[]>()
    const sigma = new Map([[s, 1]])
    const dist = new Map([[s, 0]])
    const queue = [s]
    while (queue.length) {
      const v = queue.shift()!
      stack.push(v)
      for (const w of out.get(v) ?? []) {
        if (!dist.has(w)) { dist.set(w, dist.get(v)! + 1); queue.push(w) }
        if (dist.get(w) === dist.get(v)! + 1) {
          sigma.set(w, (sigma.get(w) ?? 0) + sigma.get(v)!)
          ;(preds.get(w) ?? preds.set(w, []).get(w)!).push(v)
        }
      }
    }
    const delta = new Map<string, number>()
    for (const w of stack.reverse()) {
      for (const v of preds.get(w) ?? []) delta.set(v, (delta.get(v) ?? 0) + (sigma.get(v)! / sigma.get(w)!) * (1 + (delta.get(w) ?? 0)))
      if (w !== s) cb.set(w, cb.get(w)! + (delta.get(w) ?? 0))
    }
  }
  return cb
}

/** Tarjan's strongly connected components, iterative. */
export function stronglyConnected(ids: string[], edges: Edge[]): Set<string>[] {
  const out = new Map<string, string[]>()
  for (const e of edges) (out.get(e.from) ?? out.set(e.from, []).get(e.from)!).push(e.to)
  const index = new Map<string, number>()
  const low = new Map<string, number>()
  const onStack = new Set<string>()
  const stack: string[] = []
  const result: Set<string>[] = []
  let counter = 0
  for (const root of ids) {
    if (index.has(root)) continue
    const work: [string, number][] = []
    index.set(root, counter); low.set(root, counter); counter++
    stack.push(root); onStack.add(root)
    work.push([root, 0])
    while (work.length) {
      const top = work[work.length - 1]
      const [v, i] = top
      const next = out.get(v) ?? []
      if (i < next.length) {
        top[1]++
        const w = next[i]
        if (!index.has(w)) {
          index.set(w, counter); low.set(w, counter); counter++
          stack.push(w); onStack.add(w)
          work.push([w, 0])
        } else if (onStack.has(w)) low.set(v, Math.min(low.get(v)!, index.get(w)!))
      } else {
        work.pop()
        const parent = work[work.length - 1]
        if (parent) low.set(parent[0], Math.min(low.get(parent[0])!, low.get(v)!))
        if (low.get(v) === index.get(v)) {
          const comp = new Set<string>()
          for (;;) {
            const w = stack.pop()!
            onStack.delete(w)
            comp.add(w)
            if (w === v) break
          }
          result.push(comp)
        }
      }
    }
  }
  return result
}

function countBy<T>(items: T[], key: (t: T) => string): Map<string, number> {
  const m = new Map<string, number>()
  for (const t of items) m.set(key(t), (m.get(key(t)) ?? 0) + 1)
  return m
}
