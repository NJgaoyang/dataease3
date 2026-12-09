import { CanceledError } from 'axios'
import type { ChartBatchItem, ChartBatchResponse, ChartBatchResult } from './chartBatcher'

type Open = (items: ChartBatchItem[], signal: AbortSignal) => Promise<ReadableStream<Uint8Array>>
type Frame = ChartBatchResponse & { done: boolean; revision?: string; scope?: string }

// Use the existing authenticated Axios request pipeline to open the stream.
// Never replay a partially delivered or ambiguous query.
export const createChartStreamTransport =
  (open: Open, acceptRevision: (revision: string, scope?: string) => boolean) =>
  async (
    items: ChartBatchItem[],
    publish: (items: ChartBatchResult[]) => void,
    current: () => boolean
  ): Promise<ChartBatchResponse> => {
    if (!current()) throw new CanceledError('Obsolete chart stream')
    const controller = new AbortController()
    let reader: ReadableStreamDefaultReader<Uint8Array> | undefined
    const timer = setInterval(() => {
      if (!current()) controller.abort()
    }, 50)
    const decoder = new TextDecoder('utf-8', { fatal: true })
    let buffer = ''
    let delivered = false
    const maxFrame = 16 * 1024 * 1024 + 4096
    const assertCurrent = () => {
      if (!current() || controller.signal.aborted) throw new CanceledError('Obsolete chart stream')
    }
    try {
      reader = (await open(items, controller.signal)).getReader()
      while (true) {
        assertCurrent()
        const chunk = await reader.read()
        assertCurrent()
        if (chunk.done) throw new Error('Incomplete chart stream')
        buffer += decoder.decode(chunk.value, { stream: true })
        for (let newline = buffer.indexOf('\n'); newline >= 0; newline = buffer.indexOf('\n')) {
          if (newline > maxFrame) throw new Error('Oversized chart stream frame')
          const frame: Frame = JSON.parse(buffer.slice(0, newline))
          buffer = buffer.slice(newline + 1)
          if (!frame || typeof frame.done !== 'boolean' || !Array.isArray(frame.items))
            throw new Error('Invalid chart stream frame')
          if (frame.available === false) {
            if (delivered || !frame.done || frame.items.length)
              throw new Error('Invalid chart stream opt-out')
            return { available: false, items: [] }
          }
          if (
            frame.available !== true ||
            typeof frame.revision !== 'string' ||
            !/^\d{1,19}$/.test(frame.revision) ||
            !acceptRevision(frame.revision, frame.scope || undefined)
          )
            throw new CanceledError('Obsolete chart stream policy')
          assertCurrent()
          if (frame.done) return { available: true, items: frame.items }
          if (frame.items.length) {
            delivered = true
            publish(frame.items)
          }
        }
        if (buffer.length > maxFrame) throw new Error('Oversized chart stream frame')
      }
    } finally {
      clearInterval(timer)
      controller.abort()
      if (reader) void reader.cancel().catch(() => undefined)
    }
  }
