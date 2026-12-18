// Transport failure is not a confirmed model failure. Only repeat a frozen operation with
// its original server idempotency key; never retry a new model execution implicitly.
export const uncertainReportResponse = (error: unknown): boolean => {
  if (!error || typeof error !== 'object') return false
  const e = error as {
    response?: { status?: number }
    transportCode?: string
    code?: string | number
    messageKey?: string
  }
  if (!e.response)
    return ['ERR_NETWORK', 'ECONNABORTED', 'ETIMEDOUT', 'ECONNRESET'].includes(
      String(e.transportCode ?? e.code)
    )
  if (e.messageKey) return e.messageKey === 'i18n_ai_execution_route_unavailable'
  return [502, 503, 504].includes(e.response.status ?? 0)
}
export async function replayReportOperation<T>(
  operation: () => Promise<T>,
  current: () => boolean,
  wait: (ms: number) => Promise<unknown> = ms => new Promise(resolve => setTimeout(resolve, ms))
): Promise<T> {
  for (let attempt = 0; ; attempt++) {
    if (!current()) throw new Error('scope changed')
    try {
      return await operation()
    } catch (error) {
      if (attempt >= 2 || !current() || !uncertainReportResponse(error)) throw error
      await wait(attempt === 0 ? 200 : 800)
    }
  }
}

// A page refresh may recover a pending operation by its random idempotency key. Do not
// store the session, prompt, reference image, credentials, plan or preview values here.
export type ReportCheckpoint = {
  submissionKey: string
  retryKey?: string
  canvasType: 'dashboard' | 'dataV'
  ask: boolean
  expiresAt: number
  restores: number
  queue?: number[]
  archived?: boolean
}

const checkpointKey = 'de-ai-pending-report-v1'
const validCheckpoint = (item: ReportCheckpoint, now: number) =>
  !!item &&
  typeof item.submissionKey === 'string' &&
  /^report-[0-9a-f]{32}$/.test(item.submissionKey) &&
  (item.retryKey === undefined ||
    (typeof item.retryKey === 'string' && /^[0-9a-f]{32}$/.test(item.retryKey))) &&
  (item.canvasType === 'dashboard' || item.canvasType === 'dataV') &&
  typeof item.ask === 'boolean' &&
  (item.archived === undefined || typeof item.archived === 'boolean') &&
  Number.isSafeInteger(item.expiresAt) &&
  item.expiresAt > now &&
  item.expiresAt <= now + 1800000 &&
  Number.isInteger(item.restores) &&
  item.restores >= 0 &&
  item.restores <= 3 &&
  (item.queue === undefined ||
    (Array.isArray(item.queue) &&
      item.queue.length > 0 &&
      item.queue.length <= 24 &&
      item.queue.length === new Set(item.queue).size &&
      item.queue.every(index => Number.isInteger(index) && index >= 0 && index < 24)))

export function reportCheckpoints(
  owner: () => string,
  storage: () => Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> = () => sessionStorage
) {
  const read = (): ReportCheckpoint | undefined => {
    try {
      const raw = storage().getItem(checkpointKey)
      if (!raw) return
      const entry = raw.length <= 1024 && JSON.parse(raw)
      const scope = owner()
      if (scope && scope === entry?.owner && validCheckpoint(entry?.item, Date.now()))
        return entry.item
      storage().removeItem(checkpointKey)
    } catch {
      // Blocked or corrupt browser storage must never prevent opening the assistant.
    }
  }
  const write = (item: ReportCheckpoint) => {
    try {
      const scope = owner()
      if (!scope || !validCheckpoint(item, Date.now())) return false
      const { submissionKey, retryKey, canvasType, ask, expiresAt, restores, queue, archived } =
        item
      storage().setItem(
        checkpointKey,
        JSON.stringify({
          owner: scope,
          item: { submissionKey, retryKey, canvasType, ask, expiresAt, restores, queue, archived }
        })
      )
      return true
    } catch {
      return false
    }
  }
  const clear = (key: string) => {
    try {
      if (read()?.submissionKey === key) storage().removeItem(checkpointKey)
    } catch {
      // Storage is optional.
    }
  }
  const claim = () => {
    const item = read()
    if (!item) return
    if (item.restores >= 3) {
      clear(item.submissionKey)
      return
    }
    const next = { ...item, restores: item.restores + 1 }
    if (write(next)) return next
  }
  return { write, read, claim, clear }
}

// Never resend a prompt when reconnecting. Wait for connectivity or a bounded polling
// interval, whichever comes first. Cancellation must detach listeners even when offline.
export const waitForReportNetwork = (signal: AbortSignal, delay: number) =>
  new Promise<void>(resolve => {
    if (signal.aborted) return resolve()
    const done = () => {
      window.clearTimeout(timer)
      signal.removeEventListener('abort', done)
      window.removeEventListener('online', done)
      resolve()
    }
    const timer = window.setTimeout(done, delay)
    window.addEventListener('online', done, { once: true })
    signal.addEventListener('abort', done, { once: true })
  })
