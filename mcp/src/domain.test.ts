/** Ported from android/app/src/test/.../DomainTest.kt so the TS port can't drift from the app. */
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { card as mk, cleanLabel, edge as ed, type Card, type Edge, type Kind } from './model.js'
import { cardRect, Graph, overlaps, center } from './graph.js'
import { freeSpots, gravity, tidy } from './layout.js'
import * as L from './lenses.js'
import { fromJson, importOps, toJson, toMermaid } from './export.js'
import { applying } from './ops.js'
import { undoOps, type Entry } from './store.js'

const card = (id: string, x = 0, y = 0, text = id, extra: Partial<Card> = {}) => mk(id, text, x, y, extra)
const e = (id: string, a: string, b: string, kind: Kind = 'flows', weight = 1): Edge => ed(id, a, b, { kind, weight })
const graph = (cards: Card[], pairs: [string, string][] = []) => Graph.of(cards, pairs.map(([a, b], i) => e(`e${i}`, a, b)))
const g2 = (cards: Card[], edges: Edge[]) => Graph.of(cards, edges)

function noOverlaps(pos: Map<string, { x: number; y: number }>) {
  const rects = [...pos].map(([id, p]) => [id, cardRect({ ...card(id), x: p.x, y: p.y })] as const)
  for (let i = 0; i < rects.length; i++) for (let j = i + 1; j < rects.length; j++) {
    assert.ok(!overlaps(rects[i][1], rects[j][1]), `${rects[i][0]} overlaps ${rects[j][0]}`)
  }
}

test('layout has no overlaps and flows left to right', () => {
  const g = graph([card('a', 500, 500), card('b'), card('c', 10, 10), card('d', 20, 900), card('lonely', -300, 40)],
    [['a', 'b'], ['a', 'c'], ['b', 'd'], ['c', 'd'], ['d', 'a']])
  const pos = tidy(g)
  assert.deepEqual(new Set(pos.keys()), new Set(g.cards.keys()))
  noOverlaps(pos)
  const dag = graph([card('a', 500, 500), card('b'), card('c', 10, 10), card('d', 20, 900)], [['a', 'b'], ['a', 'c'], ['b', 'd'], ['c', 'd']])
  const p = tidy(dag)
  for (const x of dag.edges.values()) assert.ok(p.get(x.from)!.x < p.get(x.to)!.x, `${x.from}→${x.to}`)
})

test('json round trip and import remaps ids', () => {
  const g = graph([card('a', 0, 0, 'Hello "world"'), card('b', 300)], [['a', 'b']])
  const back = fromJson(toJson(g))
  assert.deepEqual([...back.cards.values()].sort((x, y) => x.id.localeCompare(y.id)), [...g.cards.values()])
  assert.equal(back.edges.size, 1)
  let n = 0
  const ops = importOps(g, back, () => `new${n++}`, 0)
  const cards = ops.filter((o) => o.type === 'putCard').map((o) => (o as { card: Card }).card)
  assert.ok(cards.every((c) => c.id.startsWith('new') && c.x >= 460))
  const edge = (ops.find((o) => o.type === 'putEdge') as { edge: Edge }).edge
  assert.ok(cards.some((c) => c.id === edge.from) && cards.some((c) => c.id === edge.to))
})

test('mermaid escapes labels', () => {
  const g = graph([card('a', 0, 0, 'Say "hi"\nthen <go>'), card('b', 300, 0, 'B')], [['a', 'b']])
  assert.equal(toMermaid(g), 'graph LR\n    n1["Say #quot;hi#quot;<br/>then #lt;go#gt;"]\n    n2["B"]\n    n1 --> n2\n')
})

