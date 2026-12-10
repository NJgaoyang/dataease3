import { CanceledError } from 'axios'
import type { QueryRequest } from '@/config/axios/queryScope'

export interface ChartBatchItem {
  requestId: string
  chart: Record<string, unknown>
}
export interface ChartBatchResult {
  requestId: string
  code: number
  msg?: string
  data?: unknown
}
export interface ChartBatchResponse {
  available: boolean
  items: ChartBatchResult[]
}
interface Subscriber {
  query: QueryRequest
  current: () => boolean
  sameSession: () => boolean
  single: () => Promise<unknown>
  dispatched?: () => void
  resolve: (result: unknown) => void
  reject: (error: unknown) => void
  release: () => void
  settled: boolean
}
interface Entry {
  item: ChartBatchItem
  key: string
  subscribers: Subscriber[]
  dispatched: boolean
  done: boolean
  priority: boolean
  queuedAt: number
}
interface Options {
  send: (items: ChartBatchItem[]) => Promise<ChartBatchResponse>
  progressive?: (
    items: ChartBatchItem[],
    publish: (items: ChartBatchResult[]) => void,
    current: () => boolean,
    sameSession: () => boolean
  ) => Promise<ChartBatchResponse>
  progressiveEnabled?: () => boolean
  inFlightLimit?: () => number
  cancel: (requestId: string) => Promise<unknown>
  nextId: () => string
  batchSize: () => number
  windowMs?: number
}

const obsolete = () => new CanceledError('Obsolete chart batch query')

