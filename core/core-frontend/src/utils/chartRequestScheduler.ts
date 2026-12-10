import { CanceledError } from 'axios'

interface Pending {
  signal: AbortSignal
  start: () => void
  cancel: () => void
}

// Bound only admission, not result delivery. Each query keeps its own HTTP,
// security revision, cancellation ID and independent completion callback.
export const createChartRequestScheduler = (capacity: () => number) => {
  const queue: Pending[] = []
  let active = 0
  const drain = () => {
    while (queue.length && active < Math.max(1, capacity())) {
      const item = queue.shift()
      if (!item) break
      item.signal.removeEventListener('abort', item.cancel)
      if (item.signal.aborted) {
        item.cancel()
        continue
      }
      active++
      item.start()
    }
  }
  const run = <T>(signal: AbortSignal, execute: () => Promise<T>): Promise<T> =>
    new Promise<T>((resolve, reject) => {
      if (signal.aborted) {
        reject(new CanceledError('Obsolete queued chart query'))
        return
      }
      const item: Pending = {
        signal,
        cancel: () => {
          const index = queue.indexOf(item)
          if (index !== -1) queue.splice(index, 1)
          signal.removeEventListener('abort', item.cancel)
          reject(new CanceledError('Obsolete queued chart query'))
        },
        start: () => {
          Promise.resolve()
            .then(() => {
              if (signal.aborted) throw new CanceledError('Obsolete chart query')
              return execute()
            })
            .then(resolve, reject)
            .finally(() => {
              active--
              drain()
            })
        }
      }
      signal.addEventListener('abort', item.cancel, { once: true })
      queue.push(item)
      drain()
    })
  return { run }
}