test('mass grows with connections and pins', () => {
  const g = g2([card('hub'), card('a'), card('b'), card('c'), card('lone'), card('pinned', 0, 0, 'pinned', { pinnedMass: 2 })],
    [e('1', 'hub', 'a', 'flows', 3), e('2', 'hub', 'b'), e('3', 'c', 'hub')])
  const m = L.mass(g)
  assert.ok(m.get('hub')! > m.get('a')!)
  assert.equal(m.get('lone'), 0)
  assert.ok(Math.abs(m.get('pinned')! - 0.4) < 0.001)
})

test('trace respects hops and treats associates as mutual', () => {
  const g = g2(['a', 'b', 'c', 'd', 'e', 'f', 'x', 'friend'].map((i) => card(i)),
    [e('1', 'a', 'b'), e('2', 'b', 'c'), e('3', 'c', 'd'), e('4', 'd', 'e'), e('5', 'e', 'f'), e('6', 'friend', 'd', 'associates')])
  const t = L.trace(g, 'd')
  assert.deepEqual(Object.fromEntries(t.upstream), { c: 1, b: 2, a: 3 })
  assert.deepEqual(Object.fromEntries(t.downstream), { e: 1, f: 2 })
  assert.deepEqual([...t.associated], ['friend'])
  assert.deepEqual(Object.fromEntries(L.trace(g, 'd', 1).upstream), { c: 1 })
  assert.deepEqual(new Set(L.trace(g, 'd', null).upstream.keys()), new Set(['a', 'b', 'c']))
})

test('pathfinder prefers directed, falls back, reports loops', () => {
  const g = g2(['a', 'b', 'c', 'd', 'z'].map((i) => card(i)), [e('1', 'a', 'b'), e('2', 'b', 'c'), e('3', 'c', 'a'), e('4', 'c', 'd'), e('5', 'z', 'd')])
  const p = L.path(g, 'a', 'd')!
  assert.deepEqual(p.cards, ['a', 'b', 'c', 'd'])
  assert.ok(p.directed)
  assert.deepEqual(p.loopCards, new Set(['a', 'b', 'c']))
  assert.deepEqual(L.path(g, 'd', 'a')!.cards, ['a', 'b', 'c', 'd'])
  const q = L.path(g, 'a', 'z')!
  assert.ok(!q.directed)
  assert.equal(q.cards.at(-1), 'z')
  assert.equal(L.path(g2([card('p'), card('q')], []), 'p', 'q'), null)
})

test('xray finds foundations, hubs, sinks and islands', () => {
  const g = g2(['premise', 'm1', 'm2', 'hub', 'out1', 'out2', 'lone', 'pairA', 'pairB'].map((i) => card(i)), [
    e('1', 'premise', 'm1'), e('2', 'premise', 'm2'), e('3', 'm1', 'hub'), e('4', 'm2', 'hub'),
    e('5', 'hub', 'out1'), e('6', 'hub', 'out2'), e('7', 'pairA', 'pairB', 'associates'),
  ])
  const x = L.xray(g)
  assert.deepEqual(x.foundations, new Set(['premise']))
  assert.equal(x.hubs[0], 'hub')
  assert.deepEqual(x.sinks, new Set(['out1', 'out2']))
  assert.deepEqual(x.islands, new Set(['lone', 'pairA', 'pairB']))
})

test('regions are clusters of three named by their heaviest card', () => {
  const g = g2(['hub', 'a', 'b', 'c', 'x', 'y'].map((i) => card(i)), [e('1', 'hub', 'a'), e('2', 'hub', 'b'), e('3', 'c', 'hub'), e('4', 'x', 'y')])
  const r = L.regions(g)
  assert.equal(r.length, 1)
  assert.equal(r[0].hub, 'hub')
  assert.deepEqual(r[0].cards, new Set(['hub', 'a', 'b', 'c']))
})

test('fold hides only the exclusive branch', () => {
  const g = g2([card('root', 0, 0, 'root', { folded: true }), card('a'), card('b'), card('shared'), card('other')],
    [e('1', 'root', 'a'), e('2', 'a', 'b'), e('3', 'a', 'shared'), e('4', 'other', 'shared')])
  assert.deepEqual(g.branchOf('root'), new Set(['a', 'b']))
  assert.deepEqual(new Set(g.scene(null).cards.keys()), new Set(['root', 'shared', 'other']))
})

