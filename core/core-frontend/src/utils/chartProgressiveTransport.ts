import { CanceledError } from 'axios'
import type { ChartBatchItem, ChartBatchResponse, ChartBatchResult } from './chartBatcher'

export interface ChartBatchHandle extends ChartBatchResponse {
  batchId: string | null
  done: boolean
}

interface Transport {
  start: (items: ChartBatchItem[]) => Promise<ChartBatchHandle>
  poll: (batchId: string) => Promise<ChartBatchHandle>
  close: (batchId: string) => Promise<unknown>
}

// The server holds at most one bounded batch; use ordinary authenticated requests
// so HMAC, session refresh and policy revision handling are not bypassed.
export const createChartProgressiveTransport =
  (transport: Transport) =>
  async (
    items: ChartBatchItem[],
    publish: (items: ChartBatchResult[]) => void,
    current: () => boolean,
    sameSession: () => boolean
  ): Promise<ChartBatchResponse> => {
    let batchId: string | undefined
    let done = false
    const validate = (page: ChartBatchHandle) => {
      if (!page || !Array.isArray(page.items) || typeof page.done !== 'boolean')
        throw new Error('Invalid chart batch handle')
      if (page.available === false) {
        if (batchId || !page.done || page.batchId || page.items.length)
          throw new Error('Invalid chart batch opt-out')
        return
      }
      if (
        page.available !== true ||
        (page.done && page.batchId !== null) ||
        (!page.done &&
          (typeof page.batchId !== 'string' ||
            !/^[0-9a-f-]{36}$/.test(page.batchId) ||
            (batchId && page.batchId !== batchId)))
      )
        throw new Error('Invalid chart batch handle')
    }
    try {
      if (!current()) throw new CanceledError('Obsolete chart batch')
      let page = await transport.start(items)
      // Retain a valid handle for cleanup even if the response is obsolete.
      if (typeof page?.batchId === 'string' && /^[0-9a-f-]{36}$/.test(page.batchId))
        batchId = page.batchId
      validate(page)
      for (;;) {
        if (!current()) throw new CanceledError('Obsolete chart batch')
        if (page.done) {
          done = true
          return { available: page.available, items: page.items }
        }
        publish(page.items)
        if (!current()) throw new CanceledError('Obsolete chart batch')
        // Long poll is bounded on the server. No automatic retry after ambiguous failures.
        page = await transport.poll(batchId!)
        validate(page)
      }
    } finally {
      if (batchId && !done && sameSession()) void transport.close(batchId).catch(() => undefined)
    }
  }
