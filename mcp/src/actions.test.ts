import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as A from './actions.js'
import { card, edge } from './model.js'
import { cardRect, Graph, overlaps } from './graph.js'
import { applying } from './ops.js'
import { CanvasStore } from './store.js'
import { MemoryDb } from './testdb.js'
import { cardFields, edgeFields } from './model.js'

let n = 0
const id = () => `id${String(n++).padStart(4, '0')}`

function seed(cards = [card('aaaa1', 'Existing', 0, 0), card('bbbb1', 'Other', 300, 0)], edges = [edge('eeee1', 'aaaa1', 'bbbb1')]) {
  return Graph.of(cards, edges)
}

function noOverlap(g: Graph, level: string | null) {
  const cs = [...g.level(level).cards.values()]
  for (let i = 0; i < cs.length; i++) for (let j = i + 1; j < cs.length; j++) assert.ok(!overlaps(cardRect(cs[i]), cardRect(cs[j])), `${cs[i].text} overlaps ${cs[j].text}`)
}

test('create_map lays out new cards beside existing ones, links by ref and id', () => {
  const g = seed()
  const p = A.createMap(g, {
    near: 'aaaa1',
    cards: Array.from({ length: 30 }, (_, i) => ({ ref: `r${i}`, text: `Thought number ${i}` })),
    links: [...Array.from({ length: 29 }, (_, i) => ({ from: `r${i}`, to: `r${i + 1}` })), { from: 'aaaa1', to: 'r0', kind: 'supports' as const }, { from: 'r0', to: 'r0' }],
  }, id, 1)
  const after = applying(g, p.ops)
  assert.equal(after.cards.size, 32)
  assert.equal(after.edges.size, 31)
  noOverlap(after, null)
  assert.deepEqual((p.result!.skippedLinks as string[]).length, 1)
  // Left → right along the chain.
  const ids = p.result!.ids as Record<string, string>
  assert.ok(after.cards.get(ids.r0)!.x < after.cards.get(ids.r1)!.x)
})

test('create_map nests cards inside a new card and sizes long text', () => {
  const g = seed()
  const p = A.createMap(g, { cards: [{ ref: 'box', text: 'Box' }, { ref: 'in', text: 'A long card '.repeat(20), inside: 'box' }] }, id, 1)
  const after = applying(g, p.ops)
  const ids = p.result!.ids as Record<string, string>
  assert.equal(after.cards.get(ids.in)!.parentId, ids.box)
  assert.equal(after.cards.get(ids.in)!.w, 280)
  assert.ok(after.cards.get(ids.in)!.h > 48)
  assert.throws(() => A.createMap(g, { cards: [{ ref: 'a', text: 'a', inside: 'b' }, { ref: 'b', text: 'b', inside: 'a' }] }, id, 1), /loop/)
})

test('nest_connected moves the downstream branch inside and keeps layout', () => {
  const g = Graph.of(
    [card('root', 'Root', 0, 0), card('kid1', 'K1', 300, 0), card('kid2', 'K2', 600, 0), card('feed', 'Feed', 0, 300), card('shared', 'S', 300, 300)],
    [edge('1', 'root', 'kid1'), edge('2', 'kid1', 'kid2'), edge('3', 'root', 'shared'), edge('4', 'feed', 'shared')],
  )
  const after = applying(g, A.nestConnected(g, 'root').ops)
  assert.equal(after.cards.get('kid1')!.parentId, 'root')
  assert.equal(after.cards.get('kid2')!.parentId, 'root')
  assert.equal(after.cards.get('shared')!.parentId, null) // still fed from outside
  assert.equal(after.cards.get('kid2')!.x - after.cards.get('kid1')!.x, 300)
  assert.throws(() => A.nestConnected(g, 'feed').ops.length && A.nestConnected(applying(g, A.deleteCards(g, ['shared']).ops), 'feed'), /Nothing/)
})

test('nest, lift out and the self-nesting guard', () => {
  const g = seed()
  const nested = applying(g, A.moveToLevel(g, ['bbbb1'], 'aaaa1').ops)
  assert.equal(nested.cards.get('bbbb1')!.parentId, 'aaaa1')
  const lifted = applying(nested, A.liftOut(nested, ['bbbb1']).ops)
  assert.equal(lifted.cards.get('bbbb1')!.parentId, null)
  noOverlap(lifted, null)
  assert.throws(() => A.moveToLevel(nested, ['aaaa1'], 'bbbb1'), /inside itself/)
})

test('delete cascades to nested cards and links; merge re-points links', () => {
  const g = Graph.of(
    [card('a111', 'A', 0, 0), card('b111', 'B', 300, 0), card('c111', 'C', 600, 0), card('kid1', 'Kid', 0, 0, { parentId: 'b111' })],
    [edge('1', 'a111', 'b111'), edge('2', 'b111', 'c111'), edge('3', 'a111', 'c111')],
  )
  const del = applying(g, A.deleteCards(g, ['b111']).ops)
  assert.deepEqual([...del.cards.keys()].sort(), ['a111', 'c111'])
  assert.deepEqual([...del.edges.keys()], ['3'])
  const merged = applying(g, A.mergeCards(g, 'a111', ['b111']).ops)
  assert.ok(!merged.cards.has('b111'))
  assert.equal(merged.cards.get('kid1')!.parentId, 'a111')
  assert.equal(merged.cards.get('a111')!.text, 'A\nB')
  // a→b became a→a (dropped); b→c became a→c, which already existed (dropped).
  assert.deepEqual([...merged.edges.keys()], ['3'])
})

