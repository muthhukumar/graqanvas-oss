/**
 * Minimal Firestore REST client (adapted from northstar-mcp). No firebase-admin and no service
 * account: it signs in as the user, so firestore.rules applies exactly as it does to the phone.
 * Every path is relative to `users/{uid}/`.
 */

export type FValue =
  | { nullValue: null }
  | { stringValue: string }
  | { booleanValue: boolean }
  | { integerValue: string }
  | { doubleValue: number }
  | { timestampValue: string }
  | { mapValue: { fields?: Fields } }
  | { arrayValue: { values?: FValue[] } }

export type Fields = Record<string, FValue>

export interface Doc {
  id: string
  fields: Fields
}

/** A set (whole-document replace, like the app's `batch.set`) or a delete. */
export type Write = { path: string; fields: Fields } | { path: string; delete: true }

export interface Db {
  /** All documents of a collection under users/{uid}/ (e.g. "cards", "agentLog/abc/items"). */
  list(collection: string): Promise<Doc[]>
  /** One document, or null when it doesn't exist. */
  get(path: string): Promise<Doc | null>
  /** Applies the writes in order, in commits of at most 450. */
  commit(writes: Write[]): Promise<void>
}

export const fv = {
  str: (s: string): FValue => ({ stringValue: s }),
  optStr: (s: string | null | undefined): FValue => (s == null ? { nullValue: null } : { stringValue: s }),
  int: (n: number): FValue => ({ integerValue: String(Math.trunc(n)) }),
  dbl: (n: number): FValue => ({ doubleValue: n }),
  bool: (b: boolean): FValue => ({ booleanValue: b }),
  nul: (): FValue => ({ nullValue: null }),
  strArr: (values: string[]): FValue => ({ arrayValue: { values: values.map((v) => ({ stringValue: v })) } }),
}

export function val(value: FValue | undefined): unknown {
  if (!value) return null
  if ('nullValue' in value) return null
  if ('stringValue' in value) return value.stringValue
  if ('booleanValue' in value) return value.booleanValue
  if ('integerValue' in value) return Number(value.integerValue)
  if ('doubleValue' in value) return Number(value.doubleValue)
  if ('timestampValue' in value) return value.timestampValue
  if ('mapValue' in value) return readFields(value.mapValue.fields)
  if ('arrayValue' in value) return (value.arrayValue.values ?? []).map(val)
  return null
}

export function readFields(fields: Fields | undefined): Record<string, unknown> {
  const out: Record<string, unknown> = {}
  for (const [key, value] of Object.entries(fields ?? {})) out[key] = val(value)
  return out
}

export class FirestoreError extends Error {
  constructor(message: string, readonly status?: number) {
    super(message)
    this.name = 'FirestoreError'
  }
}

export class AuthError extends FirestoreError {
  constructor(message: string) {
    super(message, 401)
    this.name = 'AuthError'
  }
}

export interface Credentials {
  apiKey: string
  projectId: string
  uid: string
  refreshToken: string
}

export interface Session {
  idToken: string
  refreshToken: string
  localId: string
  email: string
}

/** Firebase Identity Toolkit sign-in with email + password. */
export async function signInWithPassword(
  apiKey: string,
  email: string,
  password: string,
  fetchImpl: typeof fetch = fetch,
): Promise<Session> {
  const res = await fetchImpl(
    `https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${encodeURIComponent(apiKey)}`,
    {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ email, password, returnSecureToken: true }),
    },
  )
  const body = (await res.json().catch(() => ({}))) as {
    idToken?: string
    refreshToken?: string
    localId?: string
    email?: string
    error?: { message?: string }
  }
  if (!res.ok || !body.idToken || !body.refreshToken || !body.localId) {
    const reason = body.error?.message ?? String(res.status)
    if (reason === 'EMAIL_NOT_FOUND' || reason === 'INVALID_PASSWORD' || reason === 'INVALID_LOGIN_CREDENTIALS') {
      throw new AuthError('Email or password is wrong.')
    }
    throw new AuthError(`Firebase sign-in failed (${reason}).`)
  }
  return { idToken: body.idToken, refreshToken: body.refreshToken, localId: body.localId, email: body.email ?? email }
}

