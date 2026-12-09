import { captureAuthScope } from '@/utils/authSessionScope'
import { useCache } from '@/hooks/web/useCache'
import { isLink } from '@/utils/utils'

const { wsCache } = useCache()
const traces = new Map<string, { trace: string; current: () => boolean }>()
const traceId = () =>
  Array.from(crypto.getRandomValues(new Uint8Array(16)), byte =>
    byte.toString(16).padStart(2, '0')
  ).join('')

export const reportTrace = (id: unknown) => {
  const entry = traces.get(String(id))
  return entry?.current() ? entry.trace : undefined
}

export const beginReportPerformance = (id: unknown) => {
  const key = String(id)
  if (!/^[1-9]\d*$/.test(key) || !wsCache.get('user.token') || isLink()) return
  const current = captureAuthScope()
  let trace: string
  try {
    trace = traceId()
  } catch {
    return
  }
  const start = performance.now()
  traces.delete(key)
  if (traces.size >= 128) traces.delete(traces.keys().next().value)
  traces.set(key, { trace, current })
  let finished = false
  return (success: boolean) => {
    if (finished) return
    finished = true
    const elapsedMs = Math.round(performance.now() - start)
    if (!current() || reportTrace(id) !== trace || elapsedMs > 600000) return
    void import('@/config/axios')
      .then(({ default: request }) => {
        if (!current() || reportTrace(id) !== trace) return
        return request.post({
          url: '/community/performance/report',
          data: { reportId: key, trace, elapsedMs, success },
          timeout: 3000,
          handleErrorLocally: true
        })
      })
      .catch(() => undefined)
  }
}
