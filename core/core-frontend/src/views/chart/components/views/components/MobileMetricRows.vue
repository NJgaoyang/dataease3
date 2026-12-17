<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch, type ObjectDirective } from 'vue'
import { useI18n } from '@/hooks/web/useI18n'
import {
  metricCardLayout,
  type MetricCardSettings,
  type MobileTableModel,
  type MobileField
} from '@/utils/mobileTablePresentation'

type Row = MobileTableModel['rows'][number]
const props = defineProps<{
  table: MobileTableModel
  rows: Row[]
  summary?: { count: number; row: Row }
  settings?: MetricCardSettings
  chartId: string
  formatValue: (row: Row, field: MobileField) => string
}>()
const emit = defineEmits<{
  (event: 'select', mouse: MouseEvent, row: Row, field: MobileField): void
}>()
const { t } = useI18n()
const details = ref(!!props.table.grouping?.details)
const showTotal = computed(() => !!props.summary && !details.value)
watch(
  () => props.summary,
  () => {
    details.value = !!props.table.grouping?.details
  }
)
const visibleRows = computed(() => (showTotal.value ? [props.summary.row] : props.rows))
const layout = computed(() => metricCardLayout(props.table.measures, props.settings, props.chartId))
const title = (row: Row) =>
  props.table.dimensions
    .map(field => field.label + '：' + props.formatValue(row, field))
    .join(' · ')

// 每张表共用一个宽度观察器。按帧批量测量，避免每个数字交替读写触发布局。
const minFontSize = 12
type MetricCell = { value: HTMLElement; width: number }
const cells = new Map<Element, MetricCell>()
const pending = new Set<MetricCell>()
let observer: ResizeObserver | undefined
let frame = 0
const fitValues = () => {
  frame = 0
  const values = Array.from(pending)
  pending.clear()
  for (const { value: el } of values) {
    el.style.fontSize = ''
    el.removeAttribute('data-compact')
    el.setAttribute('data-measuring', '')
  }
  const sizes = values.map(({ value: el, width: available }) => {
    if (!available) return
    const style = getComputedStyle(el)
    const iconSpace = parseFloat(style.paddingRight)
    const width = el.offsetWidth - iconSpace
    if (width + iconSpace <= available) return
    // 空间不足先让装饰图标让位。只调整字号，原格式化文本始终不变。
    const size = parseFloat(style.fontSize)
    return width <= available
      ? size
      : Math.max(minFontSize, Math.floor((size * (available - 1)) / width))
  })
  values.forEach(({ value: el }, i) => {
    el.removeAttribute('data-measuring')
    if (sizes[i]) {
      el.setAttribute('data-compact', '')
      el.style.fontSize = sizes[i] + 'px'
    }
  })
}
const queueValue = (cell: MetricCell) => {
  pending.add(cell)
  if (!frame) frame = requestAnimationFrame(fitValues)
}
const vFitMetric: ObjectDirective<HTMLElement, string> = {
  mounted(el) {
    observer ??= new ResizeObserver(entries => {
      for (const { target, contentRect } of entries) {
        const cell = cells.get(target)
        if (!cell || cell.width === contentRect.width) continue
        cell.width = contentRect.width
        queueValue(cell)
      }
    })
    cells.set(el.parentElement!, { value: el, width: 0 })
    observer.observe(el.parentElement!)
  },
  updated(el, binding, vnode, previous) {
    const cell = cells.get(el.parentElement!)
    if (cell && (binding.value !== binding.oldValue || vnode.children !== previous?.children))
      queueValue(cell)
  },
  beforeUnmount(el) {
    const button = el.parentElement
    if (!button) return
    const cell = cells.get(button)
    if (cell) pending.delete(cell)
    cells.delete(button)
    observer?.unobserve(button)
  }
}
onBeforeUnmount(() => {
  observer?.disconnect()
  cancelAnimationFrame(frame)
})

// 复用通用图标，字段含义由报表本身的名称和格式决定。
const icons = [
  'M4 20V11h3v9zM11 20V4h3v16zM18 20v-6h3v6z',
  'M9 3h6v5H9zM3 16h6v5H3zM15 16h6v5h-6zM12 8v4m-6 4v-4h12v4',
  'M10 3a9 9 0 1 0 11 11H10zM14 2v8h8a9 9 0 0 0-8-8Z'
]
</script>

