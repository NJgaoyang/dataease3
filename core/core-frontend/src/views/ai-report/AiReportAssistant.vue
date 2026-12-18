<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElMessageBox } from 'element-plus-secondary'
import {
  createAiReportDraft,
  createAiHandoff,
  type AiHandoffTicket,
  openAiReportAnalysis,
  saveAiReportHistory,
  listAiReportHistory,
  readAiReportHistory,
  resumeAiReportHistory,
  deleteAiReportHistory,
  type AiReportHistorySummary,
  type AiReportArchive,
  prepareAiReportEditorPatch,
  prepareAiReportMetricExtension,
  type AiReportMetricPatch,
  checkAiReportEditorChart,
  checkAiReportEditorLayout,
  type AiReportDraftRequest,
  type AiReportEditorPatch,
  type AiAnswerMetering,
  closeConversation,
  getAiReportDatasets,
  readAiReportLabels,
  type AiReportPlan,
  recommendAiReportPage,
  type AiReportDatasetMatch,
  openConversation,
  startConversationExecution,
  retryConversationExecution,
  type AiConversationExecution,
  type AiConversationTool,
  stopConversationExecution,
  type AiAssistanceResult,
  type AiConversationResource,
  type AiConversationSession
} from '@/api/aiConversation'
import { followConversation } from '@/api/aiConversationDelivery'
import {
  lookupReportExecution,
  restoreReportPreview,
  saveReportCheckpoint
} from '@/api/aiReportRecovery'
import { useI18n } from 'vue-i18n'
import { captureAuthScope } from '@/utils/authSessionScope'
import { retainPolicyRuntime, policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import { interactiveStoreWithOut } from '@/store/modules/interactive'
import { queryTreeApi } from '@/api/visualization/dataVisualization'
import { reportAppearance, requireNativeReportPlan } from './reportDraft'
import AiReportPreviewVisual from './AiReportPreviewVisual.vue'
import AiReportLayoutPreview from './AiReportLayoutPreview.vue'
import AiKnowledgePanel from './AiKnowledgePanel.vue'
import type { AiKnowledgeProposal } from '@/api/aiKnowledge'
import AiReportImagePicker from './AiReportImagePicker.vue'
import AiReportPreviewProgress from './AiReportPreviewProgress.vue'
import { rankAuthorizedDatasets } from './reportDiscovery'
import { useReportPreviewWorkflow } from './useReportPreviewWorkflow'
import AiReportComparison from './AiReportComparison.vue'
import AiReportDetailJoin from './AiReportDetailJoin.vue'
import { aiEditorHref } from './workbenchHandoff'
import { storeHandoff, readHandoff, consumeHandoff } from './handoffContext'
import { pendingReport } from './reportCheckpoint'
import {
  replayReportOperation,
  uncertainReportResponse,
  waitForReportNetwork,
  type ReportCheckpoint
} from './reportRecovery'

const { t: recoveryMessage } = useI18n({
  useScope: 'local',
  fallbackLocale: 'zh-CN',
  messages: {
    'zh-CN': {
      cancelled: '已取消预览，迟到的查询结果不会显示。',
      unverified: '查询失败或权限发生变化，已清空预览。请检查数据集和字段后重新查询。',
      joined: '联合数据集已创建。请刷新后核对数据集访问权限。',
      archive: '仅本轮保存对话和方案到历史（含公式、筛选值，保留30天），供服务重启后恢复预览',
      failed: '未确认历史保存成功，服务重启后可能无法接续预览。',
      readOnly: '已从历史恢复只读预览。如需保存，请发送需求重新校验。',
      resumed: '已接回原任务，预览数据将按当前权限重新查询。',
      stopped: '原任务已失效、服务已重启或权限已变化，未重新提交。',
      offline: '无法连接原任务。恢复网络后重新打开报表助手即可再次核对。'
    },
    tw: {
      cancelled: '已取消預覽，遲到的查詢結果不會顯示。',
      unverified: '查詢失敗或權限發生變化，已清空預覽。請檢查資料集和欄位後重新查詢。',
      joined: '聯合資料集已建立。請重新整理並核對資料集存取權限。',
      archive: '僅本輪儲存對話和方案至歷史（含公式、篩選值，保留30天），供服務重啟後恢復預覽',
      failed: '未確認歷史儲存成功，服務重啟後可能無法接續預覽。',
      readOnly: '已從歷史恢復唯讀預覽。如需儲存，請傳送需求重新校驗。',
      resumed: '已接回原任務，預覽資料將按目前權限重新查詢。',
      stopped: '原任務已失效、服務已重啟或權限已變更，未重新提交。',
      offline: '無法連接原任務。網路恢復後重新開啟報表助手即可再次核對。'
    },
    en: {
      cancelled: 'Preview cancelled. Late results will be discarded.',
      unverified: 'Preview cleared. Check dataset access and fields before trying again.',
      joined: 'The joined dataset was created. Refresh and check dataset access.',
      archive:
        'Save this conversation and plan, including formulas and filters, to 30-day history for preview recovery',
      failed: 'History save unconfirmed. Preview recovery may be unavailable after server restart.',
      readOnly: 'Restored a read-only preview. Send a new request to validate before saving.',
      resumed: 'Reconnected to your task. Preview data will be queried with current permissions.',
      stopped: 'Task expired, server restarted or permissions changed. Nothing was resubmitted.',
      offline: 'Unable to reconnect. Reopen the assistant when online to check the original task.'
    }
  }
})

const props = defineProps<{
  modelValue: boolean
  targetId?: string
  targetCharts?: {
    id: string
    title: string
    type: string
    datasetId: string
    mode?: 'replace' | 'extend'
  }[]
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'append', patch: AiReportEditorPatch): void
  (e: 'extend-metrics', patch: AiReportMetricPatch): void
  (e: 'remove', chartId: string): void
  (e: 'relayout', columns: number, nested?: boolean): void
}>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const dataset = ref('')
const additionalDatasets = ref<string[]>([])
const layoutColumns = ref(2)
const nestedLayout = ref(false)
const multi = computed(() => additionalDatasets.value.length > 0)
const canvasType = ref<'dashboard' | 'dataV'>('dashboard')
const savedType = ref<'dashboard' | 'dataV'>('dashboard')
const recommendations = ref<AiReportDatasetMatch[]>([])
const datasetHint = ref('')
const recommending = ref(false)
let recommendReader: AbortController | undefined
let folderSequence = 0
const replaceId = ref('')
const replaceTarget = computed(() =>
  props.targetCharts?.find(chart => chart.id === replaceId.value)
)
const datasets = ref<AiConversationResource[]>([])
const folders = ref<{ id: string; name: string }[]>([])
const destination = ref('0')
const input = ref('')
const knowledgeEnabled = ref(false)
const knowledgeSkillId = ref('')
const knowledgeWorking = ref(false)
const knowledgeEpoch = ref(0)
const knowledgeChanged = ref(false)
const memorySession = ref(false)
const skillTrace = ref<{ callId: string; name: string; status: AiConversationTool['status'] }[]>([])
const markKnowledgeChanged = () => {
  knowledgeChanged.value = true
}
const setKnowledgeEnabled = (value: boolean) => {
  if (knowledgeEnabled.value !== value) {
    knowledgeEnabled.value = value
    markKnowledgeChanged()
  }
}
const setKnowledgeSkill = (value: string) => {
  if (knowledgeSkillId.value !== value) {
    knowledgeSkillId.value = value
    markKnowledgeChanged()
  }
}
const imageData = ref('')
const referencePreview = ref('')
const imageLoading = ref(false)
const imageSequence = ref(0)
const clearImage = () => {
  imageSequence.value++
  imageLoading.value = false
  imageData.value = ''
  referencePreview.value = ''
}
const busy = ref(false)
const saving = ref(false)
const askMode = ref(false)
const comparing = ref(false)
const joining = ref(false)
const analyzing = ref(false)
const analysisText = ref('')
const analysisIndex = ref(-1)
const historyVisible = ref(false)
const historyLoading = ref(false)
const historyRecords = ref<AiReportHistorySummary[]>([])
const archive = ref<AiReportArchive>()
const archiveId = ref('')
let analysisReader: AbortController | undefined
let analysisSession: AiConversationSession | undefined
const error = ref('')
const recovering = ref(false)
const archiveForRecovery = ref(false)
const previewOnly = ref(false)
const messages = ref<{ role: 'user' | 'assistant'; text: string; metering?: AiAnswerMetering }[]>(
  []
)
type ReportRun = {
  opening: Parameters<typeof openConversation>[0]
  question: string
  image?: string
  imageTask?: boolean
  knowledgeEnabled?: boolean
  knowledgeSkillId?: string
  submitKey: string
  answerIndex: number
  cursor: number
  ask: boolean
  owner: () => boolean
  session?: AiConversationSession
  run?: AiConversationExecution
  retry?: { executionId: string; attemptId: string; key: string }
  restored?: ReportCheckpoint
  autoReads?: number
  archiveConsent?: boolean
}
const pendingRun = shallowRef<ReportRun>()
const retryableRun = shallowRef<ReportRun>()
const suggestion = ref<AiAssistanceResult>()
const saved = ref('')
const messageList = ref<HTMLElement>()
watch(
  () => [messages.value.length, messages.value.at(-1)?.text, busy.value, saved.value],
  async () => {
    const list = messageList.value
    if (
      !list ||
      historyVisible.value ||
      list.scrollHeight - list.scrollTop - list.clientHeight > 100
    )
      return
    await nextTick()
    if (messageList.value === list && visible.value && !historyVisible.value) {
      list.scrollTop = list.scrollHeight
    }
  }
)
const carried = ref<AiHandoffTicket>()
const carriedSession = ref(false)
let session: AiConversationSession | undefined
let execution = ''
let reader: AbortController | undefined
let generation = 0
let releasePolicy: (() => void) | undefined
let authCurrent = captureAuthScope()
const current = (epoch: number) => epoch === generation && authCurrent() && visible.value
const editorId = () =>
  Array.from(crypto.getRandomValues(new Uint8Array(16)), v => v.toString(16).padStart(2, '0')).join(
    ''
  )
let editor = editorId()
let checkpoint: ReportCheckpoint | undefined
const forgetCheckpoint = () => {
  if (checkpoint) pendingReport.clear(checkpoint.submissionKey)
  checkpoint = undefined
}
const checkpointPreview = (queue: number[]) => {
  if (!checkpoint) return
  if (!queue.length) pendingReport.clear(checkpoint.submissionKey)
  else if (authCurrent() && !policyRuntimeBlocked()) pendingReport.write({ ...checkpoint, queue })
}
const readDelay = (signal: AbortSignal) => (delay: number) =>
  waitForReportNetwork(signal, navigator.onLine === false ? 30000 : delay)
const memoryProposal = computed<AiKnowledgeProposal | undefined>(() =>
  !previewOnly.value && suggestion.value?.reportPlan && session && execution
    ? {
        sessionId: session.sessionId,
        executionId: execution,
        contextVersion: session.contextVersion,
        draftVersion: session.draftVersion
      }
    : undefined
)
const fieldNames = shallowRef<Record<string, Record<string, string>>>({})
const fieldName = (datasetId: string | null | undefined, id: string) =>
  fieldNames.value[datasetId ?? dataset.value]?.[id] || id
const expressionLabel = (datasetId: string | null | undefined, expression: string) =>
  expression.replace(/\[(\d+)\]/g, (_, id) => '[' + fieldName(datasetId, id) + ']')
