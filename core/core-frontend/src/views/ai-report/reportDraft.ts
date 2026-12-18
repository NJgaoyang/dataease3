import type { AiReportPlan } from '@/api/aiConversation'
import { BASE_VIEW_CONFIG, getViewConfig } from '@/views/chart/components/editor/util/chart'
import {
  DEFAULT_CANVAS_STYLE_DATA_LIGHT,
  DEFAULT_CANVAS_STYLE_DATA_DARK,
  DEFAULT_CANVAS_STYLE_DATA_SCREEN_DARK
} from '@/views/chart/components/editor/util/dataVisualization'
import chartViewManager from '@/views/chart/components/js/panel'
import { cloneDeep } from 'lodash-es'

const chartLimit = 24
type ChartType = AiReportPlan['charts'][number]['type']
type Axes = readonly [
  minDimensions: number,
  maxDimensions: number,
  minMetrics: number,
  maxMetrics: number
]

const series: Axes = [1, 1, 1, 4]
const stack: Axes = [1, 1, 2, 4]
const single: Axes = [1, 1, 1, 1]

// The server owns valid proposals. Check the installed editor independently before showing or
// submitting them, including builds where a renderer or a supported axis has been removed.
const axes: Record<ChartType, Axes> = {
  indicator: [0, 0, 1, 1],
  bar: series,
  'bar-horizontal': series,
  line: series,
  area: series,
  scatter: series,
  'bar-stack': stack,
  'bar-stack-horizontal': stack,
  'area-stack': stack,
  pie: single,
  'pie-rose': single,
  'pie-donut-rose': single,
  funnel: single,
  waterfall: single,
  'circle-packing': single,
  'table-info': [1, 12, 0, 0],
  'table-normal': [1, 8, 1, 4]
}

function nativeChart(plan: AiReportPlan, index: number) {
  const chart = plan.charts[index]
  if (!chart || !Object.prototype.hasOwnProperty.call(axes, chart.type)) {
    throw new Error('chart unavailable')
  }
  const [minX, maxX, minY, maxY] = axes[chart.type]
  if (
    !Array.isArray(chart.dimensions) ||
    !Array.isArray(chart.metrics) ||
    chart.dimensions.length < minX ||
    chart.dimensions.length > maxX ||
    chart.metrics.length < minY ||
    chart.metrics.length > maxY
  ) {
    throw new Error('chart unavailable')
  }
  const donut = plan.design?.positions?.[index]?.donut === true
  if (donut && chart.type !== 'pie') throw new Error('chart unavailable')
  const type = donut ? 'pie-donut' : chart.type
  const render = type === 'indicator' ? 'custom' : 'antv'
  const config = getViewConfig(type)
  const implementation = chartViewManager.getChartView(render, type)
  if (
    !config ||
    config.value !== type ||
    config.render !== render ||
    config.icon !== type ||
    !implementation ||
    implementation.name !== type ||
    implementation.render !== render ||
    !Array.isArray(implementation.properties) ||
    !implementation.properties.length ||
    !Array.isArray(implementation.axis) ||
    typeof implementation.setupDefaultOptions !== 'function' ||
    (render === 'antv' && typeof Reflect.get(implementation, 'drawChart') !== 'function')
  ) {
    throw new Error('chart unavailable')
  }

  const bindings = [
    ['xAxis', chart.dimensions.length, 'd'],
    ['yAxis', chart.metrics.length, 'q']
  ] as const
  for (const [axis, count, role] of bindings) {
    if (!count) continue
    const spec = implementation.axisConfig?.[axis]
    if (
      !implementation.axis.includes(axis) ||
      !spec ||
      (spec.type && spec.type !== role) ||
      (typeof spec.limit === 'number' && count > spec.limit)
    ) {
      throw new Error('chart unavailable')
    }
  }
  return { type, render, implementation }
}

function requireChartCount(plan: AiReportPlan) {
  if (!Array.isArray(plan?.charts) || !plan.charts.length || plan.charts.length > chartLimit) {
    throw new Error('invalid plan')
  }
}

export function requireNativeReportPlan(plan: AiReportPlan) {
  requireChartCount(plan)
  plan.charts.forEach((_, index) => nativeChart(plan, index))
}

