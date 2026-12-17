import type { AiReportPlan } from '@/api/aiConversation'
import { BASE_VIEW_CONFIG, getViewConfig } from '@/views/chart/components/editor/util/chart'
import {
  DEFAULT_CANVAS_STYLE_DATA_LIGHT,
  DEFAULT_CANVAS_STYLE_DATA_DARK,
  DEFAULT_CANVAS_STYLE_DATA_SCREEN_DARK
} from '@/views/chart/components/editor/util/dataVisualization'
import chartViewManager from '@/views/chart/components/js/panel'
import { cloneDeep } from 'lodash-es'

const planTypes = new Set([
  'indicator', 'bar', 'bar-horizontal', 'line', 'area', 'pie', 'table-info', 'table-normal'
])

/** Both the native editor palette and the installed renderer must recognize the exact chart. */
function nativeChart(plan: AiReportPlan, index: number) {
  const chart = plan.charts[index]
  if (!chart || !planTypes.has(chart.type)) throw new Error('chart unavailable')
  const donut = plan.design?.positions?.[index]?.donut === true
  if (donut && chart.type !== 'pie') throw new Error('chart unavailable')
  const type = donut ? 'pie-donut' : chart.type
  const render = type === 'indicator' ? 'custom' : 'antv'
  const config = getViewConfig(type)
  const implementation = chartViewManager.getChartView(render, type)
  if (!config || config.value !== type || config.render !== render || !implementation ||
      implementation.name !== type || implementation.render !== render) {
    throw new Error('chart unavailable')
  }
  for (const [axis, count] of [['xAxis', chart.dimensions?.length ?? 0], ['yAxis', chart.metrics?.length ?? 0]] as const) {
    const limit = implementation.axisConfig?.[axis]?.limit
    if (count && (!implementation.axis.includes(axis) || (typeof limit === 'number' && count > limit))) {
      throw new Error('chart unavailable')
    }
  }
  return { type, render, implementation }
}

export function requireNativeReportPlan(plan: AiReportPlan) {
  if (!plan.charts.length || plan.charts.length > 12) throw new Error('invalid plan')
  plan.charts.forEach((_, index) => nativeChart(plan, index))
}

// Send native appearance defaults only. The server creates all resource IDs,
// data references, axes, layout and unpublished canvas from the owned plan.
export function reportAppearance(
  plan: AiReportPlan,
  canvasType: 'dashboard' | 'dataV' = 'dashboard'
) {
  if (!plan.charts.length || plan.charts.length > 12) throw new Error('invalid plan')
  const dark = plan.design ? plan.design.theme === 'dark' : canvasType === 'dataV'
  const appearances = plan.charts.map((chart, index) => {
    const { type, render, implementation } = nativeChart(plan, index)
    const view = implementation.setupDefaultOptions({
      ...cloneDeep(BASE_VIEW_CONFIG),
      type,
      render,
      title: chart.title
    } as unknown as ChartObj)
    if (!view || view.type !== type || view.render !== render || !view.customAttr || !view.customStyle || !view.senior) {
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
      if (type === 'pie-donut' && view.customAttr?.basicStyle) {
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
