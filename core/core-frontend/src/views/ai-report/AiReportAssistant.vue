<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import {
  createAiReportDraft,
  closeConversation,
  getAiReportDatasets,
  openConversation,
  startConversationExecution,
  stopConversationExecution,
  type AiAssistanceResult,
  type AiConversationResource,
  type AiConversationSession
} from '@/api/aiConversation'
import { followConversation } from '@/api/aiConversationDelivery'
import { captureAuthScope } from '@/utils/authSessionScope'
import { interactiveStoreWithOut } from '@/store/modules/interactive'
import { queryTreeApi } from '@/api/visualization/dataVisualization'
import { reportAppearance } from './reportDraft'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const dataset = ref('')
const datasets = ref<AiConversationResource[]>([])
const folders = ref<{ id: string; name: string }[]>([])
const destination = ref('0')
const input = ref('')
const busy = ref(false)
const saving = ref(false)
const error = ref('')
const recovering = ref(false)
const messages = ref<{ role: 'user' | 'assistant'; text: string }[]>([])
const suggestion = ref<AiAssistanceResult>()
const saved = ref('')
let session: AiConversationSession | undefined
let execution = ''
let reader: AbortController | undefined
let generation = 0
let authCurrent = captureAuthScope()
const current = (epoch: number) => epoch === generation && authCurrent() && visible.value
const editorId = () =>
  Array.from(crypto.getRandomValues(new Uint8Array(16)), v => v.toString(16).padStart(2, '0')).join(
    ''
  )