// Some editor controls dereference nested style objects directly. Fail before preview or save
// when a renderer has dropped a persisted default. The server also checks each submitted value.
function hasNativeDefaults(value: unknown, template: unknown): boolean {
  if (template === undefined) return true
  if (template === null) return value === null
  if (Array.isArray(template)) return Array.isArray(value)
  if (typeof template !== 'object') return typeof value === typeof template
  if (value === null || typeof value !== 'object' || Array.isArray(value)) return false
  return Object.entries(template).every(([key, expected]) =>
    hasNativeDefaults(Reflect.get(value, key), expected)
  )
}

// Send native appearance defaults only. The server creates all resource IDs,
// data references, axes, layout and unpublished canvas from the owned plan.
export function reportAppearance(
  plan: AiReportPlan,
  canvasType: 'dashboard' | 'dataV' = 'dashboard'
) {
  requireChartCount(plan)
  const dark = plan.design ? plan.design.theme === 'dark' : canvasType === 'dataV'
  const appearances = plan.charts.map((chart, index) => {
    const { type, render, implementation } = nativeChart(plan, index)
    const view = implementation.setupDefaultOptions({
      ...cloneDeep(BASE_VIEW_CONFIG),
      type,
      render,
      title: chart.title
    } as unknown as ChartObj)
    if (
      !view ||
      view.type !== type ||
      view.render !== render ||
      !hasNativeDefaults(view.customAttr, BASE_VIEW_CONFIG.customAttr) ||
      !hasNativeDefaults(view.customStyle, BASE_VIEW_CONFIG.customStyle) ||
      !hasNativeDefaults(view.senior, BASE_VIEW_CONFIG.senior)
    ) {
      throw new Error('chart unavailable')
    }
    // Clone after native initialization too: some native defaults refer to shared color palettes.
    view.customAttr = cloneDeep(view.customAttr)
    view.customStyle = cloneDeep(view.customStyle)
    view.senior = cloneDeep(view.senior)
    if (plan.design) {
      if (view.customStyle?.text) view.customStyle.text.show = true
      if (plan.design.palette?.length && view.customAttr?.basicStyle) {
        view.customAttr.basicStyle.colors = [...plan.design.palette]
      }
      if (type === 'pie-donut' || type === 'pie-donut-rose') {
        view.customAttr.basicStyle.innerRadius = 60
      }
    }
    if (!dark && view.customStyle.text) {
      view.customStyle.text.color = '#1f2329'
    }
    if (dark) {
      const style = view.customStyle
      if (style?.text) {
        style.text.show = true
        style.text.color = '#ffffff'
      }
      for (const axis of [style?.xAxis, style?.yAxis, style?.yAxisExt]) {
        if (!axis) continue
        axis.color = '#dce7f5'
        if (axis.axisLabel) axis.axisLabel.color = '#dce7f5'
      }
      if (style?.legend) style.legend.color = '#dce7f5'
      if (type === 'indicator') {
        view.customAttr.indicator.color = '#ffffff'
        view.customAttr.indicatorName.color = '#dce7f5'
      }
      if (view.customAttr?.tableHeader) {
        view.customAttr.tableHeader.tableHeaderBgColor = '#243b55'
        view.customAttr.tableHeader.tableHeaderFontColor = '#ffffff'
      }
      if (view.customAttr?.tableCell) {
        view.customAttr.tableCell.tableItemBgColor = '#111d30'
        view.customAttr.tableCell.tableFontColor = '#dce7f5'
      }
    }
    return {
      customAttr: view.customAttr,
      customStyle: view.customStyle,
      senior: view.senior,
      nativeType: type,
      nativeRender: render
    }
  })
  return {
    canvasStyleData: JSON.stringify({
      ...cloneDeep(
        dark
          ? canvasType === 'dataV'
            ? DEFAULT_CANVAS_STYLE_DATA_SCREEN_DARK
            : DEFAULT_CANVAS_STYLE_DATA_DARK
          : DEFAULT_CANVAS_STYLE_DATA_LIGHT
      ),
      dvType: canvasType
    }),
    appearances
  }
}
