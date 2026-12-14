import { captureAuthScope } from '@/utils/authSessionScope'
import { useCache } from '@/hooks/web/useCache'
import { isLink } from '@/utils/utils'
import type { CanvasRuntime } from '@/hooks/web/useChartRuntimeCache'

const { wsCache } = useCache()
type FirstScreen = {
  start: number
  lastReady: number
  sealed: boolean
  sent: boolean
  total: number
  pending: number
  failed: number
  finishTimer?: ReturnType<typeof setTimeout>
}
type ReportScope = { trace: string; current: () => boolean; first: FirstScreen }
const traces = new Map<string, ReportScope>()
const longTasks: { start: number; duration: number }[] = []
let observerStarted = false
let longTaskSupported = false
const startLongTaskObserver = () => {
  if (observerStarted) return
  observerStarted = true
  try {
    if (
      typeof PerformanceObserver === 'undefined' ||
      !PerformanceObserver.supportedEntryTypes?.includes('longtask')
    )
      return
    const observer = new PerformanceObserver(list => {
      for (const entry of list.getEntries()) {
        if (entry.duration >= 50)
          longTasks.push({ start: entry.startTime, duration: entry.duration })
      }
      if (longTasks.length > 256) longTasks.splice(0, longTasks.length - 256)
    })
    observer.observe({ type: 'longtask', buffered: true })
    longTaskSupported = true
  } catch {
    // Unsupported browser. Leave the metric absent instead of recording zero.
  }
}
const longTaskStages = (start: number, end: number): Stages => {
  if (!longTaskSupported) return {}
  const overlaps = longTasks
    .map(task =>
      Math.max(0, Math.min(end, task.start + task.duration) - Math.max(start, task.start))
    )
    .filter(duration => duration > 0)
  return {
    longTasks: overlaps.length,
    longTaskMs: millis(overlaps.reduce((sum, duration) => sum + duration, 0)),
    longTaskMax: millis(Math.max(0, ...overlaps))
  }
}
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
  startLongTaskObserver()
  const start = performance.now()
  traces.delete(key)
  if (traces.size >= 128) traces.delete(traces.keys().next().value)
  const first: FirstScreen = {
    start,
    lastReady: start,
    sealed: false,
    sent: false,
    total: 0,
    pending: 0,
    failed: 0
  }
  const scope = { trace, current, first }
  traces.set(key, scope)
  let finished = false
  return (success: boolean, stages: Stages = {}) => {
    if (finished) return
    finished = true
    const elapsedMs = Math.round(performance.now() - start)
    if (!current() || reportTrace(id) !== trace || elapsedMs > 600000) return
    first.lastReady = Math.max(first.lastReady, performance.now())
    if (!success) {
      first.sealed = true
      first.sent = true
    }
    if (success && typeof window !== 'undefined') {
      // First visible cohort: register mounted, intersecting charts during initial
      // layout; lazy/offscreen charts and later filter interactions are excluded.
      const seal = () => {
        first.sealed = true
        if (!first.pending) publishFirst(key, scope)
        else first.finishTimer = setTimeout(() => publishFirst(key, scope), 30000)
      }
      setTimeout(seal, 350)
    }
    enqueue(
      { kind: 'REPORT', reportId: key, trace, elapsedMs, success, stages },
      () => current() && reportTrace(id) === trace
    )
  }
}

