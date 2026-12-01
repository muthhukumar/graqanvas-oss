#!/usr/bin/env node
import { stdin, stdout } from 'node:process'
import { agentName, configPath, discoverFirebase, loadConfig, saveConfig } from './config.js'
import { FirestoreClient, signInWithPassword } from './firestore.js'
import * as A from './actions.js'
import { runServer } from './server.js'
import { CanvasStore, describeCounts } from './store.js'

const USAGE = `canvas-mcp: your Canvas map as an MCP server

Usage:
  canvas-mcp serve     stdio, for a harness that launches a child process
  canvas-mcp login     sign in once; stores only a refresh token
  canvas-mcp check     who you are and what's on the map
  canvas-mcp smoke     end-to-end probe: add cards + links in a scratch card, read back, undo

Environment:
  CANVAS_MCP_CONFIG   config path (default ~/.config/canvas-mcp/config.json)
  CANVAS_API_KEY      Firebase web API key (default: discovered in the checkout)
  CANVAS_PROJECT_ID   Firebase project id
  CANVAS_EMAIL        login email (or you are prompted)
  CANVAS_PASSWORD     login password (or you are prompted, hidden)
  CANVAS_AGENT        who the phone says made the change (default "claude")
`

/**
 * Prompts without readline. One buffered stdin iterator is shared by every
 * prompt, because closing a readline interface also releases stdin and a pipe
 * ends right after the first answer (the password prompt would never read).
 * Leftover input is kept, so pasting several answers at once works too.
 */
class Prompter {
  private iterator: AsyncIterator<string> | null = null
  private buffer = ''
  private ended = false

  private async pull(): Promise<boolean> {
    if (this.ended) return false
    if (!this.iterator) {
      stdin.setEncoding('utf8')
      this.iterator = stdin[Symbol.asyncIterator]() as AsyncIterator<string>
    }
    const { value, done } = await this.iterator.next()
    if (done) {
      this.ended = true
      return false
    }
    this.buffer += value
    return true
  }

  private takeLine(): string | null {
    const end = this.buffer.indexOf('\n')
    if (end === -1) return null
    const line = this.buffer.slice(0, end).replace(/\r$/, '')
    this.buffer = this.buffer.slice(end + 1)
    return line
  }

  private async restOfLine(): Promise<string> {
    for (;;) {
      const line = this.takeLine()
      if (line != null) return line
      if (!(await this.pull())) {
        const rest = this.buffer
        this.buffer = ''
        return rest
      }
    }
  }

  /** Release stdin so the process can exit after the last prompt. */
  close(): void {
    this.ended = true
    void this.iterator?.return?.().catch(() => {})
    stdin.pause()
  }

  async line(prompt: string): Promise<string> {
    stdout.write(prompt)
    const line = await this.restOfLine()
    return line
  }

  async secret(prompt: string): Promise<string> {
    stdout.write(prompt)
    // A pipe has no echo to suppress; the shared iterator reads the line.
    if (!stdin.isTTY) {
      const value = await this.restOfLine()
      stdout.write('\n')
      return value
    }

    const wasRaw = stdin.isRaw
    stdin.setRawMode(true)
    let value = ''
    try {
      for (;;) {
        while (this.buffer.length > 0) {
          const ch = this.buffer[0]
          this.buffer = this.buffer.slice(1)
          if (ch === '\r' || ch === '\n') {
            stdout.write('\n')
            return value
          }
          if (ch === '\u0003') {
            stdout.write('\n')
            process.exit(130)
          }
          if (ch === '\u007f' || ch === '\b') {
            if (value.length) {
              value = value.slice(0, -1)
              stdout.write('\b \b')
            }
            continue
          }
          value += ch
          stdout.write('*')
        }
        if (!(await this.pull())) {
          stdout.write('\n')
          return value
        }
      }
    } finally {
      stdin.setRawMode(wasRaw ?? false)
    }
  }
}

