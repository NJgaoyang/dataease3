import {
  checkAiReportEditorChart,
  openConversation,
  closeConversation,
  startConversationExecution,
  prepareAiReportMetricExtension,
  prepareAiReportEditorPatch,
  previewAiReport,
  readAiReportLabels,
  type AiReportDraftRequest,
  type AiReportPlan,
  type AiReportPreview
} from '@/api/aiConversation'
import { followConversation } from '@/api/aiConversationDelivery'
import { reportAppearance } from './reportDraft'
import { matchesChart } from './reportPreviewSteps'
import { replayReportOperation } from './reportRecovery'
import { batchLimit, type BatchEdit, type BatchMode, type BatchTarget } from './batchReport'

export type BatchChoice = { target: BatchTarget; mode: BatchMode }
export interface BatchReview extends BatchChoice {
  chart: AiReportPlan['charts'][number]
  nativeType: string
  proposal: AiReportDraftRequest
  preview?: AiReportPreview
  formulas: string[]
  conditions: string[]
}

const randomKey = () =>
  Array.from(crypto.getRandomValues(new Uint8Array(16)), v => v.toString(16).padStart(2, '0')).join(
    ''
  )

const instructions = {
  rename: '仅优化标题，保持原图表类型和字段。仅标题会应用，不更改数据。',
  extend:
    '仅在原指标之后追加指标，最多4个。保持原柱状图或折线图类型、维度、原指标及聚合顺序。不要筛选、钻取和期间比较。',
  replace: '针对当前单个图表生成替换方案，保持未要求变动的原字段及聚合。'
}

// One editor key retires each idle activity as the next opens. Its frozen result remains
// bound server-side to exactly one chart, dataset, execution, user and revision.
export function batchRun(canvasId: string, owner: () => boolean, isCurrent: () => boolean) {
  const editorId = randomKey()
  const abort = new AbortController()
  const sessions = new Set<string>()
  const signal = abort.signal
  const active = () => !signal.aborted && owner() && isCurrent()
  function guard() {
    if (!active()) throw Error('editor changed')
  }
  function release(id: string) {
    if (owner()) void closeConversation(id).catch(() => undefined)
  }
  function close() {
    abort.abort()
    sessions.forEach(release)
    sessions.clear()
  }
  async function planOne(choice: BatchChoice, text: string): Promise<BatchReview> {
    const { target, mode } = choice
    guard()
    await checkAiReportEditorChart(canvasId, target.id)
    const opening = {
      scene: 'report-create' as const,
      editorId,
      openKey: randomKey(),
      resourceId: target.dataset,
      sql: 'chart:' + target.id
    }
    const session = await replayReportOperation(() => openConversation(opening), active)
    const { sessionId, contextVersion, draftVersion } = session
    if (!active()) {
      release(sessionId)
      throw Error('editor changed')
    }
    sessions.add(sessionId)
    if (session.resourceId !== target.dataset || session.editorId !== editorId)
      throw Error('wrong session')
    const question =
      instructions[mode] +
      ' 只生成一个同数据集图表，标题2-64字符。不生成交互筛选组件、联动或布局。需求：' +
      text
    const submission = randomKey()
    const run = await replayReportOperation(
      () => startConversationExecution(sessionId, contextVersion, question, submission),
      active
    )
    guard()
    const { executionId } = run
    let cursor = 0
    const resultHolder: { plan?: AiReportPlan | null } = {}
    const done = await followConversation({
      session,
      executionId,
      cursor: () => cursor,
      signal,
      modelDeadline: run.deadline,
      readFirst: false,
      recovering: () => undefined,
      terminalReadError: e =>
        [401, 403, 404, 409].includes(
          (e as { response?: { status?: number } })?.response?.status ?? 0
        ),
      update: page => {
        guard()
        if (
          page.sessionId !== sessionId ||
          page.contextVersion !== contextVersion ||
          page.executionId !== executionId
        )
          throw Error('wrong delivery')
        for (const event of page.events) {
          if (event.sequence <= cursor) continue
          if (event.sequence !== cursor + 1) throw Error('delivery gap')
          cursor = event.sequence
        }
        if (page.cursor !== cursor) throw Error('incomplete delivery')
        const result = page.result
        if (
          page.status === 'COMPLETED' &&
          result?.type === 'REPORT_SUGGESTION' &&
          result.resourceId === target.dataset &&
          result.editorId === editorId &&
          result.draftVersion === draftVersion
        )
          resultHolder.plan = result.reportPlan
      }
    })
    guard()
    const plan = resultHolder.plan
    if (
      !done ||
      !plan ||
      plan.charts.length !== 1 ||
      plan.charts[0].datasetId ||
      plan.selectors?.length ||
      plan.linkages?.length ||
      plan.design?.unmatched?.length
    )
      throw Error('invalid proposal')
    const chart = plan.charts[0]
    if (mode === 'rename' && chart.metrics.some(metric => metric.calculation))
      throw Error('unexpected calculation')
    if (mode !== 'extend' && (chart.title.length < 2 || chart.title.length > 64))
      throw Error('invalid title')
    const proposal: AiReportDraftRequest = {
      sessionId,
      executionId,
      contextVersion,
      draftVersion,
      pid: '0',
      canvasType: 'dashboard',
      ...reportAppearance(plan)
    }
    const nativeType = proposal.appearances[0].nativeType
    if (!nativeType) throw Error('invalid native chart')
    const labels = (await readAiReportLabels(proposal, signal))[target.dataset]
    guard()
    const formulas: string[] = []
    const conditions: string[] = []
    if (mode === 'replace') {
      for (const filter of chart.filters ?? []) {
        if (!labels[filter.fieldId]) throw Error('invalid filter')
        conditions.push([labels[filter.fieldId], filter.operator, filter.value].join(' '))
      }
      for (const id of chart.drillFields ?? []) {
        if (!labels[id]) throw Error('invalid drill path')
        conditions.push('↳ ' + labels[id])
      }
      if (chart.dateGranularity) conditions.push(chart.dateGranularity)
      if (chart.sort) conditions.push(chart.sort)
      for (const { comparison } of chart.metrics) {
        if (comparison) conditions.push(comparison.type + ' · ' + comparison.result)
      }
    }
    let preview: AiReportPreview | undefined
    if (mode !== 'rename') {
      for (const { calculation } of chart.metrics) {
        if (!calculation) continue
        const resolved = calculation.expression.replace(/\[(\d+)\]/g, (_, id) => {
          if (!labels[id]) throw Error('invalid field')
          return '[' + labels[id] + ']'
        })
        formulas.push(calculation.name + ' = ' + resolved)
      }
      preview = await previewAiReport(proposal, 0, signal)
      guard()
      if (!matchesChart(chart, nativeType, preview)) throw Error('preview mismatch')
    }
    return { ...choice, chart, nativeType, proposal, formulas, conditions, preview }
  }
  async function prepare(review: BatchReview[]): Promise<BatchEdit[]> {
    if (!review.length || review.length > batchLimit) throw Error('invalid batch')
    const edits: BatchEdit[] = []
    for (const item of review) {
      guard()
      const { target, mode, proposal, nativeType, chart } = item
      if (!sessions.has(proposal.sessionId)) throw Error('invalid session')
      const patch = await (mode === 'extend'
        ? prepareAiReportMetricExtension(proposal, canvasId, target.id)
        : prepareAiReportEditorPatch(proposal, canvasId, target.id))
      guard()
      edits.push({ target, mode, patch, expectedType: nativeType, expectedTitle: chart.title })
    }
    return edits
  }
  return { close, planOne, prepare, guard }
}