test('scenes split levels and exclude the stack', () => {
  const g = g2([card('root'), card('child', 0, 0, 'child', { parentId: 'root' }), card('grand', 0, 0, 'grand', { parentId: 'child' }), card('captured', 0, 0, 'c', { parked: true })],
    [ed('e1', 'root', 'child'), ed('e2', 'child', 'grand')])
  assert.deepEqual([...g.scene(null).cards.keys()], ['root'])
  assert.equal(g.scene(null).edges.size, 0)
  assert.deepEqual([...g.scene('root').cards.keys()], ['child'])
  assert.deepEqual(g.pathTo('child').map((c) => c.id), ['root', 'child'])
  assert.deepEqual(g.descendantsOf('root'), new Set(['root', 'child', 'grand']))
  assert.deepEqual(g.parked.map((c) => c.id), ['captured'])
})

test('outline runs from foundations to insights and actions', () => {
  const g = g2([
    card('p', 0, 0, 'Users churn'), card('q', 0, 100, 'Why now?', { role: 'question' }),
    card('s', 0, 200, 'Pricing changed'), card('i', 0, 300, 'Price is the lever', { role: 'insight' }),
    card('act', 0, 400, 'Test a cheaper tier', { role: 'action', done: true }),
  ], [e('1', 'p', 'q'), e('2', 's', 'q', 'supports'), e('3', 'q', 'i'), e('4', 'i', 'act')])
  assert.equal(L.outline(g, new Set(g.cards.keys()), 'Churn'),
    '# Churn\n\n- Users churn\n  - **?** Why now?\n- Pricing changed\n  - ↩ see “Why now?”\n\n## Insights\n- ✦ Price is the lever\n\n## Actions\n- [x] Test a cheaper tier\n')
})

test('gravity: no overlaps, hub centred, islands outside', () => {
  const hub = card('hub', 900, 900)
  const spokes = [1, 2, 3, 4, 5, 6].map((i) => card(`s${i}`, i * 37, i * 53))
  const g = g2([hub, ...spokes, card('alone', 5, 5)], spokes.map((s) => e(`e${s.id}`, 'hub', s.id, 'flows', 2)))
  const pos = gravity(g)
  noOverlaps(pos)
  const c = (id: string) => center(cardRect({ ...card(id), ...pos.get(id)! }))
  const connected = ['hub', ...spokes.map((s) => s.id)].map(c)
  const mid = { x: connected.reduce((s, p) => s + p.x, 0) / connected.length, y: connected.reduce((s, p) => s + p.y, 0) / connected.length }
  const d = (p: { x: number; y: number }) => Math.hypot(p.x - mid.x, p.y - mid.y)
  assert.ok(spokes.every((s) => d(c(s.id)) > d(c('hub'))))
  assert.ok(connected.every((p) => d(p) < d(c('alone'))))
})

test('conflicts settle further apart than supports', () => {
  const gap = (kind: Kind) => {
    const p = gravity(g2([card('a', 0, 0), card('b', 300, 0), card('c', 150, 200)], [e('1', 'a', 'b', kind), e('2', 'a', 'c'), e('3', 'b', 'c')]))
    return Math.hypot(p.get('a')!.x - p.get('b')!.x, p.get('a')!.y - p.get('b')!.y)
  }
  assert.ok(gap('conflicts') > gap('supports'))
})

test('free spots avoid occupied space', () => {
  const occupied = [{ left: -100, top: -40, right: 100, bottom: 40 }]
  const spots = freeSpots(occupied, Array(5).fill({ w: 160, h: 48 }), { x: 0, y: 0 })
  const placed = spots.map((s) => ({ left: s.x, top: s.y, right: s.x + 160, bottom: s.y + 48 }))
  for (const r of placed) assert.ok(!overlaps(r, occupied[0]))
  for (let i = 0; i < placed.length; i++) for (let j = i + 1; j < placed.length; j++) assert.ok(!overlaps(placed[i], placed[j]))
})