test('update_links rejects duplicates; roles reset done', () => {
  const g = Graph.of([card('a111', 'A', 0, 0), card('b111', 'B', 300, 0)], [edge('e111', 'a111', 'b111'), edge('e222', 'b111', 'a111')])
  assert.throws(() => A.updateLinks(g, [{ link: 'e111', reverse: true }]), /already exists/)
  const p = A.updateLinks(g, [{ link: { from: 'a111', to: 'b111' }, kind: 'conflicts', weight: 3, label: 'blocks the  way' }])
  const e = applying(g, p.ops).edges.get('e111')!
  assert.deepEqual([e.kind, e.weight, e.label], ['conflicts', 3, 'blocks the'])
  const act = applying(g, A.updateCards(g, [{ card: 'a111', role: 'action', done: true }]).ops).cards.get('a111')!
  assert.deepEqual([act.role, act.done], ['action', true])
})

test('store: batch log, undo, conflict on later edit, force', async () => {
  const db = new MemoryDb()
  await db.commit([
    { path: 'cards/aaaa1', fields: cardFields(card('aaaa1', 'Existing', 0, 0), 1) },
    { path: 'edges/x', fields: edgeFields(edge('x', 'aaaa1', 'aaaa1')) },
  ])
  const store = new CanvasStore(db, 'test', () => 1000, id)
  let g = await store.load()
  const p = A.createMap(g, { cards: [{ ref: 'a', text: 'New A' }, { ref: 'b', text: 'New B' }], links: [{ from: 'a', to: 'b' }] }, id, 1000)
  const applied = await store.apply(g, 'create_map', p.summary, p.ops)
  assert.ok(applied.batchId)
  assert.equal(applied.counts.cardsAdded, 2)
  // Firestore types match what the app writes (rules require ints).
  const ids = p.result!.ids as Record<string, string>
  const doc = db.docs.get(`cards/${ids.a}`)!
  assert.ok('integerValue' in doc.color && 'doubleValue' in doc.x && 'integerValue' in doc.createdAt)
  assert.equal((doc.status as { stringValue: string }).stringValue, 'active')
  // The phone measures the card and rewrites its size: not a conflict.
  await db.commit([{ path: `cards/${ids.a}`, fields: cardFields({ ...(await store.load()).cards.get(ids.a)!, w: 133, h: 61 }, 2000) }])
  // The user moves B on the phone: a conflict.
  await db.commit([{ path: `cards/${ids.b}`, fields: cardFields({ ...(await store.load()).cards.get(ids.b)!, x: 999 }, 2000) }])
  const r = await store.undo(null)
  assert.deepEqual(r.conflicts, ['card “New B” changed since, left as is'])
  g = await store.load()
  assert.ok(g.cards.has(ids.b)) // moved by the user, so kept
  assert.ok(!g.cards.has(ids.a)) // only re-measured, so taken back, with its link
  assert.equal(g.edges.size, 1)
  // Already undone.
  await assert.rejects(store.undo(applied.batchId), /already undone/)
  // A fresh batch, undone with force, is fully reverted.
  const p2 = A.updateCards(g, [{ card: 'aaaa1', text: 'Renamed' }])
  const a2 = await store.apply(g, 'update_cards', p2.summary, p2.ops)
  await db.commit([{ path: 'cards/aaaa1', fields: cardFields({ ...(await store.load()).cards.get('aaaa1')!, text: 'Edited on phone' }, 3000) }])
  const r2 = await store.undo(a2.batchId, true)
  assert.equal(r2.conflicts.length, 0)
  assert.equal((await store.load()).cards.get('aaaa1')!.text, 'Existing')
  assert.equal((await store.listBatches()).length, 2)
})

test('store: a no-op batch writes nothing', async () => {
  const db = new MemoryDb()
  const store = new CanvasStore(db, 'test', () => 1, id)
  await db.commit([{ path: 'cards/aaaa1', fields: cardFields(card('aaaa1', 'A', 0, 0), 1) }])
  const g = await store.load()
  const before = db.commits
  const r = await store.apply(g, 'move_cards', 'Moved', A.moveCards(g, [{ card: 'aaaa1', x: 0, y: 0 }]).ops)
  assert.equal(r.batchId, null)
  assert.equal(db.commits, before)
})

test('pages: body is created, kept by other edits, round-trips Firestore and backups, and "" removes it', async () => {
  const { cardFrom, pageStats } = await import('./model.js')
  const { toJson, fromJson } = await import('./export.js')
  const g = seed()
  const body = '## Basics\n- Shares: tiny pieces of a company\n- Index funds: one basket\n\n> Stay calm'
  const p = A.createMap(g, { cards: [{ ref: 'p', text: 'Investing basics', body }] }, id, 1)
  let after = applying(g, p.ops)
  const page = [...after.cards.values()].find((c) => c.text === 'Investing basics')!
  assert.equal(page.body, body)
  assert.deepEqual(pageStats(body), { sections: 1, entries: 2 })
  // Other edits keep the body; the size follows the title only.
  after = applying(after, A.updateCards(after, [{ card: page.id, color: 'sky', text: 'Investing basics' }]).ops)
  assert.equal(after.cards.get(page.id)!.body, body)
  assert.ok(after.cards.get(page.id)!.h < 80)
  // Firestore codec and JSON backup.
  assert.equal(cardFrom(page.id, cardFields(after.cards.get(page.id)!, 1)).body, body)
  assert.equal([...fromJson(toJson(after)).cards.values()].find((c) => c.id === page.id)!.body, body)
  // Plain cards don't grow a body field.
  assert.ok(!('body' in cardFields(after.cards.get('aaaa1')!, 1)))
  // "" turns it back into a plain card.
  after = applying(after, A.updateCards(after, [{ card: page.id, body: '' }]).ops)
  assert.equal(after.cards.get(page.id)!.body, undefined)
})
