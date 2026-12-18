import request from '@/config/axios'
import { createQueryScope, type QueryRequest } from '@/config/axios/queryScope'

export interface AiConversationResource {
  id: string
  name: string
}
export type SqlPreviewOutcome =
  | 'SUCCESS'
  | 'UNKNOWN_COLUMN'
  | 'UNKNOWN_TABLE'
  | 'AMBIGUOUS_COLUMN'
  | 'SYNTAX'
  | 'TIMEOUT'
  | 'FAILED'
export interface AiSqlPreview {
  resourceId: string
  isCross: boolean
  outcome: SqlPreviewOutcome
  revision: number
}
export interface AiCalcFieldDraft {
  currentExpression?: string
  preserveType?: boolean
  fieldId: string
  dataset: {
    id: string | null
    pid: string
    isCross: boolean
    allFields: { id?: string; params?: unknown; deType?: number }[]
    union: unknown[]
  }
}
export interface AiCalcFieldSuggestion {
  boundExpression?: string | null
  expression: string
  name: string
  groupType: 'd' | 'q'
  deType: number
  validation: 'DETAIL_PASS' | 'AGGREGATE_PLACEHOLDER' | 'INVALID' | 'PREVIEW_FAILED'
  reason?:
    | 'invalid_formula'
    | 'formula_execution_failed'
    | 'dataset_preview_failed'
    | 'preview_unavailable'
    | 'no_preview_rows'
    | ''
}
export interface AiConversationSession {
  sessionId: string
  contextVersion: string
  scene: string
  resourceId: string
  resourceName: string
  editorId: string
  expiresAt: number
  resourceVersion: string
  draftVersion: string
}
export interface AiConversationAnswer {
  sessionId: string
  executionId: string
  contextVersion: string
  status: 'COMPLETED'
  text: string
}
const data = <T>(promise: Promise<{ data: T }>) => promise.then(result => result.data)
export const getAiAvailability = (signal?: AbortSignal) =>
  data<{ available: boolean; revision?: string | null }>(
    request.get({ url: '/ai/availability', signal, handleErrorLocally: true })
  )
export const getConversationResources = () =>
  data<AiConversationResource[]>(request.get({ url: '/ai/conversations/resources' }))
export const openConversation = (value: {
  scene: 'sql' | 'dataset-sql' | 'dataset-calc-field' | 'report-create' | 'report-analysis'
  calcField?: AiCalcFieldDraft
  resourceId: string
  editorId: string
  sql: string
  isCross?: boolean
  systemVariableNames?: string[]
  preview?: AiSqlPreview & {
    currentRevision: number
    currentResourceId?: string
    currentIsCross?: boolean
  }
  openKey?: string
  previousSessionId?: string
  previousExecutionId?: string
  handoffKey?: string
}) => data<AiConversationSession>(request.post({ url: '/ai/conversations', data: value }))
export interface AiHandoffTicket {
  key: string
  scene: string
  expiresAt: number
}
export const createAiHandoff = (sessionId: string, executionId: string) =>
  data<AiHandoffTicket>(
    request.post({
      url: '/ai/conversation-handoff',
      data: { sessionId, executionId, consent: true },
      handleErrorLocally: true
    })
  )
export const sendConversationTurn = (id: string, contextVersion: string, text: string) =>
  data<AiConversationAnswer>(
    request.post({ url: `/ai/conversations/${id}/turns`, data: { contextVersion, text } })
  )
export const closeConversation = (id: string) =>
  request.delete({ url: `/ai/conversations/${id}`, handleErrorLocally: true })