export class FirestoreClient implements Db {
  private idToken: string | null = null
  private expiresAt = 0

  constructor(
    private readonly config: Credentials,
    private readonly fetchImpl: typeof fetch = fetch,
  ) {}

  private get root(): string {
    return `projects/${this.config.projectId}/databases/(default)/documents`
  }

  private get userPath(): string {
    return `${this.root}/users/${this.config.uid}`
  }

  /** Exchanges the stored refresh token for a short-lived ID token. */
  private async token(): Promise<string> {
    if (this.idToken && Date.now() < this.expiresAt - 60_000) return this.idToken
    const res = await this.fetchImpl(
      `https://securetoken.googleapis.com/v1/token?key=${encodeURIComponent(this.config.apiKey)}`,
      {
        method: 'POST',
        headers: { 'content-type': 'application/x-www-form-urlencoded' },
        body: new URLSearchParams({ grant_type: 'refresh_token', refresh_token: this.config.refreshToken }),
      },
    )
    const body = (await res.json().catch(() => ({}))) as { id_token?: string; expires_in?: string; error?: { message?: string } }
    if (!res.ok || !body.id_token) {
      const why = body.error?.message ?? String(res.status)
      throw new AuthError(`Canvas sign-in expired or was revoked (${why}). Run \`canvas-mcp login\` again.`)
    }
    this.idToken = body.id_token
    this.expiresAt = Date.now() + Number(body.expires_in ?? 3600) * 1000
    return this.idToken
  }

  private async request<T>(url: string, init: RequestInit = {}): Promise<{ status: number; body: T }> {
    const res = await this.fetchImpl(`https://firestore.googleapis.com/v1/${url}`, {
      ...init,
      headers: { ...(init.headers ?? {}), authorization: `Bearer ${await this.token()}`, 'content-type': 'application/json' },
    })
    const text = await res.text()
    let body: unknown = {}
    try {
      body = text ? JSON.parse(text) : {}
    } catch {
      body = {}
    }
    if (res.status === 404) return { status: 404, body: body as T }
    if (!res.ok) {
      const message = (body as { error?: { message?: string } })?.error?.message ?? res.statusText ?? 'request failed'
      if (res.status === 401) throw new AuthError('Canvas sign-in expired. Run `canvas-mcp login` again.')
      if (res.status === 403) throw new FirestoreError(`Firestore refused access: ${message}`, 403)
      throw new FirestoreError(`Firestore error ${res.status}: ${message}`, res.status)
    }
    return { status: res.status, body: body as T }
  }

  async list(collection: string): Promise<Doc[]> {
    const docs: Doc[] = []
    let pageToken: string | undefined
    do {
      const q = new URLSearchParams({ pageSize: '300' })
      if (pageToken) q.set('pageToken', pageToken)
      const { status, body } = await this.request<{ documents?: { name: string; fields?: Fields }[]; nextPageToken?: string }>(
        `${this.userPath}/${collection}?${q.toString()}`,
      )
      if (status === 404) return docs
      for (const doc of body.documents ?? []) docs.push({ id: doc.name.slice(doc.name.lastIndexOf('/') + 1), fields: doc.fields ?? {} })
      pageToken = body.nextPageToken
    } while (pageToken)
    return docs
  }

  async get(path: string): Promise<Doc | null> {
    const { status, body } = await this.request<{ name: string; fields?: Fields }>(`${this.userPath}/${path}`)
    if (status === 404) return null
    return { id: body.name.slice(body.name.lastIndexOf('/') + 1), fields: body.fields ?? {} }
  }

  async commit(writes: Write[]): Promise<void> {
    for (let i = 0; i < writes.length; i += 450) {
      const chunk = writes.slice(i, i + 450)
      await this.request(`${this.root}:commit`, {
        method: 'POST',
        body: JSON.stringify({
          writes: chunk.map((w) =>
            'delete' in w ? { delete: `${this.userPath}/${w.path}` } : { update: { name: `${this.userPath}/${w.path}`, fields: w.fields } },
          ),
        }),
      })
    }
  }
}
