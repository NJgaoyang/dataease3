<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import {
  compareAiReport,
  combineAiReport,
  stageAiReportCombination,
  type AiReportEditorPatch,
  type AiReportCombinationResult,
  groupCompareAiReport,
  type AiReportGroupComparison,
  type AiReportGroupOperation,
  getAiReportComparisonFields,
  type AiConversationResource,
  type AiReportComparison,
  type AiReportComparisonField,
  type AiReportOperand
} from '@/api/aiConversation'
import { reportAppearance } from './reportDraft'
import { dvMainStoreWithOut } from '@/store/modules/data-visualization/dvMain'
import { snapshotStoreWithOut } from '@/store/modules/data-visualization/snapshot'
import {
  applyCombinationEdit,
  combinationSignature,
  editableCombinations
} from './reportCombinationEdit'
import AiReportNativeCombination from './AiReportNativeCombination.vue'
import { useReportCombinationI18n } from './reportCombinationI18n'
import { captureAuthScope } from '@/utils/authSessionScope'
import { retainPolicyRuntime, policyRuntimeBlocked } from '@/config/axios/policyRuntime'

const props = defineProps<{ datasets: AiConversationResource[]; targetId?: string }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'append', patch: AiReportEditorPatch): void }>()
const identity = captureAuthScope()
const { t } = useReportCombinationI18n()
const canvas = dvMainStoreWithOut()
const editing = ref('')
const updated = ref(false)
let signature = ''
const existing = computed(() =>
  props.targetId && String(canvas.dvInfo.id) === props.targetId && canvas.dvInfo.type === 'dashboard'
    ? editableCombinations(canvas.componentData)
    : []
)
let releasePolicy: (() => void) | undefined
const initial = (): AiReportOperand => ({ datasetId: '', fieldId: '', aggregation: 'sum' })
const operands = reactive([initial(), initial(), initial(), initial()])
const choices = ref<AiReportComparisonField[][]>([[], [], [], []])
const loading = ref([false, false, false, false])
const fieldRequests: (AbortController | undefined)[] = []
const comparable = ref(false)
const grouped = ref(false)
const keys = ref(['', '', '', ''])
const combination = ref(false)
const operandCount = ref(3)
const formula = ref('(A - B) / C * 100')
const activeOperands = computed(() => operands.slice(0, combination.value ? operandCount.value : 2))
const aliases = ['A', 'B', 'C', 'D']
const combinedResult = ref<AiReportCombinationResult>()
const componentTitle = ref('组合指标')
const formulaValid = computed(() => {
  if (!/^[A-D0-9.()+*/ -]{1,256}$/.test(formula.value)) return false
  const names = new Set(formula.value.match(/[A-D]/g) || [])
  return (
    names.size === operandCount.value &&
    aliases.slice(0, operandCount.value).every(name => names.has(name))
  )
})
const operation = ref<AiReportGroupOperation>('difference')
const groupedResult = ref<AiReportGroupComparison>()
const keyFields = (index: number) =>
  choices.value[index].filter(
    field =>
      !field.calculated &&
      [0, 2, 3, 5].includes(field.deType) &&
      field.id !== operands[index].fieldId
  )
