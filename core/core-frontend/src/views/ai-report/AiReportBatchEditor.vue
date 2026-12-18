<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus-secondary'
import { captureAuthScope } from '@/utils/authSessionScope'
import { policyRuntimeBlocked, retainPolicyRuntime } from '@/config/axios/policyRuntime'
import {
  batchLimit,
  batchTargets,
  type BatchCanvas,
  type BatchEdit,
  type BatchMode,
  type BatchTarget
} from './batchReport'
import { batchRun, type BatchReview } from './runBatchReport'

const props = defineProps<{
  disabled: boolean
  readCanvas: () => BatchCanvas
  applyBatch: (edits: BatchEdit[]) => boolean
}>()
const { t } = useI18n({
  useScope: 'local',
  fallbackLocale: 'en',
  messages: {
    'zh-CN': {
      title: '批量修改图表',
      rename: '只改标题',
      extend: '追加指标',
      replace: '替换独立图表',
      hint: '可选 1–8 张图表，含分组和页签。每张图按已保存的配置单独规划，保留原位置和 ID。请先保存需要保留的手工改动。',
      warn: '替换会重建所选图表的字段、筛选、钻取和样式。有关联的图表仅允许改标题或在兼容时追加指标。',
      pick: '选择要修改的图表',
      prompt: '输入对所选图表的共同要求',
      plan: '逐图生成并核对',
      confirm: '已核对修改范围及计算口径，同意应用到草稿',
      review: '确认应用，可撤销',
      cancel: '取消',
      back: '重新选择',
      error: '操作未完成。请核对图表、字段、权限和当前画布版本后重试。',
      undo: '暂时无法保留可撤销快照，请稍后重试或缩小修改范围。',
      sample:
        '方案查询样本，最多展示 5 行。追加指标时会保留原图筛选和样式，最终数值以保存后查询为准。',
      done: '已更新未保存的图表。可以整体撤销，计算字段保存后生效。'
    },
    tw: {
      title: '批次修改圖表',
      rename: '只改標題',
      extend: '追加指標',
      replace: '替換獨立圖表',
      hint: '可選 1–8 張圖表，含群組和頁籤。每張圖依已儲存的設定個別規劃，保留位置和 ID。請先儲存需要保留的手動變更。',
      warn: '替換會重建所選圖表的欄位、篩選、鑽取及樣式。有關聯的圖表只允許改標題或在相容時追加指標。',
      pick: '選擇要修改的圖表',
      prompt: '輸入對所選圖表的共同要求',
      plan: '逐圖產生並核對',
      confirm: '已核對修改範圍和計算方式，同意套用至草稿',
      review: '確認套用，可復原',
      cancel: '取消',
      back: '重新選擇',
      error: '操作未完成。請核對圖表、欄位、權限和目前畫布版本後重試。',
      undo: '暫時無法保留復原快照，請稍後重試或縮小修改範圍。',
      sample:
        '方案查詢樣本，最多顯示 5 列。追加指標會保留原圖篩選和樣式，最終數值以儲存後查詢為準。',
      done: '已更新未儲存的圖表。可以整體復原，計算欄位儲存後生效。'
    },
    en: {
      title: 'Edit multiple charts',
      rename: 'Titles only',
      extend: 'Add measures',
      replace: 'Replace independent charts',
      hint: 'Choose 1–8 charts, including groups and tabs. Each plan uses the saved chart and retains its position and ID. Save manual edits first.',
      warn: 'Replacement rebuilds fields, filters, drill paths and styles. Linked charts only allow renaming or compatible metric additions.',
      pick: 'Select charts',
      prompt: 'Describe the change for every selected chart',
      plan: 'Generate and check each chart',
      confirm: 'I reviewed the scope and formulas and agree to apply the changes to my draft',
      review: 'Apply with undo',
      cancel: 'Cancel',
      back: 'Change selection',
      error: 'Check the charts, fields, permissions and current canvas version, then retry.',
      undo: 'Cannot retain undo history. Retry later or reduce the scope.',
      sample:
        'Up to 5 proposed rows. Adding measures retains current filters and styles. Verify results after saving.',
      done: 'Draft updated. You can undo this batch. Save to use new calculations.'
    }
  }
})