export interface AiConversationExecution {
  sessionId: string
  executionId: string
  contextVersion: string
  status: 'RUNNING' | 'COMPLETED' | 'CANCELLED' | 'FAILED'
  deadline: number
  context?: AiConversationSession
  taskId?: string
  attemptId?: string
  attemptNumber?: number
  sourceAttemptId?: string
  retryEligible?: boolean
  recovery?: AiRecoveryProgress
}
export interface AiRecoveryProgress {
  stepId: string | null
  stepKind: string | null
  technicalRetries: number
  corrections: number
  reason: string | null
}
export const aiRecoveryReasonKey = (reason: string) => {
  switch (reason) {
    case 'connection_failed':
    case 'provider_rate_limit':
    case 'provider_unavailable':
    case 'model_correction':
      return `ai_conversation.recovery_reason_${reason}`
    default:
      return 'ai_conversation.recovery_reason_retry'
  }
}
export interface AiConversationTool {
  stepNumber?: number
  fieldCount?: number
  callId: string
  name: string
  status: 'STARTED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'
  parameters: Record<string, string>
  result?: string
  resultSequence?: number
  outcome?: string
}
export interface AiSqlTableEvidence {
  table: string
  relations?: {
    name: string
    leftTable: string
    rightTable: string
    cardinality: string
    joinType: string
    actual?: { leftTable: string; joinType: string; rightTable: string }
    conditions: { leftField: string; rightField: string }[]
  }[]
  inspected: boolean
  description?: string | null
  grain?: string | null
  fields: {
    name: string
    type: string
    comment?: string | null
    businessName?: string | null
    description?: string | null
    values: { value: string; meaning: string }[]
  }[]
}
export interface AiReportPlan {
  name: string
  columns?: 1 | 2 | 3
  design?: {
    theme: 'light' | 'dark'
    palette?: string[]
    positions: { x: number; y: number; width: number; height: number; donut?: boolean }[]
    unmatched?: string[]
    skin?: {
      background: string
      panel: string
      titleColor: string
      titleSize: number
      font: 'PingFang' | 'Microsoft YaHei'
      align: 'left' | 'center' | 'right'
      bold: boolean
      radius: number
      frame: 'plain' | 'line' | 'board'
      heading: boolean
      groups: number[][]
    } | null
  }
  linkages?: {
    sourceChart: number
    targetChart: number
    fieldId: string
    targetFieldId?: string | null
  }[]
  selectors?: {
    fieldId: string
    kind: 'select' | 'date'
    sourceChart?: number | null
    bindings?: { chart: number; fieldId: string }[] | null
    sort?: 'asc' | 'desc' | null
    multiple?: boolean | null
    defaultFirst?: boolean | null
  }[]
  selectorButtons?: ('sure' | 'clear' | 'reset')[] | null
  charts: {
    datasetId?: string | null
    type:
      | 'indicator'
      | 'bar'
      | 'bar-horizontal'
      | 'bar-stack'
      | 'bar-stack-horizontal'
      | 'line'
      | 'area'
      | 'area-stack'
      | 'pie'
      | 'pie-rose'
      | 'pie-donut-rose'
      | 'funnel'
      | 'waterfall'
      | 'scatter'
      | 'circle-packing'
      | 'table-info'
      | 'table-normal'
    title: string
    dimensions: string[]
    metrics: {
      fieldId: string | null
      aggregation: 'sum' | 'avg' | 'min' | 'max' | 'count' | 'formula'
      comparison?: {
        type: 'year_mom' | 'month_mom' | 'day_mom' | 'month_yoy' | 'year_yoy'
        result: 'pre' | 'sub' | 'percent'
        dateFieldId?: string | null
      }
      calculation?: { name: string; expression: string } | null
    }[]
    dateGranularity?: 'year' | 'month' | 'day'
    sort?: 'dimension-asc' | 'dimension-desc' | 'metric-asc' | 'metric-desc'
    filters?: { fieldId: string; operator: string; value: string }[]
    drillFields?: string[]
  }[]
}
export const getAiReportAvailability = () =>
  data<{ available: boolean }>(
    request.get({ url: '/ai/report/availability', handleErrorLocally: true })
  )

export const getAiReportDatasets = () =>
  data<AiConversationResource[]>(
    request.get({ url: '/ai/report/datasets', handleErrorLocally: true })
  )

