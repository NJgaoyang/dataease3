<script setup lang="ts">
import { ref, watch, onBeforeUnmount, computed } from 'vue'
import { captureAuthScope } from '@/utils/authSessionScope'
import { retainPolicyRuntime, policyRuntimeBlocked } from '@/config/axios/policyRuntime'
import { useLinkStoreWithOut } from '@/store/modules/link'
import { queryAiReportCombination, type AiReportCombinationResult } from '@/api/aiConversation'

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
const linkStore = useLinkStoreWithOut()
let releasePolicy: (() => void) | undefined
let sequence = 0
let controller: AbortController | undefined
const draft = computed(() => !!props.isEdit || Number(props.dvInfo?.status) === 0)
const reset = () => {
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
const query = async () => {
  if (busy.value || !props.dvInfo?.id || !props.element?.id || policyRuntimeBlocked()) return
  if (linkStore.getLinkToken) {
    reset()
    error.value = '分享访客不支持组合指标查询。'
    return
  }
  releasePolicy ??= retainPolicyRuntime(reset)
  if (policyRuntimeBlocked()) return
  reset()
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
      request.signal
    )
    if (epoch === sequence && identity() && !request.signal.aborted) {
      title.value = response.title
      result.value = response.result
    }
  } catch {
    if (epoch === sequence && identity() && !request.signal.aborted)
      error.value = '无法查询。请先保存组件，并确认当前用户具有 AI 入口和全部数据集使用权限。'
  } finally {
    if (epoch === sequence) busy.value = false
  }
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
      <el-button v-if="!busy" size="small" text @click.stop="query">查询最新数据</el-button>
      <el-button v-else size="small" text @click.stop="reset">取消</el-button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-else-if="result">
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
            <td>{{ row.key }}</td>
            <td>{{ row.calculated ?? '不可计算' }}</td>
          </tr>
        </tbody>
      </table>
      <small>公式：{{ result.formula }} · 独立授权查询 · 缺失值不视为零</small>
    </template>
    <p v-else>
      {{ busy ? '正在执行独立授权查询…' : '点击查询最新数据。未保存的配置不会用于查询。' }}
    </p>
  </section>
</template>

<style scoped>
.combination-component {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px;
  overflow: auto;
  width: 100%;
  height: 100%;
  box-sizing: border-box;
  color: inherit;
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
  border-collapse: collapse;
  width: 100%;
}
.values th,
.values td {
  padding: 6px;
  border-bottom: 1px solid #dedede;
  text-align: left;
  overflow-wrap: anywhere;
}
small {
  opacity: 0.8;
}
</style>
