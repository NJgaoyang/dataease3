<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { PreviewStep } from './reportPreviewSteps'

const props = defineProps<{ steps: PreviewStep[]; disabled: boolean }>()
const emit = defineEmits<{ (e: 'retry'): void }>()
const { t } = useI18n({
  useScope: 'local',
  fallbackLocale: 'zh-CN',
  messages: {
    'zh-CN': {
      queried: '预览成功 {count}/{total}',
      running: '正在查询第 {index} 张图表',
      failed: '查询超时或繁忙，图表编号 {indices}',
      retry: '重试失败图表'
    },
    tw: {
      queried: '預覽成功 {count}/{total}',
      running: '正在查詢第 {index} 張圖表',
      failed: '查詢逾時或忙碌，圖表編號 {indices}',
      retry: '重試失敗圖表'
    },
    en: {
      queried: 'Previewed {count}/{total}',
      running: 'Querying chart {index}',
      failed: 'Timeout or busy. Chart numbers {indices}',
      retry: 'Retry failed charts'
    }
  }
})
const attempted = computed(() => props.steps.filter(step => step.status !== 'idle'))
const successes = computed(() => attempted.value.filter(step => step.status === 'succeeded').length)
const running = computed(() => props.steps.findIndex(step => step.status === 'running'))
const failed = computed(() =>
  props.steps.flatMap((step, index) => (step.status === 'failed' ? [index + 1] : []))
)
</script>

<template>
  <div v-if="attempted.length" class="preview-progress">
    <span role="status" aria-live="polite">
      {{ t('queried', { count: successes, total: attempted.length }) }}
      <span v-if="running >= 0"> · {{ t('running', { index: running + 1 }) }}</span>
      <span v-if="failed.length"> · {{ t('failed', { indices: failed.join(', ') }) }}</span>
    </span>
    <el-button
      v-if="failed.length && running < 0"
      size="small"
      :disabled="disabled"
      @click="emit('retry')"
    >
      {{ t('retry') }}
    </el-button>
  </div>
</template>

<style scoped>
.preview-progress {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin-block: 8px;
  font-size: 13px;
}
</style>