const chartNames: Record<AiReportPlan['charts'][number]['type'], string> = {
  indicator: '指标卡',
  bar: '柱状图',
  'bar-horizontal': '条形图',
  'bar-stack': '堆叠柱状图',
  'bar-stack-horizontal': '堆叠条形图',
  line: '折线图',
  area: '面积图',
  'area-stack': '堆叠面积图',
  pie: '饼图',
  'pie-rose': '玫瑰图',
  'pie-donut-rose': '环形玫瑰图',
  funnel: '漏斗图',
  waterfall: '瀑布图',
  scatter: '散点图',
  'circle-packing': '圆形填充图',
  'table-info': '明细表',
  'table-normal': '汇总表'
}
const {
  previewing,
  previews,
  steps: previewSteps,
  previewChart,
  previewAll,
  resumePreviews,
  retryFailed,
  stopPreview,
  clearPreview
} = useReportPreviewWorkflow({
  plan: () => suggestion.value?.reportPlan ?? undefined,
  request: () => draftRequest(),
  active: () => authCurrent() && visible.value && !policyRuntimeBlocked(),
  disabled: () => busy.value || saving.value || analyzing.value || historyLoading.value,
  checkpoint: checkpointPreview,
  reconnect: async (failure, signal) => {
    if (
      (failure as { messageKey?: string })?.messageKey === 'i18n_ai_execution_route_unavailable' &&
      checkpoint?.archived &&
      !previewOnly.value &&
      !signal.aborted &&
      authCurrent() &&
      visible.value &&
      !policyRuntimeBlocked()
    ) {
      const item = pendingReport.claim()
      if (item?.submissionKey === checkpoint.submissionKey) {
        void load(item)
        return false
      }
    }
    if (!uncertainReportResponse(failure)) return false
    await readDelay(signal)(1500)
    return !signal.aborted && authCurrent() && visible.value && !policyRuntimeBlocked()
  },
  prepare: () => {
    releasePolicy ??= retainPolicyRuntime(reset)
    analysisText.value = ''
    analysisIndex.value = -1
    error.value = ''
  },
  onError: key => {
    error.value = recoveryMessage(key)
  }
})
const reset = () => {
  forgetCheckpoint()
  archiveForRecovery.value = false
  previewOnly.value = false
  clearImage()
  knowledgeEnabled.value = false
  knowledgeSkillId.value = ''
  knowledgeWorking.value = false
  knowledgeChanged.value = false
  memorySession.value = false
  knowledgeEpoch.value++
  skillTrace.value = []
  carried.value = undefined
  carriedSession.value = false
  if (!visible.value) {
    releasePolicy?.()
    releasePolicy = undefined
  }
  generation++
  comparing.value = false
  joining.value = false
  recommendReader?.abort()
  recommendReader = undefined
  recommending.value = false
  recommendations.value = []
  datasetHint.value = ''
  reader?.abort()
  reader = undefined
  pendingRun.value = undefined
  retryableRun.value = undefined
  clearPreview()
  fieldNames.value = {}
  analysisReader?.abort()
  analysisReader = undefined
  if (analysisSession) void closeConversation(analysisSession.sessionId).catch(() => undefined)
  analysisSession = undefined
  analyzing.value = false
  analysisText.value = ''
  analysisIndex.value = -1
  historyVisible.value = false
  historyRecords.value = []
  archive.value = undefined
  historyLoading.value = false
  const previous = session
  session = undefined
  execution = ''
  if (previous) void closeConversation(previous.sessionId).catch(() => undefined)
  editor = editorId()
  busy.value = false
  saving.value = false
  recovering.value = false
  suggestion.value = undefined
  saved.value = ''
  messages.value = []
  error.value = ''
}
// Changing a data source clears the old execution, but preserves a newly selected
// screenshot within the same visible, authorized dialog.
const resetForDataset = () => {
  const valid = authCurrent() && visible.value && !policyRuntimeBlocked()
  const image = valid ? imageData.value : ''
  const memory = valid && knowledgeEnabled.value
  reset()
  imageData.value = image
  knowledgeEnabled.value = memory
}
const loadFolders = async () => {
  const sequence = ++folderSequence
  const type = canvasType.value
  folders.value = []
  destination.value = '0'
  try {
    const tree = await queryTreeApi({ busiFlag: type, leaf: false, weight: 7 })
    if (
      sequence !== folderSequence ||
      type !== canvasType.value ||
      !visible.value ||
      !authCurrent()
    )
      return
    const walk = (nodes: any[], prefix = '') => {
      for (const node of nodes ?? []) {
        if (node.leaf) continue
        const name = prefix ? prefix + ' / ' + node.name : node.name
        if (!node.orgRoot && String(node.id) !== '0' && Number(node.weight) >= 7)
          folders.value.push({ id: String(node.id), name })
        walk(node.children, name)
      }
    }
    if (Array.isArray(tree)) walk(tree)
  } catch {
    // The server still enforces the destination permission, including root.
  }
}
const chooseRecommendedDataset = (id: string) => {
  dataset.value = id
  recommendations.value = []
}
const closeHistory = () => {
  historyVisible.value = false
  archive.value = undefined
}
const prepareHandoff = async () => {
  const owned = session
  const id = execution
  const epoch = generation
  if (
    !owned ||
    !id ||
    !suggestion.value?.reportPlan ||
    memorySession.value ||
    busy.value ||
    saving.value ||
    previewing.value ||
    analyzing.value
  )
    return
  try {
    await ElMessageBox.confirm(
      '将上一轮需求和已校验方案作为参考携带到 SQL 或计算字段助手？不会携带数据查询结果或旧工具权限。五分钟内可选择使用。',
      '确认跨场景上下文',
      { type: 'warning' }
    )
    if (!current(epoch) || session !== owned || execution !== id) return
    const ticket = await createAiHandoff(owned.sessionId, id)
    if (!current(epoch)) return
    storeHandoff(ticket)
    error.value = ''
    datasetHint.value = '上下文已准备。打开 SQL 或计算字段助手，点击读取跨场景上下文后提问。'
  } catch (error) {
    if (current(epoch) && error !== 'cancel' && error !== 'close') errorMessageForHandoff()
  }
}
const errorMessageForHandoff = () => {
  error.value = '跨场景上下文不可用，请确认原方案和权限仍有效。'
}
const chooseHandoff = () => {
  if (session || busy.value || saving.value || pendingRun.value) return
  carried.value = readHandoff('report-create')
  if (!carried.value) errorMessageForHandoff()
  else error.value = ''
}
const selectJoinedDataset = async (created: AiConversationResource) => {
  const epoch = generation
  if (!current(epoch) || policyRuntimeBlocked()) return
  try {
    const list = await getAiReportDatasets()
    if (!current(epoch) || policyRuntimeBlocked()) return
    if (!list.some(item => item.id === created.id)) throw new Error('scope changed')
    datasets.value = list
    joining.value = false
    dataset.value = created.id
    datasetHint.value = created.name
  } catch {
    if (current(epoch)) {
      joining.value = false
      error.value = recoveryMessage('joined')
    }
  }
}
const load = async (restart?: ReportCheckpoint): Promise<void> => {
  additionalDatasets.value = []
  replaceId.value = ''
  canvasType.value = 'dashboard'
  dataset.value = ''
  reset()
  authCurrent = captureAuthScope()
  datasets.value = []
  const interrupted = !props.targetId && (restart ?? pendingReport.claim())
  if (interrupted) {
    if (restart) pendingReport.write(interrupted)
    checkpoint = interrupted
    busy.value = true
    recovering.value = true
  }
  const epoch = generation
  try {
    const [list] = await Promise.all([getAiReportDatasets(), loadFolders()])
    if (!current(epoch)) return
    datasets.value = list
    if (!list.length) error.value = '当前组织没有可用于 AI 制作报表的数据集。'
    if (interrupted) await recoverAcceptedReport(interrupted, epoch)
  } catch (failure) {
    if (!current(epoch)) return
    if (!interrupted) {
      error.value = 'AI 服务不可用或当前账号没有访问权限。请检查模型配置。'
      return
    }
    busy.value = false
    recovering.value = false
    if (uncertainReportResponse(failure)) {
      checkpoint = undefined
      error.value = recoveryMessage('offline')
    } else {
      forgetCheckpoint()
      error.value = recoveryMessage('stopped')
    }
  }
}

// The server identifies the exact attempt from the authenticated operation binding.
// Never recreate the prompt or accept a session or dataset from browser storage.
const recoverAcceptedReport = async (item: ReportCheckpoint, epoch: number) => {
  reader = new AbortController()
  const signal = reader.signal
  const active = () => current(epoch) && !signal.aborted && !policyRuntimeBlocked()
  const recovered = await replayReportOperation(
    () => lookupReportExecution(item.submissionKey, item.retryKey, signal),
    active,
    readDelay(signal)
  ).catch(async failure => {
    const unavailable =
      failure?.response?.status === 403 ||
      (String(failure?.code) === '70001' && failure?.messageKey === 'i18n_ai_forbidden')
    if (!active() || !item.archived || !unavailable) throw failure
    await recoverArchivedPreview(item, signal, active)
    return undefined
  })
  if (!recovered) return
  if (!active()) throw new Error('scope changed')
  const { run, datasetIds } = recovered
  const context = run.context
  if (
    !context ||
    context.scene !== 'report-create' ||
    context.sessionId !== run.sessionId ||
    context.contextVersion !== run.contextVersion ||
    !run.executionId ||
    !datasetIds.includes(context.resourceId) ||
    datasetIds.length > 4 ||
    new Set(datasetIds).size !== datasetIds.length ||
    datasetIds.some(id => !datasets.value.some(d => d.id === id))
  )
    throw new Error('invalid report recovery')
  // These synchronous watchers retire any previous dataset and preview readers.
  checkpoint = undefined
  canvasType.value = item.canvasType
  dataset.value = context.resourceId
  additionalDatasets.value = datasetIds.filter(id => id !== context.resourceId)
  askMode.value = item.ask && datasetIds.length === 1
  session = context
  editor = context.editorId
  checkpoint = item
  memorySession.value = recovered.memory
  // Recovery never opts the next turn in to sending personal knowledge.
  knowledgeChanged.value = recovered.memory
  for (const turn of recovered.previous) {
    messages.value.push(
      { role: 'user', text: turn.question },
      { role: 'assistant', text: turn.answer, metering: turn.metering }
    )
  }
  messages.value.push({ role: 'user', text: recovered.question }, { role: 'assistant', text: '' })
  datasetHint.value = recoveryMessage('resumed')
  pendingRun.value = {
    opening: { scene: 'report-create', resourceId: dataset.value, editorId: editor, sql: '' },
    question: recovered.question,
    imageTask: recovered.image,
    submitKey: item.submissionKey,
    answerIndex: messages.value.length - 1,
    cursor: 0,
    ask: askMode.value,
    owner: authCurrent,
    session,
    run,
    restored: item
  }
  await resumeRun()
}