const visible = ref(false)
const modes: BatchMode[] = ['rename', 'extend', 'replace']
const mode = ref<BatchMode>('rename')
const targets = shallowRef<BatchTarget[]>([])
const choices = computed(() => targets.value.filter(target => target.modes.includes(mode.value)))
const selected = ref<string[]>([])
const prompt = ref('')
const busy = ref(false)
const progress = ref('')
const error = ref('')
const confirmed = ref(false)
const reviews = shallowRef<BatchReview[]>([])
let job: ReturnType<typeof batchRun> | undefined
let release: (() => void) | undefined
const clear = () => {
  job?.close()
  job = undefined
  reviews.value = []
  confirmed.value = false
  busy.value = false
  progress.value = ''
  error.value = ''
}
const close = () => {
  visible.value = false
  clear()
  release?.()
  release = undefined
  selected.value = []
  targets.value = []
  prompt.value = ''
}
watch(
  mode,
  () => {
    selected.value = []
  },
  { flush: 'sync' }
)
watch(
  () => props.disabled,
  value => {
    if (value) close()
  }
)
onBeforeUnmount(close)
const open = () => {
  if (props.disabled || policyRuntimeBlocked()) return
  try {
    mode.value = 'rename'
    targets.value = batchTargets(props.readCanvas())
    if (!targets.value.length) throw Error('no charts')
    visible.value = true
    release = retainPolicyRuntime(close)
  } catch {
    close()
    ElMessage.warning(t('error'))
  }
}
const generate = async () => {
  const ids = [...selected.value]
  const text = prompt.value.trim()
  if (!text || !ids.length || ids.length > batchLimit || busy.value || props.disabled) return
  clear()
  const owner = captureAuthScope()
  let current: ReturnType<typeof batchRun> | undefined
  busy.value = true
  try {
    const id = props.readCanvas().target
    current = job = batchRun(
      id,
      owner,
      () =>
        visible.value &&
        !props.disabled &&
        !policyRuntimeBlocked() &&
        props.readCanvas().target === id
    )
    const result: BatchReview[] = []
    for (const chartId of ids) {
      const target = choices.value.find(chart => chart.id === chartId)
      if (!target) throw Error('chart unavailable')
      progress.value = result.length + 1 + ' / ' + ids.length + ' · ' + target.title
      result.push(await current.planOne({ target, mode: mode.value }, text))
      current.guard()
    }
    reviews.value = result
    busy.value = false
    progress.value = ''
  } catch {
    if (current === job && visible.value) {
      clear()
      error.value = t('error')
    }
  }
}
const apply = async () => {
  const current = job
  if (!current || !confirmed.value || busy.value || !reviews.value.length) return
  busy.value = true
  try {
    const edits = await current.prepare(reviews.value)
    current.guard()
    if (!props.applyBatch(edits)) {
      clear()
      error.value = t('undo')
      return
    }
    close()
    ElMessage.success(t('done'))
  } catch {
    if (current === job && visible.value) {
      clear()
      error.value = t('error')
    }
  }
}
</script>

<template>
  <el-button :disabled="disabled" plain @click="open">{{ t('title') }}</el-button>
  <el-dialog
    v-model="visible"
    :title="t('title')"
    width="min(760px, 94vw)"
    append-to-body
    :close-on-click-modal="false"
    @close="close"
  >
    <div class="batch-editor">
      <p>{{ t('hint') }}</p>
      <el-radio-group v-model="mode" :disabled="busy || !!reviews.length">
        <el-radio-button v-for="value in modes" :key="value" :label="value" :value="value">
          {{ t(value) }}
        </el-radio-button>
      </el-radio-group>
      <p v-if="mode === 'replace'">{{ t('warn') }}</p>
      <el-select
        v-model="selected"
        multiple
        filterable
        :multiple-limit="batchLimit"
        :disabled="busy || !!reviews.length"
        :placeholder="t('pick')"
      >
        <el-option
          v-for="target in choices"
          :key="target.id"
          :value="target.id"
          :label="target.path + target.title + ' · ' + target.type + ' #' + target.id"
        />
      </el-select>
      <el-input
        v-model="prompt"
        type="textarea"
        :rows="2"
        :disabled="busy || !!reviews.length"
        :maxlength="3000"
        :placeholder="t('prompt')"
      />
      <p role="status" v-if="progress">{{ progress }}</p>
      <p role="alert" v-if="error">{{ error }}</p>
      <article v-for="row in reviews" :key="row.target.id">
        <strong>{{ row.target.path + row.target.title }} · {{ row.target.type }}</strong>
        <span v-if="row.mode !== 'extend'">
          → {{ row.chart.title }} {{ row.mode === 'replace' ? '· ' + row.nativeType : '' }}
        </span>
        <p v-for="formula in row.formulas" :key="formula">{{ formula }}</p>
        <p v-if="row.conditions.length">{{ row.conditions.join(' · ') }}</p>
        <template v-if="row.preview">
          <p>{{ t('sample') }}</p>
          <table>
            <thead>
              <tr>
                <th v-for="(col, i) in row.preview.columns" :key="i">
                  {{ col.name }} {{ col.metric ? col.aggregation : '' }}
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(record, i) in row.preview.rows.slice(0, 5)" :key="i">
                <td v-for="(cell, j) in record" :key="j">{{ cell ?? '—' }}</td>
              </tr>
            </tbody>
          </table>
        </template>
      </article>
      <el-checkbox v-if="reviews.length" v-model="confirmed" :disabled="busy">
        {{ t('confirm') }}
      </el-checkbox>
    </div>
    <template #footer>
      <el-button @click="close">{{ t('cancel') }}</el-button>
      <el-button v-if="reviews.length" :disabled="busy" @click="clear">{{ t('back') }}</el-button>
      <el-button
        v-if="reviews.length"
        type="primary"
        :loading="busy"
        :disabled="!confirmed"
        @click="apply"
      >
        {{ t('review') }}
      </el-button>
      <el-button
        v-else
        type="primary"
        :loading="busy"
        :disabled="!selected.length || !prompt.trim()"
        @click="generate"
      >
        {{ t('plan') }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.batch-editor {
  display: grid;
  gap: 12px;
  max-height: 62vh;
  overflow: auto;
  overflow-wrap: anywhere;
}
.batch-editor p {
  margin: 0;
  line-height: 1.6;
}
.batch-editor article {
  overflow-x: auto;
  padding: 12px;
  border: 1px solid var(--ed-border-color, #dfe3ea);
  border-radius: 6px;
}
.batch-editor th,
.batch-editor td {
  padding: 6px 12px;
  text-align: left;
  white-space: nowrap;
}
</style>
