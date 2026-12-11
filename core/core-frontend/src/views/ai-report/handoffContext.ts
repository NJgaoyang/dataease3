import type { AiHandoffTicket } from '@/api/aiConversation'
import { useCache } from '@/hooks/web/useCache'

const STORAGE_KEY = 'de-ai-cross-scene-reference'
const scenes = ['sql', 'dataset-sql', 'dataset-calc-field', 'report-create']
const valid = (ticket: AiHandoffTicket | undefined): ticket is AiHandoffTicket =>
  !!ticket &&
  /^[0-9a-f-]{36}$/.test(ticket.key) &&
  scenes.includes(ticket.scene) &&
  Number.isFinite(ticket.expiresAt) &&
  ticket.expiresAt > Date.now()
const scope = () => {
  const { wsCache } = useCache()
  const uid = wsCache.get('user.uid')
  const oid = wsCache.get('user.oid')
  return uid && oid ? JSON.stringify([String(uid), String(oid)]) : ''
}
// Only opaque, short-lived, one-use key is stored for explicit cross-tab transfer.
// No source SQL, calculation, report, query rows or credential is stored here.
export const storeHandoff = (ticket: AiHandoffTicket) => {
  const owner = scope()
  if (!owner || !valid(ticket)) throw new Error('invalid handoff')
  localStorage.setItem(
    STORAGE_KEY,
    JSON.stringify({
      owner,
      ticket: { key: ticket.key, scene: ticket.scene, expiresAt: ticket.expiresAt }
    })
  )
}
export const readHandoff = (target: string): AiHandoffTicket | undefined => {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return undefined
    const { owner, ticket } = JSON.parse(raw)
    if (!valid(ticket) || !scope() || owner !== scope()) {
      localStorage.removeItem(STORAGE_KEY)
      return undefined
    }
    return scenes.includes(target) && ticket.scene !== target ? ticket : undefined
  } catch {
    return undefined
  }
}
export const consumeHandoff = (key: string) => {
  try {
    const record = JSON.parse(localStorage.getItem(STORAGE_KEY) || 'null')
    if (record?.owner === scope() && record?.ticket?.key === key)
      localStorage.removeItem(STORAGE_KEY)
  } catch {
    // Browser storage can be disabled; the server still enforces one-use.
  }
}
