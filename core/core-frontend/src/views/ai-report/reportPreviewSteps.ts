import type { AiReportDraftRequest, AiReportPlan, AiReportPreview } from '@/api/aiConversation'

export type PreviewStep = {
  status: 'idle' | 'queued' | 'running' | 'succeeded' | 'failed'
  attempts: number
}

type Progress = {
  steps: PreviewStep[]
  previews: Record<number, AiReportPreview>
  running: boolean
}

export interface PreviewOptions {
  plan: () => AiReportPlan | undefined
  request: () => AiReportDraftRequest
  active: () => boolean
  disabled: () => boolean
  prepare: () => void
  onError: (message: string) => void
}

type PreviewRunner = PreviewOptions & {
  query: (
    request: AiReportDraftRequest,
    index: number,
    signal: AbortSignal
  ) => Promise<AiReportPreview>
  update: (progress: Progress) => void
}

// Never classify a generic 409, a gateway failure or an auth cancellation as a chart error.
// Only these two error-contract responses allow independent results to stay visible.
const isolatedFailure = (error: unknown) => {
  if (error === null || typeof error !== 'object') return false
  const { category, messageKey, httpStatus, code } = error as {
    category?: string
    messageKey?: string
    httpStatus?: number
    code?: number | string
  }
  return (
    (category === 'CONFLICT' &&
      messageKey === 'i18n_ai_concurrency' &&
      httpStatus === 409 &&
      String(code) === '50005') ||
    (category === 'UPSTREAM_TIMEOUT' && httpStatus === 504 && String(code) === '60005')
  )
}

const matchesChart = (
  chart: AiReportPlan['charts'][number],
  nativeType: string | undefined,
  result: AiReportPreview
) => {
  if (!nativeType || result?.title !== chart.title || result.type !== nativeType) return false
  const ids = [...chart.dimensions, ...chart.metrics.map(metric => metric.fieldId)]
  const dateField = chart.metrics[0]?.comparison?.dateFieldId
  if (chart.type === 'indicator' && dateField) ids.unshift(dateField)
  return (
    Array.isArray(result.columns) &&
    result.columns.length === ids.length &&
    result.columns.every(
      (col, i) => typeof col?.id === 'string' && !!col.id && (!ids[i] || col.id === ids[i])
    ) &&
    typeof result.limitReached === 'boolean' &&
    Array.isArray(result.rows) &&
    result.rows.length <= 50 &&
    result.rows.every(
      row =>
        Array.isArray(row) &&
        row.length === ids.length &&
        row.every(cell => cell === null || typeof cell === 'string')
    )
  )
}

const empty = (): Progress => ({ steps: [], previews: {}, running: false })

// Native plan preparation gates the whole queue. Each query must pass its own result
// check before delivery. This runner never retries the model or performs a draft write.
export function createReportPreviewWorkflow(options: PreviewRunner) {
  let controller: AbortController | undefined
  let snapshot = empty()
  let owner: AiReportPlan | undefined
  let revision = ''

  const publish = (progress: Progress) => {
    snapshot = progress
    options.update(progress)
  }
  const clearPreview = () => {
    const previous = controller
    controller = undefined
    owner = undefined
    revision = ''
    previous?.abort()
    publish(empty())
  }
  const stopPreview = () => {
    if (!controller) return
    clearPreview()
    options.onError('cancelled')
  }
  const run = async (selection: 'all' | 'failed' | number) => {
    if (controller || options.disabled()) return
    const plan = options.plan()
    if (!options.active() || !plan) {
      clearPreview()
      return
    }
    const task = new AbortController()
    controller = task
    const current = () =>
      controller === task && !task.signal.aborted && options.active() && options.plan() === plan
    try {
      options.prepare()
      if (!current()) return
      const request = options.request()
      const key = JSON.stringify([
        request.sessionId,
        request.executionId,
        request.contextVersion,
        request.draftVersion,
        request.canvasType
      ])
      const same = owner === plan && revision === key
      if (request.appearances.length !== plan.charts.length || !plan.charts.length)
        throw new Error('invalid native preview')
      if (selection === 'failed' && !same) throw new Error('stale retry')
      if (typeof selection === 'number' && (!Number.isInteger(selection) || !plan.charts[selection]))
        throw new Error('invalid chart')

      owner = plan
      revision = key
      const previews: Record<number, AiReportPreview> =
        same && selection !== 'all' ? { ...snapshot.previews } : {}
      const queue: number[] = []
      const steps = plan.charts.map((_, index): PreviewStep => {
        const previous = same ? snapshot.steps[index] : undefined
        const selected =
          selection === 'all' ||
          selection === index ||
          (selection === 'failed' && previous?.status === 'failed')
        if (!selected) return previous ?? { status: 'idle', attempts: 0 }
        delete previews[index]
        queue.push(index)
        return { status: 'queued', attempts: previous?.attempts ?? 0 }
      })
      if (!queue.length) return
      const progress = () =>
        publish({ steps: [...steps], previews: { ...previews }, running: true })
      // Admission permits one report read per actor and organization. Preserve serial order.
      for (const index of queue) {
        if (!current()) return
        const attempts = steps[index].attempts + 1
        steps[index] = { status: 'running', attempts }
        progress()
        if (!current()) return
        let result: AiReportPreview
        try {
          result = await options.query(request, index, task.signal)
        } catch (failure) {
          if (!current()) return
          if (!isolatedFailure(failure)) throw failure
          steps[index] = { status: 'failed', attempts }
          progress()
          continue
        }
        if (!current()) return
        if (!matchesChart(plan.charts[index], request.appearances[index].nativeType, result))
          throw new Error('invalid preview response')
        previews[index] = result
        steps[index] = { status: 'succeeded', attempts }
        progress()
      }
    } catch {
      const report = current()
      if (controller === task) clearPreview()
      if (report) options.onError('unverified')
    } finally {
      if (controller === task) {
        if (!current()) clearPreview()
        else {
          controller = undefined
          publish({ ...snapshot, running: false })
        }
      }
    }
  }
  return {
    previewAll: () => run('all'),
    previewChart: (index: number) => run(index),
    retryFailed: () => run('failed'),
    clearPreview,
    stopPreview
  }
}
