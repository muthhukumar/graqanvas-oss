/** In-memory Db for tests: paths are relative to users/{uid}/, like the real client. */
import type { Db, Doc, Fields, Write } from './firestore.js'

export class MemoryDb implements Db {
  readonly docs = new Map<string, Fields>()
  commits = 0

  async list(collection: string): Promise<Doc[]> {
    const depth = collection.split('/').length + 1
    return [...this.docs]
      .filter(([p]) => p.startsWith(`${collection}/`) && p.split('/').length === depth)
      .map(([p, fields]) => ({ id: p.slice(p.lastIndexOf('/') + 1), fields: structuredClone(fields) }))
  }

  async get(path: string): Promise<Doc | null> {
    const f = this.docs.get(path)
    return f ? { id: path.slice(path.lastIndexOf('/') + 1), fields: structuredClone(f) } : null
  }

  async commit(writes: Write[]): Promise<void> {
    this.commits++
    for (const w of writes) {
      if ('delete' in w) this.docs.delete(w.path)
      else this.docs.set(w.path, structuredClone(w.fields))
    }
  }
}
