/**
 * The Canvas data model, ported from android/.../domain/Model.kt, plus the Firestore codec that
 * mirrors data/CanvasRepository.kt field for field (so the phone reads what we write unchanged).
 */
import { fv, readFields, type Fields } from './firestore.js'

export type Role = 'note' | 'question' | 'insight' | 'action'
export const ROLES: Role[] = ['note', 'question', 'insight', 'action']
export const ROLE_GLYPH: Record<Role, string> = { note: '', question: '?', insight: '✦', action: '☐' }

export type Kind = 'flows' | 'supports' | 'conflicts' | 'associates'
export const KINDS: Kind[] = ['flows', 'supports', 'conflicts', 'associates']
/** `associates` links are mutual: they count as connections but not as "in" or "out". */
export const directed = (k: Kind): boolean => k !== 'associates'

export interface Card {
  id: string
  text: string
  x: number
  y: number
  w: number
  h: number
  color: number
  createdAt: number
  parentId: string | null
  role: Role
  pinnedMass: number
  folded: boolean
  parked: boolean
  done: boolean
  /**
   * A page: long-form content (lightweight Markdown: `## Section`, `- Term: meaning`, bullets, **bold**,
   * `> callout`) kept apart from [text], which stays the short title shown on the canvas. Absent = plain card.
   */
  body?: string
  /** Where this card's hub sits inside its own sub-canvas (the phone's "↑ parent" card); absent = never placed. */
  innerX?: number
  innerY?: number
}

export interface Edge {
  id: string
  from: string
  to: string
  createdAt: number
  kind: Kind
  weight: number
  label: string | null
}

export const DEFAULT_W = 160
export const DEFAULT_H = 48
export const COLOR_COUNT = 6
export const MAX_PIN = 2
export const MAX_TEXT = 20_000
export const MAX_BODY = 100_000
export const COLOR_NAMES = ['stone', 'lichen', 'amber', 'rose', 'sky', 'dark'] as const

export function card(id: string, text: string, x: number, y: number, extra: Partial<Card> = {}): Card {
  return {
    id, text, x, y, w: DEFAULT_W, h: DEFAULT_H, color: 0, createdAt: 0, parentId: null,
    role: 'note', pinnedMass: 0, folded: false, parked: false, done: false, ...extra,
  }
}

export function edge(id: string, from: string, to: string, extra: Partial<Edge> = {}): Edge {
  return { id, from, to, createdAt: 0, kind: 'flows', weight: 1, label: null, ...extra }
}

/** Labels are one or two short words: trimmed, single-spaced, at most 20 characters (Edge.cleanLabel). */
export function cleanLabel(raw: string | null | undefined): string | null {
  if (raw == null) return null
  const s = raw.trim().split(/\s+/).filter(Boolean).slice(0, 2).join(' ').slice(0, 20).trim()
  return s || null
}

export const roleOf = (id: unknown): Role => (ROLES.includes(id as Role) ? (id as Role) : 'note')

/** Reads a kind, falling back to the Synapse build's `polarity` (relieves → conflicts, else flows). */
export function kindOf(kind: unknown, legacyPolarity?: unknown): Kind {
  if (KINDS.includes(kind as Kind)) return kind as Kind
  return legacyPolarity === 'relieves' ? 'conflicts' : 'flows'
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v))
const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null)

// ------------------------------------------------------------------ Firestore codec

/** Card → the exact field set `Card.toMap()` writes (x/y/w/h doubles, ints for color/pin/times). */
export function cardFields(c: Card, now: number): Fields {
  return {
    text: fv.str(c.text), x: fv.dbl(c.x), y: fv.dbl(c.y), w: fv.dbl(c.w), h: fv.dbl(c.h),
    color: fv.int(c.color), createdAt: fv.int(c.createdAt), updatedAt: fv.int(now),
    parentId: fv.optStr(c.parentId), role: fv.str(c.role), pinnedMass: fv.int(c.pinnedMass),
    folded: fv.bool(c.folded), done: fv.bool(c.done), status: fv.str(c.parked ? 'parked' : 'active'),
    // Writes replace the whole document, so the hub position must ride along or it would be lost.
    ...(c.innerX != null && c.innerY != null ? { innerX: fv.dbl(c.innerX), innerY: fv.dbl(c.innerY) } : {}),
    // Same for a page's body: leaving it out of a write would delete it.
    ...(c.body ? { body: fv.str(c.body) } : {}),
  }
}

