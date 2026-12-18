<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus-secondary'
import { useJoinPlanI18n } from './joinPlanI18n'
import {
  getAiReportComparisonFields,
  listJoinPlans,
  previewJoinPlan,
  readJoinPlan,
  removeJoinPlan,
  saveJoinPlan,
  type AiJoinEntry,
  type AiReportNativeJoinResult,
  type AiConversationResource,
  type AiReportComparisonField,
  type AiReportDetailJoinSide,
  type AiReportDetailJoinResult
} from '@/api/aiConversation'
import { captureAuthScope } from '@/utils/authSessionScope'
import { retainPolicyRuntime, policyRuntimeBlocked } from '@/config/axios/policyRuntime'

const props = defineProps<{ datasets: AiConversationResource[] }>()
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'created', dataset: AiConversationResource): void
}>()
const { t } = useJoinPlanI18n()
const entries = ref<AiJoinEntry[]>([])
const selected = ref('')
const name = ref('')
const message = ref('')
const writing = ref(false)
const ticket = ref('')
const candidate = ref(false)
let active = true
let libraryEpoch = 0
const identity = captureAuthScope()
let releasePolicy: (() => void) | undefined
const sides = reactive(
  [0, 1].map(() => ({
    datasetId: '',
    key: '',
    fields: [] as string[],
    filters: [] as NonNullable<AiReportDetailJoinSide['filters']>
  }))
)
const choices = ref<AiReportComparisonField[][]>([[], []])
const loading = ref([false, false])
const mode = ref<'inner' | 'left'>('inner')
const engine = ref<'bounded' | 'native'>('bounded')
const nativeResult = ref<AiReportNativeJoinResult>()
const confirmed = ref(false)
const result = ref<AiReportDetailJoinResult>()
const busy = ref(false)
const error = ref('')
let epoch = 0
let query: AbortController | undefined
const requests: (AbortController | undefined)[] = []
const physical = (index: number) =>
  choices.value[index].filter(
    field =>
      !field.calculated &&
      (engine.value === 'native' ? [0, 2, 3] : [0, 2, 3, 5]).includes(field.deType)
  )