type Stages = Record<string, number>
type ClientEvent = {
  kind: 'REPORT' | 'CHART_CLIENT' | 'FIRST_PAINT'
  reportId: string
  chartId?: string
  trace: string
  queryId?: string
  elapsedMs: number
  success: boolean
  stages: Stages
}
type Queued = { event: ClientEvent; current: () => boolean }
const pending: Queued[] = []
let flushTimer: ReturnType<typeof setTimeout> | undefined
let flushing = false
const scheduleFlush = () => {
  if (flushing || flushTimer !== undefined || !pending.length) return
  flushTimer = setTimeout(async () => {
    flushTimer = undefined
    flushing = true
    const batch = pending.splice(0, 32).filter(item => item.current())
    try {
      if (batch.length) {
        const { default: request } = await import('@/config/axios')
        const events = batch.filter(item => item.current()).map(item => item.event)
        if (events.length)
          await request.post({
            url: '/community/performance/client',
            data: events,
            timeout: 3000,
            handleErrorLocally: true
          })
      }
    } catch {
      // Best-effort; do not retry or delay rendering.
    } finally {
      flushing = false
      scheduleFlush()
    }
  }, 500)
}
const enqueue = (event: ClientEvent, current: () => boolean) => {
  if (!current() || pending.length >= 256 || event.elapsedMs > 600000) return
  pending.push({ event, current })
  scheduleFlush()
}
const millis = (n: number) => Math.max(0, Math.min(600000, Math.round(n)))
const publishFirst = (reportId: string, scope: ReportScope) => {
  const first = scope.first
  if (first.sent) return
  first.sent = true
  clearTimeout(first.finishTimer)
  if (!scope.current() || traces.get(reportId) !== scope) return
  enqueue(
    {
      kind: 'FIRST_PAINT',
      reportId,
      trace: scope.trace,
      elapsedMs: millis((first.pending ? performance.now() : first.lastReady) - first.start),
      success: first.pending === 0 && first.failed === 0,
      stages: {
        charts: first.total,
        failed: first.failed,
        pending: first.pending,
        ...longTaskStages(first.start, first.lastReady)
      }
    },
    scope.current
  )
}