export function edgeFields(e: Edge): Fields {
  return {
    from: fv.str(e.from), to: fv.str(e.to), createdAt: fv.int(e.createdAt),
    kind: fv.str(e.kind), weight: fv.int(e.weight), label: fv.optStr(e.label),
  }
}

/** Mirrors `DocumentSnapshot.toCard()`. */
export function cardFrom(id: string, fields: Fields): Card {
  const d = readFields(fields)
  return {
    id,
    text: typeof d.text === 'string' ? d.text : '',
    x: num(d.x) ?? 0,
    y: num(d.y) ?? 0,
    w: num(d.w) ?? DEFAULT_W,
    h: num(d.h) ?? DEFAULT_H,
    color: clamp(Math.trunc(num(d.color) ?? 0), 0, COLOR_COUNT - 1),
    createdAt: num(d.createdAt) ?? 0,
    parentId: typeof d.parentId === 'string' ? d.parentId : null,
    role: roleOf(d.role),
    pinnedMass: clamp(Math.trunc(num(d.pinnedMass) ?? 0), 0, MAX_PIN),
    folded: d.folded === true,
    parked: d.status === 'parked',
    done: d.done === true,
    ...(num(d.innerX) != null && num(d.innerY) != null ? { innerX: num(d.innerX)!, innerY: num(d.innerY)! } : {}),
    ...(typeof d.body === 'string' && d.body.trim() ? { body: d.body } : {}),
  }
}

/** Mirrors `DocumentSnapshot.toEdge()`; null when from/to are missing. */
export function edgeFrom(id: string, fields: Fields): Edge | null {
  const d = readFields(fields)
  if (typeof d.from !== 'string' || typeof d.to !== 'string') return null
  const rawLabel = typeof d.label === 'string' ? d.label : typeof d.tag === 'string' ? d.tag : null
  return {
    id, from: d.from, to: d.to, createdAt: num(d.createdAt) ?? 0,
    kind: kindOf(d.kind, d.polarity),
    weight: clamp(Math.trunc(num(d.weight) ?? 1), 1, 3),
    label: cleanLabel(rawLabel),
  }
}

/** The fields that carry meaning, for "did someone change this since?" checks. Size is left out: the phone re-measures it. */
export function cardSignature(c: Card): string {
  return JSON.stringify([c.text, c.x, c.y, c.color, c.parentId, c.role, c.pinnedMass, c.folded, c.parked, c.done, c.body ?? null])
}

export function edgeSignature(e: Edge): string {
  return JSON.stringify([e.from, e.to, e.kind, e.weight, e.label])
}

/** Height a card will have once the phone measures it: 14.5sp text on 22sp lines, 14dp padding each side. */
export function estimateHeight(text: string, w = DEFAULT_W): number {
  const perLine = Math.max(8, Math.floor((w - 28) / 7.4))
  let lines = 0
  for (const para of (text || ' ').split('\n')) lines += Math.max(1, Math.ceil(para.length / perLine))
  return Math.max(DEFAULT_H, lines * 22 + 26)
}

/** Cards hug their text between 120 and 280 wide (the app's `widthIn(120.dp, 280.dp)`), 14 padding a side. */
export function estimateWidth(text: string): number {
  const longest = Math.max(...(text || ' ').split('\n').map((l) => l.length))
  return Math.round(Math.min(280, Math.max(120, longest * 7.4 + 28)))
}

export const firstLine = (c: Card): string => c.text.split('\n')[0]?.trim() || '(empty)'

/** Sections (`#`/`##` headings) and entries (list items) in a page body: what the canvas card's subtitle counts. */
export function pageStats(body: string): { sections: number; entries: number } {
  let sections = 0, entries = 0
  for (const raw of body.split('\n')) {
    const l = raw.trim()
    if (/^#{1,3}\s+\S/.test(l)) sections++
    else if (/^([-*•]|\d+[.)])\s+\S/.test(l)) entries++
  }
  return { sections, entries }
}