const filterChoices = (index: number) => physical(index)
const filterOperators = (index: number, id: string) => {
  const type = filterChoices(index).find(f => f.id === id)?.deType
  return [2, 3].includes(type ?? -1) ? ['eq', 'not_eq', 'lt', 'le', 'gt', 'ge'] : ['eq', 'not_eq']
}
const labels: Record<string, string> = {
  eq: '等于',
  not_eq: '不等于',
  lt: '小于',
  le: '小于等于',
  gt: '大于',
  ge: '大于等于'
}
const invalidate = () => {
  epoch++
  message.value = ''
  ticket.value = ''
  candidate.value = false
  query?.abort()
  query = undefined
  result.value = undefined
  nativeResult.value = undefined
  busy.value = false
  confirmed.value = false
  error.value = ''
}
for (const index of [0, 1]) {
  watch(
    () => sides[index].datasetId,
    async id => {
      requests[index]?.abort()
      choices.value[index] = []
      sides[index].key = ''
      sides[index].fields = []
      sides[index].filters = []
      loading.value[index] = false
      if (!props.datasets.some(item => item.id === id)) return
      const controller = new AbortController()
      requests[index] = controller
      loading.value[index] = true
      try {
        const fields = await getAiReportComparisonFields(id, controller.signal)
        if (identity() && !controller.signal.aborted && sides[index].datasetId === id)
          choices.value[index] = fields
      } catch {
        if (identity() && !controller.signal.aborted) error.value = '无法读取授权字段。'
      } finally {
        if (requests[index] === controller) loading.value[index] = false
      }
    },
    { flush: 'sync' }
  )
  watch(
    () => sides[index].key,
    key => {
      sides[index].fields = sides[index].fields.filter(field => field !== key)
    },
    { flush: 'sync' }
  )
}
watch([sides, mode, engine], invalidate, { deep: true, flush: 'sync' })
const ready = computed(() => {
  const types = sides.map(
    (side, index) => physical(index).find(field => field.id === side.key)?.deType
  )
  return (
    !busy.value &&
    !writing.value &&
    !loading.value.some(Boolean) &&
    confirmed.value &&
    types[0] !== undefined &&
    types[0] === types[1] &&
    sides[0].datasetId !== sides[1].datasetId &&
    sides.every(
      (side, index) =>
        props.datasets.some(item => item.id === side.datasetId) &&
        side.fields.length <= 7 &&
        side.fields.every(
          id => id !== side.key && physical(index).some(field => field.id === id)
        ) &&
        side.filters.length <= 6 &&
        side.filters.every(
          f =>
            filterChoices(index).some(field => field.id === f.fieldId) &&
            f.value.trim().length > 0 &&
            f.value.length <= 100 &&
            filterOperators(index, f.fieldId).includes(f.operator)
        )
    )
  )
})
const input = (index: number): AiReportDetailJoinSide => {
  const side = sides[index]
  return {
    datasetId: side.datasetId,
    key: side.key,
    fields: [side.key, ...side.fields],
    ...(side.filters.length ? { filters: side.filters.map(filter => ({ ...filter })) } : {})
  }
}
const run = async () => {
  if (!identity() || policyRuntimeBlocked()) return
  if (!ready.value || !identity()) return
  query?.abort()
  ticket.value = ''
  message.value = ''
  const current = ++epoch
  const controller = new AbortController()
  query = controller
  busy.value = true
  result.value = undefined
  nativeResult.value = undefined
  error.value = ''
  try {
    const response = await previewJoinPlan(
      {
        engine: engine.value,
        query: { left: input(0), right: input(1), mode: mode.value, confirmed: true }
      },
      controller.signal
    )
    if (current !== epoch || !identity() || controller.signal.aborted || policyRuntimeBlocked())
      return
    if ('limited' in response.result) nativeResult.value = response.result
    else result.value = response.result
    candidate.value = response.datasetCandidate
    ticket.value = response.ticket
  } catch {
    if (current === epoch && identity() && !controller.signal.aborted)
      error.value =
        engine.value === 'native'
          ? '数据库关联失败。仅支持同一 StarRocks 数据源、原始同类型字段和无变量的受支持数据集，请检查权限及筛选。'
          : '关联失败。请检查字段权限、键类型、空关联键，并缩小筛选范围（每侧最多49行，输出最多200行）。'
  } finally {
    if (current === epoch) busy.value = false
  }
}
const live = () => active && identity() && !policyRuntimeBlocked()
const refresh = async () => {
  const current = ++libraryEpoch
  try {
    const list = await listJoinPlans()
    if (current === libraryEpoch && live()) entries.value = list
  } catch {
    if (current === libraryEpoch && live()) error.value = t('unavailable')
  }
}
onMounted(() => {
  releasePolicy ??= retainPolicyRuntime(() => {
    invalidate()
    libraryEpoch++
    entries.value = []
    selected.value = ''
    name.value = ''
    for (const side of sides) side.datasetId = ''
  })
  if (live()) void refresh()
})
const restore = async () => {
  if (!live() || !selected.value || busy.value || writing.value) return
  invalidate()
  const current = epoch
  const id = selected.value
  writing.value = true
  try {
    const plan = await readJoinPlan(id)
    if (!live() || current !== epoch || selected.value !== id) return
    const pair = [plan.query.left, plan.query.right]
    if (pair.some(side => !props.datasets.some(item => item.id === side.datasetId)))
      throw new Error('scope changed')
    engine.value = plan.engine
    mode.value = plan.query.mode
    pair.forEach((source, i) => {
      const side = sides[i]
      side.datasetId = source.datasetId
      side.key = source.key
      side.fields = source.fields.slice(1)
      side.filters = (source.filters ?? []).map(filter => ({ ...filter }))
    })
    confirmed.value = false
    name.value = entries.value.find(entry => entry.id === id)?.name ?? ''
    message.value = t('restored')
  } catch {
    if (live()) error.value = t('unavailable')
  } finally {
    writing.value = false
  }
}
const remove = async () => {
  const id = selected.value
  if (!live() || !id || writing.value || busy.value) return
  writing.value = true
  try {
    await ElMessageBox.confirm(t('deleteConfirm'), t('remove'), { type: 'warning' })
    if (!live() || id !== selected.value) return
    await removeJoinPlan(id)
    if (!live()) return
    selected.value = ''
    await refresh()
  } catch (reason) {
    if (live() && reason !== 'cancel' && reason !== 'close') error.value = t('failed')
  } finally {
    writing.value = false
  }
}
const save = async (independent: boolean) => {
  if (!live() || !ready.value || writing.value || !ticket.value || !name.value.trim()) return
  const current = epoch
  const token = ticket.value
  const label = name.value.trim()
  writing.value = true
  try {
    await ElMessageBox.confirm(
      t(independent ? 'native' : 'personal'),
      t(independent ? 'create' : 'save'),
      { type: independent ? 'warning' : 'info' }
    )
    if (!live() || current !== epoch || token !== ticket.value || !confirmed.value) return
    ticket.value = ''
    const saved = await saveJoinPlan(token, label, independent)
    if (!live() || current !== epoch) return
    if (independent) emit('created', saved)
    else {
      selected.value = saved.id
      message.value = t('saved')
      await refresh()
    }
  } catch (reason) {
    if (live() && current === epoch && reason !== 'cancel' && reason !== 'close')
      error.value = t('failed')
  } finally {
    writing.value = false
  }
}
onBeforeUnmount(() => {
  active = false
  releasePolicy?.()
  releasePolicy = undefined
  invalidate()
  requests.forEach(controller => controller?.abort())
})
</script>

