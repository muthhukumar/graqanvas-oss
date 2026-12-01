import { existsSync, readFileSync } from 'node:fs'
import { chmod, mkdir, readFile, writeFile } from 'node:fs/promises'
import { homedir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

/** What `canvas-mcp login` writes. Only the refresh token is secret. */
export interface StoredConfig {
  apiKey?: string
  projectId?: string
  uid: string
  email?: string
  /** Long-lived Firebase refresh token; exchanged for short-lived ID tokens. Never the password. */
  refreshToken: string
}

export interface Config {
  apiKey: string
  projectId: string
  uid: string
  email: string
  refreshToken: string
}

export function configPath(): string {
  return process.env.CANVAS_MCP_CONFIG?.trim() || join(homedir(), '.config', 'canvas-mcp', 'config.json')
}

/** The graqanvas checkout this server lives in (mcp/dist → ../..). */
export function repoRoot(): string {
  return process.env.CANVAS_REPO_ROOT?.trim() || resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
}

export async function loadStoredConfig(): Promise<StoredConfig> {
  const path = configPath()
  let raw: string
  try {
    raw = await readFile(path, 'utf8')
  } catch {
    throw new Error(`No Canvas login found at ${path}. Run \`canvas-mcp login\` first.`)
  }
  let parsed: Partial<StoredConfig>
  try {
    parsed = JSON.parse(raw) as Partial<StoredConfig>
  } catch {
    throw new Error(`${path} is not valid JSON. Run \`canvas-mcp login\` again.`)
  }
  if (!parsed.refreshToken || !parsed.uid) {
    throw new Error(`${path} is incomplete (missing uid or refreshToken). Run \`canvas-mcp login\` again.`)
  }
  return { apiKey: parsed.apiKey, projectId: parsed.projectId, uid: parsed.uid, email: parsed.email, refreshToken: parsed.refreshToken }
}

export async function saveConfig(config: StoredConfig): Promise<void> {
  const path = configPath()
  await mkdir(dirname(path), { recursive: true, mode: 0o700 })
  await writeFile(path, JSON.stringify(config, null, 2) + '\n', { mode: 0o600 })
  await chmod(path, 0o600)
}

/** Who is editing, shown on the phone ("claude-code", "opencode"). */
export function agentName(): string {
  return (process.env.CANVAS_AGENT ?? 'claude').trim().toLowerCase() || 'claude'
}

/** The Firebase web key + project id the Android app already ships with. */
export function discoverFirebase(): { apiKey?: string; projectId?: string } {
  const services = join(repoRoot(), 'android', 'app', 'google-services.json')
  if (!existsSync(services)) return {}
  try {
    const json = JSON.parse(readFileSync(services, 'utf8')) as {
      project_info?: { project_id?: string }
      client?: { api_key?: { current_key?: string }[] }[]
    }
    return { projectId: json.project_info?.project_id, apiKey: json.client?.[0]?.api_key?.[0]?.current_key }
  } catch {
    return {}
  }
}

/** Loads the login and fills in the non-secret bits from env or the Android config. */
export async function loadConfig(): Promise<Config> {
  const stored = await loadStoredConfig()
  const discovered = discoverFirebase()
  const apiKey = process.env.CANVAS_API_KEY?.trim() || stored.apiKey || discovered.apiKey
  const projectId = process.env.CANVAS_PROJECT_ID?.trim() || stored.projectId || discovered.projectId
  if (!apiKey) throw new Error('No Firebase API key. Set CANVAS_API_KEY, or run from a checkout with android/app/google-services.json.')
  if (!projectId) throw new Error('No Firebase project id. Set CANVAS_PROJECT_ID, or run from a checkout with android/app/google-services.json.')
  return { apiKey, projectId, uid: stored.uid, email: stored.email ?? '', refreshToken: stored.refreshToken }
}
