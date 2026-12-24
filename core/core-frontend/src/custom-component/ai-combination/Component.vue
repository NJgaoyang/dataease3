<script setup lang="ts">
import { ref, watch, onBeforeUnmount, computed } from 'vue'
import { isMobileClient } from '@/utils/utils'
import { captureAuthScope } from '@/utils/authSessionScope'
import { retainPolicyRuntime, policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import { useLinkStoreWithOut } from '@/store/modules/link'
import {
  queryAiReportCombination,
  exportAiReportCombination,
  drillAiReportCombination,
  type AiReportPreview,
  type AiReportCombinationResult
} from '@/api/aiConversation'

const props = defineProps<{
  element: Record<string, any>
  dvInfo: Record<string, any>
  isEdit?: boolean
  searchCount?: number
}>()
const result = ref<AiReportCombinationResult>()
const title = ref('')
const error = ref('')
const busy = ref(false)
const exporting = ref(false)
const selectedKey = ref<string>()
const keys = ref<string[]>([])
const breakdown = ref(false)
const detail = ref<AiReportPreview>()
const detailOperand = ref<number>()
const linkStore = useLinkStoreWithOut()
let releasePolicy: (() => void) | undefined
let sequence = 0
let controller: AbortController | undefined
const draft = computed(() => !!props.isEdit || Number(props.dvInfo?.status) === 0)
const reset = () => {
  detail.value = undefined
  detailOperand.value = undefined
  exporting.value = false
  selectedKey.value = undefined
  keys.value = []
  breakdown.value = false
  sequence++
  controller?.abort()
  controller = undefined
  result.value = undefined
  title.value = ''
  error.value = ''
  busy.value = false
}
watch(
  () => [
    props.dvInfo?.id,
    props.element?.id,
    draft.value,
    props.element?.propValue,
    props.searchCount
  ],
  reset,
  { deep: true, flush: 'sync' }
)
const query = async (key?: string) => {
  if (
    busy.value ||
    exporting.value ||
    !props.dvInfo?.id ||
    !props.element?.id ||
    policyRuntimeBlocked()
  )
    return
  if (linkStore.getLinkToken) {
    reset()
    error.value = '分享访客不支持组合指标查询。'
    return
  }
  releasePolicy ??= retainPolicyRuntime(reset, () => !draft.value)
  if (policyRuntimeBlocked()) return
  const priorKeys = keys.value
  reset()
  if (key !== undefined) {
    keys.value = priorKeys
    selectedKey.value = key
  }
  const identity = captureAuthScope()
  const epoch = sequence
  const request = new AbortController()
  controller = request
  busy.value = true
  try {
    const response = await queryAiReportCombination(
      String(props.dvInfo.id),
      String(props.element.id),
      draft.value,
      request.signal,
      key
    )
    if (epoch === sequence && identity() && !request.signal.aborted) {
      title.value = response.title
      result.value = response.result
      if (key === undefined)
        keys.value = response.result.rows.flatMap(row => (row.key === null ? [] : [row.key]))
      breakdown.value = key !== undefined
    }
  } catch {
    if (epoch === sequence && identity() && !request.signal.aborted) {
      keys.value = []
      selectedKey.value = undefined
      error.value = '无法查询。请先保存组件，并确认当前用户具有 AI 入口和全部数据集使用权限。'
    }
  } finally {
    if (epoch === sequence) busy.value = false
  }
}
const download = async () => {
  if (
    isMobileClient() ||
    draft.value ||
    busy.value ||
    exporting.value ||
    !result.value ||
    policyRuntimeBlocked() ||
    linkStore.getLinkToken
  )
    return
  const identity = captureAuthScope()
  const epoch = sequence
  const request = new AbortController()
  controller = request
  exporting.value = true
  error.value = ''
  try {
    const file = await exportAiReportCombination(
      String(props.dvInfo.id),
      String(props.element.id),
      request.signal,
      selectedKey.value
    )
    if (epoch !== sequence || !identity() || request.signal.aborted || policyRuntimeBlocked())
      return
    if (!(file instanceof Blob) || !file.type.includes('spreadsheetml'))
      throw new Error('invalid export')
    const url = URL.createObjectURL(file)
    const link = document.createElement('a')
    link.href = url
    link.download = 'combination.xlsx'
    try {
      link.click()
    } finally {
      URL.revokeObjectURL(url)
    }
  } catch {
    if (epoch === sequence && identity() && !request.signal.aborted)
      error.value = '导出失败，请确认已发布且具有仪表板及全部数据集的导出权限。'
  } finally {
    if (epoch === sequence) exporting.value = false
  }
}
const drill = async (index: number) => {
  const key = selectedKey.value
  if (
    draft.value ||
    key === undefined ||
    !result.value ||
    busy.value ||
    exporting.value ||
    policyRuntimeBlocked() ||
    linkStore.getLinkToken
  )
    return
  const identity = captureAuthScope()
  const epoch = sequence
  const request = new AbortController()
  controller = request
  detail.value = undefined
  detailOperand.value = index
  busy.value = true
  error.value = ''
  try {
    const response = await drillAiReportCombination(
      String(props.dvInfo.id),
      String(props.element.id),
      key,
      index,
      request.signal
    )
    if (epoch === sequence && identity() && !request.signal.aborted && !policyRuntimeBlocked())
      detail.value = response
  } catch {
    if (epoch === sequence && identity() && !request.signal.aborted)
      error.value =
        '无法查看底层明细。需要仪表板明细导出权及全部数据集导出权，且指标必须是原始字段。'
  } finally {
    if (epoch === sequence) busy.value = false
  }
}
const selectGroup = (key: string | undefined) => {
  void query(key || undefined)
}
onBeforeUnmount(() => {
  releasePolicy?.()
  reset()
})
</script>

<template>
  <section class="combination-component">
    <div class="heading">
      <strong>{{ title || element.name || '组合指标' }}</strong>
      <div>
        <el-button v-if="!busy && !exporting" size="small" text @click.stop="query()"
          >查询最新数据</el-button
        >
        <el-button v-else size="small" text @click.stop="reset">取消</el-button>
        <el-button
          v-if="!draft && result && !isMobileClient()"
          size="small"
          text
          :disabled="busy || exporting"
          @click.stop="download"
          >导出 Excel</el-button
        >
      </div>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <el-select
      v-if="keys.length"
      :model-value="selectedKey"
      clearable
      filterable
      placeholder="选择分组筛选"
      :disabled="busy || exporting"
      @change="selectGroup"
      @click.stop
    >
      <el-option v-for="key in keys" :key="key" :label="key" :value="key" />
    </el-select>
    <template v-if="result">
      <div v-if="!result.grouped" class="number">
        {{ result.rows[0]?.calculated ?? '不可计算' }}
      </div>
      <table v-else class="values">
        <thead>
          <tr>
            <th>分组</th>
            <th>组合指标</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in result.rows" :key="row.key">
            <td>
              <el-button
                text
                size="small"
                :disabled="busy || exporting"
                @click.stop="selectGroup(row.key ?? undefined)"
                >{{ row.key }}</el-button
              >
            </td>
            <td>{{ row.calculated ?? '不可计算' }}</td>
          </tr>
        </tbody>
      </table>
      <template v-if="breakdown && result.rows.length === 1">
        <strong>当前分组指标构成</strong>
        <table class="values">
          <tbody>
            <tr v-for="(cell, index) in result.rows[0].values" :key="index">
              <td>
                {{ ['A', 'B', 'C', 'D'][index] }} · {{ result.operands[index].operand.aggregation }}
              </td>
              <td>{{ cell.present ? cell.value ?? '空值' : '无数据' }}</td>
              <td v-if="!draft">
                <el-button
                  text
                  size="small"
                  :disabled="busy || exporting || !cell.present"
                  @click.stop="drill(index)"
                  >查看明细</el-button
                >
              </td>
            </tr>
          </tbody>
        </table>
      </template>
      <template v-if="detail">
        <strong>{{ ['A', 'B', 'C', 'D'][detailOperand ?? 0] }} 的授权明细预览</strong>
        <small
          >仅返回分组键、原指标和已配置日期字段，最多50行；{{
            detail.limitReached ? '已截断，不是完整明细。' : '不应将展示行视为新的汇总口径。'
          }}</small
        >
        <el-table :data="detail.rows" max-height="220">
          <el-table-column
            v-for="(column, index) in detail.columns"
            :key="column.id"
            :label="column.name"
            min-width="100"
          >
            <template #default="{ row }">{{ row[index] ?? 'NULL' }}</template>
          </el-table-column>
        </el-table>
        <el-button text size="small" @click.stop="detail = undefined">关闭明细</el-button>
      </template>
      <small>公式：{{ result.formula }} · 独立授权查询 · 缺失值不视为零</small>
    </template>
    <p v-else-if="!error">
      {{ busy ? '正在执行独立授权查询…' : '点击查询最新数据。未保存的配置不会用于查询。' }}
    </p>
  </section>
</template>

<style scoped>
.combination-component {
  display: flex;
  width: 100%;
  height: 100%;
  padding: 12px;
  overflow: auto;
  color: inherit;
  box-sizing: border-box;
  flex-direction: column;
  gap: 10px;
}

.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.number {
  font-size: 26px;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.values {
  width: 100%;
  border-collapse: collapse;
}

.values th,
.values td {
  padding: 6px;
  text-align: left;
  border-bottom: 1px solid #dedede;
  overflow-wrap: anywhere;
}

small {
  opacity: 0.8;
}
</style>