export interface AiReportDatasetMatch {
  id: string
  name: string
  score: number
  matched: string[]
}
export const recommendAiReportPage = (
  question: string,
  datasetIds: string[],
  revision?: string,
  signal?: AbortSignal
) =>
  data<{ matches: AiReportDatasetMatch[]; revision: string }>(
    request.post({
      url: '/ai/report/datasets/recommend-page',
      data: { question, datasetIds, revision },
      signal,
      handleErrorLocally: true
    })
  )

export const recommendAiReportDatasets = (question: string, signal?: AbortSignal) =>
  data<AiReportDatasetMatch[]>(
    request.post({
      url: '/ai/report/datasets/recommend',
      data: { question },
      signal,
      handleErrorLocally: true
    })
  )

export interface AiReportDraftRequest {
  sessionId: string
  executionId: string
  contextVersion: string
  draftVersion: string
  pid: string
  canvasStyleData: string
  canvasType?: 'dashboard' | 'dataV'
  confirmMappings?: boolean
  confirmUnmatched?: boolean
  appearances: {
    customAttr: unknown
    customStyle: unknown
    senior: unknown
    nativeType?: string
    nativeRender?: string
  }[]
}
export const readAiReportLabels = (proposal: AiReportDraftRequest, signal?: AbortSignal) =>
  data<Record<string, Record<string, string>>>(
    request.post({
      url: '/ai/report/field-labels',
      data: proposal,
      signal,
      handleErrorLocally: true
    })
  )

export const createAiReportDraft = (value: AiReportDraftRequest) =>
  data<string>(request.post({ url: '/ai/report/drafts', data: value, handleErrorLocally: true }))

export interface AiReportFacts {
  returnedRows: number
  numericRows: number
  missingRows: number
  minimum: string | null
  maximum: string | null
  partial: boolean
}
export interface AiReportComparisonField {
  id: string
  name: string
  deType: number
  calculated: boolean
}
export interface AiReportOperand {
  datasetId: string
  fieldId: string
  aggregation: 'sum' | 'avg' | 'min' | 'max' | 'count'
  dateField?: string
  from?: string
  until?: string
}
export interface AiReportComparisonValue {
  operand: AiReportOperand
  fieldName: string
  value: string | null
}
export interface AiReportComparison {
  current: AiReportComparisonValue
  baseline: AiReportComparisonValue
  comparison: {
    difference: string | null
    ratio: string | null
    percentChange: string | null
  } | null
}
export const getAiReportComparisonFields = (datasetId: string, signal?: AbortSignal) =>
  data<AiReportComparisonField[]>(
    request.get({
      url: '/ai/report/compare/fields/' + encodeURIComponent(datasetId),
      signal,
      handleErrorLocally: true
    })
  )