const mappingValid = computed(() => {
  const selected = activeOperands.value.map((_, index) =>
    keyFields(index).find(field => field.id === keys.value[index])
  )
  return selected.every(field => !!field && field.deType === selected[0]?.deType)
})
const operations: { value: AiReportGroupOperation; label: string }[] = [
  { value: 'difference', label: '当前 − 基准' },
  { value: 'sum', label: '当前 + 基准' },
  { value: 'product', label: '当前 × 基准' },
  { value: 'ratio', label: '当前 ÷ 基准' },
  { value: 'percent', label: '增长率 (%)' }
]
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
  activeOperands.value.every(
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
  updated.value = false
  query?.abort()
  query = undefined
  busy.value = false
  result.value = undefined
  groupedResult.value = undefined
  combinedResult.value = undefined
  error.value = ''
}
for (const index of [0, 1, 2, 3]) {
  watch(
    () => operands[index].datasetId,
    async id => {
      fieldRequests[index]?.abort()
      choices.value[index] = []
      keys.value[index] = ''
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
    },
    { flush: 'sync' }
  )
}
const loadCombination = (id: string) => {
  if (!identity() || busy.value || policyRuntimeBlocked()) return
  const item = existing.value.find(candidate => String(candidate.id) === id)
  if (id && !item) return
  invalidate()
  editing.value = id
  signature = item ? combinationSignature(item) : ''
  const definition = item?.propValue
  componentTitle.value = item?.name ?? '组合指标'
  combination.value = true
  operandCount.value = definition?.operands.length ?? 3
  grouped.value = definition?.grouped ?? false
  formula.value = definition?.formula ?? '(A - B) / C * 100'
  operands.forEach((operand, index) => {
    const selected = definition?.operands[index]
    const source = selected?.operand ?? initial()
    operand.datasetId = source.datasetId
    operand.aggregation = source.aggregation
    operand.fieldId = source.fieldId
    operand.dateField = source.dateField ?? undefined
    operand.from = source.from ?? undefined
    operand.until = source.until ?? undefined
    keys.value[index] = selected?.key ?? ''
  })
  comparable.value = false
}
watch(
  [operands, keys, grouped, operation, combination, operandCount, formula],
  () => {
    comparable.value = false
    invalidate()
  },
  { deep: true, flush: 'sync' }
)
watch(comparable, invalidate, { flush: 'sync' })
const normalized = (operand: AiReportOperand): AiReportOperand => ({
  datasetId: operand.datasetId,
  fieldId: operand.fieldId,
  aggregation: operand.aggregation,
  ...(operand.dateField
    ? { dateField: operand.dateField, from: operand.from, until: operand.until }
    : {})
})
const run = async () => {
  if (!identity() || policyRuntimeBlocked()) return
  releasePolicy ??= retainPolicyRuntime(invalidate)
  if (policyRuntimeBlocked()) return
  if (
    busy.value ||
    !valid.value ||
    (grouped.value && (!mappingValid.value || !comparable.value)) ||
    (combination.value && (!comparable.value || !formulaValid.value)) ||
    loading.value.some(Boolean) ||
    !identity()
  )
    return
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
          type: grouped.value ? 'bar' : 'indicator',
          title: '汇总指标',
          dimensions: grouped.value ? [keys.value[0]] : [],
          metrics: [{ fieldId: operands[0].fieldId, aggregation: operands[0].aggregation }]
        }
      ]
    }).appearances[0]
    if (combination.value) {
      const value = await combineAiReport(
        activeOperands.value.map((operand, index) => ({
          operand: normalized(operand),
          ...(grouped.value ? { key: keys.value[index] } : {})
        })),
        grouped.value,
        comparable.value,
        formula.value,
        appearance,
        controller.signal
      )
      if (current === epoch && identity() && !controller.signal.aborted)
        combinedResult.value = value
    } else if (grouped.value) {
      const value = await groupCompareAiReport(
        normalized(operands[0]),
        normalized(operands[1]),
        keys.value[0],
        keys.value[1],
        comparable.value,
        operation.value,
        appearance,
        controller.signal
      )
      if (current === epoch && identity() && !controller.signal.aborted) groupedResult.value = value
    } else {
      const value = await compareAiReport(
        normalized(operands[0]),
        normalized(operands[1]),
        comparable.value,
        appearance,
        controller.signal
      )
      if (current === epoch && identity() && !controller.signal.aborted) result.value = value
    }
  } catch {
    if (current === epoch && identity() && !controller.signal.aborted)
      error.value = '查询未完成：请检查字段、日期范围、权限或查询并发限制。没有返回部分结果。'
  } finally {
    if (current === epoch) busy.value = false
  }
}
const stage = async (replace = false) => {
  const result = combinedResult.value
  const target = props.targetId
  if (
    !result ||
    !target ||
    busy.value ||
    !identity() ||
    policyRuntimeBlocked() ||
    !componentTitle.value.trim()
  )
    return
  const current = epoch
  const selected = editing.value
  const expected = signature
  busy.value = true
  error.value = ''
  try {
    const patch = await stageAiReportCombination(target, componentTitle.value.trim(), {
      operands: result.operands,
      grouped: result.grouped,
      comparable: true,
      formula: result.formula
    })
    if (current !== epoch || !identity() || target !== props.targetId || policyRuntimeBlocked())
      return
    if (!replace) {
      emit('append', patch)
      return
    }
    const item = existing.value.find(value => String(value.id) === selected)
    if (!item || editing.value !== selected) throw new Error('stale')
    applyCombinationEdit(canvas.componentData, selected, expected, patch)
    signature = combinationSignature(item)
    snapshotStoreWithOut().recordSnapshotCache('calcData', selected)
    updated.value = true
  } catch {
    if (current === epoch && identity())
      error.value = replace ? t('stale') : '组合组件暂存失败，请检查仪表板权限和指标配置。'
  } finally {
    if (current === epoch) busy.value = false
  }
}
const stop = () => {
  epoch++
  query?.abort()
  busy.value = false
  combinedResult.value = undefined
  groupedResult.value = undefined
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
  releasePolicy?.()
  releasePolicy = undefined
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
      分别查询已授权指标，不关联明细、不调用大模型、不写入报表。日期结束日不包含当天。分组模式仅对齐完整汇总结果（每侧最多49组）。
    </p>
    <el-select
      v-if="existing.length"
      :model-value="editing"
      :placeholder="t('edit')"
      :disabled="busy"
      @change="loadCombination"
    >
      <el-option value="" :label="t('fresh')" />
      <el-option
        v-for="item in existing"
        :key="item.id"
        :value="String(item.id)"
        :label="t('edit') + ' · ' + item.name"
      />
    </el-select>
    <el-switch
      v-model="grouped"
      active-text="按维度联合计算"
      inactive-text="总量对比"
      :disabled="busy"
    />
    <el-checkbox v-model="combination" :disabled="busy">自定义组合公式（2–4项指标）</el-checkbox>
    <el-select v-if="combination" v-model="operandCount" :disabled="busy" aria-label="指标数量">
      <el-option
        v-for="count in [2, 3, 4]"
        :key="count"
        :value="count"
        :label="count + ' 项指标'"
      />
    </el-select>
    <div v-for="(operand, index) in activeOperands" :key="index" class="operand">
      <strong>{{
        combination ? '指标 ' + aliases[index] : index === 0 ? '当前值 / 实际值' : '基准值 / 目标值'
      }}</strong>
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
        v-if="grouped"
        v-model="keys[index]"
        placeholder="选择对齐维度"
        filterable
        :disabled="busy || loading[index]"
      >
        <el-option
          v-for="field in keyFields(index)"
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
    <template v-if="combination">
      <el-input
        v-model="formula"
        maxlength="256"
        :disabled="busy"
        placeholder="例如 (A-B)/C*100"
        aria-label="组合指标公式"
      />
      <p class="muted">
        使用
        {{
          aliases.slice(0, operandCount).join('、')
        }}、数字、括号及加减乘除；每个选定指标都必须参与公式。 例如
        (A-B)/C*100。服务端计算，除法保留12位小数，缺失值或除零不计算。
      </p>
    </template>
    <template v-else-if="grouped">
      <el-select v-model="operation" :disabled="busy">
        <el-option
          v-for="item in operations"
          :key="item.value"
          :value="item.value"
          :label="item.label"
        />
      </el-select>
      <p class="muted">
        请确认两侧维度编码、类型、聚合粒度和指标单位符合计算规则。按精确键进行全外对齐；缺失分组不视为零。
      </p>
    </template>
    <el-checkbox v-model="comparable" :disabled="busy"
      >我已确认{{ combination ? '所有' : '两项' }}指标口径、单位、期间及所选运算可比</el-checkbox
    >
    <el-button
      type="primary"
      :loading="busy"
      :disabled="
        !valid ||
        (grouped && (!mappingValid || !comparable)) ||
        (combination && (!comparable || !formulaValid)) ||
        loading.some(Boolean)
      "
      @click="run"
      >查询并对比</el-button
    >
    <el-button v-if="busy" @click="stop">取消查询</el-button>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div v-if="combinedResult" class="result">
      <strong>组合计算 · {{ combinedResult.formula }}</strong>
      <template v-if="targetId">
        <el-input
          v-model="componentTitle"
          maxlength="80"
          :disabled="busy"
          placeholder="组合指标组件名称"
        />
        <el-button
          v-if="editing"
          :disabled="busy || !componentTitle.trim()"
          @click="stage(true)"
        >{{ t('update') }}</el-button>
        <small v-if="updated" role="status">{{ t('saved') }}</small>
        <el-button :disabled="busy || !componentTitle.trim()" @click="stage(false)"
          >追加实时组合指标组件</el-button
        >
        <small
          >仅保存公式与引用，不保存查询结果。原生保存并发布后，登录用户可按各数据集权限重新查询。</small
        >
      </template>
      <small v-for="(item, index) in combinedResult.operands" :key="index">
        {{ aliases[index] }} · {{ label(item.operand.datasetId) }} ·
        {{ choices[index].find(field => field.id === item.operand.fieldId)?.name }}（{{
          aggregationName(item.operand.aggregation)
        }}）
      </small>
      <el-table :data="combinedResult.rows" max-height="440">
        <el-table-column v-if="combinedResult.grouped" prop="key" label="维度键" min-width="130" />
        <el-table-column
          v-for="(_, index) in combinedResult.operands"
          :key="index"
          :label="aliases[index]"
          min-width="110"
        >
          <template #default="{ row }">{{
            row.values[index].present ? row.values[index].value ?? '空值' : '无数据'
          }}</template>
        </el-table-column>
        <el-table-column prop="calculated" label="计算值" min-width="140">
          <template #default="{ row }">{{ row.calculated ?? '不可计算' }}</template>
        </el-table-column>
      </el-table>
      <small
        >独立授权查询，不保证同一数据库事务快照。缺失分组不视为零；查询结果不会写入仪表板。</small
      >
      <AiReportNativeCombination
        v-if="targetId"
        :target-id="targetId"
        :datasets="datasets"
        :choices="choices"
        :result="combinedResult"
        :title="componentTitle"
        :disabled="busy"
        @append="emit('append', $event)"
      />
    </div>
    <div v-if="groupedResult" class="result">
      <strong
        >分组联合计算 ·
        {{ operations.find(item => item.value === groupedResult?.operation)?.label }}</strong
      >
      <small
        >{{ label(groupedResult.current.datasetId) }} /
        {{ label(groupedResult.baseline.datasetId) }} · 完整返回
        {{ groupedResult.rows.length }} 个对齐键</small
      >
      <el-table :data="groupedResult.rows" max-height="440">
        <el-table-column prop="key" label="维度键" min-width="130" />
        <el-table-column label="当前" min-width="110">
          <template #default="{ row }">{{
            row.currentPresent ? row.current ?? '空值' : '无该组'
          }}</template>
        </el-table-column>
        <el-table-column label="基准" min-width="110">
          <template #default="{ row }">{{
            row.baselinePresent ? row.baseline ?? '空值' : '无该组'
          }}</template>
        </el-table-column>
        <el-table-column label="计算值" min-width="120">
          <template #default="{ row }">{{ row.calculated ?? '不可计算' }}</template>
        </el-table-column>
      </el-table>
      <small
        >独立授权查询，不保证数据库同一事务快照。缺失组和空值不参与运算；除零、非正基准增长率显示不可计算。</small
      >
    </div>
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
