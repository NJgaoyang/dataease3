<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import {
  compareAiReport,
  getAiReportComparisonFields,
  type AiConversationResource,
  type AiReportComparison,
  type AiReportComparisonField,
  type AiReportOperand
} from '@/api/aiConversation'
import { reportAppearance } from './reportDraft'
import { captureAuthScope } from '@/utils/authSessionScope'

const props = defineProps<{ datasets: AiConversationResource[] }>()
const emit = defineEmits<{ (e: 'close'): void }>()
const identity = captureAuthScope()
const initial = (): AiReportOperand => ({ datasetId: '', fieldId: '', aggregation: 'sum' })
const operands = reactive([initial(), initial()])
const choices = ref<AiReportComparisonField[][]>([[], []])
const loading = ref([false, false])
const fieldRequests: (AbortController | undefined)[] = []
const comparable = ref(false)
const result = ref<AiReportComparison>()
const error = ref('')
const busy = ref(false)
let query: AbortController | undefined
let epoch = 0
const available = (index: number) =>
  choices.value[index].filter(
    field => operands[index].aggregation === 'count' || [2, 3].includes(field.deType)
  )
const dates = (index: number) =>
  choices.value[index].filter(field => field.deType === 1 && !field.calculated)
const valid = computed(() =>
  operands.every(
    (operand, index) =>
      props.datasets.some(item => item.id === operand.datasetId) &&
      available(index).some(field => field.id === operand.fieldId) &&
      (!operand.dateField ||
        (dates(index).some(field => field.id === operand.dateField) &&
          !!operand.from &&
          !!operand.until &&
          operand.from < operand.until))
  )
)
const invalidate = () => {
  epoch++
  query?.abort()
  query = undefined
  busy.value = false
  result.value = undefined
  error.value = ''
}
for (const index of [0, 1]) {
  watch(
    () => operands[index].datasetId,
    async id => {
      fieldRequests[index]?.abort()
      choices.value[index] = []
      operands[index].fieldId = ''
      operands[index].dateField = undefined
      operands[index].from = undefined
      operands[index].until = undefined
      loading.value[index] = false
      if (!props.datasets.some(item => item.id === id)) return
      const controller = new AbortController()
      fieldRequests[index] = controller
      loading.value[index] = true
      try {
        const fields = await getAiReportComparisonFields(id, controller.signal)
        if (identity() && !controller.signal.aborted && operands[index].datasetId === id)
          choices.value[index] = fields
      } catch {
        if (identity() && !controller.signal.aborted)
          error.value = '无法读取授权字段，请重新选择数据集。'
      } finally {
        if (fieldRequests[index] === controller) loading.value[index] = false
      }
    },
    { flush: 'sync' }
  )
  watch(
    () => operands[index].aggregation,
    () => {
      if (!available(index).some(field => field.id === operands[index].fieldId))
        operands[index].fieldId = ''
    }
  )
}
watch([operands, comparable], invalidate, { deep: true, flush: 'sync' })
const normalized = (operand: AiReportOperand): AiReportOperand => ({
  datasetId: operand.datasetId,
  fieldId: operand.fieldId,
  aggregation: operand.aggregation,
  ...(operand.dateField
    ? { dateField: operand.dateField, from: operand.from, until: operand.until }
    : {})
})
const run = async () => {
  if (busy.value || !valid.value || loading.value.some(Boolean) || !identity()) return
  invalidate()
  const current = epoch
  const controller = new AbortController()
  query = controller
  busy.value = true
  try {
    const appearance = reportAppearance({
      name: '指标对比',
      charts: [
        {
          type: 'indicator',
          title: '汇总指标',
          dimensions: [],
          metrics: [{ fieldId: operands[0].fieldId, aggregation: operands[0].aggregation }]
        }
      ]
    }).appearances[0]
    const value = await compareAiReport(
      normalized(operands[0]),
      normalized(operands[1]),
      comparable.value,
      appearance,
      controller.signal
    )
    if (current === epoch && identity() && !controller.signal.aborted) result.value = value
  } catch {
    if (current === epoch && identity() && !controller.signal.aborted)
      error.value = '查询未完成：请检查字段、日期范围、权限或查询并发限制。没有返回部分结果。'
  } finally {
    if (current === epoch) busy.value = false
  }
}
const stop = () => {
  query?.abort()
  result.value = undefined
  error.value = '已取消本次指标对比，不返回部分或迟到结果。'
}
const label = (id: string) => props.datasets.find(item => item.id === id)?.name ?? id
const aggregations = [
  { value: 'sum', label: '求和' },
  { value: 'avg', label: '平均值' },
  { value: 'min', label: '最小值' },
  { value: 'max', label: '最大值' },
  { value: 'count', label: '非空计数' }
]
const aggregationName = (value: string) =>
  aggregations.find(item => item.value === value)?.label ?? value