type ChartTiming = {
  reportId: string
  chartId: string
  scope: ReportScope
  id: string
  start: number
  request?: number
  dispatch?: number
  received?: number
  decoded?: number
  backendId?: string
  serverMs?: number
  success: boolean
  stages: Stages
  first: boolean
  directFirst: boolean
}
// Classify by the whole dashboard, never by how many requests reached the queue so far.
const isTablePair = (canvas: CanvasRuntime, reportId: string, chartId: string) => {
  if (canvas.dvInfo?.type !== 'dashboard' || String(canvas.dvInfo.id) !== reportId) return false
  const views = canvas.canvasViewInfo
  if (!views?.[chartId] || views[chartId].type === 'VQuery') return false
  const ids = Object.keys(views).filter(id => views[id]?.type !== 'VQuery')
  return (
    ids.length === 2 &&
    ids.every(id => views[id]?.type && !views[id].isPlugin) &&
    ids.some(id => views[id].type === 'table-normal')
  )
}
const charts = new Map<string, ChartTiming>()
export const beginChartPerformance = (
  report: unknown,
  chart: unknown,
  queuedAt: number,
  visible: boolean,
  desktopPreview?: CanvasRuntime
) => {
  const reportId = String(report)
  const chartId = String(chart)
  const scope = traces.get(reportId)
  if (!scope?.current() || !/^[1-9]\d*$/.test(chartId) || charts.size >= 256) return
  let id: string
  try {
    id = traceId()
  } catch {
    return
  }
  const start = performance.now()
  const first = visible && !scope.first.sealed
  if (first) {
    scope.first.total++
    scope.first.pending++
  }
  charts.set(id, {
    reportId,
    chartId,
    scope,
    id,
    start,
    success: true,
    stages: { viewport: millis(start - queuedAt) },
    first,
    directFirst:
      first &&
      scope.first.total <= 2 &&
      !!desktopPreview &&
      isTablePair(desktopPreview, reportId, chartId)
  })
  return id
}
const getChart = (id: unknown) => (typeof id === 'string' ? charts.get(id) : undefined)
export const chartMonitorTrace = (id: unknown) => getChart(id)?.scope.trace
export const chartMonitorFirst = (id: unknown) => getChart(id)?.first === true
export const preferDirectFirst = (id: unknown, report: unknown, chart: unknown) => {
  const timing = getChart(id)
  return (
    timing?.directFirst === true &&
    timing.reportId === String(report) &&
    timing.chartId === String(chart) &&
    timing.scope === traces.get(timing.reportId) &&
    timing.scope.current()
  )
}
export const chartRequestStarted = (id: unknown) => {
  const chart = getChart(id)
  if (chart) chart.request = performance.now()
}
export const chartRequestDispatched = (id: unknown) => {
  const chart = getChart(id)
  if (chart) chart.dispatch = performance.now()
}
export const chartResponseReceived = (
  id: unknown,
  backendId: unknown,
  success: boolean,
  serverMs?: unknown
) => {
  const chart = getChart(id)
  if (!chart) return
  chart.received = performance.now()
  chart.success = success
  if (typeof serverMs === 'number' && Number.isFinite(serverMs) && serverMs >= 0)
    chart.serverMs = millis(serverMs)
  if (typeof backendId === 'string' && /^[0-9a-f]{32}$/.test(backendId)) chart.backendId = backendId
}
export const chartResponseDecoded = (id: unknown) => {
  const chart = getChart(id)
  if (chart) chart.decoded = performance.now()
}
export const cancelChartPerformance = (id: unknown) => {
  const chart = getChart(id)
  if (!chart) return
  charts.delete(chart.id)
  if (chart.first) {
    chart.scope.first.pending--
    chart.scope.first.failed++
    chart.scope.first.lastReady = Math.max(chart.scope.first.lastReady, performance.now())
    if (chart.scope.first.sealed && !chart.scope.first.pending)
      publishFirst(chart.reportId, chart.scope)
  }
}
export const finishChartPerformance = (id: unknown, current: () => boolean, success = true) => {
  const chart = getChart(id)
  if (!chart) return
  charts.delete(chart.id)
  const completed = performance.now()
  const stages = chart.stages
  if (chart.request != null) stages.prepare = millis(chart.request - chart.start)
  if (chart.dispatch != null && chart.request != null)
    stages.queue = millis(chart.dispatch - chart.request)
  if (chart.received != null && chart.dispatch != null)
    stages.response = millis(chart.received - chart.dispatch)
  if (chart.serverMs != null) {
    stages.server = chart.serverMs
    if (stages.response != null && stages.response >= chart.serverMs)
      stages.responseOther = stages.response - chart.serverMs
  }
  if (chart.decoded != null && chart.received != null)
    stages.decode = millis(chart.decoded - chart.received)
  if (chart.decoded != null) stages.render = millis(completed - chart.decoded)
  const valid = () => chart.scope.current() && traces.get(chart.reportId) === chart.scope
  let sent = false
  const publish = (painted: boolean) => {
    if (sent) return
    sent = true
    clearTimeout(timer)
    const ok = chart.success && success && current() && valid()
    if (painted) stages.paint = millis(performance.now() - completed)
    Object.assign(stages, longTaskStages(chart.start, completed))
    if (chart.first) {
      chart.scope.first.pending--
      chart.scope.first.lastReady = Math.max(chart.scope.first.lastReady, performance.now())
      if (!ok || !painted) chart.scope.first.failed++
      if (chart.scope.first.sealed && !chart.scope.first.pending)
        publishFirst(chart.reportId, chart.scope)
    }
    if (valid() && current())
      enqueue(
        {
          kind: 'CHART_CLIENT',
          reportId: chart.reportId,
          chartId: chart.chartId,
          trace: chart.scope.trace,
          queryId: chart.backendId || chart.id,
          elapsedMs: millis(completed - chart.start + stages.viewport),
          success: ok,
          stages
        },
        chart.scope.current
      )
  }
  const timer = setTimeout(() => publish(false), 1000)
  if (typeof requestAnimationFrame === 'function')
    requestAnimationFrame(() => requestAnimationFrame(() => publish(true)))
  else publish(false)
}
