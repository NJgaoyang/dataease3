<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import AiReportRegion from './AiReportRegion.vue'
import { composeReportReferences, fits, readReportReferences } from './reportImage'
import type { ReportReference } from './reportImage'
import { useReportImageI18n } from './reportImageI18n'

const props = defineProps<{ disabled: boolean }>()
const emit = defineEmits<{
  (event: 'loading', value: boolean): void
  (event: 'prepared', image: string): void
}>()
const { t } = useReportImageI18n()
const input = ref<HTMLInputElement>()
const open = ref(false)
const processing = ref(false)
const failed = ref(false)
const items = ref<ReportReference[]>([])
const selection = ref(0)
const columns = ref(1)
const result = ref('')
const current = computed(() => items.value[selection.value])
const valid = computed(() => items.value.every(item => fits(item.crop, item.width, item.height)))
let operation: AbortController | undefined

function reset() {
  operation?.abort()
  operation = undefined
  items.value = []
  selection.value = 0
  result.value = ''
  failed.value = false
  processing.value = false
  emit('loading', false)
}

watch(
  open,
  value => {
    if (!value) reset()
  },
  { flush: 'sync' }
)
watch(
  () => props.disabled,
  disabled => {
    if (disabled) open.value = false
  }
)
onBeforeUnmount(reset)

async function run(job: (signal: AbortSignal) => Promise<void>) {
  if (props.disabled || processing.value) return
  const controller = new AbortController()
  operation = controller
  processing.value = true
  failed.value = false
  try {
    await job(controller.signal)
  } catch {
    if (!controller.signal.aborted) failed.value = true
  } finally {
    if (operation === controller) {
      processing.value = false
      operation = undefined
    }
  }
}

function choose(event: Event) {
  const element = event.target as HTMLInputElement
  const files = Array.from(element.files ?? [])
  element.value = ''
  if (!files.length || props.disabled || open.value) return
  open.value = true
  emit('loading', true)
  void run(async signal => {
    const next = await readReportReferences(files, signal)
    if (signal.aborted) return
    items.value = next
    columns.value = next.length > 2 ? 2 : 1
  })
}

function move(delta: number) {
  const target = selection.value + delta
  if (target < 0 || target >= items.value.length) return
  const [item] = items.value.splice(selection.value, 1)
  items.value.splice(target, 0, item)
  selection.value = target
}

function remove() {
  items.value.splice(selection.value, 1)
  selection.value = Math.min(selection.value, items.value.length - 1)
  columns.value = Math.min(columns.value, items.value.length)
}

function preview() {
  if (!valid.value || !current.value) return
  void run(async signal => {
    const data = await composeReportReferences(items.value, columns.value, signal)
    if (!signal.aborted) result.value = data
  })
}

function confirm() {
  if (!result.value || props.disabled || processing.value || !open.value) return
  emit('prepared', result.value)
  open.value = false
}
</script>

<template>
  <div class="pick-reference">
    <input ref="input" type="file" hidden multiple accept="image/jpeg,image/png" @change="choose" />
    <el-button size="small" :disabled="disabled || open" @click="input?.click()">
      {{ t('pick') }}
    </el-button>
    <small>{{ t('hints') }}</small>
  </div>
  <el-dialog
    v-model="open"
    append-to-body
    align-center
    width="min(760px, 94vw)"
    :title="t('edit')"
    :close-on-click-modal="false"
  >
    <div class="reference-editor">
      <p v-if="processing" role="status">{{ t('processing') }}</p>
      <template v-else-if="result">
        <img class="output" :src="result" :alt="t('preview')" />
        <p>{{ t('review') }}</p>
      </template>
      <template v-else-if="current">
        <div v-if="items.length > 1" class="panels">
          <button
            v-for="(item, index) in items"
            :key="index"
            type="button"
            :aria-pressed="selection === index"
            @click="selection = index"
          >
            <img :src="item.thumbnail" alt="" />
            {{ index + 1 }}
          </button>
          <label>
            {{ t('columns') }}
            <select v-model.number="columns">
              <option v-for="n in items.length" :key="n" :value="n">{{ n }}</option>
            </select>
          </label>
        </div>
        <p>{{ t('guide') }}</p>
        <AiReportRegion
          :key="selection"
          v-model="current.crop"
          :width="current.width"
          :height="current.height"
          :image="current.thumbnail"
        />
        <div class="panels">
          <el-button
            text
            @click="current.crop = { x: 0, y: 0, width: current.width, height: current.height }"
          >
            {{ t('reset') }}
          </el-button>
          <template v-if="items.length > 1">
            <el-button text :disabled="!selection" @click="move(-1)">
              {{ t('earlier') }}
            </el-button>
            <el-button text :disabled="selection === items.length - 1" @click="move(1)">
              {{ t('later') }}
            </el-button>
            <el-button text @click="remove">{{ t('remove') }}</el-button>
          </template>
        </div>
      </template>
      <p v-if="failed || !valid" role="alert">{{ t('error') }}</p>
    </div>
    <template #footer>
      <el-button @click="open = false">{{ t('close') }}</el-button>
      <template v-if="result">
        <el-button @click="result = ''">{{ t('back') }}</el-button>
        <el-button type="primary" @click="confirm">{{ t('confirm') }}</el-button>
      </template>
      <el-button
        v-else-if="current"
        type="primary"
        :disabled="processing || !valid"
        @click="preview"
      >
        {{ t('preview') }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.pick-reference,
.panels {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.reference-editor {
  max-height: 64vh;
  overflow: auto;
}
.reference-editor p {
  margin: 8px 0;
}
.panels {
  justify-content: center;
}
.panels button[aria-pressed] {
  display: flex;
  align-items: center;
  border: 2px solid transparent;
  padding: 4px;
  gap: 4px;
  background: #f3f4f6;
  border-radius: 6px;
  cursor: pointer;
}
.panels button[aria-pressed='true'] {
  border-color: #3474ff;
}
.panels img {
  width: 48px;
  height: 32px;
  object-fit: contain;
}
.output {
  display: block;
  max-width: 100%;
  max-height: 50vh;
  margin: 0 auto;
}
[role='alert'] {
  color: #bf3030;
}
</style>
