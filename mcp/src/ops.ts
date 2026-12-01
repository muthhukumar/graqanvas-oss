/** Every change is a list of ops (Ops.kt): the same ops are written to Firestore and inverted for undo. */
import type { Card, Edge } from './model.js'
import { Graph } from './graph.js'

export type Op =
  | { type: 'putCard'; card: Card }
  | { type: 'deleteCard'; id: string }
  | { type: 'putEdge'; edge: Edge }
  | { type: 'deleteEdge'; id: string }

export const putCard = (card: Card): Op => ({ type: 'putCard', card })
export const deleteCard = (id: string): Op => ({ type: 'deleteCard', id })
export const putEdge = (edge: Edge): Op => ({ type: 'putEdge', edge })
export const deleteEdge = (id: string): Op => ({ type: 'deleteEdge', id })

export function applying(g: Graph, ops: Op[]): Graph {
  const cards = new Map(g.cards)
  const edges = new Map(g.edges)
  for (const op of ops) {
    if (op.type === 'putCard') cards.set(op.card.id, op.card)
    else if (op.type === 'deleteCard') cards.delete(op.id)
    else if (op.type === 'putEdge') edges.set(op.edge.id, op.edge)
    else edges.delete(op.id)
  }
  return new Graph(cards, edges)
}

/** The last op per document wins; drops puts that change nothing. Keeps first-touch order. */
export function compact(g: Graph, ops: Op[]): Op[] {
  const last = new Map<string, Op>()
  for (const op of ops) {
    const key = op.type === 'putCard' ? `c/${op.card.id}` : op.type === 'deleteCard' ? `c/${op.id}` : op.type === 'putEdge' ? `e/${op.edge.id}` : `e/${op.id}`
    last.delete(key)
    last.set(key, op)
  }
  return [...last.values()].filter((op) => {
    if (op.type === 'putCard') return !same(g.cards.get(op.card.id), op.card, CARD_KEYS)
    if (op.type === 'putEdge') return !same(g.edges.get(op.edge.id), op.edge, EDGE_KEYS)
    if (op.type === 'deleteCard') return g.cards.has(op.id)
    return g.edges.has(op.id)
  })
}

const CARD_KEYS: (keyof Card)[] = ['id', 'text', 'x', 'y', 'w', 'h', 'color', 'createdAt', 'parentId', 'role', 'pinnedMass', 'folded', 'parked', 'done']
const EDGE_KEYS: (keyof Edge)[] = ['id', 'from', 'to', 'createdAt', 'kind', 'weight', 'label']

function same<T>(a: T | undefined, b: T, keys: (keyof T)[]): boolean {
  return a != null && keys.every((k) => a[k] === b[k])
}
