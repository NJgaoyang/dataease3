<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { CSSProperties } from 'vue'
import AiReportRegion from './AiReportRegion.vue'
import { useReportImageI18n } from './reportImageI18n'
import { fits, suggestReferenceBounds } from './reportImage'
import type { ReportRegion } from './reportImage'
import type { AiReportPlan, AiReportPreview } from '@/api/aiConversation'
import AiReportPreviewVisual from './AiReportPreviewVisual.vue'

const props = defineProps<{
  plan: AiReportPlan
  newCanvas?: boolean
  screen?: boolean
  previews: Record<number, AiReportPreview>
  referenceImage?: string
  refineDisabled?: boolean
}>()
const { t } = useReportImageI18n()
const emit = defineEmits<{ (event: 'refine', value: string): void }>()
const compare = ref(false)
const sourceImage = ref<HTMLImageElement>()
const stable = ref(false)
const index = ref(0)
const region = ref<ReportRegion>({ x: 0, y: 0, width: 0, height: 0 })
const positions = computed(() => props.plan.design?.positions ?? [])
const skin = computed(() => props.plan.design?.skin)
const titleStyle = computed<CSSProperties>(() => {
  const value = skin.value
  if (!value) return {}
  return {
    color: value.titleColor,
    fontFamily: value.font,
    fontSize: Math.max(10, Math.round(value.titleSize * 0.6)) + 'px',
    fontWeight: value.bold ? 700 : 400,
    textAlign: value.align
  }
})

function groupAccent(group: number) {
  const palette = props.plan.design?.palette
  return palette?.length
    ? palette[Math.max(0, group) % palette.length]
    : skin.value?.titleColor || '#409eff'
}

function tileStyle(index: number): CSSProperties {
  const position = positions.value[index]
  const value = skin.value
  const style: CSSProperties = {
    gridColumn: position.x + 1 + ' / span ' + position.width,
    gridRow: position.y + 1 + ' / span ' + position.height
  }
  if (!value) return { ...style, borderTopColor: groupAccent(index) }
  const group = value.groups.findIndex(indices => indices.includes(index))
  const frame = value.frame !== 'plain' || (!props.screen && group >= 0)
  return {
    ...style,
    backgroundColor: value.panel,
    borderRadius: value.radius / 2 + 'px',
    border: frame ? '1px solid ' + groupAccent(group) : 'none',
    boxShadow: value.frame === 'board' ? 'inset 0 0 6px ' + groupAccent(group) : undefined
  }
}

const outlines = computed<CSSProperties[]>(() => {
  if (!props.newCanvas || !props.screen || !skin.value) return []
  return skin.value.groups.map((indices, group) => {
    const rects = indices.map(i => positions.value[i])
    const left = Math.min(...rects.map(r => r.x))
    const top = Math.min(...rects.map(r => r.y))
    const right = Math.max(...rects.map(r => r.x + r.width))
    const bottom = Math.max(...rects.map(r => r.y + r.height))
    return {
      gridColumn: left + 1 + ' / ' + (right + 1),
      gridRow: top + 1 + ' / ' + (bottom + 1),
      outline: '1px dashed ' + groupAccent(group)
    }
  })
})
const valid = computed(
  () => fits(region.value, 72, 48) && region.value.width >= 8 && region.value.height >= 4
)
const changed = computed(() => {
  const old = positions.value[index.value]
  const { x, y, width, height } = region.value
  return old && (old.x !== x || old.y !== y || old.width !== width || old.height !== height)
})

watch([() => props.plan, () => props.referenceImage], () => {
  compare.value = false
  index.value = 0
})
watch([compare, index], () => {
  const source = positions.value[index.value]
  if (compare.value && source) region.value = { ...source }
})

watch(region, () => {
  stable.value = false
})

function align() {
  const source = sourceImage.value
  stable.value = true
  if (!source || !source.complete || !source.naturalWidth || !valid.value) return
  const canvas = document.createElement('canvas')
  canvas.width = source.naturalWidth
  canvas.height = source.naturalHeight
  const context = canvas.getContext('2d')
  if (!context) return
  context.drawImage(source, 0, 0)
  const pixels = context.getImageData(0, 0, canvas.width, canvas.height)
  const next = suggestReferenceBounds(pixels, region.value)
  const { x, y, width, height } = region.value
  if (next.x !== x || next.y !== y || next.width !== width || next.height !== height) {
    region.value = next
  }
}

function refine() {
  if (!changed.value || !valid.value || props.refineDisabled) return
  const { x, y, width, height } = region.value
  emit('refine', t('correction', { index: index.value + 1, x, y, width, height }))
  compare.value = false
}
</script>