// A short collection window, a bounded number of concurrent batches and no
// persistent data cache. Results are copied before each consumer decodes them.
export const createChartBatcher = (options: Options) => {
  const pending: Entry[] = []
  const byKey = new Map<string, Entry>()
  const maxPending = 128
  let active = 0
  let inFlight = 0
  const progressiveEnabled = () => !!options.progressive && options.progressiveEnabled?.() === true
  const capacity = () => Math.max(1, Math.min(8, options.inFlightLimit?.() ?? 8))
  const canDispatch = () =>
    active < (progressiveEnabled() ? 4 : 2) && (!progressiveEnabled() || inFlight < capacity())
  let timer: ReturnType<typeof setTimeout> | undefined

  const finish = (subscriber: Subscriber, error: unknown, result?: unknown) => {
    if (subscriber.settled) return
    subscriber.settled = true
    subscriber.release()
    if (!subscriber.current()) subscriber.reject(obsolete())
    else if (error) subscriber.reject(error)
    else subscriber.resolve(result)
  }
  const remove = (entry: Entry) => {
    entry.done = true
    if (byKey.get(entry.key) === entry) byKey.delete(entry.key)
  }
  const live = (entry: Entry) =>
    entry.subscribers.filter(subscriber => !subscriber.settled && subscriber.current())
  const settleObsolete = (entry: Entry) => {
    for (const subscriber of entry.subscribers)
      if (!subscriber.settled && !subscriber.current()) finish(subscriber, obsolete())
  }
  const reclaimPending = () => {
    // A route/session may become obsolete without an AbortSignal notification.
    // Reclaim dead queued entries before rejecting a new live query.
    for (let i = pending.length - 1; i >= 0; i--) {
      const entry = pending[i]
      settleObsolete(entry)
      entry.subscribers = live(entry)
      if (entry.subscribers.length) continue
      pending.splice(i, 1)
      remove(entry)
    }
  }
  const single = async (entry: Entry) => {
    remove(entry)
    settleObsolete(entry)
    // Each direct request has its own authorization and cancellation context.
    // Do not turn one admitted entry into an unbounded fan-out on server opt-out.
    for (const subscriber of entry.subscribers) {
      if (subscriber.settled) continue
      if (!subscriber.current()) {
        finish(subscriber, obsolete())
        continue
      }
      try {
        finish(subscriber, undefined, await subscriber.single())
      } catch (error) {
        finish(subscriber, error)
      }
    }
  }
  const execute = async (entries: Entry[], progressive: boolean) => {
    let outstanding = entries.length
    const release = (count: number) => {
      const released = Math.min(outstanding, count)
      outstanding -= released
      inFlight -= released
      schedule()
    }
    try {
      if (entries.length === 1 && live(entries[0]).length === 1) {
        await single(entries[0])
        return
      }
      entries.forEach(entry => {
        entry.dispatched = true
        live(entry).forEach(subscriber => subscriber.dispatched?.())
      })
      const received = new Set<string>()
      const expected = new Map(entries.map(entry => [entry.item.requestId, entry]))
      const publish = (items: ChartBatchResult[], final = false) => {
        if (!Array.isArray(items)) throw new Error('Invalid chart batch response')
        const page = new Map<string, ChartBatchResult>()
        for (const result of items) {
          if (
            !result ||
            typeof result.requestId !== 'string' ||
            !Number.isInteger(result.code) ||
            (result.code === 0 && (result.data === null || typeof result.data !== 'object')) ||
            !expected.has(result.requestId) ||
            received.has(result.requestId) ||
            page.has(result.requestId)
          )
            throw new Error('Invalid chart batch item')
          page.set(result.requestId, result)
        }
        if (final && received.size + page.size !== entries.length)
          throw new Error('Incomplete chart batch response')
        for (const [id, result] of page) {
          received.add(id)
          release(1)
          const entry = expected.get(id)
          remove(entry)
          settleObsolete(entry)
          const subscribers = live(entry)
          for (const subscriber of subscribers) {
            const value = subscribers.length === 1 ? result : JSON.parse(JSON.stringify(result))
            finish(subscriber, undefined, value)
          }
        }
      }
      const items = entries.map(entry => entry.item)
      const response =
        progressive && options.progressive
          ? await options.progressive(
              items,
              publish,
              () => entries.some(entry => live(entry).length > 0),
              () =>
                entries.some(entry =>
                  entry.subscribers.some(subscriber => subscriber.sameSession())
                )
            )
          : await options.send(items)
      if (
        response?.available === false &&
        Array.isArray(response.items) &&
        !response.items.length &&
        received.size === 0
      ) {
        // Explicit server opt-out only. Never retry ambiguous transport,
        // authorization, signature or business failures.
        entries.forEach(entry => {
          entry.dispatched = false
        })
        await Promise.all(entries.map(single))
        return
      }
      if (response?.available !== true || !Array.isArray(response.items))
        throw new Error('Invalid chart batch response')
      publish(response.items, true)
    } catch (error) {
      for (const entry of entries) {
        if (
          entry.dispatched &&
          !entry.done &&
          entry.subscribers.some(subscriber => !subscriber.settled && subscriber.sameSession())
        ) {
          // An interrupted HTTP exchange may leave work on the server.
          void options.cancel(entry.item.requestId).catch(() => undefined)
        }
        remove(entry)
        entry.subscribers.forEach(subscriber => finish(subscriber, error))
      }
    } finally {
      active--
      release(outstanding)
      schedule()
    }
  }
  const drain = () => {
    timer = undefined
    while (pending.length && canDispatch()) {
      // Visible first-paint work may pass ordinary queued work, never
      // indefinitely: after 250ms FIFO wins again.
      const preferred =
        Date.now() - pending[0].queuedAt < 250
          ? pending.findIndex(entry => entry.priority && live(entry).length > 0)
          : -1
      const first = preferred > 0 ? pending.splice(preferred, 1)[0] : pending.shift()
      if (!first) break
      settleObsolete(first)
      if (!live(first).length) {
        remove(first)
        continue
      }
      // A batch is scoped to a single canvas generation and auth/route.
      const scope = first.key.slice(0, first.key.indexOf('\n'))
      const entries = [first]
      const progressive = progressiveEnabled()
      const size = Math.max(
        1,
        Math.min(8, options.batchSize(), progressive ? capacity() - inFlight : 8)
      )
      for (let i = 0; i < pending.length && entries.length < size; ) {
        const candidate = pending[i]
        if (candidate.key.slice(0, candidate.key.indexOf('\n')) !== scope) {
          i++
          continue
        }
        pending.splice(i, 1)
        settleObsolete(candidate)
        if (live(candidate).length) entries.push(candidate)
        else remove(candidate)
      }
      // No queued task may cross an authentication or route boundary.
      active++
      inFlight += entries.length
      void execute(entries, progressive)
    }
    schedule()
  }
  function schedule() {
    if (!pending.length || !canDispatch() || timer !== undefined) return
    timer = setTimeout(drain, options.windowMs ?? 16)
  }

  const run = (
    chart: Record<string, unknown>,
    query: QueryRequest,
    route: string,
    current: () => boolean,
    sameSession: () => boolean,
    fallback: () => Promise<unknown>,
    dispatched?: () => void,
    priority = false
  ): Promise<unknown> => {
    if (!current()) return Promise.reject(obsolete())
    const semanticChart = { ...chart }
    delete semanticChart.monitorQueryId
    const key =
      JSON.stringify([query.scopeId, route]) + '\n' + JSON.stringify([query.purpose, semanticChart])
    // Only callers in the exact same live request generation may join work
    // that is already dispatched. A new refresh gets a new AbortSignal, so
    // it must still obtain a fresh server authorization snapshot.
    let entry = byKey.get(key)
    if (
      entry?.done ||
      (entry?.dispatched &&
        !live(entry).some(
          subscriber =>
            subscriber.query.signal === query.signal &&
            subscriber.query.purpose === query.purpose &&
            subscriber.sameSession() &&
            sameSession()
        ))
    )
      entry = undefined
    if (!entry && pending.length >= maxPending) {
      reclaimPending()
      if (pending.length >= maxPending)
        return Promise.reject(new Error('Chart query queue is full'))
    }
    if (!entry) {
      entry = {
        item: { requestId: options.nextId(), chart },
        key,
        subscribers: [],
        dispatched: false,
        done: false,
        priority,
        queuedAt: Date.now()
      }
      pending.push(entry)
      byKey.set(key, entry)
    }
    if (priority) entry.priority = true
    // Reclaim obsolete subscribers before applying the bound, even if one
    // slow live subscriber keeps this entry active across many refreshes.
    settleObsolete(entry)
    entry.subscribers = live(entry)
    if (entry.subscribers.length >= 32)
      return Promise.reject(new Error('Chart query queue is full'))
    const owned = entry
    return new Promise((resolve, reject) => {
      const subscriber: Subscriber = {
        query,
        current,
        sameSession,
        single: fallback,
        dispatched,
        resolve,
        reject,
        settled: false,
        release: () => query.signal.removeEventListener('abort', abort)
      }
      const abort = () => {
        finish(subscriber, obsolete())
        if (!owned.subscribers.some(item => !item.settled && item.current())) {
          if (owned.dispatched && !owned.done && sameSession()) {
            void options.cancel(owned.item.requestId).catch(() => undefined)
          }
          const index = pending.indexOf(owned)
          if (index !== -1) pending.splice(index, 1)
          remove(owned)
        }
      }
      owned.subscribers.push(subscriber)
      if (owned.dispatched) subscriber.dispatched?.()
      query.signal.addEventListener('abort', abort, { once: true })
      if (query.signal.aborted || !current()) abort()
      else schedule()
    })
  }
  return { run }
}