// Reuse native query cancellation (authenticated request ID + JDBC cancellation marker).
// Only these read/validation operations use this scope; report saves are never cancelled here.
const scopedReportRead = async <T>(
  purpose: string,
  signal: AbortSignal | undefined,
  run: (query: QueryRequest) => Promise<T>
): Promise<T> => {
  const scope = createQueryScope()
  const query = scope.createQuery(purpose).start()
  const abort = () => scope.dispose()
  signal?.addEventListener('abort', abort, { once: true })
  try {
    if (signal?.aborted) abort()
    return await run(query)
  } finally {
    signal?.removeEventListener('abort', abort)
    scope.dispose()
  }
}
export const compareAiReport = (
  current: AiReportOperand,
  baseline: AiReportOperand,
  comparable: boolean,
  appearance: AiReportDraftRequest['appearances'][number],
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-compare', signal, queryRequest =>
    data<AiReportComparison>(
      request.post({
        url: '/ai/report/compare',
        data: { current, baseline, comparable, appearance },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export type AiReportGroupOperation = 'sum' | 'difference' | 'product' | 'ratio' | 'percent'
export interface AiReportGroupComparison {
  current: AiReportOperand
  baseline: AiReportOperand
  currentKey: string
  baselineKey: string
  operation: AiReportGroupOperation
  rows: {
    key: string
    currentPresent: boolean
    baselinePresent: boolean
    current: string | null
    baseline: string | null
    calculated: string | null
  }[]
}
export const groupCompareAiReport = (
  current: AiReportOperand,
  baseline: AiReportOperand,
  currentKey: string,
  baselineKey: string,
  comparable: boolean,
  operation: AiReportGroupOperation,
  appearance: AiReportDraftRequest['appearances'][number],
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-group-compare', signal, queryRequest =>
    data<AiReportGroupComparison>(
      request.post({
        url: '/ai/report/compare/group',
        data: { current, baseline, currentKey, baselineKey, comparable, operation, appearance },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportCombinationOperand {
  operand: AiReportOperand
  key?: string
}
export interface AiReportCombinationResult {
  operands: AiReportCombinationOperand[]
  grouped: boolean
  formula: string
  rows: {
    key: string | null
    values: { present: boolean; value: string | null }[]
    calculated: string | null
  }[]
}
export const combineAiReport = (
  operands: AiReportCombinationOperand[],
  grouped: boolean,
  comparable: boolean,
  formula: string,
  appearance: AiReportDraftRequest['appearances'][number],
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-combination', signal, queryRequest =>
    data<AiReportCombinationResult>(
      request.post({
        url: '/ai/report/compare/combination',
        data: { operands, grouped, comparable, formula, appearance },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportDetailJoinSide {
  datasetId: string
  key: string
  fields: string[]
  filters?: { fieldId: string; operator: string; value: string }[]
}
export interface AiReportDetailJoinResult {
  leftColumns: { side: string; fieldId: string; name: string }[]
  rightColumns: { side: string; fieldId: string; name: string }[]
  leftRows: number
  rightRows: number
  mode: 'inner' | 'left'
  rows: { matched: boolean; left: (string | null)[]; right: (string | null)[] }[]
}
export const joinAiReportDetails = (
  left: AiReportDetailJoinSide,
  right: AiReportDetailJoinSide,
  mode: 'inner' | 'left',
  confirmed: boolean,
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-detail-join', signal, queryRequest =>
    data<AiReportDetailJoinResult>(
      request.post({
        url: '/ai/report/detail-join',
        data: { left, right, mode, confirmed },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportNativeJoinResult {
  leftColumns: { id: string; name: string }[]
  rightColumns: { id: string; name: string }[]
  rows: (string | null)[][]
  limited: boolean
}
export interface AiJoinPlan {
  engine: 'native' | 'bounded'
  query: {
    left: AiReportDetailJoinSide
    right: AiReportDetailJoinSide
    mode: 'inner' | 'left'
    confirmed: boolean
  }
}
export interface AiJoinEntry extends AiConversationResource {
  createdAt: number
}
const joinPlans = '/ai/report/native-join/plans'
export const previewJoinPlan = (plan: AiJoinPlan, signal: AbortSignal) =>
  scopedReportRead('ai-report-' + plan.engine + '-join', signal, queryRequest =>
    data<{
      ticket: string
      datasetCandidate: boolean
      result: AiReportNativeJoinResult | AiReportDetailJoinResult
    }>(
      request.post({
        url: joinPlans + '/preview',
        data: plan,
        queryRequest,
        handleErrorLocally: true
      })
    )
  )
export const listJoinPlans = () =>
  data<AiJoinEntry[]>(request.get({ url: joinPlans, handleErrorLocally: true }))
export const readJoinPlan = (id: string) =>
  data<AiJoinPlan>(
    request.get({ url: joinPlans + '/' + encodeURIComponent(id), handleErrorLocally: true })
  )
export const removeJoinPlan = (id: string) =>
  request.delete({ url: joinPlans + '/' + encodeURIComponent(id), handleErrorLocally: true })
export const saveJoinPlan = (ticket: string, name: string, independentDataset: boolean) =>
  data<AiConversationResource>(
    request.post({
      url: joinPlans,
      data: { ticket, name, independentDataset },
      handleErrorLocally: true
    })
  )

export const joinAiReportNative = (
  left: AiReportDetailJoinSide,
  right: AiReportDetailJoinSide,
  mode: 'inner' | 'left',
  confirmed: boolean,
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-native-join', signal, queryRequest =>
    data<AiReportNativeJoinResult>(
      request.post({
        url: '/ai/report/native-join',
        data: { left, right, mode, confirmed },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportCombinationDefinition {
  operands: AiReportCombinationOperand[]
  grouped: boolean
  comparable: boolean
  formula: string
}
export interface AiNativeCombinationRequest {
  canvasId: string
  title: string
  source: AiReportCombinationDefinition
  mapping: {
    datasetId: string
    fieldIds: string[]
    groupField?: string
    dateField?: string
    confirmed: boolean
  }
  chartType: 'indicator' | 'bar' | 'line'
  breakdown: boolean
  selector: boolean
  appearances: AiReportDraftRequest['appearances']
}
export interface AiNativeCombinationResult {
  expression: string
  preview: AiReportPreview
  patch: AiReportEditorPatch | null
}
export const prepareNativeCombination = (
  input: AiNativeCombinationRequest,
  signal: AbortSignal,
  stage = false
) =>
  scopedReportRead('ai-report-native-combination', signal, queryRequest =>
    data<AiNativeCombinationResult>(
      request.post({
        url: '/ai/report/compare/native-combination',
        params: { stage },
        data: input,
        queryRequest,
        handleErrorLocally: true
      })
    )
  )
export const stageAiReportCombination = (
  canvasId: string,
  title: string,
  definition: AiReportCombinationDefinition
) =>
  data<AiReportEditorPatch>(
    request.post({
      url: '/ai/report/combination-canvas/stage/' + encodeURIComponent(canvasId),
      data: { title, definition },
      handleErrorLocally: true
    })
  )
export const queryAiReportCombination = (
  canvasId: string,
  componentId: string,
  draft: boolean,
  signal?: AbortSignal,
  groupKey?: string
) =>
  scopedReportRead('ai-report-saved-combination', signal, queryRequest =>
    data<{ title: string; result: AiReportCombinationResult }>(
      request.post({
        url: '/ai/report/combination-canvas/query',
        data: { canvasId, componentId, draft, ...(groupKey !== undefined ? { groupKey } : {}) },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )
export const exportAiReportCombination = (
  canvasId: string,
  componentId: string,
  signal?: AbortSignal,
  groupKey?: string
) =>
  scopedReportRead('ai-report-combination-export', signal, queryRequest =>
    data<Blob>(
      request.post({
        url: '/ai/report/combination-canvas/export',
        data: {
          canvasId,
          componentId,
          draft: false,
          ...(groupKey !== undefined ? { groupKey } : {})
        },
        responseType: 'blob',
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export const drillAiReportCombination = (
  canvasId: string,
  componentId: string,
  groupKey: string,
  operandIndex: number,
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-combination-drill', signal, queryRequest =>
    data<AiReportPreview>(
      request.post({
        url: '/ai/report/combination-canvas/drill',
        data: { canvasId, componentId, groupKey, operandIndex },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportPreview {
  title: string
  type: string
  columns: { id: string; name: string; aggregation: string; metric: boolean }[]
  rows: (string | null)[][]
  limitReached: boolean
  outlierChecks?: {
    column: number
    observations: number
    lower: string
    upper: string
    rowIndices: number[]
  }[]
  facts?: AiReportFacts | null
}
export const previewAiReport = (
  proposal: AiReportDraftRequest,
  chartIndex: number,
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-preview', signal, queryRequest =>
    data<AiReportPreview>(
      request.post({
        url: '/ai/report/preview',
        data: { proposal, chartIndex },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export const validateAiReportCalculation = (
  proposal: AiReportDraftRequest,
  chartIndex: number,
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-validate-calculation', signal, queryRequest =>
    data<{ status: 'SQL_VALIDATED' }>(
      request.post({
        url: '/ai/report/validate-calculation',
        data: { proposal, chartIndex },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportEditorPatch {
  componentData: string
  canvasViewInfo: Record<string, any>
  replaceId?: string | null
}
export const prepareAiReportEditorPatch = (
  proposal: AiReportDraftRequest,
  targetId: string,
  replaceId?: string
) =>
  data<AiReportEditorPatch>(
    request.post({
      url: '/ai/report/editor-patch',
      data: { proposal, targetId, replaceId },
      handleErrorLocally: true
    })
  )

export interface AiReportMetricPatch {
  chartId: string
  datasetId: string
  type: string
  dimensions: { id: string; summary: string }[]
  originalMetrics: { id: string; summary: string }[]
  additions: any[]
}
export const prepareAiReportMetricExtension = (
  proposal: AiReportDraftRequest,
  targetId: string,
  chartId: string
) =>
  data<AiReportMetricPatch>(
    request.post({
      url: '/ai/report/editor-metrics',
      data: { proposal, targetId, replaceId: chartId },
      handleErrorLocally: true
    })
  )

export const checkAiReportEditorLayout = (targetId: string) =>
  request.post({
    url: '/ai/report/editor-layout/check',
    data: { targetId },
    handleErrorLocally: true
  })

export const checkAiReportEditorChart = (targetId: string, chartId: string) =>
  request.post({
    url: '/ai/report/editor-chart/check',
    data: { targetId, chartId },
    handleErrorLocally: true
  })

export const openAiReportAnalysis = (
  proposal: AiReportDraftRequest,
  chartIndex: number,
  signal?: AbortSignal
) =>
  scopedReportRead('ai-report-analysis-evidence', signal, queryRequest =>
    data<{ key: string; datasetId: string }>(
      request.post({
        url: '/ai/report/analysis',
        data: { query: { proposal, chartIndex }, consent: true },
        queryRequest,
        handleErrorLocally: true
      })
    )
  )

export interface AiReportHistorySummary {
  id: string
  createdAt: number
  expiresAt: number
}
export interface AiReportArchive {
  checkpoint?: AiReportPlan | null
  datasetIds?: string[] | null
  datasetId: string
  datasetName: string
  revision: string
  turns: { question: string; answer: string; metering?: AiAnswerMetering }[]
}
export const resumeAiReportHistory = (id: string, editorId: string) =>
  data<AiConversationSession>(
    request.post({
      url: '/ai/report/history/' + encodeURIComponent(id) + '/resume',
      data: { editorId },
      handleErrorLocally: true
    })
  )
export const saveAiReportHistory = (sessionId: string, includePlan = false) =>
  data<string>(
    request.post({
      url: '/ai/report/history',
      data: { sessionId, includePlan },
      handleErrorLocally: true
    })
  )
export const listAiReportHistory = () =>
  data<AiReportHistorySummary[]>(
    request.get({ url: '/ai/report/history', handleErrorLocally: true })
  )
export const readAiReportHistory = (id: string) =>
  data<AiReportArchive>(
    request.get({ url: '/ai/report/history/' + encodeURIComponent(id), handleErrorLocally: true })
  )
export const deleteAiReportHistory = (id: string) =>
  request.delete({ url: '/ai/report/history/' + encodeURIComponent(id), handleErrorLocally: true })

export interface AiAssistanceResult {
  reportPlan?: AiReportPlan | null
  evidence?: AiSqlTableEvidence[] | null
  calcField?: AiCalcFieldSuggestion
  type:
    | 'EXPLANATION'
    | 'SQL_SUGGESTION'
    | 'CALC_FIELD_SUGGESTION'
    | 'REPORT_SUGGESTION'
    | 'VERIFIED_ANALYSIS'
  text: string
  sql: string | null
  resourceId: string
  resourceName: string
  resourceVersion: string
  editorId: string
  draftVersion: string
}
export interface AiAnswerMetering {
  elapsedMillis: number
  inputTokens: number | null
  outputTokens: number | null
  usageStatus: 'COMPLETE' | 'PARTIAL' | 'MISSING'
}
export interface AiConversationEvents {
  metering?: AiAnswerMetering | null
  sessionId: string
  executionId: string
  contextVersion: string
  status: AiConversationExecution['status']
  cursor: number
  result?: AiAssistanceResult
  taskId?: string
  attemptId?: string
  attemptNumber?: number
  sourceAttemptId?: string
  retryEligible?: boolean
  recovery?: AiRecoveryProgress
  events: {
    sequence: number
    type: string
    text?: string
    error?: string
    tool?: AiConversationTool
  }[]
}
export interface AiGenerationBasis {
  kind: 'DRAFT' | 'SUGGESTION' | 'MANUAL_PREVIEW' | 'NONE'
  number?: number
  matchesDraft: boolean
}
export const startConversationExecution = (
  id: string,
  contextVersion: string,
  text: string,
  submissionKey?: string,
  generationBasis?: AiGenerationBasis,
  reportImage?: string,
  knowledgeEnabled?: boolean,
  knowledgeSkillId?: string
) =>
  data<AiConversationExecution>(
    request.post({
      url: `/ai/conversations/${id}/executions`,
      data: {
        contextVersion,
        text,
        submissionKey,
        generationBasis,
        reportImage,
        knowledgeEnabled,
        knowledgeSkillId
      },
      handleErrorLocally: true
    })
  )
export const invokeSqlAssistance = (value: {
  scene: 'sql'
  resourceId: string
  editorId: string
  sql: string
  text: string
  submissionKey?: string
}) =>
  data<AiConversationExecution>(
    request.post({
      url: '/ai/conversations/capabilities/sql.assist',
      data: value,
      handleErrorLocally: true
    })
  )
export const getConversationEvents = (
  id: string,
  execution: string,
  after: number,
  signal: AbortSignal
) =>
  data<AiConversationEvents>(
    request.get({
      url: `/ai/conversations/${id}/executions/${execution}/events`,
      params: { after },
      signal,
      handleErrorLocally: true
    })
  )
export const getConversationToolDetail = (
  id: string,
  execution: string,
  sequence: number,
  signal: AbortSignal
) =>
  data<AiConversationTool>(
    request.get({
      url: `/ai/conversations/${id}/executions/${execution}/tools/${sequence}`,
      signal,
      handleErrorLocally: true
    })
  )
export const bindConversationSubscription = (
  session: AiConversationSession,
  execution: string,
  subscription: string,
  after: number,
  signal: AbortSignal
) =>
  request.post({
    url: `/ai/conversations/${session.sessionId}/executions/${execution}/subscriptions`,
    data: { subscription, editorId: session.editorId, after },
    signal,
    handleErrorLocally: true
  })

export const stopConversationExecution = (id: string, execution: string) =>
  data<AiConversationEvents>(
    request.post({
      url: `/ai/conversations/${id}/executions/${execution}/stop`,
      handleErrorLocally: true
    })
  )
export const checkSqlApplication = (
  id: string,
  execution: string,
  contextVersion: string,
  draftVersion: string,
  targetResourceId?: string
) =>
  data<AiAssistanceResult>(
    request.post({
      url: `/ai/conversations/${id}/executions/${execution}/check-application`,
      data: { contextVersion, draftVersion, targetResourceId },
      handleErrorLocally: true
    })
  )

export const retryConversationExecution = (
  id: string,
  execution: string,
  expectedAttemptId: string,
  retryKey: string
) =>
  data<AiConversationExecution>(
    request.post({
      url: `/ai/conversations/${id}/executions/${execution}/retry`,
      data: { expectedAttemptId, retryKey },
      handleErrorLocally: true
    })
  )