<template>
  <div v-if="table.updatedAt" class="metric-updated">
    {{ t('visualization.mobile_update_time') }} {{ table.updatedAt }}
  </div>
  <div v-if="summary" class="city-summary-bar">
    <b>{{ details ? t('common.detail') : t('chart.total_show') }}</b>
    <span>{{
      table.dimensionLabel
        ? t('visualization.mobile_group_count', {
            count: summary.count,
            field: table.dimensionLabel
          })
        : t('visualization.mobile_city_count', { count: summary.count })
    }}</span>
    <button type="button" :aria-expanded="details" @click.stop="details = !details">
      {{ details ? t('visualization.mobile_back_to_total') : t('common.detail') }}
      <svg width="14" height="14" viewBox="0 0 16 16" fill="none" aria-hidden="true">
        <path
          :d="details ? 'M3 10l5-5 5 5' : 'M3 6l5 5 5-5'"
          stroke="currentColor"
          stroke-width="1.6"
        />
      </svg>
    </button>
  </div>
  <section
    v-for="(row, index) in visibleRows"
    :key="index"
    class="mobile-entity-card"
    :class="layout.style"
  >
    <div v-if="(!showTotal && table.dimensions.length) || layout.primary" class="entity-header">
      <button
        v-if="!showTotal && table.dimensions.length"
        type="button"
        class="mobile-entity-title"
        @click="emit('select', $event, row, table.dimensions[0])"
      >
        {{ title(row) }}
      </button>
      <button
        v-if="layout.primary"
        type="button"
        class="primary-metric"
        :disabled="showTotal"
        @click="emit('select', $event, row, layout.primary)"
      >
        <strong v-fit-metric="layout.style">{{ formatValue(row, layout.primary) }}</strong>
        <span>{{ layout.primary.label }}</span>
      </button>
      <svg
        v-if="layout.primary"
        class="skyline"
        viewBox="0 0 120 60"
        fill="none"
        stroke="currentColor"
        aria-hidden="true"
      >
        <circle cx="70" cy="48" r="44" fill="currentColor" opacity=".16" stroke="none" />
        <path
          d="M1 54h119M9 54V36h10v18m6 0V26h12v28m5 0V19l9-9 3 14v30M51 10V2m-9 26 9-9m-9 15 9-9m-9 15 9-9M61 54V32h12v22m5 0V20l8-8 4 42m6 0V35h12v19M25 58h39m8 0h32M8 19h18m-13 4h9m72-10h20m-12 4h8"
        />
      </svg>
    </div>
    <div
      v-if="layout.measures.length"
      class="mobile-metric-grid"
      :class="{ single: layout.measures.length === 1, pair: layout.measures.length === 2 }"
    >
      <button
        v-for="(field, i) in layout.measures"
        :key="field.key"
        class="mobile-metric-card"
        :disabled="showTotal"
        type="button"
        @click="emit('select', $event, row, field)"
      >
        <strong
          v-fit-metric="layout.style === 'color' && i < icons.length ? 'icon' : layout.style"
          :class="{ zero: row[field.key] === 0 || row[field.key] === '0' }"
          >{{ formatValue(row, field) }}</strong
        >
        <span>{{ field.label }}</span>
        <svg
          v-if="layout.style === 'color' && i < icons.length"
          width="15"
          height="15"
          viewBox="0 0 24 24"
          aria-hidden="true"
          fill="none"
          stroke="currentColor"
          stroke-width="1.8"
          stroke-linejoin="round"
        >
          <path :d="icons[i]" />
        </svg>
      </button>
    </div>
  </section>
  <slot v-if="!showTotal" />