<template>
  <section v-if="plan.design" class="ai-layout-comparison">
    <div v-if="referenceImage" class="ai-layout-reference">
      <strong>{{ t('reference') }}</strong>
      <img ref="sourceImage" :src="referenceImage" :alt="t('reference')" />
      <el-button v-if="positions.length" size="small" @click="compare = true">
        {{ t('compare') }}
      </el-button>
      <el-dialog
        v-model="compare"
        append-to-body
        align-center
        width="min(840px, 94vw)"
        :title="t('compare')"
      >
        <div v-if="compare" class="compare-positions">
          <p>{{ t('adjust') }}</p>
          <select v-model.number="index" :aria-label="t('compare')">
            <option v-for="(chart, i) in plan.charts" :key="i" :value="i">
              {{ i + 1 }} · {{ chart.title }}
            </option>
          </select>
          <AiReportRegion
            :key="index"
            v-model="region"
            :image="referenceImage"
            :width="72"
            :height="48"
            :overlays="positions"
            :active="index"
          />
          <p v-if="!valid" role="alert">{{ t('bounds') }}</p>
          <el-button v-else size="small" @click="align">{{ t('align') }}</el-button>
          <p v-if="stable" role="status">{{ t('stable') }}</p>
        </div>
        <template #footer>
          <el-button @click="compare = false">{{ t('close') }}</el-button>
          <el-button
            type="primary"
            :disabled="refineDisabled || !valid || !changed"
            @click="refine"
          >
            {{ t('change') }}
          </el-button>
        </template>
      </el-dialog>
    </div>
    <div class="ai-layout-result">
      <strong>生成布局预览</strong>
      <div
        v-if="newCanvas && skin?.heading"
        class="ai-layout-heading"
        :style="{ ...titleStyle, textAlign: 'left', backgroundColor: skin.background }"
      >
        {{ plan.name }}
      </div>
      <div
        :class="['ai-layout-grid', { dark: plan.design.theme === 'dark' }]"
        :style="{ backgroundColor: skin?.background }"
      >
        <div
          v-for="(outline, group) in outlines"
          :key="'group-' + group"
          :style="outline"
          aria-hidden="true"
        ></div>
        <div
          v-for="(position, index) in plan.design.positions"
          :key="index"
          class="ai-layout-tile"
          :style="tileStyle(index)"
        >
          <strong :style="titleStyle">{{ plan.charts[index]?.title }}</strong>
          <AiReportPreviewVisual
            v-if="previews[index]"
            :preview="previews[index]"
            :colors="plan.design.palette"
            :donut="!!position.donut"
          />
          <small v-if="previews[index]?.type.startsWith('table-')">
            查询结果：{{ previews[index].rows.length }} 行
          </small>
          <small v-if="!previews[index]">{{ plan.charts[index]?.type }} · 尚无查询结果</small>
        </div>
      </div>
      <p v-if="plan.selectors?.length">顶部筛选器：{{ plan.selectors.length }} 项</p>
    </div>
    <div v-if="plan.design.unmatched?.length" class="ai-layout-unmatched">
      <strong>无法自动还原（待人工确认）</strong>
      <ul>
        <li v-for="(item, index) in plan.design.unmatched" :key="index">{{ item }}</li>
      </ul>
    </div>
  </section>
</template>
<style scoped>
.ai-layout-heading {
  margin-top: 6px;
  padding: 6px 8px;
  overflow-wrap: anywhere;
}
.ai-layout-heading + .ai-layout-grid {
  margin-top: 0;
}
.compare-positions {
  max-height: 64vh;
  overflow: auto;
}
.compare-positions select {
  width: 100%;
  padding: 6px;
  margin-bottom: 10px;
}
.compare-positions [role='alert'] {
  color: #bf3030;
}
.ai-layout-comparison {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin: 12px 0;
}
.ai-layout-reference,
.ai-layout-result {
  flex: 1 1 260px;
  min-width: 0;
}
.ai-layout-reference img {
  display: block;
  width: 100%;
  max-height: 420px;
  object-fit: contain;
}
.ai-layout-grid {
  display: grid;
  grid-template-columns: repeat(72, minmax(0, 1fr));
  grid-template-rows: repeat(48, minmax(7px, 1fr));
  min-height: 336px;
  margin-top: 6px;
  background: #edf1f5;
  color: #233247;
  padding: 4px;
}
.ai-layout-grid.dark {
  background: #0d1729;
  color: #e1eaf8;
}
.ai-layout-tile {
  overflow: hidden;
  margin: 2px;
  padding: 4px;
  border-top: 2px solid;
  border-radius: 3px;
  background: #fff;
  font-size: 10px;
}
.dark .ai-layout-tile {
  background: #111d30;
}
.ai-layout-tile strong {
  display: block;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.ai-layout-unmatched {
  flex: 1 1 100%;
  color: #b45309;
}
</style>
