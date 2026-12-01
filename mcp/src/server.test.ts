import { test } from 'node:test'
import assert from 'node:assert/strict'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { InMemoryTransport } from '@modelcontextprotocol/sdk/inMemory.js'
import { buildServer } from './server.js'
import { CanvasStore } from './store.js'
import { MemoryDb } from './testdb.js'

async function connect() {
  const db = new MemoryDb()
  let n = 0
  const store = new CanvasStore(db, 'claude-code', () => 1_700_000_000_000 + n, () => `${(n++).toString(16).padStart(8, '0')}-0000-4000-8000-000000000000`)
  const [a, b] = InMemoryTransport.createLinkedPair()
  await buildServer(store).connect(a)
  const client = new Client({ name: 'test', version: '0' })
  await client.connect(b)
  const call = async (name: string, args: Record<string, unknown> = {}) => {
    const r = (await client.callTool({ name, arguments: args })) as { content: { text: string }[]; isError?: boolean }
    if (r.isError) throw new Error(r.content[0].text)
    return JSON.parse(r.content[0].text)
  }
  return { client, call, db }
}

test('tools are listed with schemas', async () => {
  const { client } = await connect()
  const names = (await client.listTools()).tools.map((t) => t.name).sort()
  for (const t of ['overview', 'read_level', 'create_map', 'nest_connected', 'undo_last', 'xray', 'outline', 'merge_cards', 'deal']) assert.ok(names.includes(t), t)
})

test('build a map, analyse it, restructure, undo', async () => {
  const { call } = await connect()
  const made = await call('create_map', {
    cards: [
      { ref: 'goal', text: 'Ship v2' }, { ref: 'why', text: 'Users want depth', role: 'insight' },
      { ref: 'risk', text: 'Too complex?', role: 'question' }, { ref: 'do', text: 'User test', role: 'action' },
    ],
    links: [{ from: 'why', to: 'goal', kind: 'supports' }, { from: 'risk', to: 'goal', kind: 'conflicts' }, { from: 'goal', to: 'do', label: 'next' }],
  })
  assert.match(made.summary, /Added 4 cards and 3 links on the root canvas/)
  const goal = made.ids.goal.slice(0, 8)

  const level = await call('read_level')
  assert.equal(level.cards.length, 4)
  assert.equal(level.links.length, 3)

  const x = await call('xray')
  assert.deepEqual(x.culDeSacs.map((c: { text: string }) => c.text), ['User test'])

  const md = (await call('outline', { title: 'Plan' })).markdown as string
  assert.match(md, /^# Plan/)
  assert.match(md, /## Actions\n- \[ \] User test/)

  const nested = await call('nest_connected', { card: goal })
  assert.match(nested.summary, /Nested 1 card inside “Ship v2”/)
  const inside = await call('read_level', { level: goal })
  assert.equal(inside.cards[0].text, 'User test')
  assert.equal((await call('read_level')).linksToOtherLevels.length, 1)

  const ov = await call('overview')
  assert.equal(ov.levels[0].title, 'Ship v2')
  assert.equal(ov.recentBatches.length, 2)

  const undone = await call('undo_last')
  assert.equal(undone.restored, 1)
  assert.equal((await call('read_level')).cards.length, 4)
  assert.equal((await call('list_batches'))[0].undone, true)
})

test('errors come back as tool errors', async () => {
  const { call } = await connect()
  await assert.rejects(call('get_cards', { cards: ['nope'] }), /No card with id "nope"/)
  await assert.rejects(call('undo_last'), /no agent batch/)
})