</template>
<style scoped lang="less">
.metric-updated {
  padding: 4px 8px;
  font-size: 12px;
  color: #66788f;
}
.city-summary-bar {
  position: sticky;
  top: 0;
  z-index: 2;
  display: flex;
  align-items: center;
  gap: 8px;
  background: white;
  padding: 0 var(--mobile-filter-inset, 8px) 0 8px;
  color: #172e4c;
  font-size: 15px;
  span {
    font-size: 12px;
    color: #62738c;
  }
  button {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    margin-left: auto;
    padding: 0 4px;
    min-height: 40px;
    background: transparent;
    border: 0;
    color: #215fdc;
    font-size: 14px;
    cursor: pointer;
  }
}
.mobile-entity-card {
  color: #172e4c;
  background: white;
  margin-bottom: 10px;
  border-radius: 12px;
  border: 1px solid #e7ecf4;
  overflow: hidden;
  padding: 8px;
  button {
    border: none;
    background: transparent;
    cursor: pointer;
    &:disabled {
      cursor: default;
      opacity: 1;
      -webkit-text-fill-color: currentColor;
    }
    min-width: 0;
    color: inherit;
    text-align: left;
    font: inherit;
    white-space: normal;
    overflow-wrap: anywhere;
    padding: 0;
  }
  strong {
    font-size: 21px;
    line-height: 1.22;
    font-variant-numeric: tabular-nums;
    box-sizing: border-box;
    max-width: 100%;
    min-width: 0;
    overflow-wrap: anywhere;
    &[data-measuring] {
      flex: none;
      width: max-content;
      max-width: none;
      white-space: nowrap;
    }
  }
  span {
    color: #52647d;
    font-size: 12px;
    line-height: 1.4;
  }
  .mobile-entity-title {
    width: 100%;
    font-size: 14px;
    font-weight: 600;
    padding: 4px 4px 10px;
  }
}
.mobile-metric-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  &.pair {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  &.single {
    grid-template-columns: minmax(0, 1fr);
  }
  .mobile-metric-card {
    display: flex;
    flex-direction: column;
    justify-content: center;
    gap: 5px;
    padding: 8px 6px;
    min-height: 68px;
  }
}
.color {
  .mobile-metric-card {
    position: relative;
    background: #f4f7fb;
    border-radius: 8px;
    &:first-child {
      background: #e9f1ff;
      color: #1d60e1;
    }
    &:nth-child(2) {
      background: #e2f8f4;
      color: #007f73;
    }
    &:nth-child(3) {
      background: #f1edff;
      color: #7146cb;
    }
    svg {
      position: absolute;
      right: 6px;
      top: 8px;
      opacity: 0.7;
    }
    strong[data-compact] ~ svg {
      display: none;
    }
    &:nth-child(-n + 3) strong:not([data-compact]) {
      padding-right: 16px;
    }
  }
}
.focus {
  padding: 0;
  .entity-header {
    color: white;
    position: relative;
    padding: 10px 12px;
    background: linear-gradient(115deg, #174acb, #286bf5 70%, #5094f8);
  }
  .mobile-entity-title {
    padding: 0 0 5px;
  }
  .primary-metric {
    display: flex;
    gap: 4px 10px;
    align-items: baseline;
    flex-wrap: wrap;
    width: 100%;
    strong {
      font-size: 28px;
    }
    span {
      color: white;
      font-size: 13px;
    }
  }
  .skyline {
    position: absolute;
    width: min(26%, 92px);
    right: 4px;
    bottom: 3px;
    pointer-events: none;
    color: #ffffff52;
  }
  .entity-header button {
    position: relative;
    z-index: 1;
  }
  .mobile-metric-grid {
    padding: 2px var(--mobile-filter-inset, 10px) 2px 10px;
    gap: 0 16px;
    &:not(.single) {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }
  }
  .mobile-metric-card {
    flex-flow: row-reverse wrap;
    align-items: center;
    justify-content: space-between;
    padding: 9px 0;
    min-height: 44px;
    strong {
      font-size: 16px;
    }
    &:nth-child(n + 3) {
      border-top: 1px solid #ecf0f6;
    }
  }
}
.simple {
  .mobile-entity-title {
    display: flex;
    align-items: center;
    gap: 7px;
    &::before {
      content: '';
      flex: 0 0 4px;
      height: 15px;
      background: #276aff;
      border-radius: 3px;
    }
  }
  .mobile-metric-grid {
    gap: 1px;
    background: #edf1f6;
  }
  .mobile-metric-card {
    align-items: center;
    text-align: center;
    background: white;
    &:first-child strong {
      color: #2467ee;
    }
  }
}
.focus,
.simple {
  .mobile-metric-card .zero {
    color: #7487a1;
  }
}
.plain {
  border: none;
  padding: 0 0 10px;
  border-bottom: 1px solid #e7e9ed;
  border-radius: 0;
  background: transparent;
  color: #1f2329;
  .mobile-entity-title {
    margin-bottom: 8px;
    background: #f2f5fb;
    border-radius: 6px;
    padding: 7px 9px;
    font-size: 13px;
  }
  .mobile-metric-card {
    border: 1px solid #e7e9ed;
    border-radius: 8px;
    background: white;
  }
  strong {
    font-size: 18px;
  }
}
@container (max-width: 319px) {
  .mobile-metric-grid:not(.single) {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .focus .mobile-metric-grid:not(.single) {
    grid-template-columns: minmax(0, 1fr);
  }
  .focus .mobile-metric-card:nth-child(2) {
    border-top: 1px solid #ecf0f6;
  }
}
@container (max-width: 209px) {
  .mobile-entity-card .mobile-metric-grid:not(.single) {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