let editor = editorId()
const reset = () => {
  generation++
  reader?.abort()
  reader = undefined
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
const load = async () => {
  dataset.value = ''
  reset()
  authCurrent = captureAuthScope()
  datasets.value = []
  folders.value = []
  destination.value = '0'
  const epoch = generation
  try {
    const [list, tree] = await Promise.all([
      getAiReportDatasets(),
      queryTreeApi({ busiFlag: 'dashboard', leaf: false, weight: 7 }).catch(() => [])
    ])
    if (!current(epoch)) return
    datasets.value = list
    if (!list.length) error.value = '当前组织没有可用于 AI 制作报表的数据集。'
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
    if (current(epoch)) error.value = 'AI 服务不可用或当前账号没有访问权限。请检查模型配置。'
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
watch(dataset, () => reset(), { flush: 'sync' })
watch(
  () => interactiveStoreWithOut().generation,
  () => {
    if (visible.value) visible.value = false
  }
)
onBeforeUnmount(reset)

const send = async () => {
  if (busy.value || saving.value || !dataset.value || !input.value.trim()) return
  const epoch = generation
  const question = input.value.trim()
  if (question.length > 4000) return
  error.value = ''
  suggestion.value = undefined
  saved.value = ''
  busy.value = true
  input.value = ''
  messages.value.push({ role: 'user', text: question }, { role: 'assistant', text: '' })
  const answer = messages.value[messages.value.length - 1]
  reader = new AbortController()
  const signal = reader.signal
  try {
    if (!session) {
      const opened = await openConversation({
        scene: 'report-create',
        resourceId: dataset.value,
        editorId: editor,
        sql: '',
        openKey: editorId()
      })
      if (!current(epoch) || signal.aborted) {
        void closeConversation(opened.sessionId).catch(() => undefined)
        return
      }
      session = opened
    }
    const owned = session
    const run = await startConversationExecution(
      owned.sessionId,
      owned.contextVersion,
      question,
      editorId()
    )
    if (!current(epoch) || signal.aborted) {
      void stopConversationExecution(owned.sessionId, run.executionId).catch(() => undefined)
      return
    }
    execution = run.executionId
    let cursor = 0
    const completed = await followConversation({
      session: owned,
      executionId: execution,
      cursor: () => cursor,
      signal,
      modelDeadline: run.deadline,
      readFirst: false,
      recovering: value => {
        if (current(epoch)) recovering.value = value
      },
      terminalReadError: error => [401, 403, 409].includes((error as any)?.response?.status),
      update: page => {
        if (!current(epoch) || signal.aborted) return
        if (
          page.sessionId !== owned.sessionId ||
          page.executionId !== run.executionId ||
          page.contextVersion !== owned.contextVersion
        )
          throw new Error('scope changed')
        for (const event of page.events) {
          if (event.sequence <= cursor) continue
          if (event.type === 'TEXT') answer.text += event.text ?? ''
          cursor = event.sequence
        }
        cursor = Math.max(cursor, page.cursor)
        if (page.status === 'COMPLETED') {
          if (page.result?.text) answer.text = page.result.text
          if (page.result?.type === 'REPORT_SUGGESTION' && page.result.reportPlan)
            suggestion.value = page.result
        } else if (page.status === 'FAILED') error.value = '生成失败，请重新提问。'
        else if (page.status === 'CANCELLED') error.value = '生成已停止。'
      }
    })
    if (!completed && current(epoch)) error.value = '连接中断，生成状态未确认，请新建对话。'
  } catch {
    if (current(epoch) && !signal.aborted)
      error.value = 'AI 生成失败或资源权限已变化，请新建对话后重试。'
  } finally {
    if (current(epoch)) {
      busy.value = false
      recovering.value = false
    }
  }
}
const stop = async () => {
  const owned = session
  const id = execution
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
const apply = async () => {
  if (
    !session ||
    !execution ||
    !suggestion.value?.reportPlan ||
    busy.value ||
    saving.value ||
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
    const created = await createAiReportDraft({
      sessionId: owned.sessionId,
      executionId: id,
      contextVersion: owned.contextVersion,
      draftVersion: owned.draftVersion,
      pid: destination.value,
      ...reportAppearance(result.reportPlan)
    })
    if (!current(epoch)) return
    const savedId = String(created)
    if (!/^[1-9][0-9]{0,18}$/.test(savedId)) throw new Error('invalid resource')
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
  <el-drawer
    v-model="visible"
    title="AI 报表助手"
    size="min(720px, 95vw)"
    append-to-body
    :close-on-click-modal="false"
  >
    <div class="report-assistant">
      <div class="report-controls">
        <el-select
          v-model="dataset"
          filterable
          placeholder="请选择授权数据集"
          :disabled="busy || saving"
        >
          <el-option v-for="item in datasets" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
        <el-button :disabled="busy || saving" @click="reset">新建对话</el-button>
      </div>
      <p class="muted">
        根据已授权数据集制作报表，不直接运行 SQL。生成后可在仪表板编辑器中预览真实数据、调整并发布。
      </p>
      <div class="report-messages" role="log" aria-live="polite">
        <div v-if="!messages.length" class="empty">
          <strong>想制作什么报表？</strong>
          <p>例如：创建销售分析仪表板，包含销售总额、区域销售排行及明细表。</p>
        </div>
        <div v-for="(message, index) in messages" :key="index" :class="['message', message.role]">
          <span class="muted">{{ message.role === 'user' ? '你' : 'AI 报表助手' }}</span>
          <div>{{ message.text || (busy ? '正在生成…' : '未生成回答') }}</div>
        </div>
        <div v-if="suggestion?.reportPlan" class="proposal">
          <strong>{{ suggestion.reportPlan.name }}</strong>
          <div
            v-for="(chart, index) in suggestion.reportPlan.charts"
            :key="index"
            class="chart-plan"
          >
            {{ index + 1 }}. {{ chart.title }} · {{ chart.type }}
          </div>
          <el-select v-model="destination" placeholder="保存目录" :disabled="saving">
            <el-option label="根目录" value="0" />
            <el-option
              v-for="folder in folders"
              :key="folder.id"
              :label="folder.name"
              :value="folder.id"
            />
          </el-select>
          <el-button type="primary" :loading="saving" :disabled="busy || saving" @click="apply">
            创建未发布草稿
          </el-button>
        </div>
        <div v-if="saved" class="proposal">
          草稿已创建，尚未发布。
          <a
            :href="'#/dashboard?resourceId=' + encodeURIComponent(saved)"
            target="_blank"
            rel="noopener"
            >打开仪表板编辑器</a
          >
        </div>
        <p v-if="error" role="alert" class="error">{{ error }}</p>
        <p v-if="recovering" class="muted">正在恢复连接…</p>
      </div>
      <el-input
        v-model="input"
        type="textarea"
        :rows="3"
        maxlength="4000"
        placeholder="描述报表需求，或继续调整生成方案…"
        :disabled="busy || saving"
        @keydown.ctrl.enter.prevent="send"
      />
      <div class="report-actions">
        <el-button v-if="busy" @click="stop">停止生成</el-button>
        <el-button
          v-else
          type="primary"
          :disabled="!dataset || !input.trim() || saving"
          @click="send"
          >发送</el-button
        >
      </div>
    </div>
  </el-drawer>
</template>

<style scoped lang="less">
.report-assistant {
  display: flex;
  flex-direction: column;
  height: 100%;
  gap: 12px;
  color: #1f2329;
}
.report-controls {
  display: flex;
  gap: 12px;
}
.report-controls :deep(.ed-select) {
  flex: 1;
}
.muted {
  font-size: 12px;
  color: #646a73;
}
.report-messages {
  flex: 1;
  min-height: 160px;
  overflow-y: auto;
  padding: 8px;
}
.empty {
  text-align: center;
  padding: 32px 8px;
  color: #646a73;
}
.message {
  margin: 12px 0;
  padding: 12px;
  border-radius: 8px;
  background: #f5f6f7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.message.user {
  margin-left: 36px;
  background: #e8f3ee;
}
.proposal {
  border: 1px solid #dee0e3;
  border-radius: 8px;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.chart-plan {
  padding: 6px 0;
  border-bottom: 1px solid #eff0f1;
}
.report-actions {
  display: flex;
  justify-content: flex-end;
}
.error {
  color: #d9363e;
  font-size: 13px;
}
</style>