const recoverArchivedPreview = async (
  item: ReportCheckpoint,
  signal: AbortSignal,
  active: () => boolean
) => {
  const restored = await restoreReportPreview(item.submissionKey, item.retryKey, signal)
  const { session: opened, proposal, datasetIds, previewId } = restored
  if (
    !active() ||
    !proposal?.reportPlan ||
    proposal.resourceId !== opened.resourceId ||
    proposal.resourceVersion !== opened.resourceVersion ||
    !previewId.startsWith('preview-') ||
    !datasetIds.includes(opened.resourceId) ||
    datasetIds.some(id => !datasets.value.some(d => d.id === id))
  ) {
    if (authCurrent()) void closeConversation(opened.sessionId).catch(() => undefined)
    throw new Error('scope changed')
  }
  try {
    requireNativeReportPlan(proposal.reportPlan)
  } catch (failure) {
    void closeConversation(opened.sessionId).catch(() => undefined)
    throw failure
  }
  checkpoint = undefined
  canvasType.value = item.canvasType
  dataset.value = opened.resourceId
  additionalDatasets.value = datasetIds.filter(id => id !== opened.resourceId)
  askMode.value = item.ask && !multi.value
  session = opened
  editor = opened.editorId
  checkpoint = item
  execution = previewId
  previewOnly.value = true
  suggestion.value = proposal
  busy.value = true
  releasePolicy ??= retainPolicyRuntime(reset)
  const epoch = generation
  reader = new AbortController()
  const lookup = reader.signal
  try {
    const labels = await readAiReportLabels(draftRequest(), lookup)
    if (!current(epoch) || lookup.aborted) return
    if (policyRuntimeBlocked()) throw new Error('policy changed')
    fieldNames.value = labels
    messages.value = [{ role: 'assistant', text: recoveryMessage('readOnly') }]
    busy.value = false
    if (item.queue) await resumePreviews(item.queue)
    else if (askMode.value) await previewChart(0)
    else await previewAll()
  } catch {
    if (!current(epoch) || lookup.aborted) return
    reset()
    error.value = recoveryMessage('stopped')
  }
}
watch(
  canvasType,
  () => {
    reset()
    if (visible.value) void loadFolders()
  },
  { flush: 'sync' }
)
const recommend = async () => {
  if (
    pendingRun.value ||
    recommending.value ||
    busy.value ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value ||
    replaceId.value
  )
    return
  const question = input.value.trim()
  if (!question || question.length > 3500) return
  const epoch = generation
  recommending.value = true
  datasetHint.value = ''
  recommendations.value = []
  error.value = ''
  recommendReader = new AbortController()
  const signal = recommendReader.signal
  try {
    const matches = await rankAuthorizedDatasets(
      datasets.value.map(item => item.id),
      (ids, revision) => recommendAiReportPage(question, ids, revision, signal),
      () =>
        current(epoch) &&
        !signal.aborted &&
        input.value.trim() === question &&
        !policyRuntimeBlocked()
    )
    if (!current(epoch) || signal.aborted || input.value.trim() !== question) return
    recommendations.value = matches.filter(match =>
      datasets.value.some(item => item.id === match.id)
    )
    if (!recommendations.value.length) {
      error.value = '未找到明确匹配的数据集，请手动选择。'
      return
    }
    // Only high-confidence, unambiguous metadata matches may preselect a resource.
    const named = recommendations.value.filter(match => match.matched.includes(match.name))
    const first = recommendations.value[0]
    const second = recommendations.value[1]
    const strong =
      named.length === 0 &&
      first.matched.length >= 2 &&
      first.score >= 20 &&
      first.score - (second?.score ?? 0) >= 15
    if ((named.length === 1 && first.id === named[0].id) || strong) {
      dataset.value = first.id
      datasetHint.value = '已自动匹配：' + first.name + '。可手动调整。'
    }
  } catch {
    if (current(epoch) && !signal.aborted) error.value = '无法推荐数据集，请手动选择。'
  } finally {
    if (current(epoch)) recommending.value = false
  }
}
watch(
  visible,
  value => {
    if (value) void load()
    else reset()
  },
  { immediate: true }
)
watch(input, () => {
  recommendations.value = []
  datasetHint.value = ''
})
watch(
  dataset,
  () => {
    const image = imageData.value
    additionalDatasets.value = []
    if (authCurrent() && visible.value && !policyRuntimeBlocked()) imageData.value = image
    resetForDataset()
  },
  { flush: 'sync' }
)
watch(additionalDatasets, resetForDataset, { flush: 'sync' })
watch(askMode, () => clearImage(), { flush: 'sync' })
watch(
  replaceId,
  () => {
    reset()
    const target = replaceTarget.value
    if (target && datasets.value.some(item => item.id === target.datasetId))
      dataset.value = target.datasetId
    else if (target) dataset.value = ''
  },
  { flush: 'sync' }
)
watch(
  () => interactiveStoreWithOut().generation,
  () => {
    if (visible.value) visible.value = false
  }
)
onBeforeUnmount(() => {
  releasePolicy?.()
  reset()
})

const send = async () => {
  if (
    busy.value ||
    pendingRun.value ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value ||
    recommending.value ||
    imageLoading.value ||
    knowledgeWorking.value ||
    (!input.value.trim() && !imageData.value)
  )
    return
  if (
    multi.value &&
    (props.targetId ||
      additionalDatasets.value.length > 3 ||
      new Set(additionalDatasets.value).size !== additionalDatasets.value.length ||
      additionalDatasets.value.some(
        id => id === dataset.value || !datasets.value.some(item => item.id === id)
      ))
  ) {
    error.value = '请选择最多三个其他授权数据集。'
    return
  }
  if (!dataset.value) {
    if (datasets.value.length === 1) dataset.value = datasets.value[0].id
    else if (input.value.trim()) await recommend()
    if (!dataset.value) {
      error.value = '请选择要使用的授权数据集，或输入明确的业务主题。'
      return
    }
  }
  if (
    !authCurrent() ||
    policyRuntimeBlocked() ||
    !visible.value ||
    busy.value ||
    knowledgeWorking.value
  )
    return
  if (session && knowledgeChanged.value) {
    const image = imageData.value
    const memory = knowledgeEnabled.value
    const skill = knowledgeSkillId.value
    reset()
    imageData.value = image
    knowledgeEnabled.value = memory
    knowledgeSkillId.value = skill
  }
  knowledgeChanged.value = false
  skillTrace.value = []
  const image = !props.targetId && !askMode.value && !carried.value ? imageData.value : ''
  const question =
    input.value.trim() ||
    (!image
      ? ''
      : '根据参考图片生成可编辑的原生仪表板，尽量还原布局、图表类型和配色，并使用真实授权字段。')
  if (!question) return
  if (question.length > 3500) {
    error.value = '请将问题限制在3500字以内。'
    return
  }
  const replacement = replaceTarget.value
  if (replaceId.value && (!replacement || replacement.datasetId !== dataset.value)) {
    error.value = '请选择该图表所属的已授权数据集。'
    return
  }
  error.value = ''
  suggestion.value = undefined
  clearPreview()
  fieldNames.value = {}
  analysisText.value = ''
  analysisIndex.value = -1
  saved.value = ''
  busy.value = true
  input.value = ''
  if (image) referencePreview.value = image
  imageData.value = ''
  messages.value.push({ role: 'user', text: question }, { role: 'assistant', text: '' })
  const task: ReportRun = {
    opening: {
      scene: 'report-create',
      resourceId: dataset.value,
      editorId: editor,
      sql: replacement
        ? 'chart:' + replacement.id
        : multi.value
        ? 'datasets:' + additionalDatasets.value.join(',')
        : '',
      openKey: editorId(),
      ...(!session && carried.value ? { handoffKey: carried.value.key } : {})
    },
    question: replacement
      ? (replacement.mode === 'extend'
          ? '只追加指标：保持原图表类型、维度、原指标及聚合顺序不变，在原指标之后增加新指标，最多4个。不生成筛选、钻取、期间比较或联动。需求：'
          : '修改用户选中的现有图表，只生成同数据集的一个替换图表，不生成交互筛选组件。需求：') +
        question
      : multi.value
      ? '生成多数据集联合报表，每张图表指定数据集 ID，各自独立取数。仅按明确需求生成类型一致的筛选或联动字段映射。需求：' +
        question
      : askMode.value
      ? '请为以下问数需求生成最少的查询图表方案，不要编造数值：' + question
      : props.targetId
      ? '向现有仪表板追加图表，不生成新图表联动配置。需求：' + question
      : canvasType.value === 'dataV'
      ? '生成1920×1080数据大屏方案，最多24张图表，可生成顶部筛选组件：' + question
      : question,
    image: image || undefined,
    imageTask: !!image,
    knowledgeEnabled: knowledgeEnabled.value || undefined,
    knowledgeSkillId: knowledgeSkillId.value || undefined,
    archiveConsent:
      archiveForRecovery.value &&
      !props.targetId &&
      !carried.value &&
      !carriedSession.value &&
      !knowledgeEnabled.value &&
      !knowledgeSkillId.value &&
      !memorySession.value,
    submitKey:
      (!props.targetId && !carried.value && !carriedSession.value ? 'report-' : '') + editorId(),
    answerIndex: messages.value.length - 1,
    cursor: 0,
    ask: askMode.value && !multi.value,
    owner: authCurrent,
    session
  }
  retryableRun.value = undefined
  forgetCheckpoint()
  archiveForRecovery.value = false
  previewOnly.value = false
  pendingRun.value = task
  await resumeRun()
}