<template>
  <section class="detail-join">
    <div class="heading">
      <strong>跨数据集明细关联</strong>
      <el-button text @click="emit('close')">返回对话</el-button>
    </div>
    <div class="heading">
      <el-select
        v-model="selected"
        :placeholder="t('library')"
        :disabled="busy || writing"
        filterable
      >
        <el-option
          v-for="entry in entries"
          :key="entry.id"
          :value="entry.id"
          :label="entry.name + ' · ' + new Date(entry.createdAt).toLocaleString()"
        />
      </el-select>
      <el-button :disabled="!selected || busy || writing" @click="restore">{{
        t('load')
      }}</el-button>
      <el-button :disabled="!selected || busy || writing" @click="remove">{{
        t('remove')
      }}</el-button>
    </div>
    <el-radio-group v-model="engine" :disabled="busy || writing">
      <el-radio-button value="bounded">小规模独立查询</el-radio-button>
      <el-radio-button value="native">StarRocks 数据库 JOIN</el-radio-button>
    </el-radio-group>
    <p v-if="engine === 'bounded'">
      两个已授权数据集独立查询后按相同类型字段精确关联，不上传数据给模型、不写入报表。每侧必须完整且少于50行，输出最多200行；请先缩小筛选范围。
    </p>
    <p v-else>{{ t('hint') }}</p>
    <el-radio-group v-model="mode" :disabled="busy || writing">
      <el-radio-button value="inner">内连接 INNER JOIN</el-radio-button>
      <el-radio-button value="left">左连接 LEFT JOIN</el-radio-button>
    </el-radio-group>
    <div v-for="(side, index) in sides" :key="index" class="side">
      <strong>{{ index === 0 ? '左侧数据集' : '右侧数据集' }}</strong>
      <el-select
        v-model="side.datasetId"
        placeholder="选择授权数据集"
        filterable
        :disabled="busy || writing"
      >
        <el-option v-for="item in datasets" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
      <el-select
        v-model="side.key"
        placeholder="选择关联键"
        filterable
        :loading="loading[index]"
        :disabled="busy || writing"
      >
        <el-option
          v-for="field in physical(index)"
          :key="field.id"
          :label="field.name"
          :value="field.id"
        />
      </el-select>
      <el-select
        v-model="side.fields"
        placeholder="选择其他明细字段（可选）"
        multiple
        filterable
        :multiple-limit="7"
        :disabled="busy || writing"
      >
        <el-option
          v-for="field in physical(index).filter(f => f.id !== side.key)"
          :key="field.id"
          :label="field.name"
          :value="field.id"
        />
      </el-select>
      <div v-for="(filter, position) in side.filters" :key="position" class="side">
        <el-select
          v-model="filter.fieldId"
          placeholder="筛选字段"
          filterable
          :disabled="busy || writing"
          @change="Object.assign(filter, { operator: 'eq', value: '' })"
        >
          <el-option
            v-for="field in filterChoices(index)"
            :key="field.id"
            :label="field.name"
            :value="field.id"
          />
        </el-select>
        <div class="heading">
          <el-select v-model="filter.operator" :disabled="busy || writing" aria-label="筛选条件">
            <el-option
              v-for="op in filterOperators(index, filter.fieldId)"
              :key="op"
              :label="labels[op]"
              :value="op"
            />
          </el-select>
          <el-input
            v-model="filter.value"
            maxlength="100"
            :disabled="busy || writing"
            placeholder="筛选值"
          />
          <el-button text :disabled="busy || writing" @click="side.filters.splice(position, 1)">
            {{ t('remove') }}
          </el-button>
        </div>
      </div>
      <el-button
        text
        :disabled="busy || writing || side.filters.length >= 6 || !side.datasetId"
        @click="side.filters.push({ fieldId: '', operator: 'eq', value: '' })"
      >
        {{ t('filter') }} ({{ side.filters.length }}/6)
      </el-button>
    </div>
    <el-checkbox v-model="confirmed" :disabled="busy || writing"
      >我已确认关联字段含义一致，允许按匹配行重复展开</el-checkbox
    >
    <p v-if="engine === 'bounded'">
      文字区分大小写与空格，数值按十进制精确比较；原生明细查询无法区分的空键将拒绝关联。独立查询不保证共享数据库事务快照。
    </p>
    <p v-else>
      按数据库自身等值规则关联；NULL
      不匹配。无需先将每侧限制在49行内。仅支持物理文本、数值字段，且字段原始类型一致。
    </p>
    <div class="heading">
      <el-button type="primary" :disabled="!ready" :loading="busy" @click="run"
        >查询并关联</el-button
      >
      <el-button v-if="busy" @click="invalidate">取消</el-button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="message" role="status">{{ message }}</p>
    <div v-if="ticket" class="side">
      <el-input v-model="name" :placeholder="t('name')" maxlength="80" :disabled="writing" />
      <div class="heading">
        <el-button :disabled="!ready || !name.trim()" @click="save(false)">
          {{ t('save') }}
        </el-button>
        <el-button
          v-if="candidate"
          type="primary"
          :disabled="!ready || !name.trim()"
          @click="save(true)"
        >
          {{ t('create') }}
        </el-button>
      </div>
    </div>
    <template v-if="nativeResult">
      <strong>数据库关联预览 {{ nativeResult.rows.length }} 行</strong>
      <p v-if="nativeResult.limited">
        结果超过200行，仅展示无排序保证的预览子集，不能用来计算完整汇总。
      </p>
      <el-table :data="nativeResult.rows" max-height="440">
        <el-table-column
          v-for="(column, index) in nativeResult.leftColumns"
          :key="'nl' + column.id"
          :label="'左 · ' + column.name"
          min-width="110"
        >
          <template #default="{ row }">{{ row[index] ?? 'NULL' }}</template>
        </el-table-column>
        <el-table-column
          v-for="(column, index) in nativeResult.rightColumns"
          :key="'nr' + column.id"
          :label="'右 · ' + column.name"
          min-width="110"
        >
          <template #default="{ row }">{{
            row[nativeResult.leftColumns.length + index] ?? 'NULL'
          }}</template>
        </el-table-column>
      </el-table>
    </template>
    <template v-if="result">
      <strong
        >左侧 {{ result.leftRows }} 行 · 右侧 {{ result.rightRows }} 行 · 关联结果
        {{ result.rows.length }} 行</strong
      >
      <el-table :data="result.rows" max-height="440">
        <el-table-column label="匹配" width="75">
          <template #default="{ row }">{{ row.matched ? '是' : '否' }}</template>
        </el-table-column>
        <el-table-column
          v-for="(column, index) in result.leftColumns"
          :key="'l' + column.fieldId"
          :label="'左 · ' + column.name"
          min-width="110"
        >
          <template #default="{ row }">{{ row.left[index] ?? 'NULL' }}</template>
        </el-table-column>
        <el-table-column
          v-for="(column, index) in result.rightColumns"
          :key="'r' + column.fieldId"
          :label="'右 · ' + column.name"
          min-width="110"
        >
          <template #default="{ row }">{{
            row.matched ? row.right[index] ?? 'NULL' : '未匹配'
          }}</template>
        </el-table-column>
      </el-table>
    </template>
  </section>
</template>

<style scoped>
.detail-join {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.side {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px;
  border: 1px solid #dee0e3;
  border-radius: 6px;
}
.detail-join p {
  margin: 0;
  font-size: 12px;
  color: #646a73;
  line-height: 1.6;
}
</style>
