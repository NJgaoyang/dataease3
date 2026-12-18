<script setup lang="ts">
import { computed } from 'vue'
import type { AiReportPreview } from '@/api/aiConversation'

const props = defineProps<{ preview: AiReportPreview; colors?: string[]; donut?: boolean }>()
const metricIndex = computed(() => props.preview.columns.findIndex(column => column.metric))
const indicator = computed(() =>
  props.preview.type === 'indicator' && props.preview.rows.length === 1 && metricIndex.value >= 0
    ? props.preview.rows[0][metricIndex.value]
    : null
)
const points = computed(() => {
  const p = props.preview
  if (
    !['bar', 'bar-horizontal', 'line', 'area', 'pie', 'pie-donut'].includes(p.type) ||
    p.columns.length !== 2 ||
    metricIndex.value < 0
  )
    return []
  const rows = p.rows
  if (
    !rows.length ||
    rows.some(row => row[metricIndex.value] == null || row[metricIndex.value] === '')
  )
    return []
  const values = rows.map(row => Number(row[metricIndex.value]))
  if (values.some(value => !Number.isFinite(value))) return []
  return rows.map((row, index) => ({
    label: row[1 - metricIndex.value] ?? '空值',
    exact: row[metricIndex.value],
    value: values[index]
  }))
})
const scale = computed(() => {
  const maxAbs = Math.max(1, ...points.value.map(point => Math.abs(point.value)))
  const normalized = points.value.map(point => point.value / maxAbs)
  const low = Math.min(0, ...normalized)
  const high = Math.max(0, ...normalized)
  const span = high - low || 1
  const y = (value: number) => 15 + ((high - value) / span) * 130
  const step = 280 / Math.max(1, normalized.length)
  return {
    zero: y(0),
    marks: normalized.map((value, i) => ({
      x: 20 + step * (i + 0.5),
      y: y(value),
      width: step * 0.7
    }))
  }
})
const isDonut = computed(() => props.preview.type === 'pie-donut' || props.donut === true)
const pie = computed(() => {
  if (props.preview.limitReached || points.value.some(point => point.value < 0)) return []
  const max = Math.max(0, ...points.value.map(point => point.value))
  if (!max) return []
  const shares = points.value.map(point => point.value / max)
  const sum = shares.reduce((a, b) => a + b, 0)
  let offset = 0
  return shares.map((share, index) => {
    const percentage = (share / sum) * 100
    const result = { offset, percentage, label: points.value[index].label }
    offset += percentage
    return result
  })
})
const palette = computed(() =>
  props.colors?.length
    ? props.colors
    : ['#1677ff', '#12a594', '#eba33c', '#8c6ee8', '#d86c8c', '#56a0bf']
)
const horizontal = computed(() => {
  const values = points.value.map(point => point.value)
  const maximum = Math.max(1, ...values.map(Math.abs))
  const low = Math.min(0, ...values.map(value => value / maximum))
  const high = Math.max(0, ...values.map(value => value / maximum))
  const x = (value: number) => 20 + ((value - low) / (high - low || 1)) * 280
  return { zero: x(0), marks: values.map(value => x(value / maximum)) }
})
</script>

<template>
  <div v-if="indicator !== null" class="metric-preview">
    <small>{{ preview.columns[metricIndex].name }}</small>
    <strong>{{ indicator }}</strong>
  </div>
  <svg
    v-else-if="points.length && ['bar', 'line', 'area'].includes(preview.type)"
    viewBox="0 0 320 160"
    class="chart-preview"
    role="img"
    :aria-label="preview.title + '，查询结果图形预览，完整数值见下表'"
  >
    <line x1="20" x2="300" :y1="scale.zero" :y2="scale.zero" stroke="#a0a8b3" />
    <template v-if="preview.type === 'bar'">
      <rect
        v-for="(mark, i) in scale.marks"
        :key="i"
        :x="mark.x - mark.width / 2"
        :y="Math.min(mark.y, scale.zero)"
        :width="mark.width"
        :height="Math.abs(mark.y - scale.zero)"
        :fill="palette[0]"
      >
        <title>{{ points[i].label }}：{{ points[i].exact }}</title>
      </rect>
    </template>
    <template v-else>
      <polygon
        v-if="preview.type === 'area'"
        :points="
          '20,' +
          scale.zero +
          ' ' +
          scale.marks.map(mark => mark.x + ',' + mark.y).join(' ') +
          ' 300,' +
          scale.zero
        "
        :fill="palette[0]"
        opacity="0.25"
      />
      <polyline
        :points="scale.marks.map(mark => mark.x + ',' + mark.y).join(' ')"
        fill="none"
        :stroke="palette[0]"
        stroke-width="2"
      />
      <circle
        v-for="(mark, i) in scale.marks"
        :key="i"
        :cx="mark.x"
        :cy="mark.y"
        r="3"
        :fill="palette[0]"
      >
        <title>{{ points[i].label }}：{{ points[i].exact }}</title>
      </circle>
    </template>
  </svg>
  <svg
    v-else-if="preview.type === 'bar-horizontal' && points.length"
    viewBox="0 0 320 160"
    class="chart-preview"
    role="img"
    :aria-label="preview.title + '，查询结果条形图预览'"
  >
    <line :x1="horizontal.zero" :x2="horizontal.zero" y1="8" y2="152" stroke="#a0a8b3" />
    <rect
      v-for="(value, i) in horizontal.marks"
      :key="i"
      :x="Math.min(value, horizontal.zero)"
      :y="8 + (i * 144) / points.length"
      :width="Math.abs(value - horizontal.zero)"
      :height="100 / points.length"
      :fill="palette[0]"
    >
      <title>{{ points[i].label }}：{{ points[i].exact }}</title>
    </rect>
  </svg>
  <svg
    v-else-if="['pie', 'pie-donut'].includes(preview.type) && pie.length"
    viewBox="0 0 160 160"
    class="chart-preview"
    role="img"
    :aria-label="preview.title + '，比例预览，完整数值见下表'"
  >
    <circle
      v-for="(slice, i) in pie"
      :key="i"
      cx="80"
      cy="80"
      :r="isDonut ? 49 : 35"
      pathLength="100"
      fill="none"
      :stroke="palette[i % palette.length]"
      :stroke-width="isDonut ? 40 : 70"
      :stroke-dasharray="slice.percentage + ' ' + (100 - slice.percentage)"
      :stroke-dashoffset="-slice.offset"
      transform="rotate(-90 80 80)"
    >
      <title>{{ slice.label }}：{{ points[i].exact }}</title>
    </circle>
  </svg>
</template>

<style scoped>
.chart-preview {
  display: block;
  width: 100%;
  max-height: 180px;
  margin: 8px 0;
}
.metric-preview {
  display: grid;
  gap: 6px;
  padding: 12px;
  margin: 8px 0;
  border: 1px solid #dee0e3;
  border-radius: 6px;
}
.metric-preview strong {
  font-size: 24px;
  overflow-wrap: anywhere;
}
</style>