const resumeRun = async (): Promise<void> => {
  const task = pendingRun.value
  if (
    !task ||
    !task.owner() ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value
  )
    return
  const epoch = generation
  const answer = messages.value[task.answerIndex]
  if (!answer || answer.role !== 'assistant') return
  let readFirst = !!task.run
  reader?.abort()
  reader = new AbortController()
  const signal = reader.signal
  const active = () =>
    current(epoch) && !signal.aborted && pendingRun.value === task && task.owner()
  busy.value = true
  error.value = ''
  let completedStatus = false
  try {
    if (!task.session) {
      const opened = await replayReportOperation(() => openConversation(task.opening), active)
      if (!active()) {
        if (task.owner()) void closeConversation(opened.sessionId).catch(() => undefined)
        return
      }
      if (task.opening.handoffKey) {
        consumeHandoff(task.opening.handoffKey)
        carried.value = undefined
        carriedSession.value = true
      }
      task.session = opened
      session = opened
    }
    const owned = task.session
    if (!task.run) {
      if (task.submitKey.startsWith('report-')) {
        checkpoint = {
          submissionKey: task.submitKey,
          retryKey: task.retry?.key,
          canvasType: canvasType.value,
          ask: task.ask,
          expiresAt: Math.min(owned.expiresAt, Date.now() + 1800000),
          restores: 0
        }
        pendingReport.write(checkpoint)
      }
      const run = await replayReportOperation(
        () =>
          task.retry
            ? retryConversationExecution(
                owned.sessionId,
                task.retry.executionId,
                task.retry.attemptId,
                task.retry.key
              )
            : startConversationExecution(
                owned.sessionId,
                owned.contextVersion,
                task.question,
                task.submitKey,
                undefined,
                task.image,
                task.knowledgeEnabled,
                task.knowledgeSkillId
              ),
        active
      ).catch(async failure => {
        if (!active() || !checkpoint || !uncertainReportResponse(failure)) throw failure
        // The submission may have reached the server without an acknowledgement.
        // Look up that exact key, never create another execution during reconnection.
        recovering.value = true
        const recovered = await replayReportOperation(
          () => lookupReportExecution(task.submitKey, task.retry?.key, signal),
          active,
          readDelay(signal)
        )
        if (
          recovered.run.sessionId !== owned.sessionId ||
          recovered.run.contextVersion !== owned.contextVersion ||
          !recovered.run.executionId
        )
          throw new Error('scope changed')
        readFirst = true
        return recovered.run
      })
      if (!active()) {
        if (task.owner())
          void stopConversationExecution(owned.sessionId, run.executionId).catch(() => undefined)
        return
      }
      task.run = run
      if (task.knowledgeEnabled || task.knowledgeSkillId) memorySession.value = true
      task.image = undefined
    }
    const run = task.run
    execution = run.executionId
    const completed = await followConversation({
      session: owned,
      executionId: run.executionId,
      cursor: () => task.cursor,
      signal,
      modelDeadline: run.deadline,
      readFirst,
      recovering: value => {
        if (active()) recovering.value = value
      },
      terminalReadError: error =>
        !uncertainReportResponse(error) &&
        [401, 403, 404, 409].includes((error as any)?.response?.status),
      update: page => {
        if (!active()) return
        if (
          page.sessionId !== owned.sessionId ||
          page.executionId !== run.executionId ||
          page.contextVersion !== owned.contextVersion
        )
          throw new Error('scope changed')
        if (page.cursor < task.cursor) return
        for (const event of page.events) {
          if (event.sequence <= task.cursor) continue
          if (event.sequence !== task.cursor + 1) throw new Error('event gap')
          if (event.type === 'TEXT') answer.text += event.text ?? ''
          if ((event.type === 'TOOL' || event.type === 'SKILL') && event.tool) {
            const tool = event.tool
            const item = {
              callId: tool.callId,
              name: tool.name,
              status: tool.outcome === 'INVALID' ? ('FAILED' as const) : tool.status
            }
            const index = skillTrace.value.findIndex(value => value.callId === tool.callId)
            if (index >= 0) skillTrace.value[index] = item
            else skillTrace.value.push(item)
          }
          task.cursor = event.sequence
        }
        if (page.cursor !== task.cursor) throw new Error('event gap')
        if (page.status === 'COMPLETED') {
          if (page.metering) answer.metering = page.metering
          if (page.result?.text) answer.text = page.result.text
          if (page.result?.type === 'REPORT_SUGGESTION' && page.result.reportPlan) {
            try {
              requireNativeReportPlan(page.result.reportPlan)
              suggestion.value = page.result
            } catch {
              suggestion.value = undefined
              error.value = '方案包含当前编辑器不支持的图表或轴配置，未创建任何组件。请重新生成。'
            }
          }
          completedStatus = true
          pendingRun.value = undefined
          retryableRun.value = undefined
        } else if (page.status === 'FAILED' || page.status === 'CANCELLED') {
          answer.text = ''
          suggestion.value = undefined
          error.value =
            page.status === 'FAILED'
              ? task.imageTask
                ? '图片生成失败，请确认已配置支持图像输入的模型，并重新选择图片。'
                : '生成失败。可重试本次问题或开始新对话。'
              : '生成已停止。'
          pendingRun.value = undefined
          if (!task.imageTask && page.retryEligible && page.attemptId) {
            task.retry = {
              executionId: run.executionId,
              attemptId: page.attemptId,
              key: editorId()
            }
            retryableRun.value = task
          }
        }
      }
    })
    if (!completed && active()) {
      if ((task.autoReads ?? 0) < 2 && Date.now() < owned.expiresAt) {
        task.autoReads = (task.autoReads ?? 0) + 1
        await readDelay(signal)(2000)
        if (active() && !policyRuntimeBlocked()) {
          await resumeRun()
          return
        }
      }
      if (active())
        error.value = '连接中断，尚未确认生成状态。可继续读取同一次执行，不会重复提交模型任务。'
    }
    if (completedStatus && current(epoch) && !signal.aborted && suggestion.value?.reportPlan) {
      const plan = suggestion.value.reportPlan
      releasePolicy ??= retainPolicyRuntime(reset)
      try {
        const labels = await replayReportOperation(
          () => readAiReportLabels(draftRequest(), signal),
          () => current(epoch) && !signal.aborted && !policyRuntimeBlocked(),
          readDelay(signal)
        )
        if (!current(epoch) || signal.aborted || suggestion.value?.reportPlan !== plan) return
        fieldNames.value = labels
      } catch {
        if (current(epoch) && !signal.aborted) {
          suggestion.value = undefined
          error.value = '无法重新核对方案字段，请检查数据集权限并重新生成。'
        }
        return
      }
      if (task.archiveConsent && checkpoint && !memorySession.value) {
        task.archiveConsent = false
        const item = checkpoint
        try {
          await saveReportCheckpoint(item.submissionKey, item.retryKey)
          if (!current(epoch) || signal.aborted || checkpoint !== item) return
          item.archived = true
          pendingReport.write(item)
        } catch {
          if (!current(epoch) || signal.aborted) return
          datasetHint.value = recoveryMessage('failed')
        }
      }
      busy.value = false
      const queue = task.restored?.queue
      if (queue) await resumePreviews(queue)
      else if (task.ask) await previewChart(0)
      else if (!props.targetId) await previewAll()
    }
  } catch (failure) {
    if (active()) {
      if (uncertainReportResponse(failure)) {
        error.value = '请求状态未确认。恢复时将复用原请求标识，不会创建重复任务。'
      } else {
        pendingRun.value = undefined
        retryableRun.value = undefined
        suggestion.value = undefined
        answer.text = ''
        error.value = task.imageTask
          ? '图片生成失败或权限变化，请确认视觉模型配置后重新选择图片。'
          : 'AI 生成失败或资源权限已变化，请新建对话后重试。'
      }
    }
  } finally {
    if (current(epoch) && !signal.aborted) {
      if (pendingRun.value !== task) checkpointPreview([])
      busy.value = false
      recovering.value = false
    }
  }
}
const retryLastRun = async () => {
  const task = retryableRun.value
  if (
    !task ||
    !task.retry ||
    !task.owner() ||
    busy.value ||
    pendingRun.value ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value
  )
    return
  task.run = undefined
  task.restored = undefined
  task.autoReads = 0
  task.cursor = 0
  const answer = messages.value[task.answerIndex]
  if (!answer) return
  answer.text = ''
  answer.metering = undefined
  retryableRun.value = undefined
  pendingRun.value = task
  await resumeRun()
}
const stop = async () => {
  forgetCheckpoint()
  const owned = session
  const id = pendingRun.value?.run?.executionId || execution
  pendingRun.value = undefined
  retryableRun.value = undefined
  reader?.abort()
  generation++
  busy.value = false
  recovering.value = false
  suggestion.value = undefined
  session = undefined
  execution = ''
  editor = editorId()
  error.value = '生成已停止，下一次提问将开启新的会话。'
  if (owned) {
    try {
      if (id) await stopConversationExecution(owned.sessionId, id)
    } catch {
      // Closing the owned session also retires its active execution.
    } finally {
      void closeConversation(owned.sessionId).catch(() => undefined)
    }
  }
}
const draftRequest = (): AiReportDraftRequest => {
  if (
    !session ||
    !execution ||
    !suggestion.value?.reportPlan ||
    suggestion.value.resourceId !== dataset.value
  )
    throw new Error('scope changed')
  return {
    sessionId: session.sessionId,
    executionId: execution,
    contextVersion: session.contextVersion,
    draftVersion: session.draftVersion,
    pid: destination.value,
    canvasType: canvasType.value,
    ...reportAppearance(suggestion.value.reportPlan, canvasType.value)
  }
}
const analyze = async (index: number) => {
  if (busy.value || saving.value || previewing.value || analyzing.value) return
  const epoch = generation
  const consentExecution = execution
  const consentPlan = suggestion.value
  try {
    await ElMessageBox.confirm(
      '系统将重新查询当前授权数据，并把最多20行汇总结果生成的事实目录（包含分组名称）发送给已配置的大模型。不会发送明细表、SQL或数据库凭据；模型服务及现有AI审计可能保留输入输出。是否继续？',
      '确认 AI 数据解读',
      { type: 'warning', confirmButtonText: '确认发送', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  if (
    !current(epoch) ||
    execution !== consentExecution ||
    suggestion.value !== consentPlan ||
    busy.value ||
    saving.value ||
    previewing.value ||
    analyzing.value
  )
    return
  if (policyRuntimeBlocked()) return
  releasePolicy ??= retainPolicyRuntime(reset)
  if (policyRuntimeBlocked()) return
  analyzing.value = true
  analysisText.value = ''
  analysisIndex.value = index
  error.value = ''
  analysisReader = new AbortController()
  const signal = analysisReader.signal
  let owned: AiConversationSession | undefined
  try {
    const reference = await openAiReportAnalysis(draftRequest(), index, signal)
    if (!current(epoch) || signal.aborted) return
    const expectedDataset = consentPlan?.reportPlan?.charts[index]?.datasetId ?? dataset.value
    if (reference.datasetId !== expectedDataset) throw new Error('scope changed')
    owned = await openConversation({
      scene: 'report-analysis',
      resourceId: reference.datasetId,
      editorId: editorId(),
      sql: reference.key,
      openKey: editorId()
    })
    if (!current(epoch) || signal.aborted) return
    analysisSession = owned
    const run = await startConversationExecution(
      owned.sessionId,
      owned.contextVersion,
      '从服务端已核验的事实目录中选择最相关的事实编号，仅返回指定 JSON。',
      editorId()
    )
    if (!current(epoch) || signal.aborted) {
      void stopConversationExecution(owned.sessionId, run.executionId).catch(() => undefined)
      return
    }
    const active = owned
    let cursor = 0
    const completed = await followConversation({
      session: active,
      executionId: run.executionId,
      cursor: () => cursor,
      signal,
      modelDeadline: run.deadline,
      readFirst: false,
      recovering: () => undefined,
      terminalReadError: failure => [401, 403, 409].includes((failure as any)?.response?.status),
      update: page => {
        if (!current(epoch) || signal.aborted) return
        if (
          page.sessionId !== active.sessionId ||
          page.executionId !== run.executionId ||
          page.contextVersion !== active.contextVersion
        )
          throw new Error('scope changed')
        for (const event of page.events) {
          if (event.sequence <= cursor) continue
          // Ignore unverified text; only the final server-projected result may be displayed.
          cursor = event.sequence
        }
        cursor = Math.max(cursor, page.cursor)
        if (page.status === 'COMPLETED') {
          if (page.result?.type !== 'VERIFIED_ANALYSIS' || !page.result.text) {
            analysisText.value = ''
            error.value = '服务端未返回已核验的分析结论。'
            return
          }
          analysisText.value = page.result.text
        }
        if (page.status === 'FAILED' || page.status === 'CANCELLED') {
          analysisText.value = ''
          error.value = '数据解读未完成。'
        }
      }
    })
    if (!completed && current(epoch)) {
      analysisText.value = ''
      error.value = '数据解读连接中断，请重新发起。'
    }
  } catch {
    if (current(epoch) && !signal.aborted) {
      analysisText.value = ''
      error.value = '数据解读失败或授权已变化。'
    }
  } finally {
    if (owned) void closeConversation(owned.sessionId).catch(() => undefined)
    if (analysisSession === owned) analysisSession = undefined
    if (current(epoch)) analyzing.value = false
  }
}
const stopAnalysis = () => {
  analysisReader?.abort()
  if (analysisSession) void closeConversation(analysisSession.sessionId).catch(() => undefined)
  analysisText.value = ''
  // Keep the busy guard until the in-flight operation has unwound.
}
const reloadHistory = async () => {
  if (historyLoading.value) return
  const epoch = generation
  historyLoading.value = true
  archive.value = undefined
  try {
    const records = await listAiReportHistory()
    if (current(epoch)) {
      historyRecords.value = records
      historyVisible.value = true
    }
  } catch {
    if (current(epoch)) error.value = '无法读取历史记录。'
  } finally {
    if (current(epoch)) historyLoading.value = false
  }
}
const archiveConversation = async () => {
  if (
    !session ||
    memorySession.value ||
    pendingRun.value ||
    busy.value ||
    saving.value ||
    analyzing.value ||
    previewing.value ||
    historyLoading.value
  )
    return
  const epoch = generation
  const owned = session
  const includePlan = !!suggestion.value?.reportPlan && !props.targetId && !carriedSession.value
  try {
    await ElMessageBox.confirm(
      includePlan
        ? '保存对话和最近一次已校验的方案（含字段、公式和筛选值），保留30天。不会保存图片或查询结果。'
        : '保存本次已完成的报表规划对话，保留30天。不会保存查询预览的数据行或解读会话。',
      '保存对话',
      { type: 'info' }
    )
  } catch {
    return
  }
  if (!current(epoch) || session !== owned) return
  historyLoading.value = true
  try {
    await saveAiReportHistory(owned.sessionId, includePlan)
  } catch {
    if (current(epoch)) error.value = '保存历史失败或权限已变化。'
    return
  } finally {
    if (current(epoch)) historyLoading.value = false
  }
  if (current(epoch)) await reloadHistory()
}
const openArchive = async (id: string) => {
  if (historyLoading.value) return
  const epoch = generation
  historyLoading.value = true
  archive.value = undefined
  try {
    const result = await readAiReportHistory(id)
    if (current(epoch)) {
      archive.value = result
      archiveId.value = id
    }
  } catch {
    if (current(epoch)) error.value = '历史记录已过期或资源权限/版本已变化，不能读取旧内容。'
  } finally {
    if (current(epoch)) historyLoading.value = false
  }
}
const removeArchive = async (id: string) => {
  if (historyLoading.value) return
  const epoch = generation
  try {
    await ElMessageBox.confirm('删除这条历史记录？', '删除历史记录', { type: 'warning' })
  } catch {
    return
  }
  if (!current(epoch)) return
  historyLoading.value = true
  try {
    await deleteAiReportHistory(id)
    if (current(epoch)) {
      historyRecords.value = historyRecords.value.filter(item => item.id !== id)
      archive.value = undefined
    }
  } catch {
    if (current(epoch)) error.value = '删除历史失败。'
  } finally {
    if (current(epoch)) historyLoading.value = false
  }
}
const reask = () => {
  const record = archive.value
  if (!record || !datasets.value.some(item => item.id === record.datasetId)) return
  const scope = record.datasetIds ?? [record.datasetId]
  if (
    scope.length > 4 ||
    !scope.includes(record.datasetId) ||
    scope.some(id => !datasets.value.some(item => item.id === id))
  ) {
    error.value = '历史数据集权限已变化，请重新选择。'
    return
  }
  const question = record.turns.at(-1)?.question ?? ''
  dataset.value = record.datasetId
  additionalDatasets.value = scope.filter(id => id !== record.datasetId)
  reset()
  input.value = question
}
const resumeArchive = async () => {
  const record = archive.value
  const selected = archiveId.value
  if (!record?.checkpoint || !selected || props.targetId || historyLoading.value) return
  const scope = record.datasetIds ?? []
  if (
    !scope.includes(record.datasetId) ||
    scope.some(id => !datasets.value.some(d => d.id === id))
  ) {
    error.value = '原方案的数据集已不可用。'
    return
  }
  const epoch = generation
  const nextEditor = editorId()
  historyLoading.value = true
  try {
    requireNativeReportPlan(record.checkpoint)
    const opened = await resumeAiReportHistory(selected, nextEditor)
    if (
      !current(epoch) ||
      policyRuntimeBlocked() ||
      archive.value !== record ||
      opened.resourceId !== record.datasetId ||
      opened.resourceVersion !== record.revision
    ) {
      void closeConversation(opened.sessionId).catch(() => undefined)
      return
    }
    dataset.value = record.datasetId
    additionalDatasets.value = scope.filter(id => id !== record.datasetId)
    reset()
    editor = nextEditor
    session = opened
    askMode.value = false
    input.value = ''
    messages.value = [
      {
        role: 'assistant',
        text:
          '已恢复“' +
          record.checkpoint.name +
          '”的 ' +
          record.checkpoint.charts.length +
          ' 张图表配置。请描述修改需求或输入“保留原方案重新校验”。发送后将重新生成和查询。'
      }
    ]
  } catch {
    if (current(epoch)) error.value = '无法恢复此方案，请核对数据集、图表类型及权限。'
  } finally {
    if (current(epoch)) historyLoading.value = false
  }
}
const removeSelected = async () => {
  const target = replaceTarget.value
  if (
    !props.targetId ||
    pendingRun.value ||
    !target ||
    target.mode === 'extend' ||
    busy.value ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value
  )
    return
  const epoch = generation
  saving.value = true
  error.value = ''
  try {
    try {
      await ElMessageBox.confirm(
        '删除选中的图表“' +
          target.title +
          '”？仅修改当前未保存的仪表板，确认后可通过原生撤销恢复。',
        '删除图表',
        { type: 'warning' }
      )
    } catch {
      return
    }
    if (!current(epoch) || replaceId.value !== target.id) return
    await checkAiReportEditorChart(props.targetId, target.id)
    if (current(epoch) && replaceId.value === target.id) emit('remove', target.id)
  } catch {
    if (current(epoch)) error.value = '图表权限或归属已变化，不能删除。'
  } finally {
    if (current(epoch)) saving.value = false
  }
}
const relayout = async () => {
  if (
    !props.targetId ||
    pendingRun.value ||
    busy.value ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value
  )
    return
  const epoch = generation
  saving.value = true
  try {
    try {
      await ElMessageBox.confirm(
        nestedLayout.value
          ? '重新排列可移动的顶层、页签及分组图表？分组范围固定，内部空间不足则整体取消；不改变图表 ID、联动和移动端坐标。保存后生效。'
          : '重新排列当前仪表板可移动的顶层图表和筛选组件？保留锁定组件、页签、分组及嵌套内容的位置，不改变原图表 ID、联动和移动布局；保存后生效。',
        '自动重排',
        { type: 'warning' }
      )
    } catch {
      return
    }
    if (!current(epoch)) return
    await checkAiReportEditorLayout(props.targetId)
    if (current(epoch)) emit('relayout', layoutColumns.value, nestedLayout.value)
  } catch {
    if (current(epoch)) error.value = '当前仪表板权限已变化，无法重排。'
  } finally {
    if (current(epoch)) saving.value = false
  }
}
const confirmReportMappings = async (plan: AiReportPlan, epoch: number) => {
  const labels = await readAiReportLabels(draftRequest())
  if (!current(epoch)) return false
  const name = (index: number, fieldId: string) => {
    const chart = plan.charts[index]
    if (!chart) throw new Error('invalid chart')
    const id = chart.datasetId ?? dataset.value
    const field = labels[id]?.[fieldId]
    const source = datasets.value.find(item => item.id === id)
    if (!field || !source) throw new Error('scope changed')
    return source.name + ' / ' + field + '（' + chart.title + '）'
  }
  const mappings: string[] = []
  for (const selector of plan.selectors ?? []) {
    if (selector.sourceChart == null || !selector.bindings?.length)
      throw new Error('invalid mapping')
    const source = name(selector.sourceChart, selector.fieldId)
    for (const binding of selector.bindings)
      mappings.push('筛选：' + source + ' → ' + name(binding.chart, binding.fieldId))
  }
  for (const linkage of plan.linkages ?? []) {
    if (!linkage.targetFieldId) throw new Error('invalid mapping')
    mappings.push(
      '联动：' +
        name(linkage.sourceChart, linkage.fieldId) +
        ' → ' +
        name(linkage.targetChart, linkage.targetFieldId)
    )
  }
  try {
    await ElMessageBox.confirm(
      mappings.join('；\n') +
        '\n请核对这些字段的业务含义、单位、编码和值域是否一致。类型一致不代表业务含义相同。确认后才保存草稿。',
      '确认跨数据集字段映射',
      { type: 'warning', confirmButtonText: '确认映射并保存', cancelButtonText: '取消' }
    )
  } catch {
    return false
  }
  return current(epoch)
}
const apply = async () => {
  if (previewOnly.value) return
  if (
    !session ||
    !execution ||
    !suggestion.value?.reportPlan ||
    busy.value ||
    saving.value ||
    previewing.value ||
    analyzing.value ||
    historyLoading.value ||
    saved.value
  )
    return
  const epoch = generation
  const owned = session
  const id = execution
  saving.value = true
  error.value = ''
  try {
    const result = suggestion.value
    if (!result?.reportPlan || result.resourceId !== dataset.value) throw new Error('scope changed')
    const request = draftRequest()
    const derived = result.reportPlan.charts.flatMap((chart, index) =>
      chart.metrics.some(metric => metric.calculation) ? [index] : []
    )
    if (derived.length) {
      if (derived.some(index => !previews.value[index])) {
        error.value = '请先查询每张包含派生指标的图表，核对结果后再应用方案。'
        return
      }
      try {
        await ElMessageBox.confirm(
          '已查询含派生指标的图表。请确认计算公式、统计粒度和单位符合业务定义，空值或无数据不能当作零。',
          '确认计算口径',
          { type: 'warning' }
        )
      } catch {
        return
      }
      if (!current(epoch) || session !== owned || execution !== id || suggestion.value !== result)
        return
    }
    if (result.reportPlan.design?.unmatched?.length) {
      try {
        await ElMessageBox.confirm(
          '部分参考内容无法映射到授权字段或原生图表。确认仅创建已匹配的内容？',
          '确认未还原内容',
          { type: 'warning' }
        )
      } catch {
        return
      }
      if (!current(epoch) || session !== owned || execution !== id || suggestion.value !== result)
        return
      request.confirmUnmatched = true
    }
    if (props.targetId) {
      if (result.reportPlan.linkages?.length) {
        error.value = '自动联动目前仅支持新建仪表板，请重新生成不包含联动的追加方案。'
        return
      }
      const selected = replaceTarget.value
      if (replaceId.value) {
        if (
          !selected ||
          selected.datasetId !== dataset.value ||
          result.reportPlan.charts.length !== 1 ||
          result.reportPlan.selectors?.length
        ) {
          error.value = '替换只能生成一个同数据集图表，不能附带筛选组件。请重新提问。'
          return
        }
        if (selected.mode === 'extend') {
          try {
            await ElMessageBox.confirm(
              '仅追加新指标到“' + selected.title + '”？保持原图表维度、配置和联动，不替换原图表。',
              '确认追加指标',
              { type: 'warning' }
            )
          } catch {
            return
          }
          if (!current(epoch) || replaceId.value !== selected.id) return
          const patch = await prepareAiReportMetricExtension(request, props.targetId, selected.id)
          if (current(epoch)) emit('extend-metrics', patch)
          return
        }
        try {
          await ElMessageBox.confirm(
            '用新方案替换“' +
              selected.title +
              '”？原图表的筛选、钻取和样式等配置将按新方案替换，不保证继承；保留原图表 ID 和位置，保存后生效。',
            '确认替换图表',
            { type: 'warning' }
          )
        } catch {
          return
        }
        if (!current(epoch) || replaceId.value !== selected.id) return
      }
      const patch = await prepareAiReportEditorPatch(request, props.targetId, selected?.id)
      if (current(epoch)) emit('append', patch)
      return
    }
    if (
      result.reportPlan.charts.some(chart => chart.datasetId != null) &&
      (result.reportPlan.selectors?.length ?? 0) + (result.reportPlan.linkages?.length ?? 0) > 0
    ) {
      if (!(await confirmReportMappings(result.reportPlan, epoch))) return
      if (!current(epoch) || session !== owned || execution !== id || suggestion.value !== result)
        return
      request.confirmMappings = true
    }
    const created = await createAiReportDraft(request)
    if (!current(epoch)) return
    const savedId = String(created)
    if (!/^[1-9][0-9]{0,18}$/.test(savedId)) throw new Error('invalid resource')
    savedType.value = canvasType.value
    saved.value = savedId
    // Saving changes the data policy generation. The next turn uses a new context.
    session = undefined
    execution = ''
    editor = editorId()
    void closeConversation(owned.sessionId).catch(() => undefined)
    suggestion.value = undefined
  } catch {
    if (current(epoch)) {
      suggestion.value = undefined
      error.value = '无法确认草稿保存成功，请检查目标目录权限和资源列表；确认未创建后再重新提问。'
    }
  } finally {
    if (current(epoch)) saving.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    title="AI 报表助手"
    class="ai-report-assistant-dialog"
    width="min(1200px, calc(100vw - 32px))"
    align-center
    append-to-body
    :close-on-click-modal="false"
  >
    <div v-if="comparing || joining" class="assistant-specialist">
      <AiReportComparison
        v-if="comparing"
        :datasets="datasets"
        :target-id="targetId"
        @append="emit('append', $event)"
        @close="comparing = false"
      />
      <AiReportDetailJoin
        v-else
        :datasets="datasets"
        @created="selectJoinedDataset"
        @close="joining = false"
      />
    </div>
    <div v-else class="report-assistant">
      <aside class="assistant-sidebar" aria-label="报表配置">
        <div class="sidebar-intro">
          <span class="assistant-mark" aria-hidden="true">✦</span>
          <div>
            <strong>报表工作台</strong>
            <p>选择数据，描述需求，生成可编辑报表。</p>
          </div>
        </div>
        <section class="assistant-card">
          <h3>基础配置</h3>
          <div v-if="!targetId" class="field-label">生成类型</div>
          <div v-if="!targetId" class="report-controls mode-choice">
            <el-radio-group
              v-model="canvasType"
              :disabled="
                busy || saving || previewing || analyzing || historyLoading || recommending
              "
            >
              <el-radio-button value="dashboard">仪表板</el-radio-button>
              <el-radio-button value="dataV">数据大屏</el-radio-button>
            </el-radio-group>
          </div>
          <div v-if="targetId" class="field-label">编辑方式与布局</div>
          <slot
            v-if="targetId"
            name="batch"
            :disabled="busy || !!pendingRun || saving || previewing || analyzing || historyLoading"
          />
          <div v-if="targetId" class="report-controls editor-controls">
            <el-select
              v-model="replaceId"
              placeholder="追加新图表"
              :disabled="busy || saving || previewing || analyzing || historyLoading"
            >
              <el-option label="追加新图表" value="" />
              <el-option
                v-for="chart in targetCharts"
                :key="chart.id"
                :label="(chart.mode === 'extend' ? '追加指标：' : '修改：') + chart.title"
                :value="chart.id"
              />
            </el-select>
            <el-button
              v-if="replaceId && replaceTarget?.mode !== 'extend'"
              type="danger"
              plain
              :disabled="busy || saving || previewing || analyzing || historyLoading"
              @click="removeSelected"
              >删除选中图表</el-button
            >
          </div>
          <div v-if="targetId" class="report-controls editor-controls">
            <el-select
              v-model="layoutColumns"
              :disabled="busy || saving || previewing || analyzing || historyLoading"
            >
              <el-option
                v-for="count in [1, 2, 3]"
                :key="count"
                :label="count + ' 列桌面布局'"
                :value="count"
              />
            </el-select>
            <el-checkbox v-model="nestedLayout" :disabled="busy || saving"
              >同时重排页签及分组内部</el-checkbox
            >
            <el-button
              :disabled="busy || saving || previewing || analyzing || historyLoading"
              @click="relayout"
              >自动重排当前仪表板</el-button
            >
          </div>
          <p v-if="replaceId" class="muted">
            独立图表可以替换；带依赖的兼容柱状图、折线图只允许追加指标，保留原联动与图表配置。保存前可撤销。
          </p>
          <div class="field-label">主数据集</div>
          <div class="report-controls">
            <el-select
              v-model="dataset"
              filterable
              placeholder="请选择授权数据集"
              :disabled="!!replaceId || busy || saving || previewing || analyzing || historyLoading"
            >
              <el-option
                v-for="item in datasets"
                :key="item.id"
                :label="item.name"
                :value="item.id"
              />
            </el-select>
          </div>
          <div v-if="!targetId && dataset" class="field-label">其他数据集（可选）</div>
          <div v-if="!targetId && dataset" class="report-controls">
            <el-select
              v-model="additionalDatasets"
              multiple
              filterable
              clearable
              :multiple-limit="3"
              placeholder="可选：追加其他数据集（最多3个）"
              :disabled="
                busy || saving || previewing || analyzing || historyLoading || recommending
              "
            >
              <el-option
                v-for="item in datasets.filter(item => item.id !== dataset)"
                :key="item.id"
                :label="item.name"
                :value="item.id"
              />
            </el-select>
          </div>
          <p v-if="multi" class="muted">联合报表 · 各图表独立查询，保存前确认跨数据集口径。</p>
          <div v-if="!replaceId && !multi" class="report-controls">
            <el-button
              size="small"
              :loading="recommending"
              :disabled="
                !input.trim() || busy || saving || previewing || analyzing || historyLoading
              "
              @click="recommend"
              >推荐数据集</el-button
            >
          </div>
          <p v-if="datasetHint" class="muted">{{ datasetHint }}</p>
          <div v-if="recommendations.length" class="proposal">
            <p class="muted">按授权数据集名称及字段匹配推荐，请选择后发送问题。</p>
            <div v-for="match in recommendations" :key="match.id">
              <el-button text @click="chooseRecommendedDataset(match.id)">{{
                match.name
              }}</el-button>
              <span class="muted">{{ match.matched.join('、') }}</span>
            </div>
          </div>
          <div v-if="!multi" class="field-label">工作模式</div>
          <div v-if="!multi" class="report-controls">
            <el-switch
              v-model="askMode"
              active-text="智能问数"
              inactive-text="制作报表"
              :disabled="busy || saving || previewing || analyzing || historyLoading"
            />
          </div>
        </section>
        <section class="assistant-card">
          <AiKnowledgePanel
            :key="knowledgeEpoch"
            :dataset-id="dataset"
            :enabled="knowledgeEnabled"
            :selected-skill-id="knowledgeSkillId"
            :disabled="
              busy ||
              !!pendingRun ||
              saving ||
              previewing ||
              analyzing ||
              historyLoading ||
              recommending
            "
            :proposal="memoryProposal"
            :correction="input"
            @update:enabled="setKnowledgeEnabled"
            @update:selected-skill-id="setKnowledgeSkill"
            @changed="markKnowledgeChanged"
            @working="knowledgeWorking = $event"
          />
          <p v-if="knowledgeChanged && session" class="muted">
            业务知识设置已变化，旧记忆会话不可继续使用；下一次发送将创建新会话。
          </p>
        </section>
        <section class="assistant-card">
          <h3>能力入口</h3>
          <el-checkbox
            v-if="
              !targetId &&
              !carried &&
              !carriedSession &&
              !memorySession &&
              !knowledgeEnabled &&
              !knowledgeSkillId &&
              dataset
            "
            v-model="archiveForRecovery"
            :disabled="busy || saving || previewing || analyzing || historyLoading || !!pendingRun"
            class="report-recovery-consent"
          >
            <span style="white-space: normal">{{ recoveryMessage('archive') }}</span>
          </el-checkbox>
          <div class="capability-buttons">
            <el-button
              :disabled="
                busy || saving || previewing || analyzing || historyLoading || recommending
              "
              @click="comparing = true"
              >跨数据集指标对比</el-button
            >
            <el-button
              :disabled="
                busy || saving || previewing || analyzing || historyLoading || recommending
              "
              @click="joining = true"
              >跨数据集明细关联</el-button
            >
          </div>
          <div v-if="dataset" class="capability-links">
            <a :href="aiEditorHref(dataset, 'sql')" target="_blank" rel="noopener noreferrer">
              <span class="capability-icon" aria-hidden="true">SQL</span>
              <span><strong>SQL 助手</strong><small>生成及调整查询语句</small></span>
              <span class="capability-arrow" aria-hidden="true">›</span>
            </a>
            <a :href="aiEditorHref(dataset, 'calc')" target="_blank" rel="noopener noreferrer">
              <span class="capability-icon" aria-hidden="true">ƒx</span>
              <span
                ><strong>数据集计算字段助手</strong><small>在原生数据集编辑器中继续</small></span
              >
              <span class="capability-arrow" aria-hidden="true">›</span>
            </a>
          </div>
          <details class="assistant-details">
            <summary>高级设置 · 跨场景上下文</summary>
            <div class="report-controls">
              <el-button size="small" :disabled="!!session || busy || saving" @click="chooseHandoff"
                >读取跨场景上下文</el-button
              >
              <el-button
                size="small"
                :disabled="
                  previewOnly ||
                  memorySession ||
                  !suggestion?.reportPlan ||
                  busy ||
                  saving ||
                  previewing ||
                  analyzing
                "
                @click="prepareHandoff"
                >携带方案到其他助手</el-button
              >
              <span v-if="carried" class="muted"
                >已选择 {{ carried.scene }} 的参考方案，下一次提问将重新授权后使用。</span
              >
              <el-button v-if="carried" text size="small" @click="carried = undefined"
                >取消携带</el-button
              >
            </div>
            <p class="muted">
              各场景保持独立工具权限，仅携带已完成方案参考；保存数据集后请重新开启报表对话。
            </p>
          </details>
        </section>
        <details class="assistant-card assistant-details help-card">
          <summary>使用说明与数据安全</summary>
          <p>
            AI 先生成方案，再以当前账号查询真实数据。查询结果不自动发送给模型，每次预览最多50行。
          </p>
          <p>联合报表中每张图表独立查询一个数据集，跨数据集筛选和联动需确认业务口径一致。</p>
          <p>SQL 和计算字段助手需要原生数据集编辑权限。生成方案不会自动保存或发布。</p>
        </details>
      </aside>
      <main class="assistant-conversation" aria-label="报表对话">
        <header class="conversation-toolbar">
          <div class="conversation-title">
            <strong>{{ historyVisible ? '历史对话' : '当前对话' }}</strong>
            <span class="conversation-state">{{
              busy ? '正在生成' : previewing ? '正在查询' : analyzing ? '正在解读' : '报表助手'
            }}</span>
          </div>
          <div class="conversation-tools">
            <el-button
              size="small"
              :disabled="busy || saving || previewing || analyzing || historyLoading"
              @click="reset"
              >新建对话</el-button
            >
            <el-button
              size="small"
              :disabled="busy || saving || previewing || analyzing || historyLoading"
              @click="reloadHistory"
              >历史记录</el-button
            >
            <el-button
              size="small"
              :disabled="
                !messages.length ||
                previewOnly ||
                carriedSession ||
                memorySession ||
                busy ||
                saving ||
                previewing ||
                analyzing ||
                historyLoading
              "
              @click="archiveConversation"
              >保存对话</el-button
            >
            <el-button v-if="historyVisible" text size="small" @click="closeHistory"
              >返回对话</el-button
            >
          </div>
        </header>
        <div v-if="historyVisible" class="history-panel" aria-label="历史记录">
          <p class="muted">历史记录只读，重新提问将重新检查权限并生成方案。</p>
          <p v-if="!historyRecords.length">暂无已保存记录</p>
          <div v-for="record in historyRecords" :key="record.id" class="history-item">
            <el-button text :disabled="historyLoading" @click="openArchive(record.id)">{{
              new Date(record.createdAt).toLocaleString()
            }}</el-button>
            <el-button size="small" :disabled="historyLoading" @click="removeArchive(record.id)"
              >删除</el-button
            >
          </div>
          <div v-if="archive" class="proposal">
            <strong>{{ archive.datasetName }}</strong>
            <div v-for="(turn, index) in archive.turns" :key="index" class="message">
              <div><strong>你：</strong>{{ turn.question }}</div>
              <div><strong>AI：</strong>{{ turn.answer }}</div>
            </div>
            <el-button
              v-if="archive.checkpoint && !targetId"
              :disabled="historyLoading"
              @click="resumeArchive"
              >恢复方案并继续修改</el-button
            >
            <el-button :disabled="historyLoading" @click="reask"
              >使用最后一个问题重新提问</el-button
            >
          </div>
        </div>
        <div
          v-show="!historyVisible"
          ref="messageList"
          class="report-messages"
          role="log"
          aria-live="polite"
        >
          <div v-if="!messages.length" class="empty">
            <span class="empty-icon" aria-hidden="true">✦</span>
            <strong>想制作什么报表？</strong>
            <p>例如：创建销售分析仪表板，包含销售总额、区域销售排行及明细表。</p>
          </div>
          <div v-for="(message, index) in messages" :key="index" :class="['message', message.role]">
            <span class="muted">{{ message.role === 'user' ? '你' : 'AI 报表助手' }}</span>
            <div>{{ message.text || (busy ? '正在生成…' : '未生成回答') }}</div>
            <small v-if="message.metering" class="muted">
              {{ (message.metering.elapsedMillis / 1000).toFixed(1) }}s · 输入
              {{ message.metering.inputTokens ?? '未报告' }} / 输出
              {{ message.metering.outputTokens ?? '未报告' }} tokens
            </small>
          </div>
          <div v-if="skillTrace.length" class="skill-trace">
            <strong>Skill 执行记录</strong>
            <div v-for="step in skillTrace" :key="step.callId" class="muted">
              {{ step.name }} ·
              {{
                {
                  STARTED: '开始',
                  RUNNING: '执行中',
                  SUCCEEDED: '成功',
                  FAILED: '失败',
                  CANCELLED: '取消'
                }[step.status] || step.status
              }}
            </div>
          </div>
          <div v-if="suggestion?.reportPlan" class="proposal">
            <div class="proposal-heading">
              <span class="section-kicker">生成方案</span
              ><strong>{{ suggestion.reportPlan.name }}</strong>
            </div>
            <AiReportLayoutPreview
              v-if="suggestion.reportPlan.design"
              :plan="suggestion.reportPlan"
              :new-canvas="!targetId"
              :screen="canvasType === 'dataV'"
              :previews="previews"
              :reference-image="referencePreview"
              :refine-disabled="
                !!input.trim() || busy || saving || previewing || analyzing || !!pendingRun
              "
              @refine="input = $event"
            />
            <el-button
              v-if="!targetId"
              size="small"
              :disabled="busy || saving || previewing || analyzing || historyLoading"
              @click="previewAll"
              >查询全部图表</el-button
            >
            <el-button v-if="previewing" size="small" text @click="stopPreview">
              取消查询预览
            </el-button>
            <AiReportPreviewProgress
              :steps="previewSteps"
              :disabled="busy || saving || analyzing || historyLoading"
              @retry="retryFailed"
            />
            <div
              v-for="selector in suggestion.reportPlan.selectors"
              :key="(selector.sourceChart ?? 0) + '-' + selector.fieldId"
              class="selector-plan muted"
            >
              {{
                fieldName(
                  suggestion.reportPlan.charts[selector.sourceChart ?? 0]?.datasetId,
                  selector.fieldId
                )
              }}
              <template v-if="selector.kind === 'select'">
                · {{ selector.multiple ? '多选' : '单选' }}
                <span v-if="selector.sort">
                  · {{ selector.sort === 'desc' ? '降序' : '升序' }}</span
                >
                <span v-if="selector.defaultFirst"> · 默认选中首项</span>
              </template>
              <template v-else> · 日期范围</template>
            </div>
            <div v-if="suggestion.reportPlan.selectors?.length" class="muted">
              筛选按钮 ·
              {{
                (suggestion.reportPlan.selectorButtons ?? ['sure', 'clear'])
                  .map(button =>
                    button === 'sure' ? '查询' : button === 'reset' ? '重置' : '清除'
                  )
                  .join('、')
              }}
            </div>
            <p class="muted">
              {{
                suggestion.reportPlan.design
                  ? '自定义网格布局'
                  : '自动布局：' + (suggestion.reportPlan.columns ?? 2) + ' 列'
              }}；交互筛选：{{ suggestion.reportPlan.selectors?.length ?? 0 }}
              项
            </p>
            <p v-if="suggestion.reportPlan.linkages?.length" class="muted">
              新报表联动：{{ suggestion.reportPlan.linkages.length }} 组（保存新草稿时生效）
            </p>
            <div
              v-for="(chart, index) in suggestion.reportPlan.charts"
              :key="index"
              class="chart-plan"
            >
              <div class="chart-plan-title">
                <span>{{ index + 1 }}. {{ chart.title }}</span
                ><span class="chart-type">{{
                  suggestion.reportPlan.design?.positions?.[index]?.donut
                    ? '环形图'
                    : chartNames[chart.type]
                }}</span>
              </div>
              <p v-if="chart.datasetId" class="muted">
                数据集：{{
                  datasets.find(item => item.id === chart.datasetId)?.name ?? chart.datasetId
                }}
              </p>
              <div v-if="chart.dimensions.length" class="muted">
                维度 · {{ chart.dimensions.map(id => fieldName(chart.datasetId, id)).join('、') }}
              </div>
              <div v-if="chart.dateGranularity || chart.sort" class="muted">
                {{ chart.dateGranularity ? '日期粒度：' + chart.dateGranularity : '' }}
                {{ chart.sort ? '排序：' + chart.sort : '' }}
              </div>
              <div v-if="chart.drillFields?.length" class="muted">
                下钻层级：{{ chart.drillFields.length }}
              </div>
              <div v-for="(filter, fi) in chart.filters" :key="fi" class="muted">
                筛选：{{ fieldName(chart.datasetId, filter.fieldId) }} {{ filter.operator }}
                {{ filter.value }}
              </div>
              <p v-if="chart.metrics.length > 1" class="muted">
                {{ chart.metrics.length }}
                个指标共用原生图表，请核对单位与统计口径。
              </p>
              <div v-for="(metric, mi) in chart.metrics" :key="'metric-' + mi">
                <div v-if="metric.fieldId" class="muted">
                  指标字段：{{ fieldName(chart.datasetId, metric.fieldId) }} ·
                  {{ metric.aggregation }}
                </div>
                <div v-if="metric.comparison" class="muted">
                  期间比较：{{ metric.comparison.type }} ·
                  {{
                    metric.comparison.result === 'pre'
                      ? '上期值'
                      : metric.comparison.result === 'sub'
                      ? '差值'
                      : '增长率'
                  }}（缺失基准期显示空值）
                </div>
                <div v-if="metric.calculation" class="muted">
                  由现有授权字段生成的原生计算指标：{{ metric.calculation.name }}
                  <code class="formula" :title="metric.calculation.expression">{{
                    expressionLabel(chart.datasetId, metric.calculation.expression)
                  }}</code>
                  请核对统计粒度、单位和分母。公式可在原生编辑器修改，预览不会写入共享数据集。
                </div>
              </div>
              <el-button
                size="small"
                text
                :disabled="busy || saving || previewing || analyzing || historyLoading"
                @click="previewChart(index)"
                >{{ previewSteps[index]?.status === 'failed' ? '重试此图' : '查询预览' }}</el-button
              >
              <el-button
                v-if="
                  !previewOnly &&
                  previews[index] &&
                  chart.metrics.length &&
                  chart.dimensions.length <= 1
                "
                text
                size="small"
                :disabled="busy || saving || previewing || analyzing || historyLoading"
                @click="analyze(index)"
                >AI 解读汇总结果</el-button
              >
              <div v-if="analysisIndex === index && (analyzing || analysisText)" class="message">
                <strong>AI 数据解读（服务端核验事实）</strong>
                <div>{{ analysisText || '正在生成解读…' }}</div>
                <el-button v-if="analyzing" size="small" @click="stopAnalysis">停止解读</el-button>
              </div>
              <div v-if="previews[index]" class="result-table">
                <AiReportPreviewVisual :preview="previews[index]" />
                <div
                  v-for="check in previews[index].outlierChecks"
                  :key="check.column"
                  class="muted"
                >
                  {{ previews[index].columns[check.column].name }} · 预览中第
                  {{ check.rowIndices.map(row => row + 1).join('、') }} 行超出参考范围 [{{
                    check.lower
                  }}, {{ check.upper }}]。范围按本次 {{ check.observations }}
                  个有效汇总行的 1.5 倍四分位距计算，仅供复核。
                </div>
                <div v-if="previews[index].facts" class="muted">
                  服务端核算（仅本次返回数据）：
                  {{ previews[index].facts.numericRows }} 个数值，{{
                    previews[index].facts.missingRows
                  }}
                  个缺失值； 最小 {{ previews[index].facts.minimum ?? '—' }}，最大
                  {{ previews[index].facts.maximum ?? '—' }}。
                </div>
                <div v-if="previews[index].rows.length === 0" class="muted">没有匹配的授权数据</div>
                <table v-else>
                  <thead>
                    <tr>
                      <th v-for="col in previews[index].columns" :key="col.id">
                        {{ col.name }} {{ col.metric ? '(' + col.aggregation + ')' : '' }}
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="(row, ri) in previews[index].rows" :key="ri">
                      <td v-for="(cell, ci) in row" :key="ci">{{ cell ?? '—' }}</td>
                    </tr>
                  </tbody>
                </table>
                <p class="muted">
                  {{
                    previews[index].limitReached
                      ? '已达到50行预览上限，不能视作全部结果。'
                      : '本次返回 ' + previews[index].rows.length + ' 行'
                  }}
                </p>
              </div>
            </div>
            <div class="proposal-actions">
              <el-select
                v-if="!targetId"
                v-model="destination"
                placeholder="保存目录"
                :disabled="saving || previewing || analyzing || historyLoading"
              >
                <el-option label="根目录" value="0" />
                <el-option
                  v-for="folder in folders"
                  :key="folder.id"
                  :label="folder.name"
                  :value="folder.id"
                />
              </el-select>
              <el-button
                type="primary"
                v-if="!previewOnly"
                :loading="saving"
                :disabled="busy || saving || previewing || analyzing || historyLoading"
                @click="apply"
              >
                {{
                  targetId
                    ? replaceId
                      ? '替换选中图表（未保存）'
                      : '追加到当前仪表板（未保存）'
                    : '创建未发布草稿'
                }}
              </el-button>
            </div>
          </div>
          <div v-if="saved" class="proposal">
            草稿已创建，尚未发布。
            <a
              :href="
                (savedType === 'dataV' ? '#/dvCanvas?dvId=' : '#/dashboard?resourceId=') +
                encodeURIComponent(saved)
              "
              target="_blank"
              rel="noopener"
              >打开报表编辑器</a
            >
          </div>
          <p v-if="previewing" class="muted">正在查询授权数据…</p>
          <p v-if="recovering" class="muted">正在恢复连接…</p>
        </div>
        <p v-if="error" role="alert" class="error conversation-error">{{ error }}</p>
        <div v-if="!historyVisible" class="assistant-composer">
          <div v-if="!targetId && !askMode && !carried" class="report-image-controls">
            <AiReportImagePicker
              :key="imageSequence"
              :disabled="
                busy ||
                !!pendingRun ||
                saving ||
                previewing ||
                analyzing ||
                recommending ||
                historyLoading
              "
              @loading="imageLoading = $event"
              @prepared="imageData = $event"
            />
            <div v-if="imageData" class="report-image-selected">
              <img :src="imageData" alt="待发送参考图片" />
              <el-button text size="small" @click="clearImage">移除</el-button>
            </div>
            <p v-if="imageData" class="muted">
              发送即同意将参考图片传给已配置的视觉模型。请先去除敏感信息；模型服务可能保留输入。
            </p>
          </div>
          <el-input
            v-model="input"
            type="textarea"
            :rows="3"
            maxlength="4000"
            aria-label="报表需求"
            placeholder="描述报表需求，或继续调整生成方案…"
            :disabled="busy || !!pendingRun || saving || previewing || analyzing || historyLoading"
            @keydown.ctrl.enter.prevent="send"
          />
          <div class="report-actions">
            <span class="keyboard-hint">Ctrl + Enter 发送</span>
            <el-button v-if="busy || pendingRun" @click="stop">停止生成</el-button>
            <el-button v-if="pendingRun && !busy" type="primary" @click="resumeRun"
              >恢复本次执行</el-button
            >
            <el-button v-else-if="retryableRun && !busy" @click="retryLastRun"
              >重试本次问题</el-button
            >
            <el-button
              v-if="!busy && !pendingRun"
              type="primary"
              :disabled="
                (!input.trim() && !imageData) ||
                imageLoading ||
                knowledgeWorking ||
                saving ||
                previewing ||
                analyzing ||
                historyLoading ||
                recommending
              "
              @click="send"
              >{{ imageData ? '发送图片并生成' : '发送' }}</el-button
            >
          </div>
        </div>
      </main>
    </div>
  </el-dialog>
</template>

<style lang="less">
.skill-trace {
  padding: 8px 12px;
  border-radius: 6px;
  border: 1px solid #dee0e3;
  overflow-wrap: anywhere;
}
.report-image-controls {
  margin-bottom: 8px;
  .report-image-label {
    display: flex;
    gap: 8px;
    align-items: center;
    flex-wrap: wrap;
  }
  .report-image-selected {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  img {
    max-width: 160px;
    max-height: 80px;
    object-fit: contain;
  }
}
.ai-report-assistant-dialog.ed-dialog {
  padding: 0;
  border-radius: 12px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  height: min(840px, 88vh);
  max-height: calc(100vh - 32px);
  .ed-dialog__header {
    flex: none;
    margin: 0;
    padding: 18px 24px;
    border-bottom: 1px solid #dee0e3;
  }
  .ed-dialog__title {
    font-size: 17px;
    font-weight: 600;
    color: #1f2329;
  }
  .ed-dialog__body {
    padding: 0;
    flex: 1;
    min-height: 0;
    overflow: hidden;
  }
}
@media (max-width: 720px) {
  .ai-report-assistant-dialog.ed-dialog {
    height: 92vh;
    max-height: calc(100vh - 16px);
    .ed-dialog__header {
      padding: 14px 18px;
    }
  }
}
</style>

<style scoped lang="less">
.report-recovery-consent {
  height: auto;
  margin: 6px 0;
  line-height: 1.5;
}
.report-assistant {
  display: grid;
  grid-template-columns: minmax(290px, 36%) minmax(0, 1fr);
  height: 100%;
  min-height: 0;
  color: #1f2329;
}
.assistant-sidebar {
  overflow-y: auto;
  min-height: 0;
  padding: 20px;
  background: #f6f7f9;
  border-right: 1px solid #e6e8eb;
}
.sidebar-intro {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 18px;
  strong {
    font-size: 15px;
  }
  p {
    margin: 4px 0 0;
    font-size: 12px;
    color: #646a73;
    line-height: 1.6;
  }
}
.assistant-mark,
.empty-icon {
  display: grid;
  place-items: center;
  flex: none;
  background: #eaf0ff;
  color: #3370ff;
  border-radius: 10px;
  width: 38px;
  height: 38px;
  font-size: 22px;
}
.assistant-card {
  margin: 0 0 14px;
  padding: 16px;
  border: 1px solid #e1e4e8;
  border-radius: 10px;
  background: #fff;
  display: flex;
  flex-direction: column;
  gap: 10px;
  h3 {
    margin: 0 0 4px;
    font-size: 14px;
    font-weight: 600;
  }
}
.field-label {
  font-size: 12px;
  font-weight: 500;
  color: #646a73;
}
.report-controls {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
  :deep(.ed-select) {
    flex: 1;
    min-width: 0;
  }
  :deep(.ed-button + .ed-button) {
    margin-left: 0;
  }
}
.editor-controls {
  align-items: stretch;
  flex-direction: column;
}
.mode-choice :deep(.ed-radio-group) {
  width: 100%;
}
.mode-choice :deep(.ed-radio-button) {
  flex: 1;
}
.mode-choice :deep(.ed-radio-button__inner) {
  width: 100%;
}
.capability-buttons {
  display: grid;
  gap: 8px;
  :deep(.ed-button) {
    width: 100%;
    margin: 0;
    justify-content: flex-start;
  }
}
.capability-links {
  display: grid;
  gap: 8px;
  a {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 10px;
    border: 1px solid #e1e4e8;
    border-radius: 8px;
    text-decoration: none;
    color: #1f2329;
    min-width: 0;
    &:hover {
      border-color: #3370ff;
      background: #f5f8ff;
    }
    strong,
    small {
      display: block;
      overflow-wrap: anywhere;
    }
    strong {
      font-size: 13px;
      font-weight: 500;
    }
    small {
      font-size: 11px;
      margin-top: 3px;
      color: #646a73;
    }
  }
}
.capability-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 7px;
  background: #edf2ff;
  color: #3370ff;
  font-size: 12px;
  font-weight: 600;
}
.capability-arrow {
  margin-left: auto;
  color: #8f959e;
}
.assistant-details {
  font-size: 12px;
  line-height: 1.7;
  color: #646a73;
  summary {
    cursor: pointer;
    font-weight: 500;
    color: #1f2329;
  }
  p {
    margin: 8px 0 0;
  }
  .report-controls {
    margin-top: 10px;
  }
}
.help-card {
  display: block;
}
.assistant-conversation {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  min-width: 0;
  min-height: 0;
  background: #fff;
}
.conversation-toolbar {
  display: flex;
  flex: none;
  align-items: center;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 10px;
  padding: 15px 20px;
  border-bottom: 1px solid #eef0f2;
}
.conversation-title {
  display: flex;
  align-items: center;
  gap: 10px;
  strong {
    font-size: 14px;
  }
}
.conversation-state,
.chart-type {
  font-size: 11px;
  padding: 3px 7px;
  border-radius: 5px;
  background: #f0f3f7;
  color: #646a73;
}
.conversation-tools {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  :deep(.ed-button) {
    margin: 0;
  }
}
.muted {
  font-size: 12px;
  color: #646a73;
  line-height: 1.6;
  margin: 3px 0;
  overflow-wrap: anywhere;
}
.report-messages,
.history-panel {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 18px 22px;
  overscroll-behavior: contain;
}
.empty {
  text-align: center;
  padding: 56px 12px 24px;
  color: #646a73;
  .empty-icon {
    margin: 0 auto 16px;
    width: 52px;
    height: 52px;
    font-size: 27px;
  }
  strong {
    font-size: 18px;
    color: #1f2329;
  }
  p {
    margin: 10px auto;
    max-width: 420px;
    line-height: 1.7;
  }
}
.message {
  margin: 0 24px 14px 0;
  padding: 14px 16px;
  border-radius: 10px;
  background: #f5f6f8;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font-size: 14px;
  line-height: 1.7;
  > .muted {
    display: block;
    margin-bottom: 4px;
  }
  small.muted {
    margin-top: 6px;
    font-size: 11px;
  }
}
.message.user {
  margin: 0 0 14px 36px;
  background: #eaf0ff;
}
.proposal {
  border: 1px solid #dee0e3;
  border-radius: 10px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  overflow-wrap: anywhere;
  margin-bottom: 12px;
}
.proposal-heading {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.section-kicker {
  font-size: 11px;
  color: #3370ff;
  font-weight: 600;
}
.chart-plan {
  padding: 12px;
  border: 1px solid #e7e9ec;
  border-radius: 8px;
}
.chart-plan-title {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  font-weight: 500;
}
.proposal-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding-top: 4px;
}
.proposal-actions :deep(.ed-select) {
  flex: 1;
  min-width: 120px;
}
.history-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 0;
  border-bottom: 1px solid #eef0f2;
}
.formula {
  display: block;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
  margin: 4px 0;
}
.result-table {
  overflow-x: auto;
  margin: 8px 0;
}
.result-table table {
  border-collapse: collapse;
  width: 100%;
  font-size: 12px;
}
.result-table th,
.result-table td {
  border: 1px solid #dee0e3;
  padding: 6px 8px;
  text-align: left;
}
.result-table th {
  background: #f6f7f9;
}
.assistant-composer {
  flex: none;
  padding: 14px 20px 18px;
  border-top: 1px solid #eef0f2;
  background: #fff;
}
.report-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 10px;
  flex-wrap: wrap;
}
.keyboard-hint {
  margin-right: auto;
  font-size: 11px;
  color: #8f959e;
}
.error {
  color: #d9363e;
  font-size: 13px;
}
.conversation-error {
  margin: 0;
  padding: 8px 20px;
  background: #fff1f0;
  flex: none;
  overflow-wrap: anywhere;
  max-height: 100px;
  overflow: auto;
}
.assistant-specialist {
  height: 100%;
  min-height: 0;
  overflow: auto;
  padding: 20px 24px;
}
@media (max-width: 720px) {
  .report-assistant {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: minmax(0, 35%) minmax(0, 1fr);
  }
  .assistant-sidebar {
    padding: 12px;
    border-right: 0;
    border-bottom: 1px solid #dee0e3;
  }
  .sidebar-intro {
    margin-bottom: 10px;
  }
  .assistant-card {
    padding: 12px;
    margin-bottom: 8px;
  }
  .conversation-toolbar,
  .assistant-composer {
    padding: 10px 12px;
  }
  .report-messages,
  .history-panel {
    padding: 12px;
  }
  .message {
    margin-right: 0;
  }
  .message.user {
    margin-left: 16px;
  }
}
</style>
