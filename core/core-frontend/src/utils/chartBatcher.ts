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
}
interface Options {
  send: (items: ChartBatchItem[]) => Promise<ChartBatchResponse>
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
  const single = async (entry: Entry) => {
    remove(entry)
    settleObsolete(entry)
    await Promise.all(
      live(entry).map(async subscriber => {
        try {
          finish(subscriber, undefined, await subscriber.single())
        } catch (error) {
          finish(subscriber, error)
        }
      })
    )
  }
  const execute = async (entries: Entry[]) => {
    try {
      if (entries.length === 1 && live(entries[0]).length === 1) {
        await single(entries[0])
        return
      }
      entries.forEach(entry => {
        entry.dispatched = true
      })
      const response = await options.send(entries.map(entry => entry.item))
      if (
        response?.available === false &&
        Array.isArray(response.items) &&
        !response.items.length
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
      const results = new Map<string, ChartBatchResult>()
      for (const result of response.items) {
        if (
          !result ||
          typeof result.requestId !== 'string' ||
          !Number.isInteger(result.code) ||
          (result.code === 0 && (result.data === null || typeof result.data !== 'object')) ||
          results.has(result.requestId)
        )
          throw new Error('Invalid chart batch item')
        results.set(result.requestId, result)
      }
      if (
        results.size !== entries.length ||
        entries.some(entry => !results.has(entry.item.requestId))
      )
        throw new Error('Incomplete chart batch response')
      for (const entry of entries) {
        remove(entry)
        const result = results.get(entry.item.requestId)
        settleObsolete(entry)
        const subscribers = live(entry)
        for (const subscriber of subscribers) {
          const value = subscribers.length === 1 ? result : JSON.parse(JSON.stringify(result))
          finish(subscriber, undefined, value)
        }
      }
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
      schedule()
    }
  }
  const drain = () => {
    timer = undefined
    while (pending.length && active < 2) {
      const first = pending.shift()
      if (!first) break
      settleObsolete(first)
      if (!live(first).length) {
        remove(first)
        continue
      }
      // A batch is scoped to a single canvas generation and auth/route.
      const scope = first.key.slice(0, first.key.indexOf('\n'))
      const entries = [first]
      const size = Math.max(1, Math.min(8, options.batchSize()))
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
      void execute(entries)
    }
    schedule()
  }
  function schedule() {
    if (!pending.length || active >= 2 || timer !== undefined) return
    timer = setTimeout(drain, options.windowMs ?? 16)
  }

  const run = (
    chart: Record<string, unknown>,
    query: QueryRequest,
    route: string,
    current: () => boolean,
    sameSession: () => boolean,
    fallback: () => Promise<unknown>
  ): Promise<unknown> => {
    if (!current()) return Promise.reject(obsolete())
    const key = JSON.stringify([query.scopeId, route]) + '\n' + JSON.stringify(chart)
    // Coalesce only queued entries. Joining an already dispatched entry could
    // cross a server permission-generation boundary.
    let entry = byKey.get(key)
    if (entry?.dispatched || entry?.done) entry = undefined
    if (!entry && pending.length >= maxPending) return fallback()
    if (!entry) {
      entry = {
        item: { requestId: options.nextId(), chart },
        key,
        subscribers: [],
        dispatched: false,
        done: false
      }
      pending.push(entry)
      byKey.set(key, entry)
    }
    const owned = entry
    return new Promise((resolve, reject) => {
      const subscriber: Subscriber = {
        query,
        current,
        sameSession,
        single: fallback,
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
      query.signal.addEventListener('abort', abort, { once: true })
      if (query.signal.aborted || !current()) abort()
      else schedule()
    })
  }
  return { run }
}