async function login(): Promise<void> {
  const prompt = new Prompter()
  try {
    const discovered = discoverFirebase()
    const apiKey = process.env.CANVAS_API_KEY?.trim() || discovered.apiKey || (await prompt.line('Firebase web API key: ')).trim()
    const projectId = process.env.CANVAS_PROJECT_ID?.trim() || discovered.projectId || (await prompt.line('Firebase project id: ')).trim()
    if (!apiKey || !projectId) throw new Error('Need both a Firebase API key and project id.')
    const email = process.env.CANVAS_EMAIL?.trim() || (await prompt.line('Canvas email: ')).trim()
    if (!email) throw new Error('An email is required.')
    const password = process.env.CANVAS_PASSWORD ?? (await prompt.secret('Canvas password: '))
    if (!password) throw new Error('A password is required.')
    const session = await signInWithPassword(apiKey, email, password)
    await saveConfig({ apiKey, projectId, uid: session.localId, email: session.email, refreshToken: session.refreshToken })
    stdout.write(`Signed in as ${session.email} (${projectId}).\nStored a refresh token in ${configPath()} (0600). The password was not saved.\n`)
  } finally {
    prompt.close()
  }
}

async function openStore(): Promise<{ store: CanvasStore; email: string; uid: string }> {
  const config = await loadConfig()
  return { store: new CanvasStore(new FirestoreClient(config), agentName()), email: config.email, uid: config.uid }
}

async function check(): Promise<void> {
  const { store, email, uid } = await openStore()
  const g = await store.load()
  const batches = await store.listBatches(3)
  stdout.write(
    `Signed in as ${email} (uid ${uid}).\n` +
      `${g.cards.size} cards (${g.level(null).cards.size} on the root canvas, ${g.parked.length} in the capture stack), ${g.liveEdges.length} links.\n` +
      `Agent log: ${batches.length ? batches.map((b) => `${b.summary}${b.undone ? ' (undone)' : ''}`).join(' | ') : 'empty'}\n`,
  )
}

/** Adds a scratch card with 5 linked cards inside, reads them back, undoes, and checks they're gone. */
async function smoke(): Promise<void> {
  const { store } = await openStore()
  const step = (s: string) => stdout.write(`• ${s}\n`)
  let g = await store.load()
  const before = g.cards.size
  const plan = A.createMap(g, {
    cards: [
      { ref: 'box', text: 'canvas-mcp smoke test (safe to delete)' },
      ...['Idea', 'Reason', 'Evidence', 'Doubt', 'Next step'].map((t, i) => ({ ref: `c${i}`, text: t, inside: 'box' })),
    ],
    links: [
      { from: 'c0', to: 'c1' }, { from: 'c1', to: 'c2', kind: 'supports' as const }, { from: 'c3', to: 'c1', kind: 'conflicts' as const },
      { from: 'c1', to: 'c4', label: 'so' },
    ],
  }, () => store.id(), Date.now())
  const applied = await store.apply(g, 'smoke', plan.summary, plan.ops, null)
  step(`applied batch ${applied.batchId}: ${describeCounts(applied.counts)}`)
  g = await store.load()
  const ids = Object.values(plan.result!.ids as Record<string, string>)
  const missing = ids.filter((id) => !g.cards.has(id))
  if (missing.length) throw new Error(`Read-back is missing ${missing.length} cards.`)
  const box = ids[0]
  step(`read back: ${g.scene(box).cards.size} cards and ${g.scene(box).edges.size} links inside the scratch card`)
  const undone = await store.undo(applied.batchId, false)
  step(`undo restored ${undone.restored} docs${undone.conflicts.length ? `; conflicts: ${undone.conflicts.join('; ')}` : ''}`)
  g = await store.load()
  if (ids.some((id) => g.cards.has(id))) throw new Error('Undo left cards behind.')
  if (g.cards.size !== before) throw new Error(`Card count changed: ${before} → ${g.cards.size}.`)
  step('all gone again. Smoke test passed.')
}

async function main(): Promise<void> {
  const command = process.argv[2] ?? 'serve'
  switch (command) {
    case 'serve': {
      const { store } = await openStore()
      await runServer(store)
      return
    }
    case 'login': return login()
    case 'check': return check()
    case 'smoke': return smoke()
    default:
      stdout.write(USAGE)
      if (command !== 'help' && command !== '--help') process.exitCode = 1
  }
}

main().catch((error) => {
  process.stderr.write(`${(error as Error).message}\n`)
  process.exit(1)
})