test('older backups map over and parent cycles break', () => {
  const synapse = '{"app":"graqanvas","version":2,"cards":[{"id":"x","text":"x","x":0,"y":0,"w":160,"h":48,"status":"parked"},{"id":"y","text":"y","x":0,"y":0,"w":160,"h":48}],"edges":[{"id":"e1","from":"x","to":"y","polarity":"relieves","weight":2,"tag":"blocks"},{"id":"e2","from":"y","to":"x","polarity":"amplifies"}]}'
  const old = fromJson(synapse)
  assert.ok(old.cards.get('x')!.parked)
  assert.equal(old.edges.get('e1')!.kind, 'conflicts')
  assert.equal(old.edges.get('e1')!.label, 'blocks')
  assert.equal(old.edges.get('e2')!.kind, 'flows')
  const bad = '{"app":"graqanvas","cards":[{"id":"a","text":"a","x":0,"y":0,"w":1,"h":1,"parentId":"b"},{"id":"b","text":"b","x":0,"y":0,"w":1,"h":1,"parentId":"a"}],"edges":[]}'
  assert.ok([...fromJson(bad).cards.values()].some((c) => c.parentId == null))
})

test('mermaid styles each kind', () => {
  const g = g2([card('a'), card('b', 300), card('c', 600), card('d', 900, 0, 'd', { role: 'question' })],
    [{ ...e('1', 'a', 'b', 'supports', 3), label: 'because' }, e('2', 'b', 'c', 'conflicts'), e('3', 'c', 'd', 'associates')])
  const m = toMermaid(g)
  assert.ok(m.includes('n1 ==o|"because"| n2'), m)
  assert.ok(m.includes('n2 -.-x n3'))
  assert.ok(m.includes('n3 -.- n4'))
  assert.ok(m.includes('n4["? d"]'))
})

test('labels are one or two short words', () => {
  assert.equal(cleanLabel('  because   of  this '), 'because of')
  assert.equal(cleanLabel('   '), null)
  assert.equal(cleanLabel('abcdefghijklmnopqrstuvwxyz')!.length, 20)
})

test('undo ops restore the original graph', () => {
  const g = graph([card('a'), card('b', 300)], [['a', 'b']])
  const after = applying(g, [{ type: 'deleteEdge', id: 'e0' }, { type: 'deleteCard', id: 'a' }, { type: 'putCard', card: card('c', 50) }, { type: 'putCard', card: card('b', 999) }])
  const entries: Entry[] = [
    { col: 'edges', id: 'e0', before: g.edges.get('e0')!, after: null },
    { col: 'cards', id: 'a', before: g.cards.get('a')!, after: null },
    { col: 'cards', id: 'c', before: null, after: card('c', 50) },
    { col: 'cards', id: 'b', before: g.cards.get('b')!, after: card('b', 999) },
  ]
  const { ops, conflicts } = undoOps(after, entries, false)
  assert.deepEqual(conflicts, [])
  const back = applying(after, ops)
  assert.deepEqual(new Set(back.cards.keys()), new Set(g.cards.keys()))
  assert.equal(back.cards.get('b')!.x, 300)
  assert.ok(back.edges.has('e0'))
})

test('the hub position (innerX/innerY) survives a Firestore write and read', async () => {
  const { cardFields, cardFrom } = await import('./model.js')
  const withHub = mk('apps', 'apps', 10, 20, { innerX: -48, innerY: 96 })
  assert.deepEqual(cardFrom('apps', cardFields(withHub, 1)), withHub)
  const plain = mk('a', 'a', 0, 0)
  const back = cardFrom('a', cardFields(plain, 1))
  assert.equal('innerX' in back, false)
  assert.deepEqual(back, plain)
})