onBeforeUnmount(() => {
  invalidate()
  fieldRequests.forEach(controller => controller?.abort())
})
</script>

<template>
  <section class="comparison">
    <div class="comparison-header">
      <strong>跨数据集 / 跨期间指标对比</strong>
      <el-button text @click="emit('close')">返回对话</el-button>
    </div>
    <p class="muted">
      分别查询两个已授权指标，不关联明细、不调用大模型、不写入报表。日期结束日不包含当天。
    </p>
    <div v-for="(operand, index) in operands" :key="index" class="operand">
      <strong>{{ index === 0 ? '当前值 / 实际值' : '基准值 / 目标值' }}</strong>
      <el-select
        v-model="operand.datasetId"
        filterable
        placeholder="选择授权数据集"
        :disabled="busy"
      >
        <el-option v-for="item in datasets" :key="item.id" :label="item.name" :value="item.id" />
      </el-select>
      <el-select v-model="operand.aggregation" :disabled="busy">
        <el-option
          v-for="item in aggregations"
          :key="item.value"
          :value="item.value"
          :label="item.label"
        />
      </el-select>
      <el-select
        v-model="operand.fieldId"
        filterable
        placeholder="选择指标字段"
        :loading="loading[index]"
        :disabled="busy || loading[index]"
      >
        <el-option
          v-for="field in available(index)"
          :key="field.id"
          :label="field.name"
          :value="field.id"
        />
      </el-select>
      <el-select
        v-model="operand.dateField"
        clearable
        placeholder="可选：期间日期字段"
        :disabled="busy || loading[index]"
      >
        <el-option
          v-for="field in dates(index)"
          :key="field.id"
          :label="field.name"
          :value="field.id"
        />
      </el-select>
      <div v-if="operand.dateField" class="dates">
        <el-date-picker
          v-model="operand.from"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="开始日期（含）"
          :disabled="busy"
        />
        <el-date-picker
          v-model="operand.until"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="结束日期（不含）"
          :disabled="busy"
        />
      </div>
    </div>
    <el-checkbox v-model="comparable" :disabled="busy"
      >我已确认两项指标口径、单位及期间可比，计算差值和比率</el-checkbox
    >
    <el-button
      type="primary"
      :loading="busy"
      :disabled="!valid || loading.some(Boolean)"
      @click="run"
      >查询并对比</el-button
    >
    <el-button v-if="busy" @click="stop">取消查询</el-button>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div v-if="result" class="result">
      <div v-for="(value, index) in [result.current, result.baseline]" :key="index" class="operand">
        <span
          >{{ index === 0 ? '当前' : '基准' }} · {{ label(value.operand.datasetId) }} ·
          {{ value.fieldName }}（{{ aggregationName(value.operand.aggregation) }}）</span
        >
        <strong class="number">{{ value.value ?? '无数据' }}</strong>
        <small v-if="value.operand.from"
          >{{ value.operand.from }} 至 {{ value.operand.until }}（不含）</small
        >
      </div>
      <div v-if="result.comparison" class="operand">
        <strong>服务端精确核算</strong>
        <span>差值：{{ result.comparison.difference ?? '不可计算' }}</span>
        <span>比率（当前 ÷ 基准）：{{ result.comparison.ratio ?? '不可计算' }}</span>
        <span
          >增长率：{{
            result.comparison.percentChange == null
              ? '不可计算'
              : result.comparison.percentChange + '%'
          }}</span
        >
        <small
          >基准为零时不计算比率；非正基准不计算增长率。缺失值不视为零。比率最多12位小数，增长率最多8位小数。</small
        >
      </div>
      <small>两次独立查询不保证外部数据源处于同一事务快照，不代表因果关系。</small>
    </div>
  </section>
</template>

<style scoped>
.comparison {
  display: flex;
  flex-direction: column;
  gap: 12px;
  overflow-y: auto;
  min-height: 0;
}
.comparison-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.operand {
  display: flex;
  flex-direction: column;
  gap: 8px;
  border: 1px solid #dee0e3;
  padding: 12px;
  border-radius: 6px;
}
.dates {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.result {
  display: grid;
  gap: 8px;
}
.number {
  font-size: 22px;
  overflow-wrap: anywhere;
}
.muted,
small {
  color: #646a73;
}
.error {
  color: #c9372c;
}
</style>
