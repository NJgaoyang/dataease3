<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { captureAuthScope } from '@/utils/authSessionScope'
import { policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import {
  getAiReportComparisonFields,
  prepareNativeCombination,
  type AiConversationResource,
  type AiNativeCombinationResult,
  type AiReportCombinationResult,
  type AiReportComparisonField,
  type AiReportEditorPatch,
  type AiReportPlan
} from '@/api/aiConversation'
import { reportAppearance } from './reportDraft'
import { commonWindow, nativeMapping } from './reportCombinationEdit'
import { useReportCombinationI18n } from './reportCombinationI18n'
import AiReportPreviewVisual from './AiReportPreviewVisual.vue'

const props = defineProps<{
  targetId: string
  title: string
  result: AiReportCombinationResult
  datasets: AiConversationResource[]
  choices: AiReportComparisonField[][]
  disabled: boolean
}>()
const emit = defineEmits<{ (e: 'append', patch: AiReportEditorPatch): void }>()
const { t } = useReportCombinationI18n()
const identity = captureAuthScope()
const aliases = ['A', 'B', 'C', 'D']
const active = ref(false)
const dataset = ref('')
const fields = ref<AiReportComparisonField[]>([])
const type = ref<'bar' | 'line'>('bar')
const mapping = ref(nativeMapping(props.result, '', []))
const selector = ref(props.result.grouped)
const breakdown = ref(false)
const confirmed = ref(false)
const staged = ref<AiNativeCombinationResult>()
const loading = ref(false)
const busy = ref(false)
const failed = ref(false)
let lookup: AbortController | undefined
let preview: AbortController | undefined
let epoch = 0
const authorized = () => identity() && !policyRuntimeBlocked()
const clear = () => {
  epoch++
  preview?.abort()
  busy.value = false
  staged.value = undefined
  failed.value = false
}
const hasDates = computed(() => !!props.result.operands[0].operand.dateField)
const distinct = computed(
  () => new Set(mapping.value.fieldIds).size === props.result.operands.length
)
const keyFields = computed(() => {
  const key = props.result.operands[0].key
  const source = props.choices[0].find(field => field.id === key)
  return fields.value.filter(
    field => field.deType === source?.deType && !mapping.value.fieldIds.includes(field.id)
  )
})
function options(index: number) {
  const item = props.result.operands[index]
  const original = props.choices[index].find(field => field.id === item.operand.fieldId)
  return fields.value.filter(
    field =>
      original &&
      (field.deType === original.deType ||
        ([2, 3].includes(field.deType) && [2, 3].includes(original.deType)))
  )
}
const ready = computed(
  () =>
    !props.disabled &&
    !loading.value &&
    !busy.value &&
    props.title.trim() &&
    confirmed.value &&
    commonWindow(props.result) &&
    props.datasets.some(item => item.id === dataset.value) &&
    mapping.value.fieldIds.every((id, i) => options(i).some(field => field.id === id)) &&
    (!props.result.grouped || keyFields.value.some(f => f.id === mapping.value.groupField)) &&
    (!hasDates.value || fields.value.some(f => f.id === mapping.value.dateField && f.deType === 1))
)
watch(
  [mapping, dataset, type, selector, breakdown, () => props.title, () => props.targetId],
  () => {
    clear()
    confirmed.value = false
  },
  { deep: true, flush: 'sync' }
)
watch(confirmed, clear, { flush: 'sync' })
watch(
  dataset,
  async id => {
    lookup?.abort()
    fields.value = []
    mapping.value = nativeMapping(props.result, '', [])
    loading.value = false
    if (!id || !authorized()) return
    const request = new AbortController()
    lookup = request
    loading.value = true
    try {
      const data = await getAiReportComparisonFields(id, request.signal)
      if (request.signal.aborted || !authorized()) return
      fields.value = data.filter(f => !f.calculated)
      mapping.value = nativeMapping(props.result, id, fields.value)
    } catch {
      if (!request.signal.aborted && authorized()) failed.value = true
    } finally {
      if (lookup === request) loading.value = false
    }
  },
  { flush: 'sync' }
)
function start() {
  active.value = true
  const id = props.result.operands[0].operand.datasetId
  if (props.result.operands.every(item => item.operand.datasetId === id)) dataset.value = id
}
async function prepare(apply: boolean) {
  const previous = staged.value
  if (!ready.value || !authorized() || (apply && !previous)) return
  clear()
  const current = epoch
  const request = new AbortController()
  preview = request
  busy.value = true
  try {
    const { operands, grouped, formula } = props.result
    const chartType = grouped ? type.value : 'indicator'
    const title = props.title.trim()
    const dimensions = grouped ? [mapping.value.groupField] : []
    const table = grouped && breakdown.value && distinct.value
    const charts: AiReportPlan['charts'] = [
      { type: chartType, title, dimensions, metrics: [{ fieldId: null, aggregation: 'formula' }] }
    ]
    if (table) {
      charts.push({
        type: 'table-normal',
        title,
        dimensions,
        metrics: operands.map((item, i) => ({
          fieldId: mapping.value.fieldIds[i],
          aggregation: item.operand.aggregation
        }))
      })
    }
    const result = await prepareNativeCombination(
      {
        canvasId: props.targetId,
        title,
        chartType,
        source: { operands, grouped, formula, comparable: true },
        mapping: {
          datasetId: dataset.value,
          fieldIds: [...mapping.value.fieldIds],
          groupField: grouped ? mapping.value.groupField : undefined,
          dateField: hasDates.value ? mapping.value.dateField : undefined,
          confirmed: confirmed.value
        },
        selector: grouped && selector.value,
        breakdown: table,
        appearances: reportAppearance({ name: title, charts }).appearances
      },
      request.signal,
      apply
    )
    if (epoch !== current || !authorized() || props.disabled) return
    if (apply) {
      if (!result.patch || previous?.expression !== result.expression)
        throw new Error('scope changed')
      emit('append', result.patch)
    } else staged.value = result
  } catch {
    if (epoch === current && authorized()) failed.value = true
  } finally {
    if (epoch === current) busy.value = false
  }
}
onBeforeUnmount(() => {
  clear()
  lookup?.abort()
})
</script>

<template>
  <el-button v-if="!active" :disabled="disabled" @click="start">{{ t('native') }}</el-button>
  <small v-else-if="!commonWindow(result)">{{ t('period') }}</small>
  <template v-else>
    <strong>{{ t('native') }}</strong>
    <small>{{ t('warning') }}</small>
    <el-select v-model="dataset" filterable clearable :placeholder="t('target')">
      <el-option v-for="item in datasets" :key="item.id" :value="item.id" :label="item.name" />
    </el-select>
    <template v-if="dataset && !loading">
      <label v-for="(item, i) in result.operands" :key="i">
        {{ aliases[i] }} · {{ choices[i].find(f => f.id === item.operand.fieldId)?.name }} →
        <el-select v-model="mapping.fieldIds[i]" filterable :placeholder="t('map')">
          <el-option v-for="f in options(i)" :key="f.id" :label="f.name" :value="f.id" />
        </el-select>
      </label>
      <el-select v-if="hasDates" v-model="mapping.dateField" filterable :placeholder="t('date')">
        <el-option
          v-for="f in fields.filter(item => item.deType === 1)"
          :key="f.id"
          :label="f.name"
          :value="f.id"
        />
      </el-select>
      <template v-if="result.grouped">
        <el-select v-model="mapping.groupField" filterable :placeholder="t('group')">
          <el-option v-for="f in keyFields" :key="f.id" :label="f.name" :value="f.id" />
        </el-select>
        <el-radio-group v-model="type">
          <el-radio-button value="bar">{{ t('bar') }}</el-radio-button>
          <el-radio-button value="line">{{ t('line') }}</el-radio-button>
        </el-radio-group>
        <el-checkbox v-if="distinct" v-model="breakdown">{{ t('table') }}</el-checkbox>
        <el-checkbox v-model="selector">{{ t('selector') }}</el-checkbox>
      </template>
      <el-checkbox v-model="confirmed">{{ t('confirm') }}</el-checkbox>
      <el-button :disabled="!ready" :loading="busy" @click="prepare(false)">{{
        t('preview')
      }}</el-button>
    </template>
    <small v-if="failed" role="alert">{{ t('failed') }}</small>
    <template v-if="staged">
      <code>{{ staged.expression }}</code>
      <AiReportPreviewVisual :preview="staged.preview" />
      <el-table :data="staged.preview.rows" max-height="240">
        <el-table-column
          v-for="(column, i) in staged.preview.columns"
          :key="column.id"
          :label="column.name"
        >
          <template #default="{ row }">{{ row[i] ?? 'NULL' }}</template>
        </el-table-column>
      </el-table>
      <small v-if="staged.preview.limitReached">{{ t('truncated') }}</small>
      <el-button type="primary" :disabled="!ready" @click="prepare(true)">{{
        t('apply')
      }}</el-button>
    </template>
  </template>
</template>
